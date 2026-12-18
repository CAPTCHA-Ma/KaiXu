"""合成 Canvas、当前来源授权、候选历史与 ASGI 文件传输回归。"""

import asyncio
import base64
import json
import logging
import secrets
from pathlib import Path
from urllib.parse import unquote
from uuid import UUID, uuid4

import httpx
import pytest
import sqlalchemy as sa
from alembic.migration import MigrationContext
from alembic.operations import Operations
from alembic.script import ScriptDirectory

from kaixu_api.core.online import OnlineReceipt
from kaixu_api.jobs.canvas import map_record
from kaixu_api.jobs.canvas_html import safe_filename
from kaixu_api.modules.intake.canvas_files import MAX_FILE, destination
from kaixu_api.modules.intake.models import Candidate

ORIGIN = "https://canvas.example"
COURSE = "/api/v1/courses/7"
FILE = "/files/42/download"
INBOX = "/api/v1/candidates"
SOURCES = "/api/v1/sources"
MARKER = "synthetic-private"
SIGNED = FILE + "?download_frd=1&verifier=" + MARKER


@pytest.mark.parametrize("kind", ["assignment", "quiz", "announcement"])
def test_files_use_html_origin_and_course_not_query_or_label(kind):
    html = f"""
    <p><a href="{ORIGIN}/courses/7/files/42?verifier={MARKER}">duplicate</a></p>
    <a href="courses/7/files/43/download?x=1&amp;sig={MARKER}"><b>文档</b>.pdf</a>
    <a href="/courses/7/files/43">duplicate</a>
    <a href="../files/44" title="说明.txt">title</a>
    <img src="/courses/7/files/45/preview" alt="图片.png">
    <a href="//canvas.example/courses/7/files/46">same origin</a>
    <a href="https://canvas.example.evil/courses/7/files/47">external</a>
    <a href="//evil.example/courses/7/files/48">external</a>
    <a href="https://u@canvas.example/courses/7/files/49">external</a>
    <a href="http://canvas.example/courses/7/files/50">insecure</a>
    <a href="/courses/8/files/51">wrong course</a>
    <a href="/courses/7/files/52/download/other">unexpected path</a>
    <a href="/courses/7/files/53%2f">encoded</a>
    <a href="/courses/7/files/054">invalid id</a>
    <script><a href="/courses/7/files/55">{MARKER}</a></script>
    <!-- <a href="/courses/7/files/56">secret</a> -->
    https://canvas.example/files/57?%76erifier%3D{MARKER}
    """
    row = {
        "id": 1,
        "name": "作业",
        "title": "通知",
        "context_code": "course_7",
        "message": html,
        "description": html,
        "attachments": [
            {
                "id": 42,
                "filename": "abc.txt",
                "size": 3,
                "content-type": "text/plain",
                "url": SIGNED,
            },
            {"id": "42", "filename": "duplicate"},
            {"id": 41, "display_name": "../x", "size": True, "content_type": "text/plain; x"},
            {"id": 40, "course_id": 8, "filename": "excluded"},
        ],
    }
    item = map_record("7", kind, row, ORIGIN)
    fields = {a.source_attachment_id: a for a in item.attachments}
    assert list(fields) == ["42", "41", "43", "44", "45", "46"] and len(item.attachments) == 6
    assert fields["42"].model_dump(by_alias=True) == {
        "sourceAttachmentId": "42",
        "fileName": "abc.txt",
        "sizeBytes": 3,
        "contentType": "text/plain",
    }
    assert fields["41"].size_bytes is None and fields["41"].content_type is None
    assert fields["41"].file_name == "canvas-41"
    assert fields["43"].file_name == "文档.pdf"
    assert fields["44"].file_name == "说明.txt"
    assert fields["45"].file_name == "图片.png"
    assert MARKER not in item.model_dump_json() and "verifier" not in item.original_text
    for key in ("message", "description"):
        row[key] = html.replace(MARKER, "rotated")
    assert map_record("7", kind, row, ORIGIN).version == item.version


