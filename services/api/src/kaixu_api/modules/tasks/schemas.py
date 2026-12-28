"""任务、本人私有状态与阶段请求/响应 DTO。

标题校验遵循 contracts/rules-fixtures/task-title.json：
先去首尾空白，再按 UTF-16 code units（与 Kotlin String.length 一致）校验 1..120。
共享任务响应严禁包含 remainingMinutes、sessions 或 focus 等私有字段。
"""

from __future__ import annotations

import re
from datetime import date, datetime
from typing import Any, Literal
from uuid import UUID

from pydantic import (
    BaseModel,
    ConfigDict,
    Field,
    SerializerFunctionWrapHandler,
    field_validator,
    model_serializer,
    model_validator,
)
from pydantic.alias_generators import to_camel

from kaixu_api.core.pagination import to_shanghai
from kaixu_api.modules.tasks.models import Task, TaskUserState
from kaixu_api.modules.workspaces.schemas import Version

TaskStatus = Literal["TODO", "IN_PROGRESS", "COMPLETED"]
TaskPatchStatus = Literal["TODO", "IN_PROGRESS"]
TaskPriority = Literal["LOW", "MEDIUM", "HIGH", "URGENT"]
CompleteSessionPolicy = Literal["KEEP_FUTURE", "CANCEL_FUTURE"]
StageStatus = Literal["TODO", "IN_PROGRESS", "COMPLETED"]

TASK_TITLE_MAX_UTF16_UNITS = 120
DATE_PATTERN = r"[0-9]{4}-[0-9]{2}-[0-9]{2}"
TIMESTAMP_PATTERN = (
    DATE_PATTERN + r"[Tt][0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]+)?([Zz]|[+-][0-9]{2}:[0-9]{2})"
)


def utf16_length(text: str) -> int:
    """按 UTF-16 code units 计算长度，与 Kotlin String.length 保持一致。"""
    return len(text.encode("utf-16-le")) // 2


def normalize_task_title(value: str) -> str:
    cleaned = value.strip()
    if not cleaned:
        raise ValueError("请输入标题")
    if utf16_length(cleaned) > TASK_TITLE_MAX_UTF16_UNITS:
        raise ValueError(f"任务标题不能超过 {TASK_TITLE_MAX_UTF16_UNITS} 个字符。")
    return cleaned


def normalize_stage_name(value: str) -> str:
    cleaned = value.strip()
    if not cleaned:
        raise ValueError("阶段名称不能为空白。")
    if len(cleaned) > 120:
        raise ValueError("阶段名称不能超过 120 个字符。")
    return cleaned


class StrictRequestModel(BaseModel):
    model_config = ConfigDict(extra="forbid")


class ResponseModel(BaseModel):
    model_config = ConfigDict(populate_by_name=True, alias_generator=to_camel)


class TaskDatesMixin(StrictRequestModel):
    deadline_date: date | None = Field(default=None, alias="deadlineDate")
    deadline_at: datetime | None = Field(default=None, alias="deadlineAt")

    @field_validator("deadline_date", mode="before")
    @classmethod
    def validate_deadline_date(cls, value: object) -> object:
        if value is not None and (
            not isinstance(value, str) or not re.fullmatch(DATE_PATTERN, value)
        ):
            raise ValueError("deadlineDate 必须使用 YYYY-MM-DD 格式。")
        return value

    @field_validator("deadline_at", mode="before")
    @classmethod
    def validate_deadline_at(cls, value: object) -> object:
        if value is not None and (
            not isinstance(value, str) or not re.fullmatch(TIMESTAMP_PATTERN, value)
        ):
            raise ValueError("deadlineAt 必须包含时区偏移（RFC 3339）。")
        return value

    @model_validator(mode="after")
    def validate_deadline_exclusive(self) -> TaskDatesMixin:
        if self.deadline_date is not None and self.deadline_at is not None:
            raise ValueError("deadlineDate 与 deadlineAt 不能同时非空。")
        return self


