"""同步与幂等 ORM 模型（对应 06-lean-schema.md §3.16 operation_log，并补充范围版本表）。

- operation_log：REST 的 Idempotency-Key 与 /sync/push 的 operationId 共用的终态回执。
  主键为 (user_id, id)，即"按账号和 ID"隔离；只保存规范化命令哈希与结果，不保存原始请求体。
- sync_scope：每个授权范围（本人 me / 某个工作区）的 revision，
  与业务写入在同一事务内自增，供 /sync/scopes 对账与 /sync/pull 快照校验。
"""

from __future__ import annotations

from datetime import UTC, datetime
from typing import Any
from uuid import UUID

from sqlalchemy import (
    JSON,
    BigInteger,
    CheckConstraint,
    DateTime,
    ForeignKey,
    Index,
    LargeBinary,
    String,
    Text,
    Uuid,
)
from sqlalchemy.dialects.postgresql import JSONB
from sqlalchemy.orm import Mapped, mapped_column

from kaixu_api.core.database import Base

JsonType = JSON().with_variant(JSONB(), "postgresql")


def _utcnow() -> datetime:
    return datetime.now(UTC)


class OperationLog(Base):
    __tablename__ = "operation_log"
    __table_args__ = (
        CheckConstraint("status IN ('APPLIED', 'REJECTED', 'CONFLICT')", name="status_valid"),
        CheckConstraint("length(payload_hash) = 32", name="payload_hash_len"),
        Index("ix_operation_log_user_created", "user_id", "created_at"),
    )

    user_id: Mapped[UUID] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id", ondelete="CASCADE"),
        primary_key=True,
    )
    id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True)
    device_id: Mapped[str | None] = mapped_column(Text, nullable=True)
    entity_type: Mapped[str] = mapped_column(String(40), nullable=False)
    entity_id: Mapped[UUID] = mapped_column(Uuid(as_uuid=True), nullable=False)
    operation_type: Mapped[str] = mapped_column(String(40), nullable=False)
    base_version: Mapped[int | None] = mapped_column(BigInteger, nullable=True)
    payload_hash: Mapped[bytes] = mapped_column(LargeBinary(32), nullable=False)
    status: Mapped[str] = mapped_column(String(16), nullable=False)
    result: Mapped[dict[str, Any] | None] = mapped_column(JsonType, nullable=True)
    error_code: Mapped[str | None] = mapped_column(String(64), nullable=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        nullable=False,
        default=_utcnow,
    )
    applied_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)


class SyncScope(Base):
    __tablename__ = "sync_scope"
    __table_args__ = (CheckConstraint("revision >= 1", name="revision_positive"),)

    # 存储键：本人范围为 me:{user_uuid}，工作区范围为 workspace:{workspace_uuid}
    scope_key: Mapped[str] = mapped_column(String(80), primary_key=True)
    revision: Mapped[int] = mapped_column(BigInteger, nullable=False, default=1)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        nullable=False,
        default=_utcnow,
        onupdate=_utcnow,
    )
