"""任务存储访问（只做查询与暂存，不 commit；事务由应用服务/命令执行器管理）。"""

from __future__ import annotations

from datetime import datetime
from uuid import UUID

from sqlalchemy import and_, or_, select
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.modules.tasks.models import Task
from kaixu_api.modules.workspaces.models import Workspace
from kaixu_api.modules.workspaces.repository import readable_by


class TaskRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def get(self, task_id: UUID) -> Task | None:
        result = await self._session.execute(select(Task).where(Task.id == task_id))
        return result.scalar_one_or_none()

    async def list_readable(
        self,
        *,
        user_id: UUID,
        workspace_id: UUID | None,
        status: str | None,
        after: tuple[datetime, UUID] | None,
        limit: int,
    ) -> list[Task]:
        """按 updatedAt DESC, id DESC 稳定排序的键集分页。"""
        stmt = select(Task).where(Task.deleted_at.is_(None))
        readable_ws_ids = select(Workspace.id).where(readable_by(user_id))
        if workspace_id is not None:
            # Recheck within the data query if removal raced the initial scope check.
            stmt = stmt.where(
                Task.workspace_id == workspace_id, Task.workspace_id.in_(readable_ws_ids)
            )
        else:
            stmt = stmt.where(
                or_(
                    and_(Task.workspace_id.is_(None), Task.created_by == user_id),
                    Task.workspace_id.in_(readable_ws_ids),
                )
            )

        if status is not None:
            stmt = stmt.where(Task.status == status)
        if after is not None:
            updated_at, last_id = after
            stmt = stmt.where(
                or_(
                    Task.updated_at < updated_at,
                    and_(Task.updated_at == updated_at, Task.id < last_id),
                )
            )

        stmt = stmt.order_by(Task.updated_at.desc(), Task.id.desc()).limit(limit)
        result = await self._session.execute(stmt)
        return list(result.scalars())

    async def list_scope_snapshot(
        self,
        *,
        user_id: UUID,
        workspace_id: UUID | None,
        after_id: UUID | None,
        limit: int,
    ) -> list[Task]:
        """按 id ASC 稳定分页，供 /sync/pull 在同一 revision 下拉取完整范围快照。"""
        stmt = select(Task).where(Task.deleted_at.is_(None))
        if workspace_id is None:
            stmt = stmt.where(Task.workspace_id.is_(None), Task.created_by == user_id)
        else:
            stmt = stmt.where(Task.workspace_id == workspace_id)
        if after_id is not None:
            stmt = stmt.where(Task.id > after_id)
        stmt = stmt.order_by(Task.id.asc()).limit(limit)
        result = await self._session.execute(stmt)
        return list(result.scalars())

    async def add(self, task: Task) -> Task:
        self._session.add(task)
        await self._session.flush()
        return task
