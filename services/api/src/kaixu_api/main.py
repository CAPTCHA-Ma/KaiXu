"""KaiXu FastAPI 应用入口与生命周期组装。"""

from __future__ import annotations

import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from typing import Any

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse
from redis.asyncio import Redis

from kaixu_api.core import audit as _audit_models  # noqa: F401
from kaixu_api.core.config import Settings, get_settings
from kaixu_api.core.database import DatabaseManager
from kaixu_api.core.errors import build_problem_body, problem_responses, register_exception_handlers
from kaixu_api.core.logging import RequestContextMiddleware, configure_logging
from kaixu_api.core.security import JwtService, PasswordService
from kaixu_api.modules.collaboration.router import router as collaboration_router
from kaixu_api.modules.collaboration.transfer_router import router as transfer_router
from kaixu_api.modules.focus.router import router as focus_router
from kaixu_api.modules.identity.devices import router as devices_router
from kaixu_api.modules.identity.router import router as identity_router
from kaixu_api.modules.intake.router import router as intake_router
from kaixu_api.modules.resources.attachments import router as attachment_router
from kaixu_api.modules.resources.router import router as resources_router
from kaixu_api.modules.scheduling.drafts import router as draft_router
from kaixu_api.modules.scheduling.router import router as scheduling_router
from kaixu_api.modules.sync.router import router as sync_router
from kaixu_api.modules.tasks.router import router as tasks_router
from kaixu_api.modules.workspaces.router import router as workspaces_router

logger = logging.getLogger("kaixu_api.main")


def create_app(settings: Settings | None = None) -> FastAPI:
    active_settings = settings or get_settings()
    if active_settings.retrieval_backend == "arq" and not (
        active_settings.redis_url and active_settings.database_url
    ):
        raise ValueError("Arq requires KAIXU_REDIS_URL and KAIXU_DATABASE_URL")
    configure_logging(debug=active_settings.debug)

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        db_manager = DatabaseManager(
            active_settings.database_url,
            echo=active_settings.debug,
        )
        db_manager.init()
        app.state.settings = active_settings
        app.state.db = db_manager
        app.state.passwords = PasswordService(active_settings)
        app.state.jwt = JwtService(active_settings)

        redis_client: Redis | None = None
        if active_settings.redis_url:
            redis_client = Redis.from_url(
                active_settings.redis_url,
                decode_responses=True,
                socket_connect_timeout=2,
                socket_timeout=2,
            )
        app.state.redis = redis_client

        logger.info("KaiXu API started (env=%s, tz=%s)", active_settings.env, active_settings.tz)
        try:
            yield
        finally:
            if redis_client is not None:
                await redis_client.aclose()
            await db_manager.dispose()
            logger.info("KaiXu API stopped")

    app = FastAPI(
        title="KaiXu API",
        version="0.1.0",
        docs_url="/docs",
        redoc_url="/redoc",
        openapi_url=f"{active_settings.api_prefix}/openapi.json",
        lifespan=lifespan,
    )

    app.add_middleware(RequestContextMiddleware)
    register_exception_handlers(app)

    prefix = active_settings.api_prefix.rstrip("/")
    app.include_router(identity_router, prefix=prefix)
    app.include_router(workspaces_router, prefix=prefix)
    app.include_router(transfer_router, prefix=prefix)
    app.include_router(collaboration_router, prefix=prefix)
    app.include_router(tasks_router, prefix=prefix)
    app.include_router(scheduling_router, prefix=prefix)
    app.include_router(resources_router, prefix=prefix)
    app.include_router(focus_router, prefix=prefix)
    app.include_router(sync_router, prefix=prefix)
    app.include_router(devices_router, prefix=prefix)
    app.include_router(draft_router, prefix=prefix)
    app.include_router(intake_router, prefix=prefix)
    app.include_router(attachment_router, prefix=prefix)

    @app.get(
        f"{prefix}/version", operation_id="getVersion", tags=["ops"], summary="构建和 API 版本"
    )
    async def version() -> dict[str, str]:
        return {"apiVersion": app.version, "buildVersion": active_settings.build_version}

    @app.get(
        f"{prefix}/healthz",
        operation_id="getLiveness",
        tags=["ops"],
        summary="存活检查（Liveness）",
    )
    async def healthz() -> dict[str, Any]:
        return {
            "status": "ok",
            "service": "kaixu-api",
            "env": active_settings.env,
            "timezone": active_settings.tz,
        }

    @app.get(
        f"{prefix}/readyz",
        operation_id="getReadiness",
        tags=["ops"],
        summary="就绪检查（Readiness）",
        responses=problem_responses(503),
    )
    async def readyz(request: Request) -> JSONResponse:
        checks: dict[str, str] = {}

        db_manager: DatabaseManager = request.app.state.db
        if not db_manager.configured:
            checks["database"] = "unconfigured"
        else:
            try:
                checks["database"] = "ok" if await db_manager.ping() else "error"
            except Exception:
                logger.warning("Database readiness check failed", exc_info=True)
                checks["database"] = "error"

        redis_client: Redis | None = request.app.state.redis
        if redis_client is None:
            checks["redis"] = "unconfigured"
        else:
            try:
                checks["redis"] = "ok" if await redis_client.ping() else "error"
            except Exception:
                logger.warning("Redis readiness check failed", exc_info=True)
                checks["redis"] = "error"

        all_ready = checks.get("database") == "ok" and checks.get("redis") == "ok"
        if all_ready:
            return JSONResponse(status_code=200, content={"status": "ready", "checks": checks})

        body = build_problem_body(
            request=request,
            status_code=503,
            code="SERVICE_UNAVAILABLE",
            title="Service not ready",
            detail="数据库或 Redis 尚未就绪，请检查配置与容器状态。",
            extra={"checks": checks},
        )
        return JSONResponse(
            status_code=503,
            content=body,
            media_type="application/problem+json",
        )

    generate_openapi = app.openapi

    def openapi() -> dict[str, Any]:
        schema = generate_openapi()
        for path in schema["paths"].values():
            for operation in path.values():
                responses = operation.get("responses", {})
                if "400" in responses and "application/json" in responses.get("422", {}).get(
                    "content", {}
                ):
                    # FastAPI generates 422 by default; the validation handler returns 400.
                    responses.pop("422", None)
        return schema

    app.openapi = openapi
    return app


app = create_app()
