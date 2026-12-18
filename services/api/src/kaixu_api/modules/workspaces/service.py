"""工作区应用服务：读取投影、目录分页，以及创建/更新/归档/恢复命令。

命令方法只暂存修改并在同一事务内自增范围 revision，不自行 commit；
提交、幂等回执与失败回滚统一由 sync.commands.CommandExecutor 处理，
这样 REST 与 /sync/push 两个入口执行的是同一段业务逻辑。
"""

from __future__ import annotations

from datetime import UTC, datetime
from typing import Any
from uuid import UUID

from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.errors import AppError
from kaixu_api.core.pagination import as_utc, decode_cursor, encode_cursor, invalid_cursor
from kaixu_api.modules.sync.scopes import ScopeRevisionRepository, workspace_scope_key
from kaixu_api.modules.workspaces import policy
from kaixu_api.modules.workspaces.models import Workspace
from kaixu_api.modules.workspaces.repository import WorkspaceRepository
from kaixu_api.modules.workspaces.schemas import (
    CourseRelation,
    CourseRelationAccessible,
    CourseRelationNone,
    CourseRelationPrivate,
    CourseRelationSet,
    WorkspaceCreateFields,
    WorkspaceKind,
    WorkspaceListResponse,
    WorkspacePatchFields,
    WorkspaceResponse,
    WorkspaceStatus,
)


def validation_error(field: str, message: str) -> AppError:
    return AppError(
        status_code=400,
        code="VALIDATION_FAILED",
        title="Validation failed",
        detail="请求参数校验未通过，请检查字段格式。",
        extra={"errors": [{"field": field, "message": message}]},
    )


def entity_id_conflict() -> AppError:
    return AppError(
        status_code=409,
        code="ENTITY_ID_CONFLICT",
        title="Entity id conflict",
        detail="该实体 ID 已被其他操作使用，请生成新的 ID。",
    )


def merge_details(
    kind: str, current: dict[str, str] | None, patch: dict[str, str | None] | None
) -> dict[str, str] | None:
    import re
    from datetime import date

    allowed = (
        {"code", "teacher", "credits", "term", "classroom", "assessment"}
        if kind == "COURSE"
        else {"lead", "phase", "deliverable", "start", "deadline"}
    )
    result = dict(current or {})
    for key, raw in (patch or {}).items():
        field = f"details.{key}"
        if key not in allowed:
            raise validation_error("details", "档案字段与工作区类型不符。")
        if raw is None:
            result.pop(key, None)
            continue
        value = raw.strip()
        limit = 240 if key == "deliverable" else 100
        if not value or len(value.encode("utf-16-le")) > 2 * limit:
            raise validation_error(field, f"请输入 1 到 {limit} 个字符，清空请传 null。")
        if key == "credits" and not re.fullmatch(r"[0-9]+(?:[.][0-9]{1,2})?", value):
            raise validation_error(field, "学分请填写非负数字，最多保留两位小数。")
        if key == "assessment" and value not in {"EXAM", "COURSEWORK", "OTHER"}:
            raise validation_error(field, "请选择有效的考核方式。")
        if key == "phase" and value not in {"PLANNING", "DEVELOPING", "REVIEW", "DELIVERED"}:
            raise validation_error(field, "请选择有效的项目阶段。")
        if key in {"start", "deadline"}:
            try:
                if date.fromisoformat(value).isoformat() != value:
                    raise ValueError
            except ValueError as exc:
                raise validation_error(field, "请输入有效日期 YYYY-MM-DD。") from exc
        result[key] = value
    if "start" in result and "deadline" in result and result["start"] > result["deadline"]:
        raise validation_error("details.deadline", "目标日期不能早于开始日期。")
    return result or None


