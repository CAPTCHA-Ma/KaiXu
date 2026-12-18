"""受权限保护的附件版本与限时传输地址。"""

from datetime import UTC, datetime, timedelta
from hashlib import sha256
from pathlib import Path
from typing import Annotated
from urllib.parse import quote
from uuid import UUID

from fastapi import APIRouter, Header, Request, Response
from pydantic import Field
from sqlalchemy import func, select, update

from kaixu_api.core.errors import AppError, problem_responses
from kaixu_api.core.online import Actor, Database, OperationKey, conflict, finish, missing, reserve
from kaixu_api.core.pagination import as_utc, to_shanghai
from kaixu_api.core.rate_limit import get_rate_limiter
from kaixu_api.modules.identity.models import AppUser
from kaixu_api.modules.resources.models import Attachment, Resource
from kaixu_api.modules.resources.objects import read_payload, save_payload
from kaixu_api.modules.resources.schemas import ResponseModel, StrictRequestModel
from kaixu_api.modules.resources.service import ResourceService
from kaixu_api.modules.sync.scopes import ScopeRevisionRepository, workspace_scope_key

router = APIRouter(tags=["Attachments"], responses=problem_responses(400, 401, 403, 404, 409, 503))
MAX_FILE_BYTES = 20 * 1024 * 1024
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


class PresignedUpload(ResponseModel):
    upload_url: str
    method: str
    expires_at: datetime
    attachment_id: UUID
    version_no: int
    next_version_no: int


class AttachmentView(ResponseModel):
    attachment_id: UUID
    version_no: int
    restored_from_version_no: int | None
    file_name: str
    size_bytes: int
    content_type: str
    sha256: str
    uploaded_by_user_id: UUID
    uploaded_by_display_name: str
    created_at: datetime
    completed_at: datetime
    is_current: bool


class AttachmentHistory(ResponseModel):
    current_attachment_id: UUID | None
    items: list[AttachmentView]


def view(row: Attachment, display_name: str, current_id: UUID | None) -> AttachmentView:
    # 版本在确认成功时创建。旧附件已有 completed_at 和 created_by。
    created_at = to_shanghai(row.completed_at)
    return AttachmentView(
        attachment_id=row.id,
        version_no=row.version_no,
        restored_from_version_no=row.restored_from_version_no,
        file_name=row.file_name,
        size_bytes=row.size_bytes,
        content_type=row.content_type,
        sha256=row.sha256,
        uploaded_by_user_id=row.created_by,
        uploaded_by_display_name=display_name,
        created_at=created_at,
        completed_at=created_at,
        is_current=row.id == current_id,
    )


async def version_view(db, row: Attachment, resource: Resource) -> AttachmentView:
    name = await db.scalar(select(AppUser.display_name).where(AppUser.id == row.created_by))
    return view(row, name, resource.current_attachment_id)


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


@router.post(
    "/resources/{resourceId}/attachments:presign",
    summary="申请附件上传地址，同一幂等键续签同一版本",
    responses=problem_responses(413, 429),
)
async def presign(
    resourceId: UUID,
    req: Upload,
    actor: Actor,
    db: Database,
    request: Request,
    key: Annotated[UUID | None, Header(alias="Idempotency-Key")] = None,
) -> PresignedUpload:
    await get_rate_limiter(request).check("attachment", str(actor.user_id), 20, 60)
    await writable(db, actor.user_id, resourceId)
    receipt = None
    if key is not None:
        receipt = await reserve(db, actor.user_id, key, "presign", [resourceId, req])
    if req.size_bytes > MAX_FILE_BYTES:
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
    now = datetime.now(UTC)
    expiry = now + timedelta(minutes=5)
    if receipt and receipt.result:
        row = await db.get(Attachment, UUID(receipt.result["attachmentId"]))
        if row is None or row.resource_id != resourceId or row.created_by != actor.user_id:
            raise missing()
        if row.completed_at is None:
            row.expires_at = expiry
    else:
        # 保留已分配的编号和回执，释放过期未确认的临时文件内容。
        await db.execute(
            update(Attachment)
            .where(
                Attachment.resource_id == resourceId,
                Attachment.completed_at.is_(None),
                Attachment.expires_at <= now,
            )
            .values(data=None, object_key=None)
        )
        row = Attachment(
            resource_id=resourceId,
            created_by=actor.user_id,
            version_no=await next_number(db, resourceId),
            expires_at=expiry,
            **req.model_dump(),
        )
        db.add(row)
        await db.flush()
        if receipt:
            receipt.result = {"attachmentId": str(row.id)}
    result = PresignedUpload(
        upload_url=link(request, actor.user_id, row, "PUT", expiry),
        method="PUT",
        expires_at=to_shanghai(expiry),
        attachment_id=row.id,
        version_no=row.version_no,
        next_version_no=row.version_no,
    )
    await db.commit()
    return result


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
    # 不在慢上传期间锁住工作区。流结束后再持锁复核，防止上传中途撤权。
    await ResourceService(db).get(actor.user_id, row.resource_id)
    data = bytearray()
    async for chunk in request.stream():
        if len(data) + len(chunk) > MAX_FILE_BYTES:
            raise AppError(
                status_code=413,
                code="FILE_TOO_LARGE",
                title="File too large",
                detail="文件不能超过 20 MiB。",
            )
        if len(data) + len(chunk) > row.size_bytes:
            raise conflict("SIZE_MISMATCH", "文件长度不匹配。")
        data.extend(chunk)
    if len(data) != row.size_bytes or sha256(data).hexdigest() != row.sha256:
        raise conflict("CHECKSUM_MISMATCH", "文件校验失败。")
    await writable(db, actor.user_id, row.resource_id)
    await db.refresh(row, with_for_update=True)
    if row.completed_at:
        # 同一摘要和长度的重试无需覆盖已确认历史。
        return Response(status_code=204)
    if as_utc(row.expires_at) <= datetime.now(UTC):
        raise conflict("UPLOAD_CLOSED", "上传已结束或过期。")
    await save_payload(row, request.app.state.settings, bytes(data))
    await db.commit()
    return Response(status_code=204)


