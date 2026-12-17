"""Canvas 签名和授权只用于传输，禁止 HTTPX 的请求行和底层响应头调试日志。"""

import logging
from contextlib import contextmanager
from contextvars import ContextVar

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
