"""工作区存储访问（只做查询与暂存，不 commit；事务由应用服务/命令执行器管理）。"""

from __future__ import annotations

from datetime import datetime
from uuid import UUID

from sqlalchemy import and_, exists, func, or_, select, update
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.sql.elements import ColumnElement

from kaixu_api.modules.collaboration.models import WorkspaceMember
from kaixu_api.modules.workspaces import policy
from kaixu_api.modules.workspaces.models import Workspace


def readable_by(user_id: UUID) -> ColumnElement[bool]:
    """当前账号可读取的工作区条件：所有者，或共享项目的活跃成员。"""
    active_member = exists(
        select(1).where(
            WorkspaceMember.workspace_id == Workspace.id,
            WorkspaceMember.user_id == user_id,
            WorkspaceMember.status == "ACTIVE",
        )
    )
    return or_(
        Workspace.owner_user_id == user_id,
        and_(Workspace.kind == "PROJECT", Workspace.visibility == "SHARED", active_member),
    )


class WorkspaceRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def get(self, workspace_id: UUID, *, for_update: bool = False) -> Workspace | None:
        stmt = select(Workspace).where(Workspace.id == workspace_id)
        if for_update:
            if self._session.get_bind().dialect.name == "sqlite":
                # SQLite ignores FOR UPDATE. Acquire its writer lock before checking
                # membership/version, keeping updated_at and business data unchanged.
                await self._session.execute(
                    update(Workspace).where(Workspace.id == workspace_id)
                    .values(updated_at=Workspace.updated_at)
                    .execution_options(synchronize_session=False)
                )
            stmt = stmt.with_for_update().execution_options(populate_existing=True)
        result = await self._session.execute(stmt)
        return result.scalar_one_or_none()

    async def get_many(self, workspace_ids: set[UUID]) -> dict[UUID, Workspace]:
        if not workspace_ids:
            return {}
        result = await self._session.execute(
            select(Workspace).where(Workspace.id.in_(workspace_ids))
        )
        return {ws.id: ws for ws in result.scalars()}

    async def get_active_member_role(self, workspace_id: UUID, user_id: UUID) -> str | None:
        result = await self._session.execute(
            select(WorkspaceMember.role)
            .where(
                WorkspaceMember.workspace_id == workspace_id,
                WorkspaceMember.user_id == user_id,
                WorkspaceMember.status == "ACTIVE",
            )
            .limit(1)
        )
        return result.scalar_one_or_none()

    async def get_active_member_roles(
        self,
        workspace_ids: set[UUID],
        user_id: UUID,
    ) -> dict[UUID, str]:
        if not workspace_ids:
            return {}
        result = await self._session.execute(
            select(WorkspaceMember.workspace_id, WorkspaceMember.role).where(
                WorkspaceMember.workspace_id.in_(workspace_ids),
                WorkspaceMember.user_id == user_id,
                WorkspaceMember.status == "ACTIVE",
            )
        )
        return {row.workspace_id: row.role for row in result}

    async def has_revoked_membership(self, workspace_id: UUID, user_id: UUID) -> bool:
        """账号历史曾为该项目成员且当前已无权访问时返回 True。"""
        ws = await self.get(workspace_id)
        if ws is not None:
            role = await self.get_active_member_role(workspace_id, user_id)
            if policy.can_read(ws, user_id, role):
                return False
        result = await self._session.execute(
            select(WorkspaceMember.id)
            .where(
                WorkspaceMember.workspace_id == workspace_id,
                WorkspaceMember.user_id == user_id,
                WorkspaceMember.status.in_(("LEFT", "REMOVED")),
            )
            .limit(1)
        )
        return result.first() is not None

    async def list_revoked_workspace_ids(
        self,
        workspace_ids: set[UUID],
        user_id: UUID,
    ) -> set[UUID]:
        if not workspace_ids:
            return set()
        # 排除当前仍有权读取的
        readable_rows = await self._session.execute(
            select(Workspace.id).where(
                Workspace.id.in_(workspace_ids),
                readable_by(user_id),
            )
        )
        currently_readable = set(readable_rows.scalars())
        candidates = workspace_ids - currently_readable
        if not candidates:
            return set()
        revoked_rows = await self._session.execute(
            select(WorkspaceMember.workspace_id)
            .where(
                WorkspaceMember.workspace_id.in_(candidates),
                WorkspaceMember.user_id == user_id,
                WorkspaceMember.status.in_(("LEFT", "REMOVED")),
            )
            .distinct()
        )
        return set(revoked_rows.scalars())

    async def name_taken(
        self,
        *,
        owner_user_id: UUID,
        kind: str,
        name: str,
        exclude_id: UUID | None = None,
    ) -> bool:
        """同一所有者、同一类型、去首尾空白后区分大小写比较；归档工作区仍占用名称。"""
        stmt = select(Workspace.id).where(
            Workspace.owner_user_id == owner_user_id,
            Workspace.kind == kind,
            Workspace.name == name,
        )
        if exclude_id is not None:
            stmt = stmt.where(Workspace.id != exclude_id)
        result = await self._session.execute(stmt.limit(1))
        return result.first() is not None

    async def list_readable(
        self,
        *,
        user_id: UUID,
        kind: str | None,
        status: str,
        q: str | None,
        after: tuple[datetime, UUID] | None,
        limit: int,
    ) -> list[Workspace]:
        """按 updatedAt DESC, id DESC 稳定排序的键集分页。"""
        stmt = select(Workspace).where(readable_by(user_id), Workspace.status == status)
        if kind is not None:
            stmt = stmt.where(Workspace.kind == kind)
        if q:
            stmt = stmt.where(func.lower(Workspace.name).contains(q.lower(), autoescape=True))
        if after is not None:
            updated_at, last_id = after
            stmt = stmt.where(
                or_(
                    Workspace.updated_at < updated_at,
                    and_(Workspace.updated_at == updated_at, Workspace.id < last_id),
                )
            )
        stmt = stmt.order_by(Workspace.updated_at.desc(), Workspace.id.desc()).limit(limit)
        result = await self._session.execute(stmt)
        return list(result.scalars())

    async def list_readable_ids(self, user_id: UUID) -> list[UUID]:
        result = await self._session.execute(
            select(Workspace.id).where(readable_by(user_id)).order_by(Workspace.id)
        )
        return list(result.scalars())

    async def list_linked_project_ids(self, course_id: UUID) -> list[UUID]:
        result = await self._session.execute(
            select(Workspace.id).where(Workspace.linked_course_id == course_id)
        )
        return list(result.scalars())

    async def add(self, ws: Workspace) -> Workspace:
        self._session.add(ws)
        await self._session.flush()
        return ws
