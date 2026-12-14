"""规则排程草案的原子确认。"""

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
)
from kaixu_api.modules.scheduling.service import SchedulingService
from kaixu_api.modules.workspaces.schemas import StrictRequestModel

router = APIRouter(tags=["Scheduling"], responses=problem_responses(400, 401, 403, 404, 409, 503))


class Draft(StrictRequestModel):
    sessions: list[WorkSessionCreate] = Field(min_length=1, max_length=100)

    @model_validator(mode="after")
    def check_ids(self):
        if len({item.id for item in self.sessions}) != len(self.sessions):
            raise ValueError("草案内时段 ID 重复。")
        return self


@router.post(
    "/work-sessions:accept-draft", operation_id="acceptWorkSessionDraft", summary="批量确认排程草案"
)
async def accept_draft(req: Draft, actor: Actor, db: Database, key: OperationKey):
    receipt = await reserve(db, actor.user_id, key, "draft", req)
    if receipt.result is not None:
        return receipt.result
    await db.execute(select(AppUser.id).where(AppUser.id == actor.user_id).with_for_update())
    service = SchedulingService(db)
    items = []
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
