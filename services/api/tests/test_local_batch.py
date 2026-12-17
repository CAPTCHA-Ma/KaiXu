"""合成数据重放冻结的 #81 请求，时刻改为相对本机当前时间。"""

import json
from datetime import UTC, datetime, timedelta
from pathlib import Path
from uuid import uuid4

import pytest

SOURCES = "/api/v1/sources"
INBOX = "/api/v1/candidates"
EXAMPLES = Path(__file__).parents[3] / "contracts/examples/81-local-bridge.json"


@pytest.fixture
async def selection(register_user, api_client):
    fixture = json.loads(EXAMPLES.read_text("utf-8"))
    h = (await register_user("bridge@example.com"))["headers"]
    res = await api_client.post(SOURCES, headers=h, json=fixture["create"])
    assert res.status_code == 201 and res.json()["hasCredential"] is False
    path = SOURCES + "/" + res.json()["sourceId"]
    batch = fixture["ingest"]["request"]
    batch["records"][0]["occurredAt"] = (datetime.now(UTC) - timedelta(minutes=1)).isoformat()
    return path, {**h, "Idempotency-Key": str(uuid4())}, batch


async def test_login_selection_replay_and_current_auth(api_client, selection, register_user):
    path, h, batch = selection
    c = api_client
    url = path + ":ingest"
    assert (await c.post(path + ":retrieve", headers=h)).json()[
        "code"
    ] == "LOCAL_SELECTION_REQUIRED"
    assert (await c.patch(path, headers=h, json={"credential": "synthetic"})).json()[
        "code"
    ] == "LOCAL_CREDENTIAL"
    other = (await register_user("not-owner@example.com"))["headers"]
    assert (await c.post(url, json=batch)).status_code == 401
    assert (await c.post(url, headers={**h, **other}, json=batch)).status_code == 404
    assert (
        await c.post(url, headers={"Authorization": h["Authorization"]}, json=batch)
    ).status_code == 400
    record = batch["records"][0]
    ambiguous = '{"confirmed":false,' + json.dumps(batch)[1:]
    assert (
        await c.post(url, headers={**h, "Content-Type": "application/json"}, content=ambiguous)
    ).status_code == 422
    for extra in [
        {"confirmed": False},
        {"confirmed": 1},
        {"confirmed": "true"},
        {"records": [record, record]},
        {"records": [dict(record, text="local-only")]},
        {"records": [dict(record, occurredAt="2026-12-16T00:00:00")]},
        {"records": [dict(record, attachments=[{"fileName": "../x"}])]},
    ]:
        r = await c.post(url, headers=h, json={**batch, **extra})
        assert (
            r.status_code == 422
            and r.json()["code"] == "VALIDATION_FAILED"
            and "local-only" not in r.text
        )
    for extra in [
        {"sourceType": "WECHAT"},
        {"externalAccountId": "wrong"},
        {"groupId": "wrong"},
        {"days": 8},
        {"records": [record, dict(record, messageId="m2", senderId="other")]},
        {"records": [dict(record, occurredAt=(datetime.now(UTC) - timedelta(days=8)).isoformat())]},
        {
            "records": [
                dict(record, occurredAt=(datetime.now(UTC) + timedelta(hours=1)).isoformat())
            ]
        },
    ]:
        r = await c.post(url, headers=h, json={**batch, **extra})
        assert r.status_code == 403 and r.json()["code"] == "SOURCE_SCOPE_MISMATCH"
    assert not (await c.get(INBOX, headers=h)).json()["items"]
    first = await c.post(url, headers=h, json=batch)
    assert first.status_code == 200, first.text
    success = (await c.get(path + "/status", headers=h)).json()["lastSuccessAt"]
    assert success and (await c.post(url, headers=h, json=batch)).json() == first.json()
    assert (await c.get(path + "/status", headers=h)).json()["lastSuccessAt"] == success
    assert (
        await c.post(url, headers={**h, "Idempotency-Key": str(uuid4())}, json=batch)
    ).json() == first.json()
    changed = dict(batch, records=[dict(record, title="新标题")])
    assert (await c.post(url, headers=h, json=changed)).json()["code"] == "OPERATION_ID_REUSED"
    assert (
        await c.post(url, headers={**h, "Idempotency-Key": str(uuid4())}, json=changed)
    ).status_code == 200
    items = (await c.get(INBOX, headers=h)).json()["items"]
    assert len(items) == 2 and items[0]["sourceRecordKey"] == items[1]["sourceRecordKey"]
    assert items[0]["sourceVersion"] != items[1]["sourceVersion"]
    detail = (await c.get(INBOX + "/" + first.json()["candidateIds"][0], headers=h)).json()
    for key in ["senderId", "senderName", "attachments"]:
        assert detail[key] == record[key] == items[1][key]
    assert detail["occurredAt"].endswith("+08:00") and detail["groupId"] == batch["groupId"]
    assert detail["fields"] == {"title": detail["originalText"]}
    assert (await c.post(path + ":pause", headers=h)).status_code == 200
    assert (await c.post(url, headers=h, json=batch)).json()["code"] == "SOURCE_PAUSED"
    await c.post(path + ":resume", headers=h)
    await c.patch(path, headers=h, json={"scope": {"groupIds": ["20001"], "memberIds": ["new"]}})
    assert (await c.post(url, headers=h, json=batch)).json()["code"] == "SOURCE_SCOPE_MISMATCH"
    await c.post(path + ":revoke", headers=h)
    assert (await c.post(url, headers=h, json=batch)).json()["code"] == "SOURCE_REVOKED"


