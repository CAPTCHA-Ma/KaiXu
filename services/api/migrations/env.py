"""Alembic 异步迁移入口（forward-only 约定见系统架构设计）。"""

from __future__ import annotations

import asyncio
from logging.config import fileConfig

from alembic import context
from sqlalchemy import pool
from sqlalchemy.engine import Connection
from sqlalchemy.ext.asyncio import async_engine_from_config

from kaixu_api.core import audit as _audit_models  # noqa: F401
from kaixu_api.core import online as _online  # noqa: F401
from kaixu_api.core.config import get_settings
from kaixu_api.core.database import Base
from kaixu_api.modules.collaboration import models as _collaboration_models  # noqa: F401
from kaixu_api.modules.focus import models as _focus_models  # noqa: F401
from kaixu_api.modules.identity import models as _identity_models  # noqa: F401
from kaixu_api.modules.intake import models as _intake  # noqa: F401
from kaixu_api.modules.resources import models as _resource_models  # noqa: F401
from kaixu_api.modules.scheduling import models as _scheduling_models  # noqa: F401
from kaixu_api.modules.sync import models as _sync_models  # noqa: F401
from kaixu_api.modules.tasks import models as _task_models  # noqa: F401
from kaixu_api.modules.workspaces import models as _workspace_models  # noqa: F401

config = context.config

if config.config_file_name is not None:
    fileConfig(config.config_file_name)

target_metadata = Base.metadata


def _get_database_url() -> str:
    settings = get_settings()
    if not settings.database_url:
        raise RuntimeError(
            "未配置 KAIXU_DATABASE_URL，无法执行 Alembic 迁移。"
            "请参考 infra/env.example 设置环境变量。"
        )
    return settings.database_url


def run_migrations_offline() -> None:
    """离线模式：仅生成 SQL，不连数据库。"""
    context.configure(
        url=_get_database_url(),
        target_metadata=target_metadata,
        literal_binds=True,
        dialect_opts={"paramstyle": "named"},
        compare_type=True,
    )

    with context.begin_transaction():
        context.run_migrations()


def do_run_migrations(connection: Connection) -> None:
    context.configure(
        connection=connection,
        target_metadata=target_metadata,
        compare_type=True,
    )

    with context.begin_transaction():
        context.run_migrations()


async def run_async_migrations() -> None:
    section = config.get_section(config.config_ini_section, {})
    section["sqlalchemy.url"] = _get_database_url()
    connectable = async_engine_from_config(
        section,
        prefix="sqlalchemy.",
        poolclass=pool.NullPool,
    )

    async with connectable.connect() as connection:
        await connection.run_sync(do_run_migrations)

    await connectable.dispose()


def run_migrations_online() -> None:
    asyncio.run(run_async_migrations())


if context.is_offline_mode():
    run_migrations_offline()
else:
    run_migrations_online()
