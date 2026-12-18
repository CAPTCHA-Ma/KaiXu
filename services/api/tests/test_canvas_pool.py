"""课程间完成顺序、整次原子预算、取消和失败时兄弟任务的清理。"""

import asyncio
import gzip
import json

import httpx
import pytest

from kaixu_api.jobs.canvas import CanvasLimit, fetch_canvas

ORIGIN = "https://canvas.example"
COURSES = ["8", "1", "3", "4", "9", "7", "6", "2"]
SCOPE = {"courseIds": COURSES}


async def active():
    return True


def resource(request):
    if request.url.path.endswith("/announcements"):
        return request.url.params["context_codes[]"].removeprefix("course_"), "announcements"
    _, _, _, _, course, *kind = request.url.path.split("/")
    return course, kind[0] if kind else "course"


async def run(handler, *, warnings=None, check=active):
    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        return await fetch_canvas(
            client, ORIGIN, SCOPE, {}, check, [] if warnings is None else warnings
        )


async def test_peak_and_stable_order():
    running = peak = 0
    requests = []
    ready = asyncio.Event()
    completed = []

    async def handle(request):
        nonlocal running, peak
        assert request.url.scheme == "https" and request.url.host == "canvas.example"
        course, kind = resource(request)
        requests.append((course, kind))
        running += 1
        peak = max(peak, running)
        if running == 4:
            ready.set()
        try:
            if course == COURSES[0]:
                await ready.wait()
                while not completed:
                    await asyncio.sleep(0)
            if kind == "course":
                return httpx.Response(200, json={"id": course, "name": course})
            if kind == "assignments":
                return httpx.Response(200, json=[{"id": 7, "name": "A"}])
            if kind == "announcements":
                completed.append(course)
            await asyncio.sleep(0)
            return httpx.Response(403 if kind == "quizzes" else 404)
        finally:
            running -= 1

    warnings = []
    rows = await asyncio.wait_for(run(handle, warnings=warnings), 5)
    assert peak == 4 and not running and completed != COURSES
    assert len(requests) == 5 * len(COURSES)
    assert [row.record_id for row in rows] == [
        f"course:{c}{suffix}" for c in COURSES for suffix in ("", ":assignment:7")
    ]
    assert warnings == [
        {"resource": "announcements", "status": 404, "count": len(COURSES)},
        {"resource": "files", "status": 404, "count": len(COURSES)},
        {"resource": "quizzes", "status": 403, "count": len(COURSES)},
    ]


