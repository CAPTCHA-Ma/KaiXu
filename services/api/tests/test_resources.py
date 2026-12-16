"""资料与同工作区任务引用模块端到端回归测试。"""

from __future__ import annotations

from uuid import UUID, uuid4

import httpx
from fastapi import FastAPI
from sqlalchemy import select

from kaixu_api.core.audit import AuditLog
from kaixu_api.modules.resources.models import ResourceTaskLink

BASE = "/api/v1"


async def test_resource_crud_validation_and_protected_delete(
    api_app: FastAPI,
    api_client: httpx.AsyncClient,
    register_user,
) -> None:
    user = await register_user("res-owner@example.com", "资料所有者")
    headers = user["headers"]

    ws1 = str(uuid4())
    ws2 = str(uuid4())
    for wid, name in ((ws1, "课程一"), (ws2, "课程二")):
        r = await api_client.post(
            f"{BASE}/workspaces",
            json={"id": wid, "kind": "COURSE", "name": name},
            headers={**headers, "Idempotency-Key": str(uuid4())},
        )
        assert r.status_code == 201, r.text

    # 非法 URL（非 http/https）与跨类型字段校验
    bad_url = await api_client.post(
        f"{BASE}/workspaces/{ws1}/resources",
        json={
            "id": str(uuid4()),
            "name": "危险链接",
            "kind": "LINK",
            "url": "javascript:alert(1)",
        },
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert (bad_url.status_code, bad_url.json()["code"]) == (400, "VALIDATION_FAILED")

    bad_text = await api_client.post(
        f"{BASE}/workspaces/{ws1}/resources",
        json={
            "id": str(uuid4()),
            "name": "非法文本",
            "kind": "TEXT",
            "url": "https://example.com",
            "textContent": "正文",
        },
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert (bad_text.status_code, bad_text.json()["code"]) == (400, "VALIDATION_FAILED")

    # 创建 LINK 与 TEXT 资料 + 幂等重放
    link_res_id = str(uuid4())
    link_idem = str(uuid4())
    link_body = {
        "id": link_res_id,
        "name": "课程大纲链接",
        "description": "教学参考",
        "kind": "LINK",
        "url": "https://docs.example.com/syllabus",
    }
    created_link = await api_client.post(
        f"{BASE}/workspaces/{ws1}/resources",
        json=link_body,
        headers={**headers, "Idempotency-Key": link_idem},
    )
    assert created_link.status_code == 201, created_link.text
    replay_link = await api_client.post(
        f"{BASE}/workspaces/{ws1}/resources",
        json=link_body,
        headers={**headers, "Idempotency-Key": link_idem},
    )
    assert replay_link.status_code == 201 and replay_link.json() == created_link.json()

    text_res_id = str(uuid4())
    created_text = await api_client.post(
        f"{BASE}/workspaces/{ws1}/resources",
        json={
            "id": text_res_id,
            "name": "实验笔记",
            "kind": "TEXT",
            "textContent": "第一步：安装环境",
        },
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert created_text.status_code == 201, created_text.text

    # 列表与名称搜索
    searched = await api_client.get(
        f"{BASE}/workspaces/{ws1}/resources",
        params={"q": "大纲"},
        headers=headers,
    )
    assert searched.status_code == 200
    assert [item["id"] for item in searched.json()["items"]] == [link_res_id]

    # PATCH 更新 + 跨类型字段拒绝 + 乐观锁冲突
    wrong_field = await api_client.patch(
        f"{BASE}/resources/{text_res_id}",
        json={"baseVersion": 1, "url": "https://example.com"},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert (wrong_field.status_code, wrong_field.json()["code"]) == (400, "VALIDATION_FAILED")

    updated = await api_client.patch(
        f"{BASE}/resources/{link_res_id}",
        json={
            "baseVersion": 1,
            "name": "课程大纲 v2",
            "url": "https://docs.example.com/syllabus-v2",
        },
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert updated.status_code == 200 and updated.json()["version"] == 2

    stale = await api_client.patch(
        f"{BASE}/resources/{link_res_id}",
        json={"baseVersion": 1, "name": "旧版本写入"},
        headers={**headers, "Idempotency-Key": str(uuid4())},
    )
    assert (stale.status_code, stale.json()["code"], stale.json()["currentVersion"]) == (
        409,
        "VERSION_CONFLICT",
        2,
    )

    # 建 3 个任务：ws1 内 2 个、ws2 内 1 个、独立任务 1 个
    t1, t2, t_other_ws, t_personal = (str(uuid4()) for _ in range(4))
    for tid, wid in ((t1, ws1), (t2, ws1), (t_other_ws, ws2), (t_personal, None)):
        r = await api_client.post(
            f"{BASE}/tasks",
            json={"id": tid, "title": "任务", "workspaceId": wid},
            headers={**headers, "Idempotency-Key": str(uuid4())},
        )
        assert r.status_code == 201, r.text

    # 跨工作区任务与独立任务禁止关联资料
    for bad_tid in (t_other_ws, t_personal):
        bad_link = await api_client.post(
            f"{BASE}/resources/{link_res_id}/links",
            json={"taskId": bad_tid},
            headers=headers,
        )
        assert (bad_link.status_code, bad_link.json()["code"]) == (400, "VALIDATION_FAILED")

    # 同工作区关联 + 幂等重复关联 + 解除引用
    l1 = await api_client.post(
        f"{BASE}/resources/{link_res_id}/links",
        json={"taskId": t1},
        headers=headers,
    )
    assert l1.status_code == 201, l1.text
    l1_dup = await api_client.post(
        f"{BASE}/resources/{link_res_id}/links",
        json={"taskId": t1},
        headers=headers,
    )
    assert l1_dup.status_code == 200
    assert (
        await api_client.post(
            f"{BASE}/resources/{link_res_id}/links",
            json={"taskId": t2},
            headers=headers,
        )
    ).status_code == 201

    detail = (await api_client.get(f"{BASE}/resources/{link_res_id}", headers=headers)).json()
    assert detail["linkedTaskCount"] == 2
    assert set(detail["linkedTaskIds"]) == {t1, t2}

    assert (
        await api_client.delete(f"{BASE}/resources/{link_res_id}/links/{t1}", headers=headers)
    ).status_code == 204
    # 重新关联回 t1，验证删除被拒并保留 2 条引用
    assert (
        await api_client.post(
            f"{BASE}/resources/{link_res_id}/links",
            json={"taskId": t1},
            headers=headers,
        )
    ).status_code == 201

    url = f"{BASE}/resources/{link_res_id}"
    blocked_key = {**headers, "Idempotency-Key": str(uuid4())}
    for _ in range(2):
        blocked = await api_client.delete(url, headers=blocked_key, params={"baseVersion": 2})
        assert blocked.status_code == 409 and blocked.json()["code"] == "RESOURCE_IN_USE"
        assert blocked.json()["linkedTaskIds"] == sorted([t1, t2])
        assert (await api_client.get(url, headers=headers)).json() == detail

    for tid in (t1, t2):
        assert (await api_client.delete(f"{url}/links/{tid}", headers=headers)).status_code == 204
    del_idem = str(uuid4())
    deleted = await api_client.delete(
        f"{BASE}/resources/{link_res_id}",
        params={"baseVersion": 2},
        headers={**headers, "Idempotency-Key": del_idem},
    )
    assert deleted.status_code == 200, deleted.text
    assert deleted.json() == {"resourceId": link_res_id, "unlinkedTaskCount": 0}
    # 幂等重放删除返回同样受影响任务数
    del_replay = await api_client.delete(
        f"{BASE}/resources/{link_res_id}",
        params={"baseVersion": 2},
        headers={**headers, "Idempotency-Key": del_idem},
    )
    assert del_replay.status_code == 200 and del_replay.json() == deleted.json()

    # 资料已软删（GET 返回 404），原任务均保留
    assert (
        await api_client.get(f"{BASE}/resources/{link_res_id}", headers=headers)
    ).status_code == 404
    for tid in (t1, t2):
        assert (await api_client.get(f"{BASE}/tasks/{tid}", headers=headers)).status_code == 200

    # 审计日志已记录 RESOURCE_DELETE
    async with api_app.state.db.session_factory()() as db:
        actions = (
            (
                await db.execute(
                    select(AuditLog.action).where(AuditLog.entity_id == UUID(link_res_id))
                )
            )
            .scalars()
            .all()
        )
    assert "RESOURCE_DELETE" in actions


async def test_shared_project_resources_sync_and_revocation(
    api_client: httpx.AsyncClient,
    register_user,
) -> None:
    owner = await register_user("res-sh-owner@example.com", "所有者")
    member = await register_user("res-sh-member@example.com", "成员")

    pid = str(uuid4())
    assert (
        await api_client.post(
            f"{BASE}/workspaces",
            json={"id": pid, "kind": "PROJECT", "name": "共享资料项目"},
            headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        )
    ).status_code == 201
    assert (
        await api_client.post(
            f"{BASE}/workspaces/{pid}:confirm-sharing",
            json={"baseVersion": 1, "revision": "1"},
            headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        )
    ).status_code == 200
    inv = (
        await api_client.post(
            f"{BASE}/workspaces/{pid}/invitations",
            json={},
            headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        )
    ).json()
    assert (
        await api_client.post(
            f"{BASE}/invitations:accept",
            json={"token": inv["token"]},
            headers={**member["headers"], "Idempotency-Key": str(uuid4())},
        )
    ).status_code == 200

    # 成员通过 /sync/push 顺序提交：创建任务 -> 创建资料 -> 关联资料到任务
    tid = str(uuid4())
    rid = str(uuid4())
    op_task, op_res, op_link = (str(uuid4()) for _ in range(3))
    pushed = await api_client.post(
        f"{BASE}/sync/push",
        json={
            "operations": [
                {
                    "operationId": op_task,
                    "type": "TASK_CREATE",
                    "entityId": tid,
                    "payload": {"title": "共享任务", "workspaceId": pid},
                },
                {
                    "operationId": op_res,
                    "type": "RESOURCE_CREATE",
                    "entityId": rid,
                    "payload": {
                        "workspaceId": pid,
                        "name": "架构文档",
                        "kind": "TEXT",
                        "textContent": "模块化单体设计",
                    },
                },
                {
                    "operationId": op_link,
                    "type": "RESOURCE_LINK_CREATE",
                    "entityId": rid,
                    "dependsOn": [op_task, op_res],
                    "payload": {"taskId": tid},
                },
            ]
        },
        headers=member["headers"],
    )
    assert pushed.status_code == 200, pushed.text
    assert [item["status"] for item in pushed.json()["results"]] == [
        "APPLIED",
        "APPLIED",
        "APPLIED",
    ]

    # 拉取 workspace:{pid} 快照，包含 WORKSPACE / TASK / RESOURCE（含 linkedTaskIds）
    ws_scope = f"workspace:{pid}"
    scopes = (
        await api_client.post(
            f"{BASE}/sync/scopes",
            json={"knownScopeKeys": [ws_scope]},
            headers=owner["headers"],
        )
    ).json()["scopes"]
    ws_rev = next(s["revision"] for s in scopes if s["scopeKey"] == ws_scope)

    pulled = []
    cursor = None
    while True:
        params: dict = {"scopeKey": ws_scope, "revision": ws_rev, "limit": 1}
        if cursor is not None:
            params["cursor"] = cursor
        page = (
            await api_client.get(f"{BASE}/sync/pull", params=params, headers=owner["headers"])
        ).json()
        pulled.extend(page["items"])
        if page["complete"]:
            break
        cursor = page["nextCursor"]

    assert [item["entityType"] for item in pulled] == ["WORKSPACE", "TASK", "RESOURCE"]
    assert pulled[2]["record"]["linkedTaskIds"] == [tid]

    record = pulled[2]["record"]
    assert record["createdBy"] == member["user"]["id"]
    assert "currentAttachmentId" in record and record["currentAttachmentId"] is None
    listing = await api_client.get(f"{BASE}/workspaces/{pid}/resources", headers=owner["headers"])
    assert listing.json()["items"] == [record]
    url = f"{BASE}/resources/{rid}"
    edit = {"baseVersion": 1, "name": "更新后的共享资料"}
    edit_headers = {**owner["headers"], "Idempotency-Key": str(uuid4())}
    updated = await api_client.patch(url, headers=edit_headers, json=edit)
    assert updated.json()["createdBy"] == member["user"]["id"]
    assert (await api_client.get(url, headers=member["headers"])).json() == updated.json()

    rejected_id = str(uuid4())
    delete_op = {
        "operationId": rejected_id,
        "type": "RESOURCE_DELETE",
        "entityId": rid,
        "baseVersion": 2,
        "payload": {},
    }
    push = await api_client.post(
        f"{BASE}/sync/push", headers=member["headers"], json={"operations": [delete_op]}
    )
    expected = {
        "operationId": rejected_id,
        "status": "REJECTED",
        "code": "RESOURCE_IN_USE",
        "linkedTaskIds": [tid],
    }
    assert push.json()["results"] == [expected]
    receipt_path = f"{BASE}/sync/operations/{rejected_id}"
    assert (await api_client.get(receipt_path, headers=member["headers"])).json() == expected

    # A personal workspace does not become readable by joining another shared project.
    personal = str(uuid4())
    private = str(uuid4())
    assert (
        await api_client.post(
            f"{BASE}/workspaces",
            headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
            json={"id": personal, "kind": "PROJECT", "name": "私人草稿"},
        )
    ).status_code == 201
    private_list = f"{BASE}/workspaces/{personal}/resources"
    assert (
        await api_client.post(
            private_list,
            headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
            json={"id": private, "kind": "TEXT", "name": "笔记", "textContent": "个人记录"},
        )
    ).status_code == 201
    for path in (private_list, f"{BASE}/resources/{private}"):
        assert (await api_client.get(path, headers=member["headers"])).status_code == 404

    members = (
        await api_client.get(f"{BASE}/workspaces/{pid}/members", headers=owner["headers"])
    ).json()["items"]
    membership = next(m["membershipId"] for m in members if m["userId"] == member["user"]["id"])
    # 移除成员后，成员读取资料列表与详情均立刻返回 403 MEMBERSHIP_REVOKED
    assert (
        await api_client.delete(
            f"{BASE}/workspaces/{pid}/members/{member['user']['id']}",
            params={"membershipId": membership},
            headers={**owner["headers"], "Idempotency-Key": str(uuid4())},
        )
    ).status_code == 204
    for path in (f"{BASE}/workspaces/{pid}/resources", url, receipt_path):
        revoked = await api_client.get(path, headers=member["headers"])
        assert (revoked.status_code, revoked.json()["code"], revoked.json()["scopeKey"]) == (
            403,
            "MEMBERSHIP_REVOKED",
            ws_scope,
        )
    revoked = await api_client.patch(
        url,
        headers={**member["headers"], "Idempotency-Key": str(uuid4())},
        json={"baseVersion": 2, "name": "不应生效"},
    )
    assert (revoked.status_code, revoked.json()["code"]) == (403, "MEMBERSHIP_REVOKED")
    replay = await api_client.post(
        f"{BASE}/sync/push", headers=member["headers"], json={"operations": [delete_op]}
    )
    result = replay.json()["results"][0]
    assert result["code"] == "MEMBERSHIP_REVOKED" and "linkedTaskIds" not in result
    assert (await api_client.get(url, headers=owner["headers"])).json() == updated.json()


async def test_hidden_legacy_reference_cannot_leak_or_be_silently_deleted(
    api_app, api_client, register_user
):
    """SQLite 无 PostgreSQL 同区触发器，模拟旧库异常引用。"""
    h = (await register_user("project@example.com"))["headers"]
    other = (await register_user("other@example.com"))["headers"]
    wid, rid, hidden, visible = (str(uuid4()) for _ in range(4))
    url = f"{BASE}/resources/{rid}"
    key = {**h, "Idempotency-Key": str(uuid4())}
    assert (
        await api_client.post(
            f"{BASE}/workspaces",
            headers=key,
            json={"id": wid, "kind": "PROJECT", "name": "共享资料"},
        )
    ).status_code == 201
    assert (
        await api_client.post(
            f"{BASE}/workspaces/{wid}/resources",
            headers={**h, "Idempotency-Key": str(uuid4())},
            json={"id": rid, "kind": "TEXT", "name": "概要", "textContent": "摘要"},
        )
    ).status_code == 201
    for tid, workspace, actor in ((hidden, None, other), (visible, wid, h)):
        assert (
            await api_client.post(
                f"{BASE}/tasks",
                headers={**actor, "Idempotency-Key": str(uuid4())},
                json={"id": tid, "workspaceId": workspace, "title": "待办"},
            )
        ).status_code == 201
    inaccessible = await api_client.post(f"{url}/links", headers=h, json={"taskId": hidden})
    assert inaccessible.status_code == 404
    assert (
        await api_client.post(
            f"{url}/links",
            headers=h,
            json={"taskId": visible},
        )
    ).status_code == 201
    async with api_app.state.db.session_factory()() as db:
        db.add(ResourceTaskLink(task_id=UUID(hidden), resource_id=UUID(rid)))
        await db.commit()
    blocked_key = {**h, "Idempotency-Key": str(uuid4())}
    blocked = await api_client.delete(url, headers=blocked_key)
    assert blocked.status_code == 409 and blocked.json()["linkedTaskIds"] == [visible]
    assert (await api_client.get(url, headers=h)).json()["linkedTaskIds"] == [visible]
    assert (
        await api_client.delete(
            f"{BASE}/tasks/{visible}",
            headers={**h, "Idempotency-Key": str(uuid4())},
        )
    ).status_code == 204
    for headers in (blocked_key, {**h, "Idempotency-Key": str(uuid4())}):
        rejected = await api_client.delete(url, headers=headers)
        assert rejected.status_code == 409 and rejected.json()["linkedTaskIds"] == []
    async with api_app.state.db.session_factory()() as db:
        links = (await db.scalars(select(ResourceTaskLink.task_id))).all()
        assert links == [UUID(hidden)]
