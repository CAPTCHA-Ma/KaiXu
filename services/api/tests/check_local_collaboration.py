"""Run the same public API flow against ASGI or a disposable loopback server."""

import asyncio
import sys
from uuid import UUID, uuid4

import httpx

from kaixu_api.modules.collaboration.preview import preview

BASE = "/api/v1"
ACCEPT = "/invitations:accept"
PRIVATE = {"state": "PRIVATE", "label": "私人课程"}


class Account:
    def __init__(self, client, session):
        self.client = client
        self.id = session["user"]["id"]
        self.headers = {"Authorization": "Bearer " + session["accessToken"]}

    @classmethod
    async def register(cls, client, name):
        response = await client.post(
            BASE + "/auth/register",
            json={
                "email": f"{uuid4()}@example.test",
                "displayName": name,
                "deviceId": str(uuid4()),
                "password": "P!" + uuid4().hex,
            },
        )
        assert response.status_code == 201
        return cls(client, response.json())

    async def call(self, method, path, status=200, body=None, *, key=None, code=None, **kwargs):
        headers = self.headers.copy()
        if method != "GET":
            headers["Idempotency-Key"] = key or str(uuid4())
        response = await self.client.request(
            method, BASE + path, headers=headers, json=body, **kwargs
        )
        assert response.status_code == status, (method, path, response.status_code, status)
        assert response.headers["cache-control"] == "no-store"
        if status == 204:
            assert response.content == b"" and "content-type" not in response.headers
            return
        data = response.json()
        if path == ACCEPT:
            assert body["token"] not in response.text
        if code:
            assert response.headers["content-type"] == "application/problem+json"
            assert data["code"] == code
            assert data["requestId"] == response.headers["x-request-id"]
            assert data["instance"] == BASE + path
        return data

    async def create(self, kind="PROJECT", name="共享项目", **kwargs):
        return (
            await self.call(
                "POST",
                "/workspaces",
                201,
                {"id": str(uuid4()), "name": name, "kind": kind, **kwargs},
            )
        )["id"]

    async def confirm(self, project, **kwargs):
        return await self.call(
            "POST",
            f"/workspaces/{project}:confirm-sharing",
            body={"baseVersion": 1, "revision": "1"},
            **kwargs,
        )

    async def issue(self, project):
        return await self.call("POST", f"/workspaces/{project}/invitations", 201, {})

    async def accept(self, invitation, status=200, **kwargs):
        return await self.call("POST", ACCEPT, status, {"token": invitation["token"]}, **kwargs)

    async def scopes(self, scope):
        return await self.call("POST", "/sync/scopes", body={"knownScopeKeys": [scope]})

    async def revision(self, scope):
        return next(
            row["revision"]
            for row in (await self.scopes(scope))["scopes"]
            if row["scopeKey"] == scope
        )

    async def membership(self, project):
        members = await self.call("GET", f"/workspaces/{project}/members")
        return next(row["membershipId"] for row in members["items"] if row["userId"] == self.id)


