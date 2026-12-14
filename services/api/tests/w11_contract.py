"""Capture local HTTP exchanges and check them against the frozen OpenAPI 3.1 document."""

from __future__ import annotations

import json
from pathlib import Path
from uuid import uuid4

import httpx
import yaml
from jsonschema import Draft202012Validator
from starlette.routing import compile_path

CONTRACTS = Path(__file__).resolve().parents[3] / "contracts"
EXAMPLES = CONTRACTS / "examples" / "workspace-sync"
BASE = "/api/v1"
SECRET_FIELDS = {"password", "accessToken", "refreshToken"}


def resolve(document, item):
    if "$ref" not in item:
        return item
    value = document
    for key in item["$ref"].removeprefix("#/").split("/"):
        value = value[key]
    return value


def operations(document, prefix=""):
    result = {}
    for path, group in document["paths"].items():
        for method, operation in group.items():
            if method == "parameters":
                continue
            params = [*group.get("parameters", []), *operation.get("parameters", [])]
            result[method.upper(), prefix + path] = (
                operation,
                [resolve(document, param) for param in params],
            )
    return result


class WireContract:
    def __init__(self, exported):
        self.frozen = yaml.safe_load((CONTRACTS / "openapi-first-integration.yaml").read_bytes())
        self.exported = exported
        self.routes = operations(self.frozen, BASE)
        self.actual = operations(exported)

    def check(self, exchange):
        req = exchange["request"]
        route = (req["method"], exchange["template"])
        # Only these two compatibility cases use the service export as their schema.
        legacy = exchange.get("contract") == "service-extension"
        if legacy:
            assert route == ("PATCH", BASE + "/me") or (
                route == ("POST", BASE + "/auth/logout") and "json" in req
            )
        else:
            self._check_operation(exchange, self.frozen, self.routes[route])
        self._check_operation(exchange, self.exported, self.actual[route])

    @staticmethod
    def _check_operation(exchange, document, operation):
        req, res = exchange["request"], exchange["response"]
        op, params = operation
        assert op["operationId"] == exchange["operationId"]
        match = compile_path(exchange["template"])[0].fullmatch(req["path"])
        assert match is not None, req["path"]

        def validate(value, schema):
            root = {"components": document["components"], "allOf": [schema]}
            Draft202012Validator(root, format_checker=Draft202012Validator.FORMAT_CHECKER).validate(
                value
            )

        inputs = {
            "path": match.groupdict(),
            "query": req.get("query", {}),
            "header": httpx.Headers(req["headers"]),
        }
        for param in params:
            values, name = inputs[param["in"]], param["name"]
            if name not in values:
                assert not param.get("required", False), name
                continue
            value, schema = values[name], param["schema"]
            if resolve(document, schema).get("type") == "integer":
                value = int(value)
            validate(value, schema)
        request_body = resolve(document, op.get("requestBody", {}))
        if "json" in req:
            validate(req["json"], request_body["content"][req["headers"]["content-type"]]["schema"])
        else:
            assert not request_body.get("required", False)
        response = resolve(document, op["responses"][str(res["status"])])
        headers = httpx.Headers(res["headers"])
        assert headers["x-request-id"]
        for name, header in response.get("headers", {}).items():
            if name in headers:
                schema = header["schema"]
                value = int(headers[name]) if schema.get("type") == "integer" else headers[name]
                validate(value, schema)
            else:
                assert not header.get("required", False), name
        if res["status"] == 204:
            assert "json" not in res and "content-type" not in headers
        else:
            validate(res["json"], response["content"][headers["content-type"]]["schema"])
        if res["status"] >= 400:
            assert res["json"]["requestId"] == headers["x-request-id"]
            assert res["json"]["status"] == res["status"]
        if res["status"] == 401:
            assert headers["www-authenticate"] == "Bearer"


def safe_json(raw):
    def redact(fields):
        # Stage B uses a distinct placeholder for its write-only credential.
        if "token" in fields:
            fields["token"] = "REDACTED"
        return {k: "[REDACTED]" if k in SECRET_FIELDS else v for k, v in fields.items()}

    return json.loads(raw, object_hook=redact)


class Exchanges:
    def __init__(self, client, contract):
        self.client = client
        self.contract = contract
        self.entries = []

    async def call(
        self,
        method,
        template,
        expected,
        *,
        account=None,
        params=None,
        body=None,
        key=None,
        path_values=None,
        label=None,
        legacy=False,
    ):
        template = BASE + template
        path = template.format(**(path_values or {}))
        headers = dict(account["headers"]) if account else {}
        if key:
            headers["Idempotency-Key"] = key
        result = await self.client.request(method, path, headers=headers, params=params, json=body)
        assert result.status_code == expected, (method, path, result.status_code, expected)
        request = result.request
        req = {"method": method, "path": path, "headers": {}}
        for name in ("content-type", "idempotency-key", "authorization"):
            if name in request.headers:
                req["headers"][name] = (
                    "Bearer [REDACTED]" if name == "authorization" else request.headers[name]
                )
        if request.url.query:
            req["query"] = dict(request.url.params)
        if request.content:
            req["json"] = safe_json(request.content)
        res = {
            "status": result.status_code,
            "headers": {
                k: v
                for k, v in result.headers.items()
                if k in {"content-type", "x-request-id", "www-authenticate", "retry-after"}
            },
        }
        if result.content:
            res["json"] = safe_json(result.content)
        route_map = self.contract.actual if legacy else self.contract.routes
        exchange = {
            "operationId": route_map[method, template][0]["operationId"],
            "template": template,
            "actor": account["user"]["email"] if account else "anonymous",
            "request": req,
            "response": res,
        }
        if label:
            exchange["case"] = label
        if legacy:
            exchange["contract"] = "service-extension"
        self.contract.check(exchange)
        self.entries.append(exchange)
        return result.json() if result.content else None

    async def create(self, account, name, kind="PROJECT", **fields):
        return await self.call(
            "POST",
            "/workspaces",
            201,
            account=account,
            key=str(uuid4()),
            body={"id": str(uuid4()), "name": name, "kind": kind, **fields},
        )

    async def workspace(self, method, account, workspace_id, expected=200, *, action="", **args):
        return await self.call(
            method,
            "/workspaces/{workspaceId}" + action,
            expected,
            account=account,
            path_values={"workspaceId": workspace_id},
            key=None if method == "GET" else str(uuid4()),
            **args,
        )

    async def push(self, account, *ops, **args):
        result = await self.call(
            "POST", "/sync/push", 200, account=account, body={"operations": list(ops)}, **args
        )
        return result["results"]

    async def receipt(self, account, op_id, expected=200):
        return await self.call(
            "GET",
            "/sync/operations/{operationId}",
            expected,
            account=account,
            path_values={"operationId": op_id},
        )

    async def scopes(self, account, known=(), expected=200):
        return await self.call(
            "POST", "/sync/scopes", expected, account=account, body={"knownScopeKeys": list(known)}
        )

    async def pull(self, account, scope, revision, expected=200, **params):
        return await self.call(
            "GET",
            "/sync/pull",
            expected,
            account=account,
            params={"scopeKey": scope, "revision": revision, **params},
        )
