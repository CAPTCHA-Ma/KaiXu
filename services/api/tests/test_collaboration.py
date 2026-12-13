"""项目协作模块端到端回归测试：共享确认、邀请、成员撤权与所有权交接。"""

from __future__ import annotations

from datetime import UTC, datetime, timedelta
from uuid import UUID, uuid4

import httpx
from fastapi import FastAPI
from sqlalchemy import select

from kaixu_api.core.audit import AuditLog
from kaixu_api.modules.collaboration.models import ProjectInvitation
from kaixu_api.modules.tasks.models import Task

BASE = "/api/v1"


async def _create_workspace(
    client: httpx.AsyncClient,
    headers: dict[str, str],
    *,
    kind: str,
    name: str,
    linked_course_id: str | None = None,
) -> dict:
    body: dict = {"id": str(uuid4()), "kind": kind, "name": name}
    if linked_course_id is not None:
        body["linkedCourseId"] = linked_course_id
    resp = await client.post(
        f"{BASE}/workspaces",
        json=body,
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert resp.status_code == 201, resp.text
    return resp.json()


async def test_confirm_sharing_rules_and_course_restrictions(
    api_app: FastAPI,
    api_client: httpx.AsyncClient,
    register_user,
) -> None:
    owner = await register_user("share-owner@example.com", "所有者")
    course = await _create_workspace(api_client, owner["headers"], kind="COURSE", name="操作系统")
    project = await _create_workspace(
        api_client,
        owner["headers"],
        kind="PROJECT",
        name="课程项目",
        linked_course_id=course["id"],
    )

    # 课程工作区不支持协作
    course_share = await api_client.post(
        f"{BASE}/workspaces/{course['id']}:confirm-sharing",
        json={"baseVersion": 1},
        headers=owner["headers"],
    )
    assert (course_share.status_code, course_share.json()["code"]) == (400, "VALIDATION_FAILED")
    course_members = await api_client.get(
        f"{BASE}/workspaces/{course['id']}/members",
        headers=owner["headers"],
    )
    assert (course_members.status_code, course_members.json()["code"]) == (400, "VALIDATION_FAILED")

    # 确认共享前不能创建邀请
    invite_before = await api_client.post(
        f"{BASE}/workspaces/{project['id']}/invitations",
        json={"expiresInDays": 7},
        headers=owner["headers"],
    )
    assert (invite_before.status_code, invite_before.json()["code"]) == (
        409,
        "SHARING_NOT_CONFIRMED",
    )

    # 未共享项目也可查看成员（仅包含所有者）
    members_before = await api_client.get(
        f"{BASE}/workspaces/{project['id']}/members",
        headers=owner["headers"],
    )
    assert members_before.status_code == 200, members_before.text
    assert [m["role"] for m in members_before.json()["items"]] == ["OWNER"]

    # 版本不匹配返回 409 VERSION_CONFLICT
    stale = await api_client.post(
        f"{BASE}/workspaces/{project['id']}:confirm-sharing",
        json={"baseVersion": 99},
        headers=owner["headers"],
    )
    assert (stale.status_code, stale.json()["code"], stale.json()["currentVersion"]) == (
        409,
        "VERSION_CONFLICT",
        1,
    )

    # 正常确认共享
    shared = await api_client.post(
        f"{BASE}/workspaces/{project['id']}:confirm-sharing",
        json={"baseVersion": 1},
        headers=owner["headers"],
    )
    assert shared.status_code == 200, shared.text
    assert shared.json()["visibility"] == "SHARED"
    assert shared.json()["version"] == 2

    # 重复确认共享返回 409 ALREADY_SHARED
    again = await api_client.post(
        f"{BASE}/workspaces/{project['id']}:confirm-sharing",
        json={"baseVersion": 2},
        headers=owner["headers"],
    )
    assert (again.status_code, again.json()["code"]) == (409, "ALREADY_SHARED")

    # 审计日志已记录
    async with api_app.state.db.session_factory()() as db:
        actions = (
            await db.execute(
                select(AuditLog.action).where(AuditLog.workspace_id == UUID(project["id"]))
            )
        ).scalars().all()
    assert "WORKSPACE_CONFIRM_SHARING" in actions


async def test_invitation_lifecycle_privacy_and_expiration(
    api_app: FastAPI,
    api_client: httpx.AsyncClient,
    register_user,
) -> None:
    owner = await register_user("inv-owner@example.com", "项目负责人")
    member1 = await register_user("inv-member1@example.com", "成员一")
    member2 = await register_user("inv-member2@example.com", "成员二")
    outsider = await register_user("inv-outsider@example.com", "路人")

    course = await _create_workspace(api_client, owner["headers"], kind="COURSE", name="私人课程A")
    project = await _create_workspace(
        api_client,
        owner["headers"],
        kind="PROJECT",
        name="协作项目",
        linked_course_id=course["id"],
    )
    confirmed = await api_client.post(
        f"{BASE}/workspaces/{project['id']}:confirm-sharing",
        json={"baseVersion": 1},
        headers=owner["headers"],
    )
    assert confirmed.status_code == 200

    # 创建邀请：返回一次性 token；列表响应不泄露 token
    created = await api_client.post(
        f"{BASE}/workspaces/{project['id']}/invitations",
        json={"expiresInDays": 3},
        headers=owner["headers"],
    )
    assert created.status_code == 201, created.text
    inv1 = created.json()
    assert inv1["status"] == "PENDING"
    assert isinstance(inv1["token"], str) and len(inv1["token"]) >= 32

    listed = await api_client.get(
        f"{BASE}/workspaces/{project['id']}/invitations",
        headers=owner["headers"],
    )
    assert listed.status_code == 200
    assert len(listed.json()["items"]) == 1
    assert "token" not in listed.json()["items"][0]

    # 路人看不到项目成员与邀请（404）
    assert (
        await api_client.get(
            f"{BASE}/workspaces/{project['id']}/members",
            headers=outsider["headers"],
        )
    ).status_code == 404

    # 成员一接受邀请：加入成功，且关联课程投影为 PRIVATE“私人课程”
    accepted = await api_client.post(
        f"{BASE}/invitations/{inv1['token']}:accept",
        headers=member1["headers"],
    )
    assert accepted.status_code == 200, accepted.text
    assert accepted.json()["id"] == project["id"]
    assert accepted.json()["courseRelation"] == {"state": "PRIVATE", "label": "私人课程"}

    # 成员一重试同一邀请：幂等返回 200
    retry = await api_client.post(
        f"{BASE}/invitations/{inv1['token']}:accept",
        headers=member1["headers"],
    )
    assert retry.status_code == 200

    # 成员二使用已被消耗的邀请：409 INVITATION_USED
    used = await api_client.post(
        f"{BASE}/invitations/{inv1['token']}:accept",
        headers=member2["headers"],
    )
    assert (used.status_code, used.json()["code"]) == (409, "INVITATION_USED")

    # 成员一无权查看或创建邀请（403）
    assert (
        await api_client.get(
            f"{BASE}/workspaces/{project['id']}/invitations", headers=member1["headers"]
        )
    ).status_code == 403
    assert (
        await api_client.post(
            f"{BASE}/workspaces/{project['id']}/invitations",
            json={},
            headers=member1["headers"],
        )
    ).status_code == 403

    # 撤销已使用的邀请返回 409 INVITATION_USED
    revoke_used = await api_client.delete(
        f"{BASE}/workspaces/{project['id']}/invitations/{inv1['id']}",
        headers=owner["headers"],
    )
    assert (revoke_used.status_code, revoke_used.json()["code"]) == (409, "INVITATION_USED")

    # 创建新邀请，已有活跃成员一访问不消耗令牌，随后成员二仍可接受
    inv2 = (
        await api_client.post(
            f"{BASE}/workspaces/{project['id']}/invitations",
            headers=owner["headers"],
        )
    ).json()
    already_in = await api_client.post(
        f"{BASE}/invitations/{inv2['token']}:accept",
        headers=member1["headers"],
    )
    assert already_in.status_code == 200
    m2_accept = await api_client.post(
        f"{BASE}/invitations/{inv2['token']}:accept",
        headers=member2["headers"],
    )
    assert m2_accept.status_code == 200

    # 创建并撤销邀请
    inv3 = (
        await api_client.post(
            f"{BASE}/workspaces/{project['id']}/invitations",
            headers=owner["headers"],
        )
    ).json()
    revoked = await api_client.delete(
        f"{BASE}/workspaces/{project['id']}/invitations/{inv3['id']}",
        headers=owner["headers"],
    )
    assert revoked.status_code == 204
    accept_revoked = await api_client.post(
        f"{BASE}/invitations/{inv3['token']}:accept",
        headers=outsider["headers"],
    )
    assert (accept_revoked.status_code, accept_revoked.json()["code"]) == (
        409,
        "INVITATION_REVOKED",
    )

    # 过期邀请
    inv4 = (
        await api_client.post(
            f"{BASE}/workspaces/{project['id']}/invitations",
            headers=owner["headers"],
        )
    ).json()
    async with api_app.state.db.session_factory().begin() as db:
        row = await db.get(ProjectInvitation, UUID(inv4["id"]))
        assert row is not None
        row.created_at = datetime.now(UTC) - timedelta(days=8)
        row.expires_at = datetime.now(UTC) - timedelta(hours=1)
    accept_expired = await api_client.post(
        f"{BASE}/invitations/{inv4['token']}:accept",
        headers=outsider["headers"],
    )
    assert (accept_expired.status_code, accept_expired.json()["code"]) == (
        409,
        "INVITATION_EXPIRED",
    )


async def test_member_remove_and_leave_revoke_sync_and_unassign_tasks(
    api_app: FastAPI,
    api_client: httpx.AsyncClient,
    register_user,
) -> None:
    owner = await register_user("rm-owner@example.com", "负责人")
    m1 = await register_user("rm-member1@example.com", "被移除成员")
    m2 = await register_user("rm-member2@example.com", "主动退出成员")

    project = await _create_workspace(api_client, owner["headers"], kind="PROJECT", name="撤权项目")
    pid = project["id"]
    scope = f"workspace:{pid}"
    await api_client.post(
        f"{BASE}/workspaces/{pid}:confirm-sharing",
        json={"baseVersion": 1},
        headers=owner["headers"],
    )

    # 邀请并加入两名成员
    for member in (m1, m2):
        inv = (
            await api_client.post(f"{BASE}/workspaces/{pid}/invitations", headers=owner["headers"])
        ).json()
        assert (
            await api_client.post(
                f"{BASE}/invitations/{inv['token']}:accept",
                headers=member["headers"],
            )
        ).status_code == 200

    # 创建任务并指派给 m1
    task_id = str(uuid4())
    receipt_id = str(uuid4())
    t_resp = await api_client.post(
        f"{BASE}/tasks",
        json={"id": task_id, "title": "协作任务", "workspaceId": pid},
        headers={**m1["headers"], "Idempotency-Key": receipt_id},
    )
    assert t_resp.status_code == 201
    async with api_app.state.db.session_factory().begin() as db:
        task = await db.get(Task, UUID(task_id))
        assert task is not None
        task.assignee_user_id = UUID(m1["user"]["id"])

    # 发起待处理的所有权交接给 m1，验证移除 m1 时会连带取消该交接
    tr = await api_client.post(
        f"{BASE}/workspaces/{pid}/ownership-transfers",
        json={"toUserId": m1["user"]["id"]},
        headers=owner["headers"],
    )
    assert tr.status_code == 201

    # OWNER 不能移除自己，也不能直接退出
    rm_self = await api_client.delete(
        f"{BASE}/workspaces/{pid}/members/{owner['user']['id']}",
        headers=owner["headers"],
    )
    assert (rm_self.status_code, rm_self.json()["code"]) == (409, "CANNOT_REMOVE_OWNER")
    leave_owner = await api_client.post(
        f"{BASE}/workspaces/{pid}:leave",
        headers=owner["headers"],
    )
    assert (leave_owner.status_code, leave_owner.json()["code"]) == (
        409,
        "OWNER_MUST_TRANSFER_BEFORE_LEAVE",
    )

    # MEMBER 无权移除他人
    assert (
        await api_client.delete(
            f"{BASE}/workspaces/{pid}/members/{m2['user']['id']}",
            headers=m1["headers"],
        )
    ).status_code == 403

    # OWNER 移除 m1
    removed = await api_client.delete(
        f"{BASE}/workspaces/{pid}/members/{m1['user']['id']}",
        headers=owner["headers"],
    )
    assert removed.status_code == 204

    # 验证：m1 的任务指派已清空，同步对账/拉取/回执立刻返回撤权
    async with api_app.state.db.session_factory()() as db:
        task_after = await db.get(Task, UUID(task_id))
        assert task_after is not None and task_after.assignee_user_id is None

    scopes = await api_client.post(
        f"{BASE}/sync/scopes",
        json={"knownScopeKeys": [scope]},
        headers=m1["headers"],
    )
    assert scopes.json()["revokedScopeKeys"] == [scope]

    receipt = await api_client.get(f"{BASE}/sync/operations/{receipt_id}", headers=m1["headers"])
    assert (receipt.status_code, receipt.json()["code"], receipt.json()["scopeKey"]) == (
        403,
        "MEMBERSHIP_REVOKED",
        scope,
    )
    members_after_revoke = await api_client.get(
        f"{BASE}/workspaces/{pid}/members", headers=m1["headers"]
    )
    assert (members_after_revoke.status_code, members_after_revoke.json()["code"]) == (
        403,
        "MEMBERSHIP_REVOKED",
    )

    # m2 主动退出
    left = await api_client.post(f"{BASE}/workspaces/{pid}:leave", headers=m2["headers"])
    assert left.status_code == 204
    m2_scopes = await api_client.post(
        f"{BASE}/sync/scopes",
        json={"knownScopeKeys": [scope]},
        headers=m2["headers"],
    )
    assert m2_scopes.json()["revokedScopeKeys"] == [scope]

    # 被移除成员可通过新邀请重新加入
    reinvite = (
        await api_client.post(f"{BASE}/workspaces/{pid}/invitations", headers=owner["headers"])
    ).json()
    rejoined = await api_client.post(
        f"{BASE}/invitations/{reinvite['token']}:accept",
        headers=m1["headers"],
    )
    assert rejoined.status_code == 200


async def test_ownership_transfer_cancel_decline_conflict_and_accept(
    api_client: httpx.AsyncClient,
    register_user,
) -> None:
    owner = await register_user("tr-owner@example.com", "原所有者")
    member = await register_user("tr-member@example.com", "接任成员")
    outsider = await register_user("tr-outsider@example.com", "外部人员")

    course = await _create_workspace(api_client, owner["headers"], kind="COURSE", name="机密课程")
    project = await _create_workspace(
        api_client,
        owner["headers"],
        kind="PROJECT",
        name="同名项目",
        linked_course_id=course["id"],
    )
    pid = project["id"]
    await api_client.post(
        f"{BASE}/workspaces/{pid}:confirm-sharing",
        json={"baseVersion": 1},
        headers=owner["headers"],
    )
    inv = (
        await api_client.post(f"{BASE}/workspaces/{pid}/invitations", headers=owner["headers"])
    ).json()
    await api_client.post(f"{BASE}/invitations/{inv['token']}:accept", headers=member["headers"])

    # 不能交接给非成员或自己
    to_outsider = await api_client.post(
        f"{BASE}/workspaces/{pid}/ownership-transfers",
        json={"toUserId": outsider["user"]["id"]},
        headers=owner["headers"],
    )
    assert (to_outsider.status_code, to_outsider.json()["code"]) == (
        409,
        "TARGET_NOT_ACTIVE_MEMBER",
    )
    to_self = await api_client.post(
        f"{BASE}/workspaces/{pid}/ownership-transfers",
        json={"toUserId": owner["user"]["id"]},
        headers=owner["headers"],
    )
    assert (to_self.status_code, to_self.json()["code"]) == (400, "VALIDATION_FAILED")

    # 发起交接 -> 重复发起被拒 -> OWNER 取消
    t1 = (
        await api_client.post(
            f"{BASE}/workspaces/{pid}/ownership-transfers",
            json={"toUserId": member["user"]["id"]},
            headers=owner["headers"],
        )
    ).json()
    dup = await api_client.post(
        f"{BASE}/workspaces/{pid}/ownership-transfers",
        json={"toUserId": member["user"]["id"]},
        headers=owner["headers"],
    )
    assert (dup.status_code, dup.json()["code"]) == (409, "TRANSFER_ALREADY_PENDING")

    cancelled = await api_client.post(
        f"{BASE}/ownership-transfers/{t1['id']}:cancel",
        headers=owner["headers"],
    )
    assert cancelled.status_code == 200 and cancelled.json()["status"] == "CANCELLED"

    # 再次发起 -> 接任者拒绝
    t2 = (
        await api_client.post(
            f"{BASE}/workspaces/{pid}/ownership-transfers",
            json={"toUserId": member["user"]["id"]},
            headers=owner["headers"],
        )
    ).json()
    # 非接任者不能接受或拒绝
    assert (
        await api_client.post(
            f"{BASE}/ownership-transfers/{t2['id']}:decline",
            headers=owner["headers"],
        )
    ).status_code == 403
    assert (
        await api_client.post(
            f"{BASE}/ownership-transfers/{t2['id']}:decline",
            headers=outsider["headers"],
        )
    ).status_code == 404

    declined = await api_client.post(
        f"{BASE}/ownership-transfers/{t2['id']}:decline",
        headers=member["headers"],
    )
    assert declined.status_code == 200 and declined.json()["status"] == "DECLINED"

    # 接任者名下先建同名项目，验证接受交接会检测重名冲突（409 WORKSPACE_NAME_CONFLICT）
    clash_project = await _create_workspace(
        api_client, member["headers"], kind="PROJECT", name="同名项目"
    )
    t3 = (
        await api_client.post(
            f"{BASE}/workspaces/{pid}/ownership-transfers",
            json={"toUserId": member["user"]["id"]},
            headers=owner["headers"],
        )
    ).json()
    clash = await api_client.post(
        f"{BASE}/ownership-transfers/{t3['id']}:accept",
        headers=member["headers"],
    )
    assert (clash.status_code, clash.json()["code"]) == (409, "WORKSPACE_NAME_CONFLICT")

    # 改名消除冲突后再接受交接
    rename = await api_client.patch(
        f"{BASE}/workspaces/{clash_project['id']}",
        json={"baseVersion": 1, "name": "个人旧项目"},
        headers={**member["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert rename.status_code == 200

    accepted = await api_client.post(
        f"{BASE}/ownership-transfers/{t3['id']}:accept",
        headers=member["headers"],
    )
    assert accepted.status_code == 200 and accepted.json()["status"] == "ACCEPTED"

    # 验证新所有者角色、旧所有者降级、且原所有者的私人课程名称仍对新所有者保密
    ws_as_new_owner = (
        await api_client.get(f"{BASE}/workspaces/{pid}", headers=member["headers"])
    ).json()
    assert ws_as_new_owner["ownerUserId"] == member["user"]["id"]
    assert "ARCHIVE" in ws_as_new_owner["allowedActions"]
    assert ws_as_new_owner["courseRelation"] == {"state": "PRIVATE", "label": "私人课程"}

    members = (
        await api_client.get(f"{BASE}/workspaces/{pid}/members", headers=member["headers"])
    ).json()["items"]
    roles = {m["userId"]: m["role"] for m in members}
    assert roles == {member["user"]["id"]: "OWNER", owner["user"]["id"]: "MEMBER"}

    # 原所有者现为 MEMBER，可以退出项目；新所有者仍可归档项目
    old_owner_archive = await api_client.post(
        f"{BASE}/workspaces/{pid}:archive",
        json={"baseVersion": ws_as_new_owner["version"]},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert old_owner_archive.status_code == 403
    assert (
        await api_client.post(f"{BASE}/workspaces/{pid}:leave", headers=owner["headers"])
    ).status_code == 204
    new_owner_archive = await api_client.post(
        f"{BASE}/workspaces/{pid}:archive",
        json={"baseVersion": ws_as_new_owner["version"] + 1},
        headers={**member["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert new_owner_archive.status_code == 200
