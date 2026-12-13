"""SQLAlchemy 2.0 异步数据库基类、连接池生命周期与请求级会话依赖。

服务启动时，database.py 只创建一个全局的 AsyncEngine（数据库连接池）。
每当有一个 HTTP 请求进来，FastAPI 通过依赖注入 get_db_session
从连接池里为这一次请求单独分配一个 db_session。
请求处理结束时自动关闭，底层连接归还连接池；如果中途抛未捕获异常，自动 rollback()。
每个请求相互隔离，不会串数据。
"""

from __future__ import annotations

from collections.abc import AsyncIterator

from fastapi import Request
from sqlalchemy import MetaData, text
from sqlalchemy.exc import DBAPIError, OperationalError, TimeoutError
from sqlalchemy.ext.asyncio import (
    AsyncAttrs,
    AsyncEngine,
    AsyncSession,
    async_sessionmaker,
    create_async_engine,
)
from sqlalchemy.orm import DeclarativeBase

from kaixu_api.core.errors import service_unavailable

NAMING_CONVENTION: dict[str, str] = {
    "ix": "ix_%(column_0_label)s",
    "uq": "uq_%(table_name)s_%(column_0_name)s",
    "ck": "ck_%(table_name)s_%(constraint_name)s",
    "fk": "fk_%(table_name)s_%(column_0_name)s_%(referred_table_name)s",
    "pk": "pk_%(table_name)s",
}


class Base(AsyncAttrs, DeclarativeBase):
    """所有 ORM 模型共享的声明基类。"""

    metadata = MetaData(naming_convention=NAMING_CONVENTION)


class DatabaseManager:
    """管理异步引擎与会话工厂；应用服务层负责事务 commit/rollback，仓储层不自行 commit。"""

    def __init__(self, database_url: str | None, *, echo: bool = False) -> None:
        self._database_url = database_url
        self._echo = echo
        self._engine: AsyncEngine | None = None
        self._session_factory: async_sessionmaker[AsyncSession] | None = None

    @property
    def configured(self) -> bool:
        return bool(self._database_url)

    def init(self) -> None:
        if not self._database_url or self._engine is not None:
            return
        self._engine = create_async_engine(
            self._database_url,
            echo=self._echo,
            hide_parameters=True,
            pool_pre_ping=True,
        )
        self._session_factory = async_sessionmaker(
            bind=self._engine,
            class_=AsyncSession,
            expire_on_commit=False,
            autoflush=False,
        )

    async def dispose(self) -> None:
        if self._engine is not None:
            await self._engine.dispose()
            self._engine = None
            self._session_factory = None

    def session_factory(self) -> async_sessionmaker[AsyncSession]:
        if self._session_factory is None:
            raise RuntimeError("数据库未初始化，请先配置 KAIXU_DATABASE_URL。")
        return self._session_factory

    async def ping(self) -> bool:
        if self._engine is None:
            return False
        async with self._engine.connect() as conn:
            result = await conn.execute(text("SELECT 1"))
            return result.scalar_one() == 1


async def get_db_session(request: Request) -> AsyncIterator[AsyncSession]:
    """FastAPI 依赖：为单次请求提供未自动提交的 AsyncSession。"""
    db_manager: DatabaseManager = request.app.state.db
    if not db_manager.configured:
        raise service_unavailable("数据库尚未配置。")
    async with db_manager.session_factory()() as session:
        try:
            yield session
        except (DBAPIError, TimeoutError, OSError) as exc:
            await session.rollback()
            if (
                isinstance(exc, (OperationalError, TimeoutError, OSError))
                or (isinstance(exc, DBAPIError) and exc.connection_invalidated)
            ):
                raise service_unavailable("数据库暂不可用，请稍后重试。") from exc
            raise
        except Exception:
            await session.rollback()
            raise
