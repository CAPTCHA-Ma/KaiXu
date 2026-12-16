"""K10 固定事件跨范围授权、幂等、例外和旧版兼容回归。"""

from uuid import UUID, uuid4

import pytest
from check_local_collaboration import Account

from kaixu_api.modules.collaboration.preview import preview
from kaixu_api.modules.scheduling.schemas import FixedEventResponse
from kaixu_api.modules.sync.commands import parse_sync_payload

SINGLE = {
    "title": "示例课程",
    "startsAt": "2027-02-28T16:30:00Z",  # 上海 03-01 周一 00:30
    "endsAt": "2027-02-28T17:30:00Z",
    "reminderOffsetMinutes": 15,
}
WEEKLY = {**SINGLE, "repeatWeekdays": [1], "repeatUntil": "2027-03-29"}
MOVED = {
    "title": "示例改期",
    "startsAt": "2027-03-09T23:30:00+08:00",
    "endsAt": "2027-03-10T01:00:00+08:00",
    "reminderOffsetMinutes": 0,
}


def exception(series, **kwargs):
    return {
        **MOVED,
        "seriesId": series,
        "seriesVersion": 1,
        "originalDate": "2027-03-08",
        "isOverride": True,
        **kwargs,
    }


def split(**kwargs):
    return {
        "splitFrom": "2027-03-08",
        "nextSeriesId": str(uuid4()),
        "startsAt": "2027-03-08T08:30:00+08:00",
        "endsAt": "2027-03-08T09:30:00+08:00",
        **kwargs,
    }


async def create(account, fields):
    return await account.call("POST", "/events", 201, {"id": str(uuid4()), **fields})


async def push(account, kind, entity, payload, version=None, key=None):
    op = {
        "operationId": key or str(uuid4()),
        "entityId": entity,
        "type": "FIXED_EVENT_" + kind,
        "payload": payload,
    }
    if version is not None:
        op["baseVersion"] = version
    data = await account.call("POST", "/sync/push", body={"operations": [op]})
    return data["results"][0]


async def snapshot(account, scope="me", *, recurring=True):
    rev = await account.revision(scope)
    params = {"scopeKey": scope, "revision": rev, "limit": 1}
    if recurring:
        params["includeRecurring"] = True
    rows = {}
    while True:
        page = await account.call("GET", "/sync/pull", params=params)
        assert page["revision"] == rev
        for item in page["items"]:
            if item["entityType"] == "FIXED_EVENT":
                row = item["record"]
                assert row["id"] not in rows
                rows[row["id"]] = row
        if page["complete"]:
            assert page["nextCursor"] is None
            return rev, rows
        params["cursor"] = page["nextCursor"]


async def conflicts(account, start, end):
    data = await account.call(
        "POST", "/work-sessions:check-conflicts", body={"startsAt": start, "endsAt": end}
    )
    return [item["entityId"] for item in data["conflicts"]]