async def test_deleted_source_rejects_old_receipt_and_reuses_candidate(api_client, selection):
    path, h, batch = selection
    original = (await api_client.post(path + ":ingest", headers=h, json=batch)).json()
    assert (await api_client.delete(path, headers=h)).status_code == 204
    assert (await api_client.post(path + ":ingest", headers=h, json=batch)).status_code == 404
    history = (await api_client.get(INBOX, headers=h)).json()["items"]
    assert len(history) == 1 and history[0]["sourceId"] is None
    assert history[0]["senderId"] == batch["records"][0]["senderId"]
    source = json.loads(EXAMPLES.read_text("utf-8"))["create"]
    new_id = (await api_client.post(SOURCES, headers=h, json=source)).json()["id"]
    url = f"{SOURCES}/{new_id}:ingest"
    assert (await api_client.post(url, headers=h, json=batch)).status_code == 409
    fresh = {**h, "Idempotency-Key": str(uuid4())}
    assert (await api_client.post(url, headers=fresh, json=batch)).json() == original
    rows = (await api_client.get(INBOX, headers=h)).json()["items"]
    assert len(rows) == 1 and rows[0]["sourceId"] == new_id
    assert rows[0]["sourceRecordKey"] == history[0]["sourceRecordKey"]


async def test_batch_limits_are_inclusive_and_atomic(api_client, selection):
    path, h, batch = selection
    c = api_client
    h["Content-Type"] = "application/json"
    url = path + ":ingest"
    records = [dict(batch["records"][0], messageId=str(i)) for i in range(201)]
    exact = (
        json.dumps(dict(batch, records=records[:200]), ensure_ascii=False).encode().ljust(2097152)
    )
    for data in [exact + b" ", json.dumps(dict(batch, records=records)).encode()]:
        r = await c.post(url, headers=h, content=data)
        assert r.status_code == 413 and r.json()["code"] == "SOURCE_LIMIT_EXCEEDED"
    assert not (await c.get(INBOX, headers=h)).json()["items"]
    assert not (await c.get(path + "/status", headers=h)).json()["lastSuccessAt"]
    r = await c.post(url, headers=h, content=exact)
    assert r.status_code == 200 and len(set(r.json()["candidateIds"])) == 200
