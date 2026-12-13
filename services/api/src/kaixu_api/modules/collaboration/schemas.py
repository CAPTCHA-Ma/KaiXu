"""UC14 wire models. Token disclosure is limited to the first issue response."""

from datetime import datetime
from typing import Literal
from uuid import UUID

from pydantic import Field, SecretStr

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
