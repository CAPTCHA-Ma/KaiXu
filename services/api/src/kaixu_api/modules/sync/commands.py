"""统一命令执行器：REST 写接口（Idempotency-Key）与 /sync/push（operationId）共用。

核心保证：
1. 规范化命令哈希一致（动作、实体 ID、基准版本、业务字段、排序后的依赖列表），
   空依赖与省略等价；同一键配不同命令返回 409 / REJECTED OPERATION_ID_REUSED。
2. 认证与目标当前权限校验先于回执重放；失权范围返回 403 MEMBERSHIP_REVOKED。
3. 新执行时在一个数据库事务内原子提交：业务写入 + 范围 revision 自增 + operation_log 终态回执。
"""

from __future__ import annotations

import hashlib
import json
from datetime import UTC, datetime
from typing import Any
from uuid import UUID

from pydantic import BaseModel, ValidationError
from sqlalchemy.exc import IntegrityError
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.errors import AppError
from kaixu_api.modules.resources.models import Resource
from kaixu_api.modules.resources.repository import ResourceRepository
from kaixu_api.modules.resources.schemas import (
    ResourceCreateFields,
    ResourceDeleteResponse,
    ResourceLinkFields,
    ResourcePatchFields,
    ResourceResponse,
)
from kaixu_api.modules.resources.service import ResourceService
from kaixu_api.modules.scheduling.models import FixedEvent, WorkSession
from kaixu_api.modules.scheduling.repository import SchedulingRepository
from kaixu_api.modules.scheduling.schemas import (
    FixedEventCreateFields,
    FixedEventPatchFields,
    FixedEventResponse,
    WorkSessionCreateFields,
    WorkSessionPatchFields,
    WorkSessionResponse,
)
from kaixu_api.modules.scheduling.service import SchedulingService
from kaixu_api.modules.sync.models import OperationLog
from kaixu_api.modules.sync.repository import OperationLogRepository
from kaixu_api.modules.sync.schemas import (
    AppliedResult,
    FieldErrorItem,
    FinalErrorResult,
    FinalOperationResult,
    SyncOperationType,
)
from kaixu_api.modules.sync.scopes import parse_workspace_scope, workspace_scope_key
from kaixu_api.modules.tasks.models import Task, TaskUserState
from kaixu_api.modules.tasks.repository import TaskRepository
from kaixu_api.modules.tasks.schemas import (
    TaskCompleteFields,
    TaskCompleteResponse,
    TaskCompleteSessionsSummary,
    TaskCreateFields,
    TaskMyStateFields,
    TaskPatchFields,
    TaskResponse,
)
from kaixu_api.modules.tasks.service import TaskService
from kaixu_api.modules.workspaces import policy as ws_policy
from kaixu_api.modules.workspaces.models import Workspace
from kaixu_api.modules.workspaces.repository import WorkspaceRepository
from kaixu_api.modules.workspaces.schemas import (
    CourseRelationNone,
    EmptyPayload,
    WorkspaceCreateFields,
    WorkspacePatchFields,
    WorkspaceResponse,
)
from kaixu_api.modules.workspaces.service import WorkspaceService

_ENTITY_TYPE_BY_OP: dict[SyncOperationType, str] = {
    "WORKSPACE_CREATE": "WORKSPACE",
    "WORKSPACE_UPDATE": "WORKSPACE",
    "WORKSPACE_ARCHIVE": "WORKSPACE",
    "WORKSPACE_RESTORE": "WORKSPACE",
    "TASK_CREATE": "TASK",
    "TASK_UPDATE": "TASK",
    "TASK_DELETE": "TASK",
    "TASK_COMPLETE": "TASK",
    "TASK_REOPEN": "TASK",
    "FIXED_EVENT_CREATE": "FIXED_EVENT",
    "FIXED_EVENT_UPDATE": "FIXED_EVENT",
    "FIXED_EVENT_DELETE": "FIXED_EVENT",
    "WORK_SESSION_CREATE": "WORK_SESSION",
    "WORK_SESSION_UPDATE": "WORK_SESSION",
    "WORK_SESSION_DELETE": "WORK_SESSION",
    "TASK_USER_STATE_CREATE": "TASK_USER_STATE",
    "TASK_USER_STATE_UPDATE": "TASK_USER_STATE",
    "RESOURCE_CREATE": "RESOURCE",
    "RESOURCE_UPDATE": "RESOURCE",
    "RESOURCE_DELETE": "RESOURCE",
    "RESOURCE_LINK_CREATE": "RESOURCE",
    "RESOURCE_LINK_DELETE": "RESOURCE",
}

