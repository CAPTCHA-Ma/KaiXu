"""同步与回执请求/响应 DTO（支持首轮与阶段 3 任务/日程实体扩展）。"""

from __future__ import annotations

from typing import Annotated, Any, Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator
from pydantic.alias_generators import to_camel

from kaixu_api.modules.resources.schemas import ResourceResponse
from kaixu_api.modules.scheduling.schemas import FixedEventResponse, WorkSessionResponse
from kaixu_api.modules.sync.scopes import SCOPE_KEY_PATTERN, WORKSPACE_SCOPE_KEY_PATTERN
from kaixu_api.modules.tasks.schemas import TaskMyStateResponse, TaskResponse
from kaixu_api.modules.workspaces.schemas import Version, WorkspaceResponse

ScopeKey = Annotated[str, Field(pattern=SCOPE_KEY_PATTERN)]
WorkspaceScopeKey = Annotated[str, Field(pattern=WORKSPACE_SCOPE_KEY_PATTERN)]
Revision = Annotated[str, Field(pattern=r"^(0|[1-9][0-9]*)$")]

SyncOperationType = Literal[
    "WORKSPACE_CREATE",
    "WORKSPACE_UPDATE",
    "WORKSPACE_ARCHIVE",
    "WORKSPACE_RESTORE",
    "TASK_CREATE",
    "TASK_UPDATE",
    "TASK_DELETE",
    "TASK_COMPLETE",
    "TASK_REOPEN",
    "FIXED_EVENT_CREATE",
    "FIXED_EVENT_UPDATE",
    "FIXED_EVENT_DELETE",
    "WORK_SESSION_CREATE",
    "WORK_SESSION_UPDATE",
    "WORK_SESSION_DELETE",
    "TASK_USER_STATE_CREATE",
    "TASK_USER_STATE_UPDATE",
    "RESOURCE_CREATE",
    "RESOURCE_UPDATE",
    "RESOURCE_DELETE",
    "RESOURCE_LINK_CREATE",
    "RESOURCE_LINK_DELETE",
]

_CREATE_OP_TYPES = frozenset(
    {
        "WORKSPACE_CREATE",
        "TASK_CREATE",
        "FIXED_EVENT_CREATE",
        "WORK_SESSION_CREATE",
        "TASK_USER_STATE_CREATE",
        "RESOURCE_CREATE",
        "RESOURCE_LINK_CREATE",
        "RESOURCE_LINK_DELETE",
    }
)
_VERSIONED_OP_TYPES = frozenset(
    {
        "WORKSPACE_UPDATE",
        "WORKSPACE_ARCHIVE",
        "WORKSPACE_RESTORE",
        "TASK_UPDATE",
        "TASK_DELETE",
        "TASK_COMPLETE",
        "TASK_REOPEN",
        "FIXED_EVENT_UPDATE",
        "FIXED_EVENT_DELETE",
        "WORK_SESSION_UPDATE",
        "WORK_SESSION_DELETE",
        "TASK_USER_STATE_UPDATE",
        "RESOURCE_UPDATE",
        "RESOURCE_DELETE",
    }
)


class StrictRequestModel(BaseModel):
    model_config = ConfigDict(extra="forbid")


class ResponseModel(BaseModel):
    model_config = ConfigDict(populate_by_name=True, alias_generator=to_camel)


class FieldErrorItem(ResponseModel):
    field: str
    message: str


# ---------- /sync/scopes ----------


class SyncScopesRequest(StrictRequestModel):
    known_scope_keys: list[ScopeKey] = Field(
        alias="knownScopeKeys", json_schema_extra={"uniqueItems": True}
    )

    @field_validator("known_scope_keys")
    @classmethod
    def ensure_unique_scope_keys(cls, v: list[str]) -> list[str]:
        if len(v) != len(set(v)):
            raise ValueError("knownScopeKeys 不能包含重复项。")
        return v


class ScopeStateItem(ResponseModel):
    scope_key: ScopeKey
    revision: Revision


