"""测试 work_session.stage_ids 迁移、校验、幂等哈希兼容、隐私隔离与多端同步。"""

from __future__ import annotations

import json
from pathlib import Path
from runpy import run_path
from uuid import uuid4

import httpx
import pytest
import sqlalchemy as sa
from alembic.migration import MigrationContext
from alembic.operations import Operations

from kaixu_api.modules.sync.commands import compute_command_hash, parse_sync_payload


def test_work_session_stage_ids_migration_upgrade_and_downgrade():
    versions = Path(__file__).parents[1] / "migrations" / "versions"
    migration = run_path(str(versions / "0020_work_session_stage_ids.py"))
    assert (
        migration["down_revision"]
        == run_path(str(versions / "0019_source_canvas_url.py"))["revision"]
    )
    with sa.create_engine("sqlite://").begin() as conn:
        conn.exec_driver_sql("CREATE TABLE work_session (id INTEGER PRIMARY KEY, note TEXT)")
        conn.exec_driver_sql("INSERT INTO work_session VALUES (1, '旧时段')")
        with Operations.context(MigrationContext.configure(conn)):
            migration["upgrade"]()
            row = conn.exec_driver_sql("SELECT id, note, stage_ids FROM work_session").one()
            assert row[0] == 1
            assert row[1] == "旧时段"
            assert json.loads(row[2]) == []
            conn.exec_driver_sql("INSERT INTO work_session (id, note) VALUES (2, '新时段')")
            row2 = conn.exec_driver_sql(
                "SELECT stage_ids FROM work_session WHERE id = 2"
            ).scalar_one()
            assert json.loads(row2) == []
            migration["downgrade"]()
            cols = [
                c[1] for c in conn.exec_driver_sql("PRAGMA table_info(work_session)").fetchall()
            ]
            assert "stage_ids" not in cols


def test_work_session_create_idempotency_hash_compatible_with_legacy_empty_stage_ids():
    entity_id = uuid4()
    task_id = str(uuid4())
    legacy_payload = {
        "taskId": task_id,
        "startsAt": "2026-12-20T09:00:00+08:00",
        "endsAt": "2026-12-20T10:00:00+08:00",
        "note": "旧客户端创建",
        "overlapConfirmed": False,
    }
    new_empty_payload = {**legacy_payload, "stageIds": []}

    _, legacy_norm = parse_sync_payload("WORK_SESSION_CREATE", legacy_payload)
    _, new_norm = parse_sync_payload("WORK_SESSION_CREATE", new_empty_payload)
    assert "stageIds" not in legacy_norm
    assert "stageIds" not in new_norm
    assert compute_command_hash(
        op_type="WORK_SESSION_CREATE",
        entity_id=entity_id,
        base_version=None,
        payload=legacy_norm,
    ) == compute_command_hash(
        op_type="WORK_SESSION_CREATE",
        entity_id=entity_id,
        base_version=None,
        payload=new_norm,
    )


