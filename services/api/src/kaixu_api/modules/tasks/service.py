"""任务应用服务：列表查询、详情读取与创建命令。

create() 只暂存实体并在同一事务内自增范围 revision，不自行 commit；
提交与幂等回执由 sync.commands.CommandExecutor 统一编排。
"""

from __future__ import annotations

from datetime import UTC, datetime
from uuid import UUID

from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.errors import AppError
from kaixu_api.core.pagination import as_utc, decode_cursor, encode_cursor, invalid_cursor
from kaixu_api.modules.sync.scopes import ScopeRevisionRepository, task_scope_key
from kaixu_api.modules.tasks import policy
from kaixu_api.modules.tasks.models import Task
from kaixu_api.modules.tasks.repository import TaskRepository
from kaixu_api.modules.tasks.schemas import (
    TaskCreateFields,
    TaskListResponse,
    TaskResponse,
    TaskStatus,
)
from kaixu_api.modules.workspaces import policy as ws_policy
from kaixu_api.modules.workspaces.service import WorkspaceService


class TaskService:
    def __init__(self, db_session: AsyncSession) -> None:
        self._db = db_session
        self._repo = TaskRepository(db_session)
        self._workspaces = WorkspaceService(db_session)
        self._scopes = ScopeRevisionRepository(db_session)

    async def find_readable(self, user_id: UUID, task_id: UUID) -> Task | None:
        task = await self._repo.get(task_id)
        if task is None or task.deleted_at is not None:
            return None
        if task.workspace_id is None:
            return task if task.created_by == user_id else None
        ws, role = await self._workspaces.find_readable(user_id, task.workspace_id)
        if not policy.can_read(task, user_id, workspace=ws, member_role=role):
            return None
        return task

    async def get(self, user_id: UUID, task_id: UUID) -> TaskResponse:
        task = await self.find_readable(user_id, task_id)
        if task is None:
            raise policy.not_found()
        return TaskResponse.from_model(task)

    async def list(
        self,
        *,
        user_id: UUID,
        workspace_id: UUID | None,
        status: TaskStatus | None,
        cursor: str | None,
        limit: int,
    ) -> TaskListResponse:
        if workspace_id is not None:
            ws, _ = await self._workspaces.find_readable(user_id, workspace_id)
            if ws is None:
                raise ws_policy.not_found()

        binding = {
            "u": str(user_id),
            "f": {
                "workspaceId": str(workspace_id) if workspace_id else None,
                "status": status,
            },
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
            workspace_id=workspace_id,
            status=status,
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
        return TaskListResponse(
            items=[TaskResponse.from_model(row) for row in page],
            next_cursor=next_cursor,
        )

    async def create(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        fields: TaskCreateFields,
    ) -> Task:
        if fields.workspace_id is not None:
            await self._workspaces.ensure_write_access(
                user_id,
                fields.workspace_id,
                ws_policy.ACTION_CREATE_TASK,
                for_update=True,
            )
        if await self._repo.get(task_id) is not None:
            raise AppError(
                status_code=409,
                code="ENTITY_ID_CONFLICT",
                title="Entity id conflict",
                detail="该实体 ID 已被其他操作使用，请生成新的 ID。",
            )

        now = datetime.now(UTC)
        task = Task(
            id=task_id,
            workspace_id=fields.workspace_id,
            created_by=user_id,
            title=fields.title,
            description=fields.description,
            status="TODO",
            priority=fields.priority,
            deadline_date=fields.deadline_date,
            deadline_at=as_utc(fields.deadline_at) if fields.deadline_at is not None else None,
            version=1,
            last_modified_by=user_id,
            created_at=now,
            updated_at=now,
        )
        await self._repo.add(task)
        await self._scopes.bump(task_scope_key(task.workspace_id), user_id=user_id)
        return task
