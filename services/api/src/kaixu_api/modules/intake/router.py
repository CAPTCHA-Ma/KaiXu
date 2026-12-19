"""来源授权、导入、候选审核接口。"""

import math
from datetime import UTC, datetime, timedelta
from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, BackgroundTasks, Path, Query, Request, Response
from sqlalchemy import delete, select, update
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm.exc import StaleDataError

from kaixu_api.core.errors import AppError, problem_responses
from kaixu_api.core.ids import generate_uuid7
from kaixu_api.core.online import Actor, Database, OperationKey, conflict, finish, reserve
from kaixu_api.core.pagination import (
    as_utc,
    decode_cursor,
    encode_cursor,
    invalid_cursor,
    to_shanghai,
)
from kaixu_api.core.rate_limit import get_rate_limiter
from kaixu_api.jobs.canvas import selected_courses
from kaixu_api.jobs.canvas_html import ID
from kaixu_api.jobs.retrieve import (
    ERROR_MESSAGES,
    endpoint,
    list_canvas_courses,
    retrieve,
    save_secret,
)
from kaixu_api.jobs.simulator import is_simulated
from kaixu_api.modules.intake.canvas_files import download
from kaixu_api.modules.intake.local_batch import batch_schema, parse_batch, read_batch
from kaixu_api.modules.intake.models import Candidate, Credential, Source
from kaixu_api.modules.intake.privacy import scrub
from kaixu_api.modules.intake.schemas import (
    ACTIVE_SOURCE_TYPES,
    Acceptance,
    CancelRetrieval,
    CandidateDetail,
    CandidatePage,
    CandidateStatus,
    CandidateType,
    Decisions,
    Paste,
    Review,
    SourceCreate,
    SourcePatch,
    Timetable,
    require_active_source,
)
from kaixu_api.modules.intake.service import (
    accept,
    check_review,
    decide,
    ingest,
    owned,
    parse_timetable,
    project,
)

router = APIRouter(tags=["Intake"], responses=problem_responses(400, 401, 403, 404, 409, 503))


async def source_view(db: Database, row: Source, saved=None):
    if saved is None:
        saved = (
            await db.scalar(
                select(Credential.source_connection_id).where(
                    Credential.source_connection_id == row.id
                )
            )
            is not None
        )
    active = row.source_type in ACTIVE_SOURCE_TYPES
    job_id = row.job_id if active else None
    error = row.last_error_code
    remaining = 0
    if error == "SOURCE_RATE_LIMITED" and row.retry_after_at:
        remaining = math.ceil((as_utc(row.retry_after_at) - datetime.now(UTC)).total_seconds())
    return {
        "id": row.id,
        "sourceId": row.id,
        "hasCredential": saved,
        "warnings": row.warnings or [],
        "retryAfterSeconds": remaining if remaining > 0 else None,
        "canvasObservation": row.canvas_observation,
        "isTest": is_simulated(row.external_account_id),
        "sourceType": row.source_type,
        "externalAccountId": row.external_account_id,
        **({"canvasUrl": row.canvas_url} if row.canvas_url else {}),
        "displayName": row.display_name,
        "scope": row.scope,
        "status": row.status,
        "jobStatus": "RUNNING" if job_id else "FAILED" if error else "IDLE",
        "updatedAt": to_shanghai(row.updated_at),
        "retryable": active
        and bool(error)
        and error != "SOURCE_BLOCKED"
        and row.status in ("CONNECTED", "ERROR"),
        "lastErrorMessage": ERROR_MESSAGES.get(error) if error else None,
        "lastSuccessAt": to_shanghai(row.last_success_at),
        "lastErrorCode": row.last_error_code,
        "jobId": job_id,
        "version": row.version,
    }


