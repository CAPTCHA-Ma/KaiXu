"""日程 ORM 模型（对应 06-lean-schema.md §3.8 fixed_event 与 §3.9 work_session）。

- FixedEvent: 课程、会议、个人活动等固定占用（半开区间 [starts_at, ends_at)）。
- WorkSession: 本人安排的任务执行时段，严格私有；任务软删或成员失权时脱链保留。
"""

from __future__ import annotations

from datetime import UTC, date, datetime
from uuid import UUID

from sqlalchemy import (
    JSON,
    BigInteger,
    Boolean,
    CheckConstraint,
    Date,
    DateTime,
    ForeignKey,
    Index,
    Integer,
    String,
    Text,
    UniqueConstraint,
    Uuid,
    false,
    text,
)
from sqlalchemy.dialects.postgresql import JSONB
from sqlalchemy.orm import Mapped, mapped_column

from kaixu_api.core.database import Base
from kaixu_api.core.ids import generate_uuid7


def _utcnow() -> datetime:
    return datetime.now(UTC)


class FixedEvent(Base):
    __tablename__ = "fixed_event"
    __table_args__ = (
        CheckConstraint("length(trim(title)) > 0", name="title_not_blank"),
        CheckConstraint("ends_at > starts_at", name="time_order_valid"),
        CheckConstraint("version >= 1", name="version_positive"),
        CheckConstraint("reminder_offset_minutes BETWEEN 0 AND 10080", name="reminder_range"),
        CheckConstraint("(repeat_weekdays IS NULL) = (repeat_until IS NULL)", name="rule_pair"),
        CheckConstraint(
            "(NOT is_override AND series_id IS NULL AND original_date IS NULL AND NOT is_cancelled)"
            " OR (is_override AND series_id IS NOT NULL AND series_id <> id "
            "AND original_date IS NOT NULL AND repeat_until IS NULL)",
            name="exception_identity",
        ),
        UniqueConstraint("series_id", "original_date", name="uq_fixed_event_occurrence"),
        Index(
            "ix_fixed_event_owner_time",
            "owner_user_id",
            "starts_at",
            "ends_at",
            sqlite_where=text("deleted_at IS NULL"),
            postgresql_where=text("deleted_at IS NULL"),
        ),
        Index(
            "ix_fixed_event_workspace_time",
            "workspace_id",
            "starts_at",
            "ends_at",
            sqlite_where=text("deleted_at IS NULL"),
            postgresql_where=text("deleted_at IS NULL"),
        ),
    )

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=generate_uuid7)
    workspace_id: Mapped[UUID | None] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("workspace.id"),
        nullable=True,
    )
    owner_user_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id"),
        nullable=False,
    )
    title: Mapped[str] = mapped_column(String(200), nullable=False)
    description: Mapped[str | None] = mapped_column(Text, nullable=True)
    starts_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    ends_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    reminder_offset_minutes: Mapped[int | None] = mapped_column(Integer)
    repeat_weekdays: Mapped[list[int] | None] = mapped_column(JSON(none_as_null=True))
    repeat_until: Mapped[date | None] = mapped_column(Date)
    series_id: Mapped[UUID | None] = mapped_column(ForeignKey("fixed_event.id"))
    original_date: Mapped[date | None] = mapped_column(Date)
    is_override: Mapped[bool] = mapped_column(Boolean, default=False, server_default=text("false"))
    is_cancelled: Mapped[bool] = mapped_column(Boolean, default=False, server_default=text("false"))
    version: Mapped[int] = mapped_column(BigInteger, nullable=False, default=1)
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


class WorkSession(Base):
    __tablename__ = "work_session"
    __table_args__ = (
        CheckConstraint("ends_at > starts_at", name="time_order_valid"),
        CheckConstraint(
            "(task_id IS NULL AND detached_at IS NOT NULL) "
            "OR (task_id IS NOT NULL AND detached_at IS NULL)",
            name="detached_sync",
        ),
        CheckConstraint("version >= 1", name="version_positive"),
        Index("ix_work_session_owner_time", "owner_user_id", "starts_at", "ends_at"),
        Index("ix_work_session_task_time", "task_id", "starts_at"),
    )

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=generate_uuid7)
    task_id: Mapped[UUID | None] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("task.id", ondelete="RESTRICT"),
        nullable=True,
    )
    owner_user_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id", ondelete="CASCADE"),
        nullable=False,
    )
    starts_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    ends_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    note: Mapped[str | None] = mapped_column(Text, nullable=True)
    stage_ids: Mapped[list[str]] = mapped_column(
        JSON().with_variant(JSONB(), "postgresql"),
        nullable=False,
        default=list,
        server_default=text("'[]'"),
    )
    overlap_confirmed: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)
    is_locked: Mapped[bool] = mapped_column(
        Boolean, nullable=False, default=False, server_default=false()
    )
    completed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    deleted_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    cancelled_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    detached_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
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
