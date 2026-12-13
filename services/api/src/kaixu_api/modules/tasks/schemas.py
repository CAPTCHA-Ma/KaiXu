"""任务请求/响应 DTO（字段与 contracts/openapi-first-integration.yaml 对齐）。

标题校验遵循 contracts/rules-fixtures/task-title.json：
先去首尾空白，再按 UTF-16 code units（与 Kotlin String.length 一致）校验 1..120。
"""

from __future__ import annotations

import re
from datetime import date, datetime
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator
from pydantic.alias_generators import to_camel

from kaixu_api.core.pagination import to_shanghai
from kaixu_api.modules.tasks.models import Task

TaskStatus = Literal["TODO", "IN_PROGRESS", "COMPLETED"]
TaskPriority = Literal["LOW", "MEDIUM", "HIGH", "URGENT"]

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


class TaskCreateFields(TaskDatesMixin):
    """契约 TaskCreateFields：也是同步命令 TASK_CREATE 的 payload。"""

    title: str = Field(min_length=1)
    workspace_id: UUID | None = Field(default=None, alias="workspaceId")
    description: str | None = None
    priority: TaskPriority = "MEDIUM"

    @field_validator("title")
    @classmethod
    def validate_title(cls, v: str) -> str:
        return normalize_task_title(v)


class TaskCreate(TaskCreateFields):
    """契约 TaskCreate = TaskCreateFields + 客户端生成的 id。"""

    id: UUID


class TaskResponse(ResponseModel):
    """契约 Task：当前授权的任务投影。"""

    id: UUID
    title: str
    description: str | None
    workspace_id: UUID | None
    status: TaskStatus
    priority: TaskPriority
    deadline_date: date | None
    deadline_at: datetime | None
    version: int
    created_at: datetime
    updated_at: datetime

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
            version=task.version,
            created_at=to_shanghai(task.created_at),  # type: ignore[arg-type]
            updated_at=to_shanghai(task.updated_at),  # type: ignore[arg-type]
        )


class TaskListResponse(ResponseModel):
    items: list[TaskResponse]
    next_cursor: str | None
