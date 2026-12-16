"""官方字段映射回归。仅 MockTransport，不向来源发出真实请求。"""

import asyncio
import base64
import json
from uuid import uuid4

import httpx
import pytest

from kaixu_api.jobs.qq import group_records

API = "/api/v1"
ORIGIN = "https://canvas.example"
COURSE = "/api/v1/courses/7"


@pytest.fixture
async def connected(api_app, api_client, register_user, monkeypatch):
    settings = api_app.state.settings
    settings.credential_master_key = base64.b64encode(b"x" * 32).decode()
    headers = (await register_user("adapter@example.com"))["headers"]
    client = httpx.AsyncClient

    async def connect(handler, kind="CANVAS", scope=None, token=True):
        if kind == "CANVAS":
            settings.canvas_base_url = ORIGIN
        elif kind == "QQ":
            settings.qq_event_endpoint = "https://qq-relay.example/read"
        else:
            settings.source_endpoints = {kind: "https://adapter.example/read"}
        data = {
            "sourceType": kind,
            "externalAccountId": "demo",
            "displayName": "demo",
            "scope": scope if scope is not None else {"courseIds": ["7"]},
        }
        if token:
            data["credential"] = "mock-credential"
        monkeypatch.setattr(
            httpx, "AsyncClient", lambda **kw: client(transport=httpx.MockTransport(handler), **kw)
        )
        r = await api_client.post(API + "/sources", headers=headers, json=data)
        assert r.status_code == 201 and "mock-credential" not in r.text
        return headers, API + "/sources/" + r.json()["sourceId"]

    return connect


async def retrieve(client, headers, path):
    result = await client.post(path + ":retrieve", headers=headers)
    assert result.status_code == 202, result.text
    return (await client.get(path + "/status", headers=headers)).json()


async def test_canvas_mapping_and_review(api_client, connected):
    calls = []
    revision = 1

    def handler(request):
        calls.append(request.url)
        assert request.method == "GET" and request.url.host == "canvas.example"
        assert request.headers["Authorization"] == "Bearer mock-credential"
        path = request.url.path
        if path == COURSE:
            return httpx.Response(200, json={"id": 7, "name": "课程"})
        if path == COURSE + "/assignments":
            if request.url.params.get("page") == "2":
                return httpx.Response(200, json=[{"id": 15, "name": "测验", "quiz_id": 3}])
            return httpx.Response(
                200,
                json=[
                    {
                        "id": 2,
                        "course_id": 7,
                        "name": f"作业 {revision}",
                        "description": " <b>课程要求</b> ",
                        "due_at": "2031-05-02T00:00:00Z",
                        "created_at": "2031-04-01T08:00:00Z",
                    }
                ],
                headers={"Link": f'<{ORIGIN}{path}?page=2>; rel="next"'},
            )
        if path == COURSE + "/quizzes":
            return httpx.Response(200, json=[{"id": 3, "assignment_id": 15, "title": "测验"}])
        assert path == API + "/announcements"
        assert request.url.params.get("context_codes[]") == "course_7"
        return httpx.Response(
            200,
            json=[
                {
                    "id": 5,
                    "context_code": "course_7",
                    "title": "通知",
                    "message": "课程公告",
                    "posted_at": "2031-04-01T20:00:00Z",
                    "attachments": [
                        {
                            "id": 42,
                            "display_name": "a.pdf",
                            "content-type": "application/pdf",
                            "size": 104,
                            "url": f"https://private.example/{uuid4()}",
                        }
                    ],
                }
            ],
        )

    h, path = await connected(handler)
    c = api_client
    state = await retrieve(c, h, path)
    assert state["lastSuccessAt"] and not state["lastErrorCode"] and len(calls) == 5
    candidates = API + "/candidates"
    items = (await c.get(candidates, headers=h)).json()["items"]
    by_key = {row["sourceRecordId"]: row for row in items}
    assert set(by_key) == {
        "course:7",
        "course:7:assignment:2",
        "course:7:quiz:3",
        "course:7:announcement:5",
    }
    assert "private.example" not in str(items)
    announcement = by_key["course:7:announcement:5"]
    assert announcement["attachments"][0]["sourceAttachmentId"] == "42"
    assert announcement["occurredAt"] == "2031-04-02T04:00:00+08:00"
    old = by_key["course:7:assignment:2"]
    url = candidates + "/" + old["id"]
    row = (await c.get(url, headers=h)).json()
    assert row["originalText"] == " <b>课程要求</b> "
    assert row["fields"]["deadlineAt"] == "2031-05-02T08:00:00+08:00"
    assert "workspaceId" not in row["fields"]
    accepted = await c.post(
        url + ":accept",
        json={
            "candidateVersion": 1,
            "targetType": "TASK",
            "fields": row["fields"],
        },
        headers={**h, "Idempotency-Key": str(uuid4())},
    )
    assert accepted.status_code == 200, accepted.text
    revision = 2
    await retrieve(c, h, path)
    updated = (await c.get(candidates, headers=h)).json()["items"]
    assert len(updated) == 5
    change = (await c.get(candidates + "/" + updated[0]["id"], headers=h)).json()
    assert change["sourceRecordKey"] == old["sourceRecordKey"]
    assert change["sourceVersion"] != old["sourceVersion"]
    assert change["type"] == "FIELD_CHANGE"
    assert change["fieldChanges"] == [{"field": "title", "before": "作业 1", "after": "作业 2"}]


