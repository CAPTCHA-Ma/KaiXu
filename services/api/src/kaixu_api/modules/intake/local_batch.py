"""只接受桌面用户勾选后的最小记录。原始聊天、文件和本机凭据没有入参。"""

import hashlib
import json
import re
from datetime import datetime, timedelta
from typing import Annotated, Literal

from fastapi import Request
from pydantic import AwareDatetime, Field, StrictBool, field_validator, model_validator

from kaixu_api.core.errors import AppError
from kaixu_api.core.pagination import SHANGHAI_TZ
from kaixu_api.jobs.simulator import is_simulated
from kaixu_api.modules.intake.models import Source
from kaixu_api.modules.intake.schemas import AttachmentMetadata, Input, SourceRecord
from kaixu_api.modules.tasks.schemas import TIMESTAMP_PATTERN

Identifier = Annotated[str, Field(min_length=1, max_length=256, pattern=r"^[^\x00-\x1f/\\]+$")]


class Selected(Input):
    message_id: Identifier
    sender_id: Identifier
    sender_name: str = Field(min_length=1, max_length=256, pattern=r"^[^\x00-\x1f]+$")
    occurred_at: AwareDatetime
    title: str = Field(min_length=1, max_length=120, pattern=r"^[^\x00-\x1f]+$")
    attachments: list[AttachmentMetadata] = Field(default_factory=list, max_length=50)

    @field_validator("occurred_at", mode="before")
    @classmethod
    def timestamp(cls, value):
        if not isinstance(value, str) or not re.fullmatch(TIMESTAMP_PATTERN, value):
            raise ValueError
        return value

    @field_validator("attachments")
    @classmethod
    def metadata_only(cls, items):
        for item in items:
            if re.search(r"[/\\:\x00-\x1f]", item.file_name) or item.file_name in {".", ".."}:
                raise ValueError
            if item.source_attachment_id and re.search(
                r"[/\\\x00-\x1f]|://", item.source_attachment_id
            ):
                raise ValueError
            if item.content_type and not re.fullmatch(r"[\w.+-]+/[\w.+-]+", item.content_type):
                raise ValueError
        return items

    def to_record(self, group_id):
        identifier = json.dumps([group_id, self.message_id]).encode()
        payload = {
            "senderId": self.sender_id,
            "senderName": self.sender_name,
            "groupId": group_id,
            "fields": {"title": self.title},
            "originalText": self.title,
            "occurredAt": self.occurred_at.astimezone(SHANGHAI_TZ).isoformat(),
            "attachments": [a.model_dump(by_alias=True) for a in self.attachments],
        }
        return SourceRecord(
            recordId="message:" + hashlib.sha256(identifier).hexdigest(),
            version=hashlib.sha256(json.dumps(payload, sort_keys=True).encode()).hexdigest(),
            **payload,
        )


class LocalBatch(Input):
    source_type: Literal["WECHAT", "QQ"]
    external_account_id: Identifier
    group_id: Identifier
    days: int = Field(7, strict=True, ge=1, le=90)
    confirmed: StrictBool
    records: list[Selected] = Field(min_length=1, max_length=200)

    @model_validator(mode="after")
    def confirmed_unique(self):
        if not self.confirmed or len({r.message_id for r in self.records}) != len(self.records):
            raise ValueError
        return self

    def authorize(self, source: Source):
        scope = source.scope
        now = datetime.now(SHANGHAI_TZ)
        start = now - timedelta(days=self.days)
        members = set(scope.get("memberIds", []))
        if (
            is_simulated(source.external_account_id)
            or source.source_type != self.source_type
            or source.external_account_id != self.external_account_id
            or scope.get("groupIds") != [self.group_id]
            or scope.get("days", ["7"]) != [str(self.days)]
            or not 1 <= len(members) <= 200
            or any(
                r.sender_id not in members or not start <= r.occurred_at <= now
                for r in self.records
            )
        ):
            raise AppError(
                status_code=403,
                code="SOURCE_SCOPE_MISMATCH",
                title="Forbidden",
                detail="请重新核对账号、群、成员及时间范围。",
            )


def too_large():
    return AppError(
        status_code=413,
        code="SOURCE_LIMIT_EXCEEDED",
        title="Batch too large",
        detail="每批最多 200 条且不超过 2 MiB，请分批入箱。",
    )


def distinct_fields(pairs):
    values = dict(pairs)
    if len(values) != len(pairs):
        raise ValueError
    return values


async def read_batch(request: Request):
    data = bytearray()
    async for chunk in request.stream():
        if len(data) + len(chunk) > 2097152:
            raise too_large()
        data.extend(chunk)
    try:
        obj = json.loads(data.decode("utf-8"), object_pairs_hook=distinct_fields)
        if (
            isinstance(obj, dict)
            and isinstance(obj.get("records"), list)
            and len(obj["records"]) > 200
        ):
            raise too_large()
        batch = LocalBatch.model_validate(obj)
        return batch, [record.to_record(batch.group_id) for record in batch.records]
    except (ValueError, RecursionError):
        raise AppError(
            status_code=422,
            code="VALIDATION_FAILED",
            title="Invalid selection",
            detail="请确认勾选的记录、发送者、时刻、标题及附件元数据有效且不重复。",
        ) from None
