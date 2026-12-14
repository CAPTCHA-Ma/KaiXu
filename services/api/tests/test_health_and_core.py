"""阶段 1 基础设施验证：健康检查、就绪探针、RFC 9457 错误模型、日志脱敏与安全原语。"""

from __future__ import annotations

from fastapi.testclient import TestClient

from kaixu_api.core.config import Settings
from kaixu_api.core.errors import AppError
from kaixu_api.core.logging import redact_dict
from kaixu_api.core.security import PasswordService, generate_opaque_token, hash_token
from kaixu_api.main import create_app


def _make_test_settings() -> Settings:
    return Settings(
        env="test",
        database_url=None,
        redis_url=None,
        argon2_time_cost=1,
        argon2_memory_cost=8192,
        argon2_parallelism=1,
    )


def test_healthz_returns_ok_and_echoes_request_id() -> None:
    app = create_app(_make_test_settings())
    with TestClient(app) as client:
        resp = client.get("/api/v1/healthz", headers={"X-Request-Id": "req_demo_001"})

    assert resp.status_code == 200
    assert resp.headers["X-Request-Id"] == "req_demo_001"
    body = resp.json()
    assert body == {
        "status": "ok",
        "service": "kaixu-api",
        "env": "test",
        "timezone": "Asia/Shanghai",
    }


def test_readyz_reports_503_when_dependencies_unconfigured() -> None:
    app = create_app(_make_test_settings())
    with TestClient(app) as client:
        resp = client.get("/api/v1/readyz")

    assert resp.status_code == 503
    assert resp.headers["content-type"].startswith("application/problem+json")
    body = resp.json()
    assert body["code"] == "SERVICE_UNAVAILABLE"
    assert body["status"] == 503
    assert body["checks"] == {"database": "unconfigured", "redis": "unconfigured"}
    assert body["requestId"].startswith("req_")


def test_readyz_returns_200_when_db_and_redis_ping_succeed() -> None:
    app = create_app(_make_test_settings())

    class _FakeDb:
        configured = True

        async def ping(self) -> bool:
            return True

    class _FakeRedis:
        async def ping(self) -> bool:
            return True

    with TestClient(app) as client:
        app.state.db = _FakeDb()
        app.state.redis = _FakeRedis()
        resp = client.get("/api/v1/readyz")

    assert resp.status_code == 200
    assert resp.json() == {
        "status": "ready",
        "checks": {"database": "ok", "redis": "ok"},
    }


def test_not_found_and_app_error_follow_rfc9457() -> None:
    app = create_app(_make_test_settings())

    @app.get("/api/v1/_test-conflict")
    async def trigger_conflict() -> None:
        raise AppError(
            status_code=409,
            code="VERSION_CONFLICT",
            title="Version conflict",
            detail="记录已被其他端修改，请比较后重新提交。",
            extra={"conflict": {"currentVersion": 8}},
        )

    with TestClient(app) as client:
        not_found = client.get("/api/v1/does-not-exist")
        conflict = client.get("/api/v1/_test-conflict")

    assert not_found.status_code == 404
    assert not_found.json()["code"] == "NOT_FOUND"

    assert conflict.status_code == 409
    assert conflict.headers["content-type"].startswith("application/problem+json")
    conflict_body = conflict.json()
    assert conflict_body["type"] == "https://kaixu.example/errors/version-conflict"
    assert conflict_body["code"] == "VERSION_CONFLICT"
    assert conflict_body["conflict"] == {"currentVersion": 8}
    assert conflict_body["instance"] == "/api/v1/_test-conflict"


def test_password_service_and_token_helpers() -> None:
    svc = PasswordService(_make_test_settings())
    hashed = svc.hash_password("KaiXu-Secret-2026!")

    assert hashed != "KaiXu-Secret-2026!"
    assert hashed.startswith("$argon2id$")
    assert svc.verify_password(hashed, "KaiXu-Secret-2026!") is True
    assert svc.verify_password(hashed, "wrong-password") is False

    token_a = generate_opaque_token()
    token_b = generate_opaque_token()
    assert token_a != token_b
    assert len(hash_token(token_a)) == 64
    assert hash_token(token_a) == hash_token(token_a)


def test_redact_dict_masks_sensitive_keys_recursively() -> None:
    raw = {
        "user": "alice",
        "password": "plain-password",
        "nested": {
            "access_token": "jwt-value",
            "Authorization": "Bearer secret",
            "safe": "ok",
        },
    }
    redacted = redact_dict(raw)
    assert redacted["user"] == "alice"
    assert redacted["password"] == "[REDACTED]"
    assert redacted["nested"]["access_token"] == "[REDACTED]"
    assert redacted["nested"]["Authorization"] == "[REDACTED]"
    assert redacted["nested"]["safe"] == "ok"
