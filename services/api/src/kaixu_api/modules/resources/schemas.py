"""资料与任务引用请求/响应 DTO（camelCase，严格拒绝未知字段）。"""

from __future__ import annotations

from datetime import datetime
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator
from pydantic.alias_generators import to_camel

from kaixu_api.core.pagination import to_shanghai
from kaixu_api.modules.resources.models import Resource, ResourceTaskLink
from kaixu_api.modules.resources.policy import validate_http_url
from kaixu_api.modules.workspaces.schemas import Version

ResourceKind = Literal["LINK", "TEXT", "ATTACHMENT"]


def _normalize_name(value: str) -> str:
    cleaned = value.strip()
    if not cleaned:
        raise ValueError("资料名称不能为空白。")
    if len(cleaned) > 200:
        raise ValueError("资料名称不能超过 200 个字符。")
    return cleaned


class StrictRequestModel(BaseModel):
    model_config = ConfigDict(extra="forbid")


class ResponseModel(BaseModel):
    model_config = ConfigDict(populate_by_name=True, alias_generator=to_camel)


class ResourceCreateFields(StrictRequestModel):
    """创建资料载荷（REST POST 与同步命令 RESOURCE_CREATE 共用）。"""

    workspace_id: UUID | None = Field(default=None, alias="workspaceId")
    name: str = Field(min_length=1, max_length=200)
    description: str | None = None
    kind: ResourceKind
    url: str | None = None
    text_content: str | None = Field(default=None, alias="textContent")

    @field_validator("name")
    @classmethod
    def validate_name(cls, v: str) -> str:
        return _normalize_name(v)

    @model_validator(mode="after")
    def validate_kind_fields(self) -> ResourceCreateFields:
        if self.kind == "LINK":
            if self.url is None or not self.url.strip():
                raise ValueError("LINK 类型资料必须提供有效的 http(s) URL。")
            if self.text_content is not None:
                raise ValueError("LINK 类型资料不能提供 textContent。")
            self.url = validate_http_url(self.url)
        elif self.kind == "TEXT":
            if self.text_content is None or not self.text_content.strip():
                raise ValueError("TEXT 类型资料必须提供非空 textContent。")
            if self.url is not None:
                raise ValueError("TEXT 类型资料不能提供 url。")
        elif self.url is not None or self.text_content is not None:
            raise ValueError("附件资料不能提供 url 或 textContent。")
        return self


class ResourceCreateRequest(StrictRequestModel):
    """REST POST /workspaces/{workspaceId}/resources 请求体（workspaceId 来自路径）。"""

    id: UUID
    name: str = Field(min_length=1, max_length=200)
    description: str | None = None
    kind: ResourceKind
    url: str | None = None
    text_content: str | None = Field(default=None, alias="textContent")

    @field_validator("name")
    @classmethod
    def validate_name(cls, v: str) -> str:
        return _normalize_name(v)

    @model_validator(mode="after")
    def validate_kind_fields(self) -> ResourceCreateRequest:
        if self.kind == "LINK":
            if self.url is None or not self.url.strip():
                raise ValueError("LINK 类型资料必须提供有效的 http(s) URL。")
            if self.text_content is not None:
                raise ValueError("LINK 类型资料不能提供 textContent。")
            self.url = validate_http_url(self.url)
        elif self.kind == "TEXT":
            if self.text_content is None or not self.text_content.strip():
                raise ValueError("TEXT 类型资料必须提供非空 textContent。")
            if self.url is not None:
                raise ValueError("TEXT 类型资料不能提供 url。")
        elif self.url is not None or self.text_content is not None:
            raise ValueError("附件资料不能提供 url 或 textContent。")
        return self


class ResourcePatchFields(StrictRequestModel):
    """更新资料载荷（REST PATCH 与同步命令 RESOURCE_UPDATE 共用）。"""

    name: str | None = Field(default=None, min_length=1, max_length=200)
    description: str | None = None
    url: str | None = None
    text_content: str | None = Field(default=None, alias="textContent")

    @field_validator("name")
    @classmethod
    def validate_name(cls, v: str | None) -> str:
        if v is None:
            raise ValueError("name 不能为 null。")
        return _normalize_name(v)

    @field_validator("url")
    @classmethod
    def validate_url(cls, v: str | None) -> str:
        if v is None:
            raise ValueError("url 不能为 null。")
        return validate_http_url(v)

    @field_validator("text_content")
    @classmethod
    def validate_text_content(cls, v: str | None) -> str:
        if v is None or not v.strip():
            raise ValueError("textContent 不能为空。")
        return v

    @model_validator(mode="after")
    def require_at_least_one(self) -> ResourcePatchFields:
        if not ({"name", "description", "url", "text_content"} & self.model_fields_set):
            raise ValueError("至少需要提供一个可修改的资料字段。")
        return self


class ResourceUpdateRequest(ResourcePatchFields):
    base_version: Version = Field(alias="baseVersion")


class ResourceLinkFields(StrictRequestModel):
    """关联/解除任务载荷（REST 与同步命令共用）。"""

    task_id: UUID = Field(alias="taskId")


class ResourceResponse(ResponseModel):
    id: UUID
    created_by: UUID
    workspace_id: UUID
    name: str
    description: str | None
    kind: ResourceKind
    url: str | None
    text_content: str | None
    current_attachment_id: UUID | None = None
    linked_task_ids: list[UUID]
    linked_task_count: int
    version: int
    created_at: datetime
    updated_at: datetime

    @classmethod
    def from_model(
        cls,
        resource: Resource,
        *,
        linked_task_ids: list[UUID],
    ) -> ResourceResponse:
        return cls(
            id=resource.id,
            created_by=resource.created_by,
            workspace_id=resource.workspace_id,
            name=resource.name,
            description=resource.description,
            kind=resource.kind,  # type: ignore[arg-type]
            url=resource.url,
            text_content=resource.text_content,
            current_attachment_id=resource.current_attachment_id,
            linked_task_ids=linked_task_ids,
            linked_task_count=len(linked_task_ids),
            version=resource.version,
            created_at=to_shanghai(resource.created_at),  # type: ignore[arg-type]
            updated_at=to_shanghai(resource.updated_at),  # type: ignore[arg-type]
        )


class ResourceListResponse(ResponseModel):
    items: list[ResourceResponse]
    next_cursor: str | None


class ResourceDeleteResponse(ResponseModel):
    resource_id: UUID
    unlinked_task_count: int


class ResourceTaskLinkResponse(ResponseModel):
    resource_id: UUID
    task_id: UUID
    created_at: datetime

    @classmethod
    def from_model(cls, link: ResourceTaskLink) -> ResourceTaskLinkResponse:
        return cls(
            resource_id=link.resource_id,
            task_id=link.task_id,
            created_at=to_shanghai(link.created_at),  # type: ignore[arg-type]
        )
