"""Run with python -m kaixu_api.jobs.worker."""

import asyncio
import json
import sys
from uuid import UUID

from arq import cron
from arq.connections import RedisSettings
from arq.worker import Worker
from sqlalchemy import select

from kaixu_api.core.config import get_settings
from kaixu_api.core.database import DatabaseManager
from kaixu_api.jobs.retrieve import retrieve
from kaixu_api.modules.intake.models import Source
from kaixu_api.modules.intake.schemas import ACTIVE_SOURCE_TYPES

QUEUE = "kaixu:retrieval"


async def dispatch(ctx):
    """Rebuild missing Redis jobs from committed requests, including after a restart."""
    query = (
        select(Source.id, Source.job_id)
        .where(
            Source.job_id.is_not(None),
            Source.status == "CONNECTED",
            Source.source_type.in_(ACTIVE_SOURCE_TYPES),
        )
        .order_by(Source.queued_at, Source.id)
    )
    async with ctx["sessions"]() as db:
        rows = await db.stream(query.execution_options(yield_per=100))
        async for source_id, job_id in rows:
            await ctx["redis"].enqueue_job(
                "fetch_source",
                str(source_id),
                str(job_id),
                _job_id=f"source:{job_id}",
                _queue_name=QUEUE,
            )


async def fetch_source(ctx, source_id: str, job_id: str):
    await retrieve(ctx["sessions"], ctx["settings"], UUID(source_id), UUID(job_id))


def serialize(value):
    return json.dumps(value, default=lambda _: "worker failure").encode()


async def serve():
    from kaixu_api import main as _models  # noqa: F401  register all ORM tables

    settings = get_settings()
    if settings.retrieval_backend != "arq" or not settings.database_url or not settings.redis_url:
        raise ValueError("Set KAIXU_RETRIEVAL_BACKEND=arq, KAIXU_DATABASE_URL and KAIXU_REDIS_URL")
    db = DatabaseManager(settings.database_url)
    db.init()
    worker = Worker(
        [fetch_source],
        queue_name=QUEUE,
        redis_settings=RedisSettings.from_dsn(settings.redis_url),
        cron_jobs=[cron(dispatch, second=set(range(0, 60, 5)), run_at_startup=True)],
        ctx={"sessions": db.session_factory(), "settings": settings},
        max_jobs=8,
        job_timeout=180,
        keep_result=0,
        job_serializer=serialize,
        job_deserializer=json.loads,
        handle_signals=sys.platform != "win32",
    )
    try:
        await worker.async_run()
    finally:
        try:
            # Arq 0.28 close() uses SIGUSR1 when signal handlers are disabled.
            if sys.platform == "win32":
                if "redis" in worker.ctx:
                    await worker.pool.aclose(close_connection_pool=True)
            else:
                await worker.close()
        finally:
            await db.dispose()


if __name__ == "__main__":
    asyncio.run(serve())
