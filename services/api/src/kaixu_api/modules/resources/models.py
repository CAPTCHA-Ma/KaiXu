"""资料与任务引用 ORM 模型（对应 06-lean-schema.md §3.10 resource 与 §3.11 resource_task_link）。

支持链接、文本与版本化附件。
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
    Text,
    UniqueConstraint,
    Uuid,
    text,
)
from sqlalchemy.orm import Mapped, mapped_column

from kaixu_api.core.database import Base
from kaixu_api.core.ids import generate_uuid7


def _utcnow() -> datetime:
    return datetime.now(UTC)


class Resource(Base):
    __tablename__ = "resource"
    __table_args__ = (
        CheckConstraint("length(trim(name)) > 0", name="name_not_blank"),
        CheckConstraint("kind IN ('LINK', 'TEXT', 'ATTACHMENT')", name="kind_valid"),
        CheckConstraint(
            "kind != 'LINK' OR (url IS NOT NULL AND text_content IS NULL)",
            name="link_requires_url",
        ),
        CheckConstraint(
            "kind != 'TEXT' OR (text_content IS NOT NULL AND url IS NULL)",
            name="text_requires_content",
        ),
        CheckConstraint("version >= 1", name="version_positive"),
        # 0006 已在 PostgreSQL 创建，保留现有 GIN 索引，避免自动迁移误删。
        Index(
            "ix_resource_name_trgm",
            "name",
            postgresql_using="gin",
            postgresql_ops={"name": "gin_trgm_ops"},
        ).ddl_if(dialect="postgresql"),
        Index(
            "ix_resource_workspace_updated",
            "workspace_id",
            "updated_at",
            sqlite_where=text("deleted_at IS NULL"),
            postgresql_where=text("deleted_at IS NULL"),
        ),
    )

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=generate_uuid7)
    workspace_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("workspace.id", ondelete="CASCADE"),
        nullable=False,
    )
    name: Mapped[str] = mapped_column(String(200), nullable=False)
    description: Mapped[str | None] = mapped_column(Text, nullable=True)
    kind: Mapped[str] = mapped_column(String(16), nullable=False)
    url: Mapped[str | None] = mapped_column(Text, nullable=True)
    text_content: Mapped[str | None] = mapped_column(Text, nullable=True)
    current_attachment_id: Mapped[UUID | None]
    version: Mapped[int] = mapped_column(BigInteger, nullable=False, default=1)
    created_by: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id"),
        nullable=False,
    )
    last_modified_by: Mapped[UUID | None] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id", ondelete="SET NULL"),
        nullable=True,
    )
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
    deleted_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)


class ResourceTaskLink(Base):
    __tablename__ = "resource_task_link"
    __table_args__ = (Index("ix_resource_task_link_resource", "resource_id"),)

    task_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("task.id", ondelete="CASCADE"),
        primary_key=True,
    )
    resource_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("resource.id", ondelete="CASCADE"),
        primary_key=True,
    )
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        nullable=False,
        default=_utcnow,
    )


class Attachment(Base):
    __tablename__ = "resource_attachment"
    __table_args__ = (UniqueConstraint("resource_id", "version_no"),)
    id: Mapped[UUID] = mapped_column(primary_key=True, default=generate_uuid7)
    resource_id: Mapped[UUID] = mapped_column(ForeignKey("resource.id", ondelete="CASCADE"))
    version_no: Mapped[int]
    restored_from_version_no: Mapped[int | None]
    created_by: Mapped[UUID] = mapped_column(ForeignKey("app_user.id"))
    file_name: Mapped[str]
    content_type: Mapped[str]
    size_bytes: Mapped[int]
    sha256: Mapped[str]
    object_key: Mapped[str | None]
    data: Mapped[bytes | None] = mapped_column(LargeBinary, deferred=True)
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    completed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
