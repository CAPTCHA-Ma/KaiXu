"""仅在固定后端的独立测试环境运行。全新临时 SQLite，无真实上游。"""

import asyncio
import os
import tempfile
from pathlib import Path

import uvicorn
from sqlalchemy.ext.asyncio import create_async_engine

from kaixu_api.core.config import Settings
from kaixu_api.core.database import Base
from kaixu_api.main import create_app


async def run():
    with tempfile.TemporaryDirectory(prefix="k81-") as temp:
        url = "sqlite+aiosqlite:///" + (Path(temp) / "test.db").as_posix()
        settings = Settings(
            _env_file=None, env="test", database_url=url, redis_url=None,
            test_source_enabled=os.environ.get("KAIXU_TEST_SOURCE_ENABLED") == "true",
            source_endpoints={}, canvas_base_url=None, qq_event_endpoint=None,
            debug=False, argon2_time_cost=1, argon2_memory_cost=8192,
        )
        app = create_app(settings)
        engine = create_async_engine(url)
        async with engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)
        await engine.dispose()
        config = uvicorn.Config(
            app, host="127.0.0.1", port=58181, access_log=False, timeout_keep_alive=65
        )
        await uvicorn.Server(config).serve()


if __name__ == "__main__":
    asyncio.run(run())