def test_no_ambiguous_file_destinations_or_header_injection():
    for raw in (
        "https://canvas.example.evil" + SIGNED,
        "https://user@canvas.example" + SIGNED,
        "https://canvas.example:8443" + SIGNED,
        "//canvas.example" + SIGNED,
        "http://canvas.example" + SIGNED,
        "/courses/8" + FILE,
        "/files/43/download",
        "/files/42%2Fdownload",
        "/other/.." + FILE,
        "/api/v1/files/42",
        "/files/42/download#bad",
        FILE + "?access_token=bad",
        FILE + "?redirect=https://other",
        FILE + "?verifier=a&verifier=b",
        "https://canvas.example\\" + FILE,
    ):
        with pytest.raises(ValueError):
            destination(raw, ORIGIN, "7", "42")
    for raw in ("..\r\nLocation: x", "CON.txt", "a%00", "../a", "D:\\a", ".", "a\u202epdf"):
        assert safe_filename(raw, "42") == "canvas-42"


class Stream(httpx.AsyncByteStream):
    def __init__(self, chunks, *, hang=False):
        self.chunks = chunks
        self.hang = hang
        self.blocked = asyncio.Event()
        self.closed = asyncio.Event()

    async def __aiter__(self):
        for chunk in self.chunks:
            yield chunk
        if self.hang:
            self.blocked.set()
            await asyncio.Future()

    async def aclose(self):
        self.closed.set()


@pytest.fixture
async def canvas(api_app, api_client, register_user, monkeypatch):
    headers = (await register_user("files@example.com"))["headers"]
    settings = api_app.state.settings
    settings.canvas_base_url = ORIGIN
    settings.credential_master_key = base64.b64encode(secrets.token_bytes(32)).decode()
    token = secrets.token_urlsafe(32)
    calls = []
    file = {"id": 42, "display_name": "练习.txt", "url": ORIGIN + SIGNED, "size": 3}
    state = {"metadata": file, "calls": calls}
    title = "作业?verifier=" + MARKER
    body = f'<a href="/courses/7/files/42?verifier={MARKER}">练习.txt</a>'
    pages = {
        COURSE: {"id": 7, "name": "课程"},
        COURSE + "/assignments": [{"id": 1, "name": title, "description": body}],
        COURSE + "/quizzes": [],
        COURSE + "/files": [],
        "/api/v1/announcements": [],
    }

    async def handler(req):
        assert req.url.host == "canvas.example" and req.url.scheme == "https"
        calls.append(req.url.path)
        if req.url.path.startswith("/api/"):
            assert req.headers["Authorization"] == "Bearer " + token
            if req.url.path in pages:
                return httpx.Response(200, json=pages[req.url.path])
            # 请求 ID 来自候选，故意让模拟响应能够返回不一致的元数据 ID。
            assert req.url.path == COURSE + f"/files/{state.get('requested_id', 42)}"
            return httpx.Response(
                state.get("status", 200), json=file, headers={"Set-Cookie": "x=test"}
            )
        assert "authorization" not in req.headers and "cookie" not in req.headers
        assert req.url.path in (FILE, "/courses/7" + FILE, "/files/51/download")
        if "response" in state:
            return state["response"](req)
        return httpx.Response(200, content=b"abc", headers={"Content-Type": "text/html"})

    client = httpx.AsyncClient
    monkeypatch.setattr(
        httpx, "AsyncClient", lambda **kw: client(transport=httpx.MockTransport(handler), **kw)
    )
    config = {
        "sourceType": "CANVAS",
        "externalAccountId": "student",
        "displayName": "课程",
        "scope": {"courseIds": ["7"]},
        "credential": token,
    }
    source = await api_client.post(SOURCES, headers=headers, json=config)
    path = SOURCES + "/" + source.json()["id"]
    assert (await api_client.post(path + ":retrieve", headers=headers)).status_code == 202
    assert (await api_client.get(path + "/status", headers=headers)).json()["lastSuccessAt"]
    calls.clear()
    state["path"] = path
    state["headers"] = headers
    state["url"] = path + "/files/42"
    state["pages"] = pages
    return state


