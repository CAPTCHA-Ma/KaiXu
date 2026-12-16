"""本人番茄钟状态转换、时间片确认与汇总。"""

from __future__ import annotations

from datetime import UTC, date, datetime, time, timedelta
from typing import Literal
from uuid import UUID

from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm.exc import StaleDataError

from kaixu_api.core.errors import AppError
from kaixu_api.core.pagination import SHANGHAI_TZ, as_utc, to_shanghai
from kaixu_api.modules.focus.models import RUNNING_STATUSES, FocusSession
from kaixu_api.modules.focus.repository import FocusRepository
from kaixu_api.modules.focus.schemas import (
    FocusSegmentInput,
    FocusSegmentResponse,
    FocusSessionResponse,
    FocusStart,
    FocusSummary,
)
from kaixu_api.modules.scheduling.repository import SchedulingRepository
from kaixu_api.modules.tasks.service import TaskService
from kaixu_api.modules.workspaces.service import validation_error


def _conflict(code: str, detail: str, *, current_version: int | None = None) -> AppError:
    return AppError(
        status_code=409,
        code=code,
        title="Conflict",
        detail=detail,
        extra={"currentVersion": current_version} if current_version is not None else None,
    )


def _not_found(detail: str) -> AppError:
    return AppError(status_code=404, code="NOT_FOUND", title="Not found", detail=detail)


def _duration_totals(
    segments: list[FocusSegmentResponse],
    *,
    window: tuple[datetime, datetime] | None = None,
) -> tuple[timedelta, timedelta]:
    foreground = background = timedelta()
    for segment in segments:
        start, end = as_utc(segment.started_at), as_utc(segment.ends_at)
        if window is not None:
            start, end = max(start, window[0]), min(end, window[1])
        duration = max(end - start, timedelta())
        if segment.kind == "FOREGROUND":
            foreground += duration
        else:
            background += duration
    return foreground, background


def _segments(session: FocusSession) -> list[FocusSegmentResponse]:
    return [FocusSegmentResponse.model_validate(item) for item in session.segments]


def _project(session: FocusSession) -> FocusSessionResponse:
    segments = _segments(session)
    foreground, background = _duration_totals(segments)
    return FocusSessionResponse(
        id=session.id,
        client_session_id=session.client_session_id,
        task_id=session.task_id,
        work_session_id=session.work_session_id,
        target_minutes=session.target_minutes,
        status=session.status,
        result=session.result,
        started_at=as_utc(session.started_at).astimezone(SHANGHAI_TZ),
        active_since=to_shanghai(session.active_since),
        ended_at=to_shanghai(session.ended_at),
        foreground_seconds=session.foreground_seconds,
        background_seconds=session.background_seconds,
        effective_seconds=session.effective_seconds,
        ratio=min(1.0, (foreground + background).total_seconds() / (session.target_minutes * 60)),
        note=session.note,
        version=session.version,
        segments=segments,
    )


