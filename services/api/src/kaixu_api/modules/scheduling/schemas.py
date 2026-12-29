"""日程模块（固定事件、工作时段与冲突检测）请求/响应 DTO。"""

from __future__ import annotations

import re
from datetime import date, datetime
from typing import Annotated, Literal
from uuid import UUID

from pydantic import BaseModel, BeforeValidator, ConfigDict, Field, field_validator, model_validator
from pydantic.alias_generators import to_camel

from kaixu_api.core.pagination import to_shanghai
from kaixu_api.modules.scheduling.models import FixedEvent, WorkSession
from kaixu_api.modules.workspaces.schemas import Version

TIMESTAMP_PATTERN = (
    r"[0-9]{4}-[0-9]{2}-[0-9]{2}[Tt][0-9]{2}:[0-9]{2}:[0-9]{2}"
    r"(\.[0-9]+)?([Zz]|[+-][0-9]{2}:[0-9]{2})"
)


def _validate_rfc3339(value: object, field_name: str) -> object:
    if value is not None and (
        not isinstance(value, str) or not re.fullmatch(TIMESTAMP_PATTERN, value)
    ):
        raise ValueError(f"{field_name} 必须包含时区偏移（RFC 3339）。")
    return value


def _normalize_title(value: str) -> str:
    cleaned = value.strip()
    if not cleaned:
        raise ValueError("标题不能为空白。")
    if len(cleaned) > 200:
        raise ValueError("标题不能超过 200 个字符。")
    return cleaned


class StrictRequestModel(BaseModel):
    model_config = ConfigDict(extra="forbid")


class ResponseModel(BaseModel):
    model_config = ConfigDict(populate_by_name=True, alias_generator=to_camel)


# ------------------------------------------------------------------ FixedEvent


def _date_string(value: object) -> str:
    if not isinstance(value, str) or not re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}", value):
        raise ValueError("日期必须是 YYYY-MM-DD。")
    return value


CalendarDay = Annotated[date, BeforeValidator(_date_string)]
Weekday = Annotated[int, Field(ge=1, le=7, strict=True)]
Minutes = Annotated[int, Field(ge=0, le=10080, strict=True)]


class EventOptions(StrictRequestModel):
    repeat_weekdays: list[Weekday] | None = Field(
        default=None, alias="repeatWeekdays", min_length=1, max_length=7
    )
    repeat_until: CalendarDay | None = Field(default=None, alias="repeatUntil")
    reminder_offset_minutes: Minutes | None = Field(default=None, alias="reminderOffsetMinutes")

    @field_validator("repeat_weekdays")
    @classmethod
    def validate_weekdays(cls, value: list[int] | None) -> list[int] | None:
        if value is None:
            return None
        if len(set(value)) != len(value):
            raise ValueError("重复星期不能重复。")
        return sorted(value)


class FixedEventCreateFields(EventOptions):
    """固定事件创建载荷（REST POST 与同步命令 FIXED_EVENT_CREATE 共用）。"""

    title: str = Field(min_length=1, max_length=200)
    workspace_id: UUID | None = Field(default=None, alias="workspaceId")
    description: str | None = None
    starts_at: datetime = Field(alias="startsAt")
    ends_at: datetime = Field(alias="endsAt")
    series_id: UUID | None = Field(default=None, alias="seriesId")
    original_date: CalendarDay | None = Field(default=None, alias="originalDate")
    is_override: bool = Field(False, alias="isOverride", strict=True)
    series_version: Version | None = Field(default=None, alias="seriesVersion")
    is_cancelled: bool = Field(False, alias="isCancelled", strict=True)

    @model_validator(mode="after")
    def validate_kind(self) -> FixedEventCreateFields:
        if (self.repeat_weekdays is None) != (self.repeat_until is None):
            raise ValueError("重复星期和结束日期必须同时提供。")
        identity = (self.series_id, self.original_date, self.series_version)
        if self.is_override:
            if None in identity or self.repeat_until is not None:
                raise ValueError("例外行须提供系列、原定日期及系列版本，且不能重复。")
        elif any(x is not None for x in identity) or self.is_cancelled:
            raise ValueError("只有 isOverride=true 的例外行可指定原课次或取消。")
        return self

    @field_validator("title")
    @classmethod
    def validate_title(cls, v: str) -> str:
        return _normalize_title(v)

    @field_validator("starts_at", mode="before")
    @classmethod
    def validate_starts_at(cls, v: object) -> object:
        return _validate_rfc3339(v, "startsAt")

    @field_validator("ends_at", mode="before")
    @classmethod
    def validate_ends_at(cls, v: object) -> object:
        return _validate_rfc3339(v, "endsAt")


class FixedEventCreate(FixedEventCreateFields):
    id: UUID


