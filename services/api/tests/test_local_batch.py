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


@pytest.mark.parametrize("kind", ["TASK", "EVENT"])
async def test_reviewed_chat_agenda_replay_and_workspace_readback(api_client, selection, kind):
    path, headers, batch = selection
    workspace = str(uuid4())
    created = await api_client.post(
        "/api/v1/workspaces",
        headers={**headers, "Idempotency-Key": str(uuid4())},
        json={"id": workspace, "kind": "COURSE", "name": "课堂"},
    )
    assert created.status_code == 201, created.text
    row = batch["records"][0]
    row.pop("content", None)
    sent = await api_client.post(path + ":ingest", headers=headers, json=batch)
    url = INBOX + "/" + sent.json()["candidateIds"][0]
    pending = (await api_client.get(url, headers=headers)).json()
    assert pending["type"] == "NEW" and pending["status"] == "PENDING"
    assert pending["sourceMessageId"] == row["messageId"]
    assert pending["targetTaskId"] is None and pending["targetEventId"] is None
    fields = {"title": "核对后的标题", "description": "核对后的内容"}
    if kind == "TASK":
        fields["deadlineDate"] = "2031-06-15"
    else:
        fields.update(startsAt="2031-06-15T09:00:00+08:00", endsAt="2031-06-15T10:00:00+08:00")
    review = {
        "candidateVersion": pending["candidateVersion"],
        "targetType": kind,
        "workspaceId": workspace,
        "fields": fields,
    }
    key = {**headers, "Idempotency-Key": str(uuid4())}
    response = await api_client.post(url + ":accept", headers=key, json=review)
    assert response.status_code == 200, response.text
    replay = await api_client.post(url + ":accept", headers=key, json=review)
    assert replay.json() == response.json()
    accepted = (await api_client.get(url, headers=headers)).json()
    target = response.json()[kind.lower()]["id"]
    assert accepted["status"] == "ACCEPTED" and accepted[f"target{kind.title()}Id"] == target
    read = await api_client.get(f"/api/v1/{kind.lower()}s/{target}", headers=headers)
    assert read.status_code == 200, read.text
    assert read.json()["workspaceId"] == workspace
    assert read.json()["title"] == fields["title"]
    assert read.json()["description"] == fields["description"]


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
        {"sourceType": "QQ"},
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


async def test_confirmed_text_is_private_and_versioned(api_client, selection, register_user):
    path, h, batch = selection
    url = path + ":ingest"
    record = batch["records"][0]
    record["content"] = "😀" * 4000
    first = await api_client.post(url, headers=h, json=batch)
    assert first.status_code == 200
    assert (await api_client.post(url, headers=h, json=batch)).json() == first.json()
    (identifier,) = first.json()["candidateIds"]
    detail = INBOX + "/" + identifier
    other = (await register_user("foreign@example.com"))["headers"]
    assert (await api_client.get(detail, headers=other)).status_code == 404
    assert not (await api_client.get(INBOX, headers=other)).json()["items"]
    one = (await api_client.get(detail, headers=h)).json()
    assert one["originalText"] == record["content"]
    assert one["sourceMessageId"] == record["messageId"] and one["title"] == record["title"]
    assert one["fields"] == {"title": record["title"]}
    record["content"] = " 第一行\u2028附件 https://example.com/link?token=private-test "
    assert (await api_client.post(url, headers=h, json=batch)).json()[
        "code"
    ] == "OPERATION_ID_REUSED"
    fresh = {**h, "Idempotency-Key": str(uuid4())}
    second = await api_client.post(url, headers=fresh, json=batch)
    (next_id,) = second.json()["candidateIds"]
    assert next_id != identifier
    two = (await api_client.get(INBOX + "/" + next_id, headers=h)).json()
    assert two["sourceRecordKey"] == one["sourceRecordKey"]
    assert two["sourceVersion"] != one["sourceVersion"]
    assert two["originalText"] == " 第一行\u2028附件 https://example.com/link "
    assert "private-test" not in str(two)
    for row in (await api_client.get(INBOX, headers=h)).json()["items"]:
        assert "originalText" not in row
        for key in ("senderName", "groupId", "senderId", "sourceMessageId", "attachments"):
            assert row[key] == one[key]


async def test_empty_content_legacy_digest_and_invalid_batch(api_client, selection):
    path, h, batch = selection
    record = batch["records"][0]
    url = path + ":ingest"
    for content in (
        "😀" * 4001,
        " " * 4001,
        "\0",
        "\t",
        "\r\n",
        "text\x7f",
        "\x85",
        3,
        {},
        r"位置 C:\private-test\a",
        "D:/private-test",
        r"\\server\share",
        "file:///home/a",
        "/etc/private-test",
        "参见：/home/name/doc",
        "%43%3A%5Cprivate-test",
        "<b>test</b>",
    ):
        data = {**batch, "records": [record, dict(record, messageId="m2", content=content)]}
        rejected = await api_client.post(url, headers=h, json=data)
        assert rejected.status_code == 422, repr(content)[:24]
        assert "private-test" not in rejected.text
    for change in ({"messageId": "../x"}, {"title": "D:/x"}, {"senderName": r"\\server\a"}):
        data = {**batch, "records": [{**record, **change}]}
        assert (await api_client.post(url, headers=h, json=data)).status_code == 422
    assert not (await api_client.get(INBOX, headers=h)).json()["items"]
    res = await api_client.post(url, headers=h, json=batch)
    assert res.status_code == 200
    for value in (None, "", " \u3000 "):
        record["content"] = value
        fresh = h if value is None else {**h, "Idempotency-Key": str(uuid4())}
        assert (await api_client.post(url, headers=fresh, json=batch)).json() == res.json()
    item = (await api_client.get(INBOX + "/" + res.json()["candidateIds"][0], headers=h)).json()
    assert item["originalText"] == record["title"]