class FocusService:
    def __init__(self, db: AsyncSession) -> None:
        self._db = db
        self._repo = FocusRepository(db)

    async def _get_owned(
        self, user_id: UUID, session_id: UUID, *, for_update: bool = False
    ) -> FocusSession:
        session = await self._repo.get_owned(user_id, session_id, for_update=for_update)
        if session is None:
            raise _not_found("番茄钟会话不存在或当前账号无权访问。")
        return session

    async def _save(self, session: FocusSession) -> FocusSessionResponse:
        try:
            await self._db.commit()
        except StaleDataError as exc:
            await self._db.rollback()
            raise _conflict("VERSION_CONFLICT", "会话已变化，请刷新后重试。") from exc
        return _project(session)

    async def get(self, user_id: UUID, session_id: UUID) -> FocusSessionResponse:
        return _project(await self._get_owned(user_id, session_id))

    @staticmethod
    def _replay_start(
        session: FocusSession, user_id: UUID, fields: FocusStart
    ) -> FocusSessionResponse:
        if (
            session.user_id != user_id
            or session.task_id != fields.task_id
            or session.work_session_id != fields.work_session_id
            or session.target_minutes != fields.target_minutes
        ):
            raise _conflict("OPERATION_ID_REUSED", "clientSessionId 已用于其他会话。")
        return _project(session)

    async def start(self, user_id: UUID, fields: FocusStart) -> FocusSessionResponse:
        existing = await self._repo.get_by_client_id(fields.client_session_id)
        if existing is not None:
            return self._replay_start(existing, user_id, fields)
        if await TaskService(self._db).find_readable(user_id, fields.task_id) is None:
            raise _not_found("关联任务不存在或当前账号无权访问。")
        if fields.work_session_id is not None:
            work_session = await SchedulingRepository(self._db).get_session(fields.work_session_id)
            if work_session is None or work_session.owner_user_id != user_id:
                raise _not_found("关联工作时段不存在或当前账号无权访问。")
            if (
                work_session.deleted_at is not None
                or work_session.completed_at is not None
                or work_session.cancelled_at is not None
                or work_session.task_id != fields.task_id
            ):
                raise validation_error("workSessionId", "请选择该任务下本人尚未结束的工作时段。")

        session = await self._repo.try_start(user_id, fields, datetime.now(UTC))
        if session is not None:
            return await self._save(session)
        existing = await self._repo.get_by_client_id(fields.client_session_id)
        if existing is not None:
            return self._replay_start(existing, user_id, fields)
        raise _conflict("FOCUS_ALREADY_ACTIVE", "当前账号已有未结束的番茄钟。")

    async def transition(
        self,
        user_id: UUID,
        session_id: UUID,
        *,
        status: Literal["ACTIVE", "PAUSED"],
        base_version: int,
    ) -> FocusSessionResponse:
        session = await self._get_owned(user_id, session_id, for_update=True)
        if session.status == status and session.version == base_version + 1:
            return _project(session)
        if session.version != base_version:
            raise _conflict(
                "VERSION_CONFLICT", "会话已变化，请刷新后重试。", current_version=session.version
            )
        if session.status not in RUNNING_STATUSES:
            raise _conflict("INVALID_STATE", "已结束的番茄钟无法暂停或继续。")
        if session.status == status:
            return _project(session)
        session.status = status
        session.active_since = datetime.now(UTC) if status == "ACTIVE" else None
        return await self._save(session)

    async def add_segments(
        self, user_id: UUID, session_id: UUID, inputs: list[FocusSegmentInput]
    ) -> FocusSessionResponse:
        session = await self._get_owned(user_id, session_id, for_update=True)
        existing = _segments(session)
        by_id = {segment.client_segment_id: segment for segment in existing}
        now = datetime.now(UTC)
        for item in inputs:
            segment = FocusSegmentResponse(
                client_segment_id=item.client_segment_id,
                kind=item.kind,
                started_at=item.started_at,
                ends_at=item.ends_at,
                duration_seconds=int((item.ends_at - item.started_at).total_seconds()),
            )
            confirmed = by_id.get(item.client_segment_id)
            if confirmed is not None:
                if confirmed != segment:
                    raise _conflict("OPERATION_ID_REUSED", "clientSegmentId 已用于其他时间片。")
                continue
            if session.active_since is None:
                raise _conflict("INVALID_STATE", "只有正在运行的会话可以确认新时间片。")
            if item.started_at < as_utc(session.active_since) or item.ends_at > now:
                raise validation_error("segments", "时间片必须位于当前运行区间内。")
            by_id[item.client_segment_id] = segment

        if len(by_id) == len(existing):
            return _project(session)
        ordered = sorted(by_id.values(), key=lambda item: item.started_at)
        adjacent = zip(ordered, ordered[1:], strict=False)
        if any(left.ends_at > right.started_at for left, right in adjacent):
            raise _conflict("FOCUS_SEGMENT_OVERLAP", "同一番茄钟内的时间片不能重叠。")
        foreground, background = _duration_totals(ordered)
        session.segments = [item.model_dump(mode="json", by_alias=True) for item in ordered]
        session.foreground_seconds = int(foreground.total_seconds())
        session.background_seconds = int(background.total_seconds())
        session.effective_seconds = session.foreground_seconds + session.background_seconds
        return await self._save(session)

    async def stop(
        self, user_id: UUID, session_id: UUID, *, note: str | None
    ) -> FocusSessionResponse:
        session = await self._get_owned(user_id, session_id, for_update=True)
        if session.status == "COMPLETED" and (note is None or note == session.note):
            return _project(session)
        if session.status not in RUNNING_STATUSES:
            raise _conflict("INVALID_STATE", "番茄钟已结束。")
        foreground, background = _duration_totals(_segments(session))
        session.status = "COMPLETED"
        session.result = (
            "MET"
            if foreground + background >= timedelta(seconds=session.target_minutes * 42)
            else "NOT_MET"
        )
        session.active_since = None
        session.ended_at = datetime.now(UTC)
        session.note = note or ""
        return await self._save(session)

    async def summarize(self, user_id: UUID, day: date) -> FocusSummary:
        try:
            start = datetime.combine(day, time.min, SHANGHAI_TZ).astimezone(UTC)
            end = datetime.combine(day + timedelta(days=1), time.min, SHANGHAI_TZ).astimezone(UTC)
        except OverflowError as exc:
            raise validation_error("date", "日期超出可查询范围。") from exc

        foreground = background = timedelta()
        session_count = met_count = 0
        for session in await self._repo.list_overlapping(user_id, start, end):
            if as_utc(session.started_at) >= start:
                session_count += 1
                met_count += session.result == "MET"
            session_fg, session_bg = _duration_totals(_segments(session), window=(start, end))
            foreground += session_fg
            background += session_bg
        foreground_seconds = int(foreground.total_seconds())
        background_seconds = int(background.total_seconds())
        return FocusSummary(
            date=day,
            session_count=session_count,
            met_count=met_count,
            foreground_seconds=foreground_seconds,
            background_seconds=background_seconds,
            effective_seconds=foreground_seconds + background_seconds,
        )