_PATCH_OP_TYPES = frozenset(
    {
        "WORKSPACE_UPDATE",
        "TASK_UPDATE",
        "FIXED_EVENT_UPDATE",
        "WORK_SESSION_UPDATE",
        "RESOURCE_UPDATE",
    }
)
_EMPTY_PAYLOAD_OP_TYPES = frozenset(
    {
        "WORKSPACE_ARCHIVE",
        "WORKSPACE_RESTORE",
        "TASK_DELETE",
        "TASK_REOPEN",
        "FIXED_EVENT_DELETE",
        "WORK_SESSION_DELETE",
        "RESOURCE_DELETE",
    }
)

_PAYLOAD_MODEL_BY_OP: dict[SyncOperationType, type[BaseModel]] = {
    "WORKSPACE_CREATE": WorkspaceCreateFields,
    "WORKSPACE_UPDATE": WorkspacePatchFields,
    "WORKSPACE_ARCHIVE": EmptyPayload,
    "WORKSPACE_RESTORE": EmptyPayload,
    "TASK_CREATE": TaskCreateFields,
    "TASK_UPDATE": TaskPatchFields,
    "TASK_DELETE": EmptyPayload,
    "TASK_COMPLETE": TaskCompleteFields,
    "TASK_REOPEN": EmptyPayload,
    "FIXED_EVENT_CREATE": FixedEventCreateFields,
    "FIXED_EVENT_UPDATE": FixedEventPatchFields,
    "FIXED_EVENT_DELETE": EmptyPayload,
    "WORK_SESSION_CREATE": WorkSessionCreateFields,
    "WORK_SESSION_UPDATE": WorkSessionPatchFields,
    "WORK_SESSION_DELETE": EmptyPayload,
    "TASK_USER_STATE_CREATE": TaskMyStateFields,
    "TASK_USER_STATE_UPDATE": TaskMyStateFields,
    "RESOURCE_CREATE": ResourceCreateFields,
    "RESOURCE_UPDATE": ResourcePatchFields,
    "RESOURCE_DELETE": EmptyPayload,
    "RESOURCE_LINK_CREATE": ResourceLinkFields,
    "RESOURCE_LINK_DELETE": ResourceLinkFields,
}

_ERROR_HTTP_STATUS: dict[str, tuple[int, str, str]] = {
    "VALIDATION_FAILED": (400, "Validation failed", "请求参数校验未通过，请检查字段格式。"),
    "FORBIDDEN": (403, "Forbidden", "当前角色无法执行该操作。"),
    "MEMBERSHIP_REVOKED": (403, "Membership revoked", "当前账号已失去该工作区的访问权限。"),
    "NOT_FOUND": (404, "Not found", "目标资源不存在或当前账号无权访问。"),
    "VERSION_CONFLICT": (409, "Version conflict", "记录已被其他端修改，请重新读取后再提交。"),
    "ENTITY_DELETED": (409, "Entity deleted", "目标记录已被删除，无法继续修改。"),
    "WORKSPACE_ARCHIVED": (409, "Workspace archived", "工作区已归档，请先恢复后再操作。"),
    "WORKSPACE_NAME_CONFLICT": (
        409,
        "Workspace name conflict",
        "同类型下已存在同名工作区（含已归档），请更换名称。",
    ),
    "ENTITY_ID_CONFLICT": (
        409,
        "Entity id conflict",
        "该实体 ID 已被其他操作使用，请生成新的 ID。",
    ),
    "OPERATION_ID_REUSED": (
        409,
        "Operation id reused",
        "同一操作 ID / 幂等键不能用于不同内容的命令。",
    ),
    "RESOURCE_IN_USE": (409, "Resource in use", "资料仍被任务引用，请先解除关联。"),
    "INVALID_STATE": (409, "Invalid state", "目标当前状态不支持该操作。"),
    "OCCURRENCE_CONFLICT": (409, "Occurrence conflict", "原定课次已有例外，请刷新后再编辑。"),
    "SERIES_HAS_EXCEPTIONS": (
        409,
        "Series has exceptions",
        "本次或后续已有改期或取消，请仅修改本次或先处理例外。",
    ),
    "TIME_ORDER_INVALID": (
        422,
        "Time order invalid",
        "结束时间必须晚于开始时间（半开区间 [startsAt, endsAt)）。",
    ),
}

RestCommandResult = (
    WorkspaceResponse
    | TaskResponse
    | TaskCompleteResponse
    | FixedEventResponse
    | WorkSessionResponse
    | ResourceResponse
    | ResourceDeleteResponse
    | None
)


