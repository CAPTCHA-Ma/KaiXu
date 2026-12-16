"""#81 来源契约、失败恢复、并发取消与隔离。所有来源响应均为合成数据。"""

import asyncio
import base64
from uuid import UUID, uuid4

import httpx
import pytest
from pydantic import ValidationError

from kaixu_api.jobs import retrieve
from kaixu_api.modules.intake.models import Candidate, Credential
from kaixu_api.modules.intake.schemas import SourceRecord
from kaixu_api.modules.intake.service import project

BASE = "/api/v1"
SOURCES = BASE + "/sources"
CANDIDATES = BASE + "/candidates"
DEMO = {"sourceType": "CANVAS", "externalAccountId": "kaixu-test:demo", "displayName": "联调"}
REAL = dict(DEMO, externalAccountId="student")


@pytest.fixture
async def owner(api_app, register_user):
    api_app.state.settings.test_source_enabled = True
    return (await register_user("intake@example.com"))["headers"]


async def create(client, headers, data=DEMO):
    response = await client.post(SOURCES, headers=headers, json=data)
    assert response.status_code == 201, response.text
    body = response.json()
    assert body["sourceId"] == body["id"]
    return SOURCES + "/" + body["id"]


async def run_job(client, headers, path, scenario=None):
    if scenario:
        response = await client.patch(
            path, headers=headers, json={"scope": {"scenario": [scenario]}}
        )
        assert response.status_code == 200, response.text
    queued = await client.post(path + ":retrieve", headers=headers)
    assert queued.status_code == 202 and queued.json()["jobStatus"] == "RUNNING", queued.text
    status = (await client.get(path + "/status", headers=headers)).json()
    assert status["jobId"] is None and status["updatedAt"]
    return status


async def test_candidate_contract_and_retry(api_client, owner):
    c, h = api_client, owner
    path = await create(c, h)
    initial = await run_job(c, h, path)
    assert initial["isTest"] and initial["lastSuccessAt"] and not initial["retryable"]
    listing = CANDIDATES + "?sourceId=" + initial["sourceId"]
    first = (await c.get(listing, headers=h)).json()["items"][0]
    detail = (await c.get(CANDIDATES + "/" + first["candidateId"], headers=h)).json()
    assert detail.items() >= first.items()
    assert detail["candidateId"] == detail["id"]
    assert detail["candidateVersion"] == detail["version"] == 1
    assert detail["isTest"] and detail["sourceType"] == "CANVAS"
    assert detail["sourceRecordId"] == "a1" and detail["sourceVersion"] == "1"
    assert len(detail["sourceRecordKey"]) == 64
    assert detail["occurredAt"] == "2031-05-01T09:00:00+08:00"
    assert detail["occurredDate"] is None and detail["receivedAt"].endswith("+08:00")
    assert detail["originalText"].endswith("请阅读附件。")
    assert detail["attachments"][0]["fileName"] == "实验.pdf"
    assert set(detail["fields"]) == {"title", "deadlineAt"}
    assert (await c.patch(path, headers=h, json={"displayName": "改名"})).status_code == 200
    same = await run_job(c, h, path)
    assert (await c.get(listing, headers=h)).json()["items"] == [first]
    for scenario, code in (
        ("unavailable", "SOURCE_UNAVAILABLE"),
        ("unauthorized", "SOURCE_AUTH_FAILED"),
    ):
        failed = await run_job(c, h, path, scenario)
        assert failed["lastErrorCode"] == code and failed["lastErrorMessage"]
        assert failed["lastSuccessAt"] == same["lastSuccessAt"]
        assert failed["retryable"] and failed["jobStatus"] == "FAILED"
    success = await run_job(c, h, path, "updated")
    assert success["lastSuccessAt"] > same["lastSuccessAt"] and success["lastErrorCode"] is None
    page = (await c.get(listing + "&limit=1", headers=h)).json()
    new = page["items"][0]
    assert new["sourceRecordKey"] == first["sourceRecordKey"] and new["sourceVersion"] == "2"
    assert page["hasMore"] and new["id"] != first["id"]
    old = (await c.get(listing + "&cursor=" + page["nextCursor"], headers=h)).json()
    assert old["items"][0]["status"] == "SUPERSEDED" and not old["hasMore"]


