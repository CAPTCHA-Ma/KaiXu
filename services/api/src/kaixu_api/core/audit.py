"""安全审计日志 ORM 模型与写入辅助（对应 06-lean-schema.md §3.18 audit_log）。

仅记录脱敏上下文（ID、动作、结果、来源元数据），严禁写入密码、令牌、密钥或正文原文。
"""

from __future__ import annotations

from datetime import UTC, datetime
from typing import Any
from uuid import UUID

from sqlalchemy import JSON, BigInteger, DateTime, ForeignKey, Index, Integer, String, Text, Uuid
from sqlalchemy.dialects.postgresql import INET, JSONB
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import Mapped, mapped_column

from kaixu_api.core.database import Base
from kaixu_api.core.logging import get_request_id, redact_dict

AuditIdType = BigInteger().with_variant(Integer(), "sqlite")
IpAddressType = String(64).with_variant(INET(), "postgresql")
JsonType = JSON().with_variant(JSONB(), "postgresql")


def _utcnow() -> datetime:
    return datetime.now(UTC)


class AuditLog(Base):
    __tablename__ = "audit_log"
    __table_args__ = (
        Index("ix_audit_log_actor_created", "actor_user_id", "created_at"),
        Index("ix_audit_log_entity_created", "entity_type", "entity_id", "created_at"),
        Index("ix_audit_log_workspace_created", "workspace_id", "created_at"),
    )

    id: Mapped[int] = mapped_column(AuditIdType, primary_key=True, autoincrement=True)
    request_id: Mapped[str] = mapped_column(Text, nullable=False)
    actor_user_id: Mapped[UUID | None] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("app_user.id", ondelete="SET NULL"),
        nullable=True,
    )
    action: Mapped[str] = mapped_column(String(80), nullable=False)
    entity_type: Mapped[str | None] = mapped_column(String(40), nullable=True)
    entity_id: Mapped[UUID | None] = mapped_column(Uuid(as_uuid=True), nullable=True)
    workspace_id: Mapped[UUID | None] = mapped_column(
        Uuid(as_uuid=True),
        ForeignKey("workspace.id", ondelete="SET NULL"),
        nullable=True,
    )
    result: Mapped[str] = mapped_column(String(24), nullable=False, default="SUCCESS")
    ip: Mapped[str | None] = mapped_column(IpAddressType, nullable=True)
    user_agent: Mapped[str] = mapped_column(Text, nullable=False, default="")
    detail: Mapped[dict[str, Any]] = mapped_column(JsonType, nullable=False, default=dict)
    created_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True),
        nullable=False,
        default=_utcnow,
    )


async def record_audit(
    session: AsyncSession,
    *,
    actor_user_id: UUID | None,
    action: str,
    entity_type: str | None = None,
    entity_id: UUID | None = None,
    workspace_id: UUID | None = None,
    result: str = "SUCCESS",
    ip: str | None = None,
    user_agent: str = "",
    detail: dict[str, Any] | None = None,
) -> AuditLog:
    """在当前事务内暂存一条脱敏审计记录，不自行 commit。"""
    entry = AuditLog(
        request_id=get_request_id(),
        actor_user_id=actor_user_id,
        action=action,
        entity_type=entity_type,
        entity_id=entity_id,
        workspace_id=workspace_id,
        result=result,
        ip=ip,
        user_agent=user_agent[:256],
        detail=redact_dict(detail or {}),
        created_at=_utcnow(),
    )
    session.add(entry)
    await session.flush()
    return entry