def compute_command_hash(
    *,
    op_type: SyncOperationType,
    entity_id: UUID,
    base_version: int | None,
    payload: dict[str, Any],
    depends_on: list[UUID] | None = None,
) -> bytes:
    """将逻辑命令规范化后计算 32 字节 SHA-256，供幂等重试与键复用检测。"""
    canonical = {
        "type": op_type,
        "entityId": str(entity_id),
        "baseVersion": base_version,
        "payload": payload,
        "dependsOn": sorted(str(item) for item in depends_on) if depends_on else [],
    }
    encoded = json.dumps(
        canonical,
        sort_keys=True,
        separators=(",", ":"),
        ensure_ascii=False,
    ).encode("utf-8", errors="backslashreplace")
    return hashlib.sha256(encoded).digest()


def normalize_payload_model(op_type: SyncOperationType, model: BaseModel) -> dict[str, Any]:
    """统一将已校验的载荷模型转为规范 dict：PATCH 保留 unset 与 null 的区别，CREATE 展平默认值。"""
    if op_type in _PATCH_OP_TYPES:
        return model.model_dump(by_alias=True, mode="json", exclude_unset=True)
    if op_type in _EMPTY_PAYLOAD_OP_TYPES:
        return {}
    data = model.model_dump(by_alias=True, mode="json")
    if op_type == "WORKSPACE_CREATE" and data["details"] is None:
        data.pop("details")  # Keep receipts issued before workspace profiles.
    if op_type == "TASK_COMPLETE" and data["reviewedSessions"] is None:
        # 保持旧客户端已保存回执的幂等哈希。
        data.pop("reviewedSessions")
    if op_type == "WORK_SESSION_CREATE":
        if not data["isLocked"]:
            # 旧客户端的创建回执不包含默认的未锁定标记。
            data.pop("isLocked")
        if not data.get("stageIds"):
            # 保持未传 stageIds 的历史回执与新客户端空数组回执的幂等哈希一致。
            data.pop("stageIds", None)
    if op_type == "FIXED_EVENT_CREATE":
        # 旧回执哈希包含 workspaceId / description 的 null，但没有新增字段。
        for key in (
            "repeatWeekdays",
            "repeatUntil",
            "reminderOffsetMinutes",
            "seriesId",
            "originalDate",
            "seriesVersion",
        ):
            if data[key] is None:
                data.pop(key)
        if not data["isOverride"]:
            data.pop("isOverride")
        if not data["isCancelled"]:
            data.pop("isCancelled")
    return data


def parse_sync_payload(
    op_type: SyncOperationType,
    raw_payload: dict[str, Any],
) -> tuple[BaseModel, dict[str, Any]]:
    """按命令类型解析并校验 payload，返回 (模型, 规范化 dict)。"""
    model_cls = _PAYLOAD_MODEL_BY_OP[op_type]
    parsed = model_cls.model_validate(raw_payload)
    return parsed, normalize_payload_model(op_type, parsed)


def format_validation_errors(
    exc: ValidationError,
    *,
    prefix: str = "",
) -> list[dict[str, str]]:
    items: list[dict[str, str]] = []
    for err in exc.errors():
        loc_parts = [str(part) for part in err.get("loc", ())]
        if prefix:
            field_path = ".".join([prefix, *loc_parts]) if loc_parts else prefix
        else:
            field_path = ".".join(loc_parts) or "body"
        msg = str(err.get("msg", "Invalid value"))
        if msg.startswith("Value error, "):
            msg = msg.removeprefix("Value error, ")
        items.append({"field": field_path, "message": msg})
    return items


def receipt_to_model(entry: OperationLog) -> FinalOperationResult:
    data = entry.result or {}
    if entry.status == "APPLIED":
        return AppliedResult(
            operation_id=entry.id,
            entity_id=UUID(str(data["entityId"])),
            entity_version=int(data["entityVersion"]),
        )
    errors_raw = data.get("errors")
    errors = (
        [FieldErrorItem(field=e["field"], message=e["message"]) for e in errors_raw]
        if isinstance(errors_raw, list)
        else None
    )
    return FinalErrorResult(
        operation_id=entry.id,
        status=entry.status,  # type: ignore[arg-type]
        code=str(data.get("code") or entry.error_code or "REJECTED"),
        scope_key=data.get("scopeKey"),
        current_version=data.get("currentVersion"),
        linked_task_ids=data.get("linkedTaskIds"),
        errors=errors,
    )


