"""Issue #11 stage A. Each scenario uses synthetic accounts and a fresh SQLite database."""

from __future__ import annotations

import json
from contextlib import contextmanager
from datetime import UTC, datetime, timedelta
from uuid import UUID, uuid4

import pytest
from redis.exceptions import ConnectionError as RedisConnectionError
from sqlalchemy.exc import OperationalError
from w11_contract import BASE, EXAMPLES, Exchanges, WireContract, resolve, safe_json

from kaixu_api.main import app
from kaixu_api.modules.collaboration.models import WorkspaceMember
from kaixu_api.modules.sync.commands import CommandExecutor
from kaixu_api.modules.sync.scopes import ScopeRevisionRepository
from kaixu_api.modules.workspaces import policy
from kaixu_api.modules.workspaces.models import Workspace


@pytest.fixture(scope="module")
def contract():
    return WireContract(app.openapi())


@pytest.fixture
def wire(api_client, contract, request):
    log = Exchanges(api_client, contract)
    yield log
    directory = request.config.getoption("--w11-example-dir")
    if directory:
        directory.mkdir(parents=True, exist_ok=True)
        filename = request.node.name.removeprefix("test_").replace("_", "-") + ".json"
        trace = {
            "source": "local ASGI / SQLite",
            "setup": request.function.__doc__,
            "exchanges": log.entries,
        }
        (directory / filename).write_text(
            json.dumps(trace, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
        )


def op(kind, entity_id, payload, **envelope):
    return {
        "operationId": str(uuid4()),
        "entityId": entity_id,
        "type": kind,
        "payload": payload,
        **envelope,
    }


def applied(operation, version=1):
    return {
        "operationId": operation["operationId"],
        "entityId": operation["entityId"],
        "status": "APPLIED",
        "entityVersion": version,
    }


async def grant_member(api_app, workspace_id, member):
    member_id = uuid4()
    user_id = UUID(member["user"]["id"])
    async with api_app.state.db.session_factory().begin() as session:
        ws = await session.get(Workspace, UUID(workspace_id))
        ws.visibility = "SHARED"
        ws.sharing_confirmed_at = datetime.now(UTC)
        session.add(WorkspaceMember(id=member_id, workspace_id=ws.id, user_id=user_id))
        await ScopeRevisionRepository(session).bump(f"workspace:{ws.id}", user_id=user_id)
    return member_id


async def revoke_member(api_app, member_id):
    async with api_app.state.db.session_factory().begin() as session:
        membership = await session.get(WorkspaceMember, member_id)
        membership.status = "REMOVED"
        membership.left_at = datetime.now(UTC)
        await ScopeRevisionRepository(session).bump(
            f"workspace:{membership.workspace_id}",
            user_id=membership.user_id,
        )


@contextmanager
def use_redis(api_app, client):
    previous = api_app.state.redis
    api_app.state.redis = client
    try:
        yield
    finally:
        api_app.state.redis = previous


def test_frozen_endpoints(contract):
    """Compare every frozen operation to the independently generated FastAPI export."""
    assert contract.frozen["openapi"] == "3.1.0"
    assert contract.exported["openapi"].startswith("3.1.")
    assert len(contract.routes) == 20
    assert contract.actual.keys() - contract.routes.keys() == {
        ("PATCH", BASE + "/me"),
        ("POST", BASE + "/workspaces/{workspaceId}:confirm-sharing"),
        ("GET", BASE + "/workspaces/{workspaceId}/invitations"),
        ("POST", BASE + "/workspaces/{workspaceId}/invitations"),
        ("DELETE", BASE + "/workspaces/{workspaceId}/invitations/{invitationId}"),
        ("POST", BASE + "/invitations:accept"),
        ("GET", BASE + "/workspaces/{workspaceId}/members"),
        ("DELETE", BASE + "/workspaces/{workspaceId}/members/{userId}"),
        ("POST", BASE + "/workspaces/{workspaceId}:leave"),
    }
    extra_400 = {"logout", "getWorkspace", "getTask", "getOperationReceipt"}
    for route, (op_spec, params) in contract.routes.items():
        live, live_params = contract.actual[route]
        name = op_spec["operationId"]
        assert live["operationId"] == name
        assert live.get("security", []) == op_spec.get("security", contract.frozen["security"])
        assert {(p["in"], p["name"], p.get("required", False)) for p in params} == {
            (p["in"], p["name"], p.get("required", False)) for p in live_params
        }
        expected_body = resolve(contract.frozen, op_spec.get("requestBody", {}))
        actual_body = live.get("requestBody", {})
        assert expected_body.get("required", False) == actual_body.get("required", False)
        if name != "logout":
            assert actual_body.get("content", {}).keys() == expected_body.get("content", {}).keys()
        statuses = set(op_spec["responses"])
        assert set(live["responses"]) == (statuses | {"400"} if name in extra_400 else statuses)
        for code, response in op_spec["responses"].items():
            expected = resolve(contract.frozen, response)
            assert live["responses"][code].get("content", {}).keys() >= (
                expected.get("content", {}).keys()
            )


def test_published_examples(contract):
    observed = set()
    paths = sorted(EXAMPLES.glob("*.json"))
    assert {path.stem for path in paths} == {
        "identity-health",
        "retryable",
        "snapshot-pages",
        "w11-05-ordered-batch",
        "w11-06-replay",
        "w11-07-conflict",
        "w11-08-09-course-privacy",
        "w11-10-17-revocation",
        "w11-14-name-namespace",
        "w11-18-private-scopes",
    }
    for path in paths:
        trace = json.loads(path.read_text(encoding="utf-8"))
        assert trace["setup"] and trace["source"] == "local ASGI / SQLite"
        assert safe_json(json.dumps(trace)) == trace
        for exchange in trace["exchanges"]:
            auth = exchange["request"]["headers"].get("authorization")
            assert auth in (None, "Bearer [REDACTED]")
            contract.check(exchange)
            if "contract" not in exchange:
                observed.add((exchange["request"]["method"], exchange["template"]))
    assert observed == contract.routes.keys()


async def test_identity_health(wire, api_app):
    """账号会话与探针。就绪 200 使用 Redis ping 夹具，503 使用未配置 Redis。"""
    assert (await wire.call("GET", "/healthz", 200))["status"] == "ok"
    assert (await wire.call("GET", "/readyz", 503))["code"] == "SERVICE_UNAVAILABLE"

    class ReadyRedis:
        async def ping(self):
            return True

    with use_redis(api_app, ReadyRedis()):
        assert (await wire.call("GET", "/readyz", 200, label="Redis ping 夹具"))[
            "status"
        ] == "ready"

    credentials = {
        "email": "identity@example.test",
        "password": uuid4().hex,
        "deviceId": str(uuid4()),
    }
    registered = await wire.call(
        "POST", "/auth/register", 201, body={**credentials, "displayName": "账号 A"}
    )
    logged = await wire.call("POST", "/auth/login", 200, body=credentials)
    refreshed = await wire.call(
        "POST", "/auth/refresh", 200, body={"refreshToken": logged["refreshToken"]}
    )
    assert registered["user"] == logged["user"] == refreshed["user"]

    def bearer(tokens):
        return {**tokens, "headers": {"Authorization": "Bearer " + tokens["accessToken"]}}

    current = bearer(refreshed)
    assert await wire.call("GET", "/me", 200, account=current) == logged["user"]
    prefs = await wire.call(
        "PATCH", "/me", 200, account=current, legacy=True, body={"weekStartsOn": 2}
    )
    assert prefs["id"] == logged["user"]["id"] and prefs["settings"]["weekStartsOn"] == 2
    assert await wire.call("POST", "/auth/logout", 204, account=current) is None
    assert (await wire.call("GET", "/me", 401, account=current))["code"] == "UNAUTHENTICATED"
    assert (
        await wire.call(
            "POST",
            "/auth/logout",
            204,
            account=bearer(registered),
            body={"refreshToken": registered["refreshToken"]},
            legacy=True,
        )
        is None
    )


async def test_w11_05_ordered_batch(wire, register_user):
    """A 同批创建课程与关联项目，依赖引用课程操作 ID，关联引用客户端课程实体 ID。"""
    a = await register_user("a@example.test")
    course = op("WORKSPACE_CREATE", str(uuid4()), {"kind": "COURSE", "name": "合成课程"})
    project = op(
        "WORKSPACE_CREATE",
        str(uuid4()),
        {"kind": "PROJECT", "name": "合成项目", "linkedCourseId": course["entityId"]},
        dependsOn=[course["operationId"]],
    )
    assert await wire.push(a, course, project) == [applied(course), applied(project)]
    created_course = await wire.workspace("GET", a, course["entityId"])
    linked = await wire.workspace("GET", a, project["entityId"])
    assert created_course["id"] == course["entityId"] and linked["id"] == project["entityId"]
    assert linked["courseRelation"] == {
        "state": "ACCESSIBLE",
        "courseId": course["entityId"],
        "name": "合成课程",
        "status": "ACTIVE",
    }


async def test_w11_06_replay(wire, register_user):
    """同一账号重放已提交命令，再通过同步和直连入口分别复用相同 ID、改变载荷。"""
    a = await register_user("a@example.test")
    create = op("WORKSPACE_CREATE", str(uuid4()), {"kind": "PROJECT", "name": "原名称"})
    original = await wire.push(a, create)
    reconciled = await wire.scopes(a)
    assert original == [applied(create)]
    assert await wire.push(a, create) == original
    assert await wire.push(a, {**create, "dependsOn": []}) == original
    assert await wire.receipt(a, create["operationId"]) == original[0]
    changed = {**create, "payload": {**create["payload"], "name": "另一名称"}}
    assert await wire.push(a, changed) == [
        {
            "operationId": create["operationId"],
            "status": "REJECTED",
            "code": "OPERATION_ID_REUSED",
        }
    ]
    denied = await wire.call(
        "POST",
        "/workspaces",
        409,
        account=a,
        key=create["operationId"],
        body={"id": create["entityId"], **changed["payload"]},
    )
    assert denied["code"] == "OPERATION_ID_REUSED"
    assert await wire.receipt(a, create["operationId"]) == original[0]
    assert await wire.scopes(a) == reconciled
    rows = (await wire.call("GET", "/workspaces", 200, account=a))["items"]
    assert [(w["id"], w["name"], w["version"]) for w in rows] == [(create["entityId"], "原名称", 1)]


async def test_w11_07_conflict(wire, register_user):
    """A 先提交版本 2，再推送基于版本 1 的命令、其依赖项及无依赖的独立命令。"""
    a = await register_user("a@example.test")
    ws_id = (await wire.create(a, "版本一"))["id"]
    server = await wire.workspace("PATCH", a, ws_id, body={"name": "服务器版本", "baseVersion": 1})
    assert server["version"] == 2
    stale = op("WORKSPACE_UPDATE", ws_id, {"description": "迟到的修改"}, baseVersion=1)
    skipped = op("TASK_CREATE", str(uuid4()), {"title": "依赖项"}, dependsOn=[stale["operationId"]])
    independent = op("TASK_CREATE", str(uuid4()), {"title": "独立项"})
    conflict, pending, good = await wire.push(a, stale, skipped, independent)
    assert conflict == {
        "status": "CONFLICT",
        "operationId": stale["operationId"],
        "code": "VERSION_CONFLICT",
        "currentVersion": 2,
    }
    assert pending == {
        "status": "SKIPPED",
        "operationId": skipped["operationId"],
        "code": "DEPENDENCY_UNSATISFIED",
    }
    assert good == applied(independent)
    assert await wire.receipt(a, stale["operationId"]) == conflict
    assert (await wire.receipt(a, skipped["operationId"], 404))["code"] == "OPERATION_NOT_FOUND"
    rest = await wire.workspace("PATCH", a, ws_id, 409, body={"baseVersion": 1, **stale["payload"]})
    assert (rest["code"], rest["currentVersion"]) == ("VERSION_CONFLICT", 2)
    assert await wire.workspace("GET", a, ws_id) == server


async def test_w11_08_09_course_privacy(wire, register_user, api_app):
    """A 的项目关联 A 的私人课程。授权夹具赋予 B 共享项目成员权限。"""
    a, b = await register_user("a@example.test"), await register_user("b@example.test")
    course_id = (await wire.create(a, "A 的课程", "COURSE"))["id"]
    ws_id = (await wire.create(a, "共享项目", description="初始说明", linkedCourseId=course_id))[
        "id"
    ]
    await grant_member(api_app, ws_id, b)
    private = {"state": "PRIVATE", "label": "私人课程"}
    member_view = await wire.workspace("GET", b, ws_id)
    assert member_view["courseRelation"] == private and course_id not in json.dumps(member_view)
    patched = await wire.workspace("PATCH", b, ws_id, body={"name": "改名", "baseVersion": 1})
    assert patched["description"] == "初始说明" and patched["courseRelation"] == private
    keep = op(
        "WORKSPACE_UPDATE",
        ws_id,
        {"courseRelation": {"action": "KEEP"}, "description": None},
        baseVersion=2,
    )
    assert await wire.push(b, keep) == [applied(keep, 3)]
    kept = await wire.workspace("GET", a, ws_id)
    assert kept["courseRelation"]["courseId"] == course_id and kept["description"] is None
    set_relation = {"action": "SET", "courseId": course_id}
    blocked = await wire.workspace(
        "PATCH", b, ws_id, 404, body={"courseRelation": set_relation, "baseVersion": 3}
    )
    assert blocked["code"] == "NOT_FOUND"
    await wire.workspace("POST", a, course_id, action=":archive", body={"baseVersion": 1})
    archived = op("WORKSPACE_UPDATE", ws_id, {"courseRelation": set_relation}, baseVersion=3)
    (denied,) = await wire.push(a, archived)
    assert (denied["status"], denied["code"]) == ("REJECTED", "VALIDATION_FAILED")
    assert denied["errors"][0]["field"] == "courseRelation.courseId"
    assert await wire.receipt(a, archived["operationId"]) == denied
    preserved = await wire.workspace(
        "PATCH",
        b,
        ws_id,
        body={
            "description": "新说明",
            "courseRelation": {"action": "KEEP"},
            "baseVersion": 3,
        },
    )
    assert preserved["courseRelation"] == private
    assert (await wire.workspace("GET", a, ws_id))["courseRelation"] == {
        **kept["courseRelation"],
        "status": "ARCHIVED",
    }
    cleared = await wire.workspace(
        "PATCH",
        a,
        ws_id,
        body={
            "courseRelation": {"action": "CLEAR"},
            "description": None,
            "baseVersion": 4,
        },
    )
    assert cleared["courseRelation"] == {"state": "NONE"} and cleared["description"] is None
    await wire.workspace("POST", a, course_id, action=":restore", body={"baseVersion": 2})
    relinked = await wire.workspace(
        "PATCH",
        a,
        ws_id,
        body={
            "courseRelation": set_relation,
            "baseVersion": 5,
        },
    )
    assert relinked["courseRelation"] == kept["courseRelation"]


async def test_w11_10_17_revocation(wire, register_user, api_app):
    """共享项目在本地夹具中先授权、后明确撤权。另用过期测试会话与模拟 Redis 故障核对 401/503。"""
    a, b = await register_user("a@example.test"), await register_user("b@example.test")
    ws_id = (await wire.create(a, "共享项目"))["id"]
    scope = f"workspace:{ws_id}"
    unknown = f"workspace:{uuid4()}"
    member_id = await grant_member(api_app, ws_id, b)
    op_b = op("WORKSPACE_UPDATE", ws_id, {"description": "成员更新"}, baseVersion=1)
    assert await wire.push(b, op_b) == [applied(op_b, 2)]
    before = await wire.scopes(b, [scope, unknown])
    assert before["revokedScopeKeys"] == []
    revisions = {item["scopeKey"]: item["revision"] for item in before["scopes"]}
    assert scope in revisions and unknown not in revisions
    ordinary = await wire.workspace(
        "POST", b, ws_id, 403, action=":archive", body={"baseVersion": 2}
    )
    assert ordinary["code"] == "FORBIDDEN" and "scopeKey" not in ordinary

    # Use the normal test issuer with this session's own ID and a past issuance time.
    jwt = api_app.state.jwt
    claims = jwt.verify_access_token(b["accessToken"])
    expired, _ = jwt.issue_access_token(
        user_id=claims.user_id,
        session_id=claims.session_id,
        device_id=claims.device_id,
        now=datetime.now(UTC) - timedelta(seconds=jwt.ttl_seconds + 60),
    )
    expired_b = {**b, "headers": {"Authorization": "Bearer " + expired}}
    for account in (None, expired_b):
        problem = await wire.scopes(account, [scope], 401)
        assert problem["code"] == "UNAUTHENTICATED"
        assert "scopeKey" not in problem and "revokedScopeKeys" not in problem

    class UnavailableRedis:
        async def eval(self, *args):
            raise RedisConnectionError("synthetic dependency outage")

    with use_redis(api_app, UnavailableRedis()):
        down = await wire.scopes(b, [scope], 503)
        assert down["code"] == "SERVICE_UNAVAILABLE" and "revokedScopeKeys" not in down
    assert await wire.receipt(b, op_b["operationId"]) == applied(op_b, 2)
    await revoke_member(api_app, member_id)
    after = await wire.scopes(b, [scope, unknown])
    assert after["revokedScopeKeys"] == [scope]
    assert scope not in {s["scopeKey"] for s in after["scopes"]}
    for problem in (
        await wire.pull(b, scope, revisions[scope], 403),
        await wire.receipt(b, op_b["operationId"], 403),
    ):
        assert (problem["code"], problem["scopeKey"]) == ("MEMBERSHIP_REVOKED", scope)
    new = op("WORKSPACE_UPDATE", ws_id, {"name": "离线修改"}, baseVersion=2)
    (result,) = await wire.push(b, new)
    assert result == {
        "operationId": new["operationId"],
        "status": "REJECTED",
        "code": "MEMBERSHIP_REVOKED",
        "scopeKey": scope,
    }
    assert (await wire.workspace("GET", a, ws_id))["version"] == 2


async def test_w11_14_name_namespace(wire, register_user, api_app):
    """两个所有者的同名项目通过夹具共享给同一成员。归档项目继续占用其所有者的名称。"""
    a, b = await register_user("a@example.test"), await register_user("b@example.test")
    viewer = await register_user("viewer@example.test")
    name = "同名项目"
    first = await wire.create(a, name)
    second = await wire.create(b, name)
    for ws in (first, second):
        await grant_member(api_app, ws["id"], viewer)
    listed = await wire.call("GET", "/workspaces", 200, account=viewer, params={"q": name})
    by_owner = {row["ownerUserId"]: row["id"] for row in listed["items"]}
    assert by_owner == {a["user"]["id"]: first["id"], b["user"]["id"]: second["id"]}
    for item in (await wire.scopes(viewer))["scopes"]:
        if item["scopeKey"] == "me":
            continue
        page = await wire.pull(viewer, item["scopeKey"], item["revision"])
        ws = page["items"][0]["record"]
        assert ws["name"] == name and ws["visibility"] == "SHARED"
        assert by_owner[ws["ownerUserId"]] == ws["id"]

    async def duplicate():
        result = await wire.call(
            "POST",
            "/workspaces",
            409,
            account=a,
            key=str(uuid4()),
            body={"id": str(uuid4()), "kind": "PROJECT", "name": name},
        )
        assert result["code"] == "WORKSPACE_NAME_CONFLICT"

    await duplicate()
    archived = await wire.workspace(
        "POST", a, first["id"], action=":archive", body={"baseVersion": 1}
    )
    assert archived["status"] == "ARCHIVED" and archived["archivedAt"] is not None
    await duplicate()
    other = await wire.create(a, "待编辑")
    rename = await wire.workspace(
        "PATCH", a, other["id"], 409, body={"name": name, "baseVersion": 1}
    )
    assert rename["code"] == "WORKSPACE_NAME_CONFLICT"
    assert (await wire.create(a, name, "COURSE"))["kind"] == "COURSE"


async def test_w11_18_private_scopes(wire, register_user):
    """A 持有私人课程、私人项目及其任务。B 只有自己的账号范围。"""
    a, b = await register_user("a@example.test"), await register_user("b@example.test")
    for kind in ("COURSE", "PROJECT"):
        ws = await wire.create(a, "私人工作区", kind)
        task = await wire.call(
            "POST",
            "/tasks",
            201,
            account=a,
            key=str(uuid4()),
            body={"id": str(uuid4()), "title": "私人任务", "workspaceId": ws["id"]},
        )
        scope = "workspace:" + ws["id"]
        owner_scopes = await wire.scopes(a)
        rev = next(s["revision"] for s in owner_scopes["scopes"] if s["scopeKey"] == scope)
        page = await wire.pull(a, scope, rev)
        assert page["items"] == [
            {"entityType": "WORKSPACE", "record": ws},
            {"entityType": "TASK", "record": task},
        ]
        assert (await wire.workspace("GET", b, ws["id"], 404))["code"] == "NOT_FOUND"
        denied = await wire.pull(b, scope, rev, 404)
        assert denied["code"] == "NOT_FOUND" and "items" not in denied and "scopeKey" not in denied
        reconciliation = await wire.scopes(b, [scope])
        assert [s["scopeKey"] for s in reconciliation["scopes"]] == ["me"]
        assert reconciliation["revokedScopeKeys"] == []
    for resource in ("workspaces", "tasks"):
        assert (await wire.call("GET", "/" + resource, 200, account=b))["items"] == []


async def test_explicit_null_dependencies(api_client, register_user):
    account = await register_user("dependencies@example.test")
    command = op(
        "WORKSPACE_CREATE", str(uuid4()), {"kind": "COURSE", "name": "课程"}, dependsOn=None
    )
    response = await api_client.post(
        BASE + "/sync/push",
        json={"operations": [command]},
        headers=account["headers"],
    )
    assert response.status_code == 400 and response.json()["code"] == "VALIDATION_FAILED"
    assert response.json()["errors"][0]["field"].endswith("dependsOn")


def test_w11_private_visibility_policy():
    owner, member = uuid4(), uuid4()
    project = Workspace(kind="PROJECT", owner_user_id=owner, visibility="PERSONAL", status="ACTIVE")
    assert policy.allowed_actions(project, member, "MEMBER") == []
    assert policy.can_read(project, owner)
    project.visibility = "SHARED"
    assert policy.can_read(project, member, "MEMBER")


async def test_snapshot_pages(wire, register_user):
    """同一 A、scopeKey、字符串 revision 和 limit=1 连读两页，再改变范围并重用原游标。"""
    a = await register_user("a@example.test")
    ws = await wire.create(a, "分页面")
    scope = "workspace:" + ws["id"]
    task = await wire.call(
        "POST",
        "/tasks",
        201,
        account=a,
        key=str(uuid4()),
        body={"id": str(uuid4()), "title": "分页任务", "workspaceId": ws["id"]},
    )
    assert (
        await wire.call(
            "GET", "/tasks/{taskId}", 200, account=a, path_values={"taskId": task["id"]}
        )
        == task
    )
    assert (await wire.call("GET", "/tasks", 200, account=a, params={"workspaceId": ws["id"]}))[
        "items"
    ] == [task]
    scopes = await wire.scopes(a)
    revision = next(item["revision"] for item in scopes["scopes"] if item["scopeKey"] == scope)
    first = await wire.pull(a, scope, revision, limit=1)
    assert first["items"] == [{"entityType": "WORKSPACE", "record": ws}]
    assert first["complete"] is False and first["nextCursor"]
    second = await wire.pull(a, scope, revision, limit=1, cursor=first["nextCursor"])
    assert second["items"] == [{"entityType": "TASK", "record": task}]
    assert second["complete"] is True and second["nextCursor"] is None
    await wire.workspace("PATCH", a, ws["id"], body={"name": "新版本", "baseVersion": 1})
    stale = await wire.pull(a, scope, revision, 409, limit=1, cursor=first["nextCursor"])
    assert (stale["code"], stale["scopeKey"]) == ("SNAPSHOT_CHANGED", scope)


async def test_retryable(wire, register_user, monkeypatch):
    """对命令分派注入一次数据库 OperationalError。记录实际响应并用原 ID 重试。"""
    a = await register_user("a@example.test")
    create = op("WORKSPACE_CREATE", str(uuid4()), {"kind": "PROJECT", "name": "稍后重试"})

    async def unavailable(self, **command):
        raise OperationalError("synthetic temporary failure", {}, OSError())

    with monkeypatch.context() as patch:
        patch.setattr(CommandExecutor, "_dispatch", unavailable)
        (temporary,) = await wire.push(a, create, label="一次性存储错误夹具")
    assert temporary == {
        "operationId": create["operationId"],
        "status": "RETRYABLE",
        "code": "TEMPORARY_FAILURE",
    }
    assert (await wire.receipt(a, create["operationId"], 404))["code"] == "OPERATION_NOT_FOUND"
    assert await wire.push(a, create) == [applied(create)]
    assert await wire.receipt(a, create["operationId"]) == applied(create)
