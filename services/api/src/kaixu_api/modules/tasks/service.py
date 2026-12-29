"""任务、本人私有状态与阶段应用服务。

create / update / delete / complete / reopen 只在当前事务内暂存变更并递增范围 revision，
由 sync.commands.CommandExecutor 统一提交与落幂等回执（REST 与 /sync/push 共用）。
"""

from __future__ import annotations

from datetime import UTC, datetime
from typing import Any
from uuid import UUID

from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.errors import AppError
from kaixu_api.core.ids import generate_uuid7
from kaixu_api.core.pagination import (
    as_utc,
    decode_cursor,
    encode_cursor,
    invalid_cursor,
    to_shanghai,
)
from kaixu_api.modules.resources.repository import ResourceRepository
from kaixu_api.modules.sync.scopes import (
    ME_SCOPE,
    ScopeRevisionRepository,
    task_scope_key,
    workspace_scope_key,
)
from kaixu_api.modules.tasks import policy
from kaixu_api.modules.tasks.models import Task, TaskUserState
from kaixu_api.modules.tasks.repository import TaskRepository
from kaixu_api.modules.tasks.schemas import (
    CompleteSessionPolicy,
    TaskCompleteSessionsSummary,
    TaskCreateFields,
    TaskListResponse,
    TaskMyStateResponse,
    TaskMyStateUpsertRequest,
    TaskPatchFields,
    TaskResponse,
    TaskStageCreateRequest,
    TaskStageDependenciesRequest,
    TaskStageEdit,
    TaskStageItem,
    TaskStageListResponse,
    TaskStageMutationResponse,
    TaskStagesReorderRequest,
    TaskStageUpdateRequest,
    TaskStatus,
)
from kaixu_api.modules.tasks.stages import remove_deleted_dependencies, validate_stages_dag
from kaixu_api.modules.workspaces import policy as ws_policy
from kaixu_api.modules.workspaces.models import Workspace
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


