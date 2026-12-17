"""本人 Canvas 候选的受控下载。只在可信课程 API 使用已保存的凭据。"""

import asyncio
import json
import re
from contextlib import asynccontextmanager
from urllib.parse import parse_qsl, quote, urlsplit

import httpx
from fastapi import Response
from sqlalchemy import select
from starlette.responses import StreamingResponse

from kaixu_api.core.errors import AppError
from kaixu_api.core.online import conflict, missing
from kaixu_api.jobs.canvas import selected_courses
from kaixu_api.jobs.canvas_html import ID, canvas_id, safe_filename, same_origin
from kaixu_api.jobs.canvas_http import private_canvas_request
from kaixu_api.jobs.retrieve import credential_headers, endpoint, unavailable
from kaixu_api.jobs.simulator import is_simulated
from kaixu_api.modules.intake.local_batch import distinct_fields
from kaixu_api.modules.intake.models import Candidate, Credential, Source
from kaixu_api.modules.intake.service import owned

MAX_FILE = 20 * 1024 * 1024
MAX_METADATA = 256 * 1024
RECORD = re.compile(rf"course:({ID}):(?:assignment|quiz|announcement):{ID}")


def limit():
    return AppError(
        status_code=413,
        code="SOURCE_LIMIT_EXCEEDED",
        title="File too large",
        detail="单个 Canvas 附件不能超过 20 MiB。",
    )


async def file_course(db, source, file_id):
    try:
        courses = selected_courses(source.scope)
    except ValueError:
        raise missing() from None
    query = select(Candidate.external_record_id, Candidate.fields["_kaixu_intake"]).where(
        Candidate.user_id == source.user_id,
        Candidate.source_connection_id == source.id,
        Candidate.source_type == "CANVAS",
        Candidate.external_account_id == source.external_account_id,
        Candidate.external_record_id.like("course:%"),
    )
    matches = set()
    rows = await db.stream(query.execution_options(yield_per=100))
    try:
        async for record, meta in rows:
            match = RECORD.fullmatch(record)
            if not match or match[1] not in courses:
                continue
            if not isinstance(meta, dict) or meta.get("schema") != "intake-v1":
                continue
            items = meta.get("attachments")
            if isinstance(items, list) and any(
                isinstance(item, dict)
                and item.get("sourceAttachmentId") == file_id
                and isinstance(item.get("fileName"), str)
                and item["fileName"].strip()
                for item in items
            ):
                matches.add(match[1])
    finally:
        await rows.close()
    if len(matches) != 1:
        raise missing()
    return matches.pop()


def destination(raw, origin, course, file_id):
    # 在任何 URL 规范化前检查原始路径，不允许 dot segments、转义斜线、用户信息或外站。
    if (
        not isinstance(raw, str)
        or not raw.isascii()
        or len(raw) > 8192
        or re.search(r"[\s\\#\x00-\x1f\x7f]", raw)
        or raw.startswith("//")
    ):
        raise ValueError
    url = urlsplit(origin + raw if raw.startswith("/") else raw)
    if not same_origin(url, origin) or url.path not in (
        f"/files/{file_id}/download",
        f"/courses/{course}/files/{file_id}/download",
    ):
        raise ValueError
    params = parse_qsl(url.query, strict_parsing=True, keep_blank_values=True, max_num_fields=10)
    if len(dict(params)) != len(params) or any(
        key not in {"verifier", "download_frd", "wrap", "ts", "sf_verifier"}
        or not re.fullmatch(r"[a-zA-Z0-9._~+/=-]+", value)
        for key, value in params
    ):
        raise ValueError
    return origin + url.path + ("?" + url.query if url.query else "")


def validate_status(response):
    status = response.status_code
    if status in (401, 403):
        raise PermissionError
    if status == 404:
        raise missing()
    if status >= 500 or status in (408, 429):
        raise unavailable("SOURCE_UNAVAILABLE")
    if status != 200 or response.headers.get("content-encoding", "identity").lower() != "identity":
        raise ValueError
    if "content-range" in response.headers:
        raise ValueError


def length(response):
    raw = response.headers.get("content-length")
    if raw is None:
        return None
    if not re.fullmatch("[0-9]{1,20}", raw) or "transfer-encoding" in response.headers:
        raise ValueError
    return int(raw)


async def metadata(client, origin, course, file_id, headers):
    # Canvas 的课程限定端点只在该课程的附件中查找，标准 File 可能没有 course_id。
    url = f"{origin}/api/v1/courses/{course}/files/{file_id}?use_verifiers=true"
    async with client.stream("GET", url, headers=headers) as response:
        validate_status(response)
        if (length(response) or 0) > MAX_METADATA:
            raise ValueError
        data = bytearray()
        async for chunk in response.aiter_bytes():
            if len(data) + len(chunk) > MAX_METADATA:
                raise ValueError
            data.extend(chunk)
    item = json.loads(data, object_pairs_hook=distinct_fields)
    if not isinstance(item, dict) or canvas_id(item.get("id")) != file_id:
        raise ValueError
    if (
        str(item.get("course_id", course)) != course
        or str(item.get("context_id", course)) != course
        or item.get("context_type", "Course") != "Course"
        or item.get("context_code", f"course_{course}") != f"course_{course}"
    ):
        raise ValueError
    for key in ("locked", "hidden", "locked_for_user", "hidden_for_user", "deleted"):
        if item.get(key, False) is not False:
            raise PermissionError
    permissions = item.get("permissions", {})
    if (
        item.get("can_download", True) is not True
        or not isinstance(permissions, dict)
        or permissions.get("download", True) is not True
        or item.get("workflow_state") in ("deleted", "pending_upload", "errored")
    ):
        raise PermissionError
    size = item.get("size")
    if size is not None:
        if type(size) is not int or size < 0:
            raise ValueError
        if size > MAX_FILE:
            raise limit()
    name = safe_filename(item.get("display_name") or item.get("filename"), file_id)
    return destination(item.get("url"), origin, course, file_id), name, size


