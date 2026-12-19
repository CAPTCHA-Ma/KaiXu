"""私有来源、加密凭据和待审核候选。"""

from datetime import UTC, datetime
from uuid import UUID

from sqlalchemy import CheckConstraint, DateTime, ForeignKey, Index, UniqueConstraint, text
from sqlalchemy.orm import Mapped, mapped_column

from kaixu_api.core.database import Base
from kaixu_api.core.ids import generate_uuid7
from kaixu_api.modules.sync.models import JsonType


def now():
    return datetime.now(UTC)


class Source(Base):
    __tablename__ = "source_connection"
    __table_args__ = (
        UniqueConstraint("user_id", "source_type", "external_account_id"),
        Index(
            "ix_source_pending_job",
            "queued_at",
            "id",
            postgresql_where=text("job_id IS NOT NULL"),
            sqlite_where=text("job_id IS NOT NULL"),
        ),
        CheckConstraint("status IN ('CONNECTED','PAUSED','REVOKED','ERROR')", name="status_valid"),
    )
    id: Mapped[UUID] = mapped_column(primary_key=True, default=generate_uuid7)
    user_id: Mapped[UUID] = mapped_column(ForeignKey("app_user.id", ondelete="CASCADE"))
    source_type: Mapped[str]
    display_name: Mapped[str]
    external_account_id: Mapped[str]
    canvas_url: Mapped[str | None]
    scope: Mapped[dict] = mapped_column(JsonType)
    status: Mapped[str] = mapped_column(default="CONNECTED")
    last_success_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    last_error_code: Mapped[str | None]
    warnings: Mapped[list | None] = mapped_column(JsonType)
    retry_after_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    canvas_observation: Mapped[dict | None] = mapped_column(JsonType)
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    job_id: Mapped[UUID | None]
    queued_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=now)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=now, onupdate=now)
    version: Mapped[int] = mapped_column(default=1)
    __mapper_args__ = {"version_id_col": version}


class Credential(Base):
    __tablename__ = "source_credential"
    source_connection_id: Mapped[UUID] = mapped_column(
        ForeignKey("source_connection.id", ondelete="CASCADE"), primary_key=True
    )
    ciphertext: Mapped[bytes]
    nonce: Mapped[bytes]
    key_version: Mapped[int] = mapped_column(default=1)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=now)


class Candidate(Base):
    __tablename__ = "intake_candidate"
    __table_args__ = (
        UniqueConstraint(
            "user_id",
            "source_type",
            "external_account_id",
            "external_record_id",
            "source_version",
            name="uq_candidate_record_version",
        ),
        Index("ix_candidate_owner_status", "user_id", "status", "created_at"),
        Index(
            "uq_candidate_accepted",
            "user_id",
            "source_type",
            "external_account_id",
            "external_record_id",
            unique=True,
            postgresql_where=text("status='ACCEPTED'"),
            sqlite_where=text("status='ACCEPTED'"),
        ),
        CheckConstraint("target_task_id IS NULL OR target_event_id IS NULL", name="single_target"),
    )
    id: Mapped[UUID] = mapped_column(primary_key=True, default=generate_uuid7)
    user_id: Mapped[UUID] = mapped_column(ForeignKey("app_user.id", ondelete="CASCADE"))
    source_connection_id: Mapped[UUID | None] = mapped_column(ForeignKey("source_connection.id"))
    source_type: Mapped[str]
    external_account_id: Mapped[str] = mapped_column(default="")
    external_record_id: Mapped[str | None]
    source_version: Mapped[str] = mapped_column(default="1")
    candidate_type: Mapped[str] = mapped_column(default="NEW")
    status: Mapped[str] = mapped_column(default="PENDING")
    original_text: Mapped[str]
    fields: Mapped[dict] = mapped_column(JsonType)
    field_changes: Mapped[list] = mapped_column(JsonType, default=list)
    target_task_id: Mapped[UUID | None] = mapped_column(ForeignKey("task.id"))
    target_event_id: Mapped[UUID | None] = mapped_column(ForeignKey("fixed_event.id"))
    version: Mapped[int] = mapped_column(default=1)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=now)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=now, onupdate=now)
    __mapper_args__ = {"version_id_col": version}