class TaskStep(StrictRequestModel):
    id: UUID
    text: str = Field(min_length=1, max_length=240, pattern=r"\S")
    done: bool


class TaskStageEdit(StrictRequestModel):
    model_config = ConfigDict(extra="forbid", populate_by_name=True)
    id: UUID
    name: str = Field(min_length=1, max_length=120)
    estimated_minutes: int | None = Field(default=None, alias="estimatedMinutes", ge=1, le=100_000)
    status: StageStatus
    goal: str | None = Field(default=None, max_length=240)
    depends_on: list[UUID] = Field(default_factory=list, alias="dependsOn", max_length=100)
    steps: list[TaskStep] = Field(default_factory=list, max_length=100)

    @field_validator("name")
    @classmethod
    def clean_name(cls, value: str) -> str:
        return normalize_stage_name(value)

    @field_validator("steps")
    @classmethod
    def unique_steps(cls, steps: list[TaskStep]) -> list[TaskStep]:
        if len({step.id for step in steps}) != len(steps):
            raise ValueError("步骤 ID 不能重复")
        return steps


class TaskCreateFields(TaskDatesMixin):
    """契约 TaskCreateFields：也是同步命令 TASK_CREATE 的 payload。"""

    title: str = Field(min_length=1)
    workspace_id: UUID | None = Field(default=None, alias="workspaceId")
    description: str | None = None
    priority: TaskPriority = "MEDIUM"
    estimated_minutes: int | None = Field(default=None, alias="estimatedMinutes", ge=1, le=100_000)
    assignee_user_id: UUID | None = Field(default=None, alias="assigneeUserId")
    blocked_note: str | None = Field(default=None, alias="blockedNote")
    stages: list[TaskStageEdit] = Field(default_factory=list, max_length=100)

    @field_validator("title")
    @classmethod
    def validate_title(cls, v: str) -> str:
        return normalize_task_title(v)


class TaskCreate(TaskCreateFields):
    """契约 TaskCreate = TaskCreateFields + 客户端生成的 id。"""

    id: UUID


class TaskPatchFields(TaskDatesMixin):
    """任务编辑载荷（REST PATCH 与同步命令 TASK_UPDATE 共用）。"""

    title: str | None = Field(default=None, min_length=1)
    description: str | None = None
    status: TaskPatchStatus | None = None
    priority: TaskPriority | None = None
    estimated_minutes: int | None = Field(default=None, alias="estimatedMinutes", ge=1, le=100_000)
    assignee_user_id: UUID | None = Field(default=None, alias="assigneeUserId")
    blocked_note: str | None = Field(default=None, alias="blockedNote")
    stages: list[TaskStageEdit] = Field(default_factory=list, max_length=100)

    @field_validator("title")
    @classmethod
    def validate_title(cls, v: str | None) -> str:
        if v is None:
            raise ValueError("title 不能为 null。")
        return normalize_task_title(v)

    @field_validator("status")
    @classmethod
    def status_not_null(cls, v: TaskPatchStatus | None) -> TaskPatchStatus:
        if v is None:
            raise ValueError("status 不能为 null。")
        return v

    @field_validator("priority")
    @classmethod
    def priority_not_null(cls, v: TaskPriority | None) -> TaskPriority:
        if v is None:
            raise ValueError("priority 不能为 null。")
        return v

    @model_validator(mode="after")
    def require_at_least_one_field(self) -> TaskPatchFields:
        allowed = {
            "title",
            "description",
            "status",
            "priority",
            "deadline_date",
            "deadline_at",
            "estimated_minutes",
            "assignee_user_id",
            "blocked_note",
            "stages",
        }
        if not (allowed & self.model_fields_set):
            raise ValueError("至少需要提供一个可修改的任务字段。")
        return self


class TaskUpdate(TaskPatchFields):
    base_version: Version = Field(alias="baseVersion")