@pytest.mark.parametrize(
    "next_url",
    [
        "https://other.example" + COURSE + "/assignments?page=2",
        "http://canvas.example" + COURSE + "/assignments?page=2",
        ORIGIN + "/api/v1/courses/8/assignments?page=2",
    ],
)
async def test_canvas_refuses_untrusted_pagination(api_client, connected, next_url):
    calls = []

    def handler(request):
        calls.append(request.url)
        if request.url.path == COURSE:
            return httpx.Response(200, json={"id": 7, "name": "课程"})
        return httpx.Response(200, json=[], headers={"Link": f'<{next_url}>; rel="next"'})

    h, path = await connected(handler)
    state = await retrieve(api_client, h, path)
    assert state["lastErrorCode"] == "INVALID_SOURCE_DATA" and len(calls) == 2
    assert not (await api_client.get(API + "/candidates", headers=h)).json()["items"]


@pytest.mark.parametrize(
    "scope,token,code",
    [
        ({}, True, "INVALID_SOURCE_DATA"),
        ({"courseIds": ["../8"]}, True, "INVALID_SOURCE_DATA"),
        ({"courseIds": ["7"]}, False, "SOURCE_AUTH_FAILED"),
    ],
)
async def test_canvas_requires_authorization_and_selection(
    api_client, connected, scope, token, code
):
    calls = []
    h, path = await connected(calls.append, scope=scope, token=token)
    assert (await retrieve(api_client, h, path))["lastErrorCode"] == code
    assert not calls


async def test_cancel_stops_next_page(api_client, connected):
    started, release = asyncio.Event(), asyncio.Event()
    calls = []

    async def handler(request):
        calls.append(request.url)
        started.set()
        await release.wait()
        return httpx.Response(200, json={"id": 7, "name": "课程"})

    h, path = await connected(handler)
    job = asyncio.create_task(retrieve(api_client, h, path))
    await asyncio.wait_for(started.wait(), 10)
    try:
        state = (await api_client.get(path + "/status", headers=h)).json()
        cancel = await api_client.post(path + ":cancel", json={"jobId": state["jobId"]}, headers=h)
        assert cancel.status_code == 200
    finally:
        release.set()
        result = await job
    assert result["jobStatus"] == "IDLE" and len(calls) == 1


async def test_qq_scoped_relay(api_client, connected):
    event = {
        "t": "GROUP_AT_MESSAGE_CREATE",
        "d": {
            "id": "m1",
            "group_openid": "g1",
            "content": "群通知",
            "timestamp": "2031-05-01T08:00:00Z",
            "author": {"id": "not-returned"},
            "attachments": [
                {
                    "filename": "a.pdf",
                    "size": 3,
                    "content_type": "application/pdf",
                    "url": "https://private.example/not-returned",
                }
            ],
        },
    }
    scope = {"groupIds": ["g1"]}

    def handler(request):
        assert (
            request.method == "POST"
            and request.headers["Authorization"] == "Bearer mock-credential"
        )
        assert json.loads(request.content)["scope"] == scope
        return httpx.Response(200, json=[event, {**event, "t": "GROUP_MESSAGE_CREATE"}])

    h, path = await connected(handler, "QQ", scope)
    state = await retrieve(api_client, h, path)
    assert state["lastSuccessAt"]
    items = (await api_client.get(API + "/candidates", headers=h)).json()["items"]
    assert len(items) == 1 and items[0]["title"] == "群通知"
    assert items[0]["attachments"][0]["fileName"] == "a.pdf"
    assert "not-returned" not in str(items)
    with pytest.raises(ValueError):
        group_records(json.dumps([event]).encode(), {"groupIds": ["g2"]})


async def test_date_only_external_record(api_client, connected):
    record = {
        "recordId": "1",
        "version": "1",
        "occurredDate": "2031-05-01",
        "fields": {"title": "测试"},
    }
    h, path = await connected(
        lambda _: httpx.Response(200, json=[record]), "WECHAT", {"groupIds": ["g"]}
    )
    assert (await retrieve(api_client, h, path))["lastSuccessAt"]
    item = (await api_client.get(API + "/candidates", headers=h)).json()["items"][0]
    assert item["occurredDate"] == "2031-05-01" and item["occurredAt"] is None
