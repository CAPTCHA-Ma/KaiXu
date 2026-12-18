"""同步应用服务：范围对账、批量推送、回执查询与多实体范围快照分页拉取。

范围投影边界：
- workspace:{id}: WORKSPACE -> TASK -> FIXED_EVENT -> RESOURCE（不含任何成员私人时段/剩余估时）
- me: 本人无工作区 TASK -> 本人无工作区 FIXED_EVENT -> 本人 WORK_SESSION -> 本人 TASK_USER_STATE
"""

from __future__ import annotations

from uuid import UUID

from sqlalchemy.exc import OperationalError
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.errors import AppError
from kaixu_api.core.pagination import decode_cursor, encode_cursor, invalid_cursor
from kaixu_api.modules.resources.repository import ResourceRepository
from kaixu_api.modules.resources.service import ResourceService
from kaixu_api.modules.scheduling.repository import SchedulingRepository
from kaixu_api.modules.scheduling.schemas import FixedEventResponse, WorkSessionResponse
from kaixu_api.modules.sync.commands import CommandExecutor
from kaixu_api.modules.sync.repository import OperationLogRepository
from kaixu_api.modules.sync.schemas import (
    FinalErrorResult,
    FinalOperationResult,
    FixedEventSnapshotItem,
    OperationResult,
    PendingErrorResult,
    ResourceSnapshotItem,
    ScopeStateItem,
    SnapshotItem,
    SnapshotPageResponse,
    SyncOperationInput,
    SyncPushResponse,
    SyncScopesResponse,
    TaskSnapshotItem,
    TaskUserStateSnapshotItem,
    WorkSessionSnapshotItem,
    WorkspaceSnapshotItem,
)
from kaixu_api.modules.sync.scopes import (
    ME_SCOPE,
    ScopeRevisionRepository,
    parse_workspace_scope,
    workspace_scope_key,
)
from kaixu_api.modules.tasks.repository import TaskRepository
from kaixu_api.modules.tasks.schemas import TaskMyStateResponse, TaskResponse
from kaixu_api.modules.workspaces import policy as ws_policy
from kaixu_api.modules.workspaces.models import Workspace
from kaixu_api.modules.workspaces.repository import WorkspaceRepository
from kaixu_api.modules.workspaces.service import WorkspaceService

_WS_PHASES = ("WORKSPACE", "TASK", "FIXED_EVENT", "RESOURCE")
_ME_PHASES = ("TASK", "FIXED_EVENT", "WORK_SESSION", "TASK_USER_STATE")


def _validate_batch_envelope(operations: list[SyncOperationInput]) -> None:
    """整批前置校验：禁止重复 operationId、自依赖、循环依赖或同批逆序依赖。"""
    index_by_id: dict[UUID, int] = {}
    errors: list[dict[str, str]] = []

    for idx, op in enumerate(operations):
        if op.operation_id in index_by_id:
            errors.append(
                {
                    "field": f"operations.{idx}.operationId",
                    "message": "同一批次内不能包含重复的 operationId。",
                }
            )
        else:
            index_by_id[op.operation_id] = idx

    for idx, op in enumerate(operations):
        for dep_idx, dep_id in enumerate(op.depends_on or ()):
            if dep_id == op.operation_id:
                errors.append(
                    {
                        "field": f"operations.{idx}.dependsOn.{dep_idx}",
                        "message": "命令不能依赖自身。",
                    }
                )
            elif dep_id in index_by_id and index_by_id[dep_id] > idx:
                errors.append(
                    {
                        "field": f"operations.{idx}.dependsOn.{dep_idx}",
                        "message": "同批依赖必须排在当前命令之前（且不得存在循环依赖）。",
                    }
                )

    if errors:
        raise AppError(
            status_code=400,
            code="VALIDATION_FAILED",
            title="Validation failed",
            detail="同步批次信封校验未通过，请检查操作 ID 与依赖顺序。",
            extra={"errors": errors},
        )


