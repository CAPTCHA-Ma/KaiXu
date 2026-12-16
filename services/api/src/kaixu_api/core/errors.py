"""RFC 9457 统一错误模型与全局异常处理器（见 03-api-design.md §2.6）。"""

from __future__ import annotations

import logging
from typing import Any
from uuid import UUID

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel
from starlette.exceptions import HTTPException as StarletteHTTPException

from kaixu_api.core.logging import get_request_id, public_request_path

logger = logging.getLogger(__name__)

ERROR_TYPE_BASE = "https://kaixu.example/errors"


class AppError(Exception):
    """领域与接口层的可预期业务异常。"""

    def __init__(
        self,
        *,
        status_code: int,
        code: str,
        title: str,
        detail: str,
        slug: str | None = None,
        extra: dict[str, Any] | None = None,
        headers: dict[str, str] | None = None,
    ) -> None:
        super().__init__(detail)
        self.status_code = status_code
        self.code = code
        self.title = title
        self.detail = detail
        self.slug = slug or code.lower().replace("_", "-")
        self.extra = extra or {}
        self.headers = dict(headers) if headers else {}


def service_unavailable(detail: str) -> AppError:
    return AppError(
        status_code=503,
        code="SERVICE_UNAVAILABLE",
        title="Service unavailable",
        detail=detail,
    )


class FieldError(BaseModel):
    field: str
    message: str


class Problem(BaseModel):
    type: str
    title: str
    status: int
    code: str
    detail: str
    instance: str
    requestId: str
    scopeKey: str | None = None
    currentVersion: int | None = None
    linkedTaskIds: list[UUID] | None = None
    errors: list[FieldError] | None = None


def problem_responses(*codes: int) -> dict[int, dict[str, Any]]:
    # Inline nested definitions so that references remain valid in the exported OpenAPI.
    schema = Problem.model_json_schema()
    field_error = schema.pop("$defs")["FieldError"]
    schema["properties"]["errors"]["anyOf"][0]["items"] = field_error
    # Optional problem extensions are omitted on the wire.
    for field in ("scopeKey", "currentVersion", "errors", "linkedTaskIds"):
        schema["properties"][field] = schema["properties"][field]["anyOf"][0]
    responses = {
        code: {"content": {"application/problem+json": {"schema": schema}}}
        for code in codes
    }
    if 401 in responses:
        responses[401]["headers"] = {"WWW-Authenticate": {"schema": {"type": "string"}}}
    if 429 in responses:
        responses[429]["headers"] = {"Retry-After": {"schema": {"type": "integer", "minimum": 1}}}
    return responses


def build_problem_body(
    *,
    request: Request,
    status_code: int,
    code: str,
    title: str,
    detail: str,
    slug: str | None = None,
    extra: dict[str, Any] | None = None,
) -> dict[str, Any]:
    error_slug = slug or code.lower().replace("_", "-")
    body: dict[str, Any] = {
        "type": f"{ERROR_TYPE_BASE}/{error_slug}",
        "title": title,
        "status": status_code,
        "code": code,
        "detail": detail,
        "instance": public_request_path(request),
        "requestId": get_request_id(),
    }
    if extra:
        body.update(extra)
    return body


def register_exception_handlers(app: FastAPI) -> None:
    @app.exception_handler(AppError)
    async def handle_app_error(request: Request, exc: AppError) -> JSONResponse:
        body = build_problem_body(
            request=request,
            status_code=exc.status_code,
            code=exc.code,
            title=exc.title,
            detail=exc.detail,
            slug=exc.slug,
            extra=exc.extra,
        )
        headers = dict(exc.headers)
        if exc.status_code == 401:
            headers.setdefault("WWW-Authenticate", "Bearer")
        return JSONResponse(
            status_code=exc.status_code,
            content=body,
            headers=headers or None,
            media_type="application/problem+json",
        )

    @app.exception_handler(RequestValidationError)
    async def handle_validation_error(
        request: Request,
        exc: RequestValidationError,
    ) -> JSONResponse:
        # Never echo an invitation credential, even as a malformed extra field name.
        fields = [] if request.url.path.endswith("/invitations:accept") else [
            {
                "field": ".".join(str(part) for part in err.get("loc", ())),
                "message": err.get("msg", "Invalid value"),
            }
            for err in exc.errors()
        ]
        body = build_problem_body(
            request=request,
            status_code=400,
            code="VALIDATION_FAILED",
            title="Validation failed",
            detail="请求参数校验未通过，请检查字段格式。",
            extra={"errors": fields} if fields else None,
        )
        return JSONResponse(
            status_code=400,
            content=body,
            media_type="application/problem+json",
        )

    @app.exception_handler(StarletteHTTPException)
    async def handle_http_exception(
        request: Request,
        exc: StarletteHTTPException,
    ) -> JSONResponse:
        code_map = {
            401: ("UNAUTHENTICATED", "Unauthenticated"),
            403: ("FORBIDDEN", "Forbidden"),
            404: ("NOT_FOUND", "Not found"),
            405: ("METHOD_NOT_ALLOWED", "Method not allowed"),
            429: ("RATE_LIMITED", "Rate limited"),
        }
        code, title = code_map.get(exc.status_code, ("HTTP_ERROR", "HTTP error"))
        detail = exc.detail if isinstance(exc.detail, str) else title
        body = build_problem_body(
            request=request,
            status_code=exc.status_code,
            code=code,
            title=title,
            detail=detail,
        )
        headers = dict(exc.headers) if exc.headers else {}
        if exc.status_code == 401:
            headers.setdefault("WWW-Authenticate", "Bearer")
        return JSONResponse(
            status_code=exc.status_code,
            content=body,
            headers=headers or None,
            media_type="application/problem+json",
        )

    @app.exception_handler(Exception)
    async def handle_unexpected_error(request: Request, exc: Exception) -> JSONResponse:
        path = public_request_path(request)
        if path.endswith("/invitations:accept"):
            logger.error("Unhandled invitation error", extra={"path": path})
        else:
            logger.exception("Unhandled server exception", extra={"path": path})
        body = build_problem_body(
            request=request,
            status_code=500,
            code="INTERNAL_ERROR",
            title="Internal server error",
            detail="服务内部出现未预期错误，请保留 requestId 以便排查。",
        )
        return JSONResponse(
            status_code=500,
            content=body,
            media_type="application/problem+json",
        )