async def collaboration_flow(client):
    a, b, c = [await Account.register(client, name) for name in ("甲", "乙", "丙")]
    course = await a.create("COURSE", "甲的私人课")
    project = await a.create(linkedCourseId=course)
    p = f"/workspaces/{project}"
    scope = "workspace:" + project
    client.headers.update(a.headers)
    try:
        owner = client
        before = await preview(owner, UUID(project))
        assert before["tasks"] == []
        task_ids = [str(uuid4()), str(uuid4())]
        for tid in task_ids:
            await a.call(
                "POST", "/tasks", 201, {"id": tid, "title": "已确认", "workspaceId": project}
            )
        await a.call(
            "POST", p + ":confirm-sharing", 409, before["confirmation"], code="SNAPSHOT_CHANGED"
        )
        data = await preview(owner, UUID(project), limit=1)
    finally:
        del client.headers["Authorization"]
    assert {t["id"] for t in data["tasks"]} == set(task_ids)
    assert data["project"]["courseRelation"] == PRIVATE and course not in str(data)
    await a.call(
        "POST",
        p + ":confirm-sharing",
        409,
        {**data["confirmation"], "baseVersion": 2},
        code="VERSION_CONFLICT",
    )
    key = str(uuid4())
    shared = await a.call("POST", p + ":confirm-sharing", body=data["confirmation"], key=key)
    assert shared["visibility"] == "SHARED" and shared["version"] == 2
    assert (
        await a.call("POST", p + ":confirm-sharing", body=data["confirmation"], key=key) == shared
    )
    await b.call("GET", p, 404, code="NOT_FOUND")
    issue_key = str(uuid4())
    invitation = await a.call("POST", p + "/invitations", 201, {}, key=issue_key)
    assert set(invitation) == {"invitationId", "expiresAt", "token"} and invitation["token"]
    metadata = {k: v for k, v in invitation.items() if k != "token"}
    assert await a.call("POST", p + "/invitations", 200, {}, key=issue_key) == metadata
    assert (await a.call("GET", p + "/invitations"))["items"] == [metadata]
    await a.call(
        "POST",
        p + "/invitations",
        409,
        {"expiresInDays": 4},
        key=issue_key,
        code="OPERATION_ID_REUSED",
    )
    accept_key = str(uuid4())
    joined = await b.accept(invitation, key=accept_key)
    assert joined["courseRelation"] == PRIVATE and course not in str(joined)
    assert await b.accept(invitation, key=accept_key) == joined
    await c.accept(invitation, 409, code="INVITATION_USED")
    await a.call(
        "DELETE", p + "/invitations/" + metadata["invitationId"], 409, code="INVITATION_USED"
    )
    await b.call("GET", p + "/invitations", 403, code="FORBIDDEN")
    await b.call("GET", "/workspaces/" + course, 404, code="NOT_FOUND")
    assert (await b.call("GET", "/workspaces"))["items"] == [joined]
    assert (await b.call("GET", p)) == joined
    assert len((await b.call("GET", "/tasks", params={"workspaceId": project}))["items"]) == 2
    assert (await b.call("GET", "/tasks/" + task_ids[0]))["id"] == task_ids[0]
    event_id = str(uuid4())

    async def command(actor, kind, entity, payload, version=None):
        op = {
            "operationId": str(uuid4()),
            "type": kind,
            "entityId": entity,
            "payload": payload,
        }
        if version is not None:
            op["baseVersion"] = version
        reply = await actor.call("POST", "/sync/push", body={"operations": [op]})
        return reply["results"][0]["status"]

    event = {
        "workspaceId": project,
        "title": "讨论",
        "startsAt": "2027-03-01T10:00:00+08:00",
        "endsAt": "2027-03-01T11:00:00+08:00",
    }
    assert await command(b, "FIXED_EVENT_CREATE", event_id, event) == "APPLIED"
    patch = {"endsAt": "2027-03-01T11:30:00+08:00"}
    assert await command(a, "FIXED_EVENT_UPDATE", event_id, patch, 1) == "APPLIED"
    assert await command(b, "FIXED_EVENT_UPDATE", event_id, patch, 1) == "CONFLICT"
    deadline = {"deadlineDate": "2027-03-02"}
    assert await command(b, "TASK_UPDATE", task_ids[0], deadline, 1) == "APPLIED"
    snapshot = await a.call(
        "GET", "/sync/pull", params={"scopeKey": scope, "revision": await a.revision(scope)}
    )
    records = {item["record"]["id"]: item["record"] for item in snapshot["items"]}
    assert records[task_ids[0]]["lastModifiedBy"] == b.id
    assert records[task_ids[0]]["deadlineDate"] == deadline["deadlineDate"]
    assert records[event_id]["version"] == 2
    assert await command(b, "FIXED_EVENT_DELETE", event_id, {}, 2) == "APPLIED"
    member = await b.membership(project)
    operation = {
        "operationId": str(uuid4()),
        "entityId": project,
        "baseVersion": 2,
        "type": "WORKSPACE_UPDATE",
        "payload": {"description": "成员编辑"},
    }
    push = {"operations": [operation]}
    assert (await b.call("POST", "/sync/push", body=push))["results"][0]["status"] == "APPLIED"
    assert (await a.call("GET", p))["courseRelation"]["courseId"] == course
    revision = await b.revision(scope)
    params = {"scopeKey": scope, "revision": revision, "limit": 1}
    page = await b.call("GET", "/sync/pull", params=params)
    assert page["items"][0]["record"]["courseRelation"] == PRIVATE and course not in str(page)
    assert page["nextCursor"]
    remove_key = str(uuid4())
    remove = p + "/members/" + b.id
    for _ in range(2):
        await a.call("DELETE", remove, 204, key=remove_key, params={"membershipId": member})
    assert await a.revision(scope) != revision
    assert (await b.scopes(scope))["revokedScopeKeys"] == [scope]
    assert not (await c.scopes(scope))["revokedScopeKeys"]
    for path in (p, p + "/members", p + "/invitations", "/tasks/" + task_ids[0]):
        assert "scopeKey" not in await b.call("GET", path, 404, code="NOT_FOUND")
    for path, query in [
        ("/sync/pull", {**params, "cursor": page["nextCursor"]}),
        ("/sync/operations/" + operation["operationId"], {}),
        (p, None),
    ]:
        err = await b.call(
            "PATCH" if query is None else "GET",
            path,
            403,
            {"name": "拒绝", "baseVersion": 3} if query is None else None,
            code="MEMBERSHIP_REVOKED",
            params=query,
        )
        assert err["scopeKey"] == scope
    rejected = (await b.call("POST", "/sync/push", body=push))["results"][0]
    assert rejected["code"] == "MEMBERSHIP_REVOKED" and rejected["scopeKey"] == scope
    assert (await a.call("GET", p))["version"] == 3
    await b.accept(invitation, 409, key=accept_key, code="INVITATION_USED")
    await b.accept(await a.issue(project))
    current = await b.membership(project)
    assert current != member
    await b.accept(invitation, 409, code="INVITATION_USED")
    await a.call(
        "DELETE",
        remove,
        409,
        params={"membershipId": member},
        key=remove_key,
        code="MEMBERSHIP_CHANGED",
    )
    await b.call(
        "POST", p + ":leave", 409, params={"membershipId": member}, code="MEMBERSHIP_CHANGED"
    )
    leave_key = str(uuid4())
    await b.call("POST", p + ":leave", 204, params={"membershipId": current}, key=leave_key)
    await b.call(
        "POST",
        p + ":leave",
        403,
        params={"membershipId": current},
        key=leave_key,
        code="MEMBERSHIP_REVOKED",
    )
    assert (await b.scopes(scope))["revokedScopeKeys"] == [scope]
    return project


