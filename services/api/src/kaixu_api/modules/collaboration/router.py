"""项目协作路由层（router → service，不写业务逻辑与 SQL）。"""

from __future__ import annotations

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Body, Depends, Path, Request, Response, status
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.database import get_db_session
from kaixu_api.core.errors import problem_responses
from kaixu_api.core.rate_limit import get_rate_limiter
from kaixu_api.modules.collaboration.schemas import (
    ConfirmSharingRequest,
    InvitationCreateRequest,
    InvitationCreateResponse,
    InvitationListResponse,
    OwnershipTransferCreateRequest,
    OwnershipTransferListResponse,
    OwnershipTransferResponse,
    WorkspaceMemberListResponse,
)
from kaixu_api.modules.collaboration.service import AuditMeta, CollaborationService
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor
from kaixu_api.modules.workspaces.schemas import WorkspaceResponse

router = APIRouter(tags=["Collaboration"], responses=problem_responses(400, 401, 403, 404, 503))

DbSessionDep = Annotated[AsyncSession, Depends(get_db_session)]
CurrentActorDep = Annotated[ActorContext, Depends(get_current_actor)]


def _audit_meta(request: Request) -> AuditMeta:
    ip = request.client.host if request.client else None
    user_agent = request.headers.get("User-Agent", "")
    return AuditMeta(ip=ip, user_agent=user_agent)


# ------------------------------------------------------------------ 共享确认


