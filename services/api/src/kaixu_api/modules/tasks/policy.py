"""任务授权策略（纯判定，不写库）。"""

from __future__ import annotations

from uuid import UUID

from kaixu_api.core.errors import AppError
from kaixu_api.modules.tasks.models import Task
from kaixu_api.modules.workspaces import policy as ws_policy
from kaixu_api.modules.workspaces.models import Workspace


def not_found() -> AppError:
    return AppError(
        status_code=404,
        code="NOT_FOUND",
        title="Not found",
        detail="任务不存在或当前账号无权访问。",
    )


def can_read(
    task: Task | None,
    user_id: UUID,
    *,
    workspace: Workspace | None = None,
    member_role: str | None = None,
) -> bool:
    if task is None or task.deleted_at is not None:
        return False
    if task.workspace_id is None:
        return task.created_by == user_id
    return ws_policy.can_read(workspace, user_id, member_role)