async def test_private_stream_and_current_authorization(api_client, canvas, register_user, caplog):
    c, h, state = api_client, canvas["headers"], canvas
    caplog.set_level(logging.DEBUG)
    url, path = state["url"], state["path"]
    other = (await register_user("others@example.com"))["headers"]
    assert (await c.get(url)).status_code == 401
    assert (await c.get(url, headers=other)).status_code == 404
    assert (await c.get(path + "/files/43", headers=h)).status_code == 404
    assert (await c.get(path + "/files/042", headers=h)).status_code == 400
    await c.patch(path, headers=h, json={"scope": {"courseIds": ["8"]}})
    assert (await c.get(url, headers=h)).status_code == 404
    await c.patch(path, headers=h, json={"scope": {"courseIds": ["7"]}})
    await c.post(path + ":pause", headers=h)
    assert (await c.get(url, headers=h)).json()["code"] == "SOURCE_PAUSED"
    await c.post(path + ":resume", headers=h)
    assert not state["calls"]
    r = await c.get(url, headers=h)
    assert r.status_code == 200 and r.content == b"abc"
    assert state["calls"] == [COURSE + "/files/42", FILE]
    assert r.headers["content-length"] == "3" and r.headers["cache-control"] == "no-store"
    assert r.headers["content-type"] == "application/octet-stream"
    assert r.headers["x-content-type-options"] == "nosniff"
    assert unquote(r.headers["content-disposition"]) == "attachment; filename*=UTF-8''练习.txt"
    assert "location" not in r.headers and MARKER not in str(r.headers)
    assert MARKER not in caplog.text
    await c.post(path + ":revoke", headers=h)
    assert (await c.get(url, headers=h)).json()["code"] == "SOURCE_REVOKED"
    await c.delete(path, headers=h)
    assert (await c.get(url, headers=h)).status_code == 404
    assert len(state["calls"]) == 2


