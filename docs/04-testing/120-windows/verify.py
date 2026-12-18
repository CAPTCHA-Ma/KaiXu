"""Run in a disposable checkout of the pinned API, with PYTHONPATH pointing to its src directory."""
import asyncio
import base64
import hashlib
import json
import logging
import os
from pathlib import Path
import secrets
import socket
import sqlite3
import subprocess
import sys
import tempfile
from datetime import datetime, timedelta
from unittest.mock import patch
from uuid import uuid4

import httpx
import uvicorn
from sqlalchemy.ext.asyncio import create_async_engine

from kaixu_api.core.config import Settings
from kaixu_api.core.database import Base
from kaixu_api.local_bridge.app import create_bridge
from kaixu_api.local_bridge.protocol import SHANGHAI
from kaixu_api.main import create_app


def upstream(request):
    assert request.url.host == "canvas.example" and request.method == "GET"
    path = request.url.path
    metadata = {
        "id": 42, "course_id": 7, "display_name": "sample.pdf", "size": 4,
        "content-type": "application/pdf", "updated_at": "2026-12-18T12:00:00+08:00",
        "url": "https://canvas.example/files/42/download?verifier=synthetic",
    }
    if path == "/api/v1/courses/7":
        return httpx.Response(200, json={"id": 7, "name": "合成课程"})
    if path.endswith("/assignments"):
        return httpx.Response(200, json=[{"id": 1, "name": "练习"}])
    if path.endswith("/quizzes") or path.endswith("/announcements"):
        return httpx.Response(403)
    if path == "/api/v1/courses/7/files":
        return httpx.Response(200, json=[metadata])
    if path == "/api/v1/courses/7/files/42":
        return httpx.Response(200, json=metadata)
    if path == "/files/42/download":
        assert "authorization" not in request.headers
        return httpx.Response(200, content=b"test")
    raise AssertionError("Unexpected synthetic endpoint")