class TaskCompleteFields(StrictRequestModel):
    """完成任务载荷（REST :complete 与同步命令 TASK_COMPLETE 共用）。"""

    session_policy: CompleteSessionPolicy = Field(alias="sessionPolicy")
    reviewed_sessions: dict[UUID, Version] | None = Field(default=None, alias="reviewedSessions")

    @model_validator(mode="after")
    def check_review(self):
        if self.reviewed_sessions is not None and self.session_policy != "CANCEL_FUTURE":
            raise ValueError("仅取消未来时段时可提交时段版本。")
        return self


class TaskCompleteRequest(TaskCompleteFields):
    base_version: Version = Field(alias="baseVersion")


class TaskVersionRequest(StrictRequestModel):
    base_version: Version = Field(alias="baseVersion")


class TaskResponse(ResponseModel):
    """任务共享投影（永不包含 remainingMinutes / sessions / focus）。"""

    id: UUID
    title: str
    description: str | None
    workspace_id: UUID | None
    status: TaskStatus
    priority: TaskPriority
    deadline_date: date | None
    deadline_at: datetime | None
    estimated_minutes: int | None = None
    assignee_user_id: UUID | None = None
    blocked_note: str | None = None
    stages: list[TaskStageEdit] = Field(default_factory=list)
    completed_at: datetime | None = None
    last_modified_by: UUID | None = None
    version: int
    created_at: datetime
    updated_at: datetime

    @model_serializer(mode="wrap")
    def _serialize_compat(self, handler: SerializerFunctionWrapHandler) -> dict[str, Any]:
        """省略为空的阶段 3 扩展字段，保持与首轮冻结契约 Task（11 字段）严格兼容。"""
        data = handler(self)
        for stage in data.get("stages", []):
            if not stage.get("goal"):
                stage.pop("goal", None)
            for key in ("dependsOn", "depends_on"):
                if not stage.get(key):
                    stage.pop(key, None)
        if not self.stages:
            data.pop("stages", None)
        for ext_key in (
            "estimatedMinutes",
            "estimated_minutes",
            "assigneeUserId",
            "assignee_user_id",
            "blockedNote",
            "blocked_note",
            "completedAt",
            "completed_at",
            "lastModifiedBy",
            "last_modified_by",
        ):
            if ext_key in data and data[ext_key] is None:
                data.pop(ext_key)
        return data

    @classmethod
    def from_model(cls, task: Task) -> TaskResponse:
        return cls(
            id=task.id,
            title=task.title,
            description=task.description,
            workspace_id=task.workspace_id,
            status=task.status,  # type: ignore[arg-type]
            priority=task.priority,  # type: ignore[arg-type]
            deadline_date=task.deadline_date,
            deadline_at=to_shanghai(task.deadline_at),
            estimated_minutes=task.estimated_minutes,
            assignee_user_id=task.assignee_user_id,
            blocked_note=task.blocked_note,
            stages=[
                TaskStageEdit(
                    id=row["id"],
                    name=row["name"],
                    status=row["status"],
                    estimatedMinutes=row.get("estimatedMinutes"),
                    goal=row.get("goal"),
                    dependsOn=row.get("dependsOn", []),
                    steps=row.get("steps", []),
                )
                for row in sorted(task.stages or [], key=lambda item: item.get("sortOrder", 0))
            ],
            completed_at=to_shanghai(task.completed_at),
            version=task.version,
            created_at=to_shanghai(task.created_at),  # type: ignore[arg-type]
            updated_at=to_shanghai(task.updated_at),  # type: ignore[arg-type]
        )


class TaskCompleteSessionsSummary(ResponseModel):
    retained: int
    cancelled: int
    historical_retained: int


class TaskCompleteResponse(ResponseModel):
    task: TaskResponse
    sessions: TaskCompleteSessionsSummary


class TaskListResponse(ResponseModel):
    items: list[TaskResponse]
    next_cursor: str | None


# ---------- 本人任务私有状态（my-state） ----------


class TaskMyStateFields(StrictRequestModel):
    remaining_minutes: int | None = Field(alias="remainingMinutes", ge=0, le=100_000)


