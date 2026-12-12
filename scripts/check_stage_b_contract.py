"""Check the #11 stage B contract and ADR-011 with the locked services/api environment."""

import copy
import json
import re
import sys
from pathlib import Path
from urllib.parse import unquote

import yaml
from jsonschema import Draft202012Validator

ROOT = Path(__file__).resolve().parents[1]
CONTRACTS = ROOT / "contracts"
BASELINE = "openapi-first-integration.yaml"
DRAFT = "openapi-stage-b.yaml"
PLAN = ROOT / "docs/04-testing/workspace-sync-stage-b-plan.md"
ACCEPT = "/invitations:accept"
sys.path.insert(0, str(ROOT / "services/api/tests"))

from w11_contract import BASE, WireContract, operations, safe_json  # noqa: E402

DOCUMENTS = {name: yaml.safe_load((CONTRACTS / name).read_bytes()) for name in (BASELINE, DRAFT)}


def expand(node, source):
    """Resolve this pair of acyclic documents locally, retaining each target's reference base."""
    if isinstance(node, list):
        return [expand(item, source) for item in node]
    if not isinstance(node, dict):
        return node
    if "$ref" not in node:
        return {k: expand(v, source) for k, v in node.items()}
    filename, pointer = node["$ref"].split("#/")
    target = filename.removeprefix("./") or source
    value = DOCUMENTS[target]
    for key in unquote(pointer).split("/"):
        key = key.replace("~1", "/").replace("~0", "~")
        value = value[int(key)] if isinstance(value, list) else value[key]
    # Some frozen JSON Schemas constrain a referenced schema with a sibling keyword.
    siblings = {k: expand(v, source) for k, v in node.items() if k != "$ref"}
    resolved = expand(value, target)
    return {"allOf": [resolved], **siblings} if siblings else resolved


def check_invitation_schemas(draft):
    paths = draft["paths"]
    assert {path for path in paths if path.startswith("/invitations")} == {ACCEPT}
    assert set(paths[ACCEPT]) == {"post"}
    accept = paths[ACCEPT]["post"]
    assert accept["operationId"] == "acceptProjectInvitation"
    (key,) = accept["parameters"]
    assert (key["in"], key["name"], key["required"]) == ("header", "Idempotency-Key", True)
    request = accept["requestBody"]
    assert request["required"] is True and set(request["content"]) == {"application/json"}
    schema = request["content"]["application/json"]["schema"]
    assert schema["required"] == ["token"] and schema["additionalProperties"] is False
    assert schema["type"] == "object" and set(schema["properties"]) == {"token"}
    token = schema["properties"]["token"]
    assert token["type"] == "string" and token["writeOnly"] is True and token["minLength"] == 1
    validator = Draft202012Validator(schema)
    valid = {"token": "REDACTED"}
    assert validator.is_valid(valid)
    invalid = [
        None,
        {},
        "REDACTED",
        {"token": ""},
        {"token": None},
        {"token": 123},
        {**valid, "role": "OWNER"},
        {**valid, "userId": "B"},
        {**valid, "other": True},
    ]
    for index, value in enumerate(invalid):
        assert not validator.is_valid(value), f"Accepted invalid invitation body #{index}"

    issue = paths["/workspaces/{workspaceId}/invitations"]["post"]
    issue_schema = issue["requestBody"]["content"]["application/json"]["schema"]
    days = issue_schema["properties"]["expiresInDays"]
    assert days["default"] == 7 and "maximum" not in days
    responses = issue["responses"]
    first = responses["201"]["content"]["application/json"]["schema"]
    replay = responses["200"]["content"]["application/json"]["schema"]
    issued_token = first["properties"]["token"]
    assert "token" in first["required"] and not issued_token.get("writeOnly")
    assert issued_token["type"] == "string" and issued_token["minLength"] == 1
    assert "token" not in replay["properties"] and replay["additionalProperties"] is False
    print(f"Invitation checks: {len(invalid)} invalid JSON bodies rejected")