def receipt_error_to_app_error(entry: OperationLog) -> AppError:
    data = entry.result or {}
    code = str(data.get("code") or entry.error_code or "REJECTED")
    status_code, title, detail = _ERROR_HTTP_STATUS.get(
        code,
        (409 if entry.status == "CONFLICT" else 400, code, "操作未通过服务端校验。"),
    )
    extra: dict[str, Any] = {}
    for key in ("scopeKey", "currentVersion", "errors", "linkedTaskIds"):
        if key in data and data[key] is not None:
            extra[key] = data[key]
    return AppError(
        status_code=status_code,
        code=code,
        title=title,
        detail=detail,
        extra=extra,
    )


def operation_id_reused_error() -> AppError:
    return AppError(
        status_code=409,
        code="OPERATION_ID_REUSED",
        title="Operation id reused",
        detail="同一操作 ID / 幂等键不能用于不同内容的命令。",
    )


class CommandExecutor:
    def __init__(self, db_session: AsyncSession) -> None:
        self._db = db_session
        self._op_repo = OperationLogRepository(db_session)
        self._ws_repo = WorkspaceRepository(db_session)
        self._task_repo = TaskRepository(db_session)
        self._sched_repo = SchedulingRepository(db_session)
        self._res_repo = ResourceRepository(db_session)
        self._ws_service = WorkspaceService(db_session)
        self._task_service = TaskService(db_session)
        self._sched_service = SchedulingService(db_session)
        self._res_service = ResourceService(db_session)

    async def _resolve_receipt_workspace_id(self, entry: OperationLog) -> UUID | None:
        if entry.entity_type == "WORKSPACE":
            return entry.entity_id
        if entry.entity_type in ("TASK", "TASK_USER_STATE"):
            task = await self._task_repo.get(entry.entity_id)
            if task is not None:
                return task.workspace_id
            scope_key = (entry.result or {}).get("scopeKey")
            if isinstance(scope_key, str):
                return parse_workspace_scope(scope_key)
        if entry.entity_type == "FIXED_EVENT":
            event = await self._sched_repo.get_event(entry.entity_id)
            if event is not None:
                return event.workspace_id
            scope_key = (entry.result or {}).get("scopeKey")
            if isinstance(scope_key, str):
                return parse_workspace_scope(scope_key)
        if entry.entity_type == "RESOURCE":
            resource = await self._res_repo.get(entry.entity_id)
            if resource is not None:
                return resource.workspace_id
            scope_key = (entry.result or {}).get("scopeKey")
            if isinstance(scope_key, str):
                return parse_workspace_scope(scope_key)
        return None

    async def ensure_receipt_accessible(self, entry: OperationLog, user_id: UUID) -> None:
        """回执查询或重放前复核当前权限；已失权返回 403 MEMBERSHIP_REVOKED，不泄露正文。"""
        ws_id = await self._resolve_receipt_workspace_id(entry)
        if ws_id is None:
            return
        ws, role = await self._ws_service.find_readable(user_id, ws_id)
        if ws is None:
            if await self._ws_repo.has_revoked_membership(ws_id, user_id):
                raise ws_policy.membership_revoked(workspace_scope_key(ws_id))
            if entry.status == "APPLIED":
                raise ws_policy.not_found()
            return
        if entry.operation_type in ("WORKSPACE_ARCHIVE", "WORKSPACE_RESTORE"):
            if ws_policy.effective_role(ws, user_id, role) != "OWNER":
                raise AppError(
                    status_code=403,
                    code="FORBIDDEN",
                    title="Forbidden",
                    detail="当前角色无法确认该管理操作。",
                )

    async def _visible_references(self, entry: OperationLog) -> list[str]:
        resource = await self._res_service.get(entry.user_id, entry.entity_id)
        allowed = {str(tid) for tid in resource.linked_task_ids}
        return [tid for tid in entry.result["linkedTaskIds"] if tid in allowed]

    async def project_receipt(self, entry: OperationLog) -> FinalOperationResult:
        result = receipt_to_model(entry)
        if isinstance(result, FinalErrorResult) and result.linked_task_ids is not None:
            result.linked_task_ids = [UUID(tid) for tid in await self._visible_references(entry)]
        return result

    async def _check_replay(self, entry: OperationLog, user_id: UUID, payload_hash: bytes) -> None:
        await self.ensure_receipt_accessible(entry, user_id)
        if entry.payload_hash != payload_hash:
            raise operation_id_reused_error()

    async def execute_for_sync(
        self,
        *,
        user_id: UUID,
        device_id: str | None,
        operation_id: UUID,
        op_type: SyncOperationType,
        entity_id: UUID,
        base_version: int | None,
        raw_payload: dict[str, Any],
        depends_on: list[UUID] | None,
    ) -> FinalOperationResult:
        """供 /sync/push 调用：单条命令独立事务，返回终态 FinalOperationResult。"""
        parsed_model: BaseModel | None = None
        validation_items: list[dict[str, str]] | None = None
        try:
            parsed_model, normalized_payload = parse_sync_payload(op_type, raw_payload)
        except ValidationError as exc:
            normalized_payload = raw_payload
            validation_items = format_validation_errors(exc, prefix="payload")

        payload_hash = compute_command_hash(
            op_type=op_type,
            entity_id=entity_id,
            base_version=base_version,
            payload=normalized_payload,
            depends_on=depends_on,
        )

        # 1. 先检查已有回执
        existing = await self._op_repo.get(user_id, operation_id)
        if existing is not None:
            await self._check_replay(existing, user_id, payload_hash)
            return await self.project_receipt(existing)

        # 2. 载荷校验失败：落终态 REJECTED 回执
        if validation_items is not None:
            entry = await self._persist_error_receipt(
                user_id=user_id,
                device_id=device_id,
                operation_id=operation_id,
                op_type=op_type,
                entity_id=entity_id,
                base_version=base_version,
                payload_hash=payload_hash,
                status="REJECTED",
                code="VALIDATION_FAILED",
                extra={"errors": validation_items},
            )
            return await self.project_receipt(entry)

        # 3. 执行新命令
        assert parsed_model is not None
        entry = await self._run_new_command(
            user_id=user_id,
            device_id=device_id,
            operation_id=operation_id,
            op_type=op_type,
            entity_id=entity_id,
            base_version=base_version,
            payload_model=parsed_model,
            payload_hash=payload_hash,
        )
        return await self.project_receipt(entry)

    async def execute_for_rest(
        self,
        *,
        user_id: UUID,
        device_id: str | None,
        idempotency_key: UUID,
        op_type: SyncOperationType,
        entity_id: UUID,
        base_version: int | None,
        payload_model: BaseModel,
    ) -> RestCommandResult:
        """供 REST 写端点调用：复用 operation_log 回执，成功时返回当前权限投影。"""
        normalized_payload = normalize_payload_model(op_type, payload_model)
        payload_hash = compute_command_hash(
            op_type=op_type,
            entity_id=entity_id,
            base_version=base_version,
            payload=normalized_payload,
            depends_on=None,
        )

        existing = await self._op_repo.get(user_id, idempotency_key)
        if existing is not None:
            await self._check_replay(existing, user_id, payload_hash)
            return await self._project_confirmed_entity(existing, user_id)

        entry = await self._run_new_command(
            user_id=user_id,
            device_id=device_id,
            operation_id=idempotency_key,
            op_type=op_type,
            entity_id=entity_id,
            base_version=base_version,
            payload_model=payload_model,
            payload_hash=payload_hash,
        )
        return await self._project_confirmed_entity(entry, user_id)

    async def _project_confirmed_entity(
        self, entry: OperationLog, user_id: UUID
    ) -> RestCommandResult:
        if entry.status != "APPLIED":
            error = receipt_error_to_app_error(entry)
            if "linkedTaskIds" in error.extra:
                error.extra["linkedTaskIds"] = await self._visible_references(entry)
            raise error
        if entry.operation_type in ("TASK_DELETE", "FIXED_EVENT_DELETE", "WORK_SESSION_DELETE"):
            return None

        data = entry.result or {}
        record = data.get("record")
        if entry.entity_type == "WORKSPACE":
            if record is None:
                return await self._ws_service.get(user_id, entry.entity_id)
            course_id = data.get("linkedCourseId")
            return await self._ws_service.project_confirmed(
                user_id, entry.entity_id, record, UUID(course_id) if course_id else None
            )
        if entry.entity_type == "TASK":
            current = await self._task_service.get(user_id, entry.entity_id)
            task_dto = TaskResponse.model_validate(record) if record is not None else current
            if entry.operation_type == "TASK_COMPLETE":
                sessions_doc = data.get("sessions") or {
                    "retained": 0,
                    "cancelled": 0,
                    "historicalRetained": 0,
                }
                return TaskCompleteResponse(
                    task=task_dto,
                    sessions=TaskCompleteSessionsSummary.model_validate(sessions_doc),
                )
            return task_dto
        if entry.entity_type == "FIXED_EVENT":
            current_ev = await self._sched_service.get_event(user_id, entry.entity_id)
            return FixedEventResponse.model_validate(record) if record is not None else current_ev
        if entry.entity_type == "RESOURCE":
            if entry.operation_type == "RESOURCE_DELETE":
                return ResourceDeleteResponse(
                    resource_id=entry.entity_id,
                    unlinked_task_count=int(data.get("unlinkedTaskCount", 0)),
                )
            current_res = await self._res_service.get(user_id, entry.entity_id)
            if record is None:
                return current_res
            # 旧回执没有 created_by。只从已授权的资料补录，并过滤已不可见的引用。
            allowed = {str(tid) for tid in current_res.linked_task_ids}
            links = [tid for tid in record["linked_task_ids"] if tid in allowed]
            return ResourceResponse.model_validate(
                {
                    **record,
                    "created_by": current_res.created_by,
                    "linked_task_ids": links,
                    "linked_task_count": len(links),
                }
            )
        current_sess = await self._sched_service.get_session(user_id, entry.entity_id)
        return WorkSessionResponse.model_validate(record) if record is not None else current_sess

    async def _run_new_command(
        self,
        *,
        user_id: UUID,
        device_id: str | None,
        operation_id: UUID,
        op_type: SyncOperationType,
        entity_id: UUID,
        base_version: int | None,
        payload_model: BaseModel,
        payload_hash: bytes,
    ) -> OperationLog:
        now = datetime.now(UTC)
        try:
            dispatched = await self._dispatch(
                user_id=user_id,
                op_type=op_type,
                entity_id=entity_id,
                base_version=base_version,
                payload_model=payload_model,
            )
            sessions_summary: TaskCompleteSessionsSummary | None = None
            unlinked_count: int | None = None
            if isinstance(dispatched, tuple):
                entity, extra_meta = dispatched
                if isinstance(extra_meta, TaskCompleteSessionsSummary):
                    sessions_summary = extra_meta
                else:
                    unlinked_count = int(extra_meta)
            else:
                entity = dispatched

            result_doc: dict[str, Any] = {
                "operationId": str(operation_id),
                "status": "APPLIED",
                "entityId": str(entity_id),
                "entityVersion": entity.version,
            }
            if isinstance(entity, Workspace):
                confirmed = WorkspaceResponse.from_model(
                    entity, course_relation=CourseRelationNone(), allowed_actions=[]
                )
                result_doc["record"] = confirmed.model_dump(
                    mode="json", exclude={"allowed_actions", "course_relation"}
                )
                result_doc["linkedCourseId"] = (
                    str(entity.linked_course_id) if entity.linked_course_id else None
                )
            elif isinstance(entity, Task):
                if op_type != "TASK_DELETE":
                    result_doc["record"] = TaskResponse.from_model(entity).model_dump(mode="json")
                if sessions_summary is not None:
                    result_doc["sessions"] = sessions_summary.model_dump(by_alias=True, mode="json")
            elif isinstance(entity, TaskUserState):
                # 只确认本人版本，分钟数只从 me 快照回读。
                pass
            elif isinstance(entity, FixedEvent):
                if op_type != "FIXED_EVENT_DELETE":
                    result_doc["record"] = FixedEventResponse.from_model(entity).model_dump(
                        mode="json"
                    )
            elif isinstance(entity, Resource):
                if op_type == "RESOURCE_DELETE":
                    result_doc["unlinkedTaskCount"] = unlinked_count or 0
                else:
                    projected = await self._res_service.project(entity)
                    result_doc["record"] = projected.model_dump(mode="json")
            else:
                assert isinstance(entity, WorkSession)
                if op_type != "WORK_SESSION_DELETE":
                    result_doc["record"] = WorkSessionResponse.from_model(entity).model_dump(
                        mode="json"
                    )

            entry = OperationLog(
                user_id=user_id,
                id=operation_id,
                device_id=device_id,
                entity_type=_ENTITY_TYPE_BY_OP[op_type],
                entity_id=entity_id,
                operation_type=op_type,
                base_version=base_version,
                payload_hash=payload_hash,
                status="APPLIED",
                result=result_doc,
                error_code=None,
                created_at=now,
                applied_at=now,
            )
            await self._op_repo.add(entry)
            await self._db.commit()
            return entry
        except AppError as exc:
            await self._db.rollback()
            receipt_status = "CONFLICT" if exc.code == "VERSION_CONFLICT" else "REJECTED"
            return await self._persist_error_receipt(
                user_id=user_id,
                device_id=device_id,
                operation_id=operation_id,
                op_type=op_type,
                entity_id=entity_id,
                base_version=base_version,
                payload_hash=payload_hash,
                status=receipt_status,
                code=exc.code,
                extra=exc.extra,
            )
        except IntegrityError:
            await self._db.rollback()
            raced = await self._op_repo.get(user_id, operation_id)
            if raced is not None:
                await self._check_replay(raced, user_id, payload_hash)
                return raced
            code = await self._identify_unique_conflict(user_id, op_type, entity_id, payload_model)
            if code is None:
                raise
            return await self._persist_error_receipt(
                user_id=user_id,
                device_id=device_id,
                operation_id=operation_id,
                op_type=op_type,
                entity_id=entity_id,
                base_version=base_version,
                payload_hash=payload_hash,
                status="REJECTED",
                code=code,
                extra={},
            )

    async def _identify_unique_conflict(
        self,
        user_id: UUID,
        op_type: SyncOperationType,
        entity_id: UUID,
        payload: BaseModel,
    ) -> str | None:
        if op_type == "TASK_CREATE":
            return "ENTITY_ID_CONFLICT" if await self._task_repo.get(entity_id) else None
        if isinstance(payload, FixedEventPatchFields) and payload.next_series_id is not None:
            if await self._sched_repo.get_event(payload.next_series_id):
                return "ENTITY_ID_CONFLICT"
        if op_type == "FIXED_EVENT_CREATE":
            return "ENTITY_ID_CONFLICT" if await self._sched_repo.get_event(entity_id) else None
        if op_type == "WORK_SESSION_CREATE":
            return "ENTITY_ID_CONFLICT" if await self._sched_repo.get_session(entity_id) else None
        if op_type == "RESOURCE_CREATE":
            return "ENTITY_ID_CONFLICT" if await self._res_repo.get(entity_id) else None

        workspace = await self._ws_repo.get(entity_id)
        if isinstance(payload, WorkspaceCreateFields):
            if workspace is not None:
                return "ENTITY_ID_CONFLICT"
            if await self._ws_repo.name_taken(
                owner_user_id=user_id, kind=payload.kind, name=payload.name
            ):
                return "WORKSPACE_NAME_CONFLICT"
        if isinstance(payload, WorkspacePatchFields) and workspace and payload.name is not None:
            if await self._ws_repo.name_taken(
                owner_user_id=workspace.owner_user_id,
                kind=workspace.kind,
                name=payload.name,
                exclude_id=entity_id,
            ):
                return "WORKSPACE_NAME_CONFLICT"
        return None

    async def _dispatch(
        self,
        *,
        user_id: UUID,
        op_type: SyncOperationType,
        entity_id: UUID,
        base_version: int | None,
        payload_model: BaseModel,
    ) -> (
        Workspace
        | Task
        | TaskUserState
        | FixedEvent
        | WorkSession
        | Resource
        | tuple[Task, TaskCompleteSessionsSummary]
        | tuple[Resource, int]
    ):
        if op_type == "WORKSPACE_CREATE":
            assert isinstance(payload_model, WorkspaceCreateFields)
            return await self._ws_service.create(
                user_id=user_id, workspace_id=entity_id, fields=payload_model
            )
        if op_type == "WORKSPACE_UPDATE":
            assert isinstance(payload_model, WorkspacePatchFields)
            assert base_version is not None
            return await self._ws_service.update(
                user_id=user_id,
                workspace_id=entity_id,
                base_version=base_version,
                fields=payload_model,
            )
        if op_type == "WORKSPACE_ARCHIVE":
            assert base_version is not None
            return await self._ws_service.archive(
                user_id=user_id, workspace_id=entity_id, base_version=base_version
            )
        if op_type == "WORKSPACE_RESTORE":
            assert base_version is not None
            return await self._ws_service.restore(
                user_id=user_id, workspace_id=entity_id, base_version=base_version
            )
        if op_type == "TASK_CREATE":
            assert isinstance(payload_model, TaskCreateFields)
            return await self._task_service.create(
                user_id=user_id, task_id=entity_id, fields=payload_model
            )
        if op_type == "TASK_UPDATE":
            assert isinstance(payload_model, TaskPatchFields)
            assert base_version is not None
            return await self._task_service.update(
                user_id=user_id,
                task_id=entity_id,
                base_version=base_version,
                fields=payload_model,
            )
        if op_type == "TASK_DELETE":
            return await self._task_service.delete(
                user_id=user_id,
                task_id=entity_id,
                base_version=base_version,
            )
        if op_type == "TASK_COMPLETE":
            assert isinstance(payload_model, TaskCompleteFields)
            assert base_version is not None
            return await self._task_service.complete(
                user_id=user_id,
                task_id=entity_id,
                base_version=base_version,
                session_policy=payload_model.session_policy,
                reviewed_sessions=payload_model.reviewed_sessions,
            )
        if op_type == "TASK_REOPEN":
            assert base_version is not None
            return await self._task_service.reopen(
                user_id=user_id,
                task_id=entity_id,
                base_version=base_version,
            )
        if op_type == "FIXED_EVENT_CREATE":
            assert isinstance(payload_model, FixedEventCreateFields)
            return await self._sched_service.create_event(
                user_id=user_id, event_id=entity_id, fields=payload_model
            )
        if op_type == "FIXED_EVENT_UPDATE":
            assert isinstance(payload_model, FixedEventPatchFields)
            assert base_version is not None
            return await self._sched_service.update_event(
                user_id=user_id,
                event_id=entity_id,
                base_version=base_version,
                fields=payload_model,
            )
        if op_type == "FIXED_EVENT_DELETE":
            return await self._sched_service.delete_event(
                user_id=user_id,
                event_id=entity_id,
                base_version=base_version,
            )
        if op_type in ("TASK_USER_STATE_CREATE", "TASK_USER_STATE_UPDATE"):
            assert isinstance(payload_model, TaskMyStateFields)
            return await self._task_service.upsert_my_state_in_tx(
                user_id=user_id,
                task_id=entity_id,
                remaining_minutes=payload_model.remaining_minutes,
                base_version=base_version if base_version is not None else 0,
            )
        if op_type == "WORK_SESSION_CREATE":
            assert isinstance(payload_model, WorkSessionCreateFields)
            return await self._sched_service.create_session(
                user_id=user_id, session_id=entity_id, fields=payload_model
            )
        if op_type == "WORK_SESSION_UPDATE":
            assert isinstance(payload_model, WorkSessionPatchFields)
            assert base_version is not None
            return await self._sched_service.update_session(
                user_id=user_id,
                session_id=entity_id,
                base_version=base_version,
                fields=payload_model,
            )
        if op_type == "WORK_SESSION_DELETE":
            return await self._sched_service.cancel_session(
                user_id=user_id,
                session_id=entity_id,
                base_version=base_version,
            )
        if op_type == "RESOURCE_CREATE":
            assert isinstance(payload_model, ResourceCreateFields)
            return await self._res_service.create(
                user_id=user_id, resource_id=entity_id, fields=payload_model
            )
        if op_type == "RESOURCE_UPDATE":
            assert isinstance(payload_model, ResourcePatchFields)
            assert base_version is not None
            return await self._res_service.update(
                user_id=user_id,
                resource_id=entity_id,
                base_version=base_version,
                fields=payload_model,
            )
        if op_type == "RESOURCE_DELETE":
            return await self._res_service.delete(
                user_id=user_id,
                resource_id=entity_id,
                base_version=base_version,
            )
        if op_type == "RESOURCE_LINK_CREATE":
            assert isinstance(payload_model, ResourceLinkFields)
            resource, _, _ = await self._res_service.link_task_in_tx(
                user_id=user_id,
                resource_id=entity_id,
                task_id=payload_model.task_id,
            )
            return resource
        assert op_type == "RESOURCE_LINK_DELETE"
        assert isinstance(payload_model, ResourceLinkFields)
        return await self._res_service.unlink_task_in_tx(
            user_id=user_id,
            resource_id=entity_id,
            task_id=payload_model.task_id,
        )

    async def _persist_error_receipt(
        self,
        *,
        user_id: UUID,
        device_id: str | None,
        operation_id: UUID,
        op_type: SyncOperationType,
        entity_id: UUID,
        base_version: int | None,
        payload_hash: bytes,
        status: str,
        code: str,
        extra: dict[str, Any],
    ) -> OperationLog:
        now = datetime.now(UTC)
        result_doc: dict[str, Any] = {
            "operationId": str(operation_id),
            "status": status,
            "code": code,
        }
        for key in ("scopeKey", "currentVersion", "errors", "linkedTaskIds"):
            if key in extra and extra[key] is not None:
                result_doc[key] = extra[key]

        entry = OperationLog(
            user_id=user_id,
            id=operation_id,
            device_id=device_id,
            entity_type=_ENTITY_TYPE_BY_OP[op_type],
            entity_id=entity_id,
            operation_type=op_type,
            base_version=base_version,
            payload_hash=payload_hash,
            status=status,
            result=result_doc,
            error_code=code,
            created_at=now,
            applied_at=None,
        )
        try:
            await self._op_repo.add(entry)
            await self._db.commit()
            return entry
        except IntegrityError:
            await self._db.rollback()
            raced = await self._op_repo.get(user_id, operation_id)
            if raced is not None:
                await self._check_replay(raced, user_id, payload_hash)
                return raced
            raise