class TaskService:
    def __init__(self, db_session: AsyncSession) -> None:
        self._db = db_session
        self._repo = TaskRepository(db_session)
        self._ws_repo = WorkspaceRepository(db_session)
        self._workspaces = WorkspaceService(db_session)
        self._scopes = ScopeRevisionRepository(db_session)

    # ------------------------------------------------------------------ 内部权限与校验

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

    async def _load_for_write(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        base_version: int | None,
    ) -> tuple[Task, Workspace | None]:
        """按固定加锁顺序（先 workspace 后 task）读取并校验写权限与版本。"""
        probe = await self._repo.get(task_id)
        if probe is None:
            raise policy.not_found()

        ws: Workspace | None = None
        if probe.workspace_id is not None:
            ws, _ = await self._workspaces.ensure_write_access(
                user_id,
                probe.workspace_id,
                ws_policy.ACTION_UPDATE,
                for_update=True,
            )
        elif probe.created_by != user_id:
            raise policy.not_found()

        task = await self._repo.get(task_id, for_update=True)
        if task is None:
            raise policy.not_found()
        if task.deleted_at is not None:
            raise policy.entity_deleted()
        if base_version is not None:
            policy.ensure_version(task, base_version)
        return task, ws

    async def _ensure_assignee_allowed(
        self,
        *,
        actor_user_id: UUID,
        workspace: Workspace | None,
        assignee_user_id: UUID | None,
    ) -> None:
        if assignee_user_id is None:
            return
        if workspace is None:
            if assignee_user_id != actor_user_id:
                raise _validation_error("assigneeUserId", "私人任务只能指派给本人或留空。")
            return
        role = await self._ws_repo.get_active_member_role(workspace.id, assignee_user_id)
        if not ws_policy.can_read(workspace, assignee_user_id, role):
            raise _validation_error("assigneeUserId", "负责人必须是当前工作区的活跃成员。")

    # ------------------------------------------------------------------ 读取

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
        assignee_id: UUID | None = None,
        q: str | None = None,
        cursor: str | None,
        limit: int,
    ) -> TaskListResponse:
        if workspace_id is not None:
            ws, _ = await self._workspaces.find_readable(user_id, workspace_id)
            if ws is None:
                if await self._ws_repo.has_revoked_membership(workspace_id, user_id):
                    raise ws_policy.membership_revoked(workspace_scope_key(workspace_id))
                raise ws_policy.not_found()

        binding = {
            "u": str(user_id),
            "f": {
                "workspaceId": str(workspace_id) if workspace_id else None,
                "status": status,
                "assigneeId": str(assignee_id) if assignee_id else None,
                "q": q,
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
            assignee_id=assignee_id,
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
        return TaskListResponse(
            items=[TaskResponse.from_model(row) for row in page],
            next_cursor=next_cursor,
        )

    # ------------------------------------------------------------------ 命令（事务内暂存）

    async def create(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        fields: TaskCreateFields,
    ) -> Task:
        ws: Workspace | None = None
        if fields.workspace_id is not None:
            ws, _ = await self._workspaces.ensure_write_access(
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
        await self._ensure_assignee_allowed(
            actor_user_id=user_id,
            workspace=ws,
            assignee_user_id=fields.assignee_user_id,
        )

        now = datetime.now(UTC)
        task = Task(
            id=task_id,
            workspace_id=fields.workspace_id,
            created_by=user_id,
            assignee_user_id=fields.assignee_user_id,
            title=fields.title,
            description=fields.description,
            status="TODO",
            priority=fields.priority,
            deadline_date=fields.deadline_date,
            deadline_at=as_utc(fields.deadline_at) if fields.deadline_at is not None else None,
            estimated_minutes=fields.estimated_minutes,
            blocked_note=fields.blocked_note,
            stages=self._merge_stage_edits([], fields.stages),
            version=1,
            last_modified_by=user_id,
            created_at=now,
            updated_at=now,
        )
        await self._repo.add(task)
        await self._scopes.bump(task_scope_key(task.workspace_id), user_id=user_id)
        return task

    async def update(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        base_version: int,
        fields: TaskPatchFields,
    ) -> Task:
        task, ws = await self._load_for_write(
            user_id=user_id, task_id=task_id, base_version=base_version
        )
        provided = fields.model_fields_set

        if "status" in provided and fields.status is not None:
            if task.status == "COMPLETED":
                raise policy.invalid_state("已完成任务请先通过 :reopen 恢复未完成状态。")
            task.status = fields.status

        if "title" in provided and fields.title is not None:
            task.title = fields.title
        if "description" in provided:
            task.description = fields.description
        if "priority" in provided and fields.priority is not None:
            task.priority = fields.priority
        if "estimated_minutes" in provided:
            task.estimated_minutes = fields.estimated_minutes
        if "stages" in provided:
            task.stages = self._merge_stage_edits(task.stages or [], fields.stages)
        if "blocked_note" in provided:
            task.blocked_note = fields.blocked_note
        if "assignee_user_id" in provided:
            await self._ensure_assignee_allowed(
                actor_user_id=user_id,
                workspace=ws,
                assignee_user_id=fields.assignee_user_id,
            )
            task.assignee_user_id = fields.assignee_user_id

        # 截止字段互斥：写入一种截止精度时自动清空另一种
        if "deadline_date" in provided:
            task.deadline_date = fields.deadline_date
            if fields.deadline_date is not None:
                task.deadline_at = None
        if "deadline_at" in provided:
            task.deadline_at = (
                as_utc(fields.deadline_at) if fields.deadline_at is not None else None
            )
            if fields.deadline_at is not None:
                task.deadline_date = None

        task.version += 1
        task.last_modified_by = user_id
        task.updated_at = datetime.now(UTC)
        await self._db.flush()
        await self._scopes.bump(task_scope_key(task.workspace_id), user_id=user_id)
        return task

    async def complete(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        base_version: int,
        session_policy: CompleteSessionPolicy,
        reviewed_sessions: dict[UUID, int] | None = None,
    ) -> tuple[Task, TaskCompleteSessionsSummary]:
        """原子完成任务，并按策略处理操作者本人的未来工作时段（绝不改动他人时段）。"""
        task, _ = await self._load_for_write(
            user_id=user_id, task_id=task_id, base_version=base_version
        )
        if task.status == "COMPLETED":
            raise policy.invalid_state("任务已完成，无需重复完成。")

        sessions = await self._repo.list_actor_active_sessions_for_task(
            task.id, user_id, for_update=True
        )
        now = datetime.now(UTC)
        # 只比较本人当前仍未开始的计划。改期、锁定、跨过开始时间均需重新核对。
        if reviewed_sessions is not None:
            future = {s.id: s.version for s in sessions if as_utc(s.starts_at) > now}
            if future != reviewed_sessions:
                raise AppError(
                    status_code=409,
                    code="VERSION_CONFLICT",
                    title="Version conflict",
                    detail="未来时段已变化，请刷新后重新确认。",
                    extra={"currentVersion": task.version},
                )
        task.status = "COMPLETED"
        task.completed_at = now
        task.version += 1
        task.last_modified_by = user_id
        task.updated_at = now

        retained = 0
        cancelled = 0
        historical_retained = 0

        for sess in sessions:
            if as_utc(sess.starts_at) > now:
                if session_policy == "CANCEL_FUTURE":
                    sess.cancelled_at = now
                    sess.version += 1
                    sess.updated_at = now
                    cancelled += 1
                else:
                    retained += 1
            else:
                historical_retained += 1

        await self._db.flush()
        await self._scopes.bump(task_scope_key(task.workspace_id), user_id=user_id)
        if cancelled > 0:
            await self._scopes.bump(ME_SCOPE, user_id=user_id)

        summary = TaskCompleteSessionsSummary(
            retained=retained,
            cancelled=cancelled,
            historical_retained=historical_retained,
        )
        return task, summary

    async def reopen(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        base_version: int,
    ) -> Task:
        """恢复已完成任务为 TODO；不重建此前已取消的工作时段。"""
        task, _ = await self._load_for_write(
            user_id=user_id, task_id=task_id, base_version=base_version
        )
        if task.status != "COMPLETED":
            raise policy.invalid_state("只有已完成状态的任务才能重新打开。")

        task.status = "TODO"
        task.completed_at = None
        task.version += 1
        task.last_modified_by = user_id
        task.updated_at = datetime.now(UTC)
        await self._db.flush()
        await self._scopes.bump(task_scope_key(task.workspace_id), user_id=user_id)
        return task

    async def delete(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        base_version: int | None = None,
    ) -> Task:
        """软删除任务并解除其资料和工作时段关联，保留资料、其他任务引用和时段。"""
        task, _ = await self._load_for_write(
            user_id=user_id, task_id=task_id, base_version=base_version
        )
        now = datetime.now(UTC)
        affected_owners = await self._repo.detach_all_sessions_for_task(task.id, now=now)
        await ResourceRepository(self._db).delete_links_for_task(task.id)
        task.deleted_at = now
        task.version += 1
        task.last_modified_by = user_id
        task.updated_at = now
        await self._db.flush()
        await self._scopes.bump(task_scope_key(task.workspace_id), user_id=user_id)
        for owner_id in affected_owners:
            await self._scopes.bump(ME_SCOPE, user_id=owner_id)
        return task

    # ------------------------------------------------------------------ 本人私有状态（my-state）

    async def _ensure_task_readable_or_revoked(self, user_id: UUID, task_id: UUID) -> Task:
        task = await self._repo.get(task_id)
        if task is None or task.deleted_at is not None:
            raise policy.not_found()
        if task.workspace_id is None:
            if task.created_by != user_id:
                raise policy.not_found()
            return task
        ws, role = await self._workspaces.find_readable(user_id, task.workspace_id)
        if not policy.can_read(task, user_id, workspace=ws, member_role=role):
            if await self._ws_repo.has_revoked_membership(task.workspace_id, user_id):
                raise ws_policy.membership_revoked(workspace_scope_key(task.workspace_id))
            raise policy.not_found()
        return task

    async def get_my_state(self, user_id: UUID, task_id: UUID) -> TaskMyStateResponse:
        await self._ensure_task_readable_or_revoked(user_id, task_id)
        state = await self._repo.get_user_state(task_id, user_id)
        if state is None:
            return TaskMyStateResponse(
                task_id=task_id,
                remaining_minutes=None,
                version=0,
                updated_at=None,
            )
        return TaskMyStateResponse.from_model(state)

    async def upsert_my_state_in_tx(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        remaining_minutes: int | None,
        base_version: int | None = None,
    ) -> TaskUserState:
        task = await self._ensure_task_readable_or_revoked(user_id, task_id)
        workspace_id = task.workspace_id
        ws = role = None
        if workspace_id is not None:
            ws, role = await self._workspaces.find_readable(user_id, workspace_id, for_update=True)
            if ws is None:
                raise policy.not_found()
            if ws.status == "ARCHIVED":
                raise AppError(
                    status_code=409,
                    code="WORKSPACE_ARCHIVED",
                    title="Workspace archived",
                    detail="归档后不能修改个人剩余估时。",
                )
        # 与删除和完成任务采用相同锁序，也串行化个人估时的首次写入。
        task = await self._repo.get(task_id, for_update=True)
        if (
            task is None
            or task.workspace_id != workspace_id
            or not policy.can_read(task, user_id, workspace=ws, member_role=role)
        ):
            raise policy.not_found()
        if task.status == "COMPLETED":
            raise policy.invalid_state("已完成任务不能修改个人剩余估时。")

        now = datetime.now(UTC)
        state = await self._repo.get_user_state(task.id, user_id, for_update=True)
        if state is None:
            if base_version is not None and base_version != 0:
                raise AppError(
                    status_code=409,
                    code="VERSION_CONFLICT",
                    title="Version conflict",
                    detail="本人剩余估时版本不一致。",
                    extra={"currentVersion": 0},
                )
            state = TaskUserState(
                task_id=task.id,
                user_id=user_id,
                remaining_minutes=remaining_minutes,
                version=1,
                updated_at=now,
            )
            await self._repo.add_user_state(state)
        else:
            if base_version is not None and state.version != base_version:
                raise AppError(
                    status_code=409,
                    code="VERSION_CONFLICT",
                    title="Version conflict",
                    detail="本人剩余估时已被其他端修改，请重新读取后再提交。",
                    extra={"currentVersion": state.version},
                )
            state.remaining_minutes = remaining_minutes
            state.version += 1
            state.updated_at = now
            await self._db.flush()

        # 私有状态只推进本人 me 范围，绝不污染共享工作区范围
        await self._scopes.bump(ME_SCOPE, user_id=user_id)
        return state

    async def upsert_my_state(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        req: TaskMyStateUpsertRequest,
    ) -> TaskMyStateResponse:
        state = await self.upsert_my_state_in_tx(
            user_id=user_id,
            task_id=task_id,
            remaining_minutes=req.remaining_minutes,
            base_version=req.base_version,
        )
        await self._db.commit()
        return TaskMyStateResponse.from_model(state)

    # ------------------------------------------------------------------ 任务阶段（task.stages）

    @staticmethod
    def _merge_stage_edits(
        current: list[dict[str, Any]], edits: list[TaskStageEdit]
    ) -> list[dict[str, Any]]:
        # 旧客户端不传目标和依赖，只有显式提交的 null / [] 才清空。
        previous = {row["id"]: row for row in current}
        result = []
        for order, edit in enumerate(edits, 1):
            row = dict(previous.get(str(edit.id), {"goal": None, "dependsOn": []}))
            omitted = {"goal", "depends_on"} - edit.model_fields_set
            row.update(edit.model_dump(mode="json", by_alias=True, exclude=omitted))
            row["sortOrder"] = order
            if edit.status != "COMPLETED":
                row["completedAt"] = None
            elif not row.get("completedAt"):
                row["completedAt"] = datetime.now(UTC).isoformat()
            result.append(row)
        deleted_ids = previous.keys() - {str(edit.id) for edit in edits}
        remove_deleted_dependencies(result, deleted_ids)
        validate_stages_dag(result)
        return result

    def _serialize_stages(self, stages: list[dict[str, Any]]) -> list[TaskStageItem]:
        ordered = sorted(stages, key=lambda item: (int(item.get("sortOrder", 0)), str(item["id"])))
        return [TaskStageItem.from_dict(item) for item in ordered]

    async def list_stages(self, user_id: UUID, task_id: UUID) -> TaskStageListResponse:
        task = await self._ensure_task_readable_or_revoked(user_id, task_id)
        return TaskStageListResponse(
            task_id=task.id,
            task_version=task.version,
            items=self._serialize_stages(list(task.stages or [])),
        )

    async def create_stage(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        req: TaskStageCreateRequest,
    ) -> TaskStageMutationResponse:
        task, _ = await self._load_for_write(
            user_id=user_id, task_id=task_id, base_version=req.base_version
        )
        stages = [dict(item) for item in (task.stages or [])]
        stage_id = req.id or generate_uuid7()
        next_order = max((int(item.get("sortOrder", 0)) for item in stages), default=0) + 1
        new_stage: dict[str, Any] = {
            "id": str(stage_id),
            "name": req.name,
            "goal": req.goal,
            "sortOrder": next_order,
            "estimatedMinutes": req.estimated_minutes,
            "status": "TODO",
            "dependsOn": [str(dep) for dep in req.depends_on],
            "completedAt": None,
        }
        stages.append(new_stage)
        validate_stages_dag(stages)

        task.stages = stages
        task.version += 1
        task.last_modified_by = user_id
        task.updated_at = datetime.now(UTC)
        await self._db.flush()
        await self._scopes.bump(task_scope_key(task.workspace_id), user_id=user_id)
        await self._db.commit()
        return TaskStageMutationResponse(
            task_id=task.id,
            task_version=task.version,
            stage=TaskStageItem.from_dict(new_stage),
        )

    async def update_stage(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        stage_id: UUID,
        req: TaskStageUpdateRequest,
    ) -> TaskStageMutationResponse:
        task, _ = await self._load_for_write(
            user_id=user_id, task_id=task_id, base_version=req.base_version
        )
        stages = [dict(item) for item in (task.stages or [])]
        target = next((item for item in stages if str(item["id"]) == str(stage_id)), None)
        if target is None:
            raise AppError(
                status_code=404,
                code="NOT_FOUND",
                title="Not found",
                detail="目标任务阶段不存在。",
            )

        provided = req.model_fields_set
        if "name" in provided and req.name is not None:
            target["name"] = req.name
        if "goal" in provided:
            target["goal"] = req.goal
        if "estimated_minutes" in provided:
            target["estimatedMinutes"] = req.estimated_minutes
        if "status" in provided and req.status is not None:
            target["status"] = req.status
            if req.status == "COMPLETED":
                if not target.get("completedAt"):
                    now_sh = to_shanghai(datetime.now(UTC))
                    assert now_sh is not None
                    target["completedAt"] = now_sh.isoformat()
            else:
                target["completedAt"] = None

        task.stages = stages
        task.version += 1
        task.last_modified_by = user_id
        task.updated_at = datetime.now(UTC)
        await self._db.flush()
        await self._scopes.bump(task_scope_key(task.workspace_id), user_id=user_id)
        await self._db.commit()
        return TaskStageMutationResponse(
            task_id=task.id,
            task_version=task.version,
            stage=TaskStageItem.from_dict(target),
        )

    async def delete_stage(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        stage_id: UUID,
        base_version: int,
    ) -> TaskStageListResponse:
        task, _ = await self._load_for_write(
            user_id=user_id, task_id=task_id, base_version=base_version
        )
        stages = [dict(item) for item in (task.stages or [])]
        remaining = [item for item in stages if str(item["id"]) != str(stage_id)]
        if len(remaining) == len(stages):
            raise AppError(
                status_code=404,
                code="NOT_FOUND",
                title="Not found",
                detail="目标任务阶段不存在。",
            )
        remove_deleted_dependencies(remaining, {str(stage_id)})
        for idx, item in enumerate(
            sorted(remaining, key=lambda s: (int(s.get("sortOrder", 0)), str(s["id"]))),
            start=1,
        ):
            item["sortOrder"] = idx

        task.stages = remaining
        task.version += 1
        task.last_modified_by = user_id
        task.updated_at = datetime.now(UTC)
        await self._db.flush()
        await self._scopes.bump(task_scope_key(task.workspace_id), user_id=user_id)
        await self._db.commit()
        return TaskStageListResponse(
            task_id=task.id,
            task_version=task.version,
            items=self._serialize_stages(remaining),
        )

    async def reorder_stages(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        req: TaskStagesReorderRequest,
    ) -> TaskStageListResponse:
        task, _ = await self._load_for_write(
            user_id=user_id, task_id=task_id, base_version=req.base_version
        )
        stages = [dict(item) for item in (task.stages or [])]
        by_id = {str(item["id"]): item for item in stages}
        requested = [str(sid) for sid in req.stage_ids]
        if len(requested) != len(set(requested)) or set(requested) != set(by_id):
            raise _validation_error(
                "stageIds",
                "stageIds 必须且只能包含当前任务的全部阶段 ID（不可重复或遗漏）。",
            )
        reordered = []
        for idx, sid in enumerate(requested, start=1):
            item = by_id[sid]
            item["sortOrder"] = idx
            reordered.append(item)

        task.stages = reordered
        task.version += 1
        task.last_modified_by = user_id
        task.updated_at = datetime.now(UTC)
        await self._db.flush()
        await self._scopes.bump(task_scope_key(task.workspace_id), user_id=user_id)
        await self._db.commit()
        return TaskStageListResponse(
            task_id=task.id,
            task_version=task.version,
            items=self._serialize_stages(reordered),
        )

    async def update_stage_dependencies(
        self,
        *,
        user_id: UUID,
        task_id: UUID,
        req: TaskStageDependenciesRequest,
    ) -> TaskStageListResponse:
        task, _ = await self._load_for_write(
            user_id=user_id, task_id=task_id, base_version=req.base_version
        )
        stages = [dict(item) for item in (task.stages or [])]
        by_id = {str(item["id"]): item for item in stages}

        for idx, entry in enumerate(req.dependencies):
            sid = str(entry.stage_id)
            if sid not in by_id:
                raise _validation_error(
                    f"dependencies.{idx}.stageId",
                    "指定的阶段 ID 不存在于当前任务中。",
                )
            # 去重保持顺序
            seen_deps: list[str] = []
            for dep in entry.depends_on:
                dep_s = str(dep)
                if dep_s not in seen_deps:
                    seen_deps.append(dep_s)
            by_id[sid]["dependsOn"] = seen_deps

        validate_stages_dag(stages)

        task.stages = stages
        task.version += 1
        task.last_modified_by = user_id
        task.updated_at = datetime.now(UTC)
        await self._db.flush()
        await self._scopes.bump(task_scope_key(task.workspace_id), user_id=user_id)
        await self._db.commit()
        return TaskStageListResponse(
            task_id=task.id,
            task_version=task.version,
            items=self._serialize_stages(stages),
        )
