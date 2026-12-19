import re
from datetime import date
from typing import Annotated, Literal, get_args
from uuid import UUID

from pydantic import (
    AwareDatetime,
    BaseModel,
    ConfigDict,
    Field,
    PrivateAttr,
    SecretStr,
    StringConstraints,
    field_validator,
    model_validator,
)
from pydantic.alias_generators import to_camel

from kaixu_api.core.errors import AppError
from kaixu_api.modules.scheduling.schemas import FixedEventCreateFields
from kaixu_api.modules.tasks.schemas import DATE_PATTERN, TIMESTAMP_PATTERN, TaskCreateFields
from kaixu_api.modules.workspaces.schemas import Version

CreatableSourceType = Literal["CANVAS", "WECHAT", "TIMETABLE"]
ACTIVE_SOURCE_TYPES = get_args(CreatableSourceType)
CandidateStatus = Literal["PENDING", "NEEDS_REVIEW", "ACCEPTED", "IGNORED", "SUPERSEDED"]
CandidateType = Literal["NEW", "SUSPECTED_DUPLICATE", "FIELD_CHANGE"]


class Input(BaseModel):
    model_config = ConfigDict(extra="forbid", alias_generator=to_camel, str_strip_whitespace=True)


def require_active_source(kind: str) -> None:
    if kind not in ACTIVE_SOURCE_TYPES:
        raise AppError(
            status_code=422,
            code="VALIDATION_FAILED",
            title="Validation failed",
            detail="该来源已下线，仅支持查看历史记录或删除来源。",
        )


class SourceCreate(Input):
    source_type: CreatableSourceType
    canvas_url: str | None = Field(default=None, min_length=1, max_length=256)
    external_account_id: str = Field(min_length=1, max_length=256)
    display_name: str = Field(min_length=1, max_length=120)
    scope: dict[str, list[str]] = Field(default_factory=dict)
    credential: SecretStr | None = None

    @field_validator("source_type", mode="before")
    @classmethod
    def reject_retired_type(cls, value):
        # #115 指定 422，其他请求格式错误仍由全局处理器返回 400。
        if value == "QQ":
            require_active_source(value)
        return value


class SourcePatch(Input):
    display_name: str | None = Field(default=None, min_length=1, max_length=120)
    scope: dict[str, list[str]] | None = None
    credential: SecretStr | None = None

    @model_validator(mode="after")
    def require_change(self):
        if self.display_name is None and self.scope is None and self.credential is None:
            raise ValueError("至少修改一项来源配置。")
        return self


class CancelRetrieval(Input):
    job_id: UUID


class Paste(Input):
    text: str = Field(min_length=1, max_length=32000)
    title: str | None = Field(default=None, min_length=1, max_length=200)


class AttachmentMetadata(Input):
    source_attachment_id: str | None = Field(default=None, min_length=1, max_length=256)
    file_name: str = Field(min_length=1, max_length=255)
    content_type: str | None = Field(default=None, min_length=1, max_length=128)
    size_bytes: int | None = Field(default=None, ge=0, le=2**63 - 1, strict=True)


class SourceRecord(Input):
    # 仅由已确认的本机批次设置。通用 HTTPS 适配器不得提供本机接收定位。
    _source_message_id: str | None = PrivateAttr(default=None)
    group_id: str | None = Field(default=None, max_length=256)
    sender_id: str | None = Field(default=None, max_length=256)
    sender_name: str | None = Field(default=None, max_length=256)
    record_id: str = Field(min_length=1, max_length=256)
    version: str = Field(min_length=1, max_length=128)
    original_text: Annotated[str, StringConstraints(strip_whitespace=False, max_length=32000)] = ""
    occurred_at: AwareDatetime | None = None
    occurred_date: date | None = None
    attachments: list[AttachmentMetadata] = Field(default_factory=list, max_length=50)
    fields: FixedEventCreateFields | TaskCreateFields

    @field_validator("occurred_at", "occurred_date", mode="before")
    @classmethod
    def validate_time(cls, value, info):
        pattern = TIMESTAMP_PATTERN if info.field_name == "occurred_at" else DATE_PATTERN
        if value is not None and (not isinstance(value, str) or not re.fullmatch(pattern, value)):
            raise ValueError("请提供带时区的发生时刻或 YYYY-MM-DD 日期。")
        return value

    @model_validator(mode="after")
    def forbid_destination(self):
        if self.occurred_at is not None and self.occurred_date is not None:
            raise ValueError("发生时间与仅日期不可同时指定。")
        if self.fields.workspace_id is not None:
            raise ValueError("目标工作区由用户选择。")
        return self


class CandidateSummary(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel)
    id: UUID
    candidate_id: UUID
    candidate_version: int
    is_test: bool
    source_id: UUID | None
    source_type: str
    source_record_id: str | None
    source_record_key: str | None
    group_id: str | None
    sender_id: str | None
    sender_name: str | None
    source_message_id: str | None
    occurred_at: str | None
    occurred_date: str | None
    received_at: AwareDatetime
    attachments: list[AttachmentMetadata]
    source_version: str
    type: CandidateType
    status: CandidateStatus
    title: str
    version: int
    target_task_id: UUID | None
    target_event_id: UUID | None


class CandidateDetail(CandidateSummary):
    original_text: str
    fields: dict
    field_changes: list[dict]


class CandidatePage(BaseModel):
    items: list[CandidateSummary]
    hasMore: bool
    nextCursor: str | None


class Timetable(Input):
    csv_text: str = Field(min_length=1, max_length=1048576)
    confirm: bool = False
    calendar_id: str = Field(default="default", min_length=1, max_length=120)


class Review(Input):
    candidate_version: Version


class Acceptance(Review):
    target_type: Literal["TASK", "EVENT"]
    workspace_id: UUID | None = None
    fields: dict


class Decisions(Review):
    target_version: Version
    decisions: dict[str, Literal["ACCEPT", "REJECT"]] = Field(min_length=1)
