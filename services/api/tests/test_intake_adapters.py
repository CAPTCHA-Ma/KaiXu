"""官方字段映射回归。仅 MockTransport，不向来源发出真实请求。"""

import asyncio
import base64
import json
from uuid import uuid4

import httpx
import pytest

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
        if path == COURSE + "/files":
            return httpx.Response(200, json=[])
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
    assert state["lastSuccessAt"] and not state["lastErrorCode"] and len(calls) == 6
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
        {"resource": "files", "status": 404, "count": 1},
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
                extra = 6 if path == "retrieval" else 0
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
        if path.endswith("files"):
            return httpx.Response(200, json=[])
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
    assert state["canvasObservation"] == old["canvasObservation"]
    assert state["lastSuccessAt"] == old["lastSuccessAt"] and state["warnings"] == old["warnings"]
    assert (await c.get(API + "/candidates", headers=h)).json()["items"] == before


async def test_observed_versions_from_normal_retrieval(api_client, connected, register_user):
    """真实路由、任务和临时库。A→B→失败→A→A，重用 A 及其原审核回执。"""
    from pathlib import Path

    samples = Path(__file__).parents[3] / "contracts/examples/120-workspace-source-feeds.json"
    fixture = json.loads(samples.read_text("utf-8"))["canvas"]
    files = fixture["fileVersions"]
    revision = 0
    stamp = files[0]["input"]["updated_at"]
    retry = None
    outcome = 200
    calls = []

    def handler(request):
        url = request.url
        calls.append(url)
        path = url.path
        if path == COURSE:
            return httpx.Response(200, json={"id": 7, "name": "课程"})
        if path == COURSE + "/files":
            if outcome == 0:
                raise httpx.ReadTimeout("private")
            if outcome != 200:
                headers = {"Retry-After": retry} if retry else {}
                return httpx.Response(outcome, headers=headers, text="private")
            if url.params.get("page") == "2":
                return httpx.Response(
                    200, json=[files[revision]["input"], {"id": 92, "hidden": True}]
                )
            return httpx.Response(
                200,
                json=[{"id": 91, "locked_for_user": True}, {"id": 93, "can_download": False}],
                headers={"Link": '<?page=2>; rel="next"'},
            )
        newer = revision == 2
        due = "2026-12-21T16:00:00+08:00" if newer else "2026-12-20T16:00:00+08:00"
        if path == COURSE + "/assignments":
            row = dict(id=8, name="实验", due_at=due, created_at=stamp, course_id=7)
        elif path == COURSE + "/quizzes":
            row = dict(id=9, title="测验", due_at=due, created_at=stamp)
        else:
            assert path == API + "/announcements"
            row = dict(
                id=7,
                title="公告",
                message="新" if newer else "公告",
                posted_at=stamp,
                context_code="course_7",
            )
        return httpx.Response(200, json=[row])

    c = api_client
    h, path = await connected(handler)
    sid = path.split("/")[-1]
    inbox = API + "/candidates"
    other = (await register_user("observer@example.com"))["headers"]
    assert (await c.get(path + "/status", headers=other)).status_code == 404
    assert (await c.get(path + "/status", headers=h)).json()["canvasObservation"] is None

    last = None

    async def attempt(error=None):
        nonlocal last
        result = await c.post(path + ":retrieve", headers=h)
        queued = result.json()
        assert result.status_code == 202 and queued["jobStatus"] == "RUNNING"
        assert queued["jobId"] and queued["sourceId"] == sid
        assert queued["retryAfterSeconds"] is None
        assert queued["canvasObservation"] == last
        response = await c.get(path + "/status", headers=h)
        assert response.status_code == 200 and "private" not in response.text
        state = response.json()
        assert state["jobId"] is None and state["lastErrorCode"] == error
        if error:
            assert state["jobStatus"] == "FAILED" and state["status"] == "ERROR"
            assert state["canvasObservation"] == queued["canvasObservation"]
            assert state["lastSuccessAt"] == queued["lastSuccessAt"]
        else:
            assert state["jobStatus"] == "IDLE"
            assert state["canvasObservation"]["jobId"] == queued["jobId"]
            last = state["canvasObservation"]
        listed = await c.get(API + "/sources", headers=h)
        assert listed.json()["items"][0]["canvasObservation"] == state["canvasObservation"]
        return state

    async def observed(state):
        ids = state["canvasObservation"]["candidateIds"]
        assert len(set(ids)) == len(ids) == 5
        params = {"limit": 2, "sourceId": sid}
        found = {}
        while True:
            page = (await c.get(inbox, params=params, headers=h)).json()
            for row in page["items"]:
                if row["candidateId"] not in ids:
                    continue
                detail = (await c.get(inbox + "/" + row["id"], headers=h)).json()
                assert all(detail[k] == v for k, v in row.items())
                assert detail["sourceId"] == sid
                found[detail["sourceRecordId"]] = detail
            if not page["hasMore"]:
                break
            params["cursor"] = page["nextCursor"]
        assert len(found) == 5
        return found

    initial = await attempt()
    a = await observed(initial)
    assert len(calls) == 6
    for expected in fixture["details"]:
        row = a[expected["sourceRecordId"]]
        for key in ("sourceVersion", "attachments", "fields", "occurredAt", "originalText"):
            assert row[key] == expected[key]
    assignment = a["course:7:assignment:8"]
    url = inbox + "/" + assignment["id"]
    key = {**h, "Idempotency-Key": str(uuid4())}
    request = {"targetType": "TASK", "fields": assignment["fields"], "candidateVersion": 1}
    accepted = await c.post(url + ":accept", headers=key, json=request)
    assert accepted.status_code == 200
    revision = 2
    changed = await attempt()
    b = await observed(changed)
    for record, row in b.items():
        assert row["sourceRecordKey"] == a[record]["sourceRecordKey"]
        assert (row["sourceVersion"] != a[record]["sourceVersion"]) == (record != "course:7")
    assert b["course:7:file:42"]["sourceVersion"] == files[2]["sourceVersion"]
    assert b["course:7:file:42"]["occurredAt"] == stamp
    for upstream_status, retry, error in (
        (429, "45", "SOURCE_RATE_LIMITED"),
        (429, None, "SOURCE_RATE_LIMITED"),
        (429, "secret", "SOURCE_RATE_LIMITED"),
        (503, None, "SOURCE_UNAVAILABLE"),
        (0, None, "SOURCE_UNAVAILABLE"),
        (401, None, "SOURCE_AUTH_FAILED"),
    ):
        outcome = upstream_status
        failed = await attempt(error)
        assert failed["canvasObservation"] == changed["canvasObservation"]
        if retry == "45":
            assert 0 < failed["retryAfterSeconds"] <= 45
        else:
            assert failed["retryAfterSeconds"] is None
    outcome, revision = 200, 1
    reverted = await attempt()
    again = await attempt()
    assert again["canvasObservation"]["jobId"] != reverted["canvasObservation"]["jobId"]
    for state in (reverted, again):
        assert (
            state["canvasObservation"]["candidateIds"]
            == initial["canvasObservation"]["candidateIds"]
        )
        for record, row in (await observed(state)).items():
            assert row["id"] == a[record]["id"]
            assert row["receivedAt"] == a[record]["receivedAt"]
    assert (await c.post(url + ":accept", headers=key, json=request)).json() == accepted.json()
    assert (await c.get(url, headers=h)).json()["targetTaskId"] == accepted.json()["task"]["id"]
    assert (await c.get(url, headers=other)).status_code == 404
    assert not (await c.get(inbox, params={"sourceId": sid}, headers=other)).json()["items"]
    for outcome in (403, 404):
        partial = await attempt()
        assert partial["warnings"] == [{"resource": "files", "status": outcome, "count": 1}]
        assert len(partial["canvasObservation"]["candidateIds"]) == 4
    patched = await c.patch(path, headers=h, json={"scope": {"courseIds": ["8"]}})
    assert patched.json()["canvasObservation"] is None


