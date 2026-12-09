"""阶段 1 身份与会话端到端测试：注册、登录、令牌旋转、重放撤销家族、退出立即失效与 /me。"""

from __future__ import annotations

from collections.abc import AsyncIterator
from pathlib import Path
from uuid import UUID

import httpx
import pytest
from sqlalchemy.ext.asyncio import create_async_engine

from kaixu_api.core.config import Settings
from kaixu_api.core.database import Base
from kaixu_api.main import create_app


@pytest.fixture
async def api_client(tmp_path: Path) -> AsyncIterator[httpx.AsyncClient]:
    db_file = tmp_path / "identity_test.db"
    db_url = f"sqlite+aiosqlite:///{db_file}"

    setup_engine = create_async_engine(db_url)
    async with setup_engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    await setup_engine.dispose()

    settings = Settings(
        env="test",
        database_url=db_url,
        redis_url=None,
        argon2_time_cost=1,
        argon2_memory_cost=8192,
        argon2_parallelism=1,
    )
    app = create_app(settings)

    async with app.router.lifespan_context(app):
        transport = httpx.ASGITransport(app=app)
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            yield client


async def test_register_me_update_and_duplicate_email(api_client: httpx.AsyncClient) -> None:
    reg = await api_client.post(
        "/api/v1/auth/register",
        headers={"X-Device-Id": "dev-win-001"},
        json={
            "email": "Alice@Example.com",
            "password": "StrongPassword123!",
            "displayName": "  陈楠  ",
        },
    )
    assert reg.status_code == 201
    body = reg.json()
    assert set(body.keys()) == {"accessToken", "refreshToken", "expiresIn", "user"}
    assert body["expiresIn"] == 900
    assert body["user"]["email"] == "alice@example.com"
    assert body["user"]["displayName"] == "陈楠"
    assert body["user"]["settings"] == {
        "timezone": "Asia/Shanghai",
        "weekStartsOn": 1,
        "defaultFocusMinutes": 25,
    }
    assert "password" not in body["user"]
    assert "passwordHash" not in body["user"]
    assert UUID(body["user"]["id"]).version == 7

    # 大小写不同视为同一邮箱，返回 409
    dup = await api_client.post(
        "/api/v1/auth/register",
        json={
            "email": "alice@example.com",
            "password": "AnotherPassword123!",
            "displayName": "另一个用户",
        },
    )
    assert dup.status_code == 409
    assert dup.json()["code"] == "EMAIL_ALREADY_REGISTERED"

    # 使用 accessToken 读取并更新 /me
    auth_headers = {"Authorization": f"Bearer {body['accessToken']}"}
    me = await api_client.get("/api/v1/me", headers=auth_headers)
    assert me.status_code == 200
    assert me.json()["id"] == body["user"]["id"]

    updated = await api_client.patch(
        "/api/v1/me",
        headers=auth_headers,
        json={"displayName": "陈楠同学", "weekStartsOn": 7, "defaultFocusMinutes": 45},
    )
    assert updated.status_code == 200
    assert updated.json()["displayName"] == "陈楠同学"
    assert updated.json()["settings"]["weekStartsOn"] == 7
    assert updated.json()["settings"]["defaultFocusMinutes"] == 45


async def test_login_unified_error_for_unknown_email_and_wrong_password(
    api_client: httpx.AsyncClient,
) -> None:
    await api_client.post(
        "/api/v1/auth/register",
        json={
            "email": "bob@example.com",
            "password": "ValidPassword123!",
            "displayName": "Bob",
        },
    )

    ok = await api_client.post(
        "/api/v1/auth/login",
        json={
            "email": "BOB@example.com",
            "password": "ValidPassword123!",
            "device": {"platform": "ANDROID", "name": "Pixel", "deviceId": "dev-android-1"},
        },
    )
    assert ok.status_code == 200
    assert ok.json()["user"]["email"] == "bob@example.com"

    wrong_pw = await api_client.post(
        "/api/v1/auth/login",
        json={"email": "bob@example.com", "password": "WrongPassword!"},
    )
    unknown_email = await api_client.post(
        "/api/v1/auth/login",
        json={"email": "nobody@example.com", "password": "ValidPassword123!"},
    )
    assert wrong_pw.status_code == 401
    assert unknown_email.status_code == 401
    assert wrong_pw.json()["code"] == "INVALID_CREDENTIALS"
    assert unknown_email.json()["code"] == "INVALID_CREDENTIALS"
    assert wrong_pw.json()["detail"] == unknown_email.json()["detail"]


async def test_logout_immediately_invalidates_access_and_refresh_tokens(
    api_client: httpx.AsyncClient,
) -> None:
    reg = await api_client.post(
        "/api/v1/auth/register",
        json={
            "email": "logout@example.com",
            "password": "ValidPassword123!",
            "displayName": "Logout User",
        },
    )
    tokens = reg.json()
    headers = {"Authorization": f"Bearer {tokens['accessToken']}"}

    assert (await api_client.get("/api/v1/me", headers=headers)).status_code == 200

    out = await api_client.post(
        "/api/v1/auth/logout",
        headers=headers,
        json={"refreshToken": tokens["refreshToken"]},
    )
    assert out.status_code == 204

    # 阶段 1 核心验收：退出后的凭据不能继续读取账号数据
    me_after = await api_client.get("/api/v1/me", headers=headers)
    assert me_after.status_code == 401
    assert me_after.json()["code"] == "UNAUTHENTICATED"

    refresh_after = await api_client.post(
        "/api/v1/auth/refresh",
        json={"refreshToken": tokens["refreshToken"]},
    )
    assert refresh_after.status_code == 401


async def test_refresh_rotation_and_replay_revokes_entire_family(
    api_client: httpx.AsyncClient,
) -> None:
    reg = await api_client.post(
        "/api/v1/auth/register",
        json={
            "email": "rotate@example.com",
            "password": "ValidPassword123!",
            "displayName": "Rotate User",
        },
    )
    t1 = reg.json()

    # 正常旋转：旧 refresh 换新 refresh + 新 access
    r2 = await api_client.post("/api/v1/auth/refresh", json={"refreshToken": t1["refreshToken"]})
    assert r2.status_code == 200
    t2 = r2.json()
    assert t2["refreshToken"] != t1["refreshToken"]

    # 新令牌可用，旧令牌已失效
    assert (
        await api_client.get("/api/v1/me", headers={"Authorization": f"Bearer {t2['accessToken']}"})
    ).status_code == 200
    assert (
        await api_client.get("/api/v1/me", headers={"Authorization": f"Bearer {t1['accessToken']}"})
    ).status_code == 401

    # 重放已用过的旧 refreshToken：触发家族全部撤销
    replay = await api_client.post(
        "/api/v1/auth/refresh",
        json={"refreshToken": t1["refreshToken"]},
    )
    assert replay.status_code == 401

    # 同一家族的最新 accessToken 与 refreshToken 也立即失效
    assert (
        await api_client.get("/api/v1/me", headers={"Authorization": f"Bearer {t2['accessToken']}"})
    ).status_code == 401
    assert (
        await api_client.post("/api/v1/auth/refresh", json={"refreshToken": t2["refreshToken"]})
    ).status_code == 401


async def test_register_validation_errors_follow_rfc9457(api_client: httpx.AsyncClient) -> None:
    resp = await api_client.post(
        "/api/v1/auth/register",
        json={"email": "not-an-email", "password": "short", "displayName": "   "},
    )
    assert resp.status_code == 400
    body = resp.json()
    assert body["code"] == "VALIDATION_FAILED"
    assert len(body["errors"]) == 3