@pytest.mark.asyncio
async def test_work_session_stage_ids_validation_patch_detach_and_sync(
    api_client: httpx.AsyncClient,
    register_user,
):
    user = await register_user("stage-sync-owner@example.com", "阶段同步测试")
    headers = user["headers"]

    s1, s2 = str(uuid4()), str(uuid4())
    task_id = str(uuid4())
    r_task = await api_client.post(
        "/api/v1/tasks",
        headers={**headers, "Idempotency-Key": str(uuid4())},
        json={
            "id": task_id,
            "title": "带阶段任务",
            "stages": [
                {"id": s1, "name": "阶段一", "status": "TODO"},
                {"id": s2, "name": "阶段二", "status": "TODO"},
            ],
        },
    )
    assert r_task.status_code == 201, r_task.text

    # 1. 非法 stageId 被拒（400 VALIDATION_FAILED）
    bad_session_id = str(uuid4())
    r_bad = await api_client.post(
        "/api/v1/work-sessions",
        headers={**headers, "Idempotency-Key": str(uuid4())},
        json={
            "id": bad_session_id,
            "taskId": task_id,
            "startsAt": "2026-12-20T09:00:00+08:00",
            "endsAt": "2026-12-20T10:00:00+08:00",
            "stageIds": [str(uuid4())],
        },
    )
    assert r_bad.status_code == 400
    assert r_bad.json()["code"] == "VALIDATION_FAILED"

    # 2. 合法创建且自动保序去重
    session_id = str(uuid4())
    r_create = await api_client.post(
        "/api/v1/work-sessions",
        headers={**headers, "Idempotency-Key": str(uuid4())},
        json={
            "id": session_id,
            "taskId": task_id,
            "startsAt": "2026-12-20T09:00:00+08:00",
            "endsAt": "2026-12-20T10:00:00+08:00",
            "stageIds": [s2, s1, s2],
        },
    )
    assert r_create.status_code == 201, r_create.text
    assert r_create.json()["stageIds"] == [s2, s1]

    # 3. 仅修改 stageIds 合法；传 null 被拒
    r_null = await api_client.patch(
        f"/api/v1/work-sessions/{session_id}",
        headers={**headers, "Idempotency-Key": str(uuid4())},
        json={"baseVersion": 1, "stageIds": None},
    )
    assert r_null.status_code == 400

    r_only_stages = await api_client.patch(
        f"/api/v1/work-sessions/{session_id}",
        headers={**headers, "Idempotency-Key": str(uuid4())},
        json={"baseVersion": 1, "stageIds": [s1]},
    )
    assert r_only_stages.status_code == 200, r_only_stages.text
    assert r_only_stages.json()["stageIds"] == [s1]
    assert r_only_stages.json()["version"] == 2

    # 4. 任务删除阶段 s1 后，仅修改时间（不传 stageIds）不会被旧 stageIds 阻塞
    r_drop_stage = await api_client.patch(
        f"/api/v1/tasks/{task_id}",
        headers={**headers, "Idempotency-Key": str(uuid4())},
        json={
            "baseVersion": 1,
            "stages": [{"id": s2, "name": "阶段二", "status": "TODO"}],
        },
    )
    assert r_drop_stage.status_code == 200, r_drop_stage.text

    r_reschedule = await api_client.patch(
        f"/api/v1/work-sessions/{session_id}",
        headers={**headers, "Idempotency-Key": str(uuid4())},
        json={
            "baseVersion": 2,
            "startsAt": "2026-12-20T10:00:00+08:00",
            "endsAt": "2026-12-20T11:00:00+08:00",
        },
    )
    assert r_reschedule.status_code == 200, r_reschedule.text
    assert r_reschedule.json()["stageIds"] == [s1]

    # 5. 显式传空数组 [] 清空绑定，并通过 /sync/push + /sync/pull?scopeKey=me 多端可见
    r_clear = await api_client.patch(
        f"/api/v1/work-sessions/{session_id}",
        headers={**headers, "Idempotency-Key": str(uuid4())},
        json={"baseVersion": 3, "stageIds": []},
    )
    assert r_clear.status_code == 200, r_clear.text
    assert r_clear.json()["stageIds"] == []

    push_session_id = str(uuid4())
    op_create = str(uuid4())
    r_push = await api_client.post(
        "/api/v1/sync/push",
        headers=headers,
        json={
            "operations": [
                {
                    "operationId": op_create,
                    "type": "WORK_SESSION_CREATE",
                    "entityId": push_session_id,
                    "payload": {
                        "taskId": task_id,
                        "startsAt": "2026-12-20T14:00:00+08:00",
                        "endsAt": "2026-12-20T15:00:00+08:00",
                        "stageIds": [s2],
                    },
                }
            ]
        },
    )
    assert r_push.status_code == 200, r_push.text
    assert r_push.json()["results"][0]["status"] == "APPLIED"

    r_scopes = await api_client.post(
        "/api/v1/sync/scopes",
        headers=headers,
        json={"knownScopeKeys": ["me"]},
    )
    assert r_scopes.status_code == 200, r_scopes.text
    me_rev = next(s["revision"] for s in r_scopes.json()["scopes"] if s["scopeKey"] == "me")
    r_pull = await api_client.get(
        "/api/v1/sync/pull",
        headers=headers,
        params={"scopeKey": "me", "revision": me_rev, "limit": 50},
    )
    assert r_pull.status_code == 200, r_pull.text
    sess_records = {
        item["record"]["id"]: item["record"]
        for item in r_pull.json()["items"]
        if item["entityType"] == "WORK_SESSION"
    }
    assert sess_records[push_session_id]["stageIds"] == [s2]

    # 6. 排期草案采纳支持 stageIds
    draft_session_id = str(uuid4())
    r_draft = await api_client.post(
        "/api/v1/work-sessions:accept-draft",
        headers={**headers, "Idempotency-Key": str(uuid4())},
        json={
            "sessions": [
                {
                    "id": draft_session_id,
                    "taskId": task_id,
                    "startsAt": "2026-12-20T16:00:00+08:00",
                    "endsAt": "2026-12-20T17:00:00+08:00",
                    "stageIds": [s2],
                }
            ]
        },
    )
    assert r_draft.status_code == 200, r_draft.text
    assert r_draft.json()["items"][0]["stageIds"] == [s2]

    # 7. 删除任务导致时段脱链时清空 stage_ids
    r_del = await api_client.delete(
        f"/api/v1/tasks/{task_id}",
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert r_del.status_code == 204, r_del.text
    r_list = await api_client.get("/api/v1/work-sessions", headers=headers)
    assert r_list.status_code == 200
    detached = next(item for item in r_list.json()["items"] if item["id"] == push_session_id)
    assert detached["taskId"] is None
    assert detached["stageIds"] == []


@pytest.mark.asyncio
async def test_shared_project_work_session_stage_ids_strict_privacy_isolation(
    api_client: httpx.AsyncClient,
    register_user,
):
    owner = await register_user("stage-privacy-a@example.com", "成员A")
    member = await register_user("stage-privacy-b@example.com", "成员B")

    ws_id = str(uuid4())
    r_ws = await api_client.post(
        "/api/v1/workspaces",
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        json={"id": ws_id, "kind": "PROJECT", "name": "共享项目隐私校验"},
    )
    assert r_ws.status_code == 201, r_ws.text

    r_confirm = await api_client.post(
        f"/api/v1/workspaces/{ws_id}:confirm-sharing",
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        json={"baseVersion": 1, "revision": "1"},
    )
    assert r_confirm.status_code == 200, r_confirm.text

    r_inv = await api_client.post(
        f"/api/v1/workspaces/{ws_id}/invitations",
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        json={},
    )
    assert r_inv.status_code == 201, r_inv.text
    token = r_inv.json()["token"]
    r_acc = await api_client.post(
        "/api/v1/invitations:accept",
        headers={**member["headers"], "Idempotency-Key": str(uuid4())},
        json={"token": token},
    )
    assert r_acc.status_code == 200, r_acc.text

    stage_id = str(uuid4())
    task_id = str(uuid4())
    r_task = await api_client.post(
        "/api/v1/tasks",
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        json={
            "id": task_id,
            "workspaceId": ws_id,
            "title": "共享任务",
            "stages": [{"id": stage_id, "name": "阶段A", "status": "TODO"}],
        },
    )
    assert r_task.status_code == 201, r_task.text

    ws_scope_key = f"workspace:{ws_id}"
    r_scopes_before = await api_client.post(
        "/api/v1/sync/scopes",
        headers=owner["headers"],
        json={"knownScopeKeys": ["me", ws_scope_key]},
    )
    assert r_scopes_before.status_code == 200, r_scopes_before.text
    ws_rev_before = next(
        s["revision"] for s in r_scopes_before.json()["scopes"] if s["scopeKey"] == ws_scope_key
    )

    # 成员 B 在共享任务上安排带 stageIds 的个人时段
    r_sess = await api_client.post(
        "/api/v1/work-sessions",
        headers={**member["headers"], "Idempotency-Key": str(uuid4())},
        json={
            "id": str(uuid4()),
            "taskId": task_id,
            "startsAt": "2026-12-21T09:00:00+08:00",
            "endsAt": "2026-12-21T10:00:00+08:00",
            "stageIds": [stage_id],
        },
    )
    assert r_sess.status_code == 201, r_sess.text

    # 成员 A 的共享工作区范围 revision 不应递增，任何接口都不应泄露 work_session 或 stageIds
    r_scopes_after = await api_client.post(
        "/api/v1/sync/scopes",
        headers=owner["headers"],
        json={"knownScopeKeys": ["me", ws_scope_key]},
    )
    assert r_scopes_after.status_code == 200, r_scopes_after.text
    ws_rev_after = next(
        s["revision"] for s in r_scopes_after.json()["scopes"] if s["scopeKey"] == ws_scope_key
    )
    assert ws_rev_after == ws_rev_before

    r_ws_get = await api_client.get(f"/api/v1/workspaces/{ws_id}", headers=owner["headers"])
    assert "stageIds" not in r_ws_get.text
    r_task_get = await api_client.get(f"/api/v1/tasks/{task_id}", headers=owner["headers"])
    assert "stageIds" not in r_task_get.text

    r_ws_pull = await api_client.get(
        "/api/v1/sync/pull",
        headers=owner["headers"],
        params={"scopeKey": ws_scope_key, "revision": ws_rev_after, "limit": 50},
    )
    assert r_ws_pull.status_code == 200
    assert all(item["entityType"] != "WORK_SESSION" for item in r_ws_pull.json()["items"])
    assert "stageIds" not in r_ws_pull.text
