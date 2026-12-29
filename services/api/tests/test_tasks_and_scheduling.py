"""任务完整闭环、阶段 DAG、固定事件、个人工作时段与同步扩容端到端测试。"""

from __future__ import annotations

from datetime import UTC, datetime, timedelta
from uuid import uuid4

import httpx

BASE = "/api/v1"


async def _setup_shared_project(
    client: httpx.AsyncClient,
    register_user,
    prefix: str,
) -> tuple[dict, dict, str]:
    owner = await register_user(f"{prefix}-owner@example.com", "所有者")
    member = await register_user(f"{prefix}-member@example.com", "成员")
    project_id = str(uuid4())
    ws = await client.post(
        f"{BASE}/workspaces",
        json={"id": project_id, "kind": "PROJECT", "name": f"协作项目-{prefix}"},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert ws.status_code == 201, ws.text
    shared = await client.post(
        f"{BASE}/workspaces/{project_id}:confirm-sharing",
        json={"baseVersion": 1, "revision": "1"},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert shared.status_code == 200, shared.text
    inv = (
        await client.post(
            f"{BASE}/workspaces/{project_id}/invitations",
            json={},
            headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        )
    ).json()
    joined = await client.post(
        f"{BASE}/invitations:accept",
        json={"token": inv["token"]},
        headers={**member["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert joined.status_code == 200, joined.text
    return owner, member, project_id


async def test_task_patch_complete_reopen_delete_and_session_isolation(
    api_client: httpx.AsyncClient,
    register_user,
) -> None:
    owner, member, pid = await _setup_shared_project(api_client, register_user, "task-life")
    outsider = await register_user("task-outsider@example.com", "外部人员")

    task_id = str(uuid4())
    created = await api_client.post(
        f"{BASE}/tasks",
        json={
            "id": task_id,
            "title": "初始任务",
            "workspaceId": pid,
            "deadlineDate": "2026-12-20",
            "estimatedMinutes": 120,
        },
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert created.status_code == 201, created.text

    # 非成员不可被指派为负责人
    bad_assignee = await api_client.patch(
        f"{BASE}/tasks/{task_id}",
        json={"baseVersion": 1, "assigneeUserId": outsider["user"]["id"]},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert (bad_assignee.status_code, bad_assignee.json()["code"]) == (400, "VALIDATION_FAILED")

    # 正常编辑：切换截止为精确时刻（自动清空 deadlineDate）、设置负责人与阻碍说明
    patched = await api_client.patch(
        f"{BASE}/tasks/{task_id}",
        json={
            "baseVersion": 1,
            "title": "更新后任务",
            "status": "IN_PROGRESS",
            "priority": "HIGH",
            "deadlineAt": "2026-12-22T20:00:00+08:00",
            "assigneeUserId": member["user"]["id"],
            "blockedNote": "等待接口评审",
        },
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert patched.status_code == 200, patched.text
    assert patched.json()["version"] == 2
    assert patched.json()["deadlineDate"] is None
    assert patched.json()["deadlineAt"] is not None
    assert patched.json()["assigneeUserId"] == member["user"]["id"]
    assert patched.json()["blockedNote"] == "等待接口评审"

    # 所有者与成员各自创建 1 条历史时段 + 1 条未来时段
    now = datetime.now(UTC)
    past_start = (now - timedelta(hours=3)).isoformat()
    past_end = (now - timedelta(hours=2)).isoformat()
    future_start = (now + timedelta(hours=4)).isoformat()
    future_end = (now + timedelta(hours=5)).isoformat()

    owner_past = str(uuid4())
    owner_future = str(uuid4())
    member_future = str(uuid4())
    for sid, headers, s_at, e_at, note in (
        (owner_past, owner["headers"], past_start, past_end, "所有者历史时段"),
        (owner_future, owner["headers"], future_start, future_end, "所有者未来时段"),
        (member_future, member["headers"], future_start, future_end, "成员未来时段"),
    ):
        resp = await api_client.post(
            f"{BASE}/work-sessions",
            json={"id": sid, "taskId": task_id, "startsAt": s_at, "endsAt": e_at, "note": note},
            headers={**headers, "Idempotency-Key": str(uuid4())},
        )
        assert resp.status_code == 201, resp.text

    # 旧预览漏掉新时段、版本过期、混入他人时段，都不能修改任务或时段。
    for reviewed in ({}, {owner_future: 2}, {owner_future: 1, member_future: 1}):
        refused = await api_client.post(
            f"{BASE}/tasks/{task_id}:complete",
            json={
                "baseVersion": 2, "sessionPolicy": "CANCEL_FUTURE", "reviewedSessions": reviewed,
            },
            headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        )
        assert refused.status_code == 409, refused.text
        assert "VERSION_CONFLICT" in refused.text
        assert member_future not in refused.text

    # 所有者完成任务（CANCEL_FUTURE）：只取消所有者自己的未来时段，历史时段与成员时段不动
    complete_key = str(uuid4())
    completed = await api_client.post(
        f"{BASE}/tasks/{task_id}:complete",
        json={"baseVersion": 2, "sessionPolicy": "CANCEL_FUTURE"},
        headers={**owner["headers"], "Idempotency-Key": complete_key},
    )
    assert completed.status_code == 200, completed.text
    assert completed.json()["task"]["status"] == "COMPLETED"
    assert completed.json()["task"]["version"] == 3
    assert completed.json()["sessions"] == {
        "retained": 0,
        "cancelled": 1,
        "historicalRetained": 1,
    }
    # 幂等重放返回完全一致的结果
    replay = await api_client.post(
        f"{BASE}/tasks/{task_id}:complete",
        json={"baseVersion": 2, "sessionPolicy": "CANCEL_FUTURE"},
        headers={**owner["headers"], "Idempotency-Key": complete_key},
    )
    assert replay.status_code == 200 and replay.json() == completed.json()

    # 核对成员未来时段完全未受影响
    member_sessions = (
        await api_client.get(f"{BASE}/work-sessions", headers=member["headers"])
    ).json()["items"]
    assert [s["id"] for s in member_sessions] == [member_future]
    assert member_sessions[0]["cancelledAt"] is None

    # 重开任务：状态恢复 TODO，且已取消的工作时段不会自动重建
    reopened = await api_client.post(
        f"{BASE}/tasks/{task_id}:reopen",
        json={"baseVersion": 3},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert reopened.status_code == 200 and reopened.json()["status"] == "TODO"
    assert reopened.json().get("completedAt") is None
    owner_active = (await api_client.get(f"{BASE}/work-sessions", headers=owner["headers"])).json()[
        "items"
    ]
    assert [s["id"] for s in owner_active] == [owner_past]

    # 软删除任务：所有者与成员的工作时段均脱链保留（note 不丢失）
    deleted = await api_client.delete(
        f"{BASE}/tasks/{task_id}",
        params={"baseVersion": 4},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert deleted.status_code == 204
    assert (
        await api_client.get(f"{BASE}/tasks/{task_id}", headers=owner["headers"])
    ).status_code == 404
    member_after_del = (
        await api_client.get(f"{BASE}/work-sessions", headers=member["headers"])
    ).json()["items"]
    assert member_after_del[0]["taskId"] is None
    assert member_after_del[0]["detachedAt"] is not None
    assert member_after_del[0]["note"] == "成员未来时段"

    # 对已删任务继续 PATCH 返回 409 ENTITY_DELETED
    after_del_patch = await api_client.patch(
        f"{BASE}/tasks/{task_id}",
        json={"baseVersion": 5, "title": "不应成功"},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert (after_del_patch.status_code, after_del_patch.json()["code"]) == (409, "ENTITY_DELETED")


async def test_task_private_my_state_and_stages_dag(
    api_client: httpx.AsyncClient,
    register_user,
) -> None:
    owner, member, pid = await _setup_shared_project(api_client, register_user, "stage-dag")
    task_id = str(uuid4())
    assert (
        await api_client.post(
            f"{BASE}/tasks",
            json={"id": task_id, "title": "多阶段任务", "workspaceId": pid},
            headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        )
    ).status_code == 201

    # 本人剩余估时严格按账号隔离
    assert (
        await api_client.put(
            f"{BASE}/tasks/{task_id}/my-state",
            json={"remainingMinutes": 90},
            headers=owner["headers"],
        )
    ).json()["remainingMinutes"] == 90
    assert (
        await api_client.put(
            f"{BASE}/tasks/{task_id}/my-state",
            json={"remainingMinutes": 35},
            headers=member["headers"],
        )
    ).json()["remainingMinutes"] == 35
    assert (
        await api_client.get(f"{BASE}/tasks/{task_id}/my-state", headers=owner["headers"])
    ).json()["remainingMinutes"] == 90
    assert (
        await api_client.get(f"{BASE}/tasks/{task_id}/my-state", headers=member["headers"])
    ).json()["remainingMinutes"] == 35
    # 共享任务响应不含任何私有剩余估时字段
    task_doc = (await api_client.get(f"{BASE}/tasks/{task_id}", headers=member["headers"])).json()
    assert "remainingMinutes" not in task_doc

    # 创建阶段 A -> B -> C
    s1 = await api_client.post(
        f"{BASE}/tasks/{task_id}/stages",
        json={"baseVersion": 1, "name": "阶段 A", "estimatedMinutes": 30},
        headers=owner["headers"],
    )
    assert s1.status_code == 201, s1.text
    id_a = s1.json()["stage"]["id"]

    s2 = await api_client.post(
        f"{BASE}/tasks/{task_id}/stages",
        json={"baseVersion": 2, "name": "阶段 B", "dependsOn": [id_a]},
        headers=owner["headers"],
    )
    assert s2.status_code == 201, s2.text
    id_b = s2.json()["stage"]["id"]

    s3 = await api_client.post(
        f"{BASE}/tasks/{task_id}/stages",
        json={"baseVersion": 3, "name": "阶段 C", "dependsOn": [id_b]},
        headers=owner["headers"],
    )
    assert s3.status_code == 201, s3.text
    id_c = s3.json()["stage"]["id"]

    # 完成阶段 A 不自动完成父任务
    upd_a = await api_client.patch(
        f"{BASE}/tasks/{task_id}/stages/{id_a}",
        json={"baseVersion": 4, "status": "COMPLETED"},
        headers=owner["headers"],
    )
    assert upd_a.status_code == 200 and upd_a.json()["stage"]["completedAt"] is not None
    assert (await api_client.get(f"{BASE}/tasks/{task_id}", headers=owner["headers"])).json()[
        "status"
    ] == "TODO"

    # 依赖成环检测：A -> C（结合 C -> B -> A 构成环）必须返回 400
    cyclic = await api_client.put(
        f"{BASE}/tasks/{task_id}/stages/dependencies",
        json={"baseVersion": 5, "dependencies": [{"stageId": id_a, "dependsOn": [id_c]}]},
        headers=owner["headers"],
    )
    assert (cyclic.status_code, cyclic.json()["code"]) == (400, "VALIDATION_FAILED")

    # 重排阶段顺序
    reordered = await api_client.put(
        f"{BASE}/tasks/{task_id}/stages:reorder",
        json={"baseVersion": 5, "stageIds": [id_c, id_b, id_a]},
        headers=owner["headers"],
    )
    assert reordered.status_code == 200
    assert [item["id"] for item in reordered.json()["items"]] == [id_c, id_b, id_a]

    # 删除阶段 B，自动清理 C 对 B 的依赖
    deleted_b = await api_client.delete(
        f"{BASE}/tasks/{task_id}/stages/{id_b}",
        params={"baseVersion": 6},
        headers=owner["headers"],
    )
    assert deleted_b.status_code == 200
    stage_c_after = next(item for item in deleted_b.json()["items"] if item["id"] == id_c)
    assert stage_c_after["dependsOn"] == []


async def test_scheduling_half_open_conflicts_archived_exception_and_sync_isolation(
    api_client: httpx.AsyncClient,
    register_user,
) -> None:
    owner, member, pid = await _setup_shared_project(api_client, register_user, "sched-sync")

    task_id = str(uuid4())
    assert (
        await api_client.post(
            f"{BASE}/tasks",
            json={
                "id": task_id,
                "title": "写期末论文",
                "workspaceId": pid,
                "deadlineDate": "2026-12-20",
            },
            headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        )
    ).status_code == 201

    # 固定事件非法时间顺序返回 422 TIME_ORDER_INVALID
    bad_ev = await api_client.post(
        f"{BASE}/events",
        json={
            "id": str(uuid4()),
            "workspaceId": pid,
            "title": "非法会议",
            "startsAt": "2026-12-20T15:00:00+08:00",
            "endsAt": "2026-12-20T15:00:00+08:00",
        },
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert (bad_ev.status_code, bad_ev.json()["code"]) == (422, "TIME_ORDER_INVALID")

    # 通过 /sync/push 批量提交：共享固定事件 + 个人工作时段 + 任务编辑
    ev_id = str(uuid4())
    sess_id = str(uuid4())
    op_ev = str(uuid4())
    op_sess = str(uuid4())
    op_task_upd = str(uuid4())
    pushed = await api_client.post(
        f"{BASE}/sync/push",
        json={
            "operations": [
                {
                    "operationId": op_ev,
                    "type": "FIXED_EVENT_CREATE",
                    "entityId": ev_id,
                    "payload": {
                        "workspaceId": pid,
                        "title": "项目例会",
                        "startsAt": "2026-12-20T14:00:00+08:00",
                        "endsAt": "2026-12-20T15:00:00+08:00",
                    },
                },
                {
                    "operationId": op_sess,
                    "type": "WORK_SESSION_CREATE",
                    "entityId": sess_id,
                    "payload": {
                        "taskId": task_id,
                        "startsAt": "2026-12-20T19:00:00+08:00",
                        "endsAt": "2026-12-20T19:30:00+08:00",
                        "note": "本人专注写作",
                    },
                },
                {
                    "operationId": op_task_upd,
                    "type": "TASK_UPDATE",
                    "entityId": task_id,
                    "baseVersion": 1,
                    "dependsOn": [op_sess],
                    "payload": {"status": "IN_PROGRESS"},
                },
            ]
        },
        headers=owner["headers"],
    )
    assert pushed.status_code == 200, pushed.text
    assert [item["status"] for item in pushed.json()["results"]] == [
        "APPLIED",
        "APPLIED",
        "APPLIED",
    ]

    # 半开区间冲突检测：19:30–20:00 与 19:00–19:30 相邻不冲突，且未超过 2026-12-20 当日结束
    adj = await api_client.post(
        f"{BASE}/work-sessions:check-conflicts",
        json={
            "taskId": task_id,
            "startsAt": "2026-12-20T19:30:00+08:00",
            "endsAt": "2026-12-20T20:00:00+08:00",
        },
        headers=owner["headers"],
    )
    assert adj.status_code == 200, adj.text
    assert adj.json()["hasConflicts"] is False
    assert adj.json()["deadlineWarning"] is None
    assert adj.json()["requiresConfirmation"] is False

    # 重叠检测 + 超过仅日期截止（Asia/Shanghai 次日 00:30）
    overlap = await api_client.post(
        f"{BASE}/work-sessions:check-conflicts",
        json={
            "taskId": task_id,
            "startsAt": "2026-12-20T14:30:00+08:00",
            "endsAt": "2026-12-21T00:30:00+08:00",
        },
        headers=owner["headers"],
    )
    assert overlap.status_code == 200, overlap.text
    kinds = {c["kind"] for c in overlap.json()["conflicts"]}
    assert kinds == {"FIXED_EVENT_OVERLAP", "WORK_SESSION_OVERLAP"}
    assert overlap.json()["deadlineWarning"] is not None
    assert overlap.json()["requiresConfirmation"] is True

    # 隐私隔离：成员在共享项目快照中只能看到 WORKSPACE / TASK / FIXED_EVENT，绝无他人 WORK_SESSION
    ws_scope = f"workspace:{pid}"
    m_scopes = (
        await api_client.post(
            f"{BASE}/sync/scopes",
            json={"knownScopeKeys": [ws_scope]},
            headers=member["headers"],
        )
    ).json()["scopes"]
    ws_rev = next(s["revision"] for s in m_scopes if s["scopeKey"] == ws_scope)

    pulled_types: list[str] = []
    cursor = None
    while True:
        params: dict = {"scopeKey": ws_scope, "revision": ws_rev, "limit": 1}
        if cursor is not None:
            params["cursor"] = cursor
        page = (
            await api_client.get(
                f"{BASE}/sync/pull",
                params=params,
                headers=member["headers"],
            )
        ).json()
        pulled_types.extend(item["entityType"] for item in page["items"])
        if page["complete"]:
            break
        cursor = page["nextCursor"]
    assert pulled_types == ["WORKSPACE", "TASK", "FIXED_EVENT"]

    # 成员无法读取或修改所有者的工作时段（404）
    assert (
        await api_client.patch(
            f"{BASE}/work-sessions/{sess_id}",
            json={"baseVersion": 1, "note": "越权"},
            headers={**member["headers"], "Idempotency-Key": str(uuid4())},
        )
    ).status_code == 404

    # 所有者设置私有估时后拉取自己的 me 范围：包含 WORK_SESSION 与 TASK_USER_STATE
    await api_client.put(
        f"{BASE}/tasks/{task_id}/my-state",
        json={"remainingMinutes": 60},
        headers=owner["headers"],
    )
    owner_scopes = (
        await api_client.post(
            f"{BASE}/sync/scopes",
            json={"knownScopeKeys": ["me"]},
            headers=owner["headers"],
        )
    ).json()["scopes"]
    me_rev = next(s["revision"] for s in owner_scopes if s["scopeKey"] == "me")
    me_page = (
        await api_client.get(
            f"{BASE}/sync/pull",
            params={"scopeKey": "me", "revision": me_rev, "limit": 50},
            headers=owner["headers"],
        )
    ).json()
    assert {item["entityType"] for item in me_page["items"]} == {
        "WORK_SESSION",
        "TASK_USER_STATE",
    }

    # 归档工作区后：禁止新建工作时段（409 WORKSPACE_ARCHIVED），
    # 但本人已有时段仍可改期与取消（Table 17A）
    archived = await api_client.post(
        f"{BASE}/workspaces/{pid}:archive",
        json={"baseVersion": 2},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert archived.status_code == 200
    new_in_archived = await api_client.post(
        f"{BASE}/work-sessions",
        json={
            "id": str(uuid4()),
            "taskId": task_id,
            "startsAt": "2026-12-20T21:00:00+08:00",
            "endsAt": "2026-12-20T22:00:00+08:00",
        },
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert (new_in_archived.status_code, new_in_archived.json()["code"]) == (
        409,
        "WORKSPACE_ARCHIVED",
    )
    rescheduled = await api_client.patch(
        f"{BASE}/work-sessions/{sess_id}",
        json={
            "baseVersion": 1,
            "startsAt": "2026-12-20T20:00:00+08:00",
            "endsAt": "2026-12-20T20:45:00+08:00",
            "note": "归档后改期",
        },
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert rescheduled.status_code == 200 and rescheduled.json()["version"] == 2
    cancelled = await api_client.delete(
        f"{BASE}/work-sessions/{sess_id}",
        params={"baseVersion": 2},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert cancelled.status_code == 204


async def test_private_session_lock_complete_and_remove(api_client, register_user):
    owner, member, project = await _setup_shared_project(api_client, register_user, "session-sync")

    def headers(user):
        return {**user["headers"], "Idempotency-Key": str(uuid4())}

    task_id, slot_id = str(uuid4()), str(uuid4())
    task = await api_client.post(
        f"{BASE}/tasks",
        json={"id": task_id, "workspaceId": project, "title": "项目整理"},
        headers=headers(owner),
    )
    assert task.status_code == 201
    url = f"{BASE}/work-sessions"
    item = f"{url}/{slot_id}"
    start = datetime.now(UTC) + timedelta(days=1)
    created = await api_client.post(
        url,
        json={
            "id": slot_id,
            "taskId": task_id,
            "note": "仅本人可见",
            "isLocked": True,
            "startsAt": start.isoformat(),
            "endsAt": (start + timedelta(hours=1)).isoformat(),
        },
        headers=headers(member),
    )
    assert created.status_code == 201, created.text
    assert created.json()["isLocked"]
    private = await api_client.get(url, headers=owner["headers"])
    assert private.status_code == 200 and private.json()["items"] == []
    mixed = await api_client.patch(
        item,
        json={"baseVersion": 1, "action": "COMPLETE", "isLocked": False},
        headers=headers(member),
    )
    assert mixed.status_code == 400 and mixed.json()["code"] == "VALIDATION_FAILED"
    denied = await api_client.patch(
        item, json={"baseVersion": 1, "action": "REMOVE"}, headers=headers(owner)
    )
    assert denied.status_code == 404
    changed = await api_client.patch(
        item, json={"baseVersion": 1, "isLocked": False}, headers=headers(member)
    )
    assert not changed.json()["isLocked"] and changed.json()["note"] == "仅本人可见"
    conflict = await api_client.patch(
        item, json={"baseVersion": 1, "action": "COMPLETE"}, headers=headers(member)
    )
    assert conflict.status_code == 409
    done = await api_client.patch(
        item, json={"baseVersion": 2, "action": "COMPLETE"}, headers=headers(member)
    )
    assert done.json()["completedAt"] and not done.json()["cancelledAt"]
    rejected = await api_client.patch(
        item, json={"baseVersion": 3, "note": "过期更改"}, headers=headers(member)
    )
    assert rejected.status_code == 409
    key = headers(member)
    for _ in range(2):
        removed = await api_client.patch(
            item, json={"baseVersion": 3, "action": "REMOVE"}, headers=key
        )
        assert removed.status_code == 200, removed.text
        assert removed.json()["deletedAt"] and removed.json()["version"] == 4
    listing = await api_client.get(
        url, params={"includeCancelled": True}, headers=member["headers"]
    )
    assert listing.status_code == 200 and listing.json()["items"] == []


async def test_session_reconciliation_binds_overlap_to_reviewed_time(api_client, register_user):
    owner, member, project = await _setup_shared_project(api_client, register_user, "resolve")

    def headers(user):
        return {**user["headers"], "Idempotency-Key": str(uuid4())}

    task_id, slot_id = str(uuid4()), str(uuid4())
    task = await api_client.post(
        f"{BASE}/tasks",
        json={"id": task_id, "workspaceId": project, "title": "核对排期"},
        headers=headers(owner),
    )
    assert task.status_code == 201
    url = f"{BASE}/work-sessions"
    start = datetime.now(UTC) + timedelta(days=1)
    created = await api_client.post(
        url,
        json={
            "id": slot_id,
            "taskId": task_id,
            "startsAt": start.isoformat(),
            "endsAt": (start + timedelta(hours=1)).isoformat(),
            "isLocked": True,
            "overlapConfirmed": True,
            "note": "原备注",
        },
        headers=headers(member),
    )
    assert created.status_code == 201
    item = f"{url}/{slot_id}"
    moved = await api_client.patch(
        item,
        json={"baseVersion": 1, "endsAt": (start + timedelta(hours=2)).isoformat()},
        headers=headers(member),
    )
    assert moved.status_code == 200 and not moved.json()["overlapConfirmed"]
    stale = await api_client.patch(
        item, json={"baseVersion": 1, "note": "过期草稿"}, headers=headers(member)
    )
    assert stale.status_code == 409
    checked = await api_client.patch(
        item, json={"baseVersion": 2, "overlapConfirmed": True}, headers=headers(member)
    )
    assert checked.status_code == 200 and checked.json()["note"] == "原备注"
    key = headers(member)
    for _ in range(2):
        merged = await api_client.patch(item, json={"baseVersion": 3, "note": None}, headers=key)
        assert merged.status_code == 200
        row = merged.json()
        assert row["note"] is None and row["version"] == 4
        assert row["isLocked"] and row["overlapConfirmed"]
        assert row["endsAt"] == moved.json()["endsAt"]
    assert (await api_client.get(url, headers=owner["headers"])).json()["items"] == []


async def test_member_planning_checks_task_state_membership_and_detached_history(
    api_client, register_user
):
    owner, member, project = await _setup_shared_project(api_client, register_user, "member-plan")
    guest = await register_user("plan-guest@example.com", "访客")
    task_id = str(uuid4())
    url = f"{BASE}/work-sessions"
    project_url = f"{BASE}/workspaces/{project}"

    def headers(user):
        return {**user["headers"], "Idempotency-Key": str(uuid4())}

    created = await api_client.post(
        f"{BASE}/tasks",
        json={"id": task_id, "workspaceId": project, "title": "未指派的任务"},
        headers=headers(owner),
    )
    assert created.status_code == 201

    async def plan(user, note):
        return await api_client.post(
            url,
            json={
                "id": str(uuid4()),
                "taskId": task_id,
                "note": note,
                "startsAt": "2030-04-15T09:00:00+08:00",
                "endsAt": "2030-04-15T09:45:00+08:00",
            },
            headers=headers(user),
        )

    assert (await plan(guest, "无权限")).status_code == 404
    invitation = await api_client.post(
        project_url + "/invitations", json={}, headers=headers(owner)
    )
    joined = await api_client.post(
        f"{BASE}/invitations:accept",
        json={"token": invitation.json()["token"]},
        headers=headers(guest),
    )
    assert joined.status_code == 200
    peer = await plan(guest, "另一位成员")
    theirs = await plan(owner, "组长安排")
    mine = await plan(member, "成员私人笔记")
    assert mine.status_code == theirs.status_code == peer.status_code == 201
    item = f"{url}/{mine.json()['id']}"
    for user, own, other in [(owner, theirs, mine), (member, mine, peer), (guest, peer, mine)]:
        listing = await api_client.get(url, headers=user["headers"])
        assert listing.json()["items"] == [own.json()]
        assert other.json()["id"] not in listing.text and other.json()["note"] not in listing.text
        foreign = f"{url}/{other.json()['id']}"
        denied = await api_client.patch(
            foreign, json={"baseVersion": 1, "note": "越权修改"}, headers=headers(user)
        )
        assert denied.status_code == 404
        assert (await api_client.delete(foreign, headers=headers(user))).status_code == 404

    completed = await api_client.post(
        f"{BASE}/tasks/{task_id}:complete",
        json={"baseVersion": 1, "sessionPolicy": "KEEP_FUTURE"},
        headers=headers(owner),
    )
    assert completed.status_code == 200
    assert (await plan(member, "已完成")).status_code == 409
    edit = await api_client.patch(
        item, json={"baseVersion": 1, "isLocked": True}, headers=headers(member)
    )
    assert edit.status_code == 409
    reopened = await api_client.post(
        f"{BASE}/tasks/{task_id}:reopen", json={"baseVersion": 2}, headers=headers(owner)
    )
    assert reopened.status_code == 200
    members = (await api_client.get(project_url + "/members", headers=owner["headers"])).json()[
        "items"
    ]
    membership = next(m["membershipId"] for m in members if m["userId"] == member["user"]["id"])
    left = await api_client.post(
        project_url + ":leave", params={"membershipId": membership}, headers=headers(member)
    )
    assert left.status_code == 204
    assert (await plan(member, "已退出")).status_code in (403, 404)
    history = (await api_client.get(url, headers=member["headers"])).json()["items"][0]
    assert history["taskId"] is None and history["note"] == "成员私人笔记"
    edit = await api_client.patch(
        item, json={"baseVersion": history["version"], "note": "禁止调整"}, headers=headers(member)
    )
    assert edit.status_code == 409
    removed = await api_client.patch(
        item, json={"baseVersion": history["version"], "action": "REMOVE"}, headers=headers(member)
    )
    assert removed.status_code == 200
    assert (await api_client.get(url, headers=owner["headers"])).json()["items"] == [theirs.json()]
    assert (await api_client.get(url, headers=guest["headers"])).json()["items"] == [peer.json()]


async def test_personal_estimate_sync_versions_privacy_and_reset(api_client, register_user):
    owner, member, project = await _setup_shared_project(api_client, register_user, "budget")
    task_id = str(uuid4())
    created = await api_client.post(
        f"{BASE}/tasks",
        json={"id": task_id, "workspaceId": project, "title": "整理访谈", "estimatedMinutes": 180},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert created.status_code == 201
    url = f"{BASE}/tasks/{task_id}"

    async def push(minutes, version=None, op=None):
        command = {
            "operationId": op or str(uuid4()),
            "type": "TASK_USER_STATE_CREATE" if version is None else "TASK_USER_STATE_UPDATE",
            "entityId": task_id,
            "payload": {"remainingMinutes": minutes},
        }
        if version is not None:
            command["baseVersion"] = version
        response = await api_client.post(
            f"{BASE}/sync/push", json={"operations": [command]}, headers=member["headers"]
        )
        assert response.status_code == 200, response.text
        return response.json()["results"][0]

    op = str(uuid4())
    assert (await push(90, op=op))["entityVersion"] == 1
    assert (await push(90, op=op))["entityVersion"] == 1
    assert (await push(40))["status"] == "CONFLICT"
    assert (await push(0, 1))["entityVersion"] == 2
    assert (await push(30, 1))["status"] == "CONFLICT"
    assert (await push(-1, 2))["status"] == "REJECTED"
    for user, minutes in [(owner, None), (member, 0)]:
        state = await api_client.get(url + "/my-state", headers=user["headers"])
        assert state.json()["remainingMinutes"] == minutes
        public = (await api_client.get(url, headers=user["headers"])).json()
        assert public["estimatedMinutes"] == 180 and public["version"] == 1
        assert "remainingMinutes" not in public
    assert (await push(None, 2))["entityVersion"] == 3
    reset = await api_client.get(url + "/my-state", headers=member["headers"])
    assert reset.json()["remainingMinutes"] is None
    assert (await push(55, 3))["entityVersion"] == 4

    async def personal_snapshot():
        scopes = await api_client.post(
            f"{BASE}/sync/scopes", json={"knownScopeKeys": ["me"]}, headers=member["headers"]
        )
        revision = next(s["revision"] for s in scopes.json()["scopes"] if s["scopeKey"] == "me")
        page = await api_client.get(
            f"{BASE}/sync/pull",
            params={"scopeKey": "me", "revision": revision, "limit": 50},
            headers=member["headers"],
        )
        return revision, page.json()["items"]

    before, states = await personal_snapshot()
    assert states[0]["record"]["remainingMinutes"] == 55
    project_url = f"{BASE}/workspaces/{project}"
    members = await api_client.get(project_url + "/members", headers=owner["headers"])
    membership = next(
        m["membershipId"] for m in members.json()["items"] if m["userId"] == member["user"]["id"]
    )
    left = await api_client.post(
        project_url + ":leave",
        params={"membershipId": membership},
        headers={**member["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert left.status_code == 204
    after, states = await personal_snapshot()
    assert after != before and states == []


async def test_shared_task_details_round_trip(api_client, register_user) -> None:
    owner, member, project = await _setup_shared_project(api_client, register_user, "task-details")
    task_id = str(uuid4())
    stage = {
        "id": str(uuid4()),
        "name": "复核",
        "estimatedMinutes": 25,
        "status": "IN_PROGRESS",
        "steps": [{"id": str(uuid4()), "text": "核对附件", "done": False}],
    }
    created = await api_client.post(
        f"{BASE}/tasks",
        json={
            "id": task_id,
            "workspaceId": project,
            "title": "整理访谈",
            "assigneeUserId": member["user"]["id"],
            "stages": [stage],
        },
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert created.status_code == 201, created.text
    assert created.json()["stages"] == [stage]
    assert created.json()["assigneeUserId"] == member["user"]["id"]
    stage["steps"][0]["done"] = True

    async def update(version, **fields):
        command = {
            "operationId": str(uuid4()),
            "type": "TASK_UPDATE",
            "entityId": task_id,
            "baseVersion": version,
            "payload": fields,
        }
        response = await api_client.post(
            f"{BASE}/sync/push", json={"operations": [command]}, headers=member["headers"]
        )
        return response.json()["results"][0]["status"]

    assert await update(1, stages=[stage], blockedNote="待确认", status="IN_PROGRESS") == "APPLIED"
    assert await update(1, stages=[]) == "CONFLICT"
    url = f"{BASE}/tasks/{task_id}"
    detail = (await api_client.get(url, headers=owner["headers"])).json()
    assert detail["stages"] == [stage]
    assert detail["blockedNote"] == "待确认"
    assert detail["status"] == "IN_PROGRESS"
    stages = (await api_client.get(url + "/stages", headers=member["headers"])).json()
    assert stages["items"][0]["steps"] == stage["steps"]
    assert await update(2, stages=[], assigneeUserId=None) == "APPLIED"
    cleared = (await api_client.get(url, headers=owner["headers"])).json()
    assert not cleared.get("stages")
    assert cleared.get("assigneeUserId") is None

    project_url = f"{BASE}/workspaces/{project}"
    members = await api_client.get(project_url + "/members", headers=member["headers"])
    membership = next(
        m["membershipId"] for m in members.json()["items"] if m["userId"] == member["user"]["id"]
    )
    left = await api_client.post(
        project_url + ":leave",
        params={"membershipId": membership},
        headers={**member["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert left.status_code == 204
    invalid = await api_client.patch(
        url,
        json={"baseVersion": 3, "assigneeUserId": member["user"]["id"]},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert invalid.status_code == 400
    assert invalid.json()["code"] == "VALIDATION_FAILED"


async def test_task_sync_removes_only_deleted_stage_dependencies(api_client, register_user) -> None:
    owner, member, project = await _setup_shared_project(api_client, register_user, "stage-sync")
    task_id = str(uuid4())
    url = f"{BASE}/tasks/{task_id}"
    created = await api_client.post(
        f"{BASE}/tasks",
        json={"id": task_id, "workspaceId": project, "title": "交付复核"},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert created.status_code == 201, created.text
    ids = []
    for version, name in enumerate(["调研", "设计", "实现", "复核"], 1):
        stage = await api_client.post(
            url + "/stages",
            json={"baseVersion": version, "name": name, "dependsOn": ids},
            headers=owner["headers"],
        )
        assert stage.status_code == 201, stage.text
        ids.append(stage.json()["stage"]["id"])

    # 桌面端只回传保留阶段的可编辑字段。删除调研、实现，复核仍应依赖设计。
    command = {
        "operationId": str(uuid4()),
        "type": "TASK_UPDATE",
        "entityId": task_id,
        "baseVersion": 5,
        "payload": {
            "stages": [
                {"id": ids[1], "name": "设计", "status": "COMPLETED"},
                {"id": ids[3], "name": "复核", "status": "TODO"},
            ]
        },
    }
    response = await api_client.post(
        f"{BASE}/sync/push", json={"operations": [command]}, headers=member["headers"]
    )
    assert response.json()["results"][0]["status"] == "APPLIED", response.text
    saved = await api_client.get(url + "/stages", headers=owner["headers"])
    items = saved.json()["items"]
    assert [item["id"] for item in items] == [ids[1], ids[3]]
    assert [item["dependsOn"] for item in items] == [[], [ids[1]]]


async def test_inline_task_stage_dependencies(api_client, register_user) -> None:
    user = await register_user("inline-stages@example.com", "任务创建者")
    url = f"{BASE}/tasks"
    a, b = str(uuid4()), str(uuid4())
    first = {"id": a, "name": "调研", "status": "TODO"}
    second = {"id": b, "name": "撰写", "status": "TODO", "goal": "初稿", "dependsOn": [a]}

    async def create(stages):
        return await api_client.post(
            url,
            json={"id": str(uuid4()), "title": "报告", "stages": stages},
            headers={**user["headers"], "Idempotency-Key": str(uuid4())},
        )

    saved = await create([second, first])
    assert saved.status_code == 201, saved.text
    stage = saved.json()["stages"][0]
    assert stage["goal"] == "初稿" and stage["dependsOn"] == [a]
    cycle = await create([second, dict(first, dependsOn=[b])])
    assert cycle.status_code == 400 and "VALIDATION_FAILED" in cycle.text

    async def update(version, row):
        response = await api_client.patch(
            url + "/" + saved.json()["id"],
            json={"baseVersion": version, "stages": [first, row]},
            headers={**user["headers"], "Idempotency-Key": str(uuid4())},
        )
        assert response.status_code == 200, response.text
        return response.json()["stages"][1]

    legacy = {"id": b, "name": "撰写", "status": "IN_PROGRESS"}
    retained = await update(1, legacy)
    assert retained["goal"] == "初稿" and retained["dependsOn"] == [a]
    cleared = await update(2, dict(legacy, goal=None, dependsOn=[]))
    assert not cleared.get("goal") and not cleared.get("dependsOn")
