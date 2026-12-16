"""资料与任务引用应用服务。

create / update / delete / link_task / unlink_task 在当前事务内暂存变更并递增范围 revision；
REST 写接口与 /sync/push 通过 CommandExecutor 共用同一套事务与幂等回执保证。
"""

from __future__ import annotations

from datetime import UTC, datetime
from uuid import UUID

from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.audit import record_audit
from kaixu_api.core.errors import AppError
from kaixu_api.core.pagination import as_utc, decode_cursor, encode_cursor, invalid_cursor
from kaixu_api.modules.resources import policy
from kaixu_api.modules.resources.models import Resource, ResourceTaskLink
from kaixu_api.modules.resources.repository import ResourceRepository
from kaixu_api.modules.resources.schemas import (
    ResourceCreateFields,
    ResourceListResponse,
    ResourcePatchFields,
    ResourceResponse,
    ResourceTaskLinkResponse,
)
from kaixu_api.modules.sync.scopes import ScopeRevisionRepository, workspace_scope_key
from kaixu_api.modules.tasks import policy as task_policy
from kaixu_api.modules.tasks.service import TaskService
from kaixu_api.modules.workspaces import policy as ws_policy
from kaixu_api.modules.workspaces.repository import WorkspaceRepository
from kaixu_api.modules.workspaces.service import WorkspaceService


def _validation_error(field: str, message: str) -> AppError:
    return AppError(
        status_code=400,
        code="VALIDATION_FAILED",
        title="Validation failed",
        detail="请求参数校验未通过，请检查字段格式。",
        extra={"errors": [{"field": field, "message": message}]},
    )


