"""任务、本人私有状态与阶段路由层（router → service / CommandExecutor）。"""

from __future__ import annotations

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Header, Query, Response, status
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.database import get_db_session
from kaixu_api.core.errors import problem_responses
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor
from kaixu_api.modules.sync.commands import CommandExecutor
from kaixu_api.modules.tasks.schemas import (
    TaskCompleteFields,
    TaskCompleteRequest,
    TaskCompleteResponse,
    TaskCreate,
    TaskCreateFields,
    TaskListResponse,
    TaskMyStateResponse,
    TaskMyStateUpsertRequest,
    TaskPatchFields,
    TaskResponse,
    TaskStageCreateRequest,
    TaskStageDependenciesRequest,
    TaskStageListResponse,
    TaskStageMutationResponse,
    TaskStagesReorderRequest,
    TaskStageUpdateRequest,
    TaskStatus,
    TaskUpdate,
    TaskVersionRequest,
)
from kaixu_api.modules.tasks.service import TaskService
from kaixu_api.modules.workspaces.schemas import EmptyPayload

router = APIRouter(tags=["Tasks"], responses=problem_responses(400, 401, 404, 503))

DbSessionDep = Annotated[AsyncSession, Depends(get_db_session)]
CurrentActorDep = Annotated[ActorContext, Depends(get_current_actor)]
IdempotencyKeyHeader = Annotated[UUID, Header(alias="Idempotency-Key")]


@router.get(
    "/tasks",
    operation_id="listTasks",
    response_model=TaskListResponse,
    status_code=status.HTTP_200_OK,
    summary="分页查询授权任务",
)
async def list_tasks(
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    workspace_id: Annotated[UUID | None, Query(alias="workspaceId")] = None,
    task_status: Annotated[TaskStatus | None, Query(alias="status")] = None,
    assignee_id: Annotated[UUID | None, Query(alias="assigneeId")] = None,
    q: Annotated[str | None, Query(min_length=1, max_length=120)] = None,
    cursor: Annotated[str | None, Query(min_length=1)] = None,
    limit: Annotated[int, Query(ge=1, le=200)] = 50,
) -> TaskListResponse:
    service = TaskService(db_session)
    return await service.list(
        user_id=actor.user_id,
        workspace_id=workspace_id,
        status=task_status,
        assignee_id=assignee_id,
        q=q,
        cursor=cursor,
        limit=limit,
    )


@router.post(
    "/tasks",
    operation_id="createTask",
    responses=problem_responses(403, 409),
    response_model=TaskResponse,
    status_code=status.HTTP_201_CREATED,
    summary="创建任务",
)
async def create_task(
    req: TaskCreate,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> TaskResponse:
    fields = TaskCreateFields.model_construct(
        title=req.title,
        workspace_id=req.workspace_id,
        description=req.description,
        priority=req.priority,
        deadline_date=req.deadline_date,
        deadline_at=req.deadline_at,
        estimated_minutes=req.estimated_minutes,
        assignee_user_id=req.assignee_user_id,
        blocked_note=req.blocked_note,
        stages=req.stages,
    )
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="TASK_CREATE",
        entity_id=req.id,
        base_version=None,
        payload_model=fields,
    )
    assert isinstance(result, TaskResponse)
    return result


