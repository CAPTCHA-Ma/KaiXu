"""番茄钟请求和本人可见的响应。"""

from __future__ import annotations

import re
from datetime import date, datetime
from typing import Annotated, Literal
from uuid import UUID

from pydantic import AwareDatetime, Field, field_validator, model_validator

from kaixu_api.modules.scheduling.schemas import TIMESTAMP_PATTERN
from kaixu_api.modules.workspaces.schemas import ResponseModel, StrictRequestModel, Version

SegmentKind = Literal["FOREGROUND", "BACKGROUND"]
FocusStatus = Literal["ACTIVE", "PAUSED", "COMPLETED", "CANCELLED", "INTERRUPTED"]
FocusResult = Literal["PENDING", "MET", "NOT_MET", "INTERRUPTED"]


class FocusStart(StrictRequestModel):
    client_session_id: UUID = Field(alias="clientSessionId")
    task_id: UUID = Field(alias="taskId")
    work_session_id: UUID | None = Field(default=None, alias="workSessionId")
    target_minutes: Annotated[int, Field(strict=True, ge=1, le=720, alias="targetMinutes")]


class FocusTransition(StrictRequestModel):
    base_version: Version = Field(alias="baseVersion")


class FocusStop(StrictRequestModel):
    note: str = Field(default="", max_length=2000)


class FocusSegmentInput(StrictRequestModel):
    client_segment_id: UUID = Field(alias="clientSegmentId")
    kind: SegmentKind
    started_at: AwareDatetime = Field(alias="startedAt")
    ends_at: AwareDatetime = Field(alias="endsAt")

    @field_validator("started_at", "ends_at", mode="before")
    @classmethod
    def validate_timestamp(cls, value: object) -> object:
        if not isinstance(value, str) or not re.fullmatch(TIMESTAMP_PATTERN, value):
            raise ValueError("时间片时间必须包含时区偏移（RFC 3339）。")
        return value

    @model_validator(mode="after")
    def validate_order(self) -> FocusSegmentInput:
        if self.ends_at <= self.started_at:
            raise ValueError("时间片结束时间必须晚于开始时间。")
        return self


class FocusSegmentsUpload(StrictRequestModel):
    segments: list[FocusSegmentInput] = Field(min_length=1, max_length=100)


class FocusSegmentResponse(ResponseModel):
    client_segment_id: UUID
    kind: SegmentKind
    started_at: datetime
    ends_at: datetime
    duration_seconds: int


class FocusSessionResponse(ResponseModel):
    id: UUID
    client_session_id: UUID
    task_id: UUID | None
    work_session_id: UUID | None
    target_minutes: int
    status: FocusStatus
    result: FocusResult
    started_at: datetime
    active_since: datetime | None
    ended_at: datetime | None
    foreground_seconds: int
    background_seconds: int
    effective_seconds: int
    ratio: float
    note: str
    version: int
    segments: list[FocusSegmentResponse]


class FocusSummary(ResponseModel):
    date: date
    session_count: int
    met_count: int
    foreground_seconds: int
    background_seconds: int
    effective_seconds: int
