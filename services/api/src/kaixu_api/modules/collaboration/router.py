"""The eight authenticated, online-only UC14 operations from ADR-011."""

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Header, Query, Request, Response
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.database import get_db_session
from kaixu_api.core.errors import problem_responses
from kaixu_api.core.rate_limit import get_rate_limiter
from kaixu_api.core.security import hash_token_bytes
from kaixu_api.modules.collaboration.schemas import (
    AcceptInvitation,
    ConfirmSharing,
    CreateInvitation,
    InvitationMetadata,
    InvitationPage,
    IssuedInvitation,
    MemberPage,
)
from kaixu_api.modules.collaboration.service import CollaborationService
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor
from kaixu_api.modules.workspaces.schemas import WorkspaceResponse
from kaixu_api.modules.workspaces.service import validation_error


async def service(
    request: Request,
    actor: Annotated[ActorContext, Depends(get_current_actor)],
    db: Annotated[AsyncSession, Depends(get_db_session)],
) -> CollaborationService:
    # Unknown query parameters must never become an unbound part of a write.
    if request.method != "GET":
        allowed = (
            {"membershipId"}
            if request.url.path.endswith(":leave") or ("/members/" in request.url.path)
            else set()
        )
        if set(request.query_params) - allowed or len(request.query_params.multi_items()) > 1:
            raise validation_error("query", "查询参数不符合协作契约。")
        if len(request.headers.getlist("Idempotency-Key")) != 1:
            raise validation_error("Idempotency-Key", "请提供唯一的幂等键。")
        if allowed or request.method == "DELETE":
            if await request.body():
                raise validation_error("body", "该操作不接受请求正文。")
    await get_rate_limiter(request).check("collaboration", str(actor.user_id), 60, 60)
    return CollaborationService(db, actor.user_id)


router = APIRouter(tags=["UC14"], responses=problem_responses(400, 401, 403, 404, 503))
write_responses = problem_responses(409, 429)
Service = Annotated[CollaborationService, Depends(service)]
Key = Annotated[UUID, Header(alias="Idempotency-Key")]
Cursor = Annotated[str | None, Query(min_length=1)]
Limit = Annotated[int, Query(ge=1, le=200)]
Membership = Annotated[UUID, Query(alias="membershipId")]
PROJECT = "/workspaces/{workspaceId}"


@router.post(
    PROJECT + ":confirm-sharing", operation_id="confirmWorkspaceSharing", responses=write_responses
)
async def confirm_sharing(
    workspaceId: UUID, body: ConfirmSharing, key: Key, svc: Service
) -> WorkspaceResponse:
    return await svc.confirm(workspaceId, key, body)


@router.post(
    PROJECT + "/invitations",
    operation_id="createProjectInvitation",
    status_code=201,
    response_model=IssuedInvitation,
    responses={**write_responses, 200: {"model": InvitationMetadata}},
)
async def issue_invitation(
    workspaceId: UUID, body: CreateInvitation, key: Key, svc: Service
) -> Response:
    result = await svc.issue(workspaceId, key, body)
    return Response(
        result.model_dump_json(by_alias=True),
        media_type="application/json",
        status_code=201 if isinstance(result, IssuedInvitation) else 200,
    )


@router.get(
    PROJECT + "/invitations",
    operation_id="listProjectInvitations",
    responses=problem_responses(429),
)
async def list_invitations(
    workspaceId: UUID, svc: Service, cursor: Cursor = None, limit: Limit = 50
) -> InvitationPage:
    return await svc.invitations(workspaceId, cursor, limit)


@router.delete(
    PROJECT + "/invitations/{invitationId}",
    operation_id="cancelProjectInvitation",
    status_code=204,
    response_class=Response,
    responses=write_responses,
)
async def cancel_invitation(workspaceId: UUID, invitationId: UUID, key: Key, svc: Service) -> None:
    await svc.cancel(workspaceId, key, invitationId)


@router.post(
    "/invitations:accept", operation_id="acceptProjectInvitation", responses=write_responses
)
async def accept_invitation(
    request: Request, body: AcceptInvitation, key: Key, svc: Service
) -> WorkspaceResponse:
    mime = request.headers.get("content-type", "").split(";")[0].strip().lower()
    if mime != "application/json" or any(
        h in request.headers for h in ("token", "invitation-token", "x-invitation-token")
    ):
        raise validation_error("body", "请仅在 JSON 正文中提交邀请令牌。")
    try:
        digest = hash_token_bytes(body.token.get_secret_value())
    except UnicodeEncodeError:
        raise validation_error("body", "令牌必须为有效的 UTF-8 字符串。") from None
    return await svc.accept(key, digest)


@router.get(
    PROJECT + "/members", operation_id="listWorkspaceMembers", responses=problem_responses(429)
)
async def list_members(
    workspaceId: UUID, svc: Service, cursor: Cursor = None, limit: Limit = 50
) -> MemberPage:
    return await svc.members(workspaceId, cursor, limit)


@router.delete(
    PROJECT + "/members/{userId}",
    operation_id="removeWorkspaceMember",
    status_code=204,
    response_class=Response,
    responses=write_responses,
)
async def remove_member(
    workspaceId: UUID, userId: UUID, membership: Membership, key: Key, svc: Service
) -> None:
    await svc.revoke(workspaceId, key, membership, target=userId)


@router.post(
    PROJECT + ":leave",
    operation_id="leaveWorkspace",
    status_code=204,
    response_class=Response,
    responses=write_responses,
)
async def leave(workspaceId: UUID, membership: Membership, key: Key, svc: Service) -> None:
    await svc.revoke(workspaceId, key, membership)
