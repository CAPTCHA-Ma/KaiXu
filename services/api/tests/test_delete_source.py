"""在启用外键的 SQLite 或已迁移的独立 K12_TEST_DATABASE_URL 上运行。"""

import asyncio
import base64
import os
import secrets
from uuid import UUID, uuid4

import pytest
from sqlalchemy import event, text

from kaixu_api.jobs import retrieve
from kaixu_api.main import create_app
from kaixu_api.modules.intake.models import Credential, Source
from kaixu_api.modules.intake.schemas import SourceRecord

SOURCES = "/api/v1/sources"
INBOX = "/api/v1/candidates"


@pytest.fixture
async def api_app(api_app):
    settings = api_app.state.settings
    settings.credential_master_key = base64.b64encode(secrets.token_bytes(32)).decode()
    settings.source_endpoints = {"CANVAS": "https://adapter.example/feed"}
    url = os.environ.get("K12_TEST_DATABASE_URL")
    if url:
        app = create_app(settings.model_copy(update={"database_url": url}))
        async with app.router.lifespan_context(app):
            yield app
    else:
        engine = api_app.state.db.session_factory().kw["bind"]

        @event.listens_for(engine.sync_engine, "connect")
        def enforce_fk(connection, _):
            connection.execute("PRAGMA foreign_keys=ON")

        async with engine.connect() as conn:
            assert await conn.scalar(text("PRAGMA foreign_keys")) == 1
        yield api_app


@pytest.fixture
async def owner(register_user):
    return (await register_user(f"{uuid4()}@example.com"))["headers"]


async def connect(client, headers, account="demo"):
    request = {
        "sourceType": "CANVAS",
        "externalAccountId": account,
        "displayName": "合成",
        "credential": secrets.token_urlsafe(),
    }
    response = await client.post(SOURCES, headers=headers, json=request)
    assert response.status_code == 201 and response.json()["hasCredential"]
    return response.json()["id"]


def record(name, version="1"):
    return SourceRecord(recordId=name, version=version, fields={"title": name + version})