async def test_file_errors_and_real_byte_limit(api_client, canvas):
    state = canvas
    meta = state["metadata"]
    original = meta.copy()

    async def get():
        return await api_client.get(state["url"], headers=state["headers"])

    async def error(code, status=503):
        r = await get()
        assert r.status_code == status and r.json()["code"] == code
        assert MARKER not in r.text and MARKER not in str(r.headers)

    for status, code in [
        (401, "SOURCE_AUTH_FAILED"),
        (403, "NOT_FOUND"),
        (404, "NOT_FOUND"),
        (502, "SOURCE_UNAVAILABLE"),
        (302, "INVALID_SOURCE_DATA"),
    ]:
        state["status"] = status
        await error(code, 404 if status in (403, 404) else 503)
    state["status"] = 200
    for changed in (
        {"id": 43},
        {"course_id": 8},
        {"context_type": "Group"},
        {"context_id": 8},
        {"url": "https://other.example" + SIGNED},
        {"url": "/files/43/download"},
        {"size": True},
        {"size": -1},
    ):
        meta.update(changed)
        await error("INVALID_SOURCE_DATA")
        meta.clear()
        meta.update(original)
    for key in ("locked_for_user", "hidden_for_user", "locked", "hidden", "deleted"):
        meta[key] = True
        await error("NOT_FOUND", 404)
        del meta[key]
    meta["size"] = MAX_FILE + 1
    await error("SOURCE_LIMIT_EXCEEDED", 413)
    assert set(state["calls"]) == {COURSE + "/files/42"}
    meta.pop("size")
    state["response"] = lambda _: httpx.Response(200, headers={"Content-Length": str(MAX_FILE + 1)})
    await error("SOURCE_LIMIT_EXCEEDED", 413)
    meta["size"] = 3
    state["response"] = lambda _: httpx.Response(200, content=b"xx")
    await error("INVALID_SOURCE_DATA")
    state["response"] = lambda _: httpx.Response(200, stream=Stream([b"xxxx"]))
    await error("INVALID_SOURCE_DATA")
    state["response"] = lambda _: httpx.Response(
        302, headers={"Location": "https://other.example" + SIGNED}
    )
    await error("INVALID_SOURCE_DATA")
    state["response"] = lambda _: httpx.Response(302, headers={"Location": FILE})
    await error("INVALID_SOURCE_DATA")
    state["response"] = lambda req: (
        httpx.Response(302, headers={"Location": "/courses/7" + SIGNED})
        if req.url.path == FILE
        else httpx.Response(200, content=b"abc")
    )
    assert (await get()).content == b"abc"
    meta.pop("size")
    meta["display_name"] = "..\\unsafe.txt"
    block = b"x" * 65536
    stream = Stream([block] * (MAX_FILE // len(block)))
    state["response"] = lambda _: httpx.Response(200, stream=stream)
    r = await get()
    assert len(r.content) == MAX_FILE and stream.closed.is_set()
    assert r.headers["content-disposition"].endswith("canvas-42")
    assert "content-length" not in r.headers
    for blocks in ([block] * (MAX_FILE // len(block)) + [b"x"], [block] * 2 + [b"x"], [block] * 2):
        if len(blocks) <= 3:
            meta["size"] = 2 * len(block) + (1 if len(blocks) == 2 else 0)
        stream = Stream(blocks)
        with pytest.raises(RuntimeError, match="Canvas"):
            await get()
        assert stream.closed.is_set()


async def test_disconnect_releases_inflight_stream(api_app, canvas):
    stream = Stream([b"x" * 131072], hang=True)
    canvas["metadata"].pop("size")
    canvas["response"] = lambda _: httpx.Response(200, stream=stream)
    path = canvas["url"]
    scope = {
        "type": "http",
        "asgi": {"version": "3.0", "spec_version": "2.4"},
        "method": "GET",
        "path": path,
        "raw_path": path.encode(),
        "query_string": b"",
        "headers": [(k.lower().encode(), v.encode()) for k, v in canvas["headers"].items()],
        "scheme": "http",
        "server": ("testserver", 80),
        "client": ("127.0.0.1", 12345),
    }
    messages = []

    async def receive():
        await stream.blocked.wait()
        return {"type": "http.disconnect"}

    async def send(message):
        messages.append(message)

    await asyncio.wait_for(api_app(scope, receive, send), 10)
    assert stream.closed.is_set()
    assert messages[-1]["more_body"] and messages[-1]["body"]


async def test_changed_source_stops_live_download(api_client, canvas):
    headers = canvas["headers"]
    # 延迟元数据之后的响应，先撤销当前选课，再开始返回文件。
    waiting, release = asyncio.Event(), asyncio.Event()

    class Delayed(Stream):
        async def __aiter__(self):
            waiting.set()
            await release.wait()
            yield b"abc"

    stream = Delayed([])
    canvas["response"] = lambda _: httpx.Response(200, stream=stream)
    task = asyncio.create_task(api_client.get(canvas["url"], headers=headers))
    try:
        await asyncio.wait_for(waiting.wait(), 10)
        r = await api_client.patch(
            canvas["path"], headers=headers, json={"scope": {"courseIds": []}}
        )
        assert r.status_code == 200
    finally:
        release.set()
    result = await task
    assert result.status_code == 409 and result.json()["code"] == "JOB_CHANGED"
    assert stream.closed.is_set()


async def test_stored_and_historical_content(api_app, api_client, canvas):
    c, h = api_client, canvas["headers"]
    items = (await c.get(INBOX, headers=h)).json()["items"]
    assert MARKER not in str(items)
    (item,) = [r for r in items if r["attachments"]]
    path = INBOX + "/" + item["id"]
    assert MARKER not in (await c.get(path, headers=h)).text
    async with api_app.state.db.session_factory().begin() as db:
        row = await db.get(Candidate, UUID(item["id"]))
        assert MARKER not in str(row.fields) + row.original_text
        row.fields = {**row.fields, "title": "legacy" + SIGNED}
        row.original_text = SIGNED
        row.field_changes = [{"field": "title", "before": SIGNED, "after": "new"}]
    detail = (await c.get(path, headers=h)).json()
    assert MARKER not in str(detail)
    req = {"candidateVersion": detail["candidateVersion"]}
    key = uuid4()
    headers = {**h, "Idempotency-Key": str(key)}
    res = await c.post(path + ":ignore", headers=headers, json=req)
    assert res.status_code == 200 and MARKER not in res.text
    async with api_app.state.db.session_factory().begin() as db:
        receipt = await db.scalar(sa.select(OnlineReceipt).where(OnlineReceipt.key == key))
        receipt.result = {**receipt.result, "originalText": SIGNED}
    replay = await c.post(path + ":ignore", headers=headers, json=req)
    assert replay.status_code == 200 and MARKER not in replay.text


def test_scrub_migration_keeps_identity_and_receipts():
    scripts = ScriptDirectory(str(Path(__file__).parents[1] / "migrations"))
    revision = scripts.get_revision("0015_scrub_source_content")
    assert revision.down_revision == "0014_attachment_restored_from"
    fields = {"title": "x" + SIGNED, "_kaixu_intake": {"attachments": [{"fileName": SIGNED}]}}
    snapshot = {
        "candidateId": "7",
        "sourceType": "CANVAS",
        "fields": fields,
        "originalText": SIGNED,
    }
    with sa.create_engine("sqlite://").begin() as conn:
        conn.exec_driver_sql(
            "CREATE TABLE intake_candidate (id CHAR(32),source_type TEXT,"
            "original_text TEXT,fields JSON,field_changes JSON)"
        )
        conn.exec_driver_sql(
            "CREATE TABLE online_receipt (user_id CHAR(32),key CHAR(32),result JSON)"
        )
        identifier = uuid4().hex
        conn.exec_driver_sql(
            "INSERT INTO intake_candidate VALUES (?,?,?,?,?)",
            (identifier, "CANVAS", SIGNED, json.dumps(fields), json.dumps([{"before": SIGNED}])),
        )
        conn.exec_driver_sql(
            "INSERT INTO online_receipt VALUES (?,?,?)",
            (identifier, identifier, json.dumps(snapshot)),
        )
        with Operations.context(MigrationContext.configure(conn)):
            revision.module.upgrade()
            revision.module.upgrade()
        for table in ("online_receipt", "intake_candidate"):
            row = conn.exec_driver_sql(f"SELECT * FROM {table}").one()
            assert row[0] == identifier and MARKER not in str(row)


def test_file_identity_and_stable_version_fields():
    fixture = Path(__file__).parents[3] / "contracts/examples/120-workspace-source-feeds.json"
    samples = json.loads(fixture.read_text("utf8"))["canvas"]["fileVersions"]
    for sample in samples:
        item = map_record("7", "file", sample["input"], ORIGIN)
        assert item.version == sample["sourceVersion"]
        assert item.record_id == "course:7:file:42"
        assert len(item.attachments) == 1 and item.attachments[0].source_attachment_id == "42"
    initial = samples[0]["input"]
    stable = samples[0]["sourceVersion"]
    for fields in (
        {"size": 5},
        {"display_name": "文档.pdf"},
        {"content-type": "text/plain"},
        {"updated_at": "2031-01-01T00:00:00Z"},
        {"modified_at": "2031-01-01T00:00:00Z"},
        {"id": 43},
    ):
        assert map_record("7", "file", dict(initial, **fields), ORIGIN).version != stable
    extra = dict(initial, url=SIGNED, verifier=MARKER, created_at="2031-01-01T00:00:00Z")
    rotated = map_record("7", "file", extra, ORIGIN)
    assert rotated.version == stable and MARKER not in rotated.model_dump_json()
    fallback = map_record("7", "file", {"id": 42}, ORIGIN)
    assert fallback.occurred_at is None and fallback.attachments[0].file_name == "canvas-42"
    assert fallback.attachments[0].size_bytes is fallback.attachments[0].content_type is None
    for fields in (
        {"course_id": 8},
        {"context_code": "course_8"},
        {"context_type": "Group"},
        {"context_id": 8},
        {"locked": True},
        {"hidden": True},
        {"hidden_for_user": True},
        {"deleted": True},
        {"permissions": {"download": False}},
    ):
        with pytest.raises(ValueError):
            map_record("7", "file", dict(initial, **fields), ORIGIN)


async def test_only_standalone_record_authorizes_file(api_client, canvas, register_user, caplog):
    h, path, meta = canvas["headers"], canvas["path"], canvas["metadata"]
    canvas["requested_id"] = 51
    meta.update(id=51, url=SIGNED.replace("42", "51"), course_id=7)
    canvas["pages"][COURSE + "/files"] = [meta, meta]
    c = api_client
    url = path + "/files/51"
    caplog.set_level(logging.DEBUG)
    assert (await c.post(path + ":retrieve", headers=h)).status_code == 202
    state = (await c.get(path + "/status", headers=h)).json()
    assert state["lastErrorCode"] is None and len(state["canvasObservation"]["candidateIds"]) == 3
    other = (await register_user("other-files@example.com"))["headers"]
    assert (await c.get(url, headers=other)).status_code == 404
    r = await c.get(url, headers=h)
    assert r.status_code == 200 and r.content == b"abc"
    assert MARKER not in caplog.text + str(r.headers)
    meta["locked"] = True
    assert (await c.get(url, headers=h)).status_code == 404
    meta["locked"] = False
    canvas["status"] = 429
    limited = await c.get(url, headers=h)
    assert limited.status_code == 429 and limited.json()["code"] == "SOURCE_RATE_LIMITED"
    assert "Retry-After" not in limited.headers
    await c.patch(path, headers=h, json={"scope": {"courseIds": ["8"]}})
    assert (await c.get(url, headers=h)).status_code == 404


def test_retry_hint_sanitized():
    from datetime import UTC, datetime, timedelta
    from email.utils import format_datetime

    from kaixu_api.jobs.canvas_http import retry_seconds

    def parsed(*values):
        return retry_seconds(httpx.Response(429, headers=[("Retry-After", v) for v in values]))

    assert parsed("21") == 21 and parsed("999999") == 86400
    assert parsed("21", "22") is parsed("0") is parsed("-1") is parsed("private") is None
    future = format_datetime(datetime.now(UTC) + timedelta(seconds=300), usegmt=True)
    assert 0 < parsed(future) <= 300


def test_observation_migration_preserves_old_sources():
    scripts = ScriptDirectory(str(Path(__file__).parents[1] / "migrations"))
    revision = scripts.get_revision("0016_canvas_observation")
    assert revision.down_revision == "0015_scrub_source_content"
    with sa.create_engine("sqlite://").begin() as conn:
        conn.exec_driver_sql("CREATE TABLE source_connection (id TEXT, warnings JSON)")
        conn.exec_driver_sql("INSERT INTO source_connection VALUES ('demo','[]')")
        with Operations.context(MigrationContext.configure(conn)):
            revision.module.upgrade()
            row = conn.exec_driver_sql("SELECT * FROM source_connection").one()
            assert tuple(row) == ("demo", "[]", None, None)
            revision.module.downgrade()
        assert tuple(conn.exec_driver_sql("SELECT * FROM source_connection").one()) == (
            "demo",
            "[]",
        )
