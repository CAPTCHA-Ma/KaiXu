"""Online collaboration. Serialize on the same project row as REST and sync writes."""

import hashlib
import json
from datetime import UTC, datetime, timedelta
from uuid import UUID

from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.errors import AppError
from kaixu_api.core.pagination import as_utc, decode_cursor, encode_cursor, invalid_cursor
from kaixu_api.core.security import generate_opaque_token, hash_token_bytes
from kaixu_api.modules.collaboration.models import ProjectInvitation, WorkspaceMember
from kaixu_api.modules.collaboration.repository import CollaborationRepository
from kaixu_api.modules.collaboration.schemas import (
    ActiveMember,
    ConfirmSharing,
    CreateInvitation,
    InvitationMetadata,
    InvitationPage,
    IssuedInvitation,
    MemberPage,
)
from kaixu_api.modules.sync.commands import operation_id_reused_error
from kaixu_api.modules.sync.models import OperationLog
from kaixu_api.modules.sync.repository import OperationLogRepository
from kaixu_api.modules.sync.scopes import ME_SCOPE, ScopeRevisionRepository, workspace_scope_key
from kaixu_api.modules.workspaces import policy
from kaixu_api.modules.workspaces.models import Workspace
from kaixu_api.modules.workspaces.repository import WorkspaceRepository
from kaixu_api.modules.workspaces.schemas import WorkspaceResponse
from kaixu_api.modules.workspaces.service import WorkspaceService, validation_error


def conflict(code: str, detail: str) -> AppError:
    return AppError(status_code=409, code=code, title="Conflict", detail=detail)


def forbidden() -> AppError:
    return AppError(
        status_code=403, code="FORBIDDEN", title="Forbidden", detail="当前角色不能执行该操作。"
    )


def require_shared(ws: Workspace) -> None:
    if ws.kind != "PROJECT" or ws.visibility != "SHARED":
        raise conflict("INVALID_STATE", "请先确认项目共享范围。")


def require_active(ws: Workspace) -> None:
    if ws.status == "ARCHIVED":
        raise conflict("WORKSPACE_ARCHIVED", "项目已归档，请先恢复。")


def require_pending(invitation: ProjectInvitation, now: datetime) -> None:
    if invitation.accepted_at:
        raise conflict("INVITATION_USED", "邀请已使用。")
    if invitation.revoked_at:
        raise conflict("INVITATION_REVOKED", "邀请已撤销。")
    if as_utc(invitation.expires_at) <= now:
        raise conflict("INVITATION_EXPIRED", "邀请已过期。")


def after_id(cursor: str | None, binding: dict) -> UUID | None:
    if not cursor:
        return None
    data = decode_cursor(cursor, expected=binding)
    try:
        return UUID(str(data["id"]))
    except (ValueError, KeyError) as exc:
        raise invalid_cursor() from exc


