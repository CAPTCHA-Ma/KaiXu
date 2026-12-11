"""操作回执存储访问（operation_log）。"""

from __future__ import annotations

from uuid import UUID

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.modules.sync.models import OperationLog


class OperationLogRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def get(self, user_id: UUID, operation_id: UUID) -> OperationLog | None:
        result = await self._session.execute(
            select(OperationLog).where(
                OperationLog.user_id == user_id,
                OperationLog.id == operation_id,
            )
        )
        return result.scalar_one_or_none()

    async def add(self, entry: OperationLog) -> OperationLog:
        self._session.add(entry)
        await self._session.flush()
        return entry
