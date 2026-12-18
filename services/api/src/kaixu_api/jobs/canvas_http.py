"""Canvas 签名和授权只用于传输，禁止 HTTPX 的请求行和底层响应头调试日志。"""

import logging
import math
import re
from contextlib import contextmanager
from contextvars import ContextVar
from datetime import UTC, datetime
from email.utils import parsedate_to_datetime

from kaixu_api.core.errors import AppError

_private = ContextVar("private_canvas_request", default=False)


def _public_record(_record):
    return not _private.get()


@contextmanager
def private_canvas_request():
    # 只影响当前请求上下文，不切换进程日志级别或修改别的协程的日志。
    for name in ("httpx", "httpcore.http11", "httpcore.http2", "httpcore.connection"):
        logging.getLogger(name).addFilter(_public_record)
    token = _private.set(True)
    try:
        yield
    finally:
        _private.reset(token)


RATE_MESSAGE = "来源请求过于频繁，请稍后重试。"


def retry_seconds(response) -> int | None:
    values = response.headers.get_list("retry-after")
    if len(values) != 1:
        return None
    value = values[0].strip()
    if re.fullmatch(r"[0-9]{1,10}", value):
        seconds = int(value)
    else:
        try:
            stamp = parsedate_to_datetime(value)
            seconds = math.ceil((stamp - datetime.now(UTC)).total_seconds())
        except (ValueError, TypeError, OverflowError, IndexError):
            return None
    return min(seconds, 86400) if seconds > 0 else None


def rate_limited(response) -> AppError:
    seconds = retry_seconds(response)
    return AppError(
        status_code=429,
        code="SOURCE_RATE_LIMITED",
        title="Source rate limited",
        detail=RATE_MESSAGE,
        headers={"Retry-After": str(seconds)} if seconds else None,
    )