@router.get("/sources", operation_id="listSources", summary="本人来源列表")
async def sources(
    actor: Actor,
    db: Database,
    cursor: str | None = Query(None, min_length=1),
    limit: int = Query(50, ge=1, le=200),
):
    stmt = select(Source).where(Source.user_id == actor.user_id)
    binding = {"user": str(actor.user_id), "list": "sources"}
    if cursor:
        position = decode_cursor(cursor, expected=binding)
        try:
            stmt = stmt.where(Source.id > UUID(str(position["id"])))
        except (KeyError, ValueError) as exc:
            raise invalid_cursor() from exc
    rows = list(await db.scalars(stmt.order_by(Source.id).limit(limit + 1)))
    more = len(rows) > limit
    saved = set(
        await db.scalars(
            select(Credential.source_connection_id).where(
                Credential.source_connection_id.in_([row.id for row in rows[:limit]])
            )
        )
    )
    return {
        "items": [await source_view(db, item, item.id in saved) for item in rows[:limit]],
        "hasMore": more,
        "nextCursor": encode_cursor({**binding, "id": str(rows[limit - 1].id)}) if more else None,
    }


def check_configuration(kind, account, scope, credential):
    if kind == "WECHAT" and "memberIds" in scope and credential is not None:
        raise conflict("LOCAL_CREDENTIAL", "请将本机授权保留在本机桥接进程。")
    if kind == "CANVAS" and not is_simulated(account) and scope.get("courseIds"):
        try:
            selected_courses(scope)
        except ValueError:
            raise conflict("COURSE_SELECTION_REQUIRED", "请选择 1–20 门不同的课程。") from None


@router.post(
    "/sources",
    operation_id="createSource",
    status_code=201,
    summary="连接外部来源",
    responses=problem_responses(422),
)
async def create_source(req: SourceCreate, request: Request, actor: Actor, db: Database):
    if req.canvas_url is not None:
        req.canvas_url = endpoint(
            request.app.state.settings, req.source_type, req.external_account_id, req.canvas_url
        )
    if is_simulated(req.external_account_id):
        endpoint(request.app.state.settings, req.source_type, req.external_account_id)
        if req.credential is not None:
            raise conflict("TEST_CREDENTIAL", "测试来源无需凭据。")
    check_configuration(req.source_type, req.external_account_id, req.scope, req.credential)
    source = Source(
        id=generate_uuid7(), user_id=actor.user_id, **req.model_dump(exclude={"credential"})
    )
    db.add(source)
    try:
        await db.flush()
    except IntegrityError as exc:
        raise conflict("SOURCE_EXISTS", "同一来源账号已存在。") from exc
    if req.credential:
        await save_secret(db, request.app.state.settings, source.id, req.credential)
    await db.commit()
    return await source_view(db, source)


@router.get("/sources/{sourceId}/status", operation_id="getSourceStatus", summary="查询检索状态")
async def source_status(sourceId: UUID, actor: Actor, db: Database):
    return await source_view(db, await owned(db, Source, actor.user_id, sourceId))


@router.delete(
    "/sources/{sourceId}",
    operation_id="deleteSource",
    summary="删除本人来源、凭据和当前检索，保留候选及已确认事项",
    status_code=204,
    response_class=Response,
)
async def delete_source(sourceId: UUID, actor: Actor, db: Database) -> Response:
    # 与入箱和检索提交共用来源行锁。任务由该行的 (id, job_id) 标识，
    # 删除后旧任务的活动检查及成功、失败写回均不再匹配。
    row = await owned(db, Source, actor.user_id, sourceId, lock=True)
    try:
        await db.execute(
            update(Candidate)
            .where(Candidate.user_id == actor.user_id, Candidate.source_connection_id == row.id)
            # 仅断开连接，候选内容与审核版本不变。
            .values(source_connection_id=None, updated_at=Candidate.updated_at)
        )
        await db.execute(delete(Credential).where(Credential.source_connection_id == row.id))
        await db.delete(row)
        await db.commit()
    except (IntegrityError, StaleDataError) as exc:
        raise conflict("VERSION_CONFLICT", "来源已变化，请刷新后重试。") from exc
    return Response(status_code=204)