def _snapshot_changed(scope_key: str) -> AppError:
    return AppError(
        status_code=409,
        code="SNAPSHOT_CHANGED",
        title="Snapshot changed",
        detail="范围内容已变化，请重新取得版本。",
        extra={"scopeKey": scope_key},
    )


class SyncService:
    def __init__(self, db_session: AsyncSession) -> None:
        self._db = db_session
        self._op_repo = OperationLogRepository(db_session)
        self._ws_repo = WorkspaceRepository(db_session)
        self._task_repo = TaskRepository(db_session)
        self._sched_repo = SchedulingRepository(db_session)
        self._res_repo = ResourceRepository(db_session)
        self._res_service = ResourceService(db_session)
        self._scopes = ScopeRevisionRepository(db_session)
        self._ws_service = WorkspaceService(db_session)
        self._executor = CommandExecutor(db_session)

    async def reconcile_scopes(
        self,
        *,
        user_id: UUID,
        known_scope_keys: list[str],
    ) -> SyncScopesResponse:
        readable_ws_ids = await self._ws_repo.list_readable_ids(user_id)
        authorized_keys = [ME_SCOPE, *(workspace_scope_key(ws_id) for ws_id in readable_ws_ids)]
        revisions = await self._scopes.get_many(authorized_keys, user_id=user_id)

        known_ws_ids = {
            ws_id for key in known_scope_keys if (ws_id := parse_workspace_scope(key)) is not None
        }
        revoked_ids = await self._ws_repo.list_revoked_workspace_ids(known_ws_ids, user_id)
        revoked_keys = sorted(workspace_scope_key(ws_id) for ws_id in revoked_ids)
        # A removal may have committed between the catalog and the history read.
        # Never advertise the same scope as both revoked and authorized.
        lost = set(revoked_keys)
        authorized_keys = [key for key in authorized_keys if key not in lost]

        return SyncScopesResponse(
            scopes=[
                ScopeStateItem(scope_key=key, revision=str(revisions[key]))
                for key in authorized_keys
            ],
            revoked_scope_keys=revoked_keys,
        )

    async def push_operations(
        self,
        *,
        user_id: UUID,
        device_id: str | None,
        operations: list[SyncOperationInput],
    ) -> SyncPushResponse:
        _validate_batch_envelope(operations)

        results: list[OperationResult] = []
        for op in operations:
            existing = await self._op_repo.get(user_id, op.operation_id)
            if existing is None and op.depends_on:
                unsatisfied = False
                for dep_id in op.depends_on:
                    dep_entry = await self._op_repo.get(user_id, dep_id)
                    if dep_entry is None or dep_entry.status != "APPLIED":
                        unsatisfied = True
                        break
                if unsatisfied:
                    results.append(
                        PendingErrorResult(
                            operation_id=op.operation_id,
                            status="SKIPPED",
                            code="DEPENDENCY_UNSATISFIED",
                        )
                    )
                    continue

            try:
                res = await self._executor.execute_for_sync(
                    user_id=user_id,
                    device_id=device_id,
                    operation_id=op.operation_id,
                    op_type=op.type,
                    entity_id=op.entity_id,
                    base_version=op.base_version,
                    raw_payload=op.payload,
                    depends_on=op.depends_on,
                )
                results.append(res)
            except AppError as exc:
                results.append(
                    FinalErrorResult(
                        operation_id=op.operation_id,
                        status="REJECTED",
                        code=exc.code,
                        scope_key=exc.extra.get("scopeKey"),
                    )
                )
            except OperationalError:
                await self._db.rollback()
                results.append(
                    PendingErrorResult(
                        operation_id=op.operation_id,
                        status="RETRYABLE",
                        code="TEMPORARY_FAILURE",
                    )
                )

        return SyncPushResponse(results=results)

    async def get_operation_receipt(
        self,
        *,
        user_id: UUID,
        operation_id: UUID,
    ) -> FinalOperationResult:
        entry = await self._op_repo.get(user_id, operation_id)
        if entry is None:
            raise AppError(
                status_code=404,
                code="OPERATION_NOT_FOUND",
                title="Operation not found",
                detail="未找到该操作回执，请按原命令与原操作 ID 重新提交。",
            )
        await self._executor.ensure_receipt_accessible(entry, user_id)
        return await self._executor.project_receipt(entry)

    async def _fetch_phase_chunk(
        self,
        *,
        phase: str,
        include_recurring: bool,
        user_id: UUID,
        ws_id: UUID | None,
        ws: Workspace | None,
        after_id: UUID | None,
        limit: int,
    ) -> tuple[list[SnapshotItem], UUID | None, bool]:
        """按阶段读取至多 limit 条快照，返回 (items, last_cursor_id, phase_has_more)。"""
        if phase == "WORKSPACE":
            assert ws is not None
            ws_dto = await self._ws_service.project(ws, user_id)
            return [WorkspaceSnapshotItem(record=ws_dto)], None, False

        if phase == "TASK":
            rows = await self._task_repo.list_scope_snapshot(
                user_id=user_id,
                workspace_id=ws_id,
                after_id=after_id,
                limit=limit + 1,
            )
            has_more = len(rows) > limit
            page = rows[:limit]
            items: list[SnapshotItem] = [
                TaskSnapshotItem(
                    record=TaskResponse.from_model(row).model_copy(
                        update={"last_modified_by": row.last_modified_by}
                    )
                    if ws is not None and ws.visibility == "SHARED"
                    else TaskResponse.from_model(row)
                )
                for row in page
            ]
            last_id = page[-1].id if page else after_id
            return items, last_id, has_more

        if phase == "FIXED_EVENT":
            ev_rows = await self._sched_repo.list_events_scope_snapshot(
                include_recurring=include_recurring,
                user_id=user_id,
                workspace_id=ws_id,
                after_id=after_id,
                limit=limit + 1,
            )
            has_more = len(ev_rows) > limit
            ev_page = ev_rows[:limit]
            ev_items: list[SnapshotItem] = [
                FixedEventSnapshotItem(record=FixedEventResponse.from_model(row)) for row in ev_page
            ]
            last_id = ev_page[-1].id if ev_page else after_id
            return ev_items, last_id, has_more

        if phase == "RESOURCE":
            assert ws_id is not None
            res_rows = await self._res_repo.list_scope_snapshot(
                workspace_id=ws_id,
                after_id=after_id,
                limit=limit + 1,
            )
            has_more = len(res_rows) > limit
            res_page = res_rows[:limit]
            projected = await self._res_service.project_many(res_page)
            res_items: list[SnapshotItem] = [
                ResourceSnapshotItem(record=item) for item in projected
            ]
            last_id = res_page[-1].id if res_page else after_id
            return res_items, last_id, has_more

        if phase == "WORK_SESSION":
            sess_rows = await self._sched_repo.list_own_sessions_snapshot(
                user_id=user_id,
                after_id=after_id,
                limit=limit + 1,
            )
            has_more = len(sess_rows) > limit
            sess_page = sess_rows[:limit]
            sess_items: list[SnapshotItem] = [
                WorkSessionSnapshotItem(record=WorkSessionResponse.from_model(row))
                for row in sess_page
            ]
            last_id = sess_page[-1].id if sess_page else after_id
            return sess_items, last_id, has_more

        assert phase == "TASK_USER_STATE"
        st_rows = await self._task_repo.list_user_states_snapshot(
            user_id=user_id,
            after_task_id=after_id,
            limit=limit + 1,
        )
        has_more = len(st_rows) > limit
        st_page = st_rows[:limit]
        st_items: list[SnapshotItem] = [
            TaskUserStateSnapshotItem(record=TaskMyStateResponse.from_model(row)) for row in st_page
        ]
        last_id = st_page[-1].task_id if st_page else after_id
        return st_items, last_id, has_more

    async def _probe_next_phase(
        self,
        *,
        phases: tuple[str, ...],
        start_idx: int,
        include_recurring: bool,
        user_id: UUID,
        ws_id: UUID | None,
        ws: Workspace | None,
    ) -> str | None:
        """向后探测是否存在任何非空阶段，避免返回空尾页。"""
        for idx in range(start_idx, len(phases)):
            candidate_phase = phases[idx]
            probe_items, _, _ = await self._fetch_phase_chunk(
                phase=candidate_phase,
                include_recurring=include_recurring,
                user_id=user_id,
                ws_id=ws_id,
                ws=ws,
                after_id=None,
                limit=1,
            )
            if probe_items:
                return candidate_phase
        return None

    async def pull_snapshot(
        self,
        *,
        user_id: UUID,
        scope_key: str,
        revision: str,
        cursor: str | None,
        limit: int,
        include_recurring: bool = False,
    ) -> SnapshotPageResponse:
        current_rev = await self._scopes.get(scope_key, user_id=user_id)
        ws_id = parse_workspace_scope(scope_key)
        ws = None
        if ws_id is not None:
            ws, _ = await self._ws_service.find_readable(user_id, ws_id)
            if ws is None:
                if await self._ws_repo.has_revoked_membership(ws_id, user_id):
                    raise ws_policy.membership_revoked(scope_key)
                raise ws_policy.not_found()

        phases = _ME_PHASES if ws_id is None else _WS_PHASES
        binding = {
            "u": str(user_id),
            "s": scope_key,
            "r": revision,
            "l": limit,
            "recurring": include_recurring,
        }
        phase_idx = 0
        after_id: UUID | None = None
        if cursor is not None:
            data = decode_cursor(cursor, expected=binding)
            try:
                phase_name = str(data["p"])
                after_raw = data.get("a")
                after_id = UUID(after_raw) if after_raw is not None else None
            except (KeyError, TypeError, ValueError) as exc:
                raise invalid_cursor() from exc
            if phase_name not in phases:
                raise invalid_cursor()
            phase_idx = phases.index(phase_name)

        if str(current_rev) != revision:
            raise _snapshot_changed(scope_key)

        items: list[SnapshotItem] = []
        remaining = limit
        next_phase: str | None = None
        next_after_id: UUID | None = None

        while phase_idx < len(phases) and remaining > 0:
            current_phase = phases[phase_idx]
            chunk, last_id, phase_has_more = await self._fetch_phase_chunk(
                phase=current_phase,
                include_recurring=include_recurring,
                user_id=user_id,
                ws_id=ws_id,
                ws=ws,
                after_id=after_id,
                limit=remaining,
            )
            items.extend(chunk)
            remaining -= len(chunk)

            if phase_has_more:
                next_phase = current_phase
                next_after_id = last_id
                break

            phase_idx += 1
            after_id = None

            if remaining == 0 and phase_idx < len(phases):
                found = await self._probe_next_phase(
                    phases=phases,
                    start_idx=phase_idx,
                    include_recurring=include_recurring,
                    user_id=user_id,
                    ws_id=ws_id,
                    ws=ws,
                )
                if found is not None:
                    next_phase = found
                    next_after_id = None
                break

        rev_after = await self._scopes.get(scope_key, user_id=user_id)
        if str(rev_after) != revision:
            raise _snapshot_changed(scope_key)

        has_more = next_phase is not None
        next_cursor = (
            encode_cursor(
                {
                    **binding,
                    "p": next_phase,
                    "a": str(next_after_id) if next_after_id is not None else None,
                }
            )
            if has_more
            else None
        )
        return SnapshotPageResponse(
            scope_key=scope_key,
            revision=revision,
            complete=not has_more,
            next_cursor=next_cursor,
            items=items,
        )