@router.post(
    "/workspaces/{workspaceId}:confirm-sharing",
    operation_id="confirmWorkspaceSharing",
    responses=problem_responses(409),
    response_model=WorkspaceResponse,
    status_code=status.HTTP_200_OK,
    summary="首次共享确认（全项目范围，仅 OWNER）",
)
async def confirm_workspace_sharing(
    workspaceId: UUID,  # noqa: N803
    req: ConfirmSharingRequest,
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> WorkspaceResponse:
    service = CollaborationService(db_session)
    return await service.confirm_sharing(
        user_id=actor.user_id,
        workspace_id=workspaceId,
        base_version=req.base_version,
        audit=_audit_meta(request),
    )


# ------------------------------------------------------------------ 成员管理


@router.get(
    "/workspaces/{workspaceId}/members",
    operation_id="listWorkspaceMembers",
    response_model=WorkspaceMemberListResponse,
    status_code=status.HTTP_200_OK,
    summary="查询项目活跃成员列表",
)
async def list_workspace_members(
    workspaceId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> WorkspaceMemberListResponse:
    service = CollaborationService(db_session)
    return await service.list_members(user_id=actor.user_id, workspace_id=workspaceId)


@router.delete(
    "/workspaces/{workspaceId}/members/{userId}",
    operation_id="removeWorkspaceMember",
    responses=problem_responses(409),
    status_code=status.HTTP_204_NO_CONTENT,
    summary="移除项目成员（仅 OWNER，同事务撤权并解除任务指派）",
)
async def remove_workspace_member(
    workspaceId: UUID,  # noqa: N803
    userId: UUID,  # noqa: N803
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> Response:
    service = CollaborationService(db_session)
    await service.remove_member(
        actor_user_id=actor.user_id,
        workspace_id=workspaceId,
        target_user_id=userId,
        audit=_audit_meta(request),
    )
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post(
    "/workspaces/{workspaceId}:leave",
    operation_id="leaveWorkspace",
    responses=problem_responses(409),
    status_code=status.HTTP_204_NO_CONTENT,
    summary="成员退出共享项目（OWNER 退出前须先完成所有权交接）",
)
async def leave_workspace(
    workspaceId: UUID,  # noqa: N803
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> Response:
    service = CollaborationService(db_session)
    await service.leave_workspace(
        actor_user_id=actor.user_id,
        workspace_id=workspaceId,
        audit=_audit_meta(request),
    )
    return Response(status_code=status.HTTP_204_NO_CONTENT)


# ------------------------------------------------------------------ 邀请


@router.post(
    "/workspaces/{workspaceId}/invitations",
    operation_id="createWorkspaceInvitation",
    responses=problem_responses(409, 429),
    response_model=InvitationCreateResponse,
    status_code=status.HTTP_201_CREATED,
    summary="创建项目邀请（仅 OWNER，令牌仅本次返回一次）",
)
async def create_workspace_invitation(
    workspaceId: UUID,  # noqa: N803
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    req: Annotated[InvitationCreateRequest | None, Body()] = None,
) -> InvitationCreateResponse:
    await get_rate_limiter(request).check("collab-invite", str(actor.user_id), 30, 3600)
    service = CollaborationService(db_session)
    return await service.create_invitation(
        user_id=actor.user_id,
        workspace_id=workspaceId,
        expires_in_days=req.expires_in_days if req is not None else 7,
        audit=_audit_meta(request),
    )


@router.get(
    "/workspaces/{workspaceId}/invitations",
    operation_id="listWorkspaceInvitations",
    response_model=InvitationListResponse,
    status_code=status.HTTP_200_OK,
    summary="查询项目邀请记录（仅 OWNER，不含明文令牌）",
)
async def list_workspace_invitations(
    workspaceId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> InvitationListResponse:
    service = CollaborationService(db_session)
    return await service.list_invitations(user_id=actor.user_id, workspace_id=workspaceId)


@router.delete(
    "/workspaces/{workspaceId}/invitations/{invitationId}",
    operation_id="revokeWorkspaceInvitation",
    responses=problem_responses(409),
    status_code=status.HTTP_204_NO_CONTENT,
    summary="撤销未使用的项目邀请（仅 OWNER）",
)
async def revoke_workspace_invitation(
    workspaceId: UUID,  # noqa: N803
    invitationId: UUID,  # noqa: N803
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> Response:
    service = CollaborationService(db_session)
    await service.revoke_invitation(
        user_id=actor.user_id,
        workspace_id=workspaceId,
        invitation_id=invitationId,
        audit=_audit_meta(request),
    )
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post(
    "/invitations/{token}:accept",
    operation_id="acceptInvitation",
    responses=problem_responses(409, 429),
    response_model=WorkspaceResponse,
    status_code=status.HTTP_200_OK,
    summary="受邀人接受邀请并加入项目",
)
async def accept_invitation(
    token: Annotated[str, Path(min_length=16, max_length=256)],
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> WorkspaceResponse:
    await get_rate_limiter(request).check("collab-accept", str(actor.user_id), 30, 3600)
    service = CollaborationService(db_session)
    return await service.accept_invitation(
        user_id=actor.user_id,
        raw_token=token,
        audit=_audit_meta(request),
    )


# ------------------------------------------------------------------ 所有权交接


@router.get(
    "/workspaces/{workspaceId}/ownership-transfers",
    operation_id="listOwnershipTransfers",
    response_model=OwnershipTransferListResponse,
    status_code=status.HTTP_200_OK,
    summary="查询项目所有权交接记录",
)
async def list_ownership_transfers(
    workspaceId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> OwnershipTransferListResponse:
    service = CollaborationService(db_session)
    return await service.list_ownership_transfers(
        user_id=actor.user_id,
        workspace_id=workspaceId,
    )


@router.post(
    "/workspaces/{workspaceId}/ownership-transfers",
    operation_id="createOwnershipTransfer",
    responses=problem_responses(409),
    response_model=OwnershipTransferResponse,
    status_code=status.HTTP_201_CREATED,
    summary="发起项目所有权交接（仅 OWNER，同一项目仅允许一条 PENDING 交接）",
)
async def create_ownership_transfer(
    workspaceId: UUID,  # noqa: N803
    req: OwnershipTransferCreateRequest,
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> OwnershipTransferResponse:
    service = CollaborationService(db_session)
    return await service.create_ownership_transfer(
        actor_user_id=actor.user_id,
        workspace_id=workspaceId,
        to_user_id=req.to_user_id,
        audit=_audit_meta(request),
    )


@router.post(
    "/ownership-transfers/{transferId}:accept",
    operation_id="acceptOwnershipTransfer",
    responses=problem_responses(409),
    response_model=OwnershipTransferResponse,
    status_code=status.HTTP_200_OK,
    summary="受邀接任者接受所有权交接（原子切换 OWNER/MEMBER 角色）",
)
async def accept_ownership_transfer(
    transferId: UUID,  # noqa: N803
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> OwnershipTransferResponse:
    service = CollaborationService(db_session)
    return await service.accept_ownership_transfer(
        actor_user_id=actor.user_id,
        transfer_id=transferId,
        audit=_audit_meta(request),
    )


@router.post(
    "/ownership-transfers/{transferId}:decline",
    operation_id="declineOwnershipTransfer",
    responses=problem_responses(409),
    response_model=OwnershipTransferResponse,
    status_code=status.HTTP_200_OK,
    summary="受邀接任者拒绝所有权交接",
)
async def decline_ownership_transfer(
    transferId: UUID,  # noqa: N803
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> OwnershipTransferResponse:
    service = CollaborationService(db_session)
    return await service.decline_ownership_transfer(
        actor_user_id=actor.user_id,
        transfer_id=transferId,
        audit=_audit_meta(request),
    )


@router.post(
    "/ownership-transfers/{transferId}:cancel",
    operation_id="cancelOwnershipTransfer",
    responses=problem_responses(409),
    response_model=OwnershipTransferResponse,
    status_code=status.HTTP_200_OK,
    summary="当前所有者取消待处理的所有权交接",
)
async def cancel_ownership_transfer(
    transferId: UUID,  # noqa: N803
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> OwnershipTransferResponse:
    service = CollaborationService(db_session)
    return await service.cancel_ownership_transfer(
        actor_user_id=actor.user_id,
        transfer_id=transferId,
        audit=_audit_meta(request),
    )
