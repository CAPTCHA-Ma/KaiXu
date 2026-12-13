"""同步应用服务：范围对账、批量推送、回执查询与范围快照分页拉取。"""

from __future__ import annotations

from uuid import UUID

from sqlalchemy.exc import OperationalError
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.errors import AppError
from kaixu_api.core.pagination import decode_cursor, encode_cursor, invalid_cursor
from kaixu_api.modules.sync.commands import CommandExecutor, receipt_to_model
from kaixu_api.modules.sync.repository import OperationLogRepository
from kaixu_api.modules.sync.schemas import (
    FinalErrorResult,
    FinalOperationResult,
    OperationResult,
    PendingErrorResult,
    ScopeStateItem,
    SnapshotItem,
    SnapshotPageResponse,
    SyncOperationInput,
    SyncPushResponse,
    SyncScopesResponse,
    TaskSnapshotItem,
    WorkspaceSnapshotItem,
)
from kaixu_api.modules.sync.scopes import (
    ME_SCOPE,
    ScopeRevisionRepository,
    parse_workspace_scope,
    workspace_scope_key,
)
from kaixu_api.modules.tasks.repository import TaskRepository
from kaixu_api.modules.tasks.schemas import TaskResponse
from kaixu_api.modules.workspaces import policy as ws_policy
from kaixu_api.modules.workspaces.repository import WorkspaceRepository
from kaixu_api.modules.workspaces.service import WorkspaceService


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
            ws_id
            for key in known_scope_keys
            if (ws_id := parse_workspace_scope(key)) is not None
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
            # 1. 若已有终态回执，直接交由执行器做权限与哈希复核后重放
            existing = await self._op_repo.get(user_id, op.operation_id)
            if existing is None and op.depends_on:
                # 2. 校验前置依赖是否均已 APPLIED；未满足则返回非终态 SKIPPED，不落回执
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
        return receipt_to_model(entry)

    async def pull_snapshot(
        self,
        *,
        user_id: UUID,
        scope_key: str,
        revision: str,
        cursor: str | None,
        limit: int,
    ) -> SnapshotPageResponse:
        # Read the revision before loading any records used to construct the page.
        current_rev = await self._scopes.get(scope_key, user_id=user_id)
        ws_id = parse_workspace_scope(scope_key)
        ws = None
        if ws_id is not None:
            ws, _ = await self._ws_service.find_readable(user_id, ws_id)
            if ws is None:
                if await self._ws_repo.has_revoked_membership(ws_id, user_id):
                    raise ws_policy.membership_revoked(scope_key)
                raise ws_policy.not_found()

        # 游标绑定账号、范围、revision 和原 limit
        binding = {
            "u": str(user_id),
            "s": scope_key,
            "r": revision,
            "l": limit,
        }
        phase = "START"
        after_id: UUID | None = None
        if cursor is not None:
            data = decode_cursor(cursor, expected=binding)
            try:
                phase = str(data["p"])
                after_raw = data.get("a")
                after_id = UUID(after_raw) if after_raw is not None else None
            except (KeyError, TypeError, ValueError) as exc:
                raise invalid_cursor() from exc
            if phase != "TASK":
                raise invalid_cursor()

        # 核对范围 revision
        if str(current_rev) != revision:
            raise _snapshot_changed(scope_key)

        items: list[SnapshotItem] = []
        has_more = False
        next_after_id: UUID | None = None

        if ws_id is None:
            # me 范围：本人无工作区任务
            rows = await self._task_repo.list_scope_snapshot(
                user_id=user_id,
                workspace_id=None,
                after_id=after_id,
                limit=limit + 1,
            )
            has_more = len(rows) > limit
            page = rows[:limit]
            items = [TaskSnapshotItem(record=TaskResponse.from_model(row)) for row in page]
            if has_more:
                next_after_id = page[-1].id
        else:
            # workspace:{id} 范围：首页首条为 WORKSPACE 投影，后续为直属 TASK
            assert ws is not None
            remaining = limit
            if phase == "START":
                ws_dto = await self._ws_service.project(ws, user_id)
                items.append(WorkspaceSnapshotItem(record=ws_dto))
                remaining -= 1

            if remaining == 0:
                # limit == 1 的首页仅装下工作区本身，探测是否存在任务以决定是否翻页
                probe = await self._task_repo.list_scope_snapshot(
                    user_id=user_id,
                    workspace_id=ws_id,
                    after_id=None,
                    limit=1,
                )
                has_more = len(probe) > 0
                next_after_id = None
            else:
                rows = await self._task_repo.list_scope_snapshot(
                    user_id=user_id,
                    workspace_id=ws_id,
                    after_id=after_id,
                    limit=remaining + 1,
                )
                has_more = len(rows) > remaining
                page = rows[:remaining]
                items.extend(TaskSnapshotItem(record=TaskResponse.from_model(row)) for row in page)
                if has_more:
                    next_after_id = page[-1].id

        # 结束读取前二次核对 revision，避免并发写入导致跨版本脏页
        rev_after = await self._scopes.get(scope_key, user_id=user_id)
        if str(rev_after) != revision:
            raise _snapshot_changed(scope_key)

        next_cursor = (
            encode_cursor(
                {
                    **binding,
                    "p": "TASK",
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
