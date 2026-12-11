"""任务路由层（router → service / CommandExecutor，不写业务逻辑与 SQL）。"""

from __future__ import annotations

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Header, Query, status
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.database import get_db_session
from kaixu_api.core.errors import problem_responses
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor
from kaixu_api.modules.sync.commands import CommandExecutor
from kaixu_api.modules.tasks.schemas import (
    TaskCreate,
    TaskCreateFields,
    TaskListResponse,
    TaskResponse,
    TaskStatus,
)
from kaixu_api.modules.tasks.service import TaskService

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
    cursor: Annotated[str | None, Query(min_length=1)] = None,
    limit: Annotated[int, Query(ge=1, le=200)] = 50,
) -> TaskListResponse:
    service = TaskService(db_session)
    return await service.list(
        user_id=actor.user_id,
        workspace_id=workspace_id,
        status=task_status,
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