async def test_legacy_locator_requires_original_identity(api_client, api_app, selection):
    from uuid import UUID

    from kaixu_api.modules.intake.models import Candidate

    path, h, batch = selection
    response = await api_client.post(path + ":ingest", headers=h, json=batch)
    (identifier,) = response.json()["candidateIds"]
    url = INBOX + "/" + identifier
    for previous, expected in ((None, None), ("wrong", None), ("m1", "m1")):
        async with api_app.state.db.session_factory().begin() as db:
            row = await db.get(Candidate, UUID(identifier))
            meta = row.fields["_kaixu_intake"].copy()
            meta.pop("sourceMessageId", None)
            meta["messageId"] = previous
            row.fields = {**row.fields, "_kaixu_intake": meta}
        detail = (await api_client.get(url, headers=h)).json()
        assert detail["sourceMessageId"] == expected and detail["title"]


async def test_wechat_contract_and_openapi(api_client, api_app, register_user):
    fixture = json.loads(EXAMPLES.with_name("81-candidate-files.json").read_text("utf-8"))
    h = (await register_user("wechat@example.com"))["headers"]
    batch = fixture["ingest"]
    batch["records"][0]["occurredAt"] = (datetime.now(UTC) - timedelta(seconds=30)).isoformat()
    source = {
        "sourceType": "WECHAT",
        "externalAccountId": "example",
        "displayName": "demo",
        "scope": {"groupIds": ["g1"], "memberIds": ["u1"]},
    }
    path = SOURCES + "/" + (await api_client.post(SOURCES, headers=h, json=source)).json()["id"]
    result = await api_client.post(
        path + ":ingest", headers={**h, "Idempotency-Key": str(uuid4())}, json=batch
    )
    (identifier,) = result.json()["candidateIds"]
    row = (await api_client.get(INBOX + "/" + identifier, headers=h)).json()
    for key in (
        "originalText",
        "title",
        "senderId",
        "groupId",
        "senderName",
        "sourceMessageId",
        "attachments",
    ):
        assert row[key] == fixture["wechatDetail"][key]
    assert (await api_client.get(path + "/files/42", headers=h)).status_code == 404
    doc = api_app.openapi()
    schema = doc["paths"][SOURCES + "/{sourceId}:ingest"]["post"]
    assert "422" in schema["responses"]
    fields = schema["requestBody"]["content"]["application/json"]["schema"]["properties"]
    assert fields["confirmed"]["const"] is True
    assert fields["records"]["items"]["properties"]["content"]["anyOf"][0]["maxLength"] == 4000
    assert "sourceMessageId" in doc["components"]["schemas"]["CandidateSummary"]["properties"]
    route = doc["paths"][SOURCES + "/{sourceId}/files/{fileId}"]["get"]
    assert set(route["responses"]["200"]["content"]) == {"application/octet-stream"}


async def test_new_local_binding_cannot_expand_confirmed_ingest(api_client, selection):
    path, headers, batch = selection
    case = EXAMPLES.with_name("120-workspace-source-feeds.json")
    sample = json.loads(case.read_text("utf8"))["wechat"]["confirmedIngestDenied"]
    saved = (await api_client.get(path + "/status", headers=headers)).json()
    assert saved["scope"] == sample["savedScope"]
    request = sample["request"]
    request["records"][0]["occurredAt"] = batch["records"][0]["occurredAt"]
    other = dict(batch["records"][0], senderId="30002")
    for denied in (request, dict(batch, days=8), dict(batch, records=[other])):
        response = await api_client.post(path + ":ingest", headers=headers, json=denied)
        assert response.status_code == sample["status"]
        assert response.json()["code"] == sample["code"]
    invalid = await api_client.post(
        path + ":ingest", headers=headers, json=dict(batch, allMembers=True)
    )
    assert invalid.status_code == 422
    assert (await api_client.get(INBOX, headers=headers)).json()["items"] == []


async def test_workspace_selection_imports_reviewed_messages_from_two_groups(api_client, selection):
    path, headers, batch = selection
    scope = {"groupIds": [], "memberIds": [], "workspaceSelection": ["confirmed"]}
    updated = await api_client.patch(path, headers=headers, json={"scope": scope})
    assert updated.status_code == 200
    for group in ("group-a", "group-b"):
        request = {**batch, "groupId": group}
        sent = await api_client.post(
            path + ":ingest", headers={**headers, "Idempotency-Key": str(uuid4())}, json=request
        )
        assert sent.status_code in (200, 201), sent.text
    for change in ({"externalAccountId": "other"}, {"days": 90}, {"confirmed": False}):
        rejected = await api_client.post(
            path + ":ingest", headers={**headers, "Idempotency-Key": str(uuid4())},
            json={**batch, **change},
        )
        assert rejected.status_code in (400, 403, 422)
