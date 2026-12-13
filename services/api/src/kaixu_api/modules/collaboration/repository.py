"""项目协作仓储层（只负责查询与暂存，不自行 commit）。"""

from __future__ import annotations

from datetime import datetime
from uuid import UUID

from sqlalchemy import case, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.modules.collaboration.models import (
    OwnershipTransfer,
    ProjectInvitation,
    WorkspaceMember,
)
from kaixu_api.modules.identity.models import AppUser
from kaixu_api.modules.scheduling.models import WorkSession
from kaixu_api.modules.tasks.models import Task


class CollaborationRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    # ------------------------------------------------------------------ 成员

    async def get_active_member(
        self,
        workspace_id: UUID,
        user_id: UUID,
        *,
        for_update: bool = False,
    ) -> WorkspaceMember | None:
        stmt = select(WorkspaceMember).where(
            WorkspaceMember.workspace_id == workspace_id,
            WorkspaceMember.user_id == user_id,
            WorkspaceMember.status == "ACTIVE",
        )
        if for_update:
            stmt = stmt.with_for_update().execution_options(populate_existing=True)
        result = await self._session.execute(stmt)
        return result.scalar_one_or_none()

    async def list_active_members(
        self,
        workspace_id: UUID,
    ) -> list[tuple[WorkspaceMember, AppUser]]:
        role_rank = case((WorkspaceMember.role == "OWNER", 0), else_=1)
        stmt = (
            select(WorkspaceMember, AppUser)
            .join(AppUser, AppUser.id == WorkspaceMember.user_id)
            .where(
                WorkspaceMember.workspace_id == workspace_id,
                WorkspaceMember.status == "ACTIVE",
            )
            .order_by(role_rank.asc(), WorkspaceMember.joined_at.asc(), WorkspaceMember.id.asc())
        )
        result = await self._session.execute(stmt)
        return [(row[0], row[1]) for row in result.all()]

    async def add_member(self, member: WorkspaceMember) -> WorkspaceMember:
        self._session.add(member)
        await self._session.flush()
        return member

    async def get_user(self, user_id: UUID) -> AppUser | None:
        result = await self._session.execute(select(AppUser).where(AppUser.id == user_id))
        return result.scalar_one_or_none()

    async def get_users_map(self, user_ids: set[UUID]) -> dict[UUID, AppUser]:
        if not user_ids:
            return {}
        result = await self._session.execute(select(AppUser).where(AppUser.id.in_(user_ids)))
        return {user.id: user for user in result.scalars()}

    async def unassign_member_tasks(
        self,
        workspace_id: UUID,
        user_id: UUID,
        *,
        now: datetime,
    ) -> int:
        """移除或退出成员时，将其负责的未删除共享任务改为未分配（见 05-security-design.md）。"""
        stmt = (
            update(Task)
            .where(
                Task.workspace_id == workspace_id,
                Task.assignee_user_id == user_id,
                Task.deleted_at.is_(None),
            )
            .values(
                assignee_user_id=None,
                version=Task.version + 1,
                updated_at=now,
            )
        )
        result = await self._session.execute(stmt)
        return int(result.rowcount or 0)

    async def detach_member_work_sessions(
        self,
        workspace_id: UUID,
        user_id: UUID,
        *,
        now: datetime,
    ) -> int:
        """成员失权或退出时，保留其本人工作时段并从项目任务脱链（BR12）。"""
        ws_task_ids = select(Task.id).where(Task.workspace_id == workspace_id)
        stmt = (
            update(WorkSession)
            .where(
                WorkSession.owner_user_id == user_id,
                WorkSession.task_id.in_(ws_task_ids),
            )
            .values(
                task_id=None,
                detached_at=now,
                version=WorkSession.version + 1,
                updated_at=now,
            )
        )
        result = await self._session.execute(stmt)
        return int(result.rowcount or 0)

    # ------------------------------------------------------------------ 邀请

    async def add_invitation(self, invitation: ProjectInvitation) -> ProjectInvitation:
        self._session.add(invitation)
        await self._session.flush()
        return invitation

    async def get_invitation(
        self,
        invitation_id: UUID,
        *,
        workspace_id: UUID | None = None,
        for_update: bool = False,
    ) -> ProjectInvitation | None:
        stmt = select(ProjectInvitation).where(ProjectInvitation.id == invitation_id)
        if workspace_id is not None:
            stmt = stmt.where(ProjectInvitation.workspace_id == workspace_id)
        if for_update:
            stmt = stmt.with_for_update().execution_options(populate_existing=True)
        result = await self._session.execute(stmt)
        return result.scalar_one_or_none()

    async def get_invitation_by_token_hash(
        self,
        token_hash: bytes,
        *,
        for_update: bool = False,
    ) -> ProjectInvitation | None:
        stmt = select(ProjectInvitation).where(ProjectInvitation.token_hash == token_hash)
        if for_update:
            stmt = stmt.with_for_update().execution_options(populate_existing=True)
        result = await self._session.execute(stmt)
        return result.scalar_one_or_none()

    async def list_invitations(
        self,
        workspace_id: UUID,
        *,
        limit: int = 100,
    ) -> list[ProjectInvitation]:
        stmt = (
            select(ProjectInvitation)
            .where(ProjectInvitation.workspace_id == workspace_id)
            .order_by(ProjectInvitation.created_at.desc(), ProjectInvitation.id.desc())
            .limit(limit)
        )
        result = await self._session.execute(stmt)
        return list(result.scalars())

    # ------------------------------------------------------------------ 所有权交接

    async def add_transfer(self, transfer: OwnershipTransfer) -> OwnershipTransfer:
        self._session.add(transfer)
        await self._session.flush()
        return transfer

    async def get_transfer(
        self,
        transfer_id: UUID,
        *,
        for_update: bool = False,
    ) -> OwnershipTransfer | None:
        stmt = select(OwnershipTransfer).where(OwnershipTransfer.id == transfer_id)
        if for_update:
            stmt = stmt.with_for_update().execution_options(populate_existing=True)
        result = await self._session.execute(stmt)
        return result.scalar_one_or_none()

    async def get_pending_transfer(
        self,
        workspace_id: UUID,
        *,
        for_update: bool = False,
    ) -> OwnershipTransfer | None:
        stmt = select(OwnershipTransfer).where(
            OwnershipTransfer.workspace_id == workspace_id,
            OwnershipTransfer.status == "PENDING",
        )
        if for_update:
            stmt = stmt.with_for_update().execution_options(populate_existing=True)
        result = await self._session.execute(stmt)
        return result.scalar_one_or_none()

    async def list_transfers(
        self,
        workspace_id: UUID,
        *,
        limit: int = 50,
    ) -> list[OwnershipTransfer]:
        stmt = (
            select(OwnershipTransfer)
            .where(OwnershipTransfer.workspace_id == workspace_id)
            .order_by(OwnershipTransfer.requested_at.desc(), OwnershipTransfer.id.desc())
            .limit(limit)
        )
        result = await self._session.execute(stmt)
        return list(result.scalars())
