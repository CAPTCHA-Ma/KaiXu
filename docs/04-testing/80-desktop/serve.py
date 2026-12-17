"""Run with the pinned API's test dependencies. Both instances use a fresh private database."""
import asyncio
import logging
import tempfile
from pathlib import Path

import uvicorn
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
from sqlalchemy.ext.asyncio import create_async_engine

from kaixu_api.core.config import Settings
from kaixu_api.core.database import Base
from kaixu_api.main import create_app


async def serve(directory):
    key = Ed25519PrivateKey.generate()
    settings = Settings(
        env="test", debug=False, redis_url=None,
        database_url=f"sqlite+aiosqlite:///{directory / 'demo.db'}",
        argon2_time_cost=1, argon2_memory_cost=8192, argon2_parallelism=1,
        jwt_private_key=key.private_bytes(
            serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
            serialization.NoEncryption(),
        ).decode(),
        jwt_public_key=key.public_key().public_bytes(
            serialization.Encoding.PEM, serialization.PublicFormat.SubjectPublicKeyInfo,
        ).decode(),
    )
    engine = create_async_engine(settings.database_url)
    async with engine.begin() as connection:
        await connection.run_sync(Base.metadata.create_all)
    await engine.dispose()
    logging.disable(logging.CRITICAL)
    instances = [uvicorn.Server(uvicorn.Config(
        create_app(settings), host="127.0.0.1", port=port, access_log=False, log_config=None,
        timeout_keep_alive=65,
    )) for port in (58280, 58281)]
    servers = asyncio.gather(*(instance.serve() for instance in instances))
    while not all(instance.started for instance in instances):
        await asyncio.sleep(0.1)
    print("Ready on loopback 58280 and 58281", flush=True)
    try:
        while not Path("stop-80").exists():
            await asyncio.sleep(1)
    finally:
        for instance in instances:
            instance.should_exit = True
        await servers


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="kaixu-80-") as tmp:
        asyncio.run(serve(Path(tmp)))