async def editable_source(db: Database, actor: Actor, identifier: UUID) -> Source:
    row = await owned(db, Source, actor.user_id, identifier, lock=True)
    require_active_source(row.source_type)
    if row.status == "REVOKED":
        raise conflict("SOURCE_REVOKED", "来源授权已撤销。")
    return row


@router.patch(
    "/sources/{sourceId}",
    operation_id="updateSource",
    responses=problem_responses(422),
    summary="修改来源范围、名称或凭据",
)
async def patch_source(
    sourceId: UUID, req: SourcePatch, request: Request, actor: Actor, db: Database
):
    row = await editable_source(db, actor, sourceId)
    if row.canvas_url and req.credential:
        endpoint(
            request.app.state.settings, row.source_type, row.external_account_id, row.canvas_url
        )
    if is_simulated(row.external_account_id) and req.credential is not None:
        raise conflict("TEST_CREDENTIAL", "测试来源无需凭据。")
    check_configuration(
        row.source_type,
        row.external_account_id,
        req.scope if req.scope is not None else row.scope,
        req.credential,
    )
    if req.credential or (req.scope is not None and req.scope != row.scope):
        row.canvas_observation = None
    if req.display_name is not None:
        row.display_name = req.display_name
    if req.scope is not None:
        row.scope = req.scope
    if req.credential:
        await save_secret(db, request.app.state.settings, row.id, req.credential)
        row.updated_at = datetime.now(UTC)
    row.job_id = None
    row.queued_at = None
    await db.commit()
    return await source_view(db, row)


@router.get(
    "/sources/{sourceId}/courses",
    operation_id="listActiveCourses",
    responses=problem_responses(422, 429),
)
async def courses(sourceId: UUID, request: Request, actor: Actor, db: Database):
    row = await owned(db, Source, actor.user_id, sourceId)
    require_active_source(row.source_type)
    if row.status == "REVOKED":
        raise conflict("SOURCE_REVOKED", "来源授权已撤销。")
    await get_rate_limiter(request).check("canvas-courses", f"{actor.user_id}:{sourceId}", 5, 60)
    credential = await db.get(Credential, sourceId)
    version = row.version
    await db.commit()

    async def active():
        async with request.app.state.db.session_factory()() as session:
            current = await session.scalar(
                select(Source.version).where(
                    Source.id == sourceId,
                    Source.user_id == actor.user_id,
                    Source.status != "REVOKED",
                )
            )
            if current != version:
                raise conflict("JOB_CHANGED", "来源配置已变化，请重试。")
        return True

    items = await list_canvas_courses(request.app.state.settings, row, credential, active)
    await active()
    return {"items": items}


@router.get(
    "/sources/{sourceId}/files/{fileId}",
    operation_id="downloadCanvasFile",
    summary="受控下载本人已选课程的候选附件（最大 20 MiB）",
    response_class=Response,
    responses={
        **problem_responses(413, 429),
        200: {
            "content": {
                "application/octet-stream": {"schema": {"type": "string", "format": "binary"}}
            },
            "headers": {
                "Content-Disposition": {"schema": {"type": "string"}},
                "Content-Length": {"schema": {"type": "integer", "maximum": 20971520}},
            },
        },
    },
)
async def canvas_file(
    sourceId: UUID,
    fileId: Annotated[str, Path(pattern=f"^{ID}$")],
    request: Request,
    actor: Actor,
    db: Database,
):
    return await download(request, db, actor.user_id, sourceId, fileId)