class FixedEventPatchFields(EventOptions):
    """固定事件编辑载荷（REST PATCH 与同步命令 FIXED_EVENT_UPDATE 共用）。"""

    title: str | None = Field(default=None, min_length=1, max_length=200)
    description: str | None = None
    is_cancelled: bool = Field(False, alias="isCancelled", strict=True)
    split_from: CalendarDay | None = Field(default=None, alias="splitFrom")
    next_series_id: UUID | None = Field(default=None, alias="nextSeriesId")
    starts_at: datetime | None = Field(default=None, alias="startsAt")
    ends_at: datetime | None = Field(default=None, alias="endsAt")

    @field_validator("title")
    @classmethod
    def validate_title(cls, v: str | None) -> str:
        if v is None:
            raise ValueError("title 不能为 null。")
        return _normalize_title(v)

    @field_validator("starts_at", mode="before")
    @classmethod
    def validate_starts_at(cls, v: object) -> object:
        if v is None:
            raise ValueError("startsAt 不能为 null。")
        return _validate_rfc3339(v, "startsAt")

    @field_validator("ends_at", mode="before")
    @classmethod
    def validate_ends_at(cls, v: object) -> object:
        if v is None:
            raise ValueError("endsAt 不能为 null。")
        return _validate_rfc3339(v, "endsAt")

    @model_validator(mode="after")
    def require_at_least_one(self) -> FixedEventPatchFields:
        if {"split_from", "next_series_id"} & self.model_fields_set and (
            self.split_from is None
            or self.next_series_id is None
            or self.starts_at is None
            or self.ends_at is None
        ):
            raise ValueError("修改后续须提供 splitFrom、nextSeriesId 和新课次的起止时间。")
        if not self.model_fields_set - {"base_version"}:
            raise ValueError("至少需要提供一个可修改的固定事件字段。")
        return self


class FixedEventUpdate(FixedEventPatchFields):
    base_version: Version = Field(alias="baseVersion")


class FixedEventResponse(ResponseModel):
    id: UUID
    workspace_id: UUID | None
    owner_user_id: UUID
    title: str
    description: str | None
    starts_at: datetime
    ends_at: datetime
    repeat_weekdays: list[int] | None = None
    repeat_until: date | None = None
    reminder_offset_minutes: int | None = None
    series_id: UUID | None = None
    original_date: date | None = None
    is_override: bool = False
    is_cancelled: bool = False
    version: int
    created_at: datetime
    updated_at: datetime

    @classmethod
    def from_model(cls, event: FixedEvent) -> FixedEventResponse:
        return cls(
            id=event.id,
            workspace_id=event.workspace_id,
            owner_user_id=event.owner_user_id,
            title=event.title,
            description=event.description,
            starts_at=to_shanghai(event.starts_at),  # type: ignore[arg-type]
            ends_at=to_shanghai(event.ends_at),  # type: ignore[arg-type]
            repeat_weekdays=event.repeat_weekdays,
            repeat_until=event.repeat_until,
            reminder_offset_minutes=event.reminder_offset_minutes,
            series_id=event.series_id,
            original_date=event.original_date,
            is_override=event.is_override,
            is_cancelled=event.is_cancelled,
            version=event.version,
            created_at=to_shanghai(event.created_at),  # type: ignore[arg-type]
            updated_at=to_shanghai(event.updated_at),  # type: ignore[arg-type]
        )


class FixedEventListResponse(ResponseModel):
    items: list[FixedEventResponse]
    next_cursor: str | None


# ------------------------------------------------------------------ WorkSession（仅本人）


def _dedupe_stage_ids(value: list[UUID]) -> list[UUID]:
    seen: set[UUID] = set()
    unique: list[UUID] = []
    for item in value:
        if item not in seen:
            seen.add(item)
            unique.append(item)
    if len(unique) > 100:
        raise ValueError("关联阶段不能超过 100 个。")
    return unique


class WorkSessionCreateFields(StrictRequestModel):
    """本人工作时段创建载荷（REST POST 与同步命令 WORK_SESSION_CREATE 共用）。"""

    task_id: UUID = Field(alias="taskId")
    starts_at: datetime = Field(alias="startsAt")
    ends_at: datetime = Field(alias="endsAt")
    note: str | None = None
    stage_ids: list[UUID] = Field(default_factory=list, alias="stageIds", max_length=100)
    is_locked: bool = Field(default=False, alias="isLocked", strict=True)
    overlap_confirmed: bool = Field(default=False, alias="overlapConfirmed")

    @field_validator("stage_ids")
    @classmethod
    def validate_stage_ids(cls, v: list[UUID]) -> list[UUID]:
        return _dedupe_stage_ids(v)

    @field_validator("starts_at", mode="before")
    @classmethod
    def validate_starts_at(cls, v: object) -> object:
        return _validate_rfc3339(v, "startsAt")

    @field_validator("ends_at", mode="before")
    @classmethod
    def validate_ends_at(cls, v: object) -> object:
        return _validate_rfc3339(v, "endsAt")


class WorkSessionCreate(WorkSessionCreateFields):
    id: UUID


