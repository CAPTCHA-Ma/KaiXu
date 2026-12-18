"""工作区请求/响应 DTO（字段与 contracts/openapi-first-integration.yaml 对齐）。

请求模型 = 契约里的 *Fields / WorkspaceCreate / WorkspaceUpdate；
REST 与 /sync/push 共用同一组 *Fields 载荷模型，保证两条入口的校验与幂等哈希一致。
"""

from __future__ import annotations

from datetime import datetime
from typing import Annotated, Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator
from pydantic.alias_generators import to_camel

from kaixu_api.core.pagination import to_shanghai
from kaixu_api.modules.workspaces.models import Workspace

MAX_SAFE_INT = 9_007_199_254_740_991

WorkspaceKind = Literal["COURSE", "PROJECT"]
WorkspaceStatus = Literal["ACTIVE", "ARCHIVED"]
WorkspaceVisibility = Literal["PERSONAL", "SHARED"]
Version = Annotated[int, Field(strict=True, ge=1, le=MAX_SAFE_INT)]


def _normalize_name(value: str) -> str:
    cleaned = value.strip()
    if not cleaned:
        raise ValueError("工作区名称不能为空白。")
    if len(cleaned) > 120:
        raise ValueError("工作区名称不能超过 120 个字符。")
    return cleaned


class StrictRequestModel(BaseModel):
    """请求模型基类：支持 camelCase 别名，并禁止未知字段。"""
    model_config = ConfigDict(extra="forbid")


class ResponseModel(BaseModel):
    """响应模型基类：字段自动输出为 camelCase。"""
    model_config = ConfigDict(populate_by_name=True, alias_generator=to_camel)


# ---------- 请求：创建 ----------


class WorkspaceCreateFields(StrictRequestModel):
    """契约 WorkspaceCreateFields：也是同步命令 WORKSPACE_CREATE 的 payload。"""
    kind: WorkspaceKind
    name: str = Field(min_length=1, max_length=120)
    description: str | None = None
    details: dict[str, str | None] | None = None
    linked_course_id: UUID | None = Field(default=None, alias="linkedCourseId")#别名是linkedCourseId

    @field_validator("name")
    @classmethod
    def validate_name(cls, v: str) -> str:
        return _normalize_name(v)

    @model_validator(mode="after")
    def course_cannot_link_course(self) -> WorkspaceCreateFields:
        if self.kind == "COURSE" and self.linked_course_id is not None:
            raise ValueError("课程工作区不能关联其他课程。")
        return self


class WorkspaceCreate(WorkspaceCreateFields):
    """契约 WorkspaceCreate = WorkspaceCreateFields + 客户端生成的 id。"""
    id: UUID


# ---------- 请求：课程关联写操作（oneOf，按 action 判别） ----------


class CourseRelationKeepOrClear(StrictRequestModel):
    action: Literal["KEEP", "CLEAR"]


class CourseRelationSet(StrictRequestModel):
    action: Literal["SET"]
    course_id: UUID = Field(alias="courseId")

CourseRelationWrite = Annotated[
    CourseRelationKeepOrClear | CourseRelationSet,
    Field(discriminator="action"),
]


# ---------- 请求：更新 / 归档 / 恢复 ----------


class WorkspacePatchFields(StrictRequestModel):
    """契约 WorkspacePatchFields：缺省字段保持原值，description 显式传 null 表示清空。"""
    name: str | None = Field(default=None, min_length=1, max_length=120)
    description: str | None = None
    details: dict[str, str | None] | None = None
    course_relation: CourseRelationWrite | None = Field(default=None, alias="courseRelation")

    @field_validator("name")
    @classmethod
    def validate_name(cls, v: str | None) -> str:
        # 只有显式传入时才会进入校验器；契约中 name 不可为 null
        if v is None:
            raise ValueError("name 不能为 null。")
        return _normalize_name(v)

    @field_validator("course_relation")
    @classmethod
    def course_relation_not_null(cls, v: object) -> object:
        if v is None:
            raise ValueError("courseRelation 不能为 null，不修改时请省略或传 KEEP。")
        return v

    @model_validator(mode="after")
    def require_at_least_one_field(self) -> WorkspacePatchFields:
        if "details" in self.model_fields_set and not self.details:
            raise ValueError("请指定要更新或清空的档案字段。")
        if not {"name", "description", "course_relation", "details"} & self.model_fields_set:
            raise ValueError("name、description、details、courseRelation 至少需要提供一个。")
        return self


class WorkspaceUpdate(WorkspacePatchFields):
    base_version: Version = Field(alias="baseVersion")


class VersionBody(StrictRequestModel):
    """契约 requestBodies/Version：归档、恢复只携带基准版本。"""
    base_version: Version = Field(alias="baseVersion")


class EmptyPayload(StrictRequestModel):
    """同步命令 WORKSPACE_ARCHIVE / WORKSPACE_RESTORE 的 payload 必须是空对象。"""


# ---------- 响应 ----------


class CourseRelationNone(ResponseModel):
    state: Literal["NONE"] = "NONE"


class CourseRelationPrivate(ResponseModel):
    state: Literal["PRIVATE"] = "PRIVATE"
    label: Literal["私人课程"] = "私人课程"


class CourseRelationAccessible(ResponseModel):
    state: Literal["ACCESSIBLE"] = "ACCESSIBLE"
    course_id: UUID
    name: str
    status: WorkspaceStatus


CourseRelation = CourseRelationNone | CourseRelationPrivate | CourseRelationAccessible


class WorkspaceResponse(ResponseModel):
    """契约 Workspace：当前账号视角下的工作区投影。"""
    id: UUID
    owner_user_id: UUID
    kind: WorkspaceKind
    name: str
    description: str | None
    details: dict[str, str] | None = None
    status: WorkspaceStatus
    visibility: WorkspaceVisibility
    course_relation: CourseRelation
    allowed_actions: list[str]
    version: int
    created_at: datetime
    updated_at: datetime
    archived_at: datetime | None

    @classmethod
    def from_model(
        cls,
        ws: Workspace,
        *,
        course_relation: CourseRelation,
        allowed_actions: list[str],
    ) -> WorkspaceResponse:
        return cls(
            id=ws.id,
            owner_user_id=ws.owner_user_id,
            kind=ws.kind,  # type: ignore[arg-type]
            name=ws.name,
            description=ws.description,
            details=ws.details,
            status=ws.status,  # type: ignore[arg-type]
            visibility=ws.visibility,  # type: ignore[arg-type]
            course_relation=course_relation,
            allowed_actions=allowed_actions,
            version=ws.version,
            created_at=to_shanghai(ws.created_at),  # type: ignore[arg-type]
            updated_at=to_shanghai(ws.updated_at),  # type: ignore[arg-type]
            archived_at=to_shanghai(ws.archived_at),
        )


class WorkspaceListResponse(ResponseModel):
    items: list[WorkspaceResponse]
    next_cursor: str | None
