"""Project-scoped reads. Callers lock the parent workspace before any mutation."""

from datetime import UTC, datetime
from uuid import UUID

from sqlalchemy import inspect, select, update
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.errors import service_unavailable
from kaixu_api.modules.collaboration.models import (
    OwnershipTransfer,
    ProjectInvitation,
    WorkspaceMember,
)
from kaixu_api.modules.identity.models import AppUser
from kaixu_api.modules.resources.models import Resource
from kaixu_api.modules.scheduling.models import FixedEvent, WorkSession
from kaixu_api.modules.tasks.models import Task, TaskUserState


class CollaborationRepository:
    def __init__(self, db: AsyncSession):
        self.db = db

    async def confirmation_inventory(self, project: UUID) -> dict[str, dict[str, int]]:
        # Resource versions also cover changes to published attachment history.
        # Check the actual schema, not just the first page of a sync snapshot. A module
        # adding a new store must integrate its preview/revision before enabling sharing.
        conn = await self.db.connection()
        tables = await conn.run_sync(lambda c: set(inspect(c).get_table_names()))
        reviewed = {
            "alembic_version",
            "workspace",
            "task",
            "workspace_member",
            "project_invitation",
            "app_user",
            "refresh_session",
            "operation_log",
            "sync_scope",
            "task_user_state",
            "fixed_event",
            "work_session",
            "resource",
            "resource_task_link",
            "resource_attachment",
            "focus_session",
            "source_credential",
            "source_connection",
            "intake_candidate",
            "online_receipt",
            "ownership_transfer",
            "audit_log",
        }
        if tables - reviewed:
            raise service_unavailable("公开清单尚未覆盖全部模块，暂不能确认共享。")
        inventory = {}
        for name, model in (
            ("taskVersions", Task),
            ("eventVersions", FixedEvent),
            ("resourceVersions", Resource),
        ):
            rows = await self.db.execute(
                select(model.id, model.version).where(
                    model.workspace_id == project, model.deleted_at.is_(None)
                )
            )
            inventory[name] = {str(key): version for key, version in rows}
        return inventory

    async def active_member(self, project: UUID, user: UUID) -> WorkspaceMember | None:
        return await self.db.scalar(
            select(WorkspaceMember).where(
                WorkspaceMember.workspace_id == project,
                WorkspaceMember.user_id == user,
                WorkspaceMember.status == "ACTIVE",
            )
        )

    async def invitation_project(self, digest: bytes) -> UUID | None:
        return await self.db.scalar(
            select(ProjectInvitation.workspace_id).where(ProjectInvitation.token_hash == digest)
        )

    async def invitation(self, project: UUID, key: UUID | bytes) -> ProjectInvitation | None:
        selector = (
            ProjectInvitation.id == key
            if isinstance(key, UUID)
            else ProjectInvitation.token_hash == key
        )
        return await self.db.scalar(
            select(ProjectInvitation)
            .where(ProjectInvitation.workspace_id == project, selector)
            .execution_options(populate_existing=True)
        )

    async def pending(self, project: UUID, after: UUID | None, limit: int):
        stmt = select(ProjectInvitation.id, ProjectInvitation.expires_at).where(
            ProjectInvitation.workspace_id == project,
            ProjectInvitation.accepted_at.is_(None),
            ProjectInvitation.revoked_at.is_(None),
            ProjectInvitation.expires_at > datetime.now(UTC),
        )
        if after is not None:
            stmt = stmt.where(ProjectInvitation.id > after)
        return (await self.db.execute(stmt.order_by(ProjectInvitation.id).limit(limit))).all()

    async def members(self, project: UUID, after: UUID | None, limit: int):
        stmt = (
            select(WorkspaceMember, AppUser.display_name)
            .join(AppUser, WorkspaceMember.user_id == AppUser.id)
            .where(WorkspaceMember.workspace_id == project, WorkspaceMember.status == "ACTIVE")
        )
        if after is not None:
            stmt = stmt.where(WorkspaceMember.id > after)
        return (await self.db.execute(stmt.order_by(WorkspaceMember.id).limit(limit))).all()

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
        result = await self.db.execute(stmt)
        return result.scalar_one_or_none()

    async def add_member(self, member: WorkspaceMember) -> WorkspaceMember:
        self.db.add(member)
        await self.db.flush()
        return member

    async def get_users_map(self, user_ids: set[UUID]) -> dict[UUID, AppUser]:
        if not user_ids:
            return {}
        result = await self.db.execute(select(AppUser).where(AppUser.id.in_(user_ids)))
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
        result = await self.db.execute(stmt)
        return int(result.rowcount or 0)

    async def has_personal_estimates(self, project: UUID, user: UUID) -> bool:
        row = await self.db.scalar(
            select(TaskUserState.task_id)
            .join(Task, Task.id == TaskUserState.task_id)
            .where(
                Task.workspace_id == project,
                Task.deleted_at.is_(None),
                TaskUserState.user_id == user,
            )
            .limit(1)
        )
        return row is not None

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
                stage_ids=[],
                detached_at=now,
                version=WorkSession.version + 1,
                updated_at=now,
            )
        )
        result = await self.db.execute(stmt)
        return int(result.rowcount or 0)

    async def add_transfer(self, transfer: OwnershipTransfer) -> OwnershipTransfer:
        self.db.add(transfer)
        await self.db.flush()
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
        result = await self.db.execute(stmt)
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
        result = await self.db.execute(stmt)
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
        result = await self.db.execute(stmt)
        return list(result.scalars())
