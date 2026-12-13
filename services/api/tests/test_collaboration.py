import asyncio
import hashlib
from datetime import UTC, datetime, timedelta
from uuid import UUID, uuid4

import pytest
from check_local_collaboration import ACCEPT, BASE, Account, collaboration_flow, race
from sqlalchemy import select, text
from starlette.routing import compile_path
from w11_contract import CONTRACTS, WireContract, operations, safe_json

from kaixu_api.core.errors import service_unavailable
from kaixu_api.modules.collaboration.models import ProjectInvitation, WorkspaceMember
from kaixu_api.modules.sync.models import OperationLog
from kaixu_api.modules.sync.repository import OperationLogRepository
from kaixu_api.modules.workspaces.repository import WorkspaceRepository


async def test_public_api_collaboration(api_client, api_app, monkeypatch):
    """Validate the actual 8 writes/reads and 4 frozen reads against both schemas."""
    monkeypatch.syspath_prepend(str(CONTRACTS.parent / "scripts"))
    from check_stage_b_contract import DOCUMENTS, DRAFT, expand

    spec = expand(DOCUMENTS[DRAFT], DRAFT)
    routes = operations(spec, BASE)
    exported = api_app.openapi()
    live = operations(exported)
    seen = set()

    async def verify(response):
        request = response.request
        for route, operation in routes.items():
            method, template = route
            if method != request.method or not compile_path(template)[0].fullmatch(
                request.url.path
            ):
                continue
            await response.aread()
            # Drop bearer values and replace opaque credentials before validation
            # so assertion diagnostics cannot print live secrets.
            headers = {k: v for k, v in request.headers.items() if k != "authorization"}
            req = {
                "method": method,
                "path": request.url.path,
                "headers": headers,
                "query": dict(request.url.params),
            }
            res = {"status": response.status_code, "headers": dict(response.headers)}
            if request.content:
                req["json"] = safe_json(request.content)
            if response.content:
                res["json"] = safe_json(response.content)
            exchange = {
                "template": template,
                "operationId": operation[0]["operationId"],
                "request": req,
                "response": res,
            }
            WireContract._check_operation(exchange, spec, operation)
            WireContract._check_operation(exchange, exported, live[route])
            seen.add(route)
            return

    api_client.event_hooks["response"].append(verify)
    await collaboration_flow(api_client)
    assert len(seen) == 12 and seen == routes.keys()


async def test_accept_or_cancel(api_client):
    await race(api_client)


async def test_archived_management_and_paging(api_client):
    a, b, c, d = [await Account.register(api_client, n) for n in ("甲", "乙", "丙", "丁")]
    project = await a.create()
    p = f"/workspaces/{project}"
    await a.confirm(project)
    for user in (b, c):
        await user.accept(await a.issue(project))
    member = await b.membership(project)
    await b.accept(await a.issue(project))
    assert member == await b.membership(project)
    owner = await a.membership(project)
    await a.call("POST", p + ":leave", 403, params={"membershipId": owner}, code="FORBIDDEN")
    await a.call(
        "DELETE", p + "/members/" + a.id, 403, params={"membershipId": owner}, code="FORBIDDEN"
    )
    await b.call("POST", p + "/invitations", 403, {}, code="FORBIDDEN")
    first = await b.call("GET", p + "/members", params={"limit": 1})
    assert set(first["items"][0]) == {
        "membershipId",
        "userId",
        "role",
        "displayName",
        "status",
        "joinedAt",
    }
    page = {"limit": 1, "cursor": first["nextCursor"]}
    await a.call("GET", p + "/members", 400, params=page, code="INVALID_CURSOR")
    assert (await b.call("GET", p + "/members", params=page))["items"] != first["items"]
    pending = await a.issue(project)
    cancel = await a.issue(project)
    i = await a.call("GET", p + "/invitations", params={"limit": 1})
    assert i["nextCursor"] and len(i["items"]) == 1
    await a.call("POST", p + ":archive", body={"baseVersion": 2})
    await a.call("POST", p + "/invitations", 409, {}, code="WORKSPACE_ARCHIVED")
    await d.accept(pending, 409, code="WORKSPACE_ARCHIVED")
    key = str(uuid4())
    for _ in range(2):
        await a.call("DELETE", p + "/invitations/" + cancel["invitationId"], 204, key=key)
    await d.accept(cancel, 409, code="INVITATION_REVOKED")
    await a.call("DELETE", p + "/members/" + b.id, 204, params={"membershipId": member})
    await b.call("GET", p + "/members", 404, params=page, code="NOT_FOUND")
    await c.call("POST", p + ":leave", 204, params={"membershipId": await c.membership(project)})
    await a.call("POST", p + ":restore", body={"baseVersion": 3})
    assert (await d.accept(pending))["version"] == 4


