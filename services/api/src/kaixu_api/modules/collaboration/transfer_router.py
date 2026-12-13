"""项目协作路由层（router → service，不写业务逻辑与 SQL）。"""

from __future__ import annotations

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Request, status
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.database import get_db_session
from kaixu_api.core.errors import problem_responses
from kaixu_api.modules.collaboration.schemas import (
    OwnershipTransferCreateRequest,
    OwnershipTransferListResponse,
    OwnershipTransferResponse,
)
from kaixu_api.modules.collaboration.transfers import AuditMeta, TransferService
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor

router = APIRouter(tags=["Collaboration"], responses=problem_responses(400, 401, 403, 404, 503))

DbSessionDep = Annotated[AsyncSession, Depends(get_db_session)]
CurrentActorDep = Annotated[ActorContext, Depends(get_current_actor)]


def _audit_meta(request: Request) -> AuditMeta:
    ip = request.client.host if request.client else None
    user_agent = request.headers.get("User-Agent", "")
    return AuditMeta(ip=ip, user_agent=user_agent)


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
    service = TransferService(db_session)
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
    service = TransferService(db_session)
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
    service = TransferService(db_session)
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
    service = TransferService(db_session)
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
    service = TransferService(db_session)
    return await service.cancel_ownership_transfer(
        actor_user_id=actor.user_id,
        transfer_id=transferId,
        audit=_audit_meta(request),
    )
