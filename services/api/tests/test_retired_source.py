"""#115 用临时库模拟升级前的记录，经正常 API 验证历史兼容与下线边界。"""

import hashlib
import json
from datetime import UTC, datetime
from pathlib import Path
from uuid import UUID, uuid4

import pytest

from kaixu_api.core.config import Settings
from kaixu_api.core.errors import AppError
from kaixu_api.core.online import reserve
from kaixu_api.jobs import retrieve
from kaixu_api.modules.intake.models import Candidate, Credential, Source
from kaixu_api.modules.intake.service import ingest

SOURCES = "/api/v1/sources"
INBOX = "/api/v1/candidates"
SID = UUID("00000000-0000-4000-8000-000000000115")
CID = UUID("00000000-0000-4000-8000-000000000116")
PATH = f"{SOURCES}/{SID}"
DETAIL = f"{INBOX}/{CID}"
EXAMPLES = Path(__file__).parents[3] / "contracts/examples"
STAMP = datetime(2026, 12, 16, 1, tzinfo=UTC)


@pytest.fixture
async def legacy(api_app, register_user):
    owner = await register_user("history@example.com")
    user_id = UUID(owner["user"]["id"])
    headers = {**owner["headers"], "Idempotency-Key": str(uuid4()), "X-Request-Id": "example-115"}
    fixture = json.loads((EXAMPLES / "81-local-bridge.json").read_text("utf-8"))
    batch = {**fixture["ingest"]["request"], "sourceType": "QQ"}
    record = batch["records"][0]
    group = batch["groupId"]
    identity = json.dumps([group, record["messageId"]]).encode()
    source = Source(
        id=SID,
        user_id=user_id,
        source_type="QQ",
        external_account_id=batch["externalAccountId"],
        display_name="历史来源示例",
        scope=fixture["create"]["scope"],
        job_id=uuid4(),
        queued_at=datetime.now(UTC),
        last_success_at=STAMP,
        updated_at=STAMP,
    )
    candidate = Candidate(
        id=CID,
        user_id=user_id,
        source_type="QQ",
        external_account_id=source.external_account_id,
        source_connection_id=SID,
        external_record_id="message:" + hashlib.sha256(identity).hexdigest(),
        original_text="合成正文，详见练习附件。",
        created_at=STAMP,
        fields={
            "title": record["title"],
            "_kaixu_intake": {
                "schema": "intake-v1",
                "groupId": group,
                "sourceMessageId": record["messageId"],
                "senderId": record["senderId"],
                "senderName": record["senderName"],
                "occurredAt": record["occurredAt"],
                "attachments": record["attachments"],
            },
        },
    )
    async with api_app.state.db.session_factory().begin() as db:
        db.add(source)
        await db.flush()
        db.add(Credential(source_connection_id=SID, nonce=b"synthetic", ciphertext=b"opaque"))
        db.add(candidate)
        receipt = await reserve(
            db, user_id, UUID(headers["Idempotency-Key"]), f"ingest:{SID}", batch
        )
        receipt.result = {"candidateIds": [str(CID)]}
    return headers, source, batch


async def test_history_deletion_and_contract(api_client, api_app, legacy):
    headers, source, _ = legacy

    async def read(path, status=200):
        response = await api_client.get(path, headers=headers)
        assert response.status_code == status, response.text
        return response.json()

    async def snapshot(deleted=False):
        return {
            "sources": await read(SOURCES),
            "sourceStatus": await read(PATH + "/status", 404 if deleted else 200),
            "candidates": await read(INBOX),
            "candidateDetail": await read(DETAIL),
            "filteredCandidates": await read(f"{INBOX}?sourceId={SID}"),
        }

    before = await snapshot()
    status = before["sourceStatus"]
    assert before["sources"]["items"] == [status]
    assert status["sourceType"] == "QQ" and status["hasCredential"]
    assert not status["retryable"] and status["jobId"] is None and status["jobStatus"] == "IDLE"
    assert before["candidates"] == before["filteredCandidates"]
    detail = before["candidateDetail"]
    assert detail["sourceType"] == "QQ" and detail["sourceId"] == str(SID)
    assert detail["sourceMessageId"] == "m1" and detail["attachments"]
    response = await api_client.delete(PATH, headers=headers)
    assert response.status_code == 204 and response.content == b""
    after = await snapshot(deleted=True)
    assert not after["sources"]["items"] and not after["filteredCandidates"]["items"]
    assert after["candidateDetail"] == {**detail, "sourceId": None}
    assert after["candidates"]["items"] == [{**before["candidates"]["items"][0], "sourceId": None}]
    factory = api_app.state.db.session_factory()
    await retrieve.retrieve(factory, api_app.state.settings, SID, source.job_id)
    async with factory() as db:
        assert await db.get(Credential, SID) is None and await db.get(Source, SID) is None
    actual = {"before": before, "delete": {"status": 204, "body": ""}, "after": after}
    examples = EXAMPLES / "115-retired-source.json"
    # 注册生成随机用户 ID，来源稳定键含该 ID。其余字段与真实响应逐项核对。
    frozen = examples.read_text("utf-8")
    sample_key = json.loads(frozen)["before"]["candidateDetail"]["sourceRecordKey"]
    assert len(detail["sourceRecordKey"]) == len(sample_key) == 64
    assert actual == json.loads(frozen.replace(sample_key, detail["sourceRecordKey"]))