async def test_scope_and_paging(api_client, owner, register_user):
    c, h = api_client, owner
    other = (await register_user("intake-other@example.com"))["headers"]
    keys = set()
    for headers, data in [
        (h, DEMO),
        (h, dict(DEMO, sourceType="QQ")),
        (h, dict(DEMO, externalAccountId="kaixu-test:b")),
        (other, DEMO),
    ]:
        path = await create(c, headers, data)
        state = await run_job(c, headers, path)
        row = (await c.get(CANDIDATES + "?sourceId=" + state["sourceId"], headers=headers)).json()
        keys.add(row["items"][0]["sourceRecordKey"])
    assert len(keys) == 4
    assert (
        await c.post(path + ":cancel", json={"jobId": str(uuid4())}, headers=h)
    ).status_code == 404
    assert (await c.get(path + "/status", headers=h)).status_code == 404
    one = (await c.get(SOURCES + "?limit=1", headers=h)).json()
    url = SOURCES + "?cursor=" + one["nextCursor"]
    assert (await c.get(url, headers=other)).status_code == 400
    rest = (await c.get(url, headers=h)).json()
    assert len(rest["items"]) == 2 and not rest["hasMore"]
    assert one["items"][0] not in rest["items"]


@pytest.mark.parametrize("action", ["cancel", "pause", "revoke", "patch"])
async def test_late_job(api_app, api_client, owner, monkeypatch, action):
    c, h = api_client, owner
    settings = api_app.state.settings
    settings.source_endpoints = {"CANVAS": "https://school.example/feed"}
    settings.credential_master_key = base64.b64encode(b"x" * 32).decode()
    path = await create(c, h, dict(REAL, credential="temporary"))
    started, release = asyncio.Event(), asyncio.Event()

    async def fetch(*args, **kwargs):
        started.set()
        await release.wait()
        return [SourceRecord(recordId="late", version="1", fields={"title": "late"})]

    monkeypatch.setattr(retrieve, "fetch_records", fetch)
    job = asyncio.create_task(c.post(path + ":retrieve", headers=h))
    await asyncio.wait_for(started.wait(), 10)
    try:
        state = (await c.get(path + "/status", headers=h)).json()
        identifier = state["jobId"]
        assert identifier and state["jobStatus"] == "RUNNING"
        if action == "patch":
            result = await c.patch(path, headers=h, json={"displayName": "改名"})
        else:
            result = await c.post(path + ":" + action, headers=h, json={"jobId": identifier})
        assert result.status_code == 200 and result.json()["jobId"] is None
        if action == "cancel":
            assert result.json()["cancelledJobId"] == identifier
        if action == "pause":
            assert (await c.post(path + ":retrieve", headers=h)).status_code == 409
            assert (await c.post(path + ":resume", headers=h)).json()["status"] == "CONNECTED"
    finally:
        release.set()
        await job
    assert not (await c.get(CANDIDATES, headers=h)).json()["items"]
    async with api_app.state.db.session_factory()() as db:
        cred = await db.get(Credential, UUID(state["sourceId"]))
        assert (cred is None) == (action == "revoke")