@pytest.mark.parametrize("cancelled", [False, True])
async def test_exception_blocks_split_without_business_writes(api_client, cancelled):
    a = await Account.register(api_client, "甲")
    parent = (await create(a, WEEKLY))["id"]
    child = str(uuid4())
    # 用 UTC 的前一日创建规则，只接受上海日历原定日。
    wrong = exception(parent, originalDate="2027-03-07")
    rejected = await push(a, "CREATE", str(uuid4()), wrong)
    assert rejected["code"] == "VALIDATION_FAILED"
    payload = exception(parent, isCancelled=cancelled)
    assert (await push(a, "CREATE", child, payload))["status"] == "APPLIED"
    duplicate = await push(a, "CREATE", str(uuid4()), payload)
    assert duplicate["code"] == "OCCURRENCE_CONFLICT"
    before = await snapshot(a)
    row = before[1][child]
    assert row["isOverride"] and row["isCancelled"] is cancelled
    assert row["originalDate"] == "2027-03-08" and row["seriesId"] == parent
    expected = "2027-03-08T00:30:00+08:00" if cancelled else MOVED["startsAt"]
    assert row["startsAt"] == expected and row["version"] == 1
    assert not await conflicts(a, "2027-03-08T00:30:00+08:00", "2027-03-08T01:30:00+08:00")
    crossing = ("2027-03-10T00:00:00+08:00", "2027-03-10T01:00:00+08:00")
    assert await conflicts(a, *crossing) == ([] if cancelled else [child])
    assert await conflicts(a, "2027-03-29T00:30:00+08:00", "2027-03-29T00:31:00+08:00") == [parent]
    assert not await conflicts(a, "2027-03-29T01:30:00+08:00", "2027-03-29T01:31:00+08:00")

    change = split()
    result = await push(a, "UPDATE", parent, change, 1)
    assert result["status"] == "REJECTED" and result["code"] == "SERIES_HAS_EXCEPTIONS"
    assert "仅修改本次" in result["errors"][0]["message"]
    error = await a.call(
        "PATCH",
        "/events/" + parent,
        409,
        {"baseVersion": 1, **change},
        code="SERIES_HAS_EXCEPTIONS",
    )
    assert "仅修改本次" in error["detail"]
    await a.call("GET", "/events/" + change["nextSeriesId"], 404, code="NOT_FOUND")
    assert await snapshot(a) == before
    if not cancelled:
        # 删除改期记录仍以原身份回传未软删的取消行，不复活原课次。
        await a.call("DELETE", "/events/" + child, 204, params={"baseVersion": 1})
        row = (await snapshot(a))[1][child]
        assert row["isOverride"] and row["isCancelled"] and row["version"] == 2
        assert row["startsAt"] == MOVED["startsAt"] and row["endsAt"] == MOVED["endsAt"]
        assert not await conflicts(a, *crossing)
        assert not await conflicts(a, "2027-03-08T00:30:00+08:00", "2027-03-08T01:30:00+08:00")
    # 原定日早于切分日的例外不拦截，也不被迁移或删除。
    later = split(
        splitFrom="2027-03-15",
        startsAt="2027-03-15T08:30:00+08:00",
        endsAt="2027-03-15T09:30:00+08:00",
    )
    assert (await push(a, "UPDATE", parent, later, 1))["status"] == "APPLIED"
    assert (await snapshot(a))[1][child] == row


async def test_atomic_split_version_and_replay(api_client):
    a = await Account.register(api_client, "甲")
    parent, key = str(uuid4()), str(uuid4())
    assert (await push(a, "CREATE", parent, WEEKLY))["entityVersion"] == 1
    before = await snapshot(a)
    bad = split(nextSeriesId=parent)
    assert (await push(a, "UPDATE", parent, bad, 1))["code"] == "ENTITY_ID_CONFLICT"
    assert await snapshot(a) == before
    change = split()
    result = await push(a, "UPDATE", parent, change, 1, key)
    assert result["status"] == "APPLIED" and result["entityVersion"] == 2
    assert await push(a, "UPDATE", parent, change, 1, key) == result
    rev, rows = await snapshot(a)
    assert int(rev) == int(before[0]) + 1 and len(rows) == 2
    assert rows[parent]["repeatUntil"] == "2027-03-07" and rows[parent]["version"] == 2
    new = rows[change["nextSeriesId"]]
    assert new["version"] == 1 and new["startsAt"] == change["startsAt"]
    assert new["reminderOffsetMinutes"] == 15 and new["repeatUntil"] == "2027-03-29"
    assert new["repeatWeekdays"] == [1]
    late = await push(a, "CREATE", str(uuid4()), exception(parent))
    assert late["status"] == "CONFLICT" and late["currentVersion"] == 2
    assert (await push(a, "UPDATE", parent, split(), 1))["code"] == "VERSION_CONFLICT"
    assert await snapshot(a) == (rev, rows)


