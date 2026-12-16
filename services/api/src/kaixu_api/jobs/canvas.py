"""只读 Canvas REST 适配器。逐页检查授权范围与任务状态，全部成功后再入箱。"""

import hashlib
import json
import re
from collections.abc import Awaitable, Callable

import httpx

from kaixu_api.modules.intake.schemas import SourceRecord


def canvas_id(value: object) -> str:
    if not re.fullmatch("[1-9][0-9]{0,19}", str(value)):
        raise ValueError("invalid Canvas id")
    return str(value)


def map_record(course: str, kind: str, row: dict) -> SourceRecord:
    identifier = canvas_id(row.get("id"))
    if kind == "course" and identifier != course:
        raise ValueError("unexpected course")
    if row.get("course_id") is not None and canvas_id(row["course_id"]) != course:
        raise ValueError("unexpected course")
    if kind == "announcement" and row.get("context_code") != f"course_{course}":
        raise ValueError("unexpected announcement scope")
    title = row.get("name" if kind in ("course", "assignment") else "title")
    if not isinstance(title, str) or not title.strip():
        raise ValueError("missing title")
    # TaskCreateFields 的标题上限是 120 个 UTF-16 单元。原文另行保留。
    fields = {"title": title.strip().encode("utf-16-le")[:240].decode("utf-16-le", "ignore")}
    if kind in ("assignment", "quiz"):
        fields["deadlineAt"] = row.get("due_at")
    body = row.get("message" if kind == "announcement" else "description")
    attachments = []
    for item in row.get("attachments") or []:
        attachments.append(
            {
                "sourceAttachmentId": canvas_id(item["id"]) if item.get("id") else None,
                "fileName": item.get("display_name") or item.get("filename"),
                "contentType": item.get("content-type") or item.get("content_type"),
                "sizeBytes": item.get("size"),
            }
        )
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

    async def read(self, path: str, *, single=False, filters=None, optional=None) -> list[dict]:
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
                or any(k.lower().split("[")[0] == "access_token" for k in url.params)
                or any(url.params.get_list(k) != [v] for k, v in filters.items())
            ):
                raise ValueError("unsafe Canvas pagination link")
            if not await self.active():
                raise InterruptedError
            async with self.client.stream(
                "GET", url, headers=self.headers, follow_redirects=False
            ) as response:
                if optional in ("quizzes", "announcements") and response.status_code in (403, 404):
                    key = optional, response.status_code
                    self.skipped[key] = self.skipped.get(key, 0) + 1
                    return []
                response.raise_for_status()
                data = bytearray()
                async for chunk in response.aiter_bytes():
                    self.remaining -= len(chunk)
                    if self.remaining <= 0:
                        raise CanvasLimit
                    data.extend(chunk)
                page = json.loads(data)
                if single:
                    page = [page]
                if not isinstance(page, list) or any(not isinstance(item, dict) for item in page):
                    raise ValueError("invalid Canvas page")
                self.count += len(page)
                if self.count >= 500:
                    raise CanvasLimit
                for item in page:
                    rows.setdefault(canvas_id(item.get("id")), item)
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
        items.append({"id": canvas_id(row["id"]), "name": name.strip()})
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
    read = reader.read
    result = []
    for course in courses:
        path = f"courses/{course}"
        info = (await read(path, single=True))[0]
        result.append(map_record(course, "course", info))
        assignments = await read(path + "/assignments")
        quizzes = await read(path + "/quizzes", optional="quizzes")
        announcements = await read(
            "announcements",
            filters={"context_codes[]": f"course_{course}"},
            optional="announcements",
        )
        # Canvas 的计分测验还会出现在作业列表里。优先使用测验对象。
        quiz_ids = {canvas_id(row.get("id")) for row in quizzes}
        linked = {canvas_id(row["assignment_id"]) for row in quizzes if row.get("assignment_id")}
        for row in assignments:
            if str(row.get("quiz_id")) in quiz_ids or str(row.get("id")) in linked:
                continue
            result.append(map_record(course, "assignment", row))
        result.extend(map_record(course, "quiz", item) for item in quizzes)
        result.extend(map_record(course, "announcement", item) for item in announcements)
    warnings.extend(
        {"resource": kind, "status": status, "count": count}
        for (kind, status), count in sorted(reader.skipped.items())
    )
    return result
