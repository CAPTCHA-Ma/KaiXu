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


async def test_empty_selection_discovery_and_revoke(api_client, connected, register_user, api_app):
    calls = []

    def handler(request):
        calls.append(request.url)
        assert request.url.params["enrollment_state"] == "active"
        assert request.headers["Authorization"] == "Bearer mock-credential"
        if len(calls) == 1:
            assert request.url.params["per_page"] == "100"
            return httpx.Response(
                200,
                json=[{"id": 7, "name": "甲", "secret": "hidden"}],
                headers={"link": '<?enrollment_state=active&page=2>; rel="next"'},
            )
        return httpx.Response(200, json=[{"id": "7", "name": "甲"}, {"id": 8, "name": "乙"}])

    c = api_client
    h, path = await connected(handler, scope={})
    other = (await register_user("other81@example.com"))["headers"]
    assert (await c.get(path + "/courses", headers=other)).status_code == 404
    assert (await c.post(path + ":retrieve", headers=h)).json()[
        "code"
    ] == "COURSE_SELECTION_REQUIRED"
    assert not calls
    for ids in [["../8"], ["1", "1"], list(map(str, range(1, 22)))]:
        assert (
            await c.patch(path, headers=h, json={"scope": {"courseIds": ids}})
        ).status_code == 409
    changed = await c.patch(path, headers=h, json={"scope": {"courseIds": []}})
    assert changed.json()["hasCredential"] is True and "mock-credential" not in changed.text
    courses = await c.get(path + "/courses", headers=h)
    assert courses.json() == {"items": [{"id": "7", "name": "甲"}, {"id": "8", "name": "乙"}]}
    assert len(calls) == 2
    assert (
        await c.patch(path, headers=h, json={"scope": {"courseIds": list(map(str, range(1, 21)))}})
    ).status_code == 200
    assert not (await c.post(path + ":revoke", headers=h)).json()["hasCredential"]
    assert (await c.get(path + "/courses", headers=h)).json()["code"] == "SOURCE_REVOKED"
    api_app.state.settings.test_source_enabled = True
    data = {
        "sourceType": "CANVAS",
        "externalAccountId": "kaixu-test:empty",
        "displayName": "demo",
        "credential": "synthetic",
    }
    reply = await c.post(API + "/sources", json=data, headers=h)
    assert reply.status_code == 409 and reply.json()["code"] == "TEST_CREDENTIAL"


async def test_course_scoped_warnings(api_client, connected):
    status = 200

    def handler(request):
        if request.url.path in (COURSE, API + "/courses"):
            return httpx.Response(status, json={"id": 7, "name": "甲"})
        if request.url.path.endswith("/assignments"):
            return httpx.Response(200, json=[{"id": 1, "name": "A"}] * 2)
        return httpx.Response(403 if request.url.path.endswith("quizzes") else 404, text="private")

    h, path = await connected(handler)
    success = await retrieve(api_client, h, path)
    assert success["lastSuccessAt"] and success["warnings"] == [
        {"resource": "announcements", "status": 404, "count": 1},
        {"resource": "quizzes", "status": 403, "count": 1},
    ]
    assert "private" not in str(success)
    assert len((await api_client.get(API + "/candidates", headers=h)).json()["items"]) == 2
    for status in [401, 403, 404]:
        state = await retrieve(api_client, h, path)
        assert state["lastSuccessAt"] == success["lastSuccessAt"]
        code = "SOURCE_UNAVAILABLE" if status == 404 else "SOURCE_AUTH_FAILED"
        assert state["lastErrorCode"] == code
        assert (await api_client.get(path + "/courses", headers=h)).json()["code"] == code


async def test_canvas_limits_and_scope(api_client, connected, api_app):
    calls = []

    def handler(request):
        calls.append(request.url)
        if request.url.path == COURSE:
            return httpx.Response(200, json={"id": 7, "name": "A"})
        return httpx.Response(200, content=data, headers=links)

    h, path = await connected(handler)
    links = {}
    data = json.dumps([{"id": 1, "name": "A"}] * 499).encode()
    assert (await api_client.get(path + "/courses", headers=h)).status_code == 200
    assert (await retrieve(api_client, h, path))["lastErrorCode"] == "SOURCE_LIMIT_EXCEEDED"
    for size in [4194303, 4194304]:
        data = b"[]".ljust(size)
        resp = await api_client.get(path + "/courses", headers=h)
        if size == 4194303:
            assert resp.json() == {"items": []}
        else:
            assert resp.json()["code"] == "SOURCE_LIMIT_EXCEEDED"
            assert (await retrieve(api_client, h, path))["lastErrorCode"] == "SOURCE_LIMIT_EXCEEDED"
    assert not (await api_client.get(API + "/candidates", headers=h)).json()["items"]
    data = b"[]"
    for link in ["?enrollment_state=active&access_token=blocked", "?enrollment_state=invited"]:
        links = {"link": f'<{link}>; rel="next"'}
        before = len(calls)
        assert (await api_client.get(path + "/courses", headers=h)).json()[
            "code"
        ] == "INVALID_SOURCE_DATA"
        assert len(calls) == before + 1
    from kaixu_api.core.errors import AppError
    from kaixu_api.jobs.retrieve import endpoint

    for origin in [
        "http://canvas.example",
        ORIGIN + "/a/..",
        ORIGIN + "//",
        ORIGIN + "?",
        ORIGIN + "#",
        "https://x@canvas.example",
    ]:
        api_app.state.settings.canvas_base_url = origin
        with pytest.raises(AppError):
            endpoint(api_app.state.settings, "CANVAS", "a")


