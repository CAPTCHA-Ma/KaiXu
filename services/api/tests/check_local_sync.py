"""Exercise a migrated local Uvicorn server with one new synthetic account per run."""

from __future__ import annotations

import argparse
import asyncio
from uuid import uuid4

import httpx
from w11_contract import BASE, Exchanges, WireContract


async def check(port: int) -> None:
    async with httpx.AsyncClient(base_url=f"http://127.0.0.1:{port}", trust_env=False) as client:
        exported = await client.get(BASE + "/openapi.json")
        exported.raise_for_status()
        wire = Exchanges(client, WireContract(exported.json()))
        assert (await wire.call("GET", "/healthz", 200))["status"] == "ok"
        assert (await wire.call("GET", "/readyz", 200))["checks"] == {
            "database": "ok",
            "redis": "ok",
        }
        session = await wire.call(
            "POST",
            "/auth/register",
            201,
            body={
                "email": f"w11-{uuid4().hex}@example.test",
                "password": uuid4().hex,
                "deviceId": str(uuid4()),
                "displayName": "联调样例",
            },
        )
        actor = {**session, "headers": {"Authorization": "Bearer " + session["accessToken"]}}
        assert await wire.call("GET", "/me", 200, account=actor) == session["user"]
        course_id, project_id = str(uuid4()), str(uuid4())
        course = {
            "operationId": str(uuid4()),
            "entityId": course_id,
            "type": "WORKSPACE_CREATE",
            "payload": {"name": "课程", "kind": "COURSE"},
        }
        project = {
            "operationId": str(uuid4()),
            "entityId": project_id,
            "type": "WORKSPACE_CREATE",
            "payload": {"name": "项目", "kind": "PROJECT", "linkedCourseId": course_id},
            "dependsOn": [course["operationId"]],
        }
        original = await wire.push(actor, course, project)
        assert original == [
            {
                "operationId": op["operationId"],
                "entityId": op["entityId"],
                "entityVersion": 1,
                "status": "APPLIED",
            }
            for op in (course, project)
        ]
        assert await wire.push(actor, course, project) == original
        assert await wire.receipt(actor, project["operationId"]) == original[1]
        scope = "workspace:" + project_id
        scopes = await wire.scopes(actor)
        revision = next(s["revision"] for s in scopes["scopes"] if s["scopeKey"] == scope)
        page = await wire.pull(actor, scope, revision)
        assert (
            page["complete"]
            and page["items"][0]["record"]["courseRelation"]["courseId"] == course_id
        )
        await wire.call("POST", "/auth/logout", 204, account=actor)
        print(f"{len(wire.entries)} loopback HTTP exchanges passed, database and Redis ready.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8000)
    asyncio.run(check(parser.parse_args().port))