async def test_cancel_bound_to_current_job(api_app, api_client, owner, monkeypatch):
    c, h = api_client, owner
    path = await create(c, h)
    previous = await run_job(c, h, path)
    started, release = asyncio.Event(), asyncio.Event()

    async def delayed(*args, **kwargs):
        started.set()
        await release.wait()
        raise TimeoutError

    monkeypatch.setattr(retrieve, "fetch_records", delayed)
    jobs = []
    try:
        old = None
        for _ in range(2):
            started.clear()
            jobs.append(asyncio.create_task(c.post(path + ":retrieve", headers=h)))
            await asyncio.wait_for(started.wait(), 10)
            status = (await c.get(path + "/status", headers=h)).json()
            current = {"jobId": status["jobId"]}
            if old:
                assert old != current
                assert (await c.post(path + ":cancel", headers=h, json=old)).status_code == 409
            cancelled = (await c.post(path + ":cancel", headers=h, json=current)).json()
            assert cancelled["jobStatus"] == "IDLE"
            old = current
    finally:
        release.set()
        await asyncio.gather(*jobs)
    final = (await c.get(path + "/status", headers=h)).json()
    assert final["status"] == "CONNECTED" and not final["lastErrorCode"]
    assert final["lastSuccessAt"] == previous["lastSuccessAt"]
    assert len((await c.get(CANDIDATES, headers=h)).json()["items"]) == 1


async def test_disabled_and_blocked(api_client, api_app, owner):
    c, h = api_client, owner
    settings = api_app.state.settings
    settings.test_source_enabled = False
    assert (await c.post(SOURCES, headers=h, json=DEMO)).status_code == 503
    settings.env = "production"
    settings.test_source_enabled = True
    assert (await c.post(SOURCES, headers=h, json=DEMO)).status_code == 503
    settings.env = "test"
    settings.source_endpoints = {"CANVAS": "http://invalid.example"}
    for kind in ("CANVAS", "WECHAT", "QQ"):
        path = await create(c, h, dict(REAL, sourceType=kind))
        failed = await c.post(path + ":retrieve", headers=h)
        assert failed.status_code == 503
        code = "SOURCE_NOT_CONFIGURED" if kind == "CANVAS" else "SOURCE_BLOCKED"
        assert failed.json()["code"] == code
        status = (await c.get(path + "/status", headers=h)).json()
        assert status["lastErrorCode"] == code and status["lastErrorMessage"]
        assert status["retryable"] == (kind == "CANVAS")


@pytest.mark.parametrize("status", [401, 403, 503])
async def test_http_errors(api_app, api_client, owner, monkeypatch, status):
    api_app.state.settings.source_endpoints = {"CANVAS": "https://school.example/feed"}
    path = await create(api_client, owner, REAL)
    client = httpx.AsyncClient
    transport = httpx.MockTransport(lambda _: httpx.Response(status, text="sensitive error"))
    monkeypatch.setattr(httpx, "AsyncClient", lambda **kw: client(transport=transport, **kw))
    failed = await run_job(api_client, owner, path)
    assert failed["lastErrorCode"] == (
        "SOURCE_UNAVAILABLE" if status == 503 else "SOURCE_AUTH_FAILED"
    )
    assert "sensitive error" not in str(failed)


def test_old_data_and_metadata_validation():
    legacy = {"title": "legacy", "_kaixu_intake": {"other": 1}}
    row = Candidate(
        user_id=uuid4(),
        fields=legacy,
        source_type="CANVAS",
        external_record_id="123",
        external_account_id="old",
    )
    assert project(row)["fields"] == legacy and project(row)["attachments"] == []
    data = {"recordId": "1", "version": "a", "fields": {"title": "t"}}
    for extra in (
        {"attachments": [{"fileName": "a", "workspaceId": str(uuid4())}]},
        {"fields": {"title": "t", "workspaceId": str(uuid4())}},
        {"fields": legacy},
        {"occurredAt": "2031-05-01T08:00:00"},
        {"occurredAt": 0},
        {"occurredDate": "2031-05-01T00:00:00Z"},
        {"occurredDate": "2031-05-01", "occurredAt": "2031-05-01T08:00:00Z"},
    ):
        with pytest.raises(ValidationError):
            SourceRecord.model_validate({**data, **extra})
    assert SourceRecord(**data, originalText=" text ").original_text == " text "