class SyncScopesResponse(ResponseModel):
    scopes: list[ScopeStateItem]
    revoked_scope_keys: list[WorkspaceScopeKey] = Field(json_schema_extra={"uniqueItems": True})


# ---------- /sync/push 与 /sync/operations/{operationId} ----------


class SyncOperationInput(StrictRequestModel):
    """单条同步命令信封（payload 的业务字段在逐项执行时按 type 解析，失败返回项级 REJECTED）。"""

    operation_id: UUID = Field(alias="operationId")
    type: SyncOperationType
    entity_id: UUID = Field(alias="entityId")
    base_version: Version | None = Field(default=None, alias="baseVersion")
    depends_on: list[UUID] = Field(
        default_factory=list, alias="dependsOn", json_schema_extra={"uniqueItems": True}
    )
    payload: dict[str, Any]

    @field_validator("depends_on")
    @classmethod
    def ensure_unique_depends_on(cls, v: list[UUID]) -> list[UUID]:
        if len(v) != len(set(v)):
            raise ValueError("dependsOn 不能包含重复的 operationId。")
        return v

    @model_validator(mode="after")
    def validate_envelope_by_type(self) -> SyncOperationInput:
        if self.type in _CREATE_OP_TYPES:
            if "base_version" in self.model_fields_set:
                raise ValueError(f"{self.type} 不能携带 baseVersion。")
        elif self.type in _VERSIONED_OP_TYPES:
            if self.base_version is None:
                raise ValueError(f"{self.type} 必须提供 baseVersion。")
        return self


class SyncPushRequest(StrictRequestModel):
    operations: list[SyncOperationInput] = Field(min_length=1, max_length=100)


class AppliedResult(ResponseModel):
    operation_id: UUID
    status: Literal["APPLIED"] = "APPLIED"
    entity_id: UUID
    entity_version: Version


class OperationErrorFields(ResponseModel):
    operation_id: UUID
    code: str
    scope_key: ScopeKey | None = None
    current_version: Version | None = None
    errors: list[FieldErrorItem] | None = None


class FinalErrorResult(OperationErrorFields):
    linked_task_ids: list[UUID] | None = None
    status: Literal["CONFLICT", "REJECTED"]


class PendingErrorResult(OperationErrorFields):
    status: Literal["SKIPPED", "RETRYABLE"]


FinalOperationResult = Annotated[AppliedResult | FinalErrorResult, Field(discriminator="status")]
OperationResult = Annotated[
    AppliedResult | FinalErrorResult | PendingErrorResult, Field(discriminator="status")
]


class SyncPushResponse(ResponseModel):
    results: list[OperationResult]


# ---------- /sync/pull ----------


class WorkspaceSnapshotItem(ResponseModel):
    entity_type: Literal["WORKSPACE"] = "WORKSPACE"
    record: WorkspaceResponse


class TaskSnapshotItem(ResponseModel):
    entity_type: Literal["TASK"] = "TASK"
    record: TaskResponse


class FixedEventSnapshotItem(ResponseModel):
    entity_type: Literal["FIXED_EVENT"] = "FIXED_EVENT"
    record: FixedEventResponse


class WorkSessionSnapshotItem(ResponseModel):
    entity_type: Literal["WORK_SESSION"] = "WORK_SESSION"
    record: WorkSessionResponse


class TaskUserStateSnapshotItem(ResponseModel):
    entity_type: Literal["TASK_USER_STATE"] = "TASK_USER_STATE"
    record: TaskMyStateResponse


class ResourceSnapshotItem(ResponseModel):
    entity_type: Literal["RESOURCE"] = "RESOURCE"
    record: ResourceResponse


SnapshotItem = (
    WorkspaceSnapshotItem
    | TaskSnapshotItem
    | FixedEventSnapshotItem
    | WorkSessionSnapshotItem
    | TaskUserStateSnapshotItem
    | ResourceSnapshotItem
)


class SnapshotPageResponse(ResponseModel):
    scope_key: ScopeKey
    revision: Revision
    complete: bool
    next_cursor: str | None
    items: list[SnapshotItem]