@pytest.mark.parametrize("path", ["discovery", "retrieval"])
async def test_canvas_boundaries_whole_operation(path):
    from kaixu_api.jobs.canvas import CanvasLimit, discover_courses, fetch_canvas

    async def active():
        return True

    async def execute(count, size):
        seen = 0

        def handler(r):
            nonlocal seen
            seen += 1
            main = {"id": 7, "name": "A"}
            if path == "discovery":
                first = json.dumps([main]).encode()
                more = seen == 1
            else:
                first = json.dumps(main).encode()
                more = False
            if seen == 1:
                return httpx.Response(
                    200,
                    content=first,
                    headers={"link": '<?enrollment_state=active&page=2>; rel="next"'}
                    if more
                    else {},
                )
            if seen == 2:
                data = json.dumps([{"id": 8, "name": "B"}] * (count - 1)).encode()
                extra = 4 if path == "retrieval" else 0
                return httpx.Response(200, content=data.ljust(size - len(first) - extra))
            return httpx.Response(200, json=[])

        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            if path == "discovery":
                return await discover_courses(client, ORIGIN, {}, active)
            return await fetch_canvas(client, ORIGIN, {"courseIds": ["7"]}, {}, active, [])

    assert len(await execute(499, 4194303)) == 2
    with pytest.raises(CanvasLimit):
        await execute(500, 4194303)
    with pytest.raises(CanvasLimit):
        await execute(499, 4194304)


@pytest.mark.parametrize("reason", ["cancel", "objects", "bytes", "auth"])
async def test_multi_course_atomic_failure(api_client, connected, reason):
    """前三门已有完整新结果，末门阻塞、超限或失权时一条也不能发布。"""
    finished = []
    waiting = asyncio.Event()
    closed = asyncio.Event()
    revision = 1

    async def handler(request):
        path = request.url.path
        if path.endswith("announcements"):
            finished.append(request.url.params["context_codes[]"])
            return httpx.Response(404)
        if path.endswith("assignments"):
            return httpx.Response(200, json=[{"id": 1, "name": "A"}] * 100)
        if path.endswith("quizzes"):
            if revision == 2 and "/4/" in path:
                while len(finished) < 3:
                    await asyncio.sleep(0.01)
                waiting.set()
                try:
                    if reason == "cancel":
                        await asyncio.Event().wait()
                    if reason == "bytes":
                        return httpx.Response(200, content=b"[]".ljust(4194303))
                    if reason == "objects":
                        return httpx.Response(200, json=[{"id": 7, "title": "Q"}] * 96)
                    return httpx.Response(401)
                finally:
                    closed.set()
            return httpx.Response(403)
        return httpx.Response(200, json={"id": path.split("/")[-1], "name": f"v{revision}"})

    c = api_client
    h, path = await connected(handler, scope={"courseIds": ["1", "2", "3", "4"]})
    old = await retrieve(c, h, path)
    before = (await c.get(API + "/candidates", headers=h)).json()["items"]
    assert len(before) == 8 and old["lastSuccessAt"] and old["warnings"]
    finished.clear()
    revision = 2
    job = asyncio.create_task(retrieve(c, h, path))
    try:
        await asyncio.wait_for(waiting.wait(), 10)
        if reason == "cancel":
            status = (await c.get(path + "/status", headers=h)).json()
            reply = await c.post(path + ":cancel", headers=h, json={"jobId": status["jobId"]})
            assert reply.status_code == 200
        state = await asyncio.wait_for(job, 5)
    finally:
        if not job.done():
            job.cancel()
            await asyncio.gather(job, return_exceptions=True)
    assert closed.is_set()
    assert (
        state["lastErrorCode"]
        == {
            "cancel": None,
            "objects": "SOURCE_LIMIT_EXCEEDED",
            "bytes": "SOURCE_LIMIT_EXCEEDED",
            "auth": "SOURCE_AUTH_FAILED",
        }[reason]
    )
    assert state["jobId"] is None and state["hasCredential"]
    assert state["lastSuccessAt"] == old["lastSuccessAt"] and state["warnings"] == old["warnings"]
    assert (await c.get(API + "/candidates", headers=h)).json()["items"] == before
