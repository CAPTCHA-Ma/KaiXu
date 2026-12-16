"""资料与任务引用仓储层（只负责查询与暂存，不自行 commit）。"""

from __future__ import annotations

from collections import defaultdict
from datetime import datetime
from uuid import UUID

from sqlalchemy import and_, delete, func, or_, select
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.modules.resources.models import Resource, ResourceTaskLink
from kaixu_api.modules.tasks.models import Task


class ResourceRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def get(self, resource_id: UUID, *, for_update: bool = False) -> Resource | None:
        stmt = select(Resource).where(Resource.id == resource_id)
        if for_update:
            stmt = stmt.with_for_update().execution_options(populate_existing=True)
        result = await self._session.execute(stmt)
        return result.scalar_one_or_none()

    async def add(self, resource: Resource) -> Resource:
        self._session.add(resource)
        await self._session.flush()
        return resource

    async def list_by_workspace(
        self,
        *,
        workspace_id: UUID,
        q: str | None,
        after: tuple[datetime, UUID] | None,
        limit: int,
    ) -> list[Resource]:
        stmt = select(Resource).where(
            Resource.workspace_id == workspace_id,
            Resource.deleted_at.is_(None),
        )
        if q:
            stmt = stmt.where(func.lower(Resource.name).contains(q.lower(), autoescape=True))
        if after is not None:
            updated_at, last_id = after
            stmt = stmt.where(
                or_(
                    Resource.updated_at < updated_at,
                    and_(Resource.updated_at == updated_at, Resource.id < last_id),
                )
            )
        stmt = stmt.order_by(Resource.updated_at.desc(), Resource.id.desc()).limit(limit)
        result = await self._session.execute(stmt)
        return list(result.scalars())

    async def list_scope_snapshot(
        self,
        *,
        workspace_id: UUID,
        after_id: UUID | None,
        limit: int,
    ) -> list[Resource]:
        stmt = select(Resource).where(
            Resource.workspace_id == workspace_id,
            Resource.deleted_at.is_(None),
        )
        if after_id is not None:
            stmt = stmt.where(Resource.id > after_id)
        stmt = stmt.order_by(Resource.id.asc()).limit(limit)
        result = await self._session.execute(stmt)
        return list(result.scalars())

    async def get_linked_task_ids_map(self, resource_ids: set[UUID]) -> dict[UUID, list[UUID]]:
        """批量查询资料当前关联的未删除任务 ID 列表（按 task_id 升序稳定排序）。"""
        if not resource_ids:
            return {}
        stmt = (
            select(ResourceTaskLink.resource_id, ResourceTaskLink.task_id)
            .join(Task, Task.id == ResourceTaskLink.task_id)
            .join(Resource, Resource.id == ResourceTaskLink.resource_id)
            .where(
                ResourceTaskLink.resource_id.in_(resource_ids),
                # 资料与任务共享工作区读权限。隔离旧库中可能存在的越界引用。
                Task.workspace_id == Resource.workspace_id,
                Task.deleted_at.is_(None),
            )
            .order_by(ResourceTaskLink.task_id.asc())
        )
        result = await self._session.execute(stmt)
        grouped: dict[UUID, list[UUID]] = defaultdict(list)
        for resource_id, task_id in result.all():
            grouped[resource_id].append(task_id)
        return dict(grouped)

    async def has_live_links(self, resource_id: UUID) -> bool:
        # 即使异常引用指向不可见任务也要阻止删除，但不能返回该任务 ID。
        linked = (
            select(ResourceTaskLink.task_id)
            .join(Task, Task.id == ResourceTaskLink.task_id)
            .where(ResourceTaskLink.resource_id == resource_id, Task.deleted_at.is_(None))
        )
        return bool(await self._session.scalar(select(linked.exists())))

    async def get_link(self, resource_id: UUID, task_id: UUID) -> ResourceTaskLink | None:
        stmt = select(ResourceTaskLink).where(
            ResourceTaskLink.resource_id == resource_id,
            ResourceTaskLink.task_id == task_id,
        )
        result = await self._session.execute(stmt)
        return result.scalar_one_or_none()

    async def add_link(self, link: ResourceTaskLink) -> ResourceTaskLink:
        self._session.add(link)
        await self._session.flush()
        return link

    async def delete_link(self, resource_id: UUID, task_id: UUID) -> bool:
        result = await self._session.execute(
            delete(ResourceTaskLink).where(
                ResourceTaskLink.resource_id == resource_id,
                ResourceTaskLink.task_id == task_id,
            )
        )
        return bool(result.rowcount)

    async def delete_all_links_for_resource(self, resource_id: UUID) -> int:
        result = await self._session.execute(
            delete(ResourceTaskLink).where(ResourceTaskLink.resource_id == resource_id)
        )
        return int(result.rowcount or 0)

    async def delete_links_for_task(self, task_id: UUID) -> None:
        await self._session.execute(
            delete(ResourceTaskLink).where(ResourceTaskLink.task_id == task_id)
        )
