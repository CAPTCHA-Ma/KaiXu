"""Owner's interactive preview over the existing v0.1 catalog and all task pages.

Run with the API development environment (httpx). Only confirmed server records
can become visible. The server checks its independent inventory at confirmation.
"""

import argparse
import asyncio
import json
from getpass import getpass
from uuid import UUID, uuid4


async def preview(client, project: UUID, *, limit: int = 200) -> dict:
    scope = f"workspace:{project}"

    async def revision():
        result = await client.post("/api/v1/sync/scopes", json={"knownScopeKeys": [scope]})
        body = result.raise_for_status().json()
        for item in body["scopes"]:
            if item["scopeKey"] == scope and scope not in body["revokedScopeKeys"]:
                return item["revision"]
        raise ValueError("当前账号无此项目的有效范围。")

    before = await revision()
    response = await client.get(f"/api/v1/workspaces/{project}")
    ws = response.raise_for_status().json()
    if (ws["kind"], ws["visibility"], ws["status"]) != ("PROJECT", "PERSONAL", "ACTIVE"):
        raise ValueError("仅活动的个人项目可以首次共享。")

    async def pages(path, **filters):
        items = []
        params = {"limit": limit, **filters}
        while True:
            page = (await client.get(path, params=params)).raise_for_status().json()
            items.extend(page["items"])
            if not page["nextCursor"]:
                return items
            params["cursor"] = page["nextCursor"]

    tasks = await pages("/api/v1/tasks", workspaceId=str(project))
    events = await pages("/api/v1/events", workspaceId=str(project), includeRecurring="true")
    resources = await pages(f"/api/v1/workspaces/{project}/resources")
    for resource in resources:
        if resource["kind"] == "ATTACHMENT":
            url = f"/api/v1/resources/{resource['id']}/attachments"
            history = (await client.get(url)).raise_for_status().json()
            resource["attachments"] = history["items"]
    if await revision() != before:
        raise ValueError("预览期间项目发生变化，请重新预览。")
    # Do not render the owner's private course projection, even in the owner's preview.
    public = {key: ws[key] for key in ("id", "ownerUserId", "name", "description", "createdAt")}
    public["courseRelation"] = (
        {"state": "NONE"}
        if ws["courseRelation"]["state"] == "NONE"
        else {"state": "PRIVATE", "label": "私人课程"}
    )
    return {
        "project": public,
        "tasks": tasks,
        "events": events,
        "resources": resources,
        "confirmation": {"baseVersion": ws["version"], "revision": before},
    }


async def main():
    import httpx

    parser = argparse.ArgumentParser(description="同步完成后，预览并确认本机服务上的项目共享。")
    parser.add_argument("project", type=UUID)
    parser.add_argument("--port", type=int, default=8000)
    args = parser.parse_args()
    async with httpx.AsyncClient(
        base_url=f"http://127.0.0.1:{args.port}", trust_env=False
    ) as client:
        login = await client.post(
            "/api/v1/auth/login",
            json={
                "email": input("账号邮箱 > "),
                "password": getpass("密码 > "),
                "deviceId": str(uuid4()),
            },
        )
        client.headers["Authorization"] = "Bearer " + login.raise_for_status().json()["accessToken"]
        try:
            data = await preview(client, args.project)
            print("将向受邀成员公开以下项目、任务、日程、资料和历史附件。私人课程只显示占位。")
            print("当前服务不共享个人来源、候选、工作时段、个人剩余估时及计时。")
            print(json.dumps(data, ensure_ascii=False, indent=2))
            if input("已完成同步且同意公开请输入 SHARE，其他输入取消 > ") != "SHARE":
                return
            key = str(uuid4())
            result = await client.post(
                f"/api/v1/workspaces/{args.project}:confirm-sharing",
                headers={"Idempotency-Key": key},
                json=data["confirmation"],
            )
            if result.status_code == 409:
                print("确认失败，请刷新并重新预览。")
                return
            result.raise_for_status()
            print("已开启共享。其他账号需接受邀请才能加入。")
        finally:
            await client.post("/api/v1/auth/logout")


if __name__ == "__main__":
    asyncio.run(main())
