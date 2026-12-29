"""任务与本人私有状态仓储层（只做查询与暂存，不 commit）。"""

from __future__ import annotations

from datetime import datetime
from uuid import UUID

from sqlalchemy import and_, func, or_, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.modules.scheduling.models import WorkSession
from kaixu_api.modules.tasks.models import Task, TaskUserState
from kaixu_api.modules.workspaces.models import Workspace
from kaixu_api.modules.workspaces.repository import readable_by


class TaskRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def get(self, task_id: UUID, *, for_update: bool = False) -> Task | None:
        stmt = select(Task).where(Task.id == task_id)
        if for_update:
            stmt = stmt.with_for_update().execution_options(populate_existing=True)
        result = await self._session.execute(stmt)
        return result.scalar_one_or_none()

    async def list_readable(
        self,
        *,
        user_id: UUID,
        workspace_id: UUID | None,
        status: str | None,
        assignee_id: UUID | None = None,
        q: str | None = None,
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
        if assignee_id is not None:
            stmt = stmt.where(Task.assignee_user_id == assignee_id)
        if q:
            stmt = stmt.where(func.lower(Task.title).contains(q.lower(), autoescape=True))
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

    # ------------------------------------------------------------------ 关联工作时段

    async def list_actor_active_sessions_for_task(
        self,
        task_id: UUID,
        user_id: UUID,
        *,
        for_update: bool = False,
    ) -> list[WorkSession]:
        """读取操作者本人关联到该任务且未取消的工作时段。"""
        stmt = select(WorkSession).where(
            WorkSession.task_id == task_id,
            WorkSession.owner_user_id == user_id,
            WorkSession.deleted_at.is_(None),
            WorkSession.completed_at.is_(None),
            WorkSession.cancelled_at.is_(None),
        )
        if for_update:
            stmt = stmt.with_for_update().execution_options(populate_existing=True)
        result = await self._session.execute(stmt)
        return list(result.scalars())

    async def detach_all_sessions_for_task(
        self,
        task_id: UUID,
        *,
        now: datetime,
    ) -> set[UUID]:
        """任务软删时将所有成员关联到该任务的工作时段脱链，返回受影响的 owner_user_id 集合。"""
        affected_rows = await self._session.execute(
            select(WorkSession.owner_user_id).where(WorkSession.task_id == task_id).distinct()
        )
        affected_users = set(affected_rows.scalars())
        if affected_users:
            await self._session.execute(
                update(WorkSession)
                .where(WorkSession.task_id == task_id)
                .values(
                    task_id=None,
                    stage_ids=[],
                    detached_at=now,
                    version=WorkSession.version + 1,
                    updated_at=now,
                )
            )
        owners = await self._session.scalars(
            select(TaskUserState.user_id).where(TaskUserState.task_id == task_id)
        )
        return affected_users.union(owners)

    # ------------------------------------------------------------------ 本人任务状态

    async def get_user_state(
        self,
        task_id: UUID,
        user_id: UUID,
        *,
        for_update: bool = False,
    ) -> TaskUserState | None:
        stmt = select(TaskUserState).where(
            TaskUserState.task_id == task_id,
            TaskUserState.user_id == user_id,
        )
        if for_update:
            stmt = stmt.with_for_update().execution_options(populate_existing=True)
        result = await self._session.execute(stmt)
        return result.scalar_one_or_none()

    async def add_user_state(self, state: TaskUserState) -> TaskUserState:
        self._session.add(state)
        await self._session.flush()
        return state

    async def list_user_states_snapshot(
        self,
        *,
        user_id: UUID,
        after_task_id: UUID | None,
        limit: int,
    ) -> list[TaskUserState]:
        """按 task_id ASC 稳定分页，供 me 范围快照拉取本人剩余估时。"""
        stmt = (
            select(TaskUserState)
            .join(Task, Task.id == TaskUserState.task_id)
            .where(
                TaskUserState.user_id == user_id,
                Task.deleted_at.is_(None),
                or_(
                    and_(Task.workspace_id.is_(None), Task.created_by == user_id),
                    Task.workspace_id.in_(select(Workspace.id).where(readable_by(user_id))),
                ),
            )
        )
        if after_task_id is not None:
            stmt = stmt.where(TaskUserState.task_id > after_task_id)
        stmt = stmt.order_by(TaskUserState.task_id.asc()).limit(limit)
        result = await self._session.execute(stmt)
        return list(result.scalars())
