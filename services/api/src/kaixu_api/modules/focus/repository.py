"""番茄钟会话查询与行锁。"""

from __future__ import annotations

from datetime import datetime
from uuid import UUID

from sqlalchemy import or_, select
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.dialects.sqlite import insert as sqlite_insert
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.modules.focus.models import FocusSession
from kaixu_api.modules.focus.schemas import FocusStart


class FocusRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def get_owned(
        self, user_id: UUID, session_id: UUID, *, for_update: bool = False
    ) -> FocusSession | None:
        stmt = select(FocusSession).where(
            FocusSession.user_id == user_id, FocusSession.id == session_id
        )
        if for_update:
            stmt = stmt.with_for_update()
        return await self._session.scalar(stmt)

    async def get_by_client_id(self, client_id: UUID) -> FocusSession | None:
        return await self._session.scalar(
            select(FocusSession).where(FocusSession.client_session_id == client_id)
        )

    async def try_start(
        self, user_id: UUID, fields: FocusStart, now: datetime
    ) -> FocusSession | None:
        # 依靠客户端会话 ID 和账号运行会话的唯一约束仲裁并发开始请求。
        insert = sqlite_insert if self._session.get_bind().dialect.name == "sqlite" else pg_insert
        stmt = (
            insert(FocusSession)
            .values(
                client_session_id=fields.client_session_id,
                user_id=user_id,
                task_id=fields.task_id,
                work_session_id=fields.work_session_id,
                target_minutes=fields.target_minutes,
                started_at=now,
                active_since=now,
                segments=[],
                created_at=now,
                updated_at=now,
            )
            .on_conflict_do_nothing()
            .returning(FocusSession)
        )
        return await self._session.scalar(stmt)

    async def list_overlapping(
        self, user_id: UUID, starts_at: datetime, ends_at: datetime
    ) -> list[FocusSession]:
        stmt = select(FocusSession).where(
            FocusSession.user_id == user_id,
            FocusSession.started_at < ends_at,
            or_(FocusSession.ended_at.is_(None), FocusSession.ended_at > starts_at),
        )
        return list(await self._session.scalars(stmt))
