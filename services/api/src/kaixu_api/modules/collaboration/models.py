"""项目协作 ORM 模型：成员、项目邀请与所有权交接。

- WorkspaceMember: 06-lean-schema.md §3.4 workspace_member
- ProjectInvitation: 06-lean-schema.md §3.5 project_invitation
- OwnershipTransfer: 承载 03-api-design.md §4.2 /ownership-transfers/{transferId} 生命周期，
  并与 workspace.pending_owner_id / pending_owner_requested_at 同事务同步维护。
"""

from __future__ import annotations

from datetime import UTC, datetime
from uuid import UUID

from sqlalchemy import (
    BigInteger,
    CheckConstraint,
    DateTime,
    ForeignKey,
    Index,
    LargeBinary,
    String,
    Uuid,
    text,
)
from sqlalchemy.orm import Mapped, mapped_column

from kaixu_api.core.database import Base
from kaixu_api.core.ids import generate_uuid7


def _utcnow() -> datetime:
    return datetime.now(UTC)


class WorkspaceMember(Base):
    __tablename__ = "workspace_member"
    __table_args__ = (
        CheckConstraint("role IN ('OWNER', 'MEMBER')", name="role_valid"),
        CheckConstraint("status IN ('ACTIVE', 'LEFT', 'REMOVED')", name="status_valid"),
        CheckConstraint(
            "(status = 'ACTIVE' AND left_at IS NULL) "
            "OR (status != 'ACTIVE' AND left_at IS NOT NULL)",
            name="left_at_sync",
        ),
        Index("ix_workspace_member_user_status", "user_id", "status"),
        Index("ix_workspace_member_workspace_status", "workspace_id", "status"),
        Index(
            "uq_workspace_member_active",
            "workspace_id",
            "user_id",
            unique=True,
            sqlite_where=text("status = 'ACTIVE'"),
            postgresql_where=text("status = 'ACTIVE'"),
        ),
        Index(
            "uq_workspace_member_active_owner",
            "workspace_id",
            unique=True,
            sqlite_where=text("role = 'OWNER' AND status = 'ACTIVE'"),
            postgresql_where=text("role = 'OWNER' AND status = 'ACTIVE'"),
        ),
    )

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=generate_uuid7)
    workspace_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("workspace.id", ondelete="CASCADE"),
        nullable=False,
    )
    user_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id", ondelete="CASCADE"),
        nullable=False,
    )
    role: Mapped[str] = mapped_column(String(16), nullable=False, default="MEMBER")
    status: Mapped[str] = mapped_column(String(16), nullable=False, default="ACTIVE")
    joined_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        nullable=False,
        default=_utcnow,
    )
    left_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)


class ProjectInvitation(Base):
    __tablename__ = "project_invitation"
    __table_args__ = (
        CheckConstraint("expires_at > created_at", name="expires_after_created"),
        CheckConstraint(
            "(accepted_by IS NULL AND accepted_at IS NULL) "
            "OR (accepted_by IS NOT NULL AND accepted_at IS NOT NULL)",
            name="accepted_pair",
        ),
        CheckConstraint(
            "(revoked_by IS NULL AND revoked_at IS NULL) "
            "OR (revoked_by IS NOT NULL AND revoked_at IS NOT NULL)",
            name="revoked_pair",
        ),
        CheckConstraint(
            "NOT (accepted_at IS NOT NULL AND revoked_at IS NOT NULL)",
            name="not_accepted_and_revoked",
        ),
        Index("ix_project_invitation_workspace_created", "workspace_id", "created_at"),
    )

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=generate_uuid7)
    workspace_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("workspace.id", ondelete="CASCADE"),
        nullable=False,
    )
    inviter_user_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id"),
        nullable=False,
    )
    token_hash: Mapped[bytes] = mapped_column(LargeBinary(32), nullable=False, unique=True)
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    accepted_by: Mapped[UUID | None] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id"),
        nullable=True,
    )
    accepted_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    revoked_by: Mapped[UUID | None] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id"),
        nullable=True,
    )
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        nullable=False,
        default=_utcnow,
    )


class OwnershipTransfer(Base):
    __tablename__ = "ownership_transfer"
    __table_args__ = (
        CheckConstraint(
            "status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'CANCELLED')",
            name="status_valid",
        ),
        CheckConstraint("from_user_id != to_user_id", name="distinct_users"),
        CheckConstraint(
            "(status = 'PENDING' AND resolved_at IS NULL) "
            "OR (status != 'PENDING' AND resolved_at IS NOT NULL)",
            name="resolved_at_sync",
        ),
        CheckConstraint("version >= 1", name="version_positive"),
        Index("ix_ownership_transfer_workspace_requested", "workspace_id", "requested_at"),
        Index(
            "uq_ownership_transfer_pending",
            "workspace_id",
            unique=True,
            sqlite_where=text("status = 'PENDING'"),
            postgresql_where=text("status = 'PENDING'"),
        ),
    )

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=generate_uuid7)
    workspace_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("workspace.id", ondelete="CASCADE"),
        nullable=False,
    )
    from_user_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id"),
        nullable=False,
    )
    to_user_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id"),
        nullable=False,
    )
    status: Mapped[str] = mapped_column(String(16), nullable=False, default="PENDING")
    requested_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        nullable=False,
        default=_utcnow,
    )
    resolved_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    version: Mapped[int] = mapped_column(BigInteger, nullable=False, default=1)
