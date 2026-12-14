"""身份与会话请求/响应 DTO（字段名与 contracts/openapi-first-integration.yaml 对齐）。"""

from __future__ import annotations

import re
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator

from kaixu_api.modules.identity.models import AppUser

_EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")


def _normalize_email(value: str) -> str:
    cleaned = value.strip().lower()
    if len(cleaned) > 254 or not _EMAIL_RE.match(cleaned):
        raise ValueError("请输入有效的邮箱地址。")
    return cleaned


def _normalize_display_name(value: str) -> str:
    cleaned = value.strip()
    if not cleaned:
        raise ValueError("显示名不能为空白。")
    if len(cleaned) > 80:
        raise ValueError("显示名不能超过 80 个字符。")
    return cleaned


class CamelModel(BaseModel):
    model_config = ConfigDict(populate_by_name=True)


class StrictCamelModel(CamelModel):
    """请求体基类：对应契约 additionalProperties: false，拒绝未定义字段。"""

    model_config = ConfigDict(populate_by_name=False, extra="forbid")


class RegisterRequest(StrictCamelModel):
    email: str = Field(max_length=254, json_schema_extra={"format": "email"})
    password: str = Field(min_length=8, max_length=128, json_schema_extra={"writeOnly": True})
    display_name: str = Field(alias="displayName", min_length=1, max_length=80)
    device_id: UUID = Field(alias="deviceId")  # 客户端安装时生成的设备 UUID

    @field_validator("email")
    @classmethod
    def validate_email(cls, v: str) -> str:
        return _normalize_email(v)

    @field_validator("display_name")
    @classmethod
    def validate_display_name(cls, v: str) -> str:
        return _normalize_display_name(v)


class LoginRequest(StrictCamelModel):
    email: str = Field(max_length=254, json_schema_extra={"format": "email"})
    password: str = Field(min_length=1, max_length=128, json_schema_extra={"writeOnly": True})
    device_id: UUID = Field(alias="deviceId")

    @field_validator("email")
    @classmethod
    def validate_email(cls, v: str) -> str:
        return _normalize_email(v)


class RefreshRequest(StrictCamelModel):
    refresh_token: str = Field(
        alias="refreshToken", min_length=1, json_schema_extra={"writeOnly": True}
    )


class LogoutRequest(StrictCamelModel):
    refresh_token: str | None = Field(default=None, alias="refreshToken", max_length=256)


class UpdateMeRequest(StrictCamelModel):
    display_name: str | None = Field(default=None, alias="displayName", min_length=1, max_length=80)
    week_starts_on: int | None = Field(default=None, alias="weekStartsOn", ge=1, le=7)
    default_focus_minutes: int | None = Field(
        default=None,
        alias="defaultFocusMinutes",
        ge=1,
        le=240,
    )

    @field_validator("display_name")
    @classmethod
    def validate_display_name(cls, v: str | None) -> str | None:
        return _normalize_display_name(v) if v is not None else None


class UserSettingsResponse(CamelModel):
    timezone: str
    week_starts_on: int = Field(serialization_alias="weekStartsOn")
    default_focus_minutes: int = Field(serialization_alias="defaultFocusMinutes")


class UserResponse(CamelModel):
    id: UUID
    email: str
    display_name: str = Field(serialization_alias="displayName")
    locale: str = "zh-CN"
    settings: UserSettingsResponse

    @classmethod
    def from_model(cls, user: AppUser) -> UserResponse:
        return cls(
            id=user.id,
            email=user.email,
            display_name=user.display_name,
            locale="zh-CN",
            settings=UserSettingsResponse(
                timezone=user.timezone,
                week_starts_on=user.week_starts_on,
                default_focus_minutes=user.default_focus_minutes,
            ),
        )


class AccountResponse(CamelModel):
    """契约 Account：当前会话绑定的账号（仅 id / email / displayName）。"""

    id: UUID
    email: str
    display_name: str = Field(serialization_alias="displayName")

    @classmethod
    def from_model(cls, user: AppUser) -> AccountResponse:
        return cls(id=user.id, email=user.email, display_name=user.display_name)


class AuthTokensResponse(CamelModel):
    access_token: str = Field(serialization_alias="accessToken")
    refresh_token: str = Field(serialization_alias="refreshToken")
    expires_in: int = Field(serialization_alias="expiresIn")
    user: AccountResponse
