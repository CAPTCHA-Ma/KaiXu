"""UC14 wire models. Token disclosure is limited to the first issue response."""

from datetime import datetime
from typing import Literal
from uuid import UUID

from pydantic import Field, SecretStr

from kaixu_api.core.pagination import to_shanghai
from kaixu_api.modules.collaboration.models import OwnershipTransfer
from kaixu_api.modules.workspaces.schemas import ResponseModel, StrictRequestModel, Version


class ConfirmSharing(StrictRequestModel):
    base_version: Version = Field(alias="baseVersion")
    revision: str = Field(pattern=r"^(0|[1-9][0-9]*)$")


class CreateInvitation(StrictRequestModel):
    expires_in_days: int = Field(default=7, alias="expiresInDays", strict=True, ge=1)


class AcceptInvitation(StrictRequestModel):
    token: SecretStr = Field(min_length=1, repr=False, json_schema_extra={"writeOnly": True})


class InvitationMetadata(ResponseModel):
    invitation_id: UUID
    expires_at: datetime


class IssuedInvitation(InvitationMetadata):
    token: str = Field(min_length=1, repr=False)


class InvitationPage(ResponseModel):
    items: list[InvitationMetadata]
    next_cursor: str | None


class ActiveMember(ResponseModel):
    membership_id: UUID
    user_id: UUID
    display_name: str
    role: Literal["OWNER", "MEMBER"]
    status: Literal["ACTIVE"] = "ACTIVE"
    joined_at: datetime


class MemberPage(ResponseModel):
    items: list[ActiveMember]
    next_cursor: str | None


OwnershipTransferStatus = Literal["PENDING", "ACCEPTED", "DECLINED", "CANCELLED"]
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
    ) -> "OwnershipTransferResponse":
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