@router.post(
    "/sources/{sourceId}:ingest",
    operation_id="ingestLocalSelection",
    openapi_extra=batch_schema(),
    responses=problem_responses(413, 422),
)
async def ingest_local(
    sourceId: UUID, request: Request, actor: Actor, db: Database, key: OperationKey
):
    # 先按大小上限读取，避免等待客户端上传时占用行锁。仅对本人的可用来源解析和重放。
    data = await read_batch(request)
    row = await editable_source(db, actor, sourceId)
    batch, records = parse_batch(data)
    if row.status == "PAUSED":
        raise conflict("SOURCE_PAUSED", "请先恢复来源。")
    batch.authorize(row)
    # 保留既有无正文请求的摘要格式，重试旧请求仍可取得原回执。
    payload = batch.model_dump(mode="json", by_alias=True)
    for item in payload["records"]:
        if item["content"] is None:
            del item["content"]
    receipt = await reserve(db, actor.user_id, key, f"ingest:{sourceId}", payload)
    if receipt.result is not None:
        return receipt.result
    try:
        candidates = await ingest(
            db, actor.user_id, row.source_type, row.external_account_id, records, sourceId
        )
        row.status = "CONNECTED"
        row.last_error_code = None
        row.last_success_at = datetime.now(UTC)
        return await finish(db, receipt, {"candidateIds": [item.id for item in candidates]})
    except (IntegrityError, StaleDataError) as exc:
        raise conflict("VERSION_CONFLICT", "来源正在更新，请重试。") from exc


async def change_status(db: Database, actor: Actor, identifier: UUID, status: str):
    row = await owned(db, Source, actor.user_id, identifier, lock=True)
    require_active_source(row.source_type)
    if row.status == status:
        return await source_view(db, row)
    if row.status == "REVOKED":
        raise conflict("SOURCE_REVOKED", "来源授权已撤销。")
    if status == "REVOKED":
        row.canvas_observation = None
        await db.execute(delete(Credential).where(Credential.source_connection_id == identifier))
        row.revoked_at = datetime.now(UTC)
    row.job_id = None
    row.queued_at = None
    row.status = status
    await db.commit()
    return await source_view(db, row)


@router.post(
    "/sources/{sourceId}:pause",
    operation_id="pauseSource",
    responses=problem_responses(422),
    summary="暂停检索",
)
async def pause(sourceId: UUID, actor: Actor, db: Database):
    return await change_status(db, actor, sourceId, "PAUSED")


@router.post(
    "/sources/{sourceId}:resume",
    operation_id="resumeSource",
    responses=problem_responses(422),
    summary="恢复检索",
)
async def resume(sourceId: UUID, actor: Actor, db: Database):
    return await change_status(db, actor, sourceId, "CONNECTED")


@router.post(
    "/sources/{sourceId}:cancel",
    operation_id="cancelRetrieval",
    responses=problem_responses(422),
    summary="取消指定的当前检索",
)
async def cancel(sourceId: UUID, req: CancelRetrieval, actor: Actor, db: Database):
    row = await editable_source(db, actor, sourceId)
    if row.job_id != req.job_id:
        raise conflict("JOB_CHANGED", "检索已结束或任务已变化，请刷新状态。")
    row.job_id = None
    row.queued_at = None
    try:
        await db.commit()
    except StaleDataError as exc:
        raise conflict("JOB_CHANGED", "检索已结束或任务已变化，请刷新状态。") from exc
    return {**await source_view(db, row), "cancelledJobId": req.job_id}


@router.post(
    "/sources/{sourceId}:revoke",
    operation_id="revokeSource",
    responses=problem_responses(422),
    summary="撤销来源并删除凭据",
)
async def revoke(sourceId: UUID, actor: Actor, db: Database):
    return await change_status(db, actor, sourceId, "REVOKED")


def active_job(row: Source, now: datetime) -> bool:
    return (
        row.job_id is not None
        and row.queued_at is not None
        and now - to_shanghai(row.queued_at) < timedelta(minutes=5)
    )


