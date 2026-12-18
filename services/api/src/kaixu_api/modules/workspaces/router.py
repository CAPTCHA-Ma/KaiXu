"""工作区路由层（router → service / CommandExecutor，不写业务逻辑与 SQL）。"""

from __future__ import annotations

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Header, Query, status
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.database import get_db_session
from kaixu_api.core.errors import problem_responses
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor
from kaixu_api.modules.sync.commands import CommandExecutor
from kaixu_api.modules.workspaces.schemas import (
    EmptyPayload,
    VersionBody,
    WorkspaceCreate,
    WorkspaceCreateFields,
    WorkspaceKind,
    WorkspaceListResponse,
    WorkspacePatchFields,
    WorkspaceResponse,
    WorkspaceStatus,
    WorkspaceUpdate,
)
from kaixu_api.modules.workspaces.service import WorkspaceService

router = APIRouter(tags=["Workspaces"], responses=problem_responses(400, 401, 503))

DbSessionDep = Annotated[AsyncSession, Depends(get_db_session)]
CurrentActorDep = Annotated[ActorContext, Depends(get_current_actor)]
IdempotencyKeyHeader = Annotated[UUID, Header(alias="Idempotency-Key")]


@router.get(
    "/workspaces",
    operation_id="listWorkspaces",
    response_model=WorkspaceListResponse,
    status_code=status.HTTP_200_OK,
    summary="分页查询当前授权工作区",
)
async def list_workspaces(
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    kind: Annotated[WorkspaceKind | None, Query()] = None,
    workspace_status: Annotated[WorkspaceStatus | None, Query(alias="status")] = None,
    q: Annotated[str | None, Query(min_length=1, max_length=120)] = None,
    cursor: Annotated[str | None, Query(min_length=1)] = None,
    limit: Annotated[int, Query(ge=1, le=200)] = 50,
) -> WorkspaceListResponse:
    service = WorkspaceService(db_session)
    return await service.list(
        user_id=actor.user_id,
        kind=kind,
        status=workspace_status,
        q=q,
        cursor=cursor,
        limit=limit,
    )


@router.post(
    "/workspaces",
    operation_id="createWorkspace",
    responses=problem_responses(404, 409),
    response_model=WorkspaceResponse,
    status_code=status.HTTP_201_CREATED,
    summary="创建工作区",
)
async def create_workspace(
    req: WorkspaceCreate,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> WorkspaceResponse:
    fields = WorkspaceCreateFields.model_construct(
        kind=req.kind,
        name=req.name,
        description=req.description,
        details=req.details,
        linked_course_id=req.linked_course_id,
    )
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="WORKSPACE_CREATE",
        entity_id=req.id,
        base_version=None,
        payload_model=fields,
    )
    assert isinstance(result, WorkspaceResponse)
    return result


@router.get(
    "/workspaces/{workspaceId}",
    operation_id="getWorkspace",
    responses=problem_responses(404),
    response_model=WorkspaceResponse,
    status_code=status.HTTP_200_OK,
    summary="获取单个工作区投影",
)
async def get_workspace(
    workspaceId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> WorkspaceResponse:
    service = WorkspaceService(db_session)
    return await service.get(actor.user_id, workspaceId)


@router.patch(
    "/workspaces/{workspaceId}",
    operation_id="updateWorkspace",
    responses=problem_responses(403, 404, 409),
    response_model=WorkspaceResponse,
    status_code=status.HTTP_200_OK,
    summary="更新工作区",
)
async def update_workspace(
    workspaceId: UUID,  # noqa: N803
    req: WorkspaceUpdate,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> WorkspaceResponse:
    # 保留 model_fields_set，确保 PATCH 中"省略字段"与"显式传 null"语义不丢失
    patch_fields = WorkspacePatchFields.model_construct(
        _fields_set=req.model_fields_set - {"base_version"},
        name=req.name,
        description=req.description,
        details=req.details,
        course_relation=req.course_relation,
    )
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="WORKSPACE_UPDATE",
        entity_id=workspaceId,
        base_version=req.base_version,
        payload_model=patch_fields,
    )
    assert isinstance(result, WorkspaceResponse)
    return result


@router.post(
    "/workspaces/{workspaceId}:archive",
    operation_id="archiveWorkspace",
    responses=problem_responses(403, 404, 409),
    response_model=WorkspaceResponse,
    status_code=status.HTTP_200_OK,
    summary="归档工作区",
)
async def archive_workspace(
    workspaceId: UUID,  # noqa: N803
    req: VersionBody,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> WorkspaceResponse:
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="WORKSPACE_ARCHIVE",
        entity_id=workspaceId,
        base_version=req.base_version,
        payload_model=EmptyPayload(),
    )
    assert isinstance(result, WorkspaceResponse)
    return result


@router.post(
    "/workspaces/{workspaceId}:restore",
    operation_id="restoreWorkspace",
    responses=problem_responses(403, 404, 409),
    response_model=WorkspaceResponse,
    status_code=status.HTTP_200_OK,
    summary="恢复工作区",
)
async def restore_workspace(
    workspaceId: UUID,  # noqa: N803
    req: VersionBody,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> WorkspaceResponse:
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="WORKSPACE_RESTORE",
        entity_id=workspaceId,
        base_version=req.base_version,
        payload_model=EmptyPayload(),
    )
    assert isinstance(result, WorkspaceResponse)
    return result
