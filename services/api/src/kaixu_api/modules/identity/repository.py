"""身份与会话数据访问层：只操作当前 AsyncSession，严禁在仓储方法内自行 commit。"""

from __future__ import annotations

from datetime import datetime
from uuid import UUID

from sqlalchemy import func, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.modules.identity.models import AppUser, RefreshSession


class IdentityRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def find_user_by_id(self, user_id: UUID) -> AppUser | None:
        result = await self._session.execute(select(AppUser).where(AppUser.id == user_id))
        return result.scalar_one_or_none()

    async def find_user_by_email(self, normalized_email: str) -> AppUser | None:
        result = await self._session.execute(
            select(AppUser).where(func.lower(AppUser.email) == normalized_email)
        )
        return result.scalar_one_or_none()

    async def add_user(self, user: AppUser) -> AppUser:
        self._session.add(user)
        await self._session.flush()
        return user

    async def find_session_by_id(self, session_id: UUID) -> RefreshSession | None:
        result = await self._session.execute(
            select(RefreshSession).where(RefreshSession.id == session_id)
        )
        return result.scalar_one_or_none()

    async def find_session_by_token_hash(
        self, token_hash: bytes, *, for_update: bool = False
    ) -> RefreshSession | None:
        query = select(RefreshSession).where(RefreshSession.token_hash == token_hash)
        if for_update:
            query = query.with_for_update()
        result = await self._session.execute(query)
        return result.scalar_one_or_none()

    async def add_refresh_session(self, refresh_session: RefreshSession) -> RefreshSession:
        self._session.add(refresh_session)
        await self._session.flush()
        return refresh_session

    async def revoke_session(self, session_id: UUID, *, revoked_at: datetime) -> None:
        await self._session.execute(
            update(RefreshSession)
            .where(RefreshSession.id == session_id, RefreshSession.revoked_at.is_(None))
            .values(revoked_at=revoked_at)
        )

    async def revoke_token_family(self, family_id: UUID, *, revoked_at: datetime) -> None:
        await self._session.execute(
            update(RefreshSession)
            .where(RefreshSession.family_id == family_id, RefreshSession.revoked_at.is_(None))
            .values(revoked_at=revoked_at)
        )