async def test_detach_history_review_and_reconnect(
    api_app, api_client, owner, register_user, monkeypatch
):
    c = api_client
    other = (await register_user(f"{uuid4()}@example.com"))["headers"]
    sid = await connect(c, owner)
    path = f"{SOURCES}/{sid}"
    spare = await connect(c, owner, "spare")
    theirs = await connect(c, other)
    rows = [record("a"), record("b"), record("c")]

    async def fetch(*args):
        return rows

    monkeypatch.setattr(retrieve, "fetch_records", fetch)
    for source, headers in ((sid, owner), (theirs, other)):
        assert (await c.post(f"{SOURCES}/{source}:retrieve", headers=headers)).status_code == 202

    async def inbox(headers=owner, **params):
        return (await c.get(INBOX, headers=headers, params=params)).json()

    async def review(item, action, key=None):
        req = {"candidateVersion": item["candidateVersion"]}
        if action == "accept":
            req.update(targetType="TASK", fields={"title": item["title"]})
        result = await c.post(
            f"{INBOX}/{item['id']}:{action}",
            json=req,
            headers={**owner, "Idempotency-Key": str(key or uuid4())},
        )
        assert result.status_code == 200
        return result.json()

    before_other = await inbox(other)
    items = {i["sourceRecordId"]: i for i in (await inbox(sourceId=sid))["items"]}
    task = (await review(items["a"], "accept"))["task"]
    ignore_key = uuid4()
    ignored = await review(items["b"], "ignore", ignore_key)
    rows[:] = [record("a", "2"), record("c", "2")]
    await c.post(path + ":retrieve", headers=owner)
    before = (await inbox())["items"]
    assert {i["status"] for i in before} == {
        "ACCEPTED",
        "IGNORED",
        "PENDING",
        "SUPERSEDED",
        "NEEDS_REVIEW",
    }
    cursor = (await inbox(limit=1))["nextCursor"]
    filtered = (await inbox(limit=1, sourceId=sid))["nextCursor"]
    sources = (await c.get(SOURCES, params={"limit": 1}, headers=owner)).json()
    assert sources["items"][0]["id"] == sid
    assert (await c.delete(path)).status_code == 401
    denied = await c.delete(path, headers=other)
    assert denied.status_code == 404 and denied.json()["code"] == "NOT_FOUND"
    assert (await c.get(path + "/status", headers=owner)).json()["hasCredential"]
    removed = await c.delete(path, headers=owner)
    assert removed.status_code == 204 and not removed.content
    assert (await c.delete(path, headers=owner)).status_code == 404
    assert (await c.get(path + "/status", headers=owner)).status_code == 404
    async with api_app.state.db.session_factory()() as db:
        assert await db.get(Source, UUID(sid)) is None
        assert await db.get(Credential, UUID(sid)) is None
        assert await db.get(Credential, UUID(theirs)) is not None
    remaining = await c.get(SOURCES, headers=owner, params={"cursor": sources["nextCursor"]})
    assert [s["id"] for s in remaining.json()["items"]] == [spare]
    assert await inbox(other) == before_other
    assert await review(items["b"], "ignore", ignore_key) == {**ignored, "sourceId": None}
    assert not (await inbox(sourceId=sid, cursor=filtered))["items"]
    assert (await c.get(INBOX, headers=owner, params={"cursor": filtered})).status_code == 400
    assert (await c.get(INBOX, headers=other, params={"cursor": cursor})).status_code == 400
    expected = [{**i, "sourceId": None} for i in before]
    assert (await inbox())["items"] == expected
    assert (await inbox(cursor=cursor))["items"] == expected[1:]
    for item in expected:
        url = f"{INBOX}/{item['id']}"
        assert (await c.get(url, headers=owner)).json().items() >= item.items()
        assert (await c.get(url, headers=other)).status_code == 404
    task_path = f"/api/v1/tasks/{task['id']}"
    assert (await c.get(task_path, headers=owner)).json()["title"] == "a1"
    pending = next(i for i in expected if i["status"] == "PENDING")
    assert (await review(pending, "accept"))["task"]["id"] != task["id"]
    change = next(i for i in expected if i["status"] == "NEEDS_REVIEW")
    decided = await c.post(
        f"{INBOX}/{change['id']}/field-decisions",
        headers={**owner, "Idempotency-Key": str(uuid4())},
        json={
            "candidateVersion": change["version"],
            "targetVersion": task["version"],
            "decisions": {"title": "ACCEPT"},
        },
    )
    assert decided.status_code == 200 and decided.json()["sourceId"] is None
    assert (await c.get(task_path, headers=owner)).json()["title"] == "a2"
    new = await connect(c, owner)
    assert new != sid
    await c.post(f"{SOURCES}/{new}:retrieve", headers=owner)
    current = (await inbox(sourceId=new))["items"]
    assert {i["id"] for i in current} == {pending["id"], change["id"]}
    assert all(i["status"] == "ACCEPTED" for i in current)
    assert len((await inbox())["items"]) == len(before)
    rows[:] = [record("a", "3")]
    await c.post(f"{SOURCES}/{new}:retrieve", headers=owner)
    latest = (await inbox(sourceId=new))["items"][0]
    assert latest["type"] == "FIELD_CHANGE" and latest["targetTaskId"] == task["id"]
    assert latest["sourceRecordKey"] == items["a"]["sourceRecordKey"]


@pytest.mark.parametrize("fail", [False, True])
async def test_deleted_job_cannot_write_back(api_client, owner, monkeypatch, fail):
    c = api_client
    path = SOURCES + "/" + await connect(c, owner)
    started, release = asyncio.Event(), asyncio.Event()
    checks = []

    async def late(settings, source, credential, active, warnings):
        started.set()
        await release.wait()
        checks.append(await active())
        if fail:
            raise TimeoutError
        return [record("late")]

    monkeypatch.setattr(retrieve, "fetch_records", late)
    job = asyncio.create_task(c.post(path + ":retrieve", headers=owner))
    try:
        await asyncio.wait_for(started.wait(), 10)
        assert (await c.get(path + "/status", headers=owner)).json()["jobId"]
        assert (await c.delete(path, headers=owner)).status_code == 204
        new = SOURCES + "/" + await connect(c, owner)
        state = (await c.get(new + "/status", headers=owner)).json()
    finally:
        release.set()
        await job
    assert checks == [False]
    assert (await c.get(new + "/status", headers=owner)).json() == state
    assert not (await c.get(INBOX, headers=owner)).json()["items"]
    assert (await c.post(new + ":revoke", headers=owner)).status_code == 200
    assert (await c.delete(new, headers=owner)).status_code == 204