class ResourceService:
    def __init__(self, db_session: AsyncSession) -> None:
        self._db = db_session
        self._repo = ResourceRepository(db_session)
        self._ws_repo = WorkspaceRepository(db_session)
        self._workspaces = WorkspaceService(db_session)
        self._tasks = TaskService(db_session)
        self._scopes = ScopeRevisionRepository(db_session)

    # ------------------------------------------------------------------ 投影与读取

    async def project_many(self, items: list[Resource]) -> list[ResourceResponse]:
        if not items:
            return []
        links_map = await self._repo.get_linked_task_ids_map({r.id for r in items})
        return [
            ResourceResponse.from_model(row, linked_task_ids=links_map.get(row.id, []))
            for row in items
        ]

    async def project(self, resource: Resource) -> ResourceResponse:
        return (await self.project_many([resource]))[0]

    async def get(self, user_id: UUID, resource_id: UUID) -> ResourceResponse:
        resource = await self._repo.get(resource_id)
        if resource is None or resource.deleted_at is not None:
            raise policy.not_found()
        ws, _ = await self._workspaces.find_readable(user_id, resource.workspace_id)
        if ws is None:
            if await self._ws_repo.has_revoked_membership(resource.workspace_id, user_id):
                raise ws_policy.membership_revoked(workspace_scope_key(resource.workspace_id))
            raise policy.not_found()
        return await self.project(resource)

    async def list_by_workspace(
        self,
        *,
        user_id: UUID,
        workspace_id: UUID,
        q: str | None,
        cursor: str | None,
        limit: int,
    ) -> ResourceListResponse:
        ws, _ = await self._workspaces.find_readable(user_id, workspace_id)
        if ws is None:
            if await self._ws_repo.has_revoked_membership(workspace_id, user_id):
                raise ws_policy.membership_revoked(workspace_scope_key(workspace_id))
            raise ws_policy.not_found()

        binding = {
            "u": str(user_id),
            "f": {"workspaceId": str(workspace_id), "q": q},
        }
        after: tuple[datetime, UUID] | None = None
        if cursor:
            data = decode_cursor(cursor, expected=binding)
            try:
                after = (as_utc(datetime.fromisoformat(data["t"])), UUID(data["i"]))
            except (KeyError, TypeError, ValueError) as exc:
                raise invalid_cursor() from exc

        rows = await self._repo.list_by_workspace(
            workspace_id=workspace_id,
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
        return ResourceListResponse(
            items=await self.project_many(page),
            next_cursor=next_cursor,
        )

    # ------------------------------------------------------------------ 命令（事务内暂存）

    async def _load_for_write(
        self,
        *,
        user_id: UUID,
        resource_id: UUID,
        base_version: int | None,
    ) -> Resource:
        probe = await self._repo.get(resource_id)
        if probe is None:
            raise policy.not_found()
        await self._workspaces.ensure_write_access(
            user_id,
            probe.workspace_id,
            ws_policy.ACTION_UPDATE,
            for_update=True,
        )
        resource = await self._repo.get(resource_id, for_update=True)
        if resource is None:
            raise policy.not_found()
        if resource.deleted_at is not None:
            raise policy.entity_deleted()
        if base_version is not None:
            policy.ensure_version(resource, base_version)
        return resource

    async def create(
        self,
        *,
        user_id: UUID,
        resource_id: UUID,
        fields: ResourceCreateFields,
    ) -> Resource:
        if fields.workspace_id is None:
            raise _validation_error("workspaceId", "资料必须归属到指定工作区。")
        if await self._repo.get(resource_id) is not None:
            raise AppError(
                status_code=409,
                code="ENTITY_ID_CONFLICT",
                title="Entity id conflict",
                detail="该实体 ID 已被其他操作使用，请生成新的 ID。",
            )
        await self._workspaces.ensure_write_access(
            user_id,
            fields.workspace_id,
            ws_policy.ACTION_UPDATE,
            for_update=True,
        )

        now = datetime.now(UTC)
        resource = Resource(
            id=resource_id,
            workspace_id=fields.workspace_id,
            name=fields.name,
            description=fields.description,
            kind=fields.kind,
            url=fields.url,
            text_content=fields.text_content,
            version=1,
            created_by=user_id,
            last_modified_by=user_id,
            created_at=now,
            updated_at=now,
        )
        await self._repo.add(resource)
        await self._scopes.bump(workspace_scope_key(resource.workspace_id), user_id=user_id)
        return resource

    async def update(
        self,
        *,
        user_id: UUID,
        resource_id: UUID,
        base_version: int,
        fields: ResourcePatchFields,
    ) -> Resource:
        resource = await self._load_for_write(
            user_id=user_id,
            resource_id=resource_id,
            base_version=base_version,
        )
        provided = fields.model_fields_set

        if "url" in provided and resource.kind != "LINK":
            raise _validation_error("url", "只有 LINK 类型资料可以修改 url。")
        if "text_content" in provided and resource.kind != "TEXT":
            raise _validation_error("textContent", "只有 TEXT 类型资料可以修改 textContent。")

        if "name" in provided and fields.name is not None:
            resource.name = fields.name
        if "description" in provided:
            resource.description = fields.description
        if "url" in provided and fields.url is not None:
            resource.url = fields.url
        if "text_content" in provided and fields.text_content is not None:
            resource.text_content = fields.text_content

        resource.version += 1
        resource.last_modified_by = user_id
        resource.updated_at = datetime.now(UTC)
        await self._db.flush()
        await self._scopes.bump(workspace_scope_key(resource.workspace_id), user_id=user_id)
        return resource

    async def delete(
        self,
        *,
        user_id: UUID,
        resource_id: UUID,
        base_version: int | None = None,
    ) -> tuple[Resource, int]:
        """只允许软删除无有效任务引用的资料。"""
        resource = await self._load_for_write(
            user_id=user_id,
            resource_id=resource_id,
            base_version=base_version,
        )
        now = datetime.now(UTC)
        if await self._repo.has_live_links(resource.id):
            links = await self._repo.get_linked_task_ids_map({resource.id})
            raise AppError(
                status_code=409,
                code="RESOURCE_IN_USE",
                title="Resource in use",
                detail="资料仍被任务引用，请先解除关联。",
                extra={"linkedTaskIds": [str(tid) for tid in links.get(resource.id, [])]},
            )
        # 清理旧库已软删除任务留下的失效引用。
        await self._repo.delete_all_links_for_resource(resource.id)
        resource.deleted_at = now
        resource.version += 1
        resource.last_modified_by = user_id
        resource.updated_at = now
        await self._db.flush()
        await self._scopes.bump(workspace_scope_key(resource.workspace_id), user_id=user_id)
        await record_audit(
            self._db,
            actor_user_id=user_id,
            action="RESOURCE_DELETE",
            entity_type="RESOURCE",
            entity_id=resource.id,
            workspace_id=resource.workspace_id,
            detail={"unlinkedTaskCount": 0},
        )
        return resource, 0

    # ------------------------------------------------------------------ 任务关联

    async def link_task_in_tx(
        self,
        *,
        user_id: UUID,
        resource_id: UUID,
        task_id: UUID,
    ) -> tuple[Resource, ResourceTaskLink, bool]:
        """同事务校验同工作区后创建任务引用，返回 (resource, link, created)。"""
        resource = await self._load_for_write(
            user_id=user_id,
            resource_id=resource_id,
            base_version=None,
        )
        task = await self._tasks.find_readable(user_id, task_id)
        if task is None:
            raise task_policy.not_found()
        if task.workspace_id is None or task.workspace_id != resource.workspace_id:
            raise _validation_error(
                "taskId",
                "资料与任务必须属于同一个工作区，独立任务不能关联资料。",
            )

        existing = await self._repo.get_link(resource.id, task.id)
        if existing is not None:
            return resource, existing, False

        link = ResourceTaskLink(
            task_id=task.id,
            resource_id=resource.id,
            created_at=datetime.now(UTC),
        )
        await self._repo.add_link(link)
        await self._scopes.bump(workspace_scope_key(resource.workspace_id), user_id=user_id)
        return resource, link, True

    async def link_task(
        self,
        *,
        user_id: UUID,
        resource_id: UUID,
        task_id: UUID,
    ) -> tuple[ResourceTaskLinkResponse, bool]:
        _, link, created = await self.link_task_in_tx(
            user_id=user_id,
            resource_id=resource_id,
            task_id=task_id,
        )
        await self._db.commit()
        return ResourceTaskLinkResponse.from_model(link), created

    async def unlink_task_in_tx(
        self,
        *,
        user_id: UUID,
        resource_id: UUID,
        task_id: UUID,
    ) -> Resource:
        resource = await self._load_for_write(
            user_id=user_id,
            resource_id=resource_id,
            base_version=None,
        )
        task = await self._tasks.find_readable(user_id, task_id)
        if task is None or task.workspace_id != resource.workspace_id:
            raise policy.link_not_found()
        removed = await self._repo.delete_link(resource.id, task_id)
        if not removed:
            raise policy.link_not_found()
        await self._scopes.bump(workspace_scope_key(resource.workspace_id), user_id=user_id)
        return resource

    async def unlink_task(
        self,
        *,
        user_id: UUID,
        resource_id: UUID,
        task_id: UUID,
    ) -> None:
        await self.unlink_task_in_tx(
            user_id=user_id,
            resource_id=resource_id,
            task_id=task_id,
        )
        await self._db.commit()
