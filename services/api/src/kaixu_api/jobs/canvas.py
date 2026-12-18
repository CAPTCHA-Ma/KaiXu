"""只读 Canvas REST 适配器。逐页检查授权范围与任务状态，全部成功后再入箱。"""

import asyncio
import hashlib
import json
from collections.abc import Awaitable, Callable
from datetime import datetime

import httpx

from kaixu_api.jobs.canvas_html import canvas_body, canvas_id
from kaixu_api.modules.intake.privacy import SENSITIVE, redact
from kaixu_api.modules.intake.schemas import SourceRecord

CANVAS_CONCURRENCY = 4


def check_course(course: str, row: dict):
    # 课程限定的 API 可省略上下文，但显式返回的每个字段都须一致。
    if (
        str(row.get("course_id", course)) != course
        or str(row.get("context_id", course)) != course
        or row.get("context_type", "Course") != "Course"
        or row.get("context_code", f"course_{course}") != f"course_{course}"
    ):
        raise ValueError("unexpected course context")


def visible_file(row: dict) -> bool:
    permissions = row.get("permissions", {})
    flags = ("locked", "hidden", "locked_for_user", "hidden_for_user", "deleted")
    return (
        all(row.get(flag, False) is False for flag in flags)
        and row.get("can_download", True) is True
        and isinstance(permissions, dict)
        and permissions.get("download", True) is True
        and row.get("workflow_state") not in ("deleted", "pending_upload", "errored")
    )


def file_record(course: str, row: dict, origin: str) -> SourceRecord:
    identifier = canvas_id(row["id"])
    _, (attachment,) = canvas_body(course, origin, "", [row])
    title = attachment["fileName"]
    updated = row.get("updated_at") or None
    modified = row.get("modified_at") or None
    for stamp in (updated, modified):
        if stamp is not None and datetime.fromisoformat(stamp).tzinfo is None:
            raise ValueError("invalid Canvas file timestamp")
    # 固定契约中的顺序，绝不散列整个 File 或时效性 URL。
    fields = [
        identifier,
        title,
        attachment["sizeBytes"],
        updated,
        modified,
        attachment["contentType"],
    ]
    canonical = json.dumps(fields, ensure_ascii=False, separators=(",", ":")).encode()
    return SourceRecord(
        recordId=f"course:{course}:file:{identifier}",
        version=hashlib.sha256(canonical).hexdigest(),
        fields={"title": title.encode("utf-16-le")[:240].decode("utf-16-le", "ignore")},
        originalText=title,
        occurredAt=updated or modified or row.get("created_at"),
        attachments=[attachment],
    )


def map_record(course: str, kind: str, row: dict, origin: str) -> SourceRecord:
    identifier = canvas_id(row.get("id"))
    if kind == "course" and identifier != course:
        raise ValueError("unexpected course")
    check_course(course, row)
    if kind == "file":
        if not visible_file(row):
            raise ValueError("unavailable file")
        return file_record(course, row, origin)
    if kind == "announcement" and row.get("context_code") != f"course_{course}":
        raise ValueError("unexpected announcement scope")
    title = row.get("name" if kind in ("course", "assignment") else "title")
    if not isinstance(title, str) or not title.strip():
        raise ValueError("missing title")
    title = redact(title)
    # TaskCreateFields 的标题上限是 120 个 UTF-16 单元。原文另行保留。
    fields = {"title": title.strip().encode("utf-16-le")[:240].decode("utf-16-le", "ignore")}
    if kind in ("assignment", "quiz"):
        fields["deadlineAt"] = row.get("due_at")
    body = row.get("message" if kind == "announcement" else "description")
    if kind == "course":
        body, attachments = redact(body or title), []
    else:
        body, attachments = canvas_body(course, origin, body or "", row.get("attachments") or [])
    # URL、访问参数、调用时刻不参与版本，避免同一附件重复入箱。
    payload = {
        "fields": fields,
        "originalText": body or title,
        "occurredAt": row.get("posted_at") if kind == "announcement" else row.get("created_at"),
        "attachments": attachments,
    }
    version = hashlib.sha256(json.dumps(payload, sort_keys=True).encode()).hexdigest()
    key = f"course:{course}" if kind == "course" else f"course:{course}:{kind}:{identifier}"
    return SourceRecord(recordId=key, version=version, **payload)


class CanvasLimit(Exception):
    """本次请求共用一个预算，按原始对象数与解压后字节计。"""


