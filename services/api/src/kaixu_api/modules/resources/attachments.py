"""受权限保护的附件版本与限时传输地址。"""

from datetime import UTC, datetime, timedelta
from hashlib import sha256
from pathlib import Path
from urllib.parse import quote
from uuid import UUID

from fastapi import APIRouter, Request, Response
from pydantic import Field
from sqlalchemy import delete, func, select

from kaixu_api.core.errors import AppError, problem_responses
from kaixu_api.core.online import Actor, Database, OperationKey, conflict, finish, missing, reserve
from kaixu_api.core.pagination import as_utc, to_shanghai
from kaixu_api.core.rate_limit import get_rate_limiter
from kaixu_api.modules.resources.models import Attachment, Resource
from kaixu_api.modules.resources.schemas import StrictRequestModel
from kaixu_api.modules.resources.service import ResourceService
from kaixu_api.modules.sync.scopes import ScopeRevisionRepository, workspace_scope_key

router = APIRouter(tags=["Attachments"], responses=problem_responses(400, 401, 403, 404, 409, 503))
types = {
    ".txt": "text/plain",
    ".pdf": "application/pdf",
    ".png": "image/png",
    ".jpg": "image/jpeg",
    ".jpeg": "image/jpeg",
    ".csv": "text/csv",
    ".md": "text/markdown",
    ".docx": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    ".xlsx": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    ".pptx": "application/vnd.openxmlformats-officedocument.presentationml.presentation",
}


class Digest(StrictRequestModel):
    sha256: str = Field(pattern="^[0-9a-f]{64}$")


class Upload(Digest):
    file_name: str = Field(alias="fileName", min_length=1, max_length=255)
    content_type: str = Field(alias="contentType")
    size_bytes: int = Field(alias="sizeBytes", gt=0)


class Completion(Digest):
    attachment_id: UUID = Field(alias="attachmentId")


def view(row: Attachment):
    return {
        "attachmentId": row.id,
        "versionNo": row.version_no,
        "fileName": row.file_name,
        "sizeBytes": row.size_bytes,
        "contentType": row.content_type,
        "sha256": row.sha256,
        "completedAt": to_shanghai(row.completed_at),
    }


async def writable(db, user, rid):
    resource = await ResourceService(db)._load_for_write(
        user_id=user, resource_id=rid, base_version=None
    )
    if resource.kind != "ATTACHMENT":
        raise conflict("INVALID_RESOURCE_KIND", "请先创建 ATTACHMENT 类型的资料。")
    return resource


async def next_number(db, rid):
    return 1 + (
        await db.scalar(
            select(func.max(Attachment.version_no)).where(Attachment.resource_id == rid)
        )
        or 0
    )


def link(request, user, row, method, expiry):
    token = request.app.state.jwt.sign_attachment(user, row.id, method, expiry)
    return (
        request.url_for(
            "upload_bytes" if method == "PUT" else "download_bytes", attachmentId=str(row.id)
        ).path
        + "?ticket="
        + token
    )


async def publish(db, resource: Resource, row: Attachment, user):
    row.completed_at = datetime.now(UTC)
    resource.current_attachment_id = row.id
    resource.version += 1
    resource.updated_at = row.completed_at
    resource.last_modified_by = user
    await ScopeRevisionRepository(db).bump(workspace_scope_key(resource.workspace_id), user_id=user)


@router.post("/resources/{resourceId}/attachments:presign", summary="申请附件上传地址")
async def presign(resourceId: UUID, req: Upload, actor: Actor, db: Database, request: Request):
    await get_rate_limiter(request).check("attachment", str(actor.user_id), 20, 60)
    if req.size_bytes > 20 * 1024 * 1024:
        raise AppError(
            status_code=413,
            code="FILE_TOO_LARGE",
            title="File too large",
            detail="文件不能超过 20 MiB。",
        )
    if types.get(Path(req.file_name).suffix.lower()) != req.content_type or any(
        c in "/\\" or ord(c) < 32 for c in req.file_name
    ):
        raise AppError(
            status_code=400,
            code="INVALID_FILE_TYPE",
            title="Invalid file",
            detail="不支持该文件名或类型。",
        )
    await writable(db, actor.user_id, resourceId)
    now = datetime.now(UTC)
    await db.execute(
        delete(Attachment).where(
            Attachment.resource_id == resourceId,
            Attachment.completed_at.is_(None),
            Attachment.expires_at <= now,
        )
    )
    row = Attachment(
        resource_id=resourceId,
        created_by=actor.user_id,
        version_no=await next_number(db, resourceId),
        expires_at=now + timedelta(minutes=5),
        **req.model_dump(),
    )
    db.add(row)
    await db.commit()
    return {
        "uploadUrl": link(request, actor.user_id, row, "PUT", row.expires_at),
        "method": "PUT",
        "expiresAt": to_shanghai(row.expires_at),
        "attachmentId": row.id,
        "nextVersionNo": row.version_no,
    }


def verify(request, user, identifier, ticket):
    if not request.app.state.jwt.valid_attachment(ticket, user, identifier, request.method):
        raise missing()


