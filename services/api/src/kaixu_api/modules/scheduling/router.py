"""固定事件与本人工作时段路由层（router → service / CommandExecutor）。"""

from __future__ import annotations

from datetime import datetime
from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Header, Query, Response, status
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.database import get_db_session
from kaixu_api.core.errors import problem_responses
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor
from kaixu_api.modules.scheduling.schemas import (
    ConflictCheckRequest,
    ConflictCheckResponse,
    FixedEventCreate,
    FixedEventCreateFields,
    FixedEventListResponse,
    FixedEventPatchFields,
    FixedEventResponse,
    FixedEventUpdate,
    WorkSessionCreate,
    WorkSessionCreateFields,
    WorkSessionListResponse,
    WorkSessionPatchFields,
    WorkSessionResponse,
    WorkSessionUpdate,
)
from kaixu_api.modules.scheduling.service import SchedulingService
from kaixu_api.modules.sync.commands import CommandExecutor
from kaixu_api.modules.workspaces.schemas import EmptyPayload

router = APIRouter(tags=["Scheduling"], responses=problem_responses(400, 401, 404, 503))

DbSessionDep = Annotated[AsyncSession, Depends(get_db_session)]
CurrentActorDep = Annotated[ActorContext, Depends(get_current_actor)]
IdempotencyKeyHeader = Annotated[UUID, Header(alias="Idempotency-Key")]


# ------------------------------------------------------------------ FixedEvent


@router.get(
    "/events",
    operation_id="listFixedEvents",
    responses=problem_responses(403, 422),
    response_model=FixedEventListResponse,
    status_code=status.HTTP_200_OK,
    summary="分页查询授权固定事件（支持时间窗与工作区筛选）",
)
async def list_fixed_events(
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    window_from: Annotated[datetime | None, Query(alias="from")] = None,
    window_to: Annotated[datetime | None, Query(alias="to")] = None,
    workspace_id: Annotated[UUID | None, Query(alias="workspaceId")] = None,
    cursor: Annotated[str | None, Query(min_length=1)] = None,
    limit: Annotated[int, Query(ge=1, le=200)] = 50,
    include_recurring: Annotated[
        bool, Query(alias="includeRecurring", description="包含规则与例外原始记录，不展开课次")
    ] = False,
) -> FixedEventListResponse:
    service = SchedulingService(db_session)
    return await service.list_events(
        include_recurring=include_recurring,
        user_id=actor.user_id,
        workspace_id=workspace_id,
        window_from=window_from,
        window_to=window_to,
        cursor=cursor,
        limit=limit,
    )


@router.post(
    "/events",
    operation_id="createFixedEvent",
    responses=problem_responses(403, 409, 422),
    response_model=FixedEventResponse,
    status_code=status.HTTP_201_CREATED,
    summary="创建固定事件（半开区间 [startsAt, endsAt)）",
)
async def create_fixed_event(
    req: FixedEventCreate,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> FixedEventResponse:
    fields = FixedEventCreateFields.model_construct(
        **req.model_dump(exclude={"id"}),
    )
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="FIXED_EVENT_CREATE",
        entity_id=req.id,
        base_version=None,
        payload_model=fields,
    )
    assert isinstance(result, FixedEventResponse)
    return result


@router.get(
    "/events/{eventId}",
    operation_id="getFixedEvent",
    response_model=FixedEventResponse,
    status_code=status.HTTP_200_OK,
    summary="获取单个固定事件详情",
)
async def get_fixed_event(
    eventId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> FixedEventResponse:
    service = SchedulingService(db_session)
    return await service.get_event(actor.user_id, eventId)


@router.patch(
    "/events/{eventId}",
    operation_id="updateFixedEvent",
    responses=problem_responses(403, 409, 422),
    response_model=FixedEventResponse,
    status_code=status.HTTP_200_OK,
    summary="更新固定事件（乐观锁 + 幂等）",
)
async def update_fixed_event(
    eventId: UUID,  # noqa: N803
    req: FixedEventUpdate,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> FixedEventResponse:
    patch_fields = FixedEventPatchFields.model_construct(
        _fields_set=req.model_fields_set - {"base_version"},
        **req.model_dump(exclude={"base_version"}, exclude_unset=True),
    )
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="FIXED_EVENT_UPDATE",
        entity_id=eventId,
        base_version=req.base_version,
        payload_model=patch_fields,
    )
    assert isinstance(result, FixedEventResponse)
    return result


@router.delete(
    "/events/{eventId}",
    operation_id="deleteFixedEvent",
    responses=problem_responses(403, 409),
    status_code=status.HTTP_204_NO_CONTENT,
    summary="软删除固定事件（幂等）",
)
async def delete_fixed_event(
    eventId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
    base_version: Annotated[int | None, Query(alias="baseVersion", ge=1)] = None,
) -> Response:
    executor = CommandExecutor(db_session)
    await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="FIXED_EVENT_DELETE",
        entity_id=eventId,
        base_version=base_version,
        payload_model=EmptyPayload(),
    )
    return Response(status_code=status.HTTP_204_NO_CONTENT)


