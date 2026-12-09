"""身份认证 FastAPI 依赖：从 Bearer JWT 与实时数据库会话解析已认证操作者上下文。"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import UTC, datetime
from typing import Annotated
from uuid import UUID

from fastapi import Depends, Header, Request
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.database import get_db_session
from kaixu_api.core.errors import AppError
from kaixu_api.core.security import JwtService, TokenVerificationError
from kaixu_api.modules.identity.policy import ensure_active_session, ensure_active_user
from kaixu_api.modules.identity.repository import IdentityRepository


@dataclass(frozen=True, slots=True)
class ActorContext:
    user_id: UUID
    session_id: UUID
    device_id: str | None
    jti: UUID


def _extract_bearer_token(authorization: str | None) -> str:
    if not authorization:
        raise AppError(
            status_code=401,
            code="UNAUTHENTICATED",
            title="Unauthenticated",
            detail="缺少认证凭据，请先登录。",
        )
    scheme, _, token = authorization.partition(" ")
    if scheme.lower() != "bearer" or not token.strip():
        raise AppError(
            status_code=401,
            code="UNAUTHENTICATED",
            title="Unauthenticated",
            detail="认证头格式无效，需使用 Bearer 令牌。",
        )
    return token.strip()


async def get_current_actor(
    request: Request,
    db_session: Annotated[AsyncSession, Depends(get_db_session)],
    authorization: Annotated[str | None, Header(alias="Authorization")] = None,
) -> ActorContext:
    """校验访问令牌并实时核对数据库会话状态，保证退出/撤销后凭据立即失效。"""
    raw_token = _extract_bearer_token(authorization)
    jwt_service: JwtService = request.app.state.jwt
    try:
        claims = jwt_service.verify_access_token(raw_token)
    except TokenVerificationError as exc:
        raise AppError(
            status_code=401,
            code="UNAUTHENTICATED",
            title="Unauthenticated",
            detail=str(exc),
        ) from exc

    repo = IdentityRepository(db_session)
    now = datetime.now(UTC)
    session_row = ensure_active_session(await repo.find_session_by_id(claims.session_id), now=now)
    if session_row.user_id != claims.user_id:
        raise AppError(
            status_code=401,
            code="UNAUTHENTICATED",
            title="Unauthenticated",
            detail="会话归属不匹配，请重新登录。",
        )
    ensure_active_user(await repo.find_user_by_id(claims.user_id))

    return ActorContext(
        user_id=claims.user_id,
        session_id=claims.session_id,
        device_id=claims.device_id,
        jti=claims.jti,
    )