async def test_legacy_snapshot_and_cursor_mode(api_client):
    a = await Account.register(api_client, "甲")
    single = (await create(a, SINGLE))["id"]
    second = (await create(a, SINGLE))["id"]
    parent = (await create(a, WEEKLY))["id"]
    child = (await create(a, exception(parent, isCancelled=True)))["id"]
    old_rev, legacy = await snapshot(a, recurring=False)
    rev, modern = await snapshot(a)
    assert old_rev == rev and set(legacy) == {single, second}
    assert set(modern) == {single, second, parent, child} and modern[child]["isCancelled"]
    old = await a.call("GET", "/events")
    assert {row["id"] for row in old["items"]} == set(legacy)
    new = await a.call("GET", "/events", params={"includeRecurring": True})
    assert {row["id"] for row in new["items"]} == set(modern)
    for enabled in (True, False):
        params = {"scopeKey": "me", "revision": rev, "limit": 1, "includeRecurring": enabled}
        page = await a.call("GET", "/sync/pull", params=params)
        assert page["nextCursor"]
        await a.call(
            "GET",
            "/sync/pull",
            400,
            params={**params, "includeRecurring": not enabled, "cursor": page["nextCursor"]},
            code="INVALID_CURSOR",
        )
    await a.call("PATCH", "/events/" + single, body={"baseVersion": 1, "title": "新版标题"})
    await a.call("GET", "/sync/pull", 409, params=params, code="SNAPSHOT_CHANGED")


async def test_personal_crud_and_legacy_patch(api_client):
    a, b = [await Account.register(api_client, n) for n in ("甲", "乙")]
    row = await create(a, {**SINGLE, "reminderOffsetMinutes": 10080})
    event = row["id"]
    path = "/events/" + event
    assert not row["isOverride"] and not row["isCancelled"] and row["repeatWeekdays"] is None
    await b.call("GET", path, 404, code="NOT_FOUND")
    assert not (await snapshot(b))[1]
    assert (await push(b, "DELETE", event, {}, 1))["code"] == "NOT_FOUND"
    assert (await push(a, "UPDATE", event, {"title": "旧端"}, 1))["entityVersion"] == 2
    assert (await snapshot(a))[1][event]["reminderOffsetMinutes"] == 10080
    body = {"baseVersion": 2, "reminderOffsetMinutes": None}
    result = await a.call("PATCH", path, body=body)
    assert result["version"] == 3 and result["reminderOffsetMinutes"] is None
    await a.call("PATCH", path, 409, body, code="VERSION_CONFLICT")
    assert (await push(a, "DELETE", event, {}, 2))["currentVersion"] == 3
    assert (await push(a, "DELETE", event, {}, 3))["entityVersion"] == 4
    assert not (await snapshot(a))[1]
    await a.call("GET", path, 404, code="NOT_FOUND")


async def test_workspace_member_revocation_and_scope_isolation(api_client):
    a, b, c = [await Account.register(api_client, n) for n in ("甲", "乙", "丙")]
    project = await a.create()
    scope = "workspace:" + project
    await a.confirm(project)
    await b.accept(await a.issue(project))
    personal = (await create(a, WEEKLY))["id"]
    parent = (await create(a, {**WEEKLY, "workspaceId": project}))["id"]
    await c.call("GET", "/events/" + parent, 404, code="NOT_FOUND")
    assert (await push(c, "UPDATE", parent, {"title": "越权"}, 1))["code"] == "NOT_FOUND"
    denied = await push(b, "CREATE", str(uuid4()), exception(personal, workspaceId=project))
    assert denied["code"] == "NOT_FOUND"
    denied = await push(a, "CREATE", str(uuid4()), exception(personal, workspaceId=project))
    assert denied["code"] == "VALIDATION_FAILED"
    denied = await push(b, "CREATE", str(uuid4()), exception(parent))
    assert denied["code"] == "VALIDATION_FAILED"
    child = str(uuid4())
    op = await push(b, "CREATE", child, exception(parent, workspaceId=project))
    assert op["status"] == "APPLIED"
    assert (await push(b, "UPDATE", child, {"isCancelled": True}, 1))["entityVersion"] == 2
    rev, rows = await snapshot(b, scope)
    assert (rev, rows) == await snapshot(a, scope)
    assert set(rows) == {parent, child} and rows[child]["isCancelled"]
    assert rows[child]["startsAt"] == MOVED["startsAt"]
    assert set((await snapshot(a))[1]) == {personal} and not (await snapshot(b))[1]
    query = {"scopeKey": scope, "revision": rev, "includeRecurring": True}
    await c.call("GET", "/sync/pull", 404, params=query, code="NOT_FOUND")
    await a.call(
        "DELETE",
        f"/workspaces/{project}/members/{b.id}",
        204,
        params={"membershipId": await b.membership(project)},
    )
    await b.call("GET", "/sync/pull", 403, params=query, code="MEMBERSHIP_REVOKED")
    await b.call("GET", "/sync/operations/" + op["operationId"], 403, code="MEMBERSHIP_REVOKED")
    assert (await push(b, "UPDATE", child, {"title": "越权"}, 2))["code"] == "MEMBERSHIP_REVOKED"
    await a.call("POST", f"/workspaces/{project}:archive", body={"baseVersion": 2})
    assert (await push(a, "DELETE", parent, {}, 1))["code"] == "WORKSPACE_ARCHIVED"
    await a.call("POST", f"/workspaces/{project}:restore", body={"baseVersion": 3})
    await a.call("DELETE", "/events/" + parent, 204, params={"baseVersion": 1})
    assert not (await snapshot(a, scope))[1]
    await a.call("GET", "/events/" + child, 404, code="NOT_FOUND")