class TaskMyStateUpsertRequest(TaskMyStateFields):
    base_version: int | None = Field(default=None, alias="baseVersion", ge=0)


class TaskMyStateResponse(ResponseModel):
    task_id: UUID
    remaining_minutes: int | None
    version: int
    updated_at: datetime | None

    @classmethod
    def from_model(cls, state: TaskUserState) -> TaskMyStateResponse:
        return cls(
            task_id=state.task_id,
            remaining_minutes=state.remaining_minutes,
            version=state.version,
            updated_at=to_shanghai(state.updated_at),
        )


# ---------- 任务阶段（task.stages JSONB） ----------


class TaskStageItem(ResponseModel):
    id: UUID
    name: str
    goal: str | None = None
    sort_order: int
    estimated_minutes: int | None = None
    status: StageStatus
    depends_on: list[UUID]
    steps: list[TaskStep] = Field(default_factory=list)
    completed_at: datetime | None = None

    @classmethod
    def from_dict(cls, raw: dict[str, Any]) -> TaskStageItem:
        completed_raw = raw.get("completedAt")
        completed_at = (
            to_shanghai(datetime.fromisoformat(completed_raw))
            if isinstance(completed_raw, str)
            else None
        )
        return cls(
            id=UUID(str(raw["id"])),
            name=str(raw["name"]),
            goal=raw.get("goal"),
            sort_order=int(raw.get("sortOrder", 0)),
            estimated_minutes=raw.get("estimatedMinutes"),
            status=str(raw.get("status", "TODO")),  # type: ignore[arg-type]
            steps=raw.get("steps", []),
            depends_on=[UUID(str(dep)) for dep in (raw.get("dependsOn") or [])],
            completed_at=completed_at,
        )


class TaskStageCreateRequest(StrictRequestModel):
    base_version: Version = Field(alias="baseVersion")
    id: UUID | None = None
    name: str = Field(min_length=1, max_length=120)
    goal: str | None = None
    estimated_minutes: int | None = Field(default=None, alias="estimatedMinutes", ge=1, le=100_000)
    depends_on: list[UUID] = Field(default_factory=list, alias="dependsOn")

    @field_validator("name")
    @classmethod
    def validate_name(cls, v: str) -> str:
        return normalize_stage_name(v)


class TaskStageUpdateRequest(StrictRequestModel):
    base_version: Version = Field(alias="baseVersion")
    name: str | None = Field(default=None, min_length=1, max_length=120)
    goal: str | None = None
    estimated_minutes: int | None = Field(default=None, alias="estimatedMinutes", ge=1, le=100_000)
    status: StageStatus | None = None

    @field_validator("name")
    @classmethod
    def validate_name(cls, v: str | None) -> str:
        if v is None:
            raise ValueError("name 不能为 null。")
        return normalize_stage_name(v)

    @field_validator("status")
    @classmethod
    def validate_status(cls, v: StageStatus | None) -> StageStatus:
        if v is None:
            raise ValueError("status 不能为 null。")
        return v

    @model_validator(mode="after")
    def require_at_least_one(self) -> TaskStageUpdateRequest:
        if not ({"name", "goal", "estimated_minutes", "status"} & self.model_fields_set):
            raise ValueError("至少需要提供一个可修改的阶段字段。")
        return self


class TaskStagesReorderRequest(StrictRequestModel):
    base_version: Version = Field(alias="baseVersion")
    stage_ids: list[UUID] = Field(alias="stageIds")


class StageDependencyEntry(StrictRequestModel):
    stage_id: UUID = Field(alias="stageId")
    depends_on: list[UUID] = Field(alias="dependsOn")


class TaskStageDependenciesRequest(StrictRequestModel):
    base_version: Version = Field(alias="baseVersion")
    dependencies: list[StageDependencyEntry]


class TaskStageListResponse(ResponseModel):
    task_id: UUID
    task_version: int
    items: list[TaskStageItem]


class TaskStageMutationResponse(ResponseModel):
    task_id: UUID
    task_version: int
    stage: TaskStageItem