def check_invitations(rows):
    issued = {}
    for row in rows:
        op, request, response = row["operationId"], row["request"], row["response"]
        body = response.get("json", {})
        if op == "acceptProjectInvitation":
            assert request["path"] == row["template"] == BASE + ACCEPT
            assert set(request["headers"]) == {"authorization", "content-type", "idempotency-key"}
            assert request["json"] == {"token": "REDACTED"}
            if response["status"] >= 400:
                assert body["instance"] == BASE + ACCEPT
        if op in {"listWorkspaceMembers", "listProjectInvitations"} and row["actor"] == "B":
            assert response["status"] == 404 and body["code"] == "NOT_FOUND"
            assert "scopeKey" not in body
        if op == "createProjectInvitation" and response["status"] < 300:
            key = request["headers"]["idempotency-key"]
            if key not in issued:
                assert response["status"] == 201 and body["token"] == "REDACTED"
                issued[key] = (request, body)
            else:
                previous, initial = issued[key]
                assert request == previous and response["status"] == 200
                assert body == {k: initial[k] for k in ("invitationId", "expiresAt")}
    assert {
        row["operationId"]
        for row in rows
        if row["response"].get("json", {}).get("code") == "WORKSPACE_ARCHIVED"
        and row["response"]["status"] == 409
    } == {"createProjectInvitation", "acceptProjectInvitation"}
    assert any(
        row["operationId"] == "createProjectInvitation" and row["response"]["status"] == 200
        for row in rows
    )


def check_sequences(traces):
    check_invitations(traces["collaboration"])
    confirmed = traces["confirmed-read"]
    first, detail, _, result, _, expired, refresh, latest, tasks, task = (
        row.get("response", {}).get("json") for row in confirmed
    )
    offline = confirmed[4]
    assert offline["event"] == "OFFLINE" and offline["actor"] == "B-android"
    assert "request" not in offline and "response" not in offline
    assert offline["businessVisible"] is False and offline["operationsEnabled"] is False
    assert confirmed[5]["response"]["status"] == 401 and expired["code"] == "UNAUTHENTICATED"
    assert first["items"] == [detail] and refresh["items"] == [latest]
    (applied,) = result["results"]
    assert applied["status"] == "APPLIED"
    assert detail["id"] == latest["id"] == applied["entityId"] == task["workspaceId"]
    assert detail["version"] < latest["version"] == applied["entityVersion"]
    assert detail["description"] != latest["description"] and tasks["items"] == [task]

    changes = traces["access-change"]
    before, after, page, card, hidden, empty, reconciliation, staged, denied = (
        row["response"]["json"] for row in changes
    )
    for key in ("id", "version", "updatedAt"):
        assert before[key] == after[key]
    assert before["courseRelation"]["state"] == "ACCESSIBLE"
    assert after["courseRelation"] == {"state": "PRIVATE", "label": "私人课程"}
    assert page["items"] == [{"entityType": "WORKSPACE", "record": after}]
    assert before["courseRelation"]["courseId"] not in json.dumps(page)
    assert card["items"] == [after] and card["nextCursor"]
    assert changes[4]["response"]["status"] == 404 and hidden["code"] == "NOT_FOUND"
    assert "scopeKey" not in hidden and empty == {"items": [], "nextCursor": None}
    assert changes[3]["request"]["query"] == changes[5]["request"]["query"] == {"kind": "PROJECT"}
    assert denied["scopeKey"] == page["scopeKey"] == "workspace:" + after["id"]
    assert reconciliation["revokedScopeKeys"] == [denied["scopeKey"]]
    assert changes[7]["response"]["status"] == 200 and staged["complete"] is False
    assert staged["scopeKey"] == denied["scopeKey"] and staged["nextCursor"]
    assert changes[8]["request"]["query"] == {
        **changes[7]["request"]["query"],
        "cursor": staged["nextCursor"],
    }
    assert denied["code"] == "MEMBERSHIP_REVOKED" and "items" not in denied


