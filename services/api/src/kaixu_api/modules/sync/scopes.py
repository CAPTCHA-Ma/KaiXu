"""授权范围键与范围版本（revision）读写。

对外 ScopeKey：`me` 或 `workspace:{小写 UUID}`；
存储键：本人范围需要区分账号，所以落库为 `me:{user_uuid}`。
业务服务在同一事务内调用 bump()，保证"业务写入 + 范围版本"一起提交或一起回滚。
"""

from __future__ import annotations

import re
from datetime import UTC, datetime
from uuid import UUID

from sqlalchemy import select
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.dialects.sqlite import insert as sqlite_insert
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.modules.sync.models import SyncScope

ME_SCOPE = "me"
WORKSPACE_SCOPE_RE = re.compile(
    r"^workspace:([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$"
)
SCOPE_KEY_PATTERN = (
    r"^(me|workspace:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})$"
)
WORKSPACE_SCOPE_KEY_PATTERN = (
    r"^workspace:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"
)


def workspace_scope_key(workspace_id: UUID) -> str:
    return f"workspace:{workspace_id}"


def parse_workspace_scope(scope_key: str) -> UUID | None:
    match = WORKSPACE_SCOPE_RE.match(scope_key)
    return UUID(match.group(1)) if match else None


def storage_key(scope_key: str, *, user_id: UUID) -> str:
    return f"me:{user_id}" if scope_key == ME_SCOPE else scope_key


def task_scope_key(workspace_id: UUID | None) -> str:
    """任务归属范围：无工作区的本人任务属于 me，否则属于所在工作区。"""
    return ME_SCOPE if workspace_id is None else workspace_scope_key(workspace_id)


class ScopeRevisionRepository:
    def __init__(self, session: AsyncSession) -> None:
        self._session = session

    async def get(self, scope_key: str, *, user_id: UUID, for_update: bool = False) -> int:
        """尚未发生过写入的范围 revision 为 0。"""
        stmt = select(SyncScope.revision).where(
            SyncScope.scope_key == storage_key(scope_key, user_id=user_id)
        )
        result = await self._session.execute(stmt.with_for_update() if for_update else stmt)
        return result.scalar_one_or_none() or 0

    async def get_many(self, scope_keys: list[str], *, user_id: UUID) -> dict[str, int]:
        mapping = {storage_key(key, user_id=user_id): key for key in scope_keys}
        if not mapping:
            return {}
        result = await self._session.execute(
            select(SyncScope.scope_key, SyncScope.revision).where(
                SyncScope.scope_key.in_(list(mapping))
            )
        )
        found = {mapping[row.scope_key]: row.revision for row in result}
        return {key: found.get(key, 0) for key in scope_keys}

    async def bump(self, scope_key: str, *, user_id: UUID) -> None:
        """首次写入创建 revision=1，并发写入由数据库原子自增。"""
        key = storage_key(scope_key, user_id=user_id)
        now = datetime.now(UTC)
        insert = sqlite_insert if self._session.get_bind().dialect.name == "sqlite" else pg_insert
        stmt = insert(SyncScope).values(scope_key=key, revision=1, updated_at=now)
        await self._session.execute(
            stmt.on_conflict_do_update(
                index_elements=[SyncScope.scope_key],
                set_={"revision": SyncScope.revision + 1, "updated_at": now},
            )
        )
