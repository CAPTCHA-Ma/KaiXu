"""项目成员 ORM 模型（对应 06-lean-schema.md §3.4 workspace_member）。

用于支持共享项目成员投影（含私人课程占位）以及 /sync/scopes、/sync/pull 的显式撤权判定。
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
    """单次邀请绑定到接受时的资格，重新加入不会复活旧令牌。"""

    __tablename__ = "project_invitation"
    __table_args__ = (
        CheckConstraint("length(token_hash) = 32", name="token_hash_len"),
        CheckConstraint("expires_at > created_at", name="expiry"),
        CheckConstraint(
            "(accepted_at IS NULL AND accepted_by IS NULL AND membership_id IS NULL) OR "
            "(accepted_at IS NOT NULL AND accepted_by IS NOT NULL AND membership_id IS NOT NULL "
            "AND revoked_at IS NULL)",
            name="acceptance",
        ),
        CheckConstraint(
            "(revoked_at IS NULL) = (revoked_by IS NULL)",
            name="revocation",
        ),
        Index("ix_project_invitation_workspace_id_id", "workspace_id", "id"),
    )

    id: Mapped[UUID] = mapped_column(primary_key=True, default=generate_uuid7)
    workspace_id: Mapped[UUID] = mapped_column(ForeignKey("workspace.id", ondelete="CASCADE"))
    inviter_user_id: Mapped[UUID] = mapped_column(ForeignKey("app_user.id"))
    token_hash: Mapped[bytes] = mapped_column(LargeBinary(32), unique=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=_utcnow)
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    accepted_by: Mapped[UUID | None] = mapped_column(ForeignKey("app_user.id"))
    membership_id: Mapped[UUID | None] = mapped_column(ForeignKey("workspace_member.id"))
    accepted_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    revoked_by: Mapped[UUID | None] = mapped_column(ForeignKey("app_user.id"))
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))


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
