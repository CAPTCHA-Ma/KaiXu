"""项目协作模块端到端回归测试：共享确认、邀请、成员撤权与所有权交接。"""

from __future__ import annotations

from uuid import uuid4

import httpx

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
        json={"baseVersion": 1, "revision": "1"},
        headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
    )
    inv = (
        await api_client.post(
            f"{BASE}/workspaces/{pid}/invitations",
            json={},
            headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        )
    ).json()
    await api_client.post(
        f"{BASE}/invitations:accept",
        json={"token": inv["token"]},
        headers={**member["headers"], "Idempotency-Key": str(uuid4())},
    )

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
        await api_client.post(
            f"{BASE}/workspaces/{pid}:leave",
            params={
                "membershipId": next(
                    m["membershipId"] for m in members if m["userId"] == owner["user"]["id"]
                )
            },
            headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        )
    ).status_code == 204
    current = (await api_client.get(f"{BASE}/workspaces/{pid}", headers=member["headers"])).json()
    new_owner_archive = await api_client.post(
        f"{BASE}/workspaces/{pid}:archive",
        json={"baseVersion": current["version"]},
        headers={**member["headers"], "Idempotency-Key": str(uuid4())},
    )
    assert new_owner_archive.status_code == 200


async def test_shared_preview_checks_events_resources_and_revision(api_client):
    from uuid import UUID

    from check_local_collaboration import Account

    from kaixu_api.modules.collaboration.preview import preview

    owner = await Account.register(api_client, "预览用户")
    project = await owner.create()
    path = f"/workspaces/{project}"
    api_client.headers.update(owner.headers)
    before = await preview(api_client, UUID(project))
    await owner.call(
        "POST",
        "/events",
        201,
        {
            "id": str(uuid4()),
            "workspaceId": project,
            "title": "会议",
            "startsAt": "2030-01-01T09:00:00+08:00",
            "endsAt": "2030-01-01T10:00:00+08:00",
        },
    )
    await owner.call(
        "POST", path + ":confirm-sharing", 409, before["confirmation"], code="SNAPSHOT_CHANGED"
    )
    for name in ("附件一", "附件二"):
        await owner.call(
            "POST",
            path + "/resources",
            201,
            {"id": str(uuid4()), "name": name, "kind": "ATTACHMENT"},
        )
    data = await preview(api_client, UUID(project), limit=1)
    assert [e["title"] for e in data["events"]] == ["会议"]
    assert {r["name"] for r in data["resources"]} == {"附件一", "附件二"}
    assert all(r["attachments"] == [] for r in data["resources"])
    await owner.call("POST", path + ":confirm-sharing", 200, data["confirmation"])


async def test_leave_cancels_pending_transfer_and_detaches_work(api_client):
    from check_local_collaboration import Account

    owner = await Account.register(api_client, "负责人")
    member = await Account.register(api_client, "接任人")
    project = await owner.create()
    path = f"/workspaces/{project}"
    await owner.confirm(project)
    await member.accept(await owner.issue(project))
    task_id = str(uuid4())
    session_id = str(uuid4())
    await owner.call(
        "POST",
        "/tasks",
        201,
        {"id": task_id, "workspaceId": project, "title": "交接任务", "assigneeUserId": member.id},
    )
    await member.call(
        "POST",
        "/work-sessions",
        201,
        {
            "id": session_id,
            "taskId": task_id,
            "startsAt": "2030-01-01T09:00:00+08:00",
            "endsAt": "2030-01-01T10:00:00+08:00",
        },
    )
    assert (await owner.call("GET", "/tasks/" + task_id))["assigneeUserId"] == member.id
    await owner.call("POST", path + "/ownership-transfers", 201, {"toUserId": member.id})
    await member.call(
        "POST", path + ":leave", 204, params={"membershipId": await member.membership(project)}
    )
    assert (await owner.call("GET", path + "/ownership-transfers"))["items"][0][
        "status"
    ] == "CANCELLED"
    assert (await owner.call("GET", "/tasks/" + task_id)).get("assigneeUserId") is None
    session = (await member.call("GET", "/work-sessions"))["items"][0]
    assert session["id"] == session_id
    assert session["taskId"] is None and session["detachedAt"] is not None
