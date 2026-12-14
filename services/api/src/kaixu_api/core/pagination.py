"""不透明分页游标与 RFC 3339 时间输出工具。

游标只是服务端签发、客户端原样传回的位置标记：内部是 base64url(JSON)，
同时绑定账号与查询条件，换账号、换筛选条件或被篡改时统一返回 400 INVALID_CURSOR。
"""

from __future__ import annotations

import base64
import binascii
import json
from datetime import UTC, datetime
from typing import Any
from zoneinfo import ZoneInfo

from kaixu_api.core.errors import AppError

SHANGHAI_TZ = ZoneInfo("Asia/Shanghai")


def as_utc(dt: datetime) -> datetime:
    """SQLite 读回的是 naive 时间，统一视为 UTC。"""
    return dt.replace(tzinfo=UTC) if dt.tzinfo is None else dt.astimezone(UTC)


def to_shanghai(dt: datetime | None) -> datetime | None:
    """对外输出带 +08:00 偏移的时间戳（业务日历采用 Asia/Shanghai）。"""
    if dt is None:
        return None
    return as_utc(dt).astimezone(SHANGHAI_TZ)


def invalid_cursor() -> AppError:
    return AppError(
        status_code=400,
        code="INVALID_CURSOR",
        title="Invalid cursor",
        detail="分页游标无效或与当前查询不匹配，请从第一页重新获取。",
    )


def encode_cursor(payload: dict[str, Any]) -> str:
    raw = json.dumps(payload, separators=(",", ":"), sort_keys=True).encode("utf-8")
    return base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")


def decode_cursor(cursor: str, *, expected: dict[str, Any]) -> dict[str, Any]:
    """解码游标并校验绑定字段（账号、范围、筛选条件等）与本次请求一致。"""
    try:
        padded = cursor + "=" * (-len(cursor) % 4)
        data = json.loads(base64.urlsafe_b64decode(padded.encode("ascii")))
    except (ValueError, binascii.Error, UnicodeError) as exc:
        raise invalid_cursor() from exc
    if not isinstance(data, dict):
        raise invalid_cursor()
    for key, value in expected.items():
        if data.get(key) != value:
            raise invalid_cursor()
    return data