@router.get(
    "/tasks/{taskId}",
    operation_id="getTask",
    response_model=TaskResponse,
    status_code=status.HTTP_200_OK,
    summary="获取单个任务投影",
)
async def get_task(
    taskId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> TaskResponse:
    service = TaskService(db_session)
    return await service.get(actor.user_id, taskId)


@router.patch(
    "/tasks/{taskId}",
    operation_id="updateTask",
    responses=problem_responses(403, 409),
    response_model=TaskResponse,
    status_code=status.HTTP_200_OK,
    summary="更新任务字段（乐观锁 + 幂等）",
)
async def update_task(
    taskId: UUID,  # noqa: N803
    req: TaskUpdate,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> TaskResponse:
    patch_fields = TaskPatchFields.model_construct(
        _fields_set=req.model_fields_set - {"base_version"},
        title=req.title,
        description=req.description,
        status=req.status,
        priority=req.priority,
        deadline_date=req.deadline_date,
        deadline_at=req.deadline_at,
        estimated_minutes=req.estimated_minutes,
        assignee_user_id=req.assignee_user_id,
        blocked_note=req.blocked_note,
        stages=req.stages,
    )
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="TASK_UPDATE",
        entity_id=taskId,
        base_version=req.base_version,
        payload_model=patch_fields,
    )
    assert isinstance(result, TaskResponse)
    return result


@router.delete(
    "/tasks/{taskId}",
    operation_id="deleteTask",
    responses=problem_responses(403, 409),
    status_code=status.HTTP_204_NO_CONTENT,
    summary="软删除任务并将关联工作时段脱链（原子 + 幂等）",
)
async def delete_task(
    taskId: UUID,  # noqa: N803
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
        op_type="TASK_DELETE",
        entity_id=taskId,
        base_version=base_version,
        payload_model=EmptyPayload(),
    )
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post(
    "/tasks/{taskId}:complete",
    operation_id="completeTask",
    responses=problem_responses(403, 409),
    response_model=TaskCompleteResponse,
    status_code=status.HTTP_200_OK,
    summary="完成任务并原子处理本人未来工作时段（KEEP_FUTURE / CANCEL_FUTURE）",
)
async def complete_task(
    taskId: UUID,  # noqa: N803
    req: TaskCompleteRequest,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> TaskCompleteResponse:
    fields = TaskCompleteFields(
        sessionPolicy=req.session_policy, reviewedSessions=req.reviewed_sessions
    )
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="TASK_COMPLETE",
        entity_id=taskId,
        base_version=req.base_version,
        payload_model=fields,
    )
    assert isinstance(result, TaskCompleteResponse)
    return result


@router.post(
    "/tasks/{taskId}:reopen",
    operation_id="reopenTask",
    responses=problem_responses(403, 409),
    response_model=TaskResponse,
    status_code=status.HTTP_200_OK,
    summary="重新打开已完成任务（不重建已取消的工作时段）",
)
async def reopen_task(
    taskId: UUID,  # noqa: N803
    req: TaskVersionRequest,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    idempotency_key: IdempotencyKeyHeader,
) -> TaskResponse:
    executor = CommandExecutor(db_session)
    result = await executor.execute_for_rest(
        user_id=actor.user_id,
        device_id=actor.device_id,
        idempotency_key=idempotency_key,
        op_type="TASK_REOPEN",
        entity_id=taskId,
        base_version=req.base_version,
        payload_model=EmptyPayload(),
    )
    assert isinstance(result, TaskResponse)
    return result


# ------------------------------------------------------------------ 本人私有状态


@router.get(
    "/tasks/{taskId}/my-state",
    operation_id="getTaskMyState",
    responses=problem_responses(403),
    response_model=TaskMyStateResponse,
    status_code=status.HTTP_200_OK,
    summary="获取本人对该任务的私有剩余估时",
)
async def get_task_my_state(
    taskId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> TaskMyStateResponse:
    service = TaskService(db_session)
    return await service.get_my_state(actor.user_id, taskId)


@router.put(
    "/tasks/{taskId}/my-state",
    operation_id="upsertTaskMyState",
    responses=problem_responses(403, 409),
    response_model=TaskMyStateResponse,
    status_code=status.HTTP_200_OK,
    summary="更新本人对该任务的私有剩余估时",
)
async def upsert_task_my_state(
    taskId: UUID,  # noqa: N803
    req: TaskMyStateUpsertRequest,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> TaskMyStateResponse:
    service = TaskService(db_session)
    return await service.upsert_my_state(user_id=actor.user_id, task_id=taskId, req=req)


# ------------------------------------------------------------------ 任务阶段


@router.get(
    "/tasks/{taskId}/stages",
    operation_id="listTaskStages",
    responses=problem_responses(403),
    response_model=TaskStageListResponse,
    status_code=status.HTTP_200_OK,
    summary="查询任务阶段列表",
)
async def list_task_stages(
    taskId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> TaskStageListResponse:
    service = TaskService(db_session)
    return await service.list_stages(actor.user_id, taskId)


@router.post(
    "/tasks/{taskId}/stages",
    operation_id="createTaskStage",
    responses=problem_responses(403, 409),
    response_model=TaskStageMutationResponse,
    status_code=status.HTTP_201_CREATED,
    summary="新增任务阶段（校验 DAG 无环并按任务版本乐观锁提交）",
)
async def create_task_stage(
    taskId: UUID,  # noqa: N803
    req: TaskStageCreateRequest,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> TaskStageMutationResponse:
    service = TaskService(db_session)
    return await service.create_stage(user_id=actor.user_id, task_id=taskId, req=req)


@router.patch(
    "/tasks/{taskId}/stages/{stageId}",
    operation_id="updateTaskStage",
    responses=problem_responses(403, 409),
    response_model=TaskStageMutationResponse,
    status_code=status.HTTP_200_OK,
    summary="编辑任务阶段（完成阶段不自动完成父任务）",
)
async def update_task_stage(
    taskId: UUID,  # noqa: N803
    stageId: UUID,  # noqa: N803
    req: TaskStageUpdateRequest,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> TaskStageMutationResponse:
    service = TaskService(db_session)
    return await service.update_stage(
        user_id=actor.user_id,
        task_id=taskId,
        stage_id=stageId,
        req=req,
    )


@router.delete(
    "/tasks/{taskId}/stages/{stageId}",
    operation_id="deleteTaskStage",
    responses=problem_responses(403, 409),
    response_model=TaskStageListResponse,
    status_code=status.HTTP_200_OK,
    summary="删除任务阶段并清理其他阶段对其依赖",
)
async def delete_task_stage(
    taskId: UUID,  # noqa: N803
    stageId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    base_version: Annotated[int, Query(alias="baseVersion", ge=1)],
) -> TaskStageListResponse:
    service = TaskService(db_session)
    return await service.delete_stage(
        user_id=actor.user_id,
        task_id=taskId,
        stage_id=stageId,
        base_version=base_version,
    )


@router.put(
    "/tasks/{taskId}/stages:reorder",
    operation_id="reorderTaskStages",
    responses=problem_responses(403, 409),
    response_model=TaskStageListResponse,
    status_code=status.HTTP_200_OK,
    summary="重排任务阶段顺序",
)
async def reorder_task_stages(
    taskId: UUID,  # noqa: N803
    req: TaskStagesReorderRequest,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> TaskStageListResponse:
    service = TaskService(db_session)
    return await service.reorder_stages(user_id=actor.user_id, task_id=taskId, req=req)


@router.put(
    "/tasks/{taskId}/stages/dependencies",
    operation_id="updateTaskStageDependencies",
    responses=problem_responses(403, 409),
    response_model=TaskStageListResponse,
    status_code=status.HTTP_200_OK,
    summary="批量更新任务阶段依赖（强校验无自依赖与无环）",
)
async def update_task_stage_dependencies(
    taskId: UUID,  # noqa: N803
    req: TaskStageDependenciesRequest,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> TaskStageListResponse:
    service = TaskService(db_session)
    return await service.update_stage_dependencies(
        user_id=actor.user_id,
        task_id=taskId,
        req=req,
    )