async def run(root):
    fixture = Path.cwd().parents[1] / "contracts/examples/120-workspace-source-feeds.json"
    samples = json.loads(fixture.read_text(encoding="utf-8"))["wechat"]
    url = "sqlite+aiosqlite:///" + (root / "test.db").as_posix()
    settings = Settings(
        _env_file=None, env="test", database_url=url, redis_url=None, test_source_enabled=False,
        source_endpoints={}, canvas_base_url="https://canvas.example",
        credential_master_key=base64.b64encode(secrets.token_bytes(32)).decode(),
        debug=False, argon2_time_cost=1, argon2_memory_cost=8192,
    )
    engine = create_async_engine(url)
    async with engine.begin() as connection:
        await connection.run_sync(Base.metadata.create_all)
    await engine.dispose()
    # Earlier migrations depend on PostgreSQL. Reconstruct 0015 in this temporary SQLite database.
    migration_env = dict(os.environ, KAIXU_ENV="test", KAIXU_DATABASE_URL=url)
    for args in (("stamp", "0016_canvas_observation"), ("downgrade", "0015_scrub_source_content"),
                 ("upgrade", "head"), ("current",)):
        subprocess.run([sys.executable, "-m", "alembic", *args], check=True, env=migration_env)
        db = sqlite3.connect(root / "test.db")
        try:
            revision, = db.execute("select version_num from alembic_version").fetchone()
            columns = {r[1] for r in db.execute("pragma table_info(source_connection)")}
            additions = {"canvas_observation", "retry_after_at"}
            if args[0] == "downgrade":
                assert revision == "0015_scrub_source_content" and not columns.intersection(additions)
            else:
                assert revision == "0016_canvas_observation" and columns.issuperset(additions)
        finally:
            db.close()
    api = create_app(settings)
    token = secrets.token_urlsafe(32)
    cache, out = root / "cache", root / "received"
    cache.mkdir()
    out.mkdir()
    (cache / "sample.pdf").write_bytes(b"test")
    export = root / "export.json"
    first, second = samples["sameSizeExports"]
    export.write_text(first["utf8NoNewline"], encoding="utf-8")
    bridge = create_bridge({
        "KAIXU_BRIDGE_TOKEN": token, "KAIXU_WECHAT_EXPORT": str(export),
        "KAIXU_WECHAT_CACHE": str(cache), "KAIXU_RECEIVE_DIR": str(out),
    })
    tasks, servers, ports = [], [], []
    client = Path(__file__).resolve().parents[3] / "apps/client"
    try:
        for app in (bridge, api):
            sock = socket.socket()
            sock.bind(("127.0.0.1", 0))
            ports.append(sock.getsockname()[1])
            server = uvicorn.Server(uvicorn.Config(app, access_log=False, log_level="warning"))
            servers.append(server)
            tasks.append(asyncio.create_task(server.serve(sockets=[sock])))
        async with asyncio.timeout(30):
            while not all(s.started for s in servers):
                await asyncio.sleep(0.1)
        local, remote = ports
        assert 17881 not in ports
        host = f"127.0.0.1:{local}"
        with patch("kaixu_api.local_bridge.app.HOST", host):
            async with httpx.AsyncClient(base_url=f"http://{host}/v1/WECHAT/", trust_env=False,
                                         headers={"X-KaiXu-Bridge-Token": token}) as loop:
                async def probe():
                    response = await loop.post("status", json={"requestId": str(uuid4())})
                    response.raise_for_status()
                    return response.json()["snapshotVersion"]

                assert await probe() == first["status200"]["snapshotVersion"]
                stamp = export.stat()
                replacement = root / "replacement.json"
                replacement.write_text(second["utf8NoNewline"], encoding="utf-8")
                assert stamp.st_size == replacement.stat().st_size
                os.utime(replacement, ns=(stamp.st_atime_ns, stamp.st_mtime_ns))
                replacement.replace(export)
                assert await probe() == second["status200"]["snapshotVersion"]
                for invalid in samples["invalid400"]:
                    request = {**samples["selected"], "requestId": str(uuid4())}
                    request.pop("memberIds")
                    response = await loop.post("messages", json={**request, **invalid})
                    assert response.status_code == 400
            export.write_text(json.dumps({
                "format": "kaixu-wechat-v1", "accountId": "10001",
                "groups": [{"groupId": "20002", "groupName": "第二群",
                            "members": [{"username": "30001", "nickname": "示例成员"}],
                            "messages": [{"messageId": "m1", "senderId": "30001", "senderName": "示例成员",
                                          "occurredAt": (datetime.now(SHANGHAI) - timedelta(minutes=1))
                                              .replace(microsecond=0).isoformat(), "text": "群消息",
                                          "attachments": [{"sourceAttachmentId": "f1", "fileName": "sample.pdf",
                                                           "sizeBytes": 4, "sha256": hashlib.sha256(b"test").hexdigest()}]}]}],
            }), encoding="utf-8")
            env = dict(os.environ, KAIXU_FEED_LIVE="true", KAIXU_FEED_FIXTURE=str(fixture),
                       KAIXU_BRIDGE_TOKEN=token, KAIXU_ISOLATED_API_PORT=str(remote),
                       KAIXU_ISOLATED_BRIDGE_PORT=str(local))
            command = [str(client / "gradlew.bat"), "--offline", "--console=plain", "--max-workers=1",
                       "-Pkotlin.compiler.execution.strategy=in-process",
                       "-Dorg.gradle.jvmargs=-Xmx1850m -XX:ActiveProcessorCount=3 -Dfile.encoding=UTF-8",
                       "--build-cache", "-PjbrHome=" + env["JBR_HOME"], "-PdesktopOnly=true",
                       ":desktopApp:test", "--rerun", "--tests", "*WorkspaceFeed*",
                       "--tests", "*ChatInboxTest", "--tests", "*ChatUiTest",
                       "--tests", "*SourceDiscoveryTest", "--tests", "*SourceRepositoryTest"]
            original = httpx.AsyncClient
            with patch.object(httpx, "AsyncClient", lambda **kw: original(transport=httpx.MockTransport(upstream), **kw)):
                await asyncio.to_thread(subprocess.run, command, cwd=client, env=env, check=True)
            assert (out / "sample.pdf").read_bytes() == b"test"
            print("Isolated desktop / API / bridge replay passed.")
    finally:
        for server in servers:
            server.should_exit = True
        await asyncio.gather(*tasks)


if __name__ == "__main__":
    logging.disable(logging.INFO)
    with tempfile.TemporaryDirectory(prefix="k120-windows-") as directory:
        asyncio.run(run(Path(directory)))