class WorkspaceService:
    def __init__(self, db_session: AsyncSession) -> None:
        self._db = db_session
        self._repo = WorkspaceRepository(db_session)
        self._scopes = ScopeRevisionRepository(db_session)

    # ------------------------------------------------------------------ 投影

    def _course_relation(
        self,
        course: Workspace | None,
        user_id: UUID,
    ) -> CourseRelation:
        if course is None:
            return CourseRelationNone()
        # 课程永远为个人私有，仅课程所有者可读；他人（含共享项目成员）只见“私人课程”标签
        if not policy.can_read(course, user_id):
            return CourseRelationPrivate()
        return CourseRelationAccessible(
            course_id=course.id,
            name=course.name,
            status=course.status,  # type: ignore[arg-type]
        )

    async def project_many(self, items: list[Workspace], user_id: UUID) -> list[WorkspaceResponse]:
        if not items:
            return []
        ws_ids = {ws.id for ws in items}
        course_ids = {ws.linked_course_id for ws in items if ws.linked_course_id is not None}
        roles = await self._repo.get_active_member_roles(ws_ids, user_id)
        courses = await self._repo.get_many(course_ids)
        return [
            WorkspaceResponse.from_model(
                ws,
                course_relation=self._course_relation(
                    courses.get(ws.linked_course_id) if ws.linked_course_id else None,
                    user_id,
                ),
                allowed_actions=policy.allowed_actions(ws, user_id, roles.get(ws.id)),
            )
            for ws in items
        ]

    async def project(self, ws: Workspace, user_id: UUID) -> WorkspaceResponse:
        return (await self.project_many([ws], user_id))[0]

    async def project_confirmed(
        self,
        user_id: UUID,
        workspace_id: UUID,
        record: dict[str, Any],
        linked_course_id: UUID | None,
    ) -> WorkspaceResponse:
        ws, role = await self.find_readable(user_id, workspace_id)
        if ws is None:
            if await self._repo.has_revoked_membership(workspace_id, user_id):
                raise policy.membership_revoked(workspace_scope_key(workspace_id))
            raise policy.not_found()
        course = await self._repo.get(linked_course_id) if linked_course_id else None
        return WorkspaceResponse.model_validate(
            {
                **record,
                "allowed_actions": policy.allowed_actions(ws, user_id, role),
                "course_relation": self._course_relation(course, user_id),
            }
        )

    # ------------------------------------------------------------------ 读取

    async def find_readable(
        self,
        user_id: UUID,
        workspace_id: UUID,
        *,
        for_update: bool = False,
    ) -> tuple[Workspace | None, str | None]:
        ws = await self._repo.get(workspace_id, for_update=for_update)
        if ws is None:
            return None, None
        role = await self._repo.get_active_member_role(workspace_id, user_id)
        if not policy.can_read(ws, user_id, role):
            return None, None
        return ws, role

    async def ensure_write_access(
        self,
        user_id: UUID,
        workspace_id: UUID,
        action: str,
        *,
        for_update: bool = False,
    ) -> tuple[Workspace, str | None]:
        """校验目标工作区的写权限：失权成员返回 403 MEMBERSHIP_REVOKED，未知返回 404。"""
        ws = await self._repo.get(workspace_id, for_update=for_update)
        role = await self._repo.get_active_member_role(workspace_id, user_id)
        if ws is None or not policy.can_read(ws, user_id, role):
            if await self._repo.has_revoked_membership(workspace_id, user_id):
                raise policy.membership_revoked(workspace_scope_key(workspace_id))
            raise policy.not_found()
        policy.ensure_action(ws, user_id, action, role)
        return ws, role

    async def get(self, user_id: UUID, workspace_id: UUID) -> WorkspaceResponse:
        ws, _ = await self.find_readable(user_id, workspace_id)
        if ws is None:
            raise policy.not_found()
        return await self.project(ws, user_id)

    async def list(
        self,
        *,
        user_id: UUID,
        kind: WorkspaceKind | None,
        status: WorkspaceStatus | None,
        q: str | None,
        cursor: str | None,
        limit: int,
    ) -> WorkspaceListResponse:
        effective_status = status or "ACTIVE"  # 省略 status 时只返回 ACTIVE
        binding = {
            "u": str(user_id),
            "f": {"kind": kind, "status": effective_status, "q": q},
        }
        after: tuple[datetime, UUID] | None = None
        if cursor:
            data = decode_cursor(cursor, expected=binding)
            try:
                after = (as_utc(datetime.fromisoformat(data["t"])), UUID(data["i"]))
            except (KeyError, TypeError, ValueError) as exc:
                raise invalid_cursor() from exc

        rows = await self._repo.list_readable(
            user_id=user_id,
            kind=kind,
            status=effective_status,
            q=q,
            after=after,
            limit=limit + 1,
        )
        has_more = len(rows) > limit
        page = rows[:limit]
        next_cursor = None
        if has_more:
            last = page[-1]
            next_cursor = encode_cursor(
                {**binding, "t": as_utc(last.updated_at).isoformat(), "i": str(last.id)}
            )
        return WorkspaceListResponse(
            items=await self.project_many(page, user_id),
            next_cursor=next_cursor,
        )

    # ------------------------------------------------------------------ 命令

    async def _ensure_course_linkable(self, user_id: UUID, course_id: UUID, field: str) -> None:
        course = policy.ensure_readable(await self._repo.get(course_id), user_id)
        if course.kind != "COURSE":
            raise validation_error(field, "只能关联课程类型的工作区。")
        # 获取行锁后以最新状态校验，防止课程在初次读取后被归档。
        course = policy.ensure_readable(await self._repo.get(course_id, for_update=True), user_id)
        if course.status == "ARCHIVED":
            raise validation_error(field, "不能关联已归档的课程。")

    async def _bump_linked_projects(self, course: Workspace, user_id: UUID) -> None:
        """课程名称或状态变化会改变关联项目的 courseRelation 投影，需同步提升其范围版本。"""
        if course.kind != "COURSE":
            return
        for project_id in await self._repo.list_linked_project_ids(course.id):
            await self._scopes.bump(workspace_scope_key(project_id), user_id=user_id)

    async def create(
        self,
        *,
        user_id: UUID,
        workspace_id: UUID,
        fields: WorkspaceCreateFields,
    ) -> Workspace:
        if await self._repo.get(workspace_id) is not None:
            raise entity_id_conflict()
        if await self._repo.name_taken(owner_user_id=user_id, kind=fields.kind, name=fields.name):
            raise AppError(
                status_code=409,
                code="WORKSPACE_NAME_CONFLICT",
                title="Workspace name conflict",
                detail="同类型下已存在同名工作区（含已归档），请更换名称。",
            )
        if fields.linked_course_id is not None:
            await self._ensure_course_linkable(user_id, fields.linked_course_id, "linkedCourseId")

        now = datetime.now(UTC)
        ws = Workspace(
            id=workspace_id,
            owner_user_id=user_id,
            kind=fields.kind,
            visibility="PERSONAL",
            name=fields.name,
            description=fields.description,
            details=merge_details(fields.kind, None, fields.details),
            linked_course_id=fields.linked_course_id,
            status="ACTIVE",
            version=1,
            created_at=now,
            updated_at=now,
        )
        await self._repo.add(ws)
        await self._scopes.bump(workspace_scope_key(ws.id), user_id=user_id)
        return ws

    async def _load_for_write(
        self,
        user_id: UUID,
        workspace_id: UUID,
        base_version: int,
        action: str,
        *,
        changes_course_relation: bool = False,
    ) -> Workspace:
        ws = await self._repo.get(workspace_id, for_update=True)
        role = await self._repo.get_active_member_role(workspace_id, user_id)
        effective_role = policy.effective_role(ws, user_id, role)
        if ws is None or effective_role is None:
            if await self._repo.has_revoked_membership(workspace_id, user_id):
                raise policy.membership_revoked(workspace_scope_key(workspace_id))
            raise policy.not_found()
        # 先核验角色，再按原顺序校验版本与工作区状态，避免越权请求探测目标课程。
        policy.ensure_action_role(
            effective_role, action, changes_course_relation=changes_course_relation
        )
        policy.ensure_version(ws, base_version)
        policy.ensure_action(ws, user_id, action, role)
        return ws

    async def update(
        self,
        *,
        user_id: UUID,
        workspace_id: UUID,
        base_version: int,
        fields: WorkspacePatchFields,
    ) -> Workspace:
        relation = fields.course_relation
        changes_course_relation = relation is not None and relation.action != "KEEP"
        ws = await self._load_for_write(
            user_id,
            workspace_id,
            base_version,
            policy.ACTION_UPDATE,
            changes_course_relation=changes_course_relation,
        )
        provided = fields.model_fields_set
        name_changed = False

        if "name" in provided and fields.name is not None and fields.name != ws.name:
            if await self._repo.name_taken(
                owner_user_id=ws.owner_user_id, kind=ws.kind, name=fields.name, exclude_id=ws.id
            ):
                raise AppError(
                    status_code=409,
                    code="WORKSPACE_NAME_CONFLICT",
                    title="Workspace name conflict",
                    detail="同类型下已存在同名工作区（含已归档），请更换名称。",
                )
            ws.name = fields.name
            name_changed = True

        if "description" in provided:
            ws.description = fields.description
        if "details" in provided:
            ws.details = merge_details(ws.kind, ws.details, fields.details)

        if changes_course_relation:
            if ws.kind != "PROJECT":
                raise validation_error("courseRelation", "只有项目工作区可以关联课程。")
            if isinstance(relation, CourseRelationSet):
                await self._ensure_course_linkable(
                    user_id, relation.course_id, "courseRelation.courseId"
                )
                ws.linked_course_id = relation.course_id
            else:  # CLEAR
                ws.linked_course_id = None

        ws.version += 1
        ws.updated_at = datetime.now(UTC)
        await self._db.flush()
        await self._scopes.bump(workspace_scope_key(ws.id), user_id=user_id)
        if name_changed:
            await self._bump_linked_projects(ws, user_id)
        return ws

    async def _set_status(
        self,
        *,
        user_id: UUID,
        workspace_id: UUID,
        base_version: int,
        archive: bool,
    ) -> Workspace:
        action = policy.ACTION_ARCHIVE if archive else policy.ACTION_RESTORE
        ws = await self._load_for_write(user_id, workspace_id, base_version, action)
        now = datetime.now(UTC)
        ws.status = "ARCHIVED" if archive else "ACTIVE"
        ws.archived_at = now if archive else None
        ws.version += 1
        ws.updated_at = now
        await self._db.flush()
        await self._scopes.bump(workspace_scope_key(ws.id), user_id=user_id)
        await self._bump_linked_projects(ws, user_id)
        return ws

    async def archive(self, *, user_id: UUID, workspace_id: UUID, base_version: int) -> Workspace:
        return await self._set_status(
            user_id=user_id, workspace_id=workspace_id, base_version=base_version, archive=True
        )

    async def restore(self, *, user_id: UUID, workspace_id: UUID, base_version: int) -> Workspace:
        return await self._set_status(
            user_id=user_id, workspace_id=workspace_id, base_version=base_version, archive=False
        )
