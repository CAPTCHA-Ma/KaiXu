"""本机接口不接收外部地址、目录或凭据。"""

import hashlib
import hmac
import json
from datetime import datetime, timedelta
from typing import Annotated
from uuid import UUID
from zoneinfo import ZoneInfo

from pydantic import BaseModel, ConfigDict, Field, StrictBool, field_validator, model_validator
from pydantic.alias_generators import to_camel

SHANGHAI = ZoneInfo("Asia/Shanghai")
HOST = "127.0.0.1:17881"
TEXT = {
    "SOURCE_NOT_CONFIGURED": "请配置本机授权接口、凭据或接收目录后重试。",
    "SOURCE_AUTH_FAILED": "请检查本机微信登录状态并刷新只读导出。",
    "SOURCE_BLOCKED": "只读接口、导出或下载控件不可用。请提供获准的只读导出或手动缓存文件。",
    "SOURCE_UNAVAILABLE": "本机接口暂不可达，请检查进程和端口后重试。",
    "FORBIDDEN": "仅允许回环同源调用。",
    "UNEXPECTED_AUTHORIZATION": "不要发送 KaiXu 登录凭据。",
    "SOURCE_SCOPE_MISMATCH": "账号或群成员已变化，请刷新后重新选择。",
    "VALIDATION_FAILED": "请检查操作、选择范围、时间窗与分页参数。",
    "FILE_INVALID": "文件名、大小或摘要无效，未接收。",
    "FILE_AMBIGUOUS": "文件无法唯一匹配，请核对缓存。",
    "FILE_MISSING": "没有可读取的匹配文件，请先手动下载到授权缓存。",
    "FILE_EXPIRED": "文件已过期，请重新获取。",
    "FILE_EXISTS": "目标中已有同名文件，未覆盖。",
    "CANCELLED": "操作已取消。",
    "NOT_FOUND": "请求的接口未启用或不存在。",
    "SOURCE_RATE_LIMITED": "实验性只读刷新冷却中，请稍后再试。",
}


class Failure(Exception):
    def __init__(self, code="SOURCE_BLOCKED", status=503, headers=None):
        self.status = status
        self.body = {"code": code, "detail": TEXT[code]}
        self.headers = dict(headers) if headers else {}
        super().__init__(code)


def mismatch():
    return Failure("SOURCE_SCOPE_MISMATCH", 403)


Id = Annotated[str, Field(min_length=1, max_length=256, pattern=r"^[^\x00-\x1f/\\]+$")]


class Command(BaseModel):
    model_config = ConfigDict(extra="forbid", alias_generator=to_camel)
    request_id: UUID


class Paged(Command):
    account_id: Id
    cursor: str | None = Field(None, max_length=150)
    limit: int = Field(50, ge=1, le=200, strict=True)


class Groups(Paged):
    query: str = Field("", max_length=256)


class Members(Groups):
    group_id: Id


class Selection(Command):
    account_id: Id
    group_id: Id
    member_ids: list[Id] = Field(min_length=1, max_length=200)
    days: int = Field(7, ge=1, le=90, strict=True)

    @field_validator("member_ids")
    @classmethod
    def unique(cls, ids):
        if len(ids) != len(set(ids)):
            raise ValueError
        return ids

    def window(self):
        end = datetime.now(SHANGHAI)
        return end - timedelta(days=self.days), end


class Messages(Selection, Paged):
    # 显式传入的空列表仍不合法。全群选择不能用于 receive。
    member_ids: list[Id] = Field(default_factory=list, min_length=1, max_length=200)
    all_members: StrictBool = False

    @model_validator(mode="after")
    def explicit_scope(self):
        if "all_members" in self.model_fields_set and not self.all_members:
            raise ValueError("omit allMembers for member selection")
        if self.all_members == bool(self.member_ids):
            raise ValueError("select exactly one member scope")
        return self


class Receive(Selection):
    message_id: Id
    source_attachment_id: Id
    allow_ui_download: StrictBool = False


ACTIONS = {
    "status": Command,
    "groups": Groups,
    "members": Members,
    "messages": Messages,
    "receive": Receive,
    "cancel": Command,
}


def page(platform, cmd, items, secret):
    # 绑定来源、筛选和内容快照；上游翻页时内容变化须从头刷新。
    binding = [
        platform,
        type(cmd).__name__,
        cmd.model_dump(exclude={"request_id", "cursor"}),
        items,
    ]
    digest = hmac.digest(secret, json.dumps(binding, sort_keys=True).encode(), "sha256")

    def sign(offset):
        return f"{offset}." + hmac.digest(digest, str(offset).encode(), "sha256").hex()

    offset = 0
    if cmd.cursor is not None:
        prefix = cmd.cursor.split(".")[0]
        if not cmd.cursor.isascii() or not prefix.isdigit():
            raise Failure("VALIDATION_FAILED", 400)
        offset = int(prefix)
        if not hmac.compare_digest(cmd.cursor, sign(offset)):
            raise Failure("VALIDATION_FAILED", 400)
    end = offset + cmd.limit
    return {
        "items": items[offset:end],
        "hasMore": end < len(items),
        "nextCursor": sign(end) if end < len(items) else None,
    }


def unique_rows(rows, key):
    result = {}
    for item in rows:
        value = item[key]
        if not value or result.setdefault(value, item) != item:
            raise Failure()
    return list(result.values())


def file_id(raw):
    # 只读分享使用稳定摘要作为标识。
    return hashlib.sha256(str(raw).encode()).hexdigest()


def member(identifier, nickname, *, card=None, role=None, remark=None, username=None):
    return {
        "memberId": str(identifier),
        "nickname": nickname or str(identifier),
        "card": card,
        "role": role,
        "username": username,
        "remark": remark,
    }
