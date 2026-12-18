"""工作区 ORM 模型（对应 06-lean-schema.md §3.3 与 08-server-api-contract.md）。"""

from __future__ import annotations

from datetime import UTC, datetime
from uuid import UUID

from sqlalchemy import (
    JSON,
    BigInteger,
    CheckConstraint,
    DateTime,
    ForeignKey,
    Index,
    String,
    Text,
    UniqueConstraint,
    Uuid,
)
from sqlalchemy.orm import Mapped, mapped_column

from kaixu_api.core.database import Base
from kaixu_api.core.ids import generate_uuid7


def _utcnow() -> datetime:
    return datetime.now(UTC)


class Workspace(Base):
    __tablename__ = "workspace"
    __table_args__ = (
        CheckConstraint("kind IN ('COURSE', 'PROJECT')", name="kind_valid"),
        CheckConstraint("visibility IN ('PERSONAL', 'SHARED')", name="visibility_valid"),
        CheckConstraint("status IN ('ACTIVE', 'ARCHIVED')", name="status_valid"),
        CheckConstraint("length(trim(name)) > 0", name="name_not_blank"),
        CheckConstraint("version >= 1", name="version_positive"),
        CheckConstraint(
            "kind != 'COURSE' OR (visibility = 'PERSONAL' AND linked_course_id IS NULL)",
            name="course_constraints",
        ),
        CheckConstraint(
            "linked_course_id IS NULL OR linked_course_id != id",
            name="no_self_link",
        ),
        CheckConstraint(
            "visibility != 'SHARED' OR sharing_confirmed_at IS NOT NULL",
            name="shared_requires_confirmation",
        ),
        CheckConstraint(
            "(status = 'ARCHIVED' AND archived_at IS NOT NULL) "
            "OR (status = 'ACTIVE' AND archived_at IS NULL)",
            name="archived_at_sync",
        ),
        CheckConstraint(
            "(pending_owner_id IS NULL AND pending_owner_requested_at IS NULL) "
            "OR (pending_owner_id IS NOT NULL AND pending_owner_requested_at IS NOT NULL)",
            name="pending_owner_pair",
        ),
        CheckConstraint(
            "pending_owner_id IS NULL OR pending_owner_id != owner_user_id",
            name="pending_owner_not_self",
        ),
        UniqueConstraint("owner_user_id", "kind", "name", name="uq_workspace_owner_kind_name"),
        Index(
            "ix_workspace_name_trgm", "name", postgresql_using="gin",
            postgresql_ops={"name": "gin_trgm_ops"},
        ).ddl_if(dialect="postgresql"),
        Index("ix_workspace_owner_status_kind", "owner_user_id", "status", "kind"),
        Index("ix_workspace_owner_updated_id", "owner_user_id", "updated_at", "id"),
        Index("ix_workspace_linked_course", "linked_course_id"),
    )

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=generate_uuid7)
    owner_user_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id"),
        nullable=False,
    )
    kind: Mapped[str] = mapped_column(String(16), nullable=False)
    visibility: Mapped[str] = mapped_column(String(16), nullable=False, default="PERSONAL")
    name: Mapped[str] = mapped_column(String(120), nullable=False)
    details: Mapped[dict[str, str] | None] = mapped_column(JSON(none_as_null=True), nullable=True)
    description: Mapped[str | None] = mapped_column(Text, nullable=True)
    linked_course_id: Mapped[UUID | None] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("workspace.id", ondelete="SET NULL"),
        nullable=True,
    )
    status: Mapped[str] = mapped_column(String(16), nullable=False, default="ACTIVE")
    sharing_confirmed_at: Mapped[datetime | None] = mapped_column(
        DateTime(timezone=True),
        nullable=True,
    )
    pending_owner_id: Mapped[UUID | None] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id", ondelete="SET NULL"),
        nullable=True,
    )
    pending_owner_requested_at: Mapped[datetime | None] = mapped_column(
        DateTime(timezone=True),
        nullable=True,
    )
    version: Mapped[int] = mapped_column(BigInteger, nullable=False, default=1)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        nullable=False,
        default=_utcnow,
    )
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        nullable=False,
        default=_utcnow,
        onupdate=_utcnow,
    )
    archived_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
