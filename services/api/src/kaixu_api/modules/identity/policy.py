"""身份与会话授权策略判定（纯校验，不写库）。"""

from __future__ import annotations

from datetime import UTC, datetime

from kaixu_api.core.errors import AppError
from kaixu_api.modules.identity.models import AppUser, RefreshSession


def as_utc(dt: datetime) -> datetime:
    return dt.replace(tzinfo=UTC) if dt.tzinfo is None else dt.astimezone(UTC)


def ensure_active_user(user: AppUser | None) -> AppUser:
    if user is None or user.status != "ACTIVE":
        raise AppError(
            status_code=401,
            code="UNAUTHENTICATED",
            title="Unauthenticated",
            detail="账号不存在或当前状态不可用，请重新登录。",
        )
    return user


def ensure_active_session(session: RefreshSession | None, *, now: datetime) -> RefreshSession:
    if session is None or session.revoked_at is not None or as_utc(session.expires_at) <= now:
        raise AppError(
            status_code=401,
            code="UNAUTHENTICATED",
            title="Unauthenticated",
            detail="会话已失效或已退出，请重新登录。",
        )
    return session