@router.post("/resources/{resourceId}/attachments/{versionNo}:complete", summary="确认附件版本")
async def complete(
    resourceId: UUID, versionNo: int, request: Request, req: Completion, actor: Actor, db: Database
) -> AttachmentView:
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
        if as_utc(row.expires_at) <= datetime.now(UTC) or (
            not row.object_key
            and not await db.scalar(
                select(Attachment.data.is_not(None)).where(Attachment.id == row.id)
            )
        ):
            raise conflict("UPLOAD_INCOMPLETE", "上传未完成或已过期。")
        await read_payload(db, row, request.app.state.settings)
        current = (
            await db.get(Attachment, resource.current_attachment_id)
            if resource.current_attachment_id
            else None
        )
        if current and current.version_no > versionNo:
            raise conflict("VERSION_CONFLICT", "已有更新的版本。")
        await publish(db, resource, row, actor.user_id)
    result = await version_view(db, row, resource)
    await db.commit()
    return result


@router.get("/resources/{resourceId}/attachments", summary="已完成的附件历史")
async def history(resourceId: UUID, actor: Actor, db: Database) -> AttachmentHistory:
    await ResourceService(db).get(actor.user_id, resourceId)
    # 同一条查询读取当前指针和版本，避免并发发布造成历史与当前标记错位。
    rows = (
        await db.execute(
            select(Attachment, AppUser.display_name, Resource.current_attachment_id)
            .join(AppUser, AppUser.id == Attachment.created_by)
            .join(Resource, Resource.id == Attachment.resource_id)
            .where(
                Attachment.resource_id == resourceId,
                Attachment.completed_at.is_not(None),
                Resource.deleted_at.is_(None),
            )
            .order_by(Attachment.version_no.desc())
        )
    ).all()
    return AttachmentHistory(
        current_attachment_id=rows[0][2] if rows else None,
        items=[view(row, name, current) for row, name, current in rows],
    )


@router.post(
    "/resources/{resourceId}/attachments/{versionNo}:restore", summary="复制旧附件为当前版本"
)
async def restore(
    resourceId: UUID,
    versionNo: int,
    request: Request,
    actor: Actor,
    db: Database,
    key: OperationKey,
) -> AttachmentView:
    resource = await writable(db, actor.user_id, resourceId)
    receipt = await reserve(db, actor.user_id, key, "restore", [resourceId, versionNo])
    if receipt.result:
        # 兼容旧回执，重放时按最新指针计算 isCurrent。
        restored = await db.get(Attachment, UUID(receipt.result["attachmentId"]))
        if not restored or restored.resource_id != resourceId or not restored.completed_at:
            raise missing()
        return await version_view(db, restored, resource)
    old = await db.scalar(
        select(Attachment).where(
            Attachment.resource_id == resourceId,
            Attachment.version_no == versionNo,
            Attachment.completed_at.is_not(None),
        )
    )
    if old is None:
        raise missing()
    data = await read_payload(db, old, request.app.state.settings)
    row = Attachment(
        resource_id=resourceId,
        created_by=actor.user_id,
        version_no=await next_number(db, resourceId),
        restored_from_version_no=old.version_no,
        expires_at=datetime.now(UTC),
        data=None if old.object_key else data,
        object_key=old.object_key,
        file_name=old.file_name,
        content_type=old.content_type,
        size_bytes=old.size_bytes,
        sha256=old.sha256,
    )
    db.add(row)
    await db.flush()
    await publish(db, resource, row, actor.user_id)
    result = await version_view(db, row, resource)
    await finish(db, receipt, {"attachmentId": row.id})
    return result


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
    return Response(
        content=await read_payload(db, row, request.app.state.settings),
        media_type=row.content_type,
        headers={
            "Cache-Control": "private, no-store",
            "X-Content-Type-Options": "nosniff",
            "Content-Disposition": "attachment; filename*=UTF-8''" + quote(row.file_name, safe=""),
        },
    )
