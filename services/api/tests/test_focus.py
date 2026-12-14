"""验证番茄钟 HTTP 生命周期、并发与私有数据隔离。"""

from __future__ import annotations

import asyncio
from datetime import UTC, datetime, timedelta
from uuid import uuid4

import httpx
import pytest

from kaixu_api.modules.focus import service as focus_service

BASE = "/api/v1"
FOCUS = f"{BASE}/focus-sessions"


@pytest.fixture
def clock(monkeypatch):
    class FocusClock(datetime):
        instant = datetime(2026, 12, 12, 15, 59, 30, tzinfo=UTC)

        @classmethod
        def now(cls, tz=None):
            return cls.instant.astimezone(tz)

    monkeypatch.setattr(focus_service, "datetime", FocusClock)
    return FocusClock


async def create_task(client: httpx.AsyncClient, headers: dict) -> str:
    response = await client.post(
        f"{BASE}/tasks",
        json={"id": str(uuid4()), "title": "复习"},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert response.status_code == 201, response.text
    return response.json()["id"]


def segment(base: datetime, start: int, end: int, kind: str = "FOREGROUND") -> dict:
    return {
        "clientSegmentId": str(uuid4()),
        "kind": kind,
        "startedAt": (base + timedelta(seconds=start)).isoformat(),
        "endsAt": (base + timedelta(seconds=end)).isoformat(),
    }


async def test_focus_lifecycle_daily_totals_and_privacy(api_client, register_user, clock) -> None:
    owner = (await register_user("focus-owner@example.com"))["headers"]
    other = (await register_user("focus-other@example.com"))["headers"]
    task_id = await create_task(api_client, owner)
    body = {"clientSessionId": str(uuid4()), "taskId": task_id, "targetMinutes": 1}
    inaccessible = await api_client.post(FOCUS, headers=other, json=body)
    assert inaccessible.status_code == 404, inaccessible.text

    started = await api_client.post(FOCUS, headers=owner, json=body)
    assert started.status_code == 201, started.text
    path = f"{FOCUS}/{started.json()['id']}"
    assert (await api_client.get(path, headers=other)).status_code == 404
    assert (await api_client.post(f"{path}:stop", headers=other)).status_code == 404
    assert (await api_client.post(FOCUS, headers=owner, json=body)).json() == started.json()

    start_time = clock.instant
    clock.instant += timedelta(seconds=35)
    first = segment(start_time, 0, 32)
    first_upload = await api_client.post(
        f"{path}/segments", headers=owner, json={"segments": [first]}
    )
    assert first_upload.status_code == 200, first_upload.text
    assert first_upload.json()["effectiveSeconds"] == 32

    overlap = await api_client.post(
        f"{path}/segments",
        headers=owner,
        json={"segments": [segment(start_time, 32, 34), segment(start_time, 20, 28)]},
    )
    assert (overlap.status_code, overlap.json()["code"]) == (409, "FOCUS_SEGMENT_OVERLAP")
    assert (await api_client.get(path, headers=owner)).json() == first_upload.json()

    pause_body = {"baseVersion": first_upload.json()["version"]}
    paused = await api_client.post(f"{path}:pause", headers=owner, json=pause_body)
    assert paused.status_code == 200, paused.text
    assert paused.json()["status"] == "PAUSED"
    assert (
        await api_client.post(f"{path}:pause", headers=owner, json=pause_body)
    ).json() == paused.json()

    clock.instant += timedelta(seconds=20)
    resume_body = {"baseVersion": paused.json()["version"]}
    resumed = await api_client.post(f"{path}:resume", headers=owner, json=resume_body)
    assert resumed.status_code == 200, resumed.text
    assert resumed.json()["status"] == "ACTIVE"
    late_pause = await api_client.post(f"{path}:pause", headers=owner, json=pause_body)
    assert (late_pause.status_code, late_pause.json()["code"]) == (409, "VERSION_CONFLICT")

    clock.instant += timedelta(seconds=11)
    late = await api_client.post(
        f"{path}/segments", headers=owner, json={"segments": [segment(start_time, 36, 46)]}
    )
    assert (late.status_code, late.json()["code"]) == (400, "VALIDATION_FAILED")
    second = segment(start_time, 55, 65, "BACKGROUND")
    uploaded = await api_client.post(
        f"{path}/segments", headers=owner, json={"segments": [first, second, second]}
    )
    assert uploaded.status_code == 200, uploaded.text
    assert uploaded.json()["effectiveSeconds"] == 42
    reused = await api_client.post(
        f"{path}/segments", headers=owner, json={"segments": [{**first, "kind": "BACKGROUND"}]}
    )
    assert (reused.status_code, reused.json()["code"]) == (409, "OPERATION_ID_REUSED")

    stop_body = {"note": "完成复习"}
    stopped = await api_client.post(f"{path}:stop", headers=owner, json=stop_body)
    assert stopped.status_code == 200, stopped.text
    assert stopped.json()["status"] == "COMPLETED"
    assert stopped.json()["result"] == "MET"
    assert stopped.json()["ratio"] == 0.7
    assert (
        await api_client.post(f"{path}:stop", headers=owner, json=stop_body)
    ).json() == stopped.json()
    replayed = await api_client.post(f"{path}/segments", headers=owner, json={"segments": [second]})
    assert replayed.json() == stopped.json()
    task = await api_client.get(f"{BASE}/tasks/{task_id}", headers=owner)
    assert task.json()["status"] == "TODO"

    summary = f"{BASE}/focus-summary"
    before_midnight = await api_client.get(summary, headers=owner, params={"date": "2026-12-12"})
    after_midnight = await api_client.get(summary, headers=owner, params={"date": "2026-12-13"})
    other_day = await api_client.get(summary, headers=other, params={"date": "2026-12-12"})
    assert before_midnight.json() == {
        "date": "2026-12-12",
        "sessionCount": 1,
        "metCount": 1,
        "foregroundSeconds": 30,
        "backgroundSeconds": 0,
        "effectiveSeconds": 30,
    }
    assert after_midnight.json() == {
        "date": "2026-12-13",
        "sessionCount": 0,
        "metCount": 0,
        "foregroundSeconds": 2,
        "backgroundSeconds": 10,
        "effectiveSeconds": 12,
    }
    assert other_day.json()["effectiveSeconds"] == 0


async def test_concurrent_focus_starts_and_paused_session_reserve_one_slot(
    api_client, register_user
) -> None:
    headers = (await register_user("focus-concurrent@example.com"))["headers"]
    task_id = await create_task(api_client, headers)
    first, second = [
        {"clientSessionId": str(uuid4()), "taskId": task_id, "targetMinutes": 2} for _ in range(2)
    ]
    responses = await asyncio.gather(
        api_client.post(FOCUS, headers=headers, json=first),
        api_client.post(FOCUS, headers=headers, json=second),
    )
    assert sorted(item.status_code for item in responses) == [201, 409]
    created = next(item.json() for item in responses if item.status_code == 201)
    denied = next(item.json() for item in responses if item.status_code == 409)
    assert denied["code"] == "FOCUS_ALREADY_ACTIVE"
    path = f"{FOCUS}/{created['id']}"
    paused = await api_client.post(f"{path}:pause", headers=headers, json={"baseVersion": 1})
    assert paused.status_code == 200, paused.text

    unused = next(
        item for item in (first, second) if item["clientSessionId"] != created["clientSessionId"]
    )
    retry = await api_client.post(FOCUS, headers=headers, json=unused)
    assert (retry.status_code, retry.json()["code"]) == (409, "FOCUS_ALREADY_ACTIVE")
    stopped = await api_client.post(f"{path}:stop", headers=headers)
    assert stopped.status_code == 200, stopped.text
    assert stopped.json()["result"] == "NOT_MET"
    reopened = await api_client.post(FOCUS, headers=headers, json=unused)
    assert reopened.status_code == 201, reopened.text
