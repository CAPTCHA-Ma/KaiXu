"""身份与会话端到端测试（对齐 contracts/openapi-first-integration.yaml）。"""

from __future__ import annotations

from uuid import UUID, uuid4

import httpx


async def test_register_me_and_duplicate_email(api_client: httpx.AsyncClient) -> None:
    device_id = str(uuid4())
    reg = await api_client.post(
        "/api/v1/auth/register",
        json={
            "email": "Alice@Example.com",
            "password": "StrongPassword123!",
            "displayName": "  陈楠  ",
            "deviceId": device_id,
        },
    )
    assert reg.status_code == 201
    assert reg.headers.get("cache-control") == "no-store"
    body = reg.json()
    assert set(body.keys()) == {"accessToken", "refreshToken", "expiresIn", "user"}
    assert body["expiresIn"] == 900
    assert body["user"] == {
        "id": body["user"]["id"],
        "email": "alice@example.com",
        "displayName": "陈楠",
    }
    assert UUID(body["user"]["id"]).version == 7

    # 未知字段应被拒绝（additionalProperties: false）
    extra_field = await api_client.post(
        "/api/v1/auth/register",
        json={
            "email": "extra@example.com",
            "password": "StrongPassword123!",
            "displayName": "Extra",
            "deviceId": device_id,
            "unknown": 1,
        },
    )
    assert extra_field.status_code == 400
    assert extra_field.json()["code"] == "VALIDATION_FAILED"

    # 大小写不同视为同一邮箱，返回 409
    dup = await api_client.post(
        "/api/v1/auth/register",
        json={
            "email": "alice@example.com",
            "password": "AnotherPassword123!",
            "displayName": "另一个用户",
            "deviceId": device_id,
        },
    )
    assert dup.status_code == 409
    assert dup.json()["code"] == "EMAIL_ALREADY_REGISTERED"

    # GET /me 返回 Account（id / email / displayName）
    auth_headers = {"Authorization": f"Bearer {body['accessToken']}"}
    me = await api_client.get("/api/v1/me", headers=auth_headers)
    assert me.status_code == 200
    assert me.headers.get("cache-control") == "no-store"
    assert me.json() == body["user"]

    # PATCH /me 扩展接口仍可正常工作
    updated = await api_client.patch(
        "/api/v1/me",
        headers=auth_headers,
        json={"displayName": "陈楠同学", "weekStartsOn": 7, "defaultFocusMinutes": 45},
    )
    assert updated.status_code == 200
    assert updated.json()["displayName"] == "陈楠同学"
    assert updated.json()["settings"]["weekStartsOn"] == 7
    assert updated.json()["settings"]["defaultFocusMinutes"] == 45


async def test_login_unified_error_and_www_authenticate_header(
    api_client: httpx.AsyncClient,
) -> None:
    device_id = str(uuid4())
    await api_client.post(
        "/api/v1/auth/register",
        json={
            "email": "bob@example.com",
            "password": "ValidPassword123!",
            "displayName": "Bob",
            "deviceId": device_id,
        },
    )

    ok = await api_client.post(
        "/api/v1/auth/login",
        json={
            "email": "BOB@example.com",
            "password": "ValidPassword123!",
            "deviceId": str(uuid4()),
        },
    )
    assert ok.status_code == 200
    assert ok.json()["user"]["email"] == "bob@example.com"

    wrong_pw = await api_client.post(
        "/api/v1/auth/login",
        json={
            "email": "bob@example.com",
            "password": "WrongPassword!",
            "deviceId": device_id,
        },
    )
    unknown_email = await api_client.post(
        "/api/v1/auth/login",
        json={
            "email": "nobody@example.com",
            "password": "ValidPassword123!",
            "deviceId": device_id,
        },
    )
    assert wrong_pw.status_code == 401
    assert unknown_email.status_code == 401
    assert wrong_pw.headers.get("www-authenticate") == "Bearer"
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
            "deviceId": str(uuid4()),
        },
    )
    tokens = reg.json()
    headers = {"Authorization": f"Bearer {tokens['accessToken']}"}

    assert (await api_client.get("/api/v1/me", headers=headers)).status_code == 200

    # 契约允许无请求体调用 /auth/logout
    out = await api_client.post("/api/v1/auth/logout", headers=headers)
    assert out.status_code == 204

    # 退出后的凭据立即失效
    me_after = await api_client.get("/api/v1/me", headers=headers)
    assert me_after.status_code == 401
    assert me_after.headers.get("www-authenticate") == "Bearer"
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
            "deviceId": str(uuid4()),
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
        json={
            "email": "not-an-email",
            "password": "short",
            "displayName": "   ",
            "deviceId": str(uuid4()),
        },
    )
    assert resp.status_code == 400
    body = resp.json()
    assert body["code"] == "VALIDATION_FAILED"
    assert len(body["errors"]) == 3
