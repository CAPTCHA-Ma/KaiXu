"""按本人有效刷新会话聚合设备。"""

from datetime import UTC, datetime
from uuid import UUID

from fastapi import APIRouter, Response
from sqlalchemy import func, select, update

from kaixu_api.core.errors import problem_responses
from kaixu_api.core.online import Actor, Database
from kaixu_api.core.pagination import to_shanghai
from kaixu_api.modules.identity.models import RefreshSession

router = APIRouter(tags=["Devices"], responses=problem_responses(400, 401, 503))


@router.get("/devices", operation_id="listDevices", summary="查询本账号有效登录设备")
async def devices(actor: Actor, db: Database):
    last = func.max(func.coalesce(RefreshSession.last_used_at, RefreshSession.issued_at))
    rows = await db.execute(
        select(RefreshSession.device_id, last, func.count())
        .where(
            RefreshSession.user_id == actor.user_id,
            RefreshSession.revoked_at.is_(None),
            RefreshSession.device_id.is_not(None),
            RefreshSession.expires_at > datetime.now(UTC),
        )
        .group_by(RefreshSession.device_id)
        .order_by(last.desc(), RefreshSession.device_id)
    )
    return {
        "items": [
            {
                "deviceId": device,
                "current": device == actor.device_id,
                "lastUsedAt": to_shanghai(used),
                "sessionCount": count,
            }
            for device, used, count in rows
        ]
    }


@router.delete(
    "/devices/{deviceId}",
    operation_id="revokeDevice",
    status_code=204,
    summary="撤销本人指定设备的所有会话",
)
async def revoke_device(deviceId: UUID, actor: Actor, db: Database):
    target = (
        RefreshSession.user_id == actor.user_id,
        RefreshSession.device_id == str(deviceId),
        RefreshSession.revoked_at.is_(None),
    )
    # 等待并发令牌轮换提交，再用下一条 SQL 撤销新生成的会话。
    await db.execute(
        select(RefreshSession.id).where(*target).order_by(RefreshSession.id).with_for_update()
    )
    await db.execute(update(RefreshSession).where(*target).values(revoked_at=datetime.now(UTC)))
    await db.commit()
    return Response(status_code=204)