async def test_invalid_inputs_and_no_partial_row(api_client):
    a = await Account.register(api_client, "甲")
    for bad in (
        {"repeatWeekdays": []},
        {"repeatWeekdays": [0]},
        {"repeatWeekdays": [8]},
        {"repeatWeekdays": [1, 1]},
        {"repeatWeekdays": [True]},
        {"repeatUntil": "2027-02-29"},
        {"repeatUntil": None},
        {"repeatUntil": "2027-02-28"},
        {"repeatUntil": "2027-03-29T00:00:00Z"},
        {"reminderOffsetMinutes": -1},
        {"reminderOffsetMinutes": 10081},
        {"reminderOffsetMinutes": True},
        {"isOverride": True},
        {"isCancelled": True},
        {"originalDate": "2027-03-01"},
        {"seriesId": str(uuid4())},
    ):
        assert (await push(a, "CREATE", str(uuid4()), {**WEEKLY, **bad}))[
            "code"
        ] == "VALIDATION_FAILED"
    assert not (await snapshot(a))[1]
    parent = (await create(a, WEEKLY))["id"]
    before = await snapshot(a)
    for bad in (
        {"repeatUntil": None},
        {"splitFrom": "2027-03-08"},
        split(splitFrom="2027-03-09"),
        {"isCancelled": True},
        {"workspaceId": str(uuid4())},
        {"seriesId": parent},
    ):
        assert (await push(a, "UPDATE", parent, bad, 1))["code"] == "VALIDATION_FAILED"
    assert await snapshot(a) == before


async def test_sharing_preview_includes_recurring_rows(api_client):
    owner = await Account.register(api_client, "甲")
    project = await owner.create()
    parent = (await create(owner, {**WEEKLY, "workspaceId": project}))["id"]
    child = await create(owner, exception(parent, workspaceId=project, isCancelled=True))
    api_client.headers.update(owner.headers)
    try:
        data = await preview(api_client, UUID(project), limit=1)
    finally:
        del api_client.headers["Authorization"]
    assert {row["id"] for row in data["events"]} == {parent, child["id"]}


async def test_legacy_create_replay_preserves_hash_and_response(api_client):
    owner = await Account.register(api_client, "甲")
    body = {k: v for k, v in SINGLE.items() if k != "reminderOffsetMinutes"}
    assert parse_sync_payload("FIXED_EVENT_CREATE", body)[1] == {
        **body,
        "description": None,
        "workspaceId": None,
    }
    key, event = str(uuid4()), str(uuid4())
    first = await owner.call("POST", "/events", 201, {"id": event, **body}, key=key)
    old = {
        k: first[k]
        for k in (
            "id",
            "title",
            "ownerUserId",
            "description",
            "workspaceId",
            "startsAt",
            "endsAt",
            "version",
            "createdAt",
            "updatedAt",
        )
    }
    assert FixedEventResponse.model_validate(old).model_dump(by_alias=True, mode="json") == first
    assert (await push(owner, "CREATE", event, body, key=key))["entityVersion"] == 1
    assert (await push(owner, "CREATE", event, {**body, "reminderOffsetMinutes": 0}, key=key))[
        "code"
    ] == "OPERATION_ID_REUSED"