@asynccontextmanager
async def open_file(client, origin, course, file_id, url, active):
    for _ in range(3):
        await active()
        client.cookies.clear()
        async with client.stream("GET", url) as response:
            if response.status_code in (301, 302, 303, 307, 308):
                (location,) = response.headers.get_list("location")
                url = destination(location, origin, course, file_id)
                continue
            validate_status(response)
            await active()
            yield response
            return
    raise ValueError


async def checked_chunks(response, expected):
    # 即使上游少报长度，也不能先交付足够凑成一次完整下载的字节。
    total = 0
    tail = b""
    async for chunk in response.aiter_bytes(chunk_size=65536):
        total += len(chunk)
        if total > MAX_FILE:
            raise limit()
        if expected is not None and total > expected:
            raise ValueError
        if tail:
            yield tail
        tail = chunk
    if expected is not None and total != expected:
        raise ValueError
    if tail:
        yield tail


class CanvasDownload(Response):
    """从请求上游前即监听客户端断开，由同一个协程持有并关闭客户端和每个流。"""

    def __init__(self, origin, course, file_id, headers, active):
        super().__init__()
        self.origin = origin
        self.course = course
        self.file_id = file_id
        self.api_headers = headers
        self.active = active

    async def __call__(self, scope, receive, send):
        async def disconnected():
            while (await receive())["type"] != "http.disconnect":
                pass

        monitor = asyncio.create_task(disconnected())
        transfer = asyncio.create_task(self.transfer(send))
        try:
            await asyncio.wait((transfer, monitor), return_when=asyncio.FIRST_COMPLETED)
            if transfer.done():
                await transfer
        finally:
            for task in (transfer, monitor):
                if not task.done():
                    task.cancel()
            await asyncio.gather(transfer, monitor, return_exceptions=True)

    async def transfer(self, send):
        args = self.origin, self.course, self.file_id
        started = False
        try:
            with private_canvas_request():
                async with (
                    asyncio.timeout(120),
                    httpx.AsyncClient(
                        timeout=15,
                        trust_env=False,
                        follow_redirects=False,
                        headers={"Accept-Encoding": "identity"},
                    ) as client,
                ):
                    await self.active()
                    url, name, size = await metadata(client, *args, self.api_headers)
                    async with open_file(client, *args, url, self.active) as response:
                        declared = length(response)
                        if declared is not None:
                            if declared > MAX_FILE:
                                raise limit()
                            if size is not None and size != declared:
                                raise ValueError
                            size = declared
                        headers = {
                            "Content-Disposition": "attachment; filename*=UTF-8''"
                            + quote(name, safe=""),
                            "X-Content-Type-Options": "nosniff",
                            "Cache-Control": "no-store",
                        }
                        if size is not None:
                            headers["Content-Length"] = str(size)
                        chunks = checked_chunks(response, size)
                        first = await anext(chunks, b"")
                        await self.active()

                        async def body():
                            if first:
                                yield first
                            async for chunk in chunks:
                                yield chunk

                        stream = StreamingResponse(
                            body(), headers=headers, media_type="application/octet-stream"
                        )
                        started = True
                        await stream.stream_response(send)
        except Exception as exc:
            # 不向 ASGI 或错误页传播可能含有签名、URL 或上游正文的异常链。
            if started:
                raise RuntimeError("Canvas 文件传输中断") from None
            if isinstance(exc, AppError):
                raise
            if isinstance(exc, PermissionError):
                raise unavailable("SOURCE_AUTH_FAILED") from None
            if isinstance(exc, (ValueError, TypeError, RecursionError, httpx.InvalidURL)):
                raise unavailable("INVALID_SOURCE_DATA") from None
            raise unavailable("SOURCE_UNAVAILABLE") from None


async def download(request, db, user, source_id, file_id):
    source = await owned(db, Source, user, source_id)
    if source.source_type != "CANVAS" or is_simulated(source.external_account_id):
        raise missing()
    if source.status == "REVOKED":
        raise conflict("SOURCE_REVOKED", "来源授权已撤销。")
    if source.status == "PAUSED":
        raise conflict("SOURCE_PAUSED", "请先恢复来源。")
    course = await file_course(db, source, file_id)
    settings = request.app.state.settings
    if not settings.canvas_base_url:
        raise unavailable("SOURCE_NOT_CONFIGURED")
    origin = endpoint(settings, "CANVAS", source.external_account_id)
    credential = await db.get(Credential, source_id)
    if not credential:
        raise unavailable("SOURCE_AUTH_FAILED")
    try:
        headers = credential_headers(settings, source, credential)
    except PermissionError:
        raise unavailable("SOURCE_AUTH_FAILED") from None
    version = source.version
    await db.commit()

    async def active():
        async with request.app.state.db.session_factory()() as session:
            current = await session.scalar(
                select(Source.version).where(
                    Source.user_id == user,
                    Source.id == source_id,
                    Source.status.in_(("CONNECTED", "ERROR")),
                )
            )
            if current != version:
                raise conflict("JOB_CHANGED", "来源配置已变化，请刷新后重试。")

    return CanvasDownload(origin, course, file_id, headers, active)
