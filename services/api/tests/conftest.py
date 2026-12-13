"""测试公共夹具：独立临时 SQLite 数据库、FastAPI 应用实例与快捷账号注册。"""

from __future__ import annotations

from collections.abc import AsyncIterator, Callable, Coroutine
from pathlib import Path
from typing import Any
from uuid import uuid4

import httpx
import pytest
from fastapi import FastAPI
from sqlalchemy.ext.asyncio import create_async_engine

from kaixu_api.core.config import Settings
from kaixu_api.core.database import Base
from kaixu_api.main import create_app


def pytest_addoption(parser) -> None:
    parser.addoption("--w11-example-dir", type=Path, help="Write redacted #11 HTTP exchanges here")


@pytest.fixture
async def api_app(tmp_path: Path) -> AsyncIterator[FastAPI]:
    db_file = tmp_path / "kaixu_test.db"
    db_url = f"sqlite+aiosqlite:///{db_file}"

    settings = Settings(
        env="test",
        debug=False,
        database_url=db_url,
        redis_url=None,
        argon2_time_cost=1,
        argon2_memory_cost=8192,
        argon2_parallelism=1,
    )
    app = create_app(settings)

    setup_engine = create_async_engine(db_url)
    async with setup_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    await setup_engine.dispose()

    async with app.router.lifespan_context(app):
        yield app


@pytest.fixture
async def api_client(api_app: FastAPI) -> AsyncIterator[httpx.AsyncClient]:
    transport = httpx.ASGITransport(app=api_app)
    async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
        yield client


RegisterHelper = Callable[[str, str, str], Coroutine[Any, Any, dict[str, Any]]]


@pytest.fixture
def register_user(api_client: httpx.AsyncClient) -> RegisterHelper:
    async def _register(
        email: str,
        display_name: str = "测试用户",
        password: str = "StrongPassword123!",
    ) -> dict[str, Any]:
        resp = await api_client.post(
            "/api/v1/auth/register",
            json={
                "email": email,
                "password": password,
                "displayName": display_name,
                "deviceId": str(uuid4()),
            },
        )
        assert resp.status_code == 201, resp.text
        body = resp.json()
        body["headers"] = {"Authorization": f"Bearer {body['accessToken']}"}
        return body

    return _register
