"""日程模块（固定事件与本人工作时段）授权与时间规则策略（纯判定）。"""

from __future__ import annotations

from datetime import datetime
from uuid import UUID

from kaixu_api.core.errors import AppError
from kaixu_api.core.pagination import as_utc
from kaixu_api.modules.scheduling.models import FixedEvent, WorkSession
from kaixu_api.modules.workspaces import policy as ws_policy
from kaixu_api.modules.workspaces.models import Workspace


def event_not_found() -> AppError:
    return AppError(
        status_code=404,
        code="NOT_FOUND",
        title="Not found",
        detail="固定事件不存在或当前账号无权访问。",
    )


def session_not_found() -> AppError:
    return AppError(
        status_code=404,
        code="NOT_FOUND",
        title="Not found",
        detail="工作时段不存在或当前账号无权访问。",
    )


def entity_deleted(label: str) -> AppError:
    return AppError(
        status_code=409,
        code="ENTITY_DELETED",
        title="Entity deleted",
        detail=f"该{label}已被删除，无法继续修改。",
    )


def time_order_invalid() -> AppError:
    return AppError(
        status_code=422,
        code="TIME_ORDER_INVALID",
        title="Time order invalid",
        detail="结束时间必须晚于开始时间（半开区间 [startsAt, endsAt)）。",
    )


def ensure_time_order(starts_at: datetime, ends_at: datetime) -> None:
    if as_utc(ends_at) <= as_utc(starts_at):
        raise time_order_invalid()


def ensure_event_version(event: FixedEvent, base_version: int) -> None:
    if event.version != base_version:
        raise AppError(
            status_code=409,
            code="VERSION_CONFLICT",
            title="Version conflict",
            detail="固定事件已被其他端修改，请重新读取后再提交。",
            extra={"currentVersion": event.version},
        )


def ensure_session_version(session: WorkSession, base_version: int) -> None:
    if session.version != base_version:
        raise AppError(
            status_code=409,
            code="VERSION_CONFLICT",
            title="Version conflict",
            detail="工作时段已被其他端修改，请重新读取后再提交。",
            extra={"currentVersion": session.version},
        )


def can_read_event(
    event: FixedEvent | None,
    user_id: UUID,
    *,
    workspace: Workspace | None = None,
    member_role: str | None = None,
) -> bool:
    if event is None or event.deleted_at is not None:
        return False
    if event.workspace_id is None:
        return event.owner_user_id == user_id
    return ws_policy.can_read(workspace, user_id, member_role)
