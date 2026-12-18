"""Windows only. Run with the fixed API's venv, from a fresh checkout of services/api."""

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

import httpx
import uvicorn
from sqlalchemy import select
from sqlalchemy.ext.asyncio import create_async_engine

from kaixu_api.core.config import Settings
from kaixu_api.core.database import Base
from kaixu_api.local_bridge.app import create_bridge
from kaixu_api.local_bridge.protocol import SHANGHAI
from kaixu_api.main import create_app
from kaixu_api.modules.identity.models import AppUser
from kaixu_api.modules.intake.models import Candidate, Credential, Source


SAMPLE = b"synthetic"
SHA = hashlib.sha256(SAMPLE).hexdigest()
STAMP = datetime.now(SHANGHAI).replace(microsecond=0) - timedelta(minutes=1)


def upstream(request):
    """Intercept every outgoing provider request in-process. No live upstreams."""
    path = request.url.path
    if request.url.host == "canvas.example" and request.method == "GET":
        course = {"id": 101, "name": "示例课程"}
        if path == "/api/v1/courses":
            return httpx.Response(200, json=[course])
        if path == "/api/v1/courses/101":
            return httpx.Response(200, json=course)
        if path.endswith("/assignments"):
            return httpx.Response(200, json=[{
                "id": 1, "name": "附件作业",
                "description": '<p>请下载 <a href="/courses/101/files/42?verifier=EXAMPLE">练习.txt</a></p>',
            }])
        if path == "/api/v1/courses/101/files/42":
            assert request.headers.get("authorization", "").startswith("Bearer ")
            return httpx.Response(200, json={
                "id": 42, "display_name": "练习.txt", "size": len(SAMPLE),
                "url": "https://canvas.example/files/42/download?verifier=EXAMPLE",
            })
        if path == "/files/42/download":
            assert "authorization" not in request.headers
            return httpx.Response(200, content=SAMPLE)
        if path.endswith("/quizzes") or path.endswith("/announcements"):
            return httpx.Response(403)
    raise AssertionError("Unexpected provider request")


def local_setup(root, token):
    cache, output = root / "cache", root / "out"
    cache.mkdir()
    output.mkdir()
    (cache / "wechat.txt").write_bytes(SAMPLE)
    export = root / "wechat.json"
    export.write_text(json.dumps({
        "format": "kaixu-wechat-v1", "accountId": "demo",
        "groups": [{"groupId": "g1", "groupName": "课程讨论",
                    "members": [{"username": "u1", "nickname": "示例甲"}],
                    "messages": [{
                        "messageId": "m1", "senderId": "u1", "senderName": "示例甲",
                        "occurredAt": STAMP.isoformat(), "text": "微信 提交说明\n请查阅练习。",
                        "attachments": [{"sourceAttachmentId": "f1", "fileName": "wechat.txt",
                                         "sizeBytes": len(SAMPLE), "sha256": SHA}],
                    }]}],
    }), encoding="utf-8")
    return create_bridge({
        "KAIXU_BRIDGE_TOKEN": token,
        "KAIXU_WECHAT_EXPORT": str(export), "KAIXU_WECHAT_CACHE": str(cache),
        "KAIXU_RECEIVE_DIR": str(output),
    })


