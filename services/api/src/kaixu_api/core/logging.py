"""结构化 JSON 日志、敏感字段脱敏与 X-Request-Id 中间件。"""

from __future__ import annotations

import json
import logging
import re
import time
import uuid
from contextvars import ContextVar
from typing import Any

from starlette.datastructures import MutableHeaders
from starlette.requests import Request
from starlette.types import ASGIApp, Receive, Scope, Send

_request_id_var: ContextVar[str] = ContextVar("kaixu_request_id", default="")

REDACTED_KEYS = frozenset(
    {
        "password",
        "password_hash",
        "authorization",
        "access_token",
        "refresh_token",
        "token",
        "secret",
        "api_key",
        "private_key",
        "credential",
        "verifier",
        "signature",
    }
)


def get_request_id() -> str:
    return _request_id_var.get() or f"req_{uuid.uuid4().hex[:16]}"


def public_request_path(request: Request) -> str:
    """Even a rejected call to the superseded token-in-path draft must not echo it."""
    path = request.url.path
    prefix, separator, tail = path.partition("/invitations/")
    if separator and tail.endswith(":accept"):
        return prefix + "/invitations:accept"
    if "/sources/" in path and "/files/" in path:
        return path.split("/sources/", 1)[0] + "/sources/{sourceId}/files/{fileId}"
    return path


def redact_dict(data: dict[str, Any]) -> dict[str, Any]:
    """对日志字典中的敏感字段递归脱敏，绝不输出密码、令牌或密钥。"""
    sanitized: dict[str, Any] = {}
    for key, value in data.items():
        if key.lower() in REDACTED_KEYS:
            sanitized[key] = "[REDACTED]"
        elif isinstance(value, dict):
            sanitized[key] = redact_dict(value)
        else:
            sanitized[key] = value
    return sanitized


class JsonLogFormatter(logging.Formatter):
    def format(self, record: logging.LogRecord) -> str:
        payload: dict[str, Any] = {
            "ts": self.formatTime(record, datefmt="%Y-%m-%dT%H:%M:%S%z"),
            "level": record.levelname,
            "logger": record.name,
            "requestId": _request_id_var.get() or None,
            "message": record.getMessage(),
        }
        for attr in ("method", "path", "status_code", "duration_ms"):
            val = getattr(record, attr, None)
            if val is not None:
                payload[attr] = val
        if record.exc_info:
            payload["exception"] = self.formatException(record.exc_info)
        return json.dumps(redact_dict(payload), ensure_ascii=False)


def configure_logging(*, debug: bool = False) -> None:
    handler = logging.StreamHandler()
    handler.setFormatter(JsonLogFormatter())
    root = logging.getLogger("kaixu_api")
    root.handlers.clear()
    root.addHandler(handler)
    root.setLevel(logging.DEBUG if debug else logging.INFO)
    root.propagate = False


class RequestContextMiddleware:
    """为每次请求绑定/回显 X-Request-Id，并输出脱敏访问日志（不记录请求体）。"""

    def __init__(self, app: ASGIApp):
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send):
        # 直接传递 ASGI 帧。上游中断时不能把未完成的分块下载补成正常 EOF。
        if scope["type"] != "http":
            return await self.app(scope, receive, send)
        request = Request(scope)
        path = public_request_path(request)
        incoming_id = request.headers.get("X-Request-Id", "").strip()
        if path.endswith("/invitations:accept") or not re.fullmatch(
            r"[\w.-]{1,64}", incoming_id, re.ASCII
        ):
            # A client-supplied identifier could itself contain the submitted token.
            incoming_id = ""
        request_id = incoming_id[:64] if incoming_id else f"req_{uuid.uuid4().hex[:16]}"
        token = _request_id_var.set(request_id)
        start = time.perf_counter()
        logger = logging.getLogger("kaixu_api.access")

        async def forward(message):
            if message["type"] == "http.response.start":
                headers = MutableHeaders(scope=message)
                headers["X-Request-Id"] = request_id
                if not path.endswith(("/healthz", "/readyz")):
                    headers.setdefault("Cache-Control", "no-store")
                logger.info(
                    "http_request",
                    extra={
                        "method": request.method,
                        "path": path,
                        "status_code": message["status"],
                        "duration_ms": round((time.perf_counter() - start) * 1000, 2),
                    },
                )
            await send(message)

        try:
            await self.app(scope, receive, forward)
        finally:
            _request_id_var.reset(token)
