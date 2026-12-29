"""固定事件与本人工作时段应用服务。

写命令方法只在当前事务中暂存变更并递增范围 revision，由 CommandExecutor 统一提交与落回执，
确保 REST 与 /sync/push 复用同一份业务逻辑与幂等保证。
"""

from __future__ import annotations

from datetime import UTC, date, datetime, time, timedelta
from uuid import UUID

from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.errors import AppError
from kaixu_api.core.pagination import (
    SHANGHAI_TZ,
    as_utc,
    decode_cursor,
    encode_cursor,
    invalid_cursor,
    to_shanghai,
)
from kaixu_api.modules.scheduling import policy, recurrence
from kaixu_api.modules.scheduling.models import FixedEvent, WorkSession
from kaixu_api.modules.scheduling.repository import SchedulingRepository
from kaixu_api.modules.scheduling.schemas import (
    ConflictCheckRequest,
    ConflictCheckResponse,
    ConflictItemResponse,
    DeadlineWarningResponse,
    FixedEventCreateFields,
    FixedEventListResponse,
    FixedEventPatchFields,
    FixedEventResponse,
    WorkSessionCreateFields,
    WorkSessionListResponse,
    WorkSessionPatchFields,
    WorkSessionResponse,
)
from kaixu_api.modules.sync.scopes import (
    ME_SCOPE,
    ScopeRevisionRepository,
    task_scope_key,
    workspace_scope_key,
)
from kaixu_api.modules.tasks import policy as task_policy
from kaixu_api.modules.tasks.models import Task
from kaixu_api.modules.tasks.repository import TaskRepository
from kaixu_api.modules.tasks.service import TaskService
from kaixu_api.modules.workspaces import policy as ws_policy
from kaixu_api.modules.workspaces.repository import WorkspaceRepository
from kaixu_api.modules.workspaces.service import WorkspaceService


