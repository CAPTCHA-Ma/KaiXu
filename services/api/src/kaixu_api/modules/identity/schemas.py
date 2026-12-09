"""身份与会话请求/响应 DTO（字段名与 docs/03-design/system-design/openapi.yaml 对齐）。"""

from __future__ import annotations

import re
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator

from kaixu_api.modules.identity.models import AppUser

_EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")


def _normalize_email(value: str) -> str:
    cleaned = value.strip().lower()
    if len(cleaned) > 320 or not _EMAIL_RE.match(cleaned):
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


class DeviceInput(CamelModel):
    device_id: str | None = Field(default=None, alias="deviceId", max_length=128)
    platform: Literal["WINDOWS", "MACOS", "ANDROID"] | None = None
    name: str | None = Field(default=None, max_length=120)
    app_version: str | None = Field(default=None, alias="appVersion", max_length=40)


class RegisterRequest(CamelModel):
    email: str
    password: str = Field(min_length=8, max_length=128)
    display_name: str = Field(alias="displayName", min_length=1, max_length=80)
    device: DeviceInput | None = None

    @field_validator("email")
    @classmethod
    def validate_email(cls, v: str) -> str:
        return _normalize_email(v)

    @field_validator("display_name")
    @classmethod
    def validate_display_name(cls, v: str) -> str:
        return _normalize_display_name(v)


class LoginRequest(CamelModel):
    email: str
    password: str = Field(min_length=1, max_length=128)
    device: DeviceInput | None = None

    @field_validator("email")
    @classmethod
    def validate_email(cls, v: str) -> str:
        return _normalize_email(v)


class RefreshRequest(CamelModel):
    refresh_token: str = Field(alias="refreshToken", min_length=16, max_length=256)


class LogoutRequest(CamelModel):
    refresh_token: str | None = Field(default=None, alias="refreshToken", max_length=256)


class UpdateMeRequest(CamelModel):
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


class AuthTokensResponse(CamelModel):
    access_token: str = Field(serialization_alias="accessToken")
    refresh_token: str = Field(serialization_alias="refreshToken")
    expires_in: int = Field(serialization_alias="expiresIn")
    user: UserResponse
