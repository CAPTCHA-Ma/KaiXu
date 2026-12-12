"""Offline checks for the #11 stage B draft. Run with the locked services/api environment."""

import copy
import json
import re
import sys
from pathlib import Path
from urllib.parse import unquote

import yaml

ROOT = Path(__file__).resolve().parents[1]
CONTRACTS = ROOT / "contracts"
BASELINE = "openapi-first-integration.yaml"
DRAFT = "openapi-stage-b.yaml"
PLAN = ROOT / "docs/04-testing/workspace-sync-stage-b-plan.md"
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


def check_sequences(traces):
    first, detail, _, result, expired, refresh, latest, tasks, task = traces["confirmed-read"]
    assert first["items"] == [detail] and refresh["items"] == [latest]
    assert expired["code"] == "UNAUTHENTICATED"
    (applied,) = result["results"]
    assert applied["status"] == "APPLIED"
    assert detail["id"] == latest["id"] == applied["entityId"] == task["workspaceId"]
    assert detail["version"] < latest["version"] == applied["entityVersion"]
    assert detail["description"] != latest["description"] and tasks["items"] == [task]

    before, after, page, hidden, empty, reconciliation, denied = traces["access-change"]
    assert before["id"] == after["id"] and before["courseRelation"]["state"] == "ACCESSIBLE"
    assert after["courseRelation"] == {"state": "PRIVATE", "label": "私人课程"}
    assert page["items"] == [{"entityType": "WORKSPACE", "record": after}]
    assert before["courseRelation"]["courseId"] not in json.dumps(page)
    assert hidden["code"] == "NOT_FOUND" and "scopeKey" not in hidden and empty["items"] == []
    assert denied["scopeKey"] == page["scopeKey"] == "workspace:" + after["id"]
    assert reconciliation["revokedScopeKeys"] == [denied["scopeKey"]]


def check_contract():
    base, draft = (expand(DOCUMENTS[name], name) for name in (BASELINE, DRAFT))
    for key in ("openapi", "servers", "security"):
        assert base[key] == draft[key], key
    assert draft["components"]["securitySchemes"] == base["components"]["securitySchemes"]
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
        traces[path.stem] = []
        for exchange in trace["exchanges"]:
            request, response = exchange["request"], exchange["response"]
            assert request["headers"]["authorization"] == "Bearer [REDACTED]"
            route = request["method"], exchange["template"]
            if "{token}" in route[1]:
                assert request["path"] == BASE + "/invitations/REDACTED:accept"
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
            traces[path.stem].append(body)
            if "token" in body:
                assert op["operationId"] == "createProjectInvitation"
                assert body["token"] == "REDACTED"
            if body.get("code") == "MEMBERSHIP_REVOKED":
                assert response["status"] == 403 and body["scopeKey"].startswith("workspace:")
            if response["status"] < 300:
                seen.add(route)
            count += 1
        print(f"{path.name}: {len(trace['exchanges'])} exchanges")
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
    print(f"OK: 8 proposed operations, 4 frozen reads, {total} exchanges, 8 plan entries")
