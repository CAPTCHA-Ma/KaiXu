"""在线操作回执与业务变更使用同一事务。"""

import hashlib
import json
from datetime import UTC, datetime
from typing import Annotated
from uuid import UUID

from fastapi import Depends, Header
from fastapi.encoders import jsonable_encoder
from sqlalchemy import JSON, DateTime, ForeignKey, Uuid
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.dialects.sqlite import insert as sqlite_insert
from sqlalchemy.ext.asyncio import AsyncSession
from sqlalchemy.orm import Mapped, mapped_column

from kaixu_api.core.database import Base, get_db_session
from kaixu_api.core.errors import AppError
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor

Actor = Annotated[ActorContext, Depends(get_current_actor)]
Database = Annotated[AsyncSession, Depends(get_db_session)]
OperationKey = Annotated[UUID, Header(alias="Idempotency-Key")]


def conflict(code: str, detail: str) -> AppError:
    return AppError(status_code=409, code=code, title="Conflict", detail=detail)


def missing() -> AppError:
    return AppError(
        status_code=404, code="NOT_FOUND", title="Not found", detail="记录不存在或无权访问。"
    )


class OnlineReceipt(Base):
    __tablename__ = "online_receipt"
    user_id: Mapped[UUID] = mapped_column(
        Uuid(), ForeignKey("app_user.id", ondelete="CASCADE"), primary_key=True
    )
    key: Mapped[UUID] = mapped_column(Uuid(), primary_key=True)
    digest: Mapped[str]
    result: Mapped[dict | None] = mapped_column(JSON)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))


async def reserve(
    db: AsyncSession, user: UUID, key: UUID, action: str, body: object
) -> OnlineReceipt:
    payload = json.dumps([action, jsonable_encoder(body)], sort_keys=True, separators=(",", ":"))
    digest = hashlib.sha256(payload.encode()).hexdigest()
    insert = sqlite_insert if db.get_bind().dialect.name == "sqlite" else pg_insert
    await db.execute(
        insert(OnlineReceipt)
        .values(user_id=user, key=key, digest=digest, created_at=datetime.now(UTC))
        .on_conflict_do_nothing()
    )
    receipt = await db.get_one(OnlineReceipt, (user, key))
    if receipt.digest != digest:
        raise conflict("OPERATION_ID_REUSED", "幂等键已用于其他请求。")
    return receipt


async def finish(db: AsyncSession, receipt: OnlineReceipt, result: dict) -> dict:
    receipt.result = jsonable_encoder(result)
    await db.commit()
    return receipt.result
