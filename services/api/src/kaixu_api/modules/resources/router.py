"""资料与任务引用路由层（router → service / CommandExecutor）。"""

from __future__ import annotations

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Header, Query, Response, status
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.database import get_db_session
from kaixu_api.core.errors import problem_responses
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor
from kaixu_api.modules.resources.schemas import (
    ResourceCreateFields,
    ResourceCreateRequest,
    ResourceDeleteResponse,
    ResourceLinkFields,
    ResourceListResponse,
    ResourcePatchFields,
    ResourceResponse,
    ResourceTaskLinkResponse,
    ResourceUpdateRequest,
)
from kaixu_api.modules.resources.service import ResourceService
from kaixu_api.modules.sync.commands import CommandExecutor
from kaixu_api.modules.workspaces.schemas import EmptyPayload

router = APIRouter(tags=["Resources"], responses=problem_responses(400, 401, 403, 404, 503))

DbSessionDep = Annotated[AsyncSession, Depends(get_db_session)]
CurrentActorDep = Annotated[ActorContext, Depends(get_current_actor)]
IdempotencyKeyHeader = Annotated[UUID, Header(alias="Idempotency-Key")]


@router.get(
    "/workspaces/{workspaceId}/resources",
    operation_id="listWorkspaceResources",
    response_model=ResourceListResponse,
    status_code=status.HTTP_200_OK,
    summary="分页查询工作区资料列表（支持名称搜索）",
)
async def list_workspace_resources(
    workspaceId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    q: Annotated[str | None, Query(min_length=1, max_length=120)] = None,
    cursor: Annotated[str | None, Query(min_length=1)] = None,
    limit: Annotated[int, Query(ge=1, le=200)] = 50,
) -> ResourceListResponse:
    service = ResourceService(db_session)
    return await service.list_by_workspace(
        user_id=actor.user_id,
        workspace_id=workspaceId,
        q=q,
        cursor=cursor,
        limit=limit,
    )


@router.post(
    "/workspaces/{workspaceId}/resources",
    operation_id="createResource",
    responses=problem_responses(409),
    response_model=ResourceResponse,
    status_code=status.HTTP_201_CREATED,
    summary="新建工作区链接、文本或附件资料（幂等）",
)
async def create_resource(
    workspaceId: UUID,  # noqa: N803
    req: ResourceCreateRequest,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> ResourceResponse:
    fields = ResourceCreateFields.model_construct(
        workspace_id=workspaceId,
        name=req.name,
        description=req.description,
        kind=req.kind,
        url=req.url,
        text_content=req.text_content,
    )
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="RESOURCE_CREATE",
        entity_id=req.id,
        base_version=None,
        payload_model=fields,
    )
    assert isinstance(result, ResourceResponse)
    return result


@router.get(
    "/resources/{resourceId}",
    operation_id="getResource",
    response_model=ResourceResponse,
    status_code=status.HTTP_200_OK,
    summary="获取单个资料详情（含当前关联任务列表）",
)
async def get_resource(
    resourceId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> ResourceResponse:
    service = ResourceService(db_session)
    return await service.get(actor.user_id, resourceId)


@router.patch(
    "/resources/{resourceId}",
    operation_id="updateResource",
    responses=problem_responses(409),
    response_model=ResourceResponse,
    status_code=status.HTTP_200_OK,
    summary="更新资料内容（乐观锁 + 幂等）",
)
async def update_resource(
    resourceId: UUID,  # noqa: N803
    req: ResourceUpdateRequest,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> ResourceResponse:
    patch_fields = ResourcePatchFields.model_construct(
        _fields_set=req.model_fields_set - {"base_version"},
        name=req.name,
        description=req.description,
        url=req.url,
        text_content=req.text_content,
    )
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="RESOURCE_UPDATE",
        entity_id=resourceId,
        base_version=req.base_version,
        payload_model=patch_fields,
    )
    assert isinstance(result, ResourceResponse)
    return result


@router.delete(
    "/resources/{resourceId}",
    operation_id="deleteResource",
    responses=problem_responses(409),
    response_model=ResourceDeleteResponse,
    status_code=status.HTTP_200_OK,
    summary="软删除无引用资料，存在任务引用时返回 RESOURCE_IN_USE",
)
async def delete_resource(
    resourceId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
    base_version: Annotated[int | None, Query(alias="baseVersion", ge=1)] = None,
) -> ResourceDeleteResponse:
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="RESOURCE_DELETE",
        entity_id=resourceId,
        base_version=base_version,
        payload_model=EmptyPayload(),
    )
    assert isinstance(result, ResourceDeleteResponse)
    return result


@router.post(
    "/resources/{resourceId}/links",
    operation_id="linkResourceToTask",
    responses=problem_responses(409),
    response_model=ResourceTaskLinkResponse,
    status_code=status.HTTP_201_CREATED,
    summary="将资料关联到同工作区任务（幂等，独立任务或跨工作区拒绝）",
)
async def link_resource_to_task(
    resourceId: UUID,  # noqa: N803
    req: ResourceLinkFields,
    response: Response,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> ResourceTaskLinkResponse:
    service = ResourceService(db_session)
    link_dto, created = await service.link_task(
        user_id=actor.user_id,
        resource_id=resourceId,
        task_id=req.task_id,
    )
    if not created:
        response.status_code = status.HTTP_200_OK
    return link_dto


@router.delete(
    "/resources/{resourceId}/links/{taskId}",
    operation_id="unlinkResourceFromTask",
    responses=problem_responses(409),
    status_code=status.HTTP_204_NO_CONTENT,
    summary="解除资料与任务的引用（不删除资料或任务）",
)
async def unlink_resource_from_task(
    resourceId: UUID,  # noqa: N803
    taskId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> Response:
    service = ResourceService(db_session)
    await service.unlink_task(
        user_id=actor.user_id,
        resource_id=resourceId,
        task_id=taskId,
    )
    return Response(status_code=status.HTTP_204_NO_CONTENT)