async def test_credential_storage_expiry_and_input(api_client, api_app, capsys):
    a, b = [await Account.register(api_client, n) for n in ("甲", "乙")]
    project = await a.create()
    p = f"/workspaces/{project}"
    await a.confirm(project)
    for invalid in ({"role": "OWNER"}, {"expiresInDays": 0}, {"expiresInDays": True}):
        await a.call("POST", p + "/invitations", 400, invalid, code="VALIDATION_FAILED")
    invitation = await a.issue(project)
    secret = invitation["token"]
    headers = b.headers | {"Idempotency-Key": str(uuid4())}
    # A misplaced credential can reach infrastructure before the app rejects it.
    # Only exercise the obsolete URL and header shapes with an inert marker.
    marker = "not-issued-" + uuid4().hex
    old = await api_client.post(
        BASE + f"/invitations/{marker}:accept", headers=headers | {"X-Request-Id": marker}
    )
    assert old.status_code == 404 and old.json()["instance"] == BASE + ACCEPT
    assert marker not in old.text and marker not in old.headers["x-request-id"]
    assert old.json()["requestId"] == old.headers["x-request-id"]
    for bad in (
        None,
        {},
        [],
        secret,
        {"token": ""},
        {"token": 3},
        {"token": None},
        {"token": secret, "role": "OWNER"},
        {"token": secret, secret: True},
        {"token": secret, "userId": b.id},
    ):
        r = await api_client.post(BASE + ACCEPT, headers=headers, json=bad)
        assert r.status_code == 400 and r.json()["code"] == "VALIDATION_FAILED"
        assert r.json()["instance"] == BASE + ACCEPT and secret not in r.text
    for extra in (
        {"params": {"token": marker}},
        {"headers": headers | {"X-Invitation-Token": marker}},
    ):
        r = await api_client.post(
            BASE + ACCEPT, json={"token": secret}, **({"headers": headers} | extra)
        )
        assert r.status_code == 400 and secret not in r.text and marker not in r.text
    await b.accept({"token": "missing"}, 404, code="NOT_FOUND")
    async with api_app.state.db.session_factory()() as db:
        row = await db.get(ProjectInvitation, UUID(invitation["invitationId"]))
        assert row.token_hash == hashlib.sha256(secret.encode()).digest()
        assert row.expires_at - row.created_at == timedelta(days=7)
        row.created_at = datetime.now(UTC) - timedelta(days=8)
        row.expires_at = datetime.now(UTC) - timedelta(days=1)
        await db.commit()
    await b.accept(invitation, 409, code="INVITATION_EXPIRED")
    assert not (await a.call("GET", p + "/invitations"))["items"]
    valid = await a.issue(project)
    await b.accept(valid)
    async with api_app.state.db.session_factory()() as db:
        results = (await db.scalars(select(OperationLog.result))).all()
        for token in (secret, valid["token"]):
            assert token not in str(results)
    captured = capsys.readouterr()
    for token in (marker, secret, valid["token"]):
        assert token not in captured.out + captured.err


async def test_fail_closed_preview_and_transaction_rollback(api_client, api_app, monkeypatch):
    a, b = [await Account.register(api_client, n) for n in ("甲", "乙")]
    project = await a.create()
    p = f"/workspaces/{project}"
    scope = "workspace:" + project
    async with api_app.state.db.session_factory()() as db:
        await db.execute(text("CREATE TABLE shared_attachment (workspace_id UUID)"))
        await db.commit()
    await a.confirm(project, status=503, code="SERVICE_UNAVAILABLE")
    assert (await a.call("GET", p))["visibility"] == "PERSONAL"
    async with api_app.state.db.session_factory()() as db:
        await db.execute(text("DROP TABLE shared_attachment"))
        await db.commit()
    await a.confirm(project)
    invitation = await a.issue(project)
    rev = await a.revision(scope)
    key = str(uuid4())

    async def fail_after_flush(self, entry):
        await self._session.flush()
        raise service_unavailable("injected failure")

    with monkeypatch.context() as m:
        m.setattr(OperationLogRepository, "add", fail_after_flush)
        await b.accept(invitation, 503, key=key, code="SERVICE_UNAVAILABLE")
    assert await a.revision(scope) == rev
    assert len((await a.call("GET", p + "/members"))["items"]) == 1
    assert len((await a.call("GET", p + "/invitations"))["items"]) == 1
    await b.accept(invitation, key=key)
    assert await a.revision(scope) != rev
    rev = await a.revision(scope)
    with monkeypatch.context() as m:
        m.setattr(OperationLogRepository, "add", fail_after_flush)
        await b.call(
            "POST",
            p + ":leave",
            503,
            params={"membershipId": await b.membership(project)},
            code="SERVICE_UNAVAILABLE",
        )
    assert await b.revision(scope) == rev
    async with api_app.state.db.session_factory()() as db:
        assert len((await db.scalars(select(WorkspaceMember))).all()) == 2


