"""离线同步路由层：范围对账、批量推送、操作回执与快照拉取。"""

from __future__ import annotations

from collections.abc import Awaitable, Callable
from datetime import UTC, datetime
from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Query, Request, Response, status
from fastapi.routing import APIRoute
from sqlalchemy.ext.asyncio import AsyncSession
from starlette.types import Message

from kaixu_api.core.database import get_db_session
from kaixu_api.core.errors import AppError, problem_responses
from kaixu_api.core.rate_limit import get_rate_limiter
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor
from kaixu_api.modules.sync.schemas import (
    FinalOperationResult,
    Revision,
    ScopeKey,
    SnapshotPageResponse,
    SyncPushRequest,
    SyncPushResponse,
    SyncScopesRequest,
    SyncScopesResponse,
)
from kaixu_api.modules.sync.service import SyncService

router = APIRouter(tags=["Sync"], responses=problem_responses(400, 401, 503))

DbSessionDep = Annotated[AsyncSession, Depends(get_db_session)]
CurrentActorDep = Annotated[ActorContext, Depends(get_current_actor)]

MAX_SYNC_PUSH_BYTES = 1_048_576  # 1 MiB


def _push_too_large() -> AppError:
    return AppError(
        status_code=413,
        code="REQUEST_TOO_LARGE",
        title="Request too large",
        detail="单次同步推送请求体超过上限，请拆分批次后重试。",
    )


class BoundedPushRoute(APIRoute):
    def get_route_handler(self) -> Callable[[Request], Awaitable[Response]]:
        handler = super().get_route_handler()

        async def bounded(request: Request) -> Response:
            try:
                declared_size = int(request.headers.get("content-length", "0"))
            except ValueError:
                declared_size = 0
            if declared_size > MAX_SYNC_PUSH_BYTES:
                raise _push_too_large()

            body = bytearray()
            async for chunk in request.stream():
                if len(body) + len(chunk) > MAX_SYNC_PUSH_BYTES:
                    raise _push_too_large()
                body.extend(chunk)

            async def receive() -> Message:
                return {"type": "http.request", "body": bytes(body), "more_body": False}

            return await handler(Request(request.scope, receive))

        return bounded


push_router = APIRouter(route_class=BoundedPushRoute)


async def _limit_transfer(request: Request, actor: CurrentActorDep) -> None:
    key = f"{actor.user_id}:{actor.device_id or '-'}"
    await get_rate_limiter(request).check("sync-transfer", key, 120, 60)


@router.post(
    "/sync/scopes",
    operation_id="reconcileSyncScopes",
    responses=problem_responses(429),
    response_model=SyncScopesResponse,
    status_code=status.HTTP_200_OK,
    summary="同步范围与撤权对账",
)
async def reconcile_sync_scopes(
    req: SyncScopesRequest,
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> SyncScopesResponse:
    await get_rate_limiter(request).check("sync-scopes", str(actor.user_id), 120, 60)
    service = SyncService(db_session)
    return await service.reconcile_scopes(
        user_id=actor.user_id,
        known_scope_keys=req.known_scope_keys,
    )


@push_router.post(
    "/sync/resolve",
    operation_id="resolveSyncConflicts",
    responses=problem_responses(413, 429),
    response_model_exclude_none=True,
    dependencies=[Depends(_limit_transfer)],
    summary="用新的操作 ID 和修正后的基准版本提交冲突解决命令",
)
@push_router.post(
    "/sync/push",
    operation_id="pushOperations",
    responses=problem_responses(413, 429),
    response_model=SyncPushResponse,
    response_model_exclude_none=True,
    status_code=status.HTTP_200_OK,
    dependencies=[Depends(_limit_transfer)],
    summary="批量推送离线操作",
)
async def push_operations(
    req: SyncPushRequest,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> SyncPushResponse:
    service = SyncService(db_session)
    return await service.push_operations(
        user_id=actor.user_id,
        device_id=actor.device_id,
        operations=req.operations,
    )


@router.get(
    "/sync/operations/{operationId}",
    operation_id="getOperationReceipt",
    responses=problem_responses(403, 404),
    response_model=FinalOperationResult,
    response_model_exclude_none=True,
    status_code=status.HTTP_200_OK,
    summary="查询操作终态回执",
)
async def get_operation_receipt(
    operationId: UUID,  # noqa: N803
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> FinalOperationResult:
    service = SyncService(db_session)
    return await service.get_operation_receipt(
        user_id=actor.user_id,
        operation_id=operationId,
    )


@router.get(
    "/sync/pull",
    operation_id="pullScopeSnapshot",
    responses=problem_responses(403, 404, 409, 429),
    dependencies=[Depends(_limit_transfer)],
    response_model=SnapshotPageResponse,
    status_code=status.HTTP_200_OK,
    summary="分页拉取授权范围快照",
)
async def pull_scope_snapshot(
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    scope_key: Annotated[ScopeKey, Query(alias="scopeKey")],
    revision: Annotated[Revision, Query()],
    cursor: Annotated[str | None, Query(min_length=1)] = None,
    limit: Annotated[int, Query(ge=1, le=200)] = 50,
    include_recurring: Annotated[
        bool, Query(alias="includeRecurring", description="支持周规则及例外行的客户端显式开启")
    ] = False,
) -> SnapshotPageResponse:
    service = SyncService(db_session)
    return await service.pull_snapshot(
        user_id=actor.user_id,
        scope_key=scope_key,
        revision=revision,
        include_recurring=include_recurring,
        cursor=cursor,
        limit=limit,
    )


router.include_router(push_router)


@router.get("/sync/status", operation_id="getSyncStatus", summary="读取授权范围版本与同步配额")
async def sync_status(actor: CurrentActorDep, db_session: DbSessionDep):
    scopes = await SyncService(db_session).reconcile_scopes(
        user_id=actor.user_id, known_scope_keys=[]
    )
    return {
        "serverTime": datetime.now(UTC),
        "scopes": scopes.scopes,
        "maxOperations": 100,
        "maxPushBytes": MAX_SYNC_PUSH_BYTES,
        "transferLimitPerMinute": 120,
    }
