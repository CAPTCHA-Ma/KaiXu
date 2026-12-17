"""KaiXu API 入口。直接调用 Uvicorn CLI 时需另行指定空闲超时。"""

import argparse
import os

import uvicorn

from kaixu_api.core.config import get_settings

KEEP_ALIVE_SECONDS = 65


def main(argv=None):
    settings = get_settings()
    parser = argparse.ArgumentParser(description="启动 KaiXu API")
    parser.add_argument("--host", default=settings.host)
    parser.add_argument("--port", type=int, default=settings.port)
    parser.add_argument("--reload", action="store_true")
    parser.add_argument(
        "--timeout-keep-alive",
        type=int,
        default=os.environ.get("UVICORN_TIMEOUT_KEEP_ALIVE", KEEP_ALIVE_SECONDS),
    )
    args = parser.parse_args(argv)
    if args.timeout_keep_alive < KEEP_ALIVE_SECONDS:
        parser.error(f"--timeout-keep-alive 至少为 {KEEP_ALIVE_SECONDS} 秒")
    uvicorn.run("kaixu_api.main:app", access_log=False, **vars(args))


if __name__ == "__main__":
    main()
