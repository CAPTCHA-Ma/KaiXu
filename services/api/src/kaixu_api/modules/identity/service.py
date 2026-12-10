"""身份与会话应用服务：统一管理事务边界、令牌旋转、重放撤销与资料更新。"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from uuid import UUID

from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.config import Settings
from kaixu_api.core.errors import AppError
from kaixu_api.core.ids import generate_uuid7
from kaixu_api.core.security import (
    JwtService,
    PasswordService,
    generate_opaque_token,
    hash_token_bytes,
)
from kaixu_api.modules.identity.models import AppUser, RefreshSession
from kaixu_api.modules.identity.policy import as_utc, ensure_active_user
from kaixu_api.modules.identity.repository import IdentityRepository
from kaixu_api.modules.identity.schemas import (
    AuthTokensResponse,
    LoginRequest,
    RegisterRequest,
    UpdateMeRequest,
    UserResponse,
)


@dataclass(frozen=True, slots=True)
class ClientMeta:
    device_id: str | None = None  # 设备 ID（区分哪台电脑/手机）
    ip: str | None = None         # 客户端源 IP
    user_agent: str = ""          # 客户端名称与版本（来自 User-Agent 头）


class IdentityService:
    def __init__(
        self,
        *,
        db_session: AsyncSession,
        settings: Settings,
        password_service: PasswordService,
        jwt_service: JwtService,
    ) -> None:
        self._db = db_session
        self._repo = IdentityRepository(db_session)
        self._settings = settings
        self._passwords = password_service
        self._jwt = jwt_service

    async def register(self, req: RegisterRequest, meta: ClientMeta) -> AuthTokensResponse:
        existing = await self._repo.find_user_by_email(req.email) 
        if existing is not None:
            raise AppError(
                status_code=409,
                code="EMAIL_ALREADY_REGISTERED",
                title="Email already registered",
                detail="该邮箱已注册，请直接登录或更换邮箱。",
            )

        now = datetime.now(UTC)
        #初始化用户信息
        user = AppUser(
            id=generate_uuid7(),
            email=req.email,
            password_hash=self._passwords.hash_password(req.password),
            display_name=req.display_name,
            status="ACTIVE",
            timezone=self._settings.tz,
            created_at=now,
            updated_at=now,
            last_login_at=now,
        )
        try:
            await self._repo.add_user(user)
            tokens = await self._issue_session_tokens(user=user, meta=meta, now=now)
            await self._db.commit()
            return tokens
        except IntegrityError as exc:
            await self._db.rollback()
            raise AppError(
                status_code=409,
                code="EMAIL_ALREADY_REGISTERED",
                title="Email already registered",
                detail="该邮箱已注册，请直接登录或更换邮箱。",
            ) from exc

    async def login(self, req: LoginRequest, meta: ClientMeta) -> AuthTokensResponse:
        user = await self._repo.find_user_by_email(req.email)
        invalid_exc = AppError(
            status_code=401,
            code="INVALID_CREDENTIALS",
            title="Invalid credentials",
            detail="邮箱或密码不正确。",
        )
        if user is None or user.status != "ACTIVE":
            raise invalid_exc
        if not self._passwords.verify_password(user.password_hash, req.password):
            raise invalid_exc

        now = datetime.now(UTC)
        if self._passwords.needs_rehash(user.password_hash):
            user.password_hash = self._passwords.hash_password(req.password)
        user.last_login_at = now
        user.updated_at = now

        tokens = await self._issue_session_tokens(user=user, meta=meta, now=now)
        await self._db.commit()
        return tokens

    async def refresh(self, raw_refresh_token: str, meta: ClientMeta) -> AuthTokensResponse:
        now = datetime.now(UTC)
        token_hash = hash_token_bytes(raw_refresh_token)
        existing = await self._repo.find_session_by_token_hash(token_hash)

        if existing is None:
            raise AppError(
                status_code=401,
                code="UNAUTHENTICATED",
                title="Unauthenticated",
                detail="刷新令牌无效，请重新登录。",
            )

        # 重放检测：已撤销或已旋转过的刷新令牌再次出现，立即撤销整个 token family
        if existing.revoked_at is not None:
            await self._repo.revoke_token_family(existing.family_id, revoked_at=now)
            await self._db.commit()
            raise AppError(
                status_code=401,
                code="UNAUTHENTICATED",
                title="Unauthenticated",
                detail="检测到刷新令牌重复使用，相关会话已全部撤销，请重新登录。",
            )

        if as_utc(existing.expires_at) <= now:
            await self._repo.revoke_session(existing.id, revoked_at=now)
            await self._db.commit()
            raise AppError(
                status_code=401,
                code="UNAUTHENTICATED",
                title="Unauthenticated",
                detail="刷新令牌已过期，请重新登录。",
            )

        user = ensure_active_user(await self._repo.find_user_by_id(existing.user_id))

        # 原子旋转：旧会话标记已撤销，签发同 family 新会话
        existing.revoked_at = now
        existing.last_used_at = now
        effective_meta = ClientMeta(
            device_id=meta.device_id or existing.device_id,
            ip=meta.ip or existing.ip,
            user_agent=meta.user_agent or existing.user_agent,
        )
        tokens = await self._issue_session_tokens(
            user=user,
            meta=effective_meta,
            now=now,
            family_id=existing.family_id,
            rotated_from=existing.id,
        )
        await self._db.commit()
        return tokens

    async def logout(
        self,
        *,
        session_id: UUID | None,
        raw_refresh_token: str | None,
    ) -> None:
        """幂等退出：撤销当前会话（按 Bearer sid 与可选 body refreshToken）。"""
        now = datetime.now(UTC)
        if session_id is not None:
            await self._repo.revoke_session(session_id, revoked_at=now)

        if raw_refresh_token:
            target = await self._repo.find_session_by_token_hash(
                hash_token_bytes(raw_refresh_token)
            )
            if target is not None:
                await self._repo.revoke_session(target.id, revoked_at=now)

        await self._db.commit()

    async def get_me(self, user_id: UUID) -> UserResponse:
        user = ensure_active_user(await self._repo.find_user_by_id(user_id))
        return UserResponse.from_model(user)

    async def update_me(self, user_id: UUID, req: UpdateMeRequest) -> UserResponse:
        user = ensure_active_user(await self._repo.find_user_by_id(user_id))
        if req.display_name is not None:
            user.display_name = req.display_name
        if req.week_starts_on is not None:
            user.week_starts_on = req.week_starts_on
        if req.default_focus_minutes is not None:
            user.default_focus_minutes = req.default_focus_minutes
        user.updated_at = datetime.now(UTC)
        await self._db.commit()
        return UserResponse.from_model(user)

    async def _issue_session_tokens(
        self,
        *,
        user: AppUser,
        meta: ClientMeta,
        now: datetime,
        family_id: UUID | None = None,
        rotated_from: UUID | None = None,
    ) -> AuthTokensResponse:
        raw_refresh = generate_opaque_token(32)
        session_id = generate_uuid7()
        refresh_session = RefreshSession(
            id=session_id,
            family_id=family_id or session_id,
            user_id=user.id,
            device_id=meta.device_id,
            token_hash=hash_token_bytes(raw_refresh),
            issued_at=now,
            expires_at=now + timedelta(days=self._settings.refresh_token_ttl_days),
            rotated_from=rotated_from,
            last_used_at=now,
            ip=meta.ip,
            user_agent=meta.user_agent[:256],
        )
        await self._repo.add_refresh_session(refresh_session)

        access_token, _ = self._jwt.issue_access_token(
            user_id=user.id,
            session_id=session_id,
            device_id=meta.device_id,
            now=now,
        )
        return AuthTokensResponse(
            access_token=access_token,
            refresh_token=raw_refresh,
            expires_in=self._jwt.ttl_seconds,
            user=UserResponse.from_model(user),
        )
