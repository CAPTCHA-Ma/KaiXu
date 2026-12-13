"""RFC 9562 UUIDv7 生成器（时间有序，适配 PostgreSQL 主键与客户端跨端主键）。"""

from __future__ import annotations

import secrets
import time
import uuid


def generate_uuid7() -> uuid.UUID:
    """生成符合 RFC 9562 的 UUIDv7（48 位毫秒时间戳 + 74 位随机数）。"""
    timestamp_ms = time.time_ns() // 1_000_000
    rand_a = secrets.randbits(12)
    rand_b = secrets.randbits(62)

    value = (timestamp_ms & 0xFFFFFFFFFFFF) << 80
    value |= 0x7 << 76  # version 7
    value |= rand_a << 64
    value |= 0b10 << 62  # RFC 4122/9562 variant
    value |= rand_b
    return uuid.UUID(int=value)
