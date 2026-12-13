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
from kaixu_api.modules.tasks.models import Task
from kaixu_api.modules.tasks.repository import TaskRepository
from kaixu_api.modules.tasks.schemas import TaskCreateFields, TaskResponse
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
}

_ERROR_HTTP_STATUS: dict[str, tuple[int, str, str]] = {
    "VALIDATION_FAILED": (400, "Validation failed", "请求参数校验未通过，请检查字段格式。"),
    "FORBIDDEN": (403, "Forbidden", "当前角色无法执行该操作。"),
    "MEMBERSHIP_REVOKED": (403, "Membership revoked", "当前账号已失去该工作区的访问权限。"),
    "NOT_FOUND": (404, "Not found", "目标资源不存在或当前账号无权访问。"),
    "VERSION_CONFLICT": (409, "Version conflict", "记录已被其他端修改，请重新读取后再提交。"),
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
    "INVALID_STATE": (409, "Invalid state", "目标当前状态不支持该操作。"),
}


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
    if op_type == "WORKSPACE_UPDATE":
        return model.model_dump(by_alias=True, mode="json", exclude_unset=True)
    if op_type in ("WORKSPACE_ARCHIVE", "WORKSPACE_RESTORE"):
        return {}
    return model.model_dump(by_alias=True, mode="json")


def parse_sync_payload(
    op_type: SyncOperationType,
    raw_payload: dict[str, Any],
) -> tuple[BaseModel, dict[str, Any]]:
    """按命令类型解析并校验 payload，返回 (模型, 规范化 dict)。"""
    model_cls: type[BaseModel]
    if op_type == "WORKSPACE_CREATE":
        model_cls = WorkspaceCreateFields
    elif op_type == "WORKSPACE_UPDATE":
        model_cls = WorkspacePatchFields
    elif op_type in ("WORKSPACE_ARCHIVE", "WORKSPACE_RESTORE"):
        model_cls = EmptyPayload
    else:
        model_cls = TaskCreateFields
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
    for key in ("scopeKey", "currentVersion", "errors"):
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
        self._ws_service = WorkspaceService(db_session)
        self._task_service = TaskService(db_session)

    async def _resolve_receipt_workspace_id(self, entry: OperationLog) -> UUID | None:
        if entry.entity_type == "WORKSPACE":
            return entry.entity_id
        if entry.entity_type == "TASK":
            task = await self._task_repo.get(entry.entity_id)
            if task is not None:
                return task.workspace_id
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

    async def _check_replay(
        self, entry: OperationLog, user_id: UUID, payload_hash: bytes
    ) -> None:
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
            return receipt_to_model(existing)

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
            return receipt_to_model(entry)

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
        return receipt_to_model(entry)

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
    ) -> WorkspaceResponse | TaskResponse:
        """供 REST 写端点调用：复用 operation_log 回执，成功时返回当前权限投影。"""
        normalized_payload = normalize_payload_model(op_type, payload_model)
        payload_hash = compute_command_hash(
            op_type=op_type,
            entity_id=entity_id,
            base_version=base_version,
            payload=normalized_payload,
            depends_on=None,
        )

        # 1. 先检查已有回执（目标权限校验先于重放）
        existing = await self._op_repo.get(user_id, idempotency_key)
        if existing is not None:
            await self._check_replay(existing, user_id, payload_hash)
            return await self._project_confirmed_entity(existing, user_id)

        # 2. 执行新命令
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
    ) -> WorkspaceResponse | TaskResponse:
        if entry.status != "APPLIED":
            raise receipt_error_to_app_error(entry)
        data = entry.result or {}
        record = data.get("record")
        if entry.entity_type == "WORKSPACE":
            if record is None:
                return await self._ws_service.get(user_id, entry.entity_id)
            course_id = data.get("linkedCourseId")
            return await self._ws_service.project_confirmed(
                user_id, entry.entity_id, record, UUID(course_id) if course_id else None
            )
        current = await self._task_service.get(user_id, entry.entity_id)
        return TaskResponse.model_validate(record) if record is not None else current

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
            entity = await self._dispatch(
                user_id=user_id,
                op_type=op_type,
                entity_id=entity_id,
                base_version=base_version,
                payload_model=payload_model,
            )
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
            else:
                result_doc["record"] = TaskResponse.from_model(entity).model_dump(mode="json")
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
            # 并发幂等竞争：若相同 operation_id 已由另一请求写入，按既有回执处理
            raced = await self._op_repo.get(user_id, operation_id)
            if raced is not None:
                await self._check_replay(raced, user_id, payload_hash)
                return raced
            # 只把已确认的唯一键冲突保存为终态。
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
    ) -> Workspace | Task:
        if op_type == "WORKSPACE_CREATE":
            assert isinstance(payload_model, WorkspaceCreateFields)
            ws = await self._ws_service.create(
                user_id=user_id, workspace_id=entity_id, fields=payload_model
            )
            return ws
        if op_type == "WORKSPACE_UPDATE":
            assert isinstance(payload_model, WorkspacePatchFields)
            assert base_version is not None
            ws = await self._ws_service.update(
                user_id=user_id,
                workspace_id=entity_id,
                base_version=base_version,
                fields=payload_model,
            )
            return ws
        if op_type == "WORKSPACE_ARCHIVE":
            assert base_version is not None
            ws = await self._ws_service.archive(
                user_id=user_id, workspace_id=entity_id, base_version=base_version
            )
            return ws
        if op_type == "WORKSPACE_RESTORE":
            assert base_version is not None
            ws = await self._ws_service.restore(
                user_id=user_id, workspace_id=entity_id, base_version=base_version
            )
            return ws
        assert op_type == "TASK_CREATE"
        assert isinstance(payload_model, TaskCreateFields)
        task = await self._task_service.create(
            user_id=user_id, task_id=entity_id, fields=payload_model
        )
        return task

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
        for key in ("scopeKey", "currentVersion", "errors"):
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
