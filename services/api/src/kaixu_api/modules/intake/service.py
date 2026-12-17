"""候选的归并、确认、字段级更新和课表预览。"""

import csv
import hashlib
import io
import json
from uuid import UUID

from pydantic import ValidationError
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.ids import generate_uuid7
from kaixu_api.core.online import conflict, missing
from kaixu_api.core.pagination import to_shanghai
from kaixu_api.jobs.simulator import is_simulated
from kaixu_api.modules.intake.models import Candidate, Source
from kaixu_api.modules.intake.schemas import Acceptance, Decisions, SourceRecord
from kaixu_api.modules.scheduling.schemas import FixedEventCreateFields, FixedEventPatchFields
from kaixu_api.modules.scheduling.service import SchedulingService
from kaixu_api.modules.tasks.schemas import TaskCreateFields, TaskPatchFields
from kaixu_api.modules.tasks.service import TaskService
from kaixu_api.modules.workspaces.service import validation_error


def source_record_key(row: Candidate) -> str | None:
    if row.external_record_id is None:
        return None
    identity = [str(row.user_id), row.source_type, row.external_account_id, row.external_record_id]
    return hashlib.sha256(json.dumps(identity, separators=(",", ":")).encode()).hexdigest()


def project(row: Candidate, *, detail: bool = True):
    fields = row.fields.copy()
    metadata = fields.get("_kaixu_intake")
    if isinstance(metadata, dict) and metadata.get("schema") == "intake-v1":
        del fields["_kaixu_intake"]
    else:
        metadata = {}
    result = {
        "id": row.id,
        "candidateId": row.id,
        "candidateVersion": row.version,
        "isTest": is_simulated(row.external_account_id),
        "sourceId": row.source_connection_id,
        "sourceType": row.source_type,
        "sourceRecordId": row.external_record_id,
        "sourceRecordKey": source_record_key(row),
        "groupId": metadata.get("groupId"),
        "senderId": metadata.get("senderId"),
        "senderName": metadata.get("senderName"),
        "occurredAt": metadata.get("occurredAt"),
        "occurredDate": metadata.get("occurredDate"),
        "receivedAt": to_shanghai(row.created_at),
        "attachments": metadata.get("attachments", []),
        "sourceVersion": row.source_version,
        "type": row.candidate_type,
        "status": row.status,
        "title": row.fields["title"],
        "version": row.version,
        "targetTaskId": row.target_task_id,
        "targetEventId": row.target_event_id,
    }
    if detail:
        result.update(originalText=row.original_text, fields=fields, fieldChanges=row.field_changes)
    return result


async def owned(
    db: AsyncSession,
    model: type[Source] | type[Candidate],
    user: UUID,
    identifier: UUID,
    *,
    lock: bool = False,
):
    stmt = select(model).where(model.user_id == user, model.id == identifier)
    if lock:
        stmt = stmt.with_for_update().execution_options(populate_existing=True)
    row = await db.scalar(stmt)
    if row is None:
        raise missing()
    return row


def parse_timetable(data: str) -> list[SourceRecord]:
    rows = csv.DictReader(io.StringIO(data.lstrip("\ufeff")), strict=True)
    items = []
    seen = set()
    try:
        if not {"recordId", "title", "startsAt", "endsAt"}.issubset(rows.fieldnames or []):
            raise ValueError
        for row in rows:
            identifier = row.pop("recordId").strip()
            if identifier in seen or len(items) >= 500 or None in row:
                raise ValueError
            seen.add(identifier)
            version = hashlib.sha256(str(sorted(row.items())).encode()).hexdigest()
            record = SourceRecord(recordId=identifier, version=version, fields=row)
            if (
                not isinstance(record.fields, FixedEventCreateFields)
                or record.fields.ends_at <= record.fields.starts_at
            ):
                raise ValueError
            items.append(record)
    except (ValueError, AttributeError, csv.Error) as exc:
        raise validation_error(
            "csvText", f"请检查 CSV 第 {rows.line_num} 行、时间范围及记录 ID。"
        ) from exc
    if not items:
        raise validation_error("csvText", "课表不能为空。")
    return items


