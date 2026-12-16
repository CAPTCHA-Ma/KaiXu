"""固定事件与本人工作时段仓储层（只做查询与暂存，不自行 commit）。"""

from __future__ import annotations

from datetime import date, datetime
from uuid import UUID

from sqlalchemy import and_, or_, select
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.modules.scheduling.models import FixedEvent, WorkSession
from kaixu_api.modules.tasks.models import Task
from kaixu_api.modules.workspaces.models import Workspace
from kaixu_api.modules.workspaces.repository import readable_by


class SchedulingRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    # ------------------------------------------------------------------ FixedEvent

    async def get_event(self, event_id: UUID, *, for_update: bool = False) -> FixedEvent | None:
        stmt = select(FixedEvent).where(FixedEvent.id == event_id)
        if for_update:
            stmt = stmt.with_for_update().execution_options(populate_existing=True)
        result = await self._session.execute(stmt)
        return result.scalar_one_or_none()

    async def add_event(self, event: FixedEvent) -> FixedEvent:
        self._session.add(event)
        await self._session.flush()
        return event

    async def has_exception(
        self, series_id: UUID, *, since: date | None = None, on: date | None = None
    ) -> bool:
        # 调用方已锁定父行。利用 (series_id, original_date) 索引只探测首条。
        stmt = select(FixedEvent.id).where(
            FixedEvent.series_id == series_id, FixedEvent.deleted_at.is_(None)
        )
        if since is not None:
            stmt = stmt.where(FixedEvent.original_date >= since)
        if on is not None:
            stmt = stmt.where(FixedEvent.original_date == on)
        return await self._session.scalar(stmt.limit(1)) is not None

    async def exceptions(
        self, series_ids: list[UUID], *, for_update: bool = False
    ) -> list[FixedEvent]:
        stmt = select(FixedEvent).where(
            FixedEvent.series_id.in_(series_ids), FixedEvent.deleted_at.is_(None)
        )
        if for_update:
            stmt = (
                stmt.order_by(FixedEvent.id)
                .with_for_update()
                .execution_options(populate_existing=True)
            )
        return list(await self._session.scalars(stmt))

    async def list_readable_events(
        self,
        *,
        user_id: UUID,
        workspace_id: UUID | None,
        window_from: datetime | None,
        window_to: datetime | None,
        after: tuple[datetime, UUID] | None,
        limit: int,
        include_recurring: bool,
    ) -> list[FixedEvent]:
        stmt = select(FixedEvent).where(FixedEvent.deleted_at.is_(None))
        if not include_recurring:
            stmt = stmt.where(FixedEvent.repeat_until.is_(None), FixedEvent.series_id.is_(None))
        if workspace_id is not None:
            stmt = stmt.where(FixedEvent.workspace_id == workspace_id)
        else:
            readable_ws_ids = select(Workspace.id).where(readable_by(user_id))
            stmt = stmt.where(
                or_(
                    and_(FixedEvent.workspace_id.is_(None), FixedEvent.owner_user_id == user_id),
                    FixedEvent.workspace_id.in_(readable_ws_ids),
                )
            )
        if window_from is not None:
            stmt = stmt.where(FixedEvent.ends_at > window_from)
        if window_to is not None:
            stmt = stmt.where(FixedEvent.starts_at < window_to)
        if after is not None:
            starts_at, last_id = after
            stmt = stmt.where(
                or_(
                    FixedEvent.starts_at > starts_at,
                    and_(FixedEvent.starts_at == starts_at, FixedEvent.id > last_id),
                )
            )
        stmt = stmt.order_by(FixedEvent.starts_at.asc(), FixedEvent.id.asc()).limit(limit)
        result = await self._session.execute(stmt)
        return list(result.scalars())

    async def list_events_scope_snapshot(
        self,
        *,
        user_id: UUID,
        workspace_id: UUID | None,
        after_id: UUID | None,
        limit: int,
        include_recurring: bool,
    ) -> list[FixedEvent]:
        """按 id ASC 稳定分页，供 /sync/pull 在同一 revision 下拉取范围快照。"""
        stmt = select(FixedEvent).where(FixedEvent.deleted_at.is_(None))
        if not include_recurring:
            # #72 读取器无法区分规则、改期和取消占位。先过滤，再分页。
            stmt = stmt.where(FixedEvent.repeat_until.is_(None), FixedEvent.series_id.is_(None))
        if workspace_id is None:
            stmt = stmt.where(
                FixedEvent.workspace_id.is_(None), FixedEvent.owner_user_id == user_id
            )
        else:
            stmt = stmt.where(FixedEvent.workspace_id == workspace_id)
        if after_id is not None:
            stmt = stmt.where(FixedEvent.id > after_id)
        stmt = stmt.order_by(FixedEvent.id.asc()).limit(limit)
        result = await self._session.execute(stmt)
        return list(result.scalars())

    async def list_overlapping_events(
        self,
        *,
        user_id: UUID,
        starts_at: datetime,
        ends_at: datetime,
    ) -> list[FixedEvent]:
        """查找用户可见且与半开区间 [starts_at, ends_at) 重叠的固定事件。"""
        readable_ws_ids = select(Workspace.id).where(readable_by(user_id))
        stmt = (
            select(FixedEvent)
            .where(
                FixedEvent.deleted_at.is_(None),
                or_(
                    and_(FixedEvent.workspace_id.is_(None), FixedEvent.owner_user_id == user_id),
                    FixedEvent.workspace_id.in_(readable_ws_ids),
                ),
                FixedEvent.is_cancelled.is_(False),
                FixedEvent.starts_at < ends_at,
                or_(FixedEvent.repeat_until.is_not(None), FixedEvent.ends_at > starts_at),
            )
            .order_by(FixedEvent.starts_at.asc(), FixedEvent.id.asc())
        )
        result = await self._session.execute(stmt)
        return list(result.scalars())

    # ------------------------------------------------------------------ WorkSession（仅本人）

    async def get_session(
        self,
        session_id: UUID,
        *,
        for_update: bool = False,
    ) -> WorkSession | None:
        stmt = select(WorkSession).where(WorkSession.id == session_id)
        if for_update:
            stmt = stmt.with_for_update().execution_options(populate_existing=True)
        result = await self._session.execute(stmt)
        return result.scalar_one_or_none()

    async def add_session(self, ws_session: WorkSession) -> WorkSession:
        self._session.add(ws_session)
        await self._session.flush()
        return ws_session

    async def list_own_sessions(
        self,
        *,
        user_id: UUID,
        task_id: UUID | None,
        window_from: datetime | None,
        window_to: datetime | None,
        include_cancelled: bool,
        after: tuple[datetime, UUID] | None,
        limit: int,
    ) -> list[WorkSession]:
        stmt = select(WorkSession).where(WorkSession.owner_user_id == user_id)
        stmt = stmt.where(WorkSession.deleted_at.is_(None))
        if not include_cancelled:
            stmt = stmt.where(WorkSession.cancelled_at.is_(None))
        if task_id is not None:
            stmt = stmt.where(WorkSession.task_id == task_id)
        if window_from is not None:
            stmt = stmt.where(WorkSession.ends_at > window_from)
        if window_to is not None:
            stmt = stmt.where(WorkSession.starts_at < window_to)
        if after is not None:
            starts_at, last_id = after
            stmt = stmt.where(
                or_(
                    WorkSession.starts_at > starts_at,
                    and_(WorkSession.starts_at == starts_at, WorkSession.id > last_id),
                )
            )
        stmt = stmt.order_by(WorkSession.starts_at.asc(), WorkSession.id.asc()).limit(limit)
        result = await self._session.execute(stmt)
        return list(result.scalars())

    async def list_own_sessions_snapshot(
        self,
        *,
        user_id: UUID,
        after_id: UUID | None,
        limit: int,
    ) -> list[WorkSession]:
        """按 id ASC 稳定分页，仅在 me 范围内返回本人工作时段（含已取消/已脱链记录）。"""
        stmt = select(WorkSession).where(WorkSession.owner_user_id == user_id)
        if after_id is not None:
            stmt = stmt.where(WorkSession.id > after_id)
        stmt = stmt.order_by(WorkSession.id.asc()).limit(limit)
        result = await self._session.execute(stmt)
        return list(result.scalars())

    async def list_overlapping_own_sessions(
        self,
        *,
        user_id: UUID,
        starts_at: datetime,
        ends_at: datetime,
        exclude_session_id: UUID | None = None,
    ) -> list[tuple[WorkSession, str | None]]:
        """查找本人未取消且与 [starts_at, ends_at) 重叠的工作时段及关联任务标题。"""
        stmt = (
            select(WorkSession, Task.title)
            .outerjoin(Task, Task.id == WorkSession.task_id)
            .where(
                WorkSession.owner_user_id == user_id,
                WorkSession.deleted_at.is_(None),
                WorkSession.cancelled_at.is_(None),
                WorkSession.starts_at < ends_at,
                WorkSession.ends_at > starts_at,
            )
            .order_by(WorkSession.starts_at.asc(), WorkSession.id.asc())
        )
        if exclude_session_id is not None:
            stmt = stmt.where(WorkSession.id != exclude_session_id)
        result = await self._session.execute(stmt)
        return [(row[0], row[1]) for row in result.all()]
