"""首轮联调的跨设备命令、回执、快照及异常响应回归测试。"""

from __future__ import annotations

import asyncio
from collections import Counter
from collections.abc import AsyncIterator
from datetime import UTC, datetime
from uuid import UUID, uuid4

import httpx
import pytest
from fastapi import FastAPI
from redis.exceptions import ConnectionError as RedisConnectionError

from kaixu_api.core.config import Settings
from kaixu_api.main import create_app
from kaixu_api.modules.collaboration.models import WorkspaceMember
from kaixu_api.modules.sync.router import MAX_SYNC_PUSH_BYTES
from kaixu_api.modules.sync.scopes import ScopeRevisionRepository
from kaixu_api.modules.workspaces.models import Workspace

BASE = "/api/v1"


async def test_workspace_lifecycle_and_replay_keeps_confirmed_version(
    api_client: httpx.AsyncClient, register_user
) -> None:
    headers = (await register_user("workspace@example.com"))["headers"]
    workspace_id = str(uuid4())
    body = {"id": workspace_id, "kind": "PROJECT", "name": "旧名称"}
    create_headers = {**headers, "Idempotency-Key": str(uuid4())}
    created = await api_client.post(f"{BASE}/workspaces", json=body, headers=create_headers)
    assert created.status_code == 201, created.text
    assert created.json()["version"] == 1

    path = f"{BASE}/workspaces/{workspace_id}"
    updated = await api_client.patch(
        path,
        json={"name": "新名称", "baseVersion": 1, "description": None},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert updated.status_code == 200, updated.text
    assert updated.json()["version"] == 2
    replay = await api_client.post(f"{BASE}/workspaces", json=body, headers=create_headers)
    assert replay.status_code == 201, replay.text
    assert replay.json() == created.json()

    reused = await api_client.post(
        f"{BASE}/workspaces", json={**body, "name": "其他名称"}, headers=create_headers
    )
    assert (reused.status_code, reused.json()["code"]) == (409, "OPERATION_ID_REUSED")
    stale = await api_client.patch(
        path,
        json={"name": "旧提交", "baseVersion": 1},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert (stale.status_code, stale.json()["currentVersion"]) == (409, 2)

    archived = await api_client.post(
        f"{path}:archive",
        json={"baseVersion": 2},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert archived.status_code == 200, archived.text
    assert archived.json()["status"] == "ARCHIVED"
    assert (await api_client.get(f"{BASE}/workspaces", headers=headers)).json()["items"] == []
    denied = await api_client.post(
        f"{BASE}/tasks",
        json={"id": str(uuid4()), "title": "任务", "workspaceId": workspace_id},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert (denied.status_code, denied.json()["code"]) == (409, "WORKSPACE_ARCHIVED")
    restored = await api_client.post(
        f"{path}:restore",
        json={"baseVersion": 3},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert restored.status_code == 200, restored.text
    assert restored.json() == (await api_client.get(path, headers=headers)).json()
    assert restored.json()["version"] == 4


async def test_archived_course_rejects_new_links_and_keeps_existing_link(
    api_client: httpx.AsyncClient, register_user
) -> None:
    headers = (await register_user("course-link@example.com"))["headers"]
    workspaces = f"{BASE}/workspaces"

    async def create_workspace(body: dict) -> httpx.Response:
        return await api_client.post(
            workspaces, json=body, headers={**headers, "Idempotency-Key": str(uuid4())}
        )

    course_id, project_id = str(uuid4()), str(uuid4())
    course = await create_workspace({"id": course_id, "kind": "COURSE", "name": "课程"})
    assert course.status_code == 201, course.text
    project = await create_workspace({
        "id": project_id, "kind": "PROJECT", "name": "项目", "linkedCourseId": course_id,
    })
    assert project.status_code == 201, project.text
    scope = f"workspace:{project_id}"
    archived = await api_client.post(
        f"{workspaces}/{course_id}:archive",
        json={"baseVersion": 1},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert archived.status_code == 200, archived.text

    denied = await create_workspace({
        "id": str(uuid4()), "kind": "PROJECT", "name": "新项目", "linkedCourseId": course_id,
    })
    assert denied.status_code == 400, denied.text
    assert denied.json()["errors"][0]["field"] == "linkedCourseId"

    operation_id = str(uuid4())
    rejected_set = await api_client.post(
        f"{BASE}/sync/push",
        json={"operations": [{
            "type": "WORKSPACE_UPDATE", "operationId": operation_id,
            "entityId": project_id, "baseVersion": 1,
            "payload": {"courseRelation": {"action": "SET", "courseId": course_id}},
        }]},
        headers=headers,
    )
    assert rejected_set.status_code == 200, rejected_set.text
    assert rejected_set.json()["results"] == [{
        "operationId": operation_id, "status": "REJECTED", "code": "VALIDATION_FAILED",
        "errors": [{"field": "courseRelation.courseId", "message": "不能关联已归档的课程。"}],
    }]
    previous = await api_client.get(
        f"{BASE}/sync/pull", params={"scopeKey": scope, "revision": "1"}, headers=headers
    )
    assert (previous.status_code, previous.json()["code"]) == (409, "SNAPSHOT_CHANGED")

    kept = await api_client.patch(
        f"{workspaces}/{project_id}",
        json={"baseVersion": 1, "name": "改名项目", "courseRelation": {"action": "KEEP"}},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert kept.status_code == 200, kept.text
    assert kept.json()["version"] == 2
    assert kept.json()["courseRelation"] == {
        "state": "ACCESSIBLE", "courseId": course_id, "name": "课程", "status": "ARCHIVED",
    }


async def test_offline_task_is_confirmed_once_and_visible_in_paginated_snapshot(
    api_client: httpx.AsyncClient, register_user
) -> None:
    headers = (await register_user("sync@example.com"))["headers"]
    workspace_id, task_id, receipt_id = (str(uuid4()) for _ in range(3))
    workspace = await api_client.post(
        f"{BASE}/workspaces",
        json={"id": workspace_id, "kind": "COURSE", "name": "软件工程"},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert workspace.status_code == 201, workspace.text
    payload = {"title": "  准备汇报  ", "workspaceId": workspace_id}
    operation = {
        "type": "TASK_CREATE", "operationId": receipt_id, "entityId": task_id, "payload": payload
    }
    invalid = {**operation, "operationId": str(uuid4()), "payload": {"title": " "}}
    skipped = {**operation, "operationId": str(uuid4()), "dependsOn": [invalid["operationId"]]}
    pushed = await api_client.post(
        f"{BASE}/sync/push", json={"operations": [invalid, skipped, operation]}, headers=headers
    )
    assert pushed.status_code == 200, pushed.text
    results = pushed.json()["results"]
    assert [item["status"] for item in results] == ["REJECTED", "SKIPPED", "APPLIED"]
    assert results[0]["errors"][0]["field"] == "payload.title"
    receipt = await api_client.get(f"{BASE}/sync/operations/{receipt_id}", headers=headers)
    assert receipt.json() == results[2]
    assert results[2]["entityVersion"] == 1
    assert (await api_client.get(
        f"{BASE}/sync/operations/{skipped['operationId']}", headers=headers
    )).status_code == 404

    second_device = await api_client.post(
        f"{BASE}/auth/login",
        json={
            "email": "sync@example.com",
            "password": "StrongPassword123!",
            "deviceId": str(uuid4()),
        },
    )
    assert second_device.status_code == 200, second_device.text
    second_headers = {"Authorization": f"Bearer {second_device.json()['accessToken']}"}
    replay = await api_client.post(
        f"{BASE}/tasks",
        json={"id": task_id, **payload},
        headers={**second_headers, "Idempotency-Key": receipt_id},
    )
    assert replay.status_code == 201, replay.text
    listed = await api_client.get(f"{BASE}/tasks", headers=second_headers)
    assert listed.json() == {"items": [replay.json()], "nextCursor": None}
    assert replay.json()["title"] == "准备汇报"
    detail = await api_client.get(f"{BASE}/tasks/{task_id}", headers=headers)
    assert detail.json() == replay.json()

    scope = f"workspace:{workspace_id}"
    reconciled = await api_client.post(
        f"{BASE}/sync/scopes", json={"knownScopeKeys": []}, headers=headers
    )
    assert reconciled.status_code == 200, reconciled.text
    revision = next(
        item["revision"] for item in reconciled.json()["scopes"] if item["scopeKey"] == scope
    )
    params = {"scopeKey": scope, "revision": revision, "limit": 1}
    first = await api_client.get(f"{BASE}/sync/pull", params=params, headers=headers)
    assert first.status_code == 200, first.text
    assert first.json()["complete"] is False
    assert first.json()["items"] == [{"entityType": "WORKSPACE", "record": workspace.json()}]
    params["cursor"] = first.json()["nextCursor"]
    final = await api_client.get(f"{BASE}/sync/pull", params=params, headers=headers)
    assert final.json()["items"] == [{"entityType": "TASK", "record": replay.json()}]
    assert final.json()["complete"] is True
    assert final.json()["nextCursor"] is None

    new_task = await api_client.post(
        f"{BASE}/tasks",
        json={"id": str(uuid4()), **payload},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert new_task.status_code == 201, new_task.text
    stale = await api_client.get(f"{BASE}/sync/pull", params=params, headers=headers)
    assert (stale.status_code, stale.json()["code"]) == (409, "SNAPSHOT_CHANGED")


async def test_parallel_personal_tasks_advance_scope_without_losing_a_write(
    api_client: httpx.AsyncClient, register_user
) -> None:
    headers = (await register_user("personal@example.com"))["headers"]
    task_ids = [str(uuid4()), str(uuid4())]
    responses = await asyncio.gather(*(
        api_client.post(
            f"{BASE}/tasks",
            json={"id": task_id, "title": "个人任务"},
            headers={**headers, "Idempotency-Key": str(uuid4())},
        )
        for task_id in task_ids
    ))
    assert [resp.status_code for resp in responses] == [201, 201], [r.text for r in responses]
    snap = await api_client.get(
        f"{BASE}/sync/pull", params={"scopeKey": "me", "revision": "2"}, headers=headers
    )
    assert snap.status_code == 200, snap.text
    assert {item["record"]["id"] for item in snap.json()["items"]} == set(task_ids)


@pytest.mark.parametrize("fields", [
    {"workspace_id": None},
    {"deadlineDate": 1797552000},
    {"deadlineAt": "2026-12-20T11:00:00"},
    {"deadlineDate": "2026-12-20", "deadlineAt": "2026-12-20T11:00:00+08:00"},
])
async def test_task_rejects_non_contract_fields(
    api_client: httpx.AsyncClient, register_user, fields: dict
) -> None:
    headers = (await register_user("deadline@example.com"))["headers"]
    response = await api_client.post(
        f"{BASE}/tasks",
        json={"id": str(uuid4()), "title": "任务", **fields},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert response.status_code == 400, response.text
    assert response.json()["code"] == "VALIDATION_FAILED"


async def test_revoked_scope_hides_task_and_receipt(
    api_app: FastAPI, api_client: httpx.AsyncClient, register_user
) -> None:
    owner = await register_user("owner@example.com")
    member = await register_user("member@example.com")
    workspace_id = uuid4()
    scope = f"workspace:{workspace_id}"
    course_id = str(uuid4())
    course = await api_client.post(
        f"{BASE}/workspaces",
        json={"id": course_id, "kind": "COURSE", "name": "个人课程"},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert course.status_code == 201, course.text
    created = await api_client.post(
        f"{BASE}/workspaces",
        json={
            "id": str(workspace_id),
            "kind": "PROJECT",
            "name": "共享项目",
            "linkedCourseId": course_id,
        },
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert created.status_code == 201, created.text
    user_id = UUID(member["user"]["id"])
    member_id = uuid4()
    sessions = api_app.state.db.session_factory()
    async with sessions.begin() as session:
        workspace = await session.get(Workspace, workspace_id)
        workspace.visibility = "SHARED"
        workspace.sharing_confirmed_at = datetime.now(UTC)
        session.add(WorkspaceMember(id=member_id, workspace_id=workspace_id, user_id=user_id))
        await ScopeRevisionRepository(session).bump(scope, user_id=user_id)

    shared = await api_client.get(f"{BASE}/workspaces/{workspace_id}", headers=member["headers"])
    assert shared.json()["courseRelation"] == {"state": "PRIVATE", "label": "私人课程"}
    task_id, receipt_id = str(uuid4()), str(uuid4())
    task = await api_client.post(
        f"{BASE}/tasks",
        json={"id": task_id, "title": "项目任务", "workspaceId": str(workspace_id)},
        headers={**member["headers"], "Idempotency-Key": receipt_id},
    )
    assert task.status_code == 201, task.text
    async with sessions.begin() as session:
        membership = await session.get(WorkspaceMember, member_id)
        membership.status = "REMOVED"
        membership.left_at = datetime.now(UTC)
        await ScopeRevisionRepository(session).bump(scope, user_id=user_id)

    headers = member["headers"]
    scopes = await api_client.post(
        f"{BASE}/sync/scopes", json={"knownScopeKeys": [scope]}, headers=headers
    )
    assert scopes.json()["revokedScopeKeys"] == [scope]
    pull = await api_client.get(
        f"{BASE}/sync/pull", params={"scopeKey": scope, "revision": "3"}, headers=headers
    )
    receipt = await api_client.get(f"{BASE}/sync/operations/{receipt_id}", headers=headers)
    for response in (pull, receipt):
        assert response.status_code == 403, response.text
        assert response.json()["code"] == "MEMBERSHIP_REVOKED"
        assert response.json()["scopeKey"] == scope
    assert (await api_client.get(f"{BASE}/tasks/{task_id}", headers=headers)).status_code == 404


async def test_sync_push_rejects_oversized_unparsed_stream(api_client: httpx.AsyncClient) -> None:
    async def body() -> AsyncIterator[bytes]:
        yield b"{" * MAX_SYNC_PUSH_BYTES
        yield b"{"

    response = await api_client.post(
        f"{BASE}/sync/push", content=body(), headers={"Content-Type": "application/json"}
    )
    assert response.status_code == 413
    assert response.json()["code"] == "REQUEST_TOO_LARGE"


async def test_auth_rate_limit_and_dependency_failure(
    api_app: FastAPI, api_client: httpx.AsyncClient
) -> None:
    class RedisStub:
        counts: Counter[str] = Counter()
        unavailable = False

        async def eval(self, script: str, keys: int, key: str, window: int, quota: int) -> int:
            if self.unavailable:
                raise RedisConnectionError("unavailable")
            self.counts[key] += 1
            return window if self.counts[key] > quota else 0

    redis = RedisStub()
    api_app.state.redis = redis
    body = {"email": "unknown@example.com", "password": "password", "deviceId": str(uuid4())}
    for _ in range(5):
        assert (await api_client.post(f"{BASE}/auth/login", json=body)).status_code == 401
    limited = await api_client.post(f"{BASE}/auth/login", json=body)
    assert limited.status_code == 429
    assert limited.headers["Retry-After"] == "300"
    assert limited.json()["code"] == "RATE_LIMITED"
    redis.unavailable = True
    unavailable = await api_client.post(f"{BASE}/auth/login", json=body)
    assert unavailable.status_code == 503
    assert unavailable.json()["code"] == "SERVICE_UNAVAILABLE"


async def test_unconfigured_database_returns_problem() -> None:
    app = create_app(Settings(env="test", database_url=None, redis_url=None))
    async with app.router.lifespan_context(app), httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url="http://testserver"
    ) as client:
        response = await client.post(
            f"{BASE}/auth/login",
            json={"email": "test@example.com", "password": "password", "deviceId": str(uuid4())},
        )
    assert response.status_code == 503
    assert response.headers["Content-Type"] == "application/problem+json"
    assert response.headers["X-Request-Id"] == response.json()["requestId"]
