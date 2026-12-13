"""Project-scoped reads. Callers lock the parent workspace before any mutation."""

from datetime import UTC, datetime
from uuid import UUID

from sqlalchemy import inspect, select
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.errors import service_unavailable
from kaixu_api.modules.collaboration.models import ProjectInvitation, WorkspaceMember
from kaixu_api.modules.identity.models import AppUser
from kaixu_api.modules.tasks.models import Task


class CollaborationRepository:
    def __init__(self, db: AsyncSession):
        self.db = db

    async def confirmation_inventory(self, project: UUID) -> dict[str, int]:
        # The server currently publishes only project fields and direct, live Task DTOs.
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
        }
        if tables - reviewed:
            raise service_unavailable("公开清单尚未覆盖全部模块，暂不能确认共享。")
        rows = await self.db.execute(
            select(Task.id, Task.version).where(
                Task.workspace_id == project, Task.deleted_at.is_(None)
            )
        )
        return {str(task_id): version for task_id, version in rows}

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