async def run(root):
    url = "sqlite+aiosqlite:///" + (root / "test.db").as_posix()
    settings = Settings(
        _env_file=None, env="test", database_url=url, redis_url=None,
        test_source_enabled=False, source_endpoints={}, canvas_base_url="https://canvas.example",
        credential_master_key=base64.b64encode(secrets.token_bytes(32)).decode(),
        debug=False, argon2_time_cost=1, argon2_memory_cost=8192,
    )
    # Earlier DDL requires PostgreSQL (pgcrypto). 0015 is data-only, with the 0014 schema.
    engine = create_async_engine(url)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    await engine.dispose()
    for action, version in (("stamp", "0014_attachment_restored_from"), ("upgrade", "0015_scrub_source_content")):
        subprocess.run(
            [sys.executable, "-m", "alembic", action, version], check=True,
            env=dict(os.environ, KAIXU_ENV="test", KAIXU_DATABASE_URL=url),
        )
    with sqlite3.connect(root / "test.db") as conn:
        version, = conn.execute("select version_num from alembic_version").fetchone()
    conn.close()
    assert version.startswith("0015_")
    print("Isolated migration:", version, flush=True)
    api = create_app(settings)
    history = None
    deletions = []

    # The desktop registers the sole synthetic account, logs out and then signs in.
    # Seed legacy data directly in this disposable database before that login.
    @api.middleware("http")
    async def seed_on_login(request, call_next):
        nonlocal history
        if history is None and request.url.path == "/api/v1/auth/login":
            async with api.state.db.session_factory().begin() as db:
                owner = (await db.execute(select(AppUser.id))).scalar_one()
                source = Source(user_id=owner, source_type="QQ", display_name="往期课程群",
                                external_account_id="sample",
                                scope={"groupIds": ["g1"], "memberIds": ["u1"], "days": ["7"]})
                db.add(source)
                await db.flush()
                db.add(Credential(source_connection_id=source.id, nonce=b"synthetic", ciphertext=b"opaque"))
                identity = json.dumps(["g1", "m1"]).encode()
                candidate = Candidate(
                    user_id=owner, source_type="QQ", source_connection_id=source.id,
                    external_record_id="message:" + hashlib.sha256(identity).hexdigest(),
                    external_account_id="sample", original_text="周五提交报告。请查阅附件。",
                    fields={"title": "往期实验安排", "_kaixu_intake": {
                        "schema": "intake-v1", "groupId": "g1", "sourceMessageId": "m1", "senderId": "u1",
                        "senderName": "示例甲", "occurredAt": STAMP.isoformat(),
                        "attachments": [{"sourceAttachmentId": "f1", "fileName": "往期练习.pdf",
                                         "contentType": "application/pdf", "sizeBytes": 123}],
                    }},
                )
                db.add(candidate)
                await db.flush()
                history = (source.id, candidate.id)
        response = await call_next(request)
        if request.method == "DELETE":
            deletions.append((request.url.path, response.status_code))
        return response

    token = secrets.token_urlsafe(32)
    bridge = local_setup(root, token)
    paths = []

    async def checked_bridge(scope, receive, send):
        if scope["type"] == "http":
            paths.append(scope["path"])
        await bridge(scope, receive, send)

    client = Path(__file__).resolve().parents[3] / "apps/client"
    servers, tasks = [], []
    ports = []
    try:
        for app in (checked_bridge, api):
            # The OS owns port allocation. Never contact an existing bridge or API.
            sock = socket.socket()
            sock.bind(("127.0.0.1", 0))
            ports.append(sock.getsockname()[1])
            server = uvicorn.Server(
                uvicorn.Config(app, access_log=False, log_level="warning", timeout_keep_alive=65)
            )
            servers.append(server)
            tasks.append(asyncio.create_task(server.serve(sockets=[sock])))
        async with asyncio.timeout(30):
            while not all(s.started for s in servers):
                await asyncio.sleep(0.1)
        local_port, api_port = ports
        assert 17881 not in ports
        env = dict(os.environ, KAIXU_DISCOVERY_LIVE="true", KAIXU_BRIDGE_TOKEN=token,
                   KAIXU_ISOLATED_API_PORT=str(api_port), KAIXU_ISOLATED_BRIDGE_PORT=str(local_port),
                   KAIXU_API_URL=f"http://127.0.0.1:{api_port}/api/v1")
        command = [str(client / "gradlew.bat"), "--offline", "--console=plain", "--max-workers=1",
                   "--build-cache", "-PjbrHome=" + env["JBR_HOME"],
                   "-PdesktopOnly=true", ":desktopApp:test", "--rerun",
                   "--tests", "*SourceSidebarTest.fixedBackendAndBridge"]
        link = os.link
        blocked = False

        def fail_one_link(src, dst, *args, **kwargs):
            nonlocal blocked
            if not blocked and Path(dst) == root / "out" / "wechat.txt":
                blocked = True
                raise OSError("synthetic volume without hard links")
            return link(src, dst, *args, **kwargs)

        # Change only the expected loopback port in this test process, retaining the Host check.
        with patch("kaixu_api.local_bridge.app.HOST", f"127.0.0.1:{local_port}"), patch.object(
            os, "link", fail_one_link
        ):
            await asyncio.to_thread(subprocess.run, command, cwd=client, env=env, check=True)
        assert blocked
        assert paths and all(path.startswith("/v1/WECHAT/") for path in paths)
        assert history is not None
        assert deletions == [(f"/api/v1/sources/{history[0]}", 204)]
        async with api.state.db.session_factory().begin() as db:
            assert await db.get(Source, history[0]) is None
            item = await db.get(Candidate, history[1])
            assert item.source_connection_id is None and item.source_type == "QQ"
            assert item.original_text == "周五提交报告。请查阅附件。"
        assert sorted(p.name for p in (root / "out").iterdir()) == ["wechat.txt"]
        assert all(file.read_bytes() == SAMPLE for file in (root / "out").iterdir())
        print("Verified detached history, WeChat-only bridge traffic, file content and failed link recovery.")
    finally:
        for server in servers:
            server.should_exit = True
        await asyncio.gather(*tasks)


if __name__ == "__main__":
    logging.disable(logging.INFO)
    http_client = httpx.AsyncClient
    with tempfile.TemporaryDirectory(prefix="k81-preview-") as temp, patch.object(
        httpx, "AsyncClient", lambda **kw: http_client(transport=httpx.MockTransport(upstream), **kw)
    ):
        asyncio.run(run(Path(temp)))