@router.post(
    "/sources/{sourceId}:retrieve",
    operation_id="retrieveSource",
    responses=problem_responses(422, 429),
    status_code=202,
    summary="异步检索来源",
)
async def queue_retrieval(
    sourceId: UUID, request: Request, background: BackgroundTasks, actor: Actor, db: Database
):
    row = await editable_source(db, actor, sourceId)
    if row.status == "PAUSED":
        raise conflict("SOURCE_PAUSED", "请先恢复来源。")
    if (
        row.source_type == "WECHAT"
        and "memberIds" in row.scope
        and not is_simulated(row.external_account_id)
    ):
        raise conflict("LOCAL_SELECTION_REQUIRED", "请在本机浏览并勾选后再入箱。")
    if (
        row.source_type == "CANVAS"
        and (row.canvas_url or request.app.state.settings.canvas_base_url)
        and not is_simulated(row.external_account_id)
        and not row.scope.get("courseIds")
    ):
        raise conflict("COURSE_SELECTION_REQUIRED", "请选择 1–20 门课程后再拉取。")
    await get_rate_limiter(request).check("source-retrieve", f"{actor.user_id}:{sourceId}", 5, 60)
    state = request.app.state
    now = datetime.now(UTC)
    if active_job(row, now):
        return await source_view(db, row)
    try:
        endpoint(state.settings, row.source_type, row.external_account_id, row.canvas_url)
    except AppError as exc:
        row.status = "ERROR"
        row.job_id = row.queued_at = None
        row.last_error_code = exc.code
        try:
            await db.commit()
        except StaleDataError:
            raise conflict("JOB_CHANGED", "来源已变化，请刷新状态。") from None
        raise
    row.job_id = generate_uuid7()
    row.queued_at = now
    row.retry_after_at = None
    row.status = "CONNECTED"
    row.last_error_code = None
    try:
        await db.commit()
    except StaleDataError:
        # SQLite 不执行 FOR UPDATE。抢占失败时只复用已提交的活动任务，绝不补派。
        await db.rollback()
        current = await editable_source(db, actor, sourceId)
        if current.status == "CONNECTED" and active_job(current, datetime.now(UTC)):
            return await source_view(db, current)
        raise conflict("JOB_CHANGED", "检索已结束或来源已变化，请刷新状态。") from None
    # In Arq mode the committed job_id is the durable outbox, even if Redis is down.
    if state.settings.retrieval_backend == "inline":
        background.add_task(
            retrieve, state.db.session_factory(), state.settings, row.id, row.job_id
        )
    return await source_view(db, row)


@router.post(
    "/sources:manual-paste",
    operation_id="pasteCandidate",
    status_code=201,
    summary="粘贴文本生成候选",
)
async def paste(req: Paste, actor: Actor, db: Database, key: OperationKey):
    receipt = await reserve(db, actor.user_id, key, "paste", req)
    if receipt.result is not None:
        return receipt.result
    duplicate = await db.scalar(
        select(Candidate.id)
        .where(
            Candidate.user_id == actor.user_id,
            Candidate.original_text == req.text,
            Candidate.source_type == "MANUAL",
        )
        .limit(1)
    )
    row = Candidate(
        user_id=actor.user_id,
        source_type="MANUAL",
        original_text=req.text,
        fields={"title": req.title or req.text.splitlines()[0][:200]},
        candidate_type="SUSPECTED_DUPLICATE" if duplicate else "NEW",
        status="NEEDS_REVIEW" if duplicate else "PENDING",
    )
    db.add(row)
    await db.flush()
    return await finish(db, receipt, project(row))


@router.post("/timetable:import", operation_id="importTimetable", summary="预览或确认 CSV 课表候选")
async def timetable(req: Timetable, actor: Actor, db: Database):
    records = parse_timetable(req.csv_text)
    if not req.confirm:
        return {
            "confirmed": False,
            "items": [r.fields.model_dump(mode="json", by_alias=True) for r in records],
        }
    try:
        rows = await ingest(db, actor.user_id, "TIMETABLE", req.calendar_id, records)
        await db.commit()
    except (IntegrityError, StaleDataError) as exc:
        raise conflict("VERSION_CONFLICT", "课表正在更新，请重试。") from exc
    return {"confirmed": True, "items": [project(row) for row in rows]}


