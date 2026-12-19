"""应用配置管理：从环境变量和可选 .env 读取，绝不在代码内硬编码密钥。"""

from __future__ import annotations

from functools import lru_cache
from typing import Literal

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_prefix="KAIXU_",
        env_file=(".env", "../../infra/.env"),
        env_file_encoding="utf-8",
        extra="ignore",
    )

    env: Literal["development", "test", "production"] = "development"
    debug: bool = False
    tz: str = "Asia/Shanghai"

    host: str = "127.0.0.1"
    port: int = 8000
    api_prefix: str = "/api/v1"

    database_url: str | None = None
    redis_url: str | None = None
    retrieval_backend: Literal["inline", "arq"] = "inline"
    s3_bucket: str | None = Field(default=None, min_length=3)
    s3_endpoint: str | None = None
    s3_region: str = "us-east-1"

    # 认证与令牌配置（实际密钥通过环境变量注入）
    jwt_issuer: str = "https://api.kaixu.example"
    jwt_kid: str = "dev-key-1"
    jwt_algorithm: Literal["EdDSA", "RS256"] = "EdDSA"
    jwt_private_key: str | None = None
    jwt_public_key: str | None = None
    access_token_ttl_seconds: int = Field(default=900, ge=60, le=3600)
    refresh_token_ttl_days: int = Field(default=30, ge=1, le=90)

    # Argon2id 参数基线（见 docs/03-design/system-design/05-security-design.md §3.1）
    argon2_time_cost: int = Field(default=3, ge=1)
    argon2_memory_cost: int = Field(default=65536, ge=8192)
    argon2_parallelism: int = Field(default=4, ge=1)

    build_version: str = "development"
    source_endpoints: dict[str, str] = Field(default_factory=dict)
    test_source_enabled: bool = False
    canvas_base_url: str | None = None
    canvas_allowed_origins: list[str] = Field(default_factory=list)
    credential_master_key: str | None = None


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    return Settings()
