"""Android 在线番茄钟端点。"""

from __future__ import annotations

from datetime import date, datetime
from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Query, status
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.database import get_db_session
from kaixu_api.core.errors import problem_responses
from kaixu_api.core.pagination import SHANGHAI_TZ
from kaixu_api.modules.focus.schemas import (
    FocusSegmentsUpload,
    FocusSessionResponse,
    FocusStart,
    FocusStop,
    FocusSummary,
    FocusTransition,
)
from kaixu_api.modules.focus.service import FocusService
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor

router = APIRouter(tags=["Focus"], responses=problem_responses(400, 401, 404, 503))

DbSessionDep = Annotated[AsyncSession, Depends(get_db_session)]
CurrentActorDep = Annotated[ActorContext, Depends(get_current_actor)]


@router.post(
    "/focus-sessions",
    operation_id="startFocusSession",
    status_code=status.HTTP_201_CREATED,
    responses=problem_responses(409),
    summary="开始番茄钟，按 clientSessionId 去重",
)
async def start_focus_session(
    req: FocusStart, actor: CurrentActorDep, db_session: DbSessionDep
) -> FocusSessionResponse:
    return await FocusService(db_session).start(actor.user_id, req)


@router.get(
    "/focus-sessions/{sessionId}",
    operation_id="getFocusSession",
    summary="读取本人番茄钟会话",
)
async def get_focus_session(
    sessionId: UUID, actor: CurrentActorDep, db_session: DbSessionDep
) -> FocusSessionResponse:
    return await FocusService(db_session).get(actor.user_id, sessionId)


@router.post(
    "/focus-sessions/{sessionId}:pause",
    operation_id="pauseFocusSession",
    responses=problem_responses(409),
    summary="暂停番茄钟",
)
async def pause_focus_session(
    sessionId: UUID, req: FocusTransition, actor: CurrentActorDep, db_session: DbSessionDep
) -> FocusSessionResponse:
    return await FocusService(db_session).transition(
        actor.user_id, sessionId, status="PAUSED", base_version=req.base_version
    )


@router.post(
    "/focus-sessions/{sessionId}:resume",
    operation_id="resumeFocusSession",
    responses=problem_responses(409),
    summary="继续番茄钟，开始新的有效计时区间",
)
async def resume_focus_session(
    sessionId: UUID, req: FocusTransition, actor: CurrentActorDep, db_session: DbSessionDep
) -> FocusSessionResponse:
    return await FocusService(db_session).transition(
        actor.user_id, sessionId, status="ACTIVE", base_version=req.base_version
    )


@router.post(
    "/focus-sessions/{sessionId}/segments",
    operation_id="uploadFocusSegments",
    responses=problem_responses(409),
    summary="批量确认本次运行区间内的前后台时间片",
)
async def upload_focus_segments(
    sessionId: UUID, req: FocusSegmentsUpload, actor: CurrentActorDep, db_session: DbSessionDep
) -> FocusSessionResponse:
    return await FocusService(db_session).add_segments(actor.user_id, sessionId, req.segments)


@router.post(
    "/focus-sessions/{sessionId}:stop",
    operation_id="stopFocusSession",
    responses=problem_responses(409),
    summary="结束番茄钟并结算达标结果",
)
async def stop_focus_session(
    sessionId: UUID, actor: CurrentActorDep, db_session: DbSessionDep, req: FocusStop | None = None
) -> FocusSessionResponse:
    note = req.note if req is not None and "note" in req.model_fields_set else None
    return await FocusService(db_session).stop(actor.user_id, sessionId, note=note)


@router.get("/focus-summary", operation_id="getFocusSummary", summary="汇总本人当日计时")
async def get_focus_summary(
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    day: Annotated[date | None, Query(alias="date")] = None,
) -> FocusSummary:
    return await FocusService(db_session).summarize(
        actor.user_id, day or datetime.now(SHANGHAI_TZ).date()
    )