@pytest.mark.parametrize("count,size", [(499, 4194303), (500, 4194303), (499, 4194304)])
async def test_budget_across_courses_pages_and_compressed_chunks(count, size):
    # 每课六个响应，所有作业 ID 重复。按解压后字节填充到指定总量。
    pages = {}
    for c in COURSES:
        pages[c, "course", "1"] = json.dumps({"id": c, "name": c}).encode()
        for page in ("1", "2"):
            pages[c, "assignments", page] = json.dumps([{"id": 1, "name": "A"}] * 30).encode()
        for kind in ("quizzes", "announcements", "files"):
            pages[c, kind, "1"] = b"[]"
    pages["2", "assignments", "2"] = json.dumps([{"id": 1, "name": "A"}] * (count - 458)).encode()
    extra = size - sum(map(len, pages.values()))
    for index, key in enumerate(pages):
        pages[key] += b" " * (extra // len(pages) + int(index < extra % len(pages)))

    class Compressed(httpx.AsyncByteStream):
        async def __aiter__(self):
            raw = gzip.compress(payloads[self])
            for offset in range(0, len(raw), 61):
                await asyncio.sleep(0)
                yield raw[offset : offset + 61]

    payloads = {}

    async def handle(request):
        course, kind = resource(request)
        page = request.url.params.get("page", "1")
        headers = {"content-encoding": "gzip"}
        if kind == "assignments" and page == "1":
            headers["Link"] = '<?page=2>; rel="next"'
        stream = Compressed()
        payloads[stream] = pages[course, kind, page]
        return httpx.Response(200, stream=stream, headers=headers)

    if count == 499 and size == 4194303:
        rows = await run(handle)
        assert len(rows) == 2 * len(COURSES)
        assert sum(map(len, payloads.values())) == size
    else:
        with pytest.raises(CanvasLimit):
            await run(handle)


@pytest.mark.parametrize("reason", ["auth", "budget", "cancel", "outer"])
async def test_failure_aborts_and_joins_inflight(reason):
    entered, closed = [], []
    full = asyncio.Event()
    warnings = []

    async def check():
        return not (reason == "cancel" and full.is_set())

    async def handle(request):
        course, _ = resource(request)
        entered.append(course)
        if len(entered) == 4:
            full.set()
        try:
            await full.wait()
            if course == "8":
                if reason == "auth":
                    return httpx.Response(401)
                if reason == "budget":
                    return httpx.Response(200, content=b" " * 4194304)
            await asyncio.Event().wait()
        finally:
            closed.append(course)

    task = asyncio.create_task(run(handle, warnings=warnings, check=check))
    await asyncio.wait_for(full.wait(), 3)
    if reason == "outer":
        task.cancel()
    with pytest.raises(
        {
            "auth": httpx.HTTPStatusError,
            "budget": CanvasLimit,
            "cancel": InterruptedError,
            "outer": asyncio.CancelledError,
        }[reason]
    ):
        await asyncio.wait_for(task, 3)
    assert sorted(entered) == sorted(closed) == sorted(COURSES[:4])
    assert not warnings


@pytest.mark.parametrize("count,size", [(499, 4194303), (500, 4194303), (499, 4194304)])
async def test_files_share_exact_limits_before_filtering(count, size):
    info = b'{"id":7,"name":"A"}'
    files = json.dumps([{"id": 1, "hidden": True}] * (count - 1)).encode()

    def handle(request):
        _, kind = resource(request)
        if kind == "course":
            return httpx.Response(200, content=info)
        if kind == "files":
            # 三个空数组也占用解压后的字节预算。
            return httpx.Response(200, content=files.ljust(size - len(info) - 6))
        return httpx.Response(200, json=[])

    async with httpx.AsyncClient(transport=httpx.MockTransport(handle)) as client:
        result = fetch_canvas(client, ORIGIN, {"courseIds": ["7"]}, {}, active, [])
        if count == 499 and size == 4194303:
            assert [row.record_id for row in await result] == ["course:7"]
        else:
            with pytest.raises(CanvasLimit):
                await result


@pytest.mark.parametrize("mode", ["hidden", "scope", "cancel", "forbidden", "unsafe"])
async def test_files_paging_with_late_change(mode):
    requests = []
    warnings = []

    async def check():
        return mode != "cancel" or not requests

    def handler(request):
        course, kind = resource(request)
        if kind == "course":
            return httpx.Response(200, json={"id": course, "name": course})
        if kind != "files":
            return httpx.Response(200, json=[])
        requests.append(request.url)
        if len(requests) == 1:
            link = "https://other.example/files" if mode == "unsafe" else "?page=2"
            return httpx.Response(200, json=[{"id": 1}], headers={"Link": f'<{link}>; rel="next"'})
        if mode == "forbidden":
            return httpx.Response(403)
        return httpx.Response(
            200, json=[{"id": 1, "hidden": True, "course_id": 8 if mode == "scope" else 7}]
        )

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        result = fetch_canvas(client, ORIGIN, {"courseIds": ["7"]}, {}, check, warnings)
        if mode in ("cancel", "scope", "unsafe"):
            with pytest.raises(InterruptedError if mode == "cancel" else ValueError):
                await result
            assert len(requests) == (2 if mode == "scope" else 1) and not warnings
        else:
            assert [row.record_id for row in await result] == ["course:7"]
            assert len(requests) == 2
            expected = [{"resource": "files", "status": 403, "count": 1}]
            assert warnings == (expected if mode == "forbidden" else [])