@router.put("/attachments/{attachmentId}/content", status_code=204, summary="上传并校验附件内容")
async def upload_bytes(
    attachmentId: UUID, ticket: str, actor: Actor, db: Database, request: Request
):
    verify(request, actor.user_id, attachmentId, ticket)
    row = await db.get(Attachment, attachmentId)
    if not row or row.created_by != actor.user_id:
        raise missing()
    data = bytearray()
    async for chunk in request.stream():
        if len(data) + len(chunk) > row.size_bytes:
            raise conflict("SIZE_MISMATCH", "文件长度不匹配。")
        data.extend(chunk)
    if len(data) != row.size_bytes or sha256(data).hexdigest() != row.sha256:
        raise conflict("CHECKSUM_MISMATCH", "文件校验失败。")
    await writable(db, actor.user_id, row.resource_id)
    await db.refresh(row, with_for_update=True)
    if row.completed_at or as_utc(row.expires_at) <= datetime.now(UTC):
        raise conflict("UPLOAD_CLOSED", "上传已结束或过期。")
    row.data = bytes(data)
    await db.commit()
    return Response(status_code=204)


@router.post("/resources/{resourceId}/attachments/{versionNo}:complete", summary="确认附件版本")
async def complete(resourceId: UUID, versionNo: int, req: Completion, actor: Actor, db: Database):
    resource = await writable(db, actor.user_id, resourceId)
    row = await db.get(Attachment, req.attachment_id)
    if (
        not row
        or row.resource_id != resourceId
        or row.version_no != versionNo
        or row.created_by != actor.user_id
    ):
        raise missing()
    if row.sha256 != req.sha256:
        raise conflict("CHECKSUM_MISMATCH", "摘要不匹配。")
    if not row.completed_at:
        if as_utc(row.expires_at) <= datetime.now(UTC) or not await db.scalar(
            select(Attachment.data.is_not(None)).where(Attachment.id == row.id)
        ):
            raise conflict("UPLOAD_INCOMPLETE", "上传未完成或已过期。")
        current = (
            await db.get(Attachment, resource.current_attachment_id)
            if resource.current_attachment_id
            else None
        )
        if current and current.version_no > versionNo:
            raise conflict("VERSION_CONFLICT", "已有更新的版本。")
        await publish(db, resource, row, actor.user_id)
        await db.commit()
    return view(row)


@router.get("/resources/{resourceId}/attachments", summary="已完成的附件历史")
async def history(resourceId: UUID, actor: Actor, db: Database):
    resource = await ResourceService(db).get(actor.user_id, resourceId)
    rows = await db.scalars(
        select(Attachment)
        .where(Attachment.resource_id == resourceId, Attachment.completed_at.is_not(None))
        .order_by(Attachment.version_no.desc())
    )
    return {
        "currentAttachmentId": resource.current_attachment_id,
        "items": [view(row) for row in rows],
    }


@router.post(
    "/resources/{resourceId}/attachments/{versionNo}:restore", summary="复制旧附件为当前版本"
)
async def restore(resourceId: UUID, versionNo: int, actor: Actor, db: Database, key: OperationKey):
    resource = await writable(db, actor.user_id, resourceId)
    receipt = await reserve(db, actor.user_id, key, "restore", [resourceId, versionNo])
    if receipt.result:
        return receipt.result
    old = await db.scalar(
        select(Attachment).where(
            Attachment.resource_id == resourceId,
            Attachment.version_no == versionNo,
            Attachment.completed_at.is_not(None),
        )
    )
    if old is None:
        raise missing()
    await db.refresh(old, ["data"])
    row = Attachment(
        resource_id=resourceId,
        created_by=actor.user_id,
        version_no=await next_number(db, resourceId),
        expires_at=datetime.now(UTC),
        data=old.data,
        file_name=old.file_name,
        content_type=old.content_type,
        size_bytes=old.size_bytes,
        sha256=old.sha256,
    )
    db.add(row)
    await db.flush()
    await publish(db, resource, row, actor.user_id)
    return await finish(db, receipt, view(row))


async def readable(db, user, identifier):
    row = await db.get(Attachment, identifier)
    if not row or not row.completed_at:
        raise missing()
    await ResourceService(db).get(user, row.resource_id)
    return row


@router.get("/attachments/{attachmentId}/download-url", summary="签发五分钟下载地址")
async def download_url(attachmentId: UUID, actor: Actor, db: Database, request: Request):
    row = await readable(db, actor.user_id, attachmentId)
    expiry = datetime.now(UTC) + timedelta(minutes=5)
    return {
        "downloadUrl": link(request, actor.user_id, row, "GET", expiry),
        "expiresAt": to_shanghai(expiry),
    }


@router.get("/attachments/{attachmentId}/content", summary="下载附件", response_class=Response)
async def download_bytes(
    attachmentId: UUID, ticket: str, actor: Actor, db: Database, request: Request
):
    verify(request, actor.user_id, attachmentId, ticket)
    row = await readable(db, actor.user_id, attachmentId)
    await db.refresh(row, ["data"])
    return Response(
        content=row.data,
        media_type=row.content_type,
        headers={
            "Cache-Control": "private, no-store",
            "X-Content-Type-Options": "nosniff",
            "Content-Disposition": "attachment; filename*=UTF-8''" + quote(row.file_name, safe=""),
        },
    )