async def test_confirmed_task_survives_delete(api_client, legacy):
    h, _, _ = legacy
    accepted = await api_client.post(
        DETAIL + ":accept",
        headers={**h, "Idempotency-Key": str(uuid4())},
        json={"candidateVersion": 1, "targetType": "TASK", "fields": {"title": "保留事项"}},
    )
    assert accepted.status_code == 200, accepted.text
    task_id = accepted.json()["task"]["id"]
    assert (await api_client.delete(PATH, headers=h)).status_code == 204
    history = (await api_client.get(DETAIL, headers=h)).json()
    assert history["status"] == "ACCEPTED" and history["targetTaskId"] == task_id
    task = await api_client.get("/api/v1/tasks/" + task_id, headers=h)
    assert task.status_code == 200 and task.json()["title"] == "保留事项"


async def test_reject_create_and_replay(api_app, api_client, legacy, register_user, monkeypatch):
    h, source, batch = legacy
    settings = api_app.state.settings

    for account in ("10001", "kaixu-test:old"):
        create = {"sourceType": "QQ", "externalAccountId": account, "displayName": "历史"}
        response = await api_client.post(SOURCES, headers=h, json=create)
        assert response.status_code == 422 and response.json()["code"] == "VALIDATION_FAILED"
        assert (await api_client.post(SOURCES, json=create)).status_code == 401
    fresh = {**h, "Idempotency-Key": str(uuid4())}
    assert (await api_client.post(PATH + ":ingest", headers=fresh, json=batch)).status_code == 422
    other = {**h, **(await register_user("other@example.com"))["headers"]}
    for method, suffix, body in [
        ("PATCH", "", {"displayName": "更名"}),
        ("PATCH", "", {"credential": "synthetic"}),
        ("PATCH", "", {"scope": {}}),
        ("GET", "/courses", None),
        ("POST", ":pause", None),
        ("POST", ":resume", None),
        ("POST", ":revoke", None),
        ("POST", ":cancel", {"jobId": str(source.job_id)}),
        ("POST", ":retrieve", None),
        ("POST", ":ingest", batch),
        ("POST", ":ingest", {**batch, "sourceType": "WECHAT"}),
    ]:
        url = PATH + suffix
        denied = await api_client.request(method, url, headers=h, json=body)
        assert denied.status_code == 422 and denied.json()["code"] == "VALIDATION_FAILED"
        assert (await api_client.request(method, url, headers=other, json=body)).status_code == 404
        assert (await api_client.request(method, url, json=body)).status_code == 401
    assert (await api_client.get(PATH + "/files/42", headers=h)).status_code == 404
    for path in (PATH + "/status", DETAIL):
        assert (await api_client.get(path, headers=other)).status_code == 404
    for path in (SOURCES, INBOX):
        assert not (await api_client.get(path, headers=other)).json()["items"]
    assert (await api_client.delete(PATH, headers=other)).status_code == 404
    factory = api_app.state.db.session_factory()
    monkeypatch.setattr(retrieve, "fetch_records", lambda *_: pytest.fail("旧任务不能拉取"))
    await retrieve.retrieve(factory, settings, SID, source.job_id)
    async with factory() as db:
        current = await db.get(Source, SID)
        assert current.version == source.version and current.job_id == source.job_id
        assert (await db.get(Credential, SID)).ciphertext == b"opaque"
        with pytest.raises(AppError) as rejected:
            await ingest(db, source.user_id, "QQ", source.external_account_id, [], SID)
        assert rejected.value.status_code == 422
    assert len((await api_client.get(INBOX, headers=h)).json()["items"]) == 1


def test_old_settings_cannot_activate_retrieval(monkeypatch):
    monkeypatch.setenv("KAIXU_QQ_EVENT_ENDPOINT", "https://retired.example/events")
    monkeypatch.setenv("KAIXU_SOURCE_ENDPOINTS", '{"QQ":"https://retired.example/feed"}')
    settings = Settings(_env_file=None, env="test", test_source_enabled=True)
    assert "https://retired.example/events" not in settings.model_dump().values()
    for account in ("10001", "kaixu-test:old"):
        with pytest.raises(AppError) as blocked:
            retrieve.endpoint(settings, "QQ", account)
        assert blocked.value.code == "SOURCE_BLOCKED"


async def test_source_type_openapi(api_app):
    doc = api_app.openapi()
    source = doc["components"]["schemas"]["SourceCreate"]["properties"]["sourceType"]
    assert set(source["enum"]) == {"CANVAS", "WECHAT", "TIMETABLE"}
    route = doc["paths"][SOURCES + "/{sourceId}:ingest"]["post"]
    content = route["requestBody"]["content"]["application/json"]["schema"]
    assert content["properties"]["sourceType"]["const"] == "WECHAT"
    assert (
        "application/problem+json" in doc["paths"][SOURCES]["post"]["responses"]["422"]["content"]
    )


@pytest.mark.parametrize("state", ["REVOKED", "PAUSED", "ERROR"])
async def test_retired_source_precedes_state_checks(api_app, api_client, legacy, state):
    headers, _, batch = legacy
    async with api_app.state.db.session_factory().begin() as db:
        source = await db.get(Source, SID)
        source.status, source.job_id, source.queued_at = state, None, None
        source.last_error_code = "SOURCE_UNAVAILABLE"
    status = (await api_client.get(PATH + "/status", headers=headers)).json()
    assert status["status"] == state and not status["retryable"]
    for suffix, data in [(":ingest", batch), (":retrieve", None), (":resume", None)]:
        response = await api_client.post(PATH + suffix, headers=headers, json=data)
        assert response.status_code == 422 and response.json()["code"] == "VALIDATION_FAILED"
    deleted = await api_client.delete(PATH, headers=headers)
    assert deleted.status_code == 204 and deleted.content == b""
    replay = await api_client.post(PATH + ":ingest", headers=headers, json=batch)
    assert replay.status_code == 404
