"""项目协作请求/响应 DTO（camelCase，严格拒绝未知字段，邀请令牌仅创建时返回一次）。"""

from __future__ import annotations

from datetime import datetime
from typing import Literal
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field
from pydantic.alias_generators import to_camel

from kaixu_api.core.pagination import to_shanghai
from kaixu_api.modules.collaboration import policy
from kaixu_api.modules.collaboration.models import OwnershipTransfer, ProjectInvitation
from kaixu_api.modules.workspaces.schemas import Version

MemberRole = Literal["OWNER", "MEMBER"]
MemberStatus = Literal["ACTIVE", "LEFT", "REMOVED"]
InvitationStatus = Literal["PENDING", "ACCEPTED", "REVOKED", "EXPIRED"]
OwnershipTransferStatus = Literal["PENDING", "ACCEPTED", "DECLINED", "CANCELLED"]


class StrictRequestModel(BaseModel):
    model_config = ConfigDict(extra="forbid")


class ResponseModel(BaseModel):
    model_config = ConfigDict(populate_by_name=True, alias_generator=to_camel)


# ---------- 共享确认 ----------


class ConfirmSharingRequest(StrictRequestModel):
    base_version: Version = Field(alias="baseVersion")


# ---------- 成员 ----------


class WorkspaceMemberResponse(ResponseModel):
    user_id: UUID
    display_name: str
    role: MemberRole
    status: MemberStatus
    joined_at: datetime


class WorkspaceMemberListResponse(ResponseModel):
    items: list[WorkspaceMemberResponse]


# ---------- 邀请 ----------


class InvitationCreateRequest(StrictRequestModel):
    expires_in_days: int = Field(default=7, alias="expiresInDays", ge=1, le=7)


class InvitationResponse(ResponseModel):
    id: UUID
    workspace_id: UUID
    inviter_user_id: UUID
    status: InvitationStatus
    expires_at: datetime
    accepted_by: UUID | None
    accepted_at: datetime | None
    revoked_by: UUID | None
    revoked_at: datetime | None
    created_at: datetime

    @classmethod
    def from_model(cls, inv: ProjectInvitation, *, now: datetime) -> InvitationResponse:
        return cls(
            id=inv.id,
            workspace_id=inv.workspace_id,
            inviter_user_id=inv.inviter_user_id,
            status=policy.derive_invitation_status(inv, now=now),  # type: ignore[arg-type]
            expires_at=to_shanghai(inv.expires_at),  # type: ignore[arg-type]
            accepted_by=inv.accepted_by,
            accepted_at=to_shanghai(inv.accepted_at),
            revoked_by=inv.revoked_by,
            revoked_at=to_shanghai(inv.revoked_at),
            created_at=to_shanghai(inv.created_at),  # type: ignore[arg-type]
        )


class InvitationCreateResponse(InvitationResponse):
    """创建邀请的响应：token 仅此一次返回，服务端只存 SHA-256 哈希。"""

    token: str

    @classmethod
    def from_created(
        cls,
        inv: ProjectInvitation,
        *,
        token: str,
        now: datetime,
    ) -> InvitationCreateResponse:
        base = InvitationResponse.from_model(inv, now=now)
        return cls(**base.model_dump(), token=token)


class InvitationListResponse(ResponseModel):
    items: list[InvitationResponse]


# ---------- 所有权交接 ----------


class OwnershipTransferCreateRequest(StrictRequestModel):
    to_user_id: UUID = Field(alias="toUserId")


class OwnershipTransferResponse(ResponseModel):
    id: UUID
    workspace_id: UUID
    from_user_id: UUID
    from_display_name: str
    to_user_id: UUID
    to_display_name: str
    status: OwnershipTransferStatus
    requested_at: datetime
    resolved_at: datetime | None
    version: int

    @classmethod
    def from_model(
        cls,
        transfer: OwnershipTransfer,
        *,
        from_display_name: str,
        to_display_name: str,
    ) -> OwnershipTransferResponse:
        return cls(
            id=transfer.id,
            workspace_id=transfer.workspace_id,
            from_user_id=transfer.from_user_id,
            from_display_name=from_display_name,
            to_user_id=transfer.to_user_id,
            to_display_name=to_display_name,
            status=transfer.status,  # type: ignore[arg-type]
            requested_at=to_shanghai(transfer.requested_at),  # type: ignore[arg-type]
            resolved_at=to_shanghai(transfer.resolved_at),
            version=transfer.version,
        )


class OwnershipTransferListResponse(ResponseModel):
    items: list[OwnershipTransferResponse]