class SchedulingService:
    def __init__(self, db_session: AsyncSession) -> None:
        self._db = db_session
        self._repo = SchedulingRepository(db_session)
        self._ws_repo = WorkspaceRepository(db_session)
        self._workspaces = WorkspaceService(db_session)
        self._task_repo = TaskRepository(db_session)
        self._tasks = TaskService(db_session)
        self._scopes = ScopeRevisionRepository(db_session)

    # ------------------------------------------------------------------ FixedEvent 读取

    async def find_readable_event(self, user_id: UUID, event_id: UUID) -> FixedEvent | None:
        event = await self._repo.get_event(event_id)
        if event is None or event.deleted_at is not None:
            return None
        if event.workspace_id is None:
            return event if event.owner_user_id == user_id else None
        ws, role = await self._workspaces.find_readable(user_id, event.workspace_id)
        if not policy.can_read_event(event, user_id, workspace=ws, member_role=role):
            return None
        return event

    async def get_event(self, user_id: UUID, event_id: UUID) -> FixedEventResponse:
        event = await self.find_readable_event(user_id, event_id)
        if event is None:
            raise policy.event_not_found()
        return FixedEventResponse.from_model(event)

    async def list_events(
        self,
        *,
        user_id: UUID,
        workspace_id: UUID | None,
        window_from: datetime | None,
        window_to: datetime | None,
        cursor: str | None,
        limit: int,
        include_recurring: bool = False,
    ) -> FixedEventListResponse:
        if workspace_id is not None:
            ws, _ = await self._workspaces.find_readable(user_id, workspace_id)
            if ws is None:
                if await self._ws_repo.has_revoked_membership(workspace_id, user_id):
                    raise ws_policy.membership_revoked(workspace_scope_key(workspace_id))
                raise ws_policy.not_found()
        if window_from is not None and window_to is not None:
            policy.ensure_time_order(window_from, window_to)

        binding = {
            "u": str(user_id),
            "f": {
                "workspaceId": str(workspace_id) if workspace_id else None,
                "includeRecurring": include_recurring,
                "from": as_utc(window_from).isoformat() if window_from else None,
                "to": as_utc(window_to).isoformat() if window_to else None,
            },
        }
        after: tuple[datetime, UUID] | None = None
        if cursor:
            data = decode_cursor(cursor, expected=binding)
            try:
                after = (as_utc(datetime.fromisoformat(data["s"])), UUID(data["i"]))
            except (KeyError, TypeError, ValueError) as exc:
                raise invalid_cursor() from exc

        rows = await self._repo.list_readable_events(
            include_recurring=include_recurring,
            user_id=user_id,
            workspace_id=workspace_id,
            window_from=as_utc(window_from) if window_from else None,
            window_to=as_utc(window_to) if window_to else None,
            after=after,
            limit=limit + 1,
        )
        has_more = len(rows) > limit
        page = rows[:limit]
        next_cursor = None
        if has_more:
            last = page[-1]
            next_cursor = encode_cursor(
                {**binding, "s": as_utc(last.starts_at).isoformat(), "i": str(last.id)}
            )
        return FixedEventListResponse(
            items=[FixedEventResponse.from_model(row) for row in page],
            next_cursor=next_cursor,
        )

    # ------------------------------------------------------------------ FixedEvent 写命令

    async def _load_event_for_write(
        self,
        *,
        user_id: UUID,
        event_id: UUID,
        base_version: int | None,
    ) -> FixedEvent:
        probe = await self._repo.get_event(event_id)
        if probe is None:
            raise policy.event_not_found()
        if probe.workspace_id is not None:
            await self._workspaces.ensure_write_access(
                user_id,
                probe.workspace_id,
                ws_policy.ACTION_UPDATE,
                for_update=True,
            )
        elif probe.owner_user_id != user_id:
            raise policy.event_not_found()

        event = await self._repo.get_event(event_id, for_update=True)
        if event is None:
            raise policy.event_not_found()
        if event.deleted_at is not None:
            raise policy.entity_deleted("固定事件")
        if base_version is not None:
            policy.ensure_event_version(event, base_version)
        return event

    async def _ensure_no_exceptions(self, series_id: UUID, since: date | None) -> None:
        # 调用方已锁定系列。创建例外也先锁同一行，避免检查与拆分之间插入例外。
        if await self._repo.has_exception(series_id, since=since):
            message = "本次或后续已有改期或取消，请仅修改本次或先处理例外。"
            raise AppError(
                status_code=409,
                code="SERIES_HAS_EXCEPTIONS",
                title="Series has exceptions",
                detail=message,
                extra={"errors": [{"field": "splitFrom", "message": message}]},
            )

    async def _ensure_free_id(self, event_id: UUID) -> None:
        if await self._repo.get_event(event_id) is not None:
            raise AppError(
                status_code=409,
                code="ENTITY_ID_CONFLICT",
                title="Entity id conflict",
                detail="该实体 ID 已被其他操作使用，请生成新的 ID。",
            )

    async def create_event(
        self,
        *,
        user_id: UUID,
        event_id: UUID,
        fields: FixedEventCreateFields,
    ) -> FixedEvent:
        policy.ensure_time_order(fields.starts_at, fields.ends_at)
        recurrence.validate_rule(fields.starts_at, fields.repeat_weekdays, fields.repeat_until)
        start, end = as_utc(fields.starts_at), as_utc(fields.ends_at)
        if fields.series_id is not None:
            assert fields.original_date is not None and fields.series_version is not None
            series = await self._load_event_for_write(
                user_id=user_id, event_id=fields.series_id, base_version=fields.series_version
            )
            if series.workspace_id != fields.workspace_id:
                raise recurrence.invalid("workspaceId", "账号课次例外必须与原系列在同一范围。")
            recurrence.ensure_occurrence(series, fields.original_date)
            if await self._repo.has_exception(series.id, on=fields.original_date):
                raise AppError(
                    status_code=409,
                    code="OCCURRENCE_CONFLICT",
                    title="Occurrence conflict",
                    detail="原定课次已有例外，请刷新后再编辑。",
                )
            if fields.is_cancelled:
                start, end = recurrence.period(series, fields.original_date)
        elif fields.workspace_id is not None:
            await self._workspaces.ensure_write_access(
                user_id,
                fields.workspace_id,
                ws_policy.ACTION_UPDATE,
                for_update=True,
            )

        await self._ensure_free_id(event_id)
        now = datetime.now(UTC)
        event = FixedEvent(
            id=event_id,
            workspace_id=fields.workspace_id,
            owner_user_id=user_id,
            title=fields.title,
            description=fields.description,
            starts_at=start,
            ends_at=end,
            repeat_weekdays=fields.repeat_weekdays,
            repeat_until=fields.repeat_until,
            series_id=fields.series_id,
            original_date=fields.original_date,
            is_override=fields.is_override,
            is_cancelled=fields.is_cancelled,
            reminder_offset_minutes=fields.reminder_offset_minutes,
            version=1,
            last_modified_by=user_id,
            created_at=now,
            updated_at=now,
        )
        await self._repo.add_event(event)
        await self._scopes.bump(task_scope_key(event.workspace_id), user_id=user_id)
        return event

    async def update_event(
        self,
        *,
        user_id: UUID,
        event_id: UUID,
        base_version: int,
        fields: FixedEventPatchFields,
    ) -> FixedEvent:
        event = await self._load_event_for_write(
            user_id=user_id, event_id=event_id, base_version=base_version
        )
        provided = fields.model_fields_set
        next_start = (
            as_utc(fields.starts_at)
            if "starts_at" in provided and fields.starts_at
            else as_utc(event.starts_at)
        )
        next_end = (
            as_utc(fields.ends_at)
            if "ends_at" in provided and fields.ends_at
            else as_utc(event.ends_at)
        )
        policy.ensure_time_order(next_start, next_end)

        if "is_cancelled" in provided and not event.is_override and fields.is_cancelled:
            raise recurrence.invalid("isCancelled", "只有例外课次可以取消。")
        if event.is_override and (fields.repeat_weekdays or fields.repeat_until):
            raise recurrence.invalid("repeatWeekdays", "例外课次不能设置重复规则。")

        weekdays = (
            fields.repeat_weekdays if "repeat_weekdays" in provided else event.repeat_weekdays
        )
        until = fields.repeat_until if "repeat_until" in provided else event.repeat_until
        if event.repeat_until is not None:
            await self._ensure_no_exceptions(event.id, fields.split_from)
        recurrence.validate_rule(next_start, weekdays, until)

        target = event
        if fields.split_from is not None:
            assert fields.next_series_id is not None
            recurrence.ensure_occurrence(event, fields.split_from)
            start_day = recurrence.local_day(next_start)
            if (
                fields.split_from <= recurrence.local_day(event.starts_at)
                or start_day < fields.split_from
                or not weekdays
                or start_day.isoweekday() not in weekdays
            ):
                raise recurrence.invalid(
                    "splitFrom", "首课请编辑整个系列，后续起点须符合新规则且不能提前。"
                )
            previous_end = fields.split_from - timedelta(days=1)
            recurrence.validate_rule(event.starts_at, event.repeat_weekdays, previous_end)
            await self._ensure_free_id(fields.next_series_id)
            target = FixedEvent(
                id=fields.next_series_id,
                owner_user_id=event.owner_user_id,
                workspace_id=event.workspace_id,
                title=event.title,
                description=event.description,
                reminder_offset_minutes=event.reminder_offset_minutes,
                last_modified_by=user_id,
                version=1,
            )
            event.repeat_until = previous_end
            self._db.add(target)

        if "title" in provided and fields.title is not None:
            target.title = fields.title
        if "description" in provided:
            target.description = fields.description
        if "reminder_offset_minutes" in provided:
            target.reminder_offset_minutes = fields.reminder_offset_minutes
        if "is_cancelled" in provided:
            target.is_cancelled = fields.is_cancelled
        # 取消已改期课次保留最后一次有效区间。只有显式恢复才可重新改期。
        if not target.is_cancelled:
            target.starts_at = next_start
            target.ends_at = next_end
        target.repeat_weekdays = weekdays
        target.repeat_until = until

        event.version += 1
        event.last_modified_by = user_id
        event.updated_at = datetime.now(UTC)
        await self._db.flush()
        await self._scopes.bump(task_scope_key(event.workspace_id), user_id=user_id)
        return event

    async def delete_event(
        self,
        *,
        user_id: UUID,
        event_id: UUID,
        base_version: int | None = None,
    ) -> FixedEvent:
        event = await self._load_event_for_write(
            user_id=user_id, event_id=event_id, base_version=base_version
        )
        if base_version is None and (event.repeat_until is not None or event.is_override):
            raise recurrence.invalid("baseVersion", "删除系列或取消例外时需要版本。")
        now = datetime.now(UTC)
        if event.is_override:
            # 删除改期行必须留下取消占位，否则下一次展开会重新显示原课次。
            event.is_cancelled = True
        else:
            event.deleted_at = now
            if event.repeat_until is not None:
                for child in await self._repo.exceptions([event.id], for_update=True):
                    child.deleted_at = now
                    child.version += 1
                    child.last_modified_by = user_id
                    child.updated_at = now
        event.version += 1
        event.last_modified_by = user_id
        event.updated_at = now
        await self._db.flush()
        await self._scopes.bump(task_scope_key(event.workspace_id), user_id=user_id)
        return event

    # ------------------------------------------------------------------ WorkSession 读取（仅本人）

    async def get_session(self, user_id: UUID, session_id: UUID) -> WorkSessionResponse:
        session = await self._repo.get_session(session_id)
        if session is None or session.owner_user_id != user_id:
            raise policy.session_not_found()
        return WorkSessionResponse.from_model(session)

    async def list_sessions(
        self,
        *,
        user_id: UUID,
        task_id: UUID | None,
        window_from: datetime | None,
        window_to: datetime | None,
        include_cancelled: bool,
        cursor: str | None,
        limit: int,
    ) -> WorkSessionListResponse:
        if window_from is not None and window_to is not None:
            policy.ensure_time_order(window_from, window_to)

        binding = {
            "u": str(user_id),
            "f": {
                "taskId": str(task_id) if task_id else None,
                "from": as_utc(window_from).isoformat() if window_from else None,
                "to": as_utc(window_to).isoformat() if window_to else None,
                "includeCancelled": include_cancelled,
            },
        }
        after: tuple[datetime, UUID] | None = None
        if cursor:
            data = decode_cursor(cursor, expected=binding)
            try:
                after = (as_utc(datetime.fromisoformat(data["s"])), UUID(data["i"]))
            except (KeyError, TypeError, ValueError) as exc:
                raise invalid_cursor() from exc

        rows = await self._repo.list_own_sessions(
            user_id=user_id,
            task_id=task_id,
            window_from=as_utc(window_from) if window_from else None,
            window_to=as_utc(window_to) if window_to else None,
            include_cancelled=include_cancelled,
            after=after,
            limit=limit + 1,
        )
        has_more = len(rows) > limit
        page = rows[:limit]
        next_cursor = None
        if has_more:
            last = page[-1]
            next_cursor = encode_cursor(
                {**binding, "s": as_utc(last.starts_at).isoformat(), "i": str(last.id)}
            )
        return WorkSessionListResponse(
            items=[WorkSessionResponse.from_model(row) for row in page],
            next_cursor=next_cursor,
        )

    # ------------------------------------------------------------ WorkSession 写命令（仅本人）

    @staticmethod
    def _validate_stage_ids(task: Task, stage_ids: list[UUID]) -> list[str]:
        if not stage_ids:
            return []
        valid_ids = {
            str(stage["id"])
            for stage in (task.stages or [])
            if isinstance(stage, dict) and stage.get("id") is not None
        }
        invalid = [str(sid) for sid in stage_ids if str(sid) not in valid_ids]
        if invalid:
            raise AppError(
                status_code=400,
                code="VALIDATION_FAILED",
                title="Validation failed",
                detail="所选阶段不属于当前任务或已删除。",
                extra={
                    "errors": [
                        {
                            "field": "stageIds",
                            "message": "所选阶段不属于当前任务或已删除。",
                        }
                    ]
                },
            )
        return [str(sid) for sid in stage_ids]

    async def _check_planning_access(
        self, user_id: UUID, task_id: UUID, *, allow_archived: bool, allow_completed: bool
    ) -> Task:
        # 与任务完成、成员退出保持相同锁序。私人安排只需读取任务的权限。
        probe = await self._task_repo.get(task_id)
        if probe is None or probe.deleted_at is not None:
            raise task_policy.not_found()
        workspace_id = probe.workspace_id
        workspace = role = None
        if workspace_id is not None:
            workspace, role = await self._workspaces.find_readable(
                user_id, workspace_id, for_update=True
            )
            if workspace is None:
                if await self._ws_repo.has_revoked_membership(workspace_id, user_id):
                    raise ws_policy.membership_revoked(workspace_scope_key(workspace_id))
                raise task_policy.not_found()
            if workspace.status == "ARCHIVED" and not allow_archived:
                raise AppError(
                    status_code=409,
                    code="WORKSPACE_ARCHIVED",
                    title="Workspace archived",
                    detail="归档项目仅允许调整或取消本人已有的安排。",
                )
        task = await self._task_repo.get(task_id, for_update=True)
        if (
            task is None
            or task.workspace_id != workspace_id
            or not task_policy.can_read(task, user_id, workspace=workspace, member_role=role)
        ):
            raise task_policy.not_found()
        if task.status == "COMPLETED" and not allow_completed:
            raise task_policy.invalid_state("任务已完成，不能新增或调整安排。")
        return task

    async def require_draft_task(self, user_id: UUID, task_id: UUID, version: int) -> None:
        task = await self._check_planning_access(
            user_id, task_id, allow_archived=False, allow_completed=False
        )
        if task.version != version:
            raise task_policy.invalid_state("任务已变化，请重新生成排程。")

    async def _session_for_change(
        self, user_id: UUID, session_id: UUID, *, action: str | None
    ) -> tuple[WorkSession, Task | None]:
        probe = await self._repo.get_session(session_id)
        if probe is None or probe.owner_user_id != user_id or probe.deleted_at is not None:
            raise policy.session_not_found()
        task_id = probe.task_id
        locked_task: Task | None = None
        if action != "REMOVE":
            if task_id is None:
                raise task_policy.invalid_state("时段已与任务脱链，只能查看或删除。")
            locked_task = await self._check_planning_access(
                user_id,
                task_id,
                allow_archived=action != "COMPLETE",
                allow_completed=action in ("COMPLETE", "CANCEL"),
            )
        row = await self._repo.get_session(session_id, for_update=True)
        if row is None or row.owner_user_id != user_id or row.deleted_at is not None:
            raise policy.session_not_found()
        if row.task_id != task_id:
            raise task_policy.invalid_state("任务关联已变化，请重新核对时段。")
        return row, locked_task

    async def create_session(
        self,
        *,
        user_id: UUID,
        session_id: UUID,
        fields: WorkSessionCreateFields,
    ) -> WorkSession:
        policy.ensure_time_order(fields.starts_at, fields.ends_at)
        if await self._repo.get_session(session_id) is not None:
            raise AppError(
                status_code=409,
                code="ENTITY_ID_CONFLICT",
                title="Entity id conflict",
                detail="该实体 ID 已被其他操作使用，请生成新的 ID。",
            )

        task = await self._check_planning_access(
            user_id, fields.task_id, allow_archived=False, allow_completed=False
        )
        stage_ids = self._validate_stage_ids(task, fields.stage_ids)
        now = datetime.now(UTC)
        ws_session = WorkSession(
            id=session_id,
            task_id=fields.task_id,
            owner_user_id=user_id,
            starts_at=as_utc(fields.starts_at),
            ends_at=as_utc(fields.ends_at),
            note=fields.note,
            stage_ids=stage_ids,
            is_locked=fields.is_locked,
            overlap_confirmed=fields.overlap_confirmed,
            version=1,
            created_at=now,
            updated_at=now,
        )
        await self._repo.add_session(ws_session)
        # 本人工作时段只推进本人 me 范围，严禁进入共享工作区范围
        await self._scopes.bump(ME_SCOPE, user_id=user_id)
        return ws_session

    async def update_session(
        self,
        *,
        user_id: UUID,
        session_id: UUID,
        base_version: int,
        fields: WorkSessionPatchFields,
    ) -> WorkSession:
        ws_session, locked_task = await self._session_for_change(
            user_id, session_id, action=fields.action
        )
        policy.ensure_session_version(ws_session, base_version)
        if fields.action == "REMOVE":
            # 保留墓碑让离线设备清理同一条记录，不删除其历史专注片段。
            ws_session.deleted_at = datetime.now(UTC)
            return await self._save_session_change(user_id, ws_session)
        if ws_session.cancelled_at is not None or ws_session.completed_at is not None:
            raise task_policy.invalid_state("已结束的工作时段无法再编辑。")
        if fields.action == "COMPLETE":
            ws_session.completed_at = datetime.now(UTC)
            return await self._save_session_change(user_id, ws_session)

        provided = fields.model_fields_set
        next_start = (
            as_utc(fields.starts_at)
            if "starts_at" in provided and fields.starts_at is not None
            else as_utc(ws_session.starts_at)
        )
        next_end = (
            as_utc(fields.ends_at)
            if "ends_at" in provided and fields.ends_at is not None
            else as_utc(ws_session.ends_at)
        )
        policy.ensure_time_order(next_start, next_end)

        # 原确认只对核对过的时间有效。只改备注、阶段或锁定时保留，改期须显式重新确认。
        if (next_start, next_end) != (as_utc(ws_session.starts_at), as_utc(ws_session.ends_at)):
            ws_session.overlap_confirmed = False
        if "starts_at" in provided and fields.starts_at is not None:
            ws_session.starts_at = next_start
        if "ends_at" in provided and fields.ends_at is not None:
            ws_session.ends_at = next_end
        if "note" in provided:
            ws_session.note = fields.note
        if "stage_ids" in provided:
            assert fields.stage_ids is not None and locked_task is not None
            ws_session.stage_ids = self._validate_stage_ids(locked_task, fields.stage_ids)
        if "overlap_confirmed" in provided and fields.overlap_confirmed is not None:
            ws_session.overlap_confirmed = fields.overlap_confirmed

        if fields.is_locked is not None:
            ws_session.is_locked = fields.is_locked
        return await self._save_session_change(user_id, ws_session)

    async def _save_session_change(self, user_id: UUID, ws_session: WorkSession) -> WorkSession:
        ws_session.version += 1
        ws_session.updated_at = datetime.now(UTC)
        await self._db.flush()
        await self._scopes.bump(ME_SCOPE, user_id=user_id)
        return ws_session

    async def cancel_session(
        self,
        *,
        user_id: UUID,
        session_id: UUID,
        base_version: int | None = None,
    ) -> WorkSession:
        ws_session, _ = await self._session_for_change(user_id, session_id, action="CANCEL")
        if ws_session.cancelled_at is not None or ws_session.completed_at is not None:
            raise task_policy.invalid_state("该工作时段已结束。")
        if base_version is not None:
            policy.ensure_session_version(ws_session, base_version)

        ws_session.cancelled_at = datetime.now(UTC)
        return await self._save_session_change(user_id, ws_session)

    # ------------------------------------------------------------------ 冲突检测（只读预览）

    async def check_conflicts(
        self,
        *,
        user_id: UUID,
        req: ConflictCheckRequest,
    ) -> ConflictCheckResponse:
        policy.ensure_time_order(req.starts_at, req.ends_at)
        start_utc = as_utc(req.starts_at)
        end_utc = as_utc(req.ends_at)

        conflicts: list[ConflictItemResponse] = []

        # 1. 本人未取消的工作时段重叠（半开区间 [starts_at, ends_at)）
        own_sessions = await self._repo.list_overlapping_own_sessions(
            user_id=user_id,
            starts_at=start_utc,
            ends_at=end_utc,
            exclude_session_id=req.exclude_session_id,
        )
        for sess, task_title in own_sessions:
            conflicts.append(
                ConflictItemResponse(
                    kind="WORK_SESSION_OVERLAP",
                    entity_id=sess.id,
                    title=task_title or (sess.note or "已脱链的工作时段"),
                    starts_at=to_shanghai(sess.starts_at),  # type: ignore[arg-type]
                    ends_at=to_shanghai(sess.ends_at),  # type: ignore[arg-type]
                )
            )

        # 2. 用户可见的固定事件重叠
        events = await self._repo.list_overlapping_events(
            user_id=user_id,
            starts_at=start_utc,
            ends_at=end_utc,
        )
        series_ids = [ev.id for ev in events if ev.repeat_until is not None]
        excluded: dict[UUID, set[date]] = {}
        if series_ids:
            for row in await self._repo.exceptions(series_ids):
                assert row.series_id is not None and row.original_date is not None
                excluded.setdefault(row.series_id, set()).add(row.original_date)
        for ev in events:
            period = recurrence.first_overlap(ev, excluded.get(ev.id, set()), start_utc, end_utc)
            if period is None:
                continue
            conflicts.append(
                ConflictItemResponse(
                    kind="FIXED_EVENT_OVERLAP",
                    entity_id=ev.id,
                    title=ev.title,
                    starts_at=to_shanghai(period[0]),  # type: ignore[arg-type]
                    ends_at=to_shanghai(period[1]),  # type: ignore[arg-type]
                )
            )

        # 3. 任务截止超期提示（仅日期截止按 Asia/Shanghai 当日结束判定，BR13）
        deadline_warning: DeadlineWarningResponse | None = None
        if req.task_id is not None:
            task = await self._tasks.find_readable(user_id, req.task_id)
            if task is None:
                raise task_policy.not_found()
            if task.deadline_at is not None and end_utc > as_utc(task.deadline_at):
                deadline_warning = DeadlineWarningResponse(
                    task_id=task.id,
                    task_title=task.title,
                    deadline_at=to_shanghai(task.deadline_at),
                    message="安排时段晚于任务精确截止时间，确认后可保留且不改写任务截止。",
                )
            elif task.deadline_date is not None:
                # 仅日期截止：当日结束（次日 00:00 Asia/Shanghai）才算超期
                day_end_sh = datetime.combine(
                    task.deadline_date + timedelta(days=1),
                    time.min,
                    tzinfo=SHANGHAI_TZ,
                )
                if end_utc > day_end_sh.astimezone(UTC):
                    deadline_warning = DeadlineWarningResponse(
                        task_id=task.id,
                        task_title=task.title,
                        deadline_date=task.deadline_date.isoformat(),
                        message=(
                            "安排时段晚于任务截止日期（Asia/Shanghai 当日结束），确认后可保留。"
                        ),
                    )

        has_conflicts = len(conflicts) > 0
        return ConflictCheckResponse(
            has_conflicts=has_conflicts,
            conflicts=conflicts,
            deadline_warning=deadline_warning,
            requires_confirmation=has_conflicts or deadline_warning is not None,
        )