@router.get(
    "/candidates",
    operation_id="listCandidates",
    summary="筛选和分页查询本人候选",
    response_model=CandidatePage,
)
async def candidates(
    actor: Actor,
    db: Database,
    status: CandidateStatus | None = None,
    candidate_type: Annotated[CandidateType | None, Query(alias="type")] = None,
    sourceId: UUID | None = None,
    cursor: str | None = Query(None, min_length=1),
    limit: int = Query(50, ge=1, le=200),
):
    stmt = select(Candidate).where(Candidate.user_id == actor.user_id)
    for column, value in [
        (Candidate.status, status),
        (Candidate.candidate_type, candidate_type),
        (Candidate.source_connection_id, sourceId),
    ]:
        if value is not None:
            stmt = stmt.where(column == value)
    binding = {
        "user": str(actor.user_id),
        "status": status,
        "type": candidate_type,
        "source": str(sourceId),
    }
    if cursor:
        position = decode_cursor(cursor, expected=binding)
        try:
            stmt = stmt.where(Candidate.id < UUID(str(position["id"])))
        except (KeyError, ValueError) as exc:
            raise invalid_cursor() from exc
    rows = list(await db.scalars(stmt.order_by(Candidate.id.desc()).limit(limit + 1)))
    more = len(rows) > limit
    page = rows[:limit]
    return {
        "items": [project(item, detail=False) for item in page],
        "hasMore": more,
        "nextCursor": encode_cursor({**binding, "id": str(page[-1].id)}) if more else None,
    }


@router.get(
    "/candidates/{candidateId}",
    operation_id="getCandidate",
    summary="查看原文和字段差异",
    response_model=CandidateDetail,
)
async def detail(candidateId: UUID, actor: Actor, db: Database):
    return project(await owned(db, Candidate, actor.user_id, candidateId))


async def review(db: Database, actor: Actor, identifier: UUID, key: UUID, req: Review):
    receipt = await reserve(db, actor.user_id, key, f"{type(req).__name__}:{identifier}", req)
    if receipt.result is not None:
        if "sourceId" in receipt.result:
            # 忽略和逐字段确认的旧回执可能仍指向已删除的来源。
            current = await owned(db, Candidate, actor.user_id, identifier)
            result = {**receipt.result, "sourceId": current.source_connection_id}
            if current.source_type in ("CANVAS", "QQ", "WECHAT"):
                view = project(current)
                result.update(
                    sourceMessageId=view["sourceMessageId"], attachments=view["attachments"]
                )
                return scrub(result)
            return result
        return receipt.result
    row = await owned(db, Candidate, actor.user_id, identifier, lock=True)
    try:
        if isinstance(req, Acceptance):
            result = await accept(db, row, req)
        elif isinstance(req, Decisions):
            result = await decide(db, row, req)
        else:
            check_review(row, req.candidate_version)
            row.status = "IGNORED"
            await db.flush()
            result = project(row)
        return await finish(db, receipt, result)
    except (IntegrityError, StaleDataError) as exc:
        raise conflict("VERSION_CONFLICT", "该版本已被处理。") from exc


@router.post(
    "/candidates/{candidateId}:accept",
    operation_id="acceptCandidate",
    summary="将候选确认为任务或固定事件",
)
async def accept_candidate(
    candidateId: UUID, req: Acceptance, actor: Actor, db: Database, key: OperationKey
):
    return await review(db, actor, candidateId, key, req)


@router.post(
    "/candidates/{candidateId}:ignore", operation_id="ignoreCandidate", summary="忽略当前候选版本"
)
async def ignore_candidate(
    candidateId: UUID, req: Review, actor: Actor, db: Database, key: OperationKey
):
    return await review(db, actor, candidateId, key, req)


@router.post(
    "/candidates/{candidateId}/field-decisions",
    operation_id="decideCandidateFields",
    summary="逐字段接受或拒绝来源变化",
)
async def decide_fields(
    candidateId: UUID, req: Decisions, actor: Actor, db: Database, key: OperationKey
):
    return await review(db, actor, candidateId, key, req)