class CollaborationService:
    def __init__(self, db: AsyncSession, user: UUID):
        self.db = db
        self.user = user
        self.repo = CollaborationRepository(db)
        self.workspaces = WorkspaceRepository(db)
        self.projects = WorkspaceService(db)
        self.scopes = ScopeRevisionRepository(db)
        self.log = OperationLogRepository(db)

    async def project(self, project: UUID, *, owner: bool, write: bool) -> Workspace:
        ws, _ = await self.projects.find_readable(self.user, project, for_update=write)
        if ws is None:
            if write and await self.workspaces.has_revoked_membership(project, self.user):
                raise policy.membership_revoked(workspace_scope_key(project))
            raise policy.not_found()
        if owner and self.user != ws.owner_user_id:
            raise forbidden()
        return ws

    async def members(self, project: UUID, cursor: str | None, limit: int) -> MemberPage:
        ws = await self.project(project, owner=False, write=False)
        if ws.visibility != "SHARED":
            raise policy.not_found()
        binding = {"user": str(self.user), "members": str(project), "limit": limit}
        rows = await self.repo.members(project, after_id(cursor, binding), limit + 1)
        items = [
            ActiveMember(
                membership_id=m.id,
                user_id=m.user_id,
                display_name=name,
                role=m.role,
                joined_at=as_utc(m.joined_at),
            )
            for m, name in rows[:limit]
        ]
        return MemberPage(
            items=items,
            next_cursor=(
                encode_cursor({**binding, "id": str(items[-1].membership_id)})
                if len(rows) > limit
                else None
            ),
        )

    async def invitations(self, project: UUID, cursor: str | None, limit: int) -> InvitationPage:
        ws = await self.project(project, owner=True, write=False)
        if ws.visibility != "SHARED":
            raise policy.not_found()
        binding = {"user": str(self.user), "invitations": str(project), "limit": limit}
        rows = await self.repo.pending(project, after_id(cursor, binding), limit + 1)
        items = [InvitationMetadata(invitation_id=i, expires_at=as_utc(t)) for i, t in rows[:limit]]
        return InvitationPage(
            items=items,
            next_cursor=(
                encode_cursor({**binding, "id": str(items[-1].invitation_id)})
                if len(rows) > limit
                else None
            ),
        )

    async def command(self, key: UUID, action: str, ws: Workspace, **params) -> OperationLog:
        # Called only after locking and authorization. The composite PK also guards
        # simultaneous use of the key for different projects or offline commands.
        digest = hashlib.sha256(
            json.dumps([action, str(ws.id), params], sort_keys=True).encode()
        ).digest()
        previous = await self.log.get(self.user, key)
        if previous is not None:
            if previous.payload_hash != digest:
                raise operation_id_reused_error()
            return previous
        return OperationLog(
            user_id=self.user,
            id=key,
            entity_type="WORKSPACE",
            entity_id=ws.id,
            operation_type=action,
            payload_hash=digest,
            status="APPLIED",
        )

    async def commit(self, op: OperationLog, ws: Workspace, **audit) -> None:
        """Audit metadata and the idempotency receipt share one append-only row."""
        op.applied_at = datetime.now(UTC)
        op.result = {"entityId": str(ws.id), "entityVersion": ws.version, **audit}
        try:
            await self.log.add(op)
            await self.db.commit()
        except IntegrityError:
            key = op.id
            await self.db.rollback()
            if await self.log.get(self.user, key):
                raise operation_id_reused_error() from None
            raise

    async def join(self, ws: Workspace, role: str) -> WorkspaceMember:
        member = WorkspaceMember(workspace_id=ws.id, user_id=self.user, role=role)
        self.db.add(member)
        await self.db.flush()
        if await self.repo.has_personal_estimates(ws.id, self.user):
            await self.scopes.bump(ME_SCOPE, user_id=self.user)
        await self.scopes.bump(workspace_scope_key(ws.id), user_id=self.user)
        return member

    async def confirm(self, project: UUID, key: UUID, body: ConfirmSharing) -> WorkspaceResponse:
        ws = await self.project(project, owner=True, write=True)
        op = await self.command(key, "CONFIRM_SHARING", ws, **body.model_dump())
        if op.result:
            return await self.projects.project(ws, self.user)
        if ws.kind != "PROJECT" or ws.visibility != "PERSONAL":
            raise conflict("INVALID_STATE", "仅可确认个人项目的共享范围。")
        require_active(ws)
        scope = workspace_scope_key(project)
        # Linked course changes also bump this scope, without locking the project.
        current = await self.scopes.get(scope, user_id=self.user, for_update=True)
        if body.revision != str(current):
            raise conflict("SNAPSHOT_CHANGED", "公开范围已变化，请重新预览。")
        policy.ensure_version(ws, body.base_version)
        if await self.repo.members(project, None, 1):
            raise conflict("INVALID_STATE", "个人项目存在异常的成员记录，不能开启共享。")
        inventory = await self.repo.confirmation_inventory(project)
        ws.visibility = "SHARED"
        ws.sharing_confirmed_at = ws.updated_at = datetime.now(UTC)
        ws.version += 1
        owner = await self.join(ws, "OWNER")
        response = await self.projects.project(ws, self.user)
        await self.commit(op, ws, revision=body.revision, membershipId=str(owner.id), **inventory)
        return response

    async def issue(self, project: UUID, key: UUID, body: CreateInvitation) -> InvitationMetadata:
        ws = await self.project(project, owner=True, write=True)
        require_shared(ws)
        op = await self.command(key, "ISSUE_INVITATION", ws, days=body.expires_in_days)
        if op.result:
            return InvitationMetadata.model_validate(op.result["invitation"])
        require_active(ws)
        now = datetime.now(UTC)
        try:
            expires = now + timedelta(days=body.expires_in_days)
        except OverflowError as exc:
            raise validation_error("expiresInDays", "到期日超出可表示范围。") from exc
        token = generate_opaque_token()
        invitation = ProjectInvitation(
            workspace_id=project,
            inviter_user_id=self.user,
            created_at=now,
            expires_at=expires,
            token_hash=hash_token_bytes(token),
        )
        self.db.add(invitation)
        await self.db.flush()
        meta = InvitationMetadata(invitation_id=invitation.id, expires_at=expires)
        await self.commit(op, ws, invitation=meta.model_dump(mode="json", by_alias=True))
        return IssuedInvitation(**meta.model_dump(), token=token)

    async def cancel(self, project: UUID, key: UUID, invitation_id: UUID) -> None:
        ws = await self.project(project, owner=True, write=True)
        require_shared(ws)
        op = await self.command(key, "CANCEL_INVITATION", ws, invitation=str(invitation_id))
        if op.result:
            return
        invitation = await self.repo.invitation(project, invitation_id)
        if not invitation:
            raise policy.not_found()
        now = datetime.now(UTC)
        require_pending(invitation, now)
        invitation.revoked_at, invitation.revoked_by = now, self.user
        await self.commit(op, ws, invitationId=str(invitation.id))

    async def accept(self, key: UUID, digest: bytes) -> WorkspaceResponse:
        # Resolve only the immutable project id first. Reload invitation state
        # under the project lock so cancellation and concurrent redemption serialize.
        project = await self.repo.invitation_project(digest)
        if project is None:
            if await self.log.get(self.user, key):
                raise operation_id_reused_error()
            raise policy.not_found()
        ws = await self.workspaces.get(project, for_update=True)
        invitation = await self.repo.invitation(project, digest)
        if not ws or not invitation:
            raise policy.not_found()
        require_shared(ws)
        member = await self.repo.active_member(project, self.user)
        if invitation.accepted_at and (
            not member
            or invitation.membership_id != member.id
            or invitation.accepted_by != self.user
        ):
            raise conflict("INVITATION_USED", "邀请已使用。")
        op = await self.command(key, "ACCEPT_INVITATION", ws, digest=digest.hex())
        if op.result:
            return await self.projects.project(ws, self.user)
        if not invitation.accepted_at:
            now = datetime.now(UTC)
            require_pending(invitation, now)
            require_active(ws)
            if member is None:
                member = await self.join(ws, "MEMBER")
            invitation.accepted_by = self.user
            invitation.accepted_at = now
            invitation.membership_id = member.id
        response = await self.projects.project(ws, self.user)
        await self.commit(
            op, ws, invitationId=str(invitation.id), membershipId=str(invitation.membership_id)
        )
        return response

    async def revoke(
        self, project: UUID, key: UUID, membership: UUID, *, target: UUID | None = None
    ) -> None:
        leaving = target is None
        ws = await self.project(project, owner=not leaving, write=True)
        require_shared(ws)
        user = target or self.user
        if user == ws.owner_user_id:
            raise forbidden()
        op = await self.command(
            key,
            "LEAVE_WORKSPACE" if leaving else "REMOVE_MEMBER",
            ws,
            user=str(user),
            membership=str(membership),
        )
        member = await self.repo.active_member(project, user)
        if member is None and op.result:
            return
        if not member or member.id != membership:
            raise conflict("MEMBERSHIP_CHANGED", "成员资格已变化，请重新读取。")
        if member.role != "MEMBER":
            raise forbidden()
        member.status = "LEFT" if leaving else "REMOVED"
        member.left_at = datetime.now(UTC)
        if ws.pending_owner_id == user:
            transfer = await self.repo.get_pending_transfer(project, for_update=True)
            if transfer and transfer.to_user_id == user:
                transfer.status = "CANCELLED"
                transfer.resolved_at = member.left_at
                transfer.version += 1
            ws.pending_owner_id = ws.pending_owner_requested_at = None
            ws.version += 1
            ws.updated_at = member.left_at
        await self.repo.unassign_member_tasks(project, user, now=member.left_at)
        detached = await self.repo.detach_member_work_sessions(project, user, now=member.left_at)
        if detached or await self.repo.has_personal_estimates(project, user):
            await self.scopes.bump(ME_SCOPE, user_id=user)
        await self.scopes.bump(workspace_scope_key(project), user_id=self.user)
        await self.commit(op, ws, membershipId=str(membership), userId=str(user))
