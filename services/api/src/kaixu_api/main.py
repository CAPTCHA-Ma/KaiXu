"""KaiXu FastAPI 应用入口与生命周期组装。"""

from __future__ import annotations

import logging
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from typing import Any

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse
from redis.asyncio import Redis

from kaixu_api.core.config import Settings, get_settings
from kaixu_api.core.database import DatabaseManager
from kaixu_api.core.errors import build_problem_body, register_exception_handlers
from kaixu_api.core.logging import RequestContextMiddleware, configure_logging
from kaixu_api.core.security import JwtService, PasswordService
from kaixu_api.modules.identity.router import router as identity_router

logger = logging.getLogger("kaixu_api.main")


def create_app(settings: Settings | None = None) -> FastAPI:
    active_settings = settings or get_settings()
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

    @app.get(f"{prefix}/healthz", tags=["ops"], summary="存活检查（Liveness）")
    async def healthz() -> dict[str, Any]:
        return {
            "status": "ok",
            "service": "kaixu-api",
            "env": active_settings.env,
            "timezone": active_settings.tz,
        }

    @app.get(f"{prefix}/readyz", tags=["ops"], summary="就绪检查（Readiness）")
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

    return app


app = create_app()