# ------------------------------------------------------------------ WorkSession（仅本人）


@router.get(
    "/work-sessions",
    operation_id="listWorkSessions",
    responses=problem_responses(422),
    response_model=WorkSessionListResponse,
    status_code=status.HTTP_200_OK,
    summary="查询本人工作时段（严格私有，永不返回他人时段）",
)
async def list_work_sessions(
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    window_from: Annotated[datetime | None, Query(alias="from")] = None,
    window_to: Annotated[datetime | None, Query(alias="to")] = None,
    task_id: Annotated[UUID | None, Query(alias="taskId")] = None,
    include_cancelled: Annotated[bool, Query(alias="includeCancelled")] = False,
    cursor: Annotated[str | None, Query(min_length=1)] = None,
    limit: Annotated[int, Query(ge=1, le=200)] = 50,
) -> WorkSessionListResponse:
    service = SchedulingService(db_session)
    return await service.list_sessions(
        user_id=actor.user_id,
        task_id=task_id,
        window_from=window_from,
        window_to=window_to,
        include_cancelled=include_cancelled,
        cursor=cursor,
        limit=limit,
    )


@router.post(
    "/work-sessions",
    operation_id="createWorkSession",
    responses=problem_responses(403, 409, 422),
    response_model=WorkSessionResponse,
    status_code=status.HTTP_201_CREATED,
    summary="创建本人工作时段（半开区间 [startsAt, endsAt)）",
)
async def create_work_session(
    req: WorkSessionCreate,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> WorkSessionResponse:
    fields = WorkSessionCreateFields.model_construct(
        task_id=req.task_id,
        is_locked=req.is_locked,
        starts_at=req.starts_at,
        ends_at=req.ends_at,
        note=req.note,
        stage_ids=req.stage_ids,
        overlap_confirmed=req.overlap_confirmed,
    )
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="WORK_SESSION_CREATE",
        entity_id=req.id,
        base_version=None,
        payload_model=fields,
    )
    assert isinstance(result, WorkSessionResponse)
    return result


@router.patch(
    "/work-sessions/{sessionId}",
    operation_id="updateWorkSession",
    responses=problem_responses(409, 422),
    response_model=WorkSessionResponse,
    status_code=status.HTTP_200_OK,
    summary="改期或更新本人工作时段（归档工作区下本人已有时段仍允许修改）",
)
async def update_work_session(
    sessionId: UUID,  # noqa: N803
    req: WorkSessionUpdate,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> WorkSessionResponse:
    patch_fields = WorkSessionPatchFields.model_construct(
        action=req.action,
        is_locked=req.is_locked,
        _fields_set=req.model_fields_set - {"base_version"},
        starts_at=req.starts_at,
        ends_at=req.ends_at,
        note=req.note,
        stage_ids=req.stage_ids,
        overlap_confirmed=req.overlap_confirmed,
    )
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="WORK_SESSION_UPDATE",
        entity_id=sessionId,
        base_version=req.base_version,
        payload_model=patch_fields,
    )
    assert isinstance(result, WorkSessionResponse)
    return result


@router.delete(
    "/work-sessions/{sessionId}",
    operation_id="cancelWorkSession",
    responses=problem_responses(409),
    status_code=status.HTTP_204_NO_CONTENT,
    summary="取消本人工作时段（保留取消历史）",
)
async def cancel_work_session(
    sessionId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
    base_version: Annotated[int | None, Query(alias="baseVersion", ge=1)] = None,
) -> Response:
    executor = CommandExecutor(db_session)
    await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="WORK_SESSION_DELETE",
        entity_id=sessionId,
        base_version=base_version,
        payload_model=EmptyPayload(),
    )
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post(
    "/work-sessions:check-conflicts",
    operation_id="checkWorkSessionConflicts",
    responses=problem_responses(422),
    response_model=ConflictCheckResponse,
    status_code=status.HTTP_200_OK,
    summary="预览本人工作时段重叠与任务截止超期（只读不写库）",
)
async def check_work_session_conflicts(
    req: ConflictCheckRequest,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> ConflictCheckResponse:
    service = SchedulingService(db_session)
    return await service.check_conflicts(user_id=actor.user_id, req=req)
