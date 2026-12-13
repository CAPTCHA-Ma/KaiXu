"""工作区授权策略（纯判定，不写库）。

支持个人工作区所有者以及共享项目成员（OWNER / MEMBER）；
路由与服务层只依赖本文件暴露的函数，不直接比较 owner_user_id。
"""

from __future__ import annotations

from uuid import UUID

from kaixu_api.core.errors import AppError
from kaixu_api.modules.workspaces.models import Workspace

ACTION_UPDATE = "UPDATE"
ACTION_ARCHIVE = "ARCHIVE"
ACTION_RESTORE = "RESTORE"
ACTION_CREATE_TASK = "CREATE_TASK"

# 仅 OWNER 可执行的管理动作
_OWNER_ONLY_ACTIONS = frozenset({ACTION_ARCHIVE, ACTION_RESTORE})
# 需要工作区处于 ACTIVE 才能执行的动作；归档后执行返回 409 WORKSPACE_ARCHIVED
_ACTIVE_ONLY_ACTIONS = frozenset({ACTION_UPDATE, ACTION_ARCHIVE, ACTION_CREATE_TASK})


def effective_role(
    ws: Workspace | None,
    user_id: UUID,
    member_role: str | None = None,
) -> str | None:
    if ws is None:
        return None
    if ws.owner_user_id == user_id:
        return "OWNER"
    if ws.kind == "PROJECT" and ws.visibility == "SHARED" and member_role in ("OWNER", "MEMBER"):
        return member_role
    return None


def can_read(ws: Workspace | None, user_id: UUID, member_role: str | None = None) -> bool:
    return effective_role(ws, user_id, member_role) is not None


def allowed_actions(
    ws: Workspace,
    user_id: UUID,
    member_role: str | None = None,
) -> list[str]:
    role = effective_role(ws, user_id, member_role)
    if role is None:
        return []
    if role == "OWNER":
        if ws.status == "ARCHIVED":
            return [ACTION_RESTORE]
        return sorted(_ACTIVE_ONLY_ACTIONS)
    # MEMBER：可编辑、可创建任务；归档/恢复仅 OWNER 可执行
    if ws.status == "ARCHIVED":
        return []
    return sorted({ACTION_UPDATE, ACTION_CREATE_TASK})


def not_found() -> AppError:
    return AppError(
        status_code=404,
        code="NOT_FOUND",
        title="Not found",
        detail="工作区不存在或当前账号无权访问。",
    )


def membership_revoked(scope_key: str) -> AppError:
    return AppError(
        status_code=403,
        code="MEMBERSHIP_REVOKED",
        title="Membership revoked",
        detail="当前账号已失去该工作区的访问权限。",
        extra={"scopeKey": scope_key},
    )


def ensure_readable(
    ws: Workspace | None,
    user_id: UUID,
    member_role: str | None = None,
) -> Workspace:
    """不可见与不存在统一返回 404，避免泄露他人工作区是否存在。"""
    if ws is None or not can_read(ws, user_id, member_role):
        raise not_found()
    return ws


def ensure_action_role(
    role: str | None,
    action: str,
    *,
    changes_course_relation: bool = False,
) -> None:
    """UPDATE 允许成员编辑项目，但显式改绑或解除课程和归档、恢复一样仅限 OWNER。"""
    owner_only = action in _OWNER_ONLY_ACTIONS or changes_course_relation
    if role is None or (owner_only and role != "OWNER"):
        raise AppError(
            status_code=403,
            code="FORBIDDEN",
            title="Forbidden",
            detail="当前角色无法执行该操作。",
        )


def ensure_action(
    ws: Workspace,
    user_id: UUID,
    action: str,
    member_role: str | None = None,
) -> None:
    if action in allowed_actions(ws, user_id, member_role):
        return
    ensure_action_role(effective_role(ws, user_id, member_role), action)
    if ws.status == "ARCHIVED" and action in _ACTIVE_ONLY_ACTIONS:
        raise AppError(
            status_code=409,
            code="WORKSPACE_ARCHIVED",
            title="Workspace archived",
            detail="工作区已归档，请先恢复后再操作。",
        )
    raise AppError(
        status_code=409,
        code="INVALID_STATE",
        title="Invalid state",
        detail="工作区当前状态不支持该操作。",
    )


def ensure_version(ws: Workspace, base_version: int) -> None:
    if ws.version != base_version:
        raise AppError(
            status_code=409,
            code="VERSION_CONFLICT",
            title="Version conflict",
            detail="工作区已被其他端修改，请重新读取后再提交。",
            extra={"currentVersion": ws.version},
        )