@pytest.mark.parametrize("status", [429, 401, 403, 500])
async def test_required_failure_vs_sync_discovery(api_client, connected, status):
    def handler(request):
        return httpx.Response(status, headers={"Retry-After": "34"})

    h, path = await connected(handler)
    state = await retrieve(api_client, h, path)
    error = {429: "SOURCE_RATE_LIMITED", 500: "SOURCE_UNAVAILABLE"}.get(
        status, "SOURCE_AUTH_FAILED"
    )
    assert state["lastErrorCode"] == error and state["canvasObservation"] is None
    response = await api_client.get(path + "/courses", headers=h)
    assert response.json()["code"] == error
    assert response.status_code == (429 if status == 429 else 503)
    assert response.headers.get("Retry-After") == ("34" if status == 429 else None)


async def test_empty_observation_is_not_missing(api_client, connected, monkeypatch):
    from kaixu_api.jobs import retrieve as jobs

    async def empty(*args):
        return []

    h, path = await connected(lambda _: pytest.fail("no upstream"))
    monkeypatch.setattr(jobs, "fetch_records", empty)
    receipt = (await api_client.post(path + ":retrieve", headers=h)).json()
    assert receipt["canvasObservation"] is None and receipt["jobId"]
    status = (await api_client.get(path + "/status", headers=h)).json()
    assert status["canvasObservation"] == {"jobId": receipt["jobId"], "candidateIds": []}


async def test_canvas_origin_per_connection(api_app, api_client, connected):
    settings = api_app.state.settings
    other = "https://courses.example"
    settings.canvas_allowed_origins = [other]
    calls = []

    def handler(request):
        calls.append((request.url.host, request.headers["Authorization"]))
        return httpx.Response(200, json=[{"id": 7, "name": "Math"}])

    headers, legacy = await connected(handler)
    payload = {
        "sourceType": "CANVAS",
        "externalAccountId": "second",
        "displayName": "Math",
        "credential": "second-secret",
        "canvasUrl": other + "/",
    }
    created = await api_client.post(API + "/sources", headers=headers, json=payload)
    assert created.status_code == 201
    assert created.json()["canvasUrl"] == other
    path = API + "/sources/" + created.json()["sourceId"] + "/courses"
    for url in (legacy + "/courses", path):
        assert (await api_client.get(url, headers=headers)).status_code == 200
    settings.canvas_allowed_origins = []
    assert (await api_client.get(path, headers=headers)).status_code == 503
    for site in (other, ORIGIN + "/path", ORIGIN + ".invalid", "http://canvas.example"):
        result = await api_client.post(
            API + "/sources", headers=headers, json={**payload, "canvasUrl": site}
        )
        assert result.status_code == 503
    assert calls == [
        ("canvas.example", "Bearer mock-credential"),
        ("courses.example", "Bearer second-secret"),
    ]