def check_contract():
    base, draft = (expand(DOCUMENTS[name], name) for name in (BASELINE, DRAFT))
    for key in ("openapi", "servers", "security"):
        assert base[key] == draft[key], key
    assert draft["components"]["securitySchemes"] == base["components"]["securitySchemes"]
    check_invitation_schemas(draft)
    original, review = operations(base, BASE), operations(draft, BASE)
    assert len(original) == 20
    assert original.keys() & review.keys() == {
        ("GET", BASE + path)
        for path in ("/workspaces", "/workspaces/{workspaceId}", "/tasks", "/tasks/{taskId}")
    }
    for route, (operation, params) in review.items():
        assert operation.get("security", draft["security"]) == base["security"]
        if route in original:
            frozen, frozen_params = original[route]
            assert operation["tags"] == ["UC12"]
            assert frozen == {k: v for k, v in operation.items() if k not in ("tags", "summary")}
            assert params == frozen_params, route
        else:
            assert operation["tags"] == ["UC14"]
            assert "401" in operation["responses"]
    routes = original | review
    assert len({op["operationId"] for op, _ in routes.values()}) == len(routes) == 28

    traces = {}
    seen = set()
    count = 0
    for path in sorted((CONTRACTS / "examples/stage-b").glob("*.json")):
        trace = json.loads(path.read_text(encoding="utf-8"))
        assert trace["source"] == "synthetic draft / no live service"
        assert safe_json(json.dumps(trace)) == trace
        traces[path.stem] = trace["exchanges"]
        for exchange in trace["exchanges"]:
            if "event" in exchange:
                assert path.stem == "confirmed-read" and exchange["event"] == "OFFLINE"
                continue
            if exchange["actor"] == "B-android":
                assert exchange["operationId"] in {
                    "getWorkspace",
                    "listWorkspaces",
                    "getTask",
                    "listTasks",
                }
            request, response = exchange["request"], exchange["response"]
            assert request["headers"]["authorization"] == "Bearer [REDACTED]"
            route = request["method"], exchange["template"]
            op, params = routes[route]
            query_names = {p["name"] for p in params if p["in"] == "query"}
            assert set(request.get("query", {})) <= query_names
            if response["status"] == 400:
                # The single negative example must FAIL the request schema. Validate its
                # parameters and actual Problem response with the same frozen checker.
                assert op["operationId"] == "createProjectInvitation"
                assert request["json"] == {"role": "OWNER"}
                assert response["json"]["code"] == "VALIDATION_FAILED"
                op = copy.deepcopy(op)
                media = op["requestBody"]["content"]["application/json"]
                media["schema"] = {"not": media["schema"]}
            WireContract._check_operation(exchange, draft, (op, params))
            body = response.get("json", {})
            if op["operationId"] == "createProjectInvitation" and response["status"] == 201:
                assert body["token"] == "REDACTED"
            else:
                # Problem allows extension fields. Check even nested fields and echoed values.
                encoded = json.dumps(response)
                assert '"token":' not in encoded and "REDACTED" not in encoded
            if body.get("code") == "MEMBERSHIP_REVOKED":
                assert response["status"] == 403 and body["scopeKey"].startswith("workspace:")
            if response["status"] < 300:
                seen.add(route)
            count += 1
        print(f"{path.name}: {len(trace['exchanges'])} steps")
    check_sequences(traces)
    assert review.keys() <= seen, review.keys() - seen
    return count


def check_plan():
    sections = re.split(r"^### (W11-\d+) ", PLAN.read_text(encoding="utf-8"), flags=re.M)
    ids = sections[1::2]
    assert ids == [f"W11-{i:02}" for i in (8, 9, 10, 12, 13, 14, 16, 18)]
    for case, content in zip(ids, sections[2::2], strict=True):
        for label in ("Given", "When", "Then", "夹具", "自动化", "依赖与未验"):
            assert f"**{label}**" in content, (case, label)


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without Python optimization so that assertions are enabled")
    total = check_contract()
    check_plan()
    print(f"OK: 8 UC14 operations, 4 frozen reads, {total} exchanges, 8 plan entries")