class WorkSessionPatchFields(StrictRequestModel):
    """本人工作时段编辑载荷（REST PATCH 与同步命令 WORK_SESSION_UPDATE 共用）。"""

    starts_at: datetime | None = Field(default=None, alias="startsAt")
    ends_at: datetime | None = Field(default=None, alias="endsAt")
    note: str | None = None
    stage_ids: list[UUID] | None = Field(default=None, alias="stageIds", max_length=100)
    is_locked: bool | None = Field(default=None, alias="isLocked", strict=True)
    action: Literal["COMPLETE", "REMOVE"] | None = None
    overlap_confirmed: bool | None = Field(default=None, alias="overlapConfirmed")

    @field_validator("stage_ids")
    @classmethod
    def validate_stage_ids(cls, v: list[UUID] | None) -> list[UUID]:
        if v is None:
            raise ValueError("stageIds 不能为 null。")
        return _dedupe_stage_ids(v)

    @field_validator("starts_at", mode="before")
    @classmethod
    def validate_starts_at(cls, v: object) -> object:
        if v is None:
            raise ValueError("startsAt 不能为 null。")
        return _validate_rfc3339(v, "startsAt")

    @field_validator("ends_at", mode="before")
    @classmethod
    def validate_ends_at(cls, v: object) -> object:
        if v is None:
            raise ValueError("endsAt 不能为 null。")
        return _validate_rfc3339(v, "endsAt")

    @field_validator("overlap_confirmed")
    @classmethod
    def overlap_confirmed_not_null(cls, v: bool | None) -> bool:
        if v is None:
            raise ValueError("overlapConfirmed 不能为 null。")
        return v

    @model_validator(mode="after")
    def require_at_least_one(self) -> WorkSessionPatchFields:
        fields = self.model_fields_set - {"base_version"}
        if "action" in fields and (fields != {"action"} or self.action is None):
            raise ValueError("完成或删除时段须作为独立操作提交。")
        if "is_locked" in fields and self.is_locked is None:
            raise ValueError("isLocked 不能为 null。")
        if "stage_ids" in fields and self.stage_ids is None:
            raise ValueError("stageIds 不能为 null。")
        if not fields:
            raise ValueError("至少需要提供一个可修改的工作时段字段。")
        return self


class WorkSessionUpdate(WorkSessionPatchFields):
    base_version: Version = Field(alias="baseVersion")


class WorkSessionResponse(ResponseModel):
    id: UUID
    task_id: UUID | None
    starts_at: datetime
    ends_at: datetime
    note: str | None
    stage_ids: list[UUID] = Field(default_factory=list, alias="stageIds")
    overlap_confirmed: bool
    is_locked: bool = False
    completed_at: datetime | None = None
    deleted_at: datetime | None = None
    cancelled_at: datetime | None
    detached_at: datetime | None
    version: int
    created_at: datetime
    updated_at: datetime

    @classmethod
    def from_model(cls, session: WorkSession) -> WorkSessionResponse:
        return cls(
            id=session.id,
            task_id=session.task_id,
            starts_at=to_shanghai(session.starts_at),  # type: ignore[arg-type]
            ends_at=to_shanghai(session.ends_at),  # type: ignore[arg-type]
            note=session.note,
            stage_ids=[UUID(str(sid)) for sid in (session.stage_ids or [])],
            overlap_confirmed=session.overlap_confirmed,
            is_locked=session.is_locked,
            completed_at=to_shanghai(session.completed_at),
            deleted_at=to_shanghai(session.deleted_at),
            cancelled_at=to_shanghai(session.cancelled_at),
            detached_at=to_shanghai(session.detached_at),
            version=session.version,
            created_at=to_shanghai(session.created_at),  # type: ignore[arg-type]
            updated_at=to_shanghai(session.updated_at),  # type: ignore[arg-type]
        )


class WorkSessionListResponse(ResponseModel):
    items: list[WorkSessionResponse]
    next_cursor: str | None


# ------------------------------------------------------------------ 冲突检测


class ConflictCheckRequest(StrictRequestModel):
    task_id: UUID | None = Field(default=None, alias="taskId")
    starts_at: datetime = Field(alias="startsAt")
    ends_at: datetime = Field(alias="endsAt")
    exclude_session_id: UUID | None = Field(default=None, alias="excludeSessionId")

    @field_validator("starts_at", mode="before")
    @classmethod
    def validate_starts_at(cls, v: object) -> object:
        return _validate_rfc3339(v, "startsAt")

    @field_validator("ends_at", mode="before")
    @classmethod
    def validate_ends_at(cls, v: object) -> object:
        return _validate_rfc3339(v, "endsAt")


class ConflictItemResponse(ResponseModel):
    kind: Literal["WORK_SESSION_OVERLAP", "FIXED_EVENT_OVERLAP"]
    entity_id: UUID
    title: str
    starts_at: datetime
    ends_at: datetime


class DeadlineWarningResponse(ResponseModel):
    task_id: UUID
    task_title: str
    deadline_date: str | None = None
    deadline_at: datetime | None = None
    message: str


class ConflictCheckResponse(ResponseModel):
    has_conflicts: bool
    conflicts: list[ConflictItemResponse]
    deadline_warning: DeadlineWarningResponse | None
    requires_confirmation: bool