class CanvasReader:
    def __init__(self, client, origin, headers, active):
        self.client = client
        self.origin = origin
        self.headers = headers
        self.active = active
        self.remaining = 4 * 1024 * 1024
        self.count = 0
        self.skipped = {}
        self.failure: Exception | None = None

    def abort(self, error):
        # 流关闭可能挂起，先阻止其他课程继续扣费或发起请求，保留首个根因。
        if self.failure is None:
            self.failure = error
        raise error

    async def check_active(self):
        # active() 查询期间另一个课程可能已触达上限或发现任务失效。
        if self.failure or not await self.active() or self.failure:
            self.abort(InterruptedError())

    def charge(self, *, size=0, count=0):
        # 同一事件循环，检查与扣减之间没有 await。原始对象在去重前计费。
        if self.failure:
            raise InterruptedError
        if self.remaining <= size or self.count + count >= 500:
            self.abort(CanvasLimit())
        self.remaining -= size
        self.count += count

    async def read(
        self, path: str, *, single=False, filters=None, optional=None, course=None
    ) -> list[dict]:
        filters = filters or {}
        params = {"per_page": "100", **filters} if not single else {}
        first = httpx.URL(self.origin + "/api/v1/" + path, params=params)
        url = first
        rows = {}
        for _ in range(20):
            if (
                url.scheme != "https"
                or url.netloc != first.netloc
                or url.userinfo
                or url.raw_path.split(b"?")[0] != first.raw_path.split(b"?")[0]
                or url.fragment
                or any(SENSITIVE.search(k.split("[")[0] + "=") for k in url.params)
                or any(url.params.get_list(k) != [v] for k, v in filters.items())
            ):
                raise ValueError("unsafe Canvas pagination link")
            await self.check_active()
            async with self.client.stream(
                "GET", url, headers=self.headers, follow_redirects=False
            ) as response:
                if optional in ("quizzes", "announcements", "files") and response.status_code in (
                    403,
                    404,
                ):
                    key = optional, response.status_code
                    self.skipped[key] = self.skipped.get(key, 0) + 1
                    return []
                response.raise_for_status()
                data = bytearray()
                async for chunk in response.aiter_bytes():
                    self.charge(size=len(chunk))
                    data.extend(chunk)
                page = json.loads(data)
                if single:
                    page = [page]
                if not isinstance(page, list) or any(not isinstance(item, dict) for item in page):
                    raise ValueError("invalid Canvas page")
                self.charge(count=len(page))
                for item in page:
                    identifier = canvas_id(item.get("id"))
                    if course is not None:
                        check_course(course, item)
                    # 分页交界处可能重复，任一页拒绝可见性时不发布该文件。
                    if optional == "files" and not visible_file(item):
                        rows[identifier] = item
                    rows.setdefault(identifier, item)
                link = response.links.get("next")
                if single or not link:
                    return list(rows.values())
                url = url.join(link["url"])
        raise CanvasLimit


async def discover_courses(client, origin, headers, active):
    rows = await CanvasReader(client, origin, headers, active).read(
        "courses", filters={"enrollment_state": "active"}
    )
    items = []
    for row in rows:
        name = row.get("name")
        if not isinstance(name, str) or not name.strip():
            raise ValueError("missing course name")
        items.append({"id": canvas_id(row["id"]), "name": redact(name.strip())})
    return items


def selected_courses(scope):
    selected = scope.get("courseIds", [])
    if not 1 <= len(selected) <= 20 or len(set(selected)) != len(selected):
        raise ValueError("select 1 to 20 distinct courses")
    return [canvas_id(value) for value in selected]


async def fetch_canvas(
    client: httpx.AsyncClient,
    origin: str,
    scope: dict[str, list[str]],
    headers: dict[str, str],
    active: Callable[[], Awaitable[bool]],
    warnings: list[dict],
) -> list[SourceRecord]:
    courses = selected_courses(scope)
    reader = CanvasReader(client, origin, headers, active)
    pending_courses = iter(courses)
    by_course = {}

    async def fetch_course(course):
        read = reader.read
        path = f"courses/{course}"
        info = (await read(path, single=True))[0]
        result = [map_record(course, "course", info, origin)]
        assignments = await read(path + "/assignments", course=course)
        quizzes = await read(path + "/quizzes", optional="quizzes", course=course)
        announcements = await read(
            "announcements",
            filters={"context_codes[]": f"course_{course}"},
            optional="announcements",
            course=course,
        )
        files = await read(path + "/files", optional="files", course=course)
        # Canvas 的计分测验还会出现在作业列表里。优先使用测验对象。
        quiz_ids = {canvas_id(row.get("id")) for row in quizzes}
        linked = {canvas_id(row["assignment_id"]) for row in quizzes if row.get("assignment_id")}
        for row in assignments:
            if str(row.get("quiz_id")) in quiz_ids or str(row.get("id")) in linked:
                continue
            result.append(map_record(course, "assignment", row, origin))
        result.extend(map_record(course, "quiz", item, origin) for item in quizzes)
        result.extend(map_record(course, "announcement", item, origin) for item in announcements)
        result.extend(
            map_record(course, "file", item, origin) for item in files if visible_file(item)
        )
        return result

    async def worker():
        try:
            for course in pending_courses:
                by_course[course] = await fetch_course(course)
        except Exception as error:
            reader.abort(error)

    try:
        async with asyncio.TaskGroup() as group:
            workers = [
                group.create_task(worker()) for _ in range(min(CANVAS_CONCURRENCY, len(courses)))
            ]
            # 即使全部请求卡在上游，也要及时发现取消并关闭所有在途流。
            pending = workers
            while pending:
                _, pending = await asyncio.wait(pending, timeout=0.5)
                if pending:
                    await reader.check_active()
    except ExceptionGroup as errors:
        # 任务组已等待所有流关闭，保留外层原有的精确错误映射。
        raise reader.failure or errors.exceptions[0] from None
    for task in workers:
        task.result()
    await reader.check_active()
    warnings.extend(
        {"resource": kind, "status": status, "count": count}
        for (kind, status), count in sorted(reader.skipped.items())
    )
    return [item for course in courses for item in by_course[course]]
