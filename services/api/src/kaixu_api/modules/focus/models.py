"""番茄钟会话及其前后台时间片。"""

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
    Integer,
    String,
    Text,
    Uuid,
    text,
)
from sqlalchemy.dialects.postgresql import JSONB
from sqlalchemy.orm import Mapped, mapped_column

from kaixu_api.core.database import Base
from kaixu_api.core.ids import generate_uuid7

RUNNING_STATUSES = ("ACTIVE", "PAUSED")
RUNNING_FILTER = text("status IN ('ACTIVE', 'PAUSED')")


class FocusSession(Base):
    __tablename__ = "focus_session"
    __table_args__ = (
        CheckConstraint("target_minutes BETWEEN 1 AND 720", name="target_minutes_valid"),
        CheckConstraint(
            "status IN ('ACTIVE', 'PAUSED', 'COMPLETED', 'CANCELLED', 'INTERRUPTED')",
            name="status_valid",
        ),
        CheckConstraint(
            "result IN ('PENDING', 'MET', 'NOT_MET', 'INTERRUPTED')", name="result_valid"
        ),
        CheckConstraint(
            "(status IN ('ACTIVE', 'PAUSED')) = (ended_at IS NULL)", name="ended_at_sync"
        ),
        CheckConstraint(
            "(status = 'ACTIVE') = (active_since IS NOT NULL)", name="active_since_sync"
        ),
        CheckConstraint(
            "foreground_seconds >= 0 AND background_seconds >= 0 "
            "AND effective_seconds = foreground_seconds + background_seconds",
            name="seconds_valid",
        ),
        CheckConstraint("version >= 1", name="version_positive"),
        Index(
            "uq_focus_session_active",
            "user_id",
            unique=True,
            postgresql_where=RUNNING_FILTER,
            sqlite_where=RUNNING_FILTER,
        ),
        Index("ix_focus_session_user_time", "user_id", text("started_at DESC")),
        Index("ix_focus_session_task_time", "task_id", text("started_at DESC")),
    )

    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=generate_uuid7)
    client_session_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), unique=True)
    user_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True), ForeignKey("app_user.id", ondelete="CASCADE")
    )
    task_id: Mapped[UUID | None] = mapped_column(
        Uuid(as_uuid=True), ForeignKey("task.id", ondelete="SET NULL")
    )
    work_session_id: Mapped[UUID | None] = mapped_column(
        Uuid(as_uuid=True), ForeignKey("work_session.id", ondelete="SET NULL")
    )
    target_minutes: Mapped[int] = mapped_column(Integer)
    status: Mapped[str] = mapped_column(String(16), default="ACTIVE")
    result: Mapped[str] = mapped_column(String(16), default="PENDING")
    started_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    active_since: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    ended_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    segments: Mapped[list[dict]] = mapped_column(JSON().with_variant(JSONB(), "postgresql"))
    effective_seconds: Mapped[int] = mapped_column(Integer, default=0)
    foreground_seconds: Mapped[int] = mapped_column(Integer, default=0)
    background_seconds: Mapped[int] = mapped_column(Integer, default=0)
    note: Mapped[str] = mapped_column(Text, default="")
    version: Mapped[int] = mapped_column(BigInteger, default=1)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), onupdate=lambda: datetime.now(UTC)
    )

    __mapper_args__ = {"version_id_col": version}
