"""规则排程草案的原子确认。"""

from uuid import UUID

from fastapi import APIRouter
from pydantic import Field, model_validator
from sqlalchemy import select

from kaixu_api.core.errors import problem_responses
from kaixu_api.core.online import Actor, Database, OperationKey, conflict, finish, reserve
from kaixu_api.modules.identity.models import AppUser
from kaixu_api.modules.scheduling.schemas import (
    ConflictCheckRequest,
    WorkSessionCreate,
    WorkSessionResponse,
    WorkSessionUpdate,
)
from kaixu_api.modules.scheduling.service import SchedulingService
from kaixu_api.modules.workspaces.schemas import StrictRequestModel, Version

router = APIRouter(tags=["Scheduling"], responses=problem_responses(400, 401, 403, 404, 409, 503))


class DraftChange(StrictRequestModel):
    id: UUID
    task_id: UUID = Field(alias="taskId")
    update: WorkSessionUpdate


class Draft(StrictRequestModel):
    sessions: list[WorkSessionCreate] = Field(default_factory=list, max_length=100)
    changes: list[DraftChange] = Field(default_factory=list, max_length=100)
    versions: dict[UUID, Version] = Field(default_factory=dict, alias="taskVersions")

    @model_validator(mode="after")
    def check_ids(self):
        ids = [item.id for item in self.sessions] + [item.id for item in self.changes]
        if not 1 <= len(ids) <= 100 or len(set(ids)) != len(ids):
            raise ValueError("草案内时段 ID 重复。")
        tasks = {item.task_id for item in self.sessions} | {c.task_id for c in self.changes}
        if (self.changes or self.versions) and set(self.versions) != tasks:
            raise ValueError("请提供每个任务的已核对版本。")
        for change in self.changes:
            fields = change.update.model_fields_set
            if change.update.action == "COMPLETE" or fields & {"note", "overlap_confirmed"}:
                raise ValueError("排程只可调整时间、锁定或移除。")
        return self


@router.post(
    "/work-sessions:accept-draft", operation_id="acceptWorkSessionDraft", summary="批量确认排程草案"
)
async def accept_draft(req: Draft, actor: Actor, db: Database, key: OperationKey):
    # Legacy create-only receipts used a single sessions key without stageIds.
    body = req.model_dump(by_alias=True, mode="json", exclude_unset=True)
    body["sessions"] = [
        {
            k: v
            for k, v in item.model_dump(by_alias=True, mode="json").items()
            if k != "stageIds" or v
        }
        for item in req.sessions
    ]
    receipt = await reserve(db, actor.user_id, key, "draft", body)
    if receipt.result is not None:
        return receipt.result
    await db.execute(select(AppUser.id).where(AppUser.id == actor.user_id).with_for_update())
    service = SchedulingService(db)
    items = []
    for task_id, version in sorted(req.versions.items()):
        await service.require_draft_task(actor.user_id, task_id, version)
    moved = []
    for change in req.changes:
        old = await service.get_session(actor.user_id, change.id)
        patch = change.update
        if (
            old.task_id != change.task_id
            or old.completed_at
            or old.cancelled_at
            or (old.is_locked and patch.is_locked is not False)
        ):
            raise conflict("INVALID_STATE", "时段已锁定、结束或关联已变化。")
        row = await service.update_session(
            user_id=actor.user_id,
            session_id=change.id,
            base_version=patch.base_version,
            fields=patch,
        )
        result = WorkSessionResponse.from_model(row)
        items.append(result)
        if patch.starts_at or patch.ends_at:
            moved.append(result)
    # Validate the final layout so two sessions can trade places in one transaction.
    for result in moved:
        check = ConflictCheckRequest.model_validate(
            {
                "taskId": result.task_id,
                "startsAt": result.starts_at.isoformat(),
                "endsAt": result.ends_at.isoformat(),
                "excludeSessionId": result.id,
            }
        )
        report = await service.check_conflicts(user_id=actor.user_id, req=check)
        if report.requires_confirmation:
            raise conflict("CONFIRMATION_REQUIRED", "调整后存在重叠或超期，请重新核对。")
    for entry in req.sessions:
        check = ConflictCheckRequest.model_validate(
            entry.model_dump(
                by_alias=True, mode="json", include={"task_id", "starts_at", "ends_at"}
            )
        )
        report = await service.check_conflicts(user_id=actor.user_id, req=check)
        if report.requires_confirmation and not entry.overlap_confirmed:
            raise conflict("CONFIRMATION_REQUIRED", "草案中存在未确认的重叠或超期时段。")
        session = await service.create_session(
            user_id=actor.user_id, session_id=entry.id, fields=entry
        )
        items.append(WorkSessionResponse.from_model(session))
    return await finish(db, receipt, {"items": items})