async def race(client):
    a, b = [await Account.register(client, name) for name in ("甲", "乙")]
    project = await a.create()
    await a.confirm(project)
    invitation = await a.issue(project)
    path = f"/workspaces/{project}/invitations/" + invitation["invitationId"]
    key = {"Idempotency-Key": str(uuid4())}
    accept, cancel = await asyncio.gather(
        client.post(BASE + ACCEPT, headers=b.headers | key, json={"token": invitation["token"]}),
        client.delete(BASE + path, headers=a.headers | key),
    )
    assert (accept.status_code, cancel.status_code) in {(200, 409), (409, 204)}
    if accept.status_code == 200:
        assert cancel.json()["code"] == "INVITATION_USED"
        await b.membership(project)
    else:
        assert accept.json()["code"] == "INVITATION_REVOKED"
        await b.call("GET", f"/workspaces/{project}", 404, code="NOT_FOUND")


async def main(port: int):
    async def evidence(response):
        print(
            response.request.method,
            response.request.url.path,
            response.status_code,
            response.headers["x-request-id"],
        )

    async with httpx.AsyncClient(
        base_url=f"http://127.0.0.1:{port}", trust_env=False, event_hooks={"response": [evidence]}
    ) as client:
        await collaboration_flow(client)
        await race(client)
        print("PASS preview, sharing, invitations, PRIVATE, sync, removal, rejoin, leave and race")


if __name__ == "__main__":
    asyncio.run(main(int(sys.argv[1])))