async def test_two_owners_same_name_and_concurrent_retry(api_client):
    a, b, c = [await Account.register(api_client, n) for n in ("甲", "乙", "丙")]
    projects = []
    for owner in (a, b):
        project = await owner.create()
        projects.append(project)
        await owner.confirm(project)
        p = f"/workspaces/{project}"
        headers = owner.headers | {"Idempotency-Key": str(uuid4())}
        requests = [
            api_client.post(BASE + p + "/invitations", headers=headers, json={}) for _ in range(2)
        ]
        replay, original = sorted(await asyncio.gather(*requests), key=lambda r: r.status_code)
        assert replay.status_code == 200 and original.status_code == 201
        assert "token" not in replay.json()
        assert original.json()["invitationId"] == replay.json()["invitationId"]
        await asyncio.gather(c.accept(original.json()), c.accept(original.json()))
        assert len((await c.call("GET", p + "/members"))["items"]) == 2
    directory = await c.call("GET", "/workspaces", params={"q": "共享项目"})
    assert {item["id"] for item in directory["items"]} == set(projects)
    for project in projects:
        assert await c.revision("workspace:" + project) == "3"


@pytest.mark.parametrize("remove_first", [True, False])
async def test_member_write_and_removal_are_serialized(api_client, monkeypatch, remove_first):
    a, b = [await Account.register(api_client, n) for n in ("甲", "乙")]
    project = await a.create()
    await a.confirm(project)
    await b.accept(await a.issue(project))
    p = f"/workspaces/{project}"
    scope = "workspace:" + project
    member = await b.membership(project)
    held, competing = asyncio.Event(), asyncio.Event()
    store = OperationLogRepository.add
    load = WorkspaceRepository.get

    async def hold_first_transaction(repo, entry):
        if not held.is_set():
            held.set()
            await asyncio.wait_for(competing.wait(), timeout=10)
        await store(repo, entry)

    async def observe_lock(repo, workspace_id, *, for_update=False):
        if for_update and held.is_set():
            competing.set()
        return await load(repo, workspace_id, for_update=for_update)

    monkeypatch.setattr(OperationLogRepository, "add", hold_first_transaction)
    monkeypatch.setattr(WorkspaceRepository, "get", observe_lock)
    remove = a.call("DELETE", p + "/members/" + b.id, 204, params={"membershipId": member})
    write = b.call(
        "POST",
        "/sync/push",
        body={
            "operations": [
                {
                    "operationId": str(uuid4()),
                    "entityId": project,
                    "baseVersion": 2,
                    "type": "WORKSPACE_UPDATE",
                    "payload": {"description": "乙确认的内容"},
                }
            ]
        },
    )
    first = asyncio.create_task(remove if remove_first else write)
    await asyncio.wait_for(held.wait(), timeout=10)
    results = await asyncio.gather(first, write if remove_first else remove)
    result = results[int(remove_first)]["results"][0]
    view = await a.call("GET", p)
    if remove_first:
        assert result["status"] == "REJECTED" and result["code"] == "MEMBERSHIP_REVOKED"
        assert result["scopeKey"] == scope
        assert view["version"] == 2 and view["description"] is None
        assert await a.revision(scope) == "4"
    else:
        assert result["status"] == "APPLIED"
        assert view["version"] == 3 and view["description"] == "乙确认的内容"
        assert await a.revision(scope) == "5"
    assert (await b.scopes(scope))["revokedScopeKeys"] == [scope]