async def ingest(
    db: AsyncSession,
    user: UUID,
    source_type: str,
    account: str,
    records: list[SourceRecord],
    source_id: UUID | None = None,
) -> list[Candidate]:
    result = []
    for record in records:
        same_record = select(Candidate).where(
            Candidate.user_id == user,
            Candidate.source_type == source_type,
            Candidate.external_account_id == account,
            Candidate.external_record_id == record.record_id,
        )
        history = list(
            await db.scalars(same_record.order_by(Candidate.created_at.desc()).with_for_update())
        )
        known = next((item for item in history if item.source_version == record.version), None)
        if known:
            # 同账号重建连接，仅重关联本次实际读到的版本，保留原审核状态及目标。
            if source_id is not None and known.source_connection_id is None:
                known.source_connection_id = source_id
            result.append(known)
            continue
        fields = record.fields.model_dump(
            mode="json", by_alias=True, exclude_unset=True, exclude={"workspace_id"}
        )
        if source_id:
            for attr, key in (
                ("starts_at", "startsAt"),
                ("ends_at", "endsAt"),
                ("deadline_at", "deadlineAt"),
            ):
                value = to_shanghai(getattr(record.fields, attr, None))
                if value is not None:
                    fields[key] = value.isoformat()
        # 仅保留在服务端 JSON 中，不能参与目标事项的字段比较或写入。
        occurred = to_shanghai(record.occurred_at)
        metadata = {
            "schema": "intake-v1",
            "groupId": record.group_id,
            "senderId": record.sender_id,
            "senderName": record.sender_name,
            "occurredAt": occurred.isoformat() if occurred else None,
            "occurredDate": record.occurred_date.isoformat() if record.occurred_date else None,
            "attachments": [item.model_dump(by_alias=True) for item in record.attachments],
        }
        candidate = Candidate(
            user_id=user,
            source_connection_id=source_id,
            source_type=source_type,
            external_account_id=account,
            external_record_id=record.record_id,
            source_version=record.version,
            original_text=record.original_text,
            fields={**fields, "_kaixu_intake": metadata} if source_id else fields,
        )
        accepted = next((item for item in history if item.status == "ACCEPTED"), None)
        for item in history:
            if item.status in ("PENDING", "NEEDS_REVIEW"):
                item.status = "SUPERSEDED"
        if accepted:
            candidate.candidate_type = "FIELD_CHANGE"
            candidate.status = "NEEDS_REVIEW"
            candidate.target_task_id = accepted.target_task_id
            candidate.target_event_id = accepted.target_event_id
            candidate.field_changes = [
                {"field": key, "before": accepted.fields.get(key), "after": value}
                for key, value in fields.items()
                if accepted.fields.get(key) != value
            ]
            if not candidate.field_changes:
                candidate.status = "IGNORED"
        db.add(candidate)
        await db.flush()
        result.append(candidate)
    return result


def check_review(row: Candidate, version: int):
    if row.version != version:
        raise conflict("VERSION_CONFLICT", "候选版本已变化，请重新读取。")
    if row.status not in ("PENDING", "NEEDS_REVIEW"):
        raise conflict("INVALID_STATE", "候选已处理或已有更新版本。")


async def accept(db: AsyncSession, row: Candidate, req: Acceptance) -> dict:
    check_review(row, req.candidate_version)
    if row.candidate_type == "FIELD_CHANGE":
        raise conflict("DUPLICATE_SOURCE_RECORD", "已有正式事项，请逐字段确认变更。")
    data = {**req.fields, "workspaceId": req.workspace_id}
    identifier = generate_uuid7()
    try:
        if req.target_type == "TASK":
            fields = TaskCreateFields.model_validate(data)
            target = await TaskService(db).create(
                user_id=row.user_id, task_id=identifier, fields=fields
            )
            row.target_task_id = target.id
        else:
            fields = FixedEventCreateFields.model_validate(data)
            target = await SchedulingService(db).create_event(
                user_id=row.user_id, event_id=identifier, fields=fields
            )
            row.target_event_id = target.id
    except ValidationError as exc:
        raise validation_error("fields", "请核对所选事项的标题、日期和字段。") from exc
    row.status = "ACCEPTED"
    await db.flush()
    return {
        "candidate": {"id": row.id, "version": row.version, "status": row.status},
        req.target_type.lower(): {"id": target.id, "version": target.version},
    }


async def decide(db: AsyncSession, row: Candidate, req: Decisions):
    check_review(row, req.candidate_version)
    expected = {change["field"] for change in row.field_changes}
    if row.candidate_type != "FIELD_CHANGE" or set(req.decisions) != expected:
        raise validation_error("decisions", "请为每个变更字段选择接受或拒绝。")
    changes = {
        name: row.fields[name] for name, choice in req.decisions.items() if choice == "ACCEPT"
    }
    if not changes:
        row.status = "IGNORED"
    else:
        try:
            if row.target_task_id:
                await TaskService(db).update(
                    user_id=row.user_id,
                    task_id=row.target_task_id,
                    base_version=req.target_version,
                    fields=TaskPatchFields.model_validate(changes),
                )
            elif row.target_event_id:
                await SchedulingService(db).update_event(
                    user_id=row.user_id,
                    event_id=row.target_event_id,
                    base_version=req.target_version,
                    fields=FixedEventPatchFields.model_validate(changes),
                )
            else:
                raise missing()
        except ValidationError as exc:
            raise validation_error("decisions", "所选字段不适用于当前目标。") from exc
        previous = await db.scalar(
            select(Candidate)
            .where(
                Candidate.user_id == row.user_id,
                Candidate.source_type == row.source_type,
                Candidate.external_account_id == row.external_account_id,
                Candidate.external_record_id == row.external_record_id,
                Candidate.status == "ACCEPTED",
            )
            .with_for_update()
        )
        if previous is None:
            raise conflict("VERSION_CONFLICT", "原事项已变化。")
        previous.status = "SUPERSEDED"
        await db.flush()
        row.status = "ACCEPTED"
    await db.flush()
    return project(row)
