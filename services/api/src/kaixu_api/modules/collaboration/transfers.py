"""项目协作应用服务：共享确认、邀请、成员管理与所有权交接。

所有写操作遵守统一加锁顺序（先锁 workspace，再锁子表行），在同一事务内完成：
业务表变更 + 范围 revision 自增 + 脱敏审计写入，确保共享写入与撤权有确定顺序。
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import UTC, datetime
from uuid import UUID

from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.audit import record_audit
from kaixu_api.core.errors import AppError
from kaixu_api.modules.collaboration import policy
from kaixu_api.modules.collaboration.models import (
    OwnershipTransfer,
    WorkspaceMember,
)
from kaixu_api.modules.collaboration.repository import CollaborationRepository
from kaixu_api.modules.collaboration.schemas import (
    OwnershipTransferListResponse,
    OwnershipTransferResponse,
)
from kaixu_api.modules.sync.scopes import (
    ScopeRevisionRepository,
    workspace_scope_key,
)
from kaixu_api.modules.workspaces import policy as ws_policy
from kaixu_api.modules.workspaces.models import Workspace
from kaixu_api.modules.workspaces.repository import WorkspaceRepository
from kaixu_api.modules.workspaces.service import WorkspaceService


@dataclass(frozen=True, slots=True)
class AuditMeta:
    ip: str | None = None
    user_agent: str = ""


class TransferService:
    def __init__(self, db_session: AsyncSession) -> None:
        self._db = db_session
        self._repo = CollaborationRepository(db_session)
        self._ws_repo = WorkspaceRepository(db_session)
        self._ws_service = WorkspaceService(db_session)
        self._scopes = ScopeRevisionRepository(db_session)

    # ------------------------------------------------------------------ 内部辅助

    async def _load_readable_project(
        self,
        user_id: UUID,
        workspace_id: UUID,
        *,
        for_update: bool = False,
    ) -> tuple[Workspace, str | None]:
        ws = await self._ws_repo.get(workspace_id, for_update=for_update)
        role = await self._ws_repo.get_active_member_role(workspace_id, user_id)
        if ws is None or not ws_policy.can_read(ws, user_id, role):
            if await self._ws_repo.has_revoked_membership(workspace_id, user_id):
                raise ws_policy.membership_revoked(workspace_scope_key(workspace_id))
            raise ws_policy.not_found()
        policy.ensure_project(ws)
        return ws, role

    async def _ensure_owner_member_row(
        self,
        ws: Workspace,
        *,
        now: datetime,
    ) -> WorkspaceMember:
        existing = await self._repo.get_active_member(ws.id, ws.owner_user_id, for_update=True)
        if existing is not None:
            if existing.role != "OWNER":
                existing.role = "OWNER"
                await self._db.flush()
            return existing
        row = WorkspaceMember(
            workspace_id=ws.id,
            user_id=ws.owner_user_id,
            role="OWNER",
            status="ACTIVE",
            joined_at=ws.created_at or now,
        )
        return await self._repo.add_member(row)

    async def _project_transfers(
        self,
        transfers: list[OwnershipTransfer],
    ) -> list[OwnershipTransferResponse]:
        user_ids: set[UUID] = set()
        for item in transfers:
            user_ids.add(item.from_user_id)
            user_ids.add(item.to_user_id)
        users = await self._repo.get_users_map(user_ids)
        return [
            OwnershipTransferResponse.from_model(
                item,
                from_display_name=(
                    users[item.from_user_id].display_name if item.from_user_id in users else ""
                ),
                to_display_name=(
                    users[item.to_user_id].display_name if item.to_user_id in users else ""
                ),
            )
            for item in transfers
        ]

    # ------------------------------------------------------------------ 所有权交接

    async def list_ownership_transfers(
        self,
        *,
        user_id: UUID,
        workspace_id: UUID,
    ) -> OwnershipTransferListResponse:
        ws, _ = await self._load_readable_project(user_id, workspace_id)
        rows = await self._repo.list_transfers(ws.id)
        return OwnershipTransferListResponse(items=await self._project_transfers(rows))

    async def create_ownership_transfer(
        self,
        *,
        actor_user_id: UUID,
        workspace_id: UUID,
        to_user_id: UUID,
        audit: AuditMeta,
    ) -> OwnershipTransferResponse:
        ws, role = await self._load_readable_project(actor_user_id, workspace_id, for_update=True)
        policy.ensure_owner(ws, actor_user_id, role)
        policy.ensure_active(ws)
        policy.ensure_shared(ws)

        if to_user_id == actor_user_id:
            raise AppError(
                status_code=400,
                code="VALIDATION_FAILED",
                title="Validation failed",
                detail="不能向自己发起所有权交接。",
                extra={"errors": [{"field": "toUserId", "message": "目标成员不能是当前所有者。"}]},
            )

        existing_pending = await self._repo.get_pending_transfer(ws.id, for_update=True)
        if existing_pending is not None or ws.pending_owner_id is not None:
            raise policy.transfer_already_pending()

        target_member = await self._repo.get_active_member(ws.id, to_user_id, for_update=True)
        if target_member is None:
            raise policy.target_not_active_member()

        now = datetime.now(UTC)
        transfer = OwnershipTransfer(
            workspace_id=ws.id,
            from_user_id=actor_user_id,
            to_user_id=to_user_id,
            status="PENDING",
            requested_at=now,
            version=1,
        )
        await self._repo.add_transfer(transfer)
        ws.pending_owner_id = to_user_id
        ws.pending_owner_requested_at = now
        ws.version += 1
        ws.updated_at = now
        await self._db.flush()
        await self._scopes.bump(workspace_scope_key(ws.id), user_id=actor_user_id)
        await record_audit(
            self._db,
            actor_user_id=actor_user_id,
            action="OWNERSHIP_TRANSFER_REQUEST",
            entity_type="OWNERSHIP_TRANSFER",
            entity_id=transfer.id,
            workspace_id=ws.id,
            ip=audit.ip,
            user_agent=audit.user_agent,
            detail={"toUserId": str(to_user_id)},
        )
        await self._db.commit()
        return (await self._project_transfers([transfer]))[0]

    async def _load_transfer_locked(
        self,
        transfer_id: UUID,
    ) -> tuple[Workspace, OwnershipTransfer]:
        probe = await self._repo.get_transfer(transfer_id)
        if probe is None:
            raise policy.transfer_not_found()
        ws = await self._ws_repo.get(probe.workspace_id, for_update=True)
        transfer = await self._repo.get_transfer(probe.id, for_update=True)
        if ws is None or transfer is None:
            raise policy.transfer_not_found()
        return ws, transfer

    async def accept_ownership_transfer(
        self,
        *,
        actor_user_id: UUID,
        transfer_id: UUID,
        audit: AuditMeta,
    ) -> OwnershipTransferResponse:
        ws, transfer = await self._load_transfer_locked(transfer_id)
        actor_role = await self._ws_repo.get_active_member_role(ws.id, actor_user_id)
        if not ws_policy.can_read(ws, actor_user_id, actor_role):
            if await self._ws_repo.has_revoked_membership(ws.id, actor_user_id):
                raise ws_policy.membership_revoked(workspace_scope_key(ws.id))
            raise policy.transfer_not_found()
        if transfer.to_user_id != actor_user_id:
            raise policy.transfer_forbidden()
        if transfer.status != "PENDING":
            raise policy.transfer_not_pending()

        policy.ensure_active(ws)
        new_owner_member = await self._repo.get_active_member(ws.id, actor_user_id, for_update=True)
        if new_owner_member is None:
            raise policy.target_not_active_member()

        if await self._ws_repo.name_taken(
            owner_user_id=actor_user_id,
            kind=ws.kind,
            name=ws.name,
            exclude_id=ws.id,
        ):
            raise policy.workspace_name_conflict_on_transfer()

        now = datetime.now(UTC)
        old_owner_id = ws.owner_user_id
        # 严格先降级旧 OWNER 并 flush，再升级新 OWNER，
        # 遵守部分唯一索引 uq_workspace_member_active_owner
        old_owner_member = await self._ensure_owner_member_row(ws, now=now)
        old_owner_member.role = "MEMBER"
        await self._db.flush()

        new_owner_member.role = "OWNER"
        await self._db.flush()

        ws.owner_user_id = actor_user_id
        ws.pending_owner_id = None
        ws.pending_owner_requested_at = None
        ws.version += 1
        ws.updated_at = now

        transfer.status = "ACCEPTED"
        transfer.resolved_at = now
        transfer.version += 1

        try:
            await self._db.flush()
        except IntegrityError as exc:
            await self._db.rollback()
            raise policy.workspace_name_conflict_on_transfer() from exc

        await self._scopes.bump(workspace_scope_key(ws.id), user_id=actor_user_id)
        await record_audit(
            self._db,
            actor_user_id=actor_user_id,
            action="OWNERSHIP_TRANSFER_ACCEPT",
            entity_type="OWNERSHIP_TRANSFER",
            entity_id=transfer.id,
            workspace_id=ws.id,
            ip=audit.ip,
            user_agent=audit.user_agent,
            detail={
                "fromUserId": str(old_owner_id),
                "toUserId": str(actor_user_id),
            },
        )
        await self._db.commit()
        return (await self._project_transfers([transfer]))[0]

    async def decline_ownership_transfer(
        self,
        *,
        actor_user_id: UUID,
        transfer_id: UUID,
        audit: AuditMeta,
    ) -> OwnershipTransferResponse:
        ws, transfer = await self._load_transfer_locked(transfer_id)
        actor_role = await self._ws_repo.get_active_member_role(ws.id, actor_user_id)
        if not ws_policy.can_read(ws, actor_user_id, actor_role):
            if await self._ws_repo.has_revoked_membership(ws.id, actor_user_id):
                raise ws_policy.membership_revoked(workspace_scope_key(ws.id))
            raise policy.transfer_not_found()
        if transfer.to_user_id != actor_user_id:
            raise policy.transfer_forbidden()
        if transfer.status != "PENDING":
            raise policy.transfer_not_pending()

        now = datetime.now(UTC)
        transfer.status = "DECLINED"
        transfer.resolved_at = now
        transfer.version += 1
        ws.pending_owner_id = None
        ws.pending_owner_requested_at = None
        ws.version += 1
        ws.updated_at = now
        await self._db.flush()
        await self._scopes.bump(workspace_scope_key(ws.id), user_id=actor_user_id)
        await record_audit(
            self._db,
            actor_user_id=actor_user_id,
            action="OWNERSHIP_TRANSFER_DECLINE",
            entity_type="OWNERSHIP_TRANSFER",
            entity_id=transfer.id,
            workspace_id=ws.id,
            ip=audit.ip,
            user_agent=audit.user_agent,
        )
        await self._db.commit()
        return (await self._project_transfers([transfer]))[0]

    async def cancel_ownership_transfer(
        self,
        *,
        actor_user_id: UUID,
        transfer_id: UUID,
        audit: AuditMeta,
    ) -> OwnershipTransferResponse:
        ws, transfer = await self._load_transfer_locked(transfer_id)
        actor_role = await self._ws_repo.get_active_member_role(ws.id, actor_user_id)
        if not ws_policy.can_read(ws, actor_user_id, actor_role):
            if await self._ws_repo.has_revoked_membership(ws.id, actor_user_id):
                raise ws_policy.membership_revoked(workspace_scope_key(ws.id))
            raise policy.transfer_not_found()
        if ws_policy.effective_role(ws, actor_user_id, actor_role) != "OWNER":
            raise policy.transfer_forbidden()
        if transfer.status != "PENDING":
            raise policy.transfer_not_pending()

        now = datetime.now(UTC)
        transfer.status = "CANCELLED"
        transfer.resolved_at = now
        transfer.version += 1
        ws.pending_owner_id = None
        ws.pending_owner_requested_at = None
        ws.version += 1
        ws.updated_at = now
        await self._db.flush()
        await self._scopes.bump(workspace_scope_key(ws.id), user_id=actor_user_id)
        await record_audit(
            self._db,
            actor_user_id=actor_user_id,
            action="OWNERSHIP_TRANSFER_CANCEL",
            entity_type="OWNERSHIP_TRANSFER",
            entity_id=transfer.id,
            workspace_id=ws.id,
            ip=audit.ip,
            user_agent=audit.user_agent,
        )
        await self._db.commit()
        return (await self._project_transfers([transfer]))[0]
