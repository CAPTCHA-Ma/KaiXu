"""Run the desktop smoke test against this checkout's disposable, loopback-only API."""

import asyncio
import logging
import os
import socket
import subprocess
import sys
import tempfile
from pathlib import Path

import uvicorn
from kaixu_api.core.config import Settings
from kaixu_api.core.database import Base
from kaixu_api.main import create_app
from sqlalchemy.ext.asyncio import create_async_engine


async def verify(folder: Path) -> None:
    url = f"sqlite+aiosqlite:///{folder / 'smoke.db'}"
    app = create_app(
        Settings(env="test", database_url=url, redis_url=None, debug=False)
    )
    logging.disable(logging.CRITICAL)
    engine = create_async_engine(url)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    await engine.dispose()

    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        port = listener.getsockname()[1]
        server = uvicorn.Server(
            uvicorn.Config(app, access_log=False, log_level="critical", timeout_keep_alive=65)
        )
        serving = asyncio.create_task(server.serve(sockets=[listener]))
        try:
            while not server.started:
                if serving.done():
                    await serving
                    raise RuntimeError("Test API failed to start")
                await asyncio.sleep(0.05)
            client = Path(__file__).resolve().parents[1] / "apps" / "client"
            wrapper = client / ("gradlew.bat" if os.name == "nt" else "gradlew")
            await asyncio.to_thread(
                subprocess.run,
                [
                    str(wrapper),
                    *sys.argv[1:],
                    "--console=plain",
                    "--max-workers=1",
                    "-PdesktopOnly=true",
                    *(
                        [f"-PjbrHome={os.environ['JBR_HOME']}"]
                        if os.getenv("JBR_HOME")
                        else []
                    ),
                    f"-PsyncTestPort={port}",
                    ":desktopApp:verifyWorkspaceSync",
                    ":desktopApp:verifyWindowsWrites",
                ],
                cwd=client,
                check=True,
            )
        finally:
            server.should_exit = True
            await serving


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="kaixu-workspace-") as directory:
        asyncio.run(verify(Path(directory)))
