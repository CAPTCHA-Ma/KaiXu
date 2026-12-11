"""项目协作授权与业务规则策略（纯判定，不写库）。"""

from __future__ import annotations

from datetime import datetime
from uuid import UUID

from kaixu_api.core.errors import AppError
from kaixu_api.core.pagination import as_utc
from kaixu_api.modules.collaboration.models import ProjectInvitation
from kaixu_api.modules.workspaces import policy as ws_policy
from kaixu_api.modules.workspaces.models import Workspace


def ensure_project(ws: Workspace) -> None:
    if ws.kind != "PROJECT":
        raise AppError(
            status_code=400,
            code="VALIDATION_FAILED",
            title="Validation failed",
            detail="课程工作区仅限个人使用，不支持共享与成员协作。",
            extra={
                "errors": [
                    {"field": "workspaceId", "message": "只能对项目工作区执行协作操作。"}
                ]
            },
        )


def ensure_active(ws: Workspace) -> None:
    if ws.status == "ARCHIVED":
        raise AppError(
            status_code=409,
            code="WORKSPACE_ARCHIVED",
            title="Workspace archived",
            detail="工作区已归档，请先恢复后再执行协作操作。",
        )


def ensure_shared(ws: Workspace) -> None:
    if ws.visibility != "SHARED":
        raise AppError(
            status_code=409,
            code="SHARING_NOT_CONFIRMED",
            title="Sharing not confirmed",
            detail="请先确认项目共享范围，再邀请成员或发起所有权交接。",
        )


def ensure_owner(ws: Workspace, user_id: UUID, member_role: str | None = None) -> None:
    if ws_policy.effective_role(ws, user_id, member_role) != "OWNER":
        raise AppError(
            status_code=403,
            code="FORBIDDEN",
            title="Forbidden",
            detail="只有项目所有者可以执行该操作。",
        )


def derive_invitation_status(invitation: ProjectInvitation, *, now: datetime) -> str:
    if invitation.accepted_at is not None:
        return "ACCEPTED"
    if invitation.revoked_at is not None:
        return "REVOKED"
    if as_utc(invitation.expires_at) <= as_utc(now):
        return "EXPIRED"
    return "PENDING"


def already_shared() -> AppError:
    return AppError(
        status_code=409,
        code="ALREADY_SHARED",
        title="Already shared",
        detail="该项目工作区已确认共享。",
    )


def invitation_not_found() -> AppError:
    return AppError(
        status_code=404,
        code="NOT_FOUND",
        title="Not found",
        detail="邀请不存在或已失效。",
    )


def invitation_used() -> AppError:
    return AppError(
        status_code=409,
        code="INVITATION_USED",
        title="Invitation used",
        detail="该邀请已被使用，请联系所有者重新生成邀请。",
    )


def invitation_revoked() -> AppError:
    return AppError(
        status_code=409,
        code="INVITATION_REVOKED",
        title="Invitation revoked",
        detail="该邀请已被所有者撤销。",
    )


def invitation_expired() -> AppError:
    return AppError(
        status_code=409,
        code="INVITATION_EXPIRED",
        title="Invitation expired",
        detail="该邀请已过期，请联系所有者重新生成邀请。",
    )


def member_not_found() -> AppError:
    return AppError(
        status_code=404,
        code="NOT_FOUND",
        title="Not found",
        detail="目标成员不在当前活跃成员列表中。",
    )


def cannot_remove_owner() -> AppError:
    return AppError(
        status_code=409,
        code="CANNOT_REMOVE_OWNER",
        title="Cannot remove owner",
        detail="不能移除项目所有者，请先完成所有权交接。",
    )


def owner_must_transfer_before_leave() -> AppError:
    return AppError(
        status_code=409,
        code="OWNER_MUST_TRANSFER_BEFORE_LEAVE",
        title="Owner must transfer before leave",
        detail="项目所有者退出前必须先将所有权交接给其他活跃成员。",
    )


def transfer_not_found() -> AppError:
    return AppError(
        status_code=404,
        code="NOT_FOUND",
        title="Not found",
        detail="所有权交接记录不存在或当前账号无权查看。",
    )


def transfer_forbidden() -> AppError:
    return AppError(
        status_code=403,
        code="FORBIDDEN",
        title="Forbidden",
        detail="当前账号无权对该所有权交接执行此操作。",
    )


def transfer_already_pending() -> AppError:
    return AppError(
        status_code=409,
        code="TRANSFER_ALREADY_PENDING",
        title="Transfer already pending",
        detail="该项目已存在待处理的所有权交接，请先完成或取消当前交接。",
    )


def transfer_not_pending() -> AppError:
    return AppError(
        status_code=409,
        code="TRANSFER_NOT_PENDING",
        title="Transfer not pending",
        detail="该所有权交接已结束，无法重复操作。",
    )


def target_not_active_member() -> AppError:
    return AppError(
        status_code=409,
        code="TARGET_NOT_ACTIVE_MEMBER",
        title="Target not active member",
        detail="目标用户必须是该项目的活跃成员才能接任所有者。",
    )


def workspace_name_conflict_on_transfer() -> AppError:
    return AppError(
        status_code=409,
        code="WORKSPACE_NAME_CONFLICT",
        title="Workspace name conflict",
        detail="接任者名下已存在同名项目，请先修改项目名称后再完成所有权交接。",
    )
