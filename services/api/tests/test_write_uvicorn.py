"""真实回环连接。KX_TEST_FULL_IDLE=1 使用部署时长，CI 缩短空闲等待。"""

import asyncio
import base64
import json
import os
import secrets
import socket
from contextlib import AsyncExitStack
from datetime import UTC, datetime, timedelta
from pathlib import Path
from uuid import uuid4

import httpx
import pytest
import uvicorn

from kaixu_api.__main__ import KEEP_ALIVE_SECONDS, main

API = "/api/v1"
SOURCES = API + "/sources"
EXAMPLES = Path(__file__).parents[3] / "contracts/examples/81-local-bridge.json"
FULL_IDLE = os.getenv("KX_TEST_FULL_IDLE") == "1"


def key():
    return {"Idempotency-Key": str(uuid4())}


def test_launcher_precedence(monkeypatch):
    calls = []
    monkeypatch.setattr(uvicorn, "run", lambda app, **kw: calls.append((app, kw)))
    monkeypatch.delenv("UVICORN_TIMEOUT_KEEP_ALIVE", raising=False)
    main([])
    assert calls[0][0] == "kaixu_api.main:app"
    assert calls[0][1]["timeout_keep_alive"] == KEEP_ALIVE_SECONDS == 65
    monkeypatch.setenv("UVICORN_TIMEOUT_KEEP_ALIVE", "72")
    main([])
    assert calls[-1][1]["timeout_keep_alive"] == 72
    main(["--timeout-keep-alive", "80", "--reload"])
    assert calls[-1][1]["timeout_keep_alive"] == 80 and calls[-1][1]["reload"]
    with pytest.raises(SystemExit):
        main(["--timeout-keep-alive", "5"])
    assert len(calls) == 3


@pytest.fixture
async def writes(api_app, api_client, register_user):
    headers = (await register_user("writes@example.com"))["headers"]
    api_app.state.settings.credential_master_key = base64.b64encode(
        secrets.token_bytes(32)
    ).decode()
    api_client.headers.update(headers)
    source = {"sourceType": "CANVAS", "externalAccountId": "demo", "displayName": "demo"}
    canvas = (await api_client.post(SOURCES, json=source)).json()["id"]
    examples = json.loads(EXAMPLES.read_text("utf8"))
    local = (await api_client.post(SOURCES, json=examples["create"])).json()["id"]
    wid = str(uuid4())
    ws = f"{API}/workspaces/{wid}"
    created = await api_client.post(
        API + "/workspaces", headers=key(), json={"id": wid, "kind": "PROJECT", "name": "demo"}
    )
    assert created.status_code == 201
    confirmed = await api_client.post(
        ws + ":confirm-sharing", headers=key(), json={"baseVersion": 1, "revision": "1"}
    )
    assert confirmed.status_code == 200
    batch = examples["ingest"]["request"]
    batch["records"][0]["occurredAt"] = (datetime.now(UTC) - timedelta(minutes=1)).isoformat()
    return headers, f"{SOURCES}/{canvas}", f"{SOURCES}/{local}:ingest", ws + "/invitations", batch


async def test_reuse_reconnect_and_lost_response(api_app, writes):
    headers, canvas, ingest, invites, batch = writes
    idle = KEEP_ALIVE_SECONDS if FULL_IDLE else 3
    release = asyncio.Event()
    patch_count = 0

    async def app(scope, receive, send):
        nonlocal patch_count
        if scope["method"] == "PATCH":
            patch_count += 1

        async def transmit(message):
            if message["type"] == "http.response.start" and (b"x-hold", b"1") in scope["headers"]:
                # 应用已提交。模拟收不到成功响应，禁止对无回执的 PATCH 自动重发。
                await release.wait()
            await send(message)

        await api_app(scope, receive, transmit)

    server = uvicorn.Server(
        uvicorn.Config(
            app,
            lifespan="off",
            proxy_headers=False,
            log_config=None,
            access_log=False,
            timeout_keep_alive=idle,
        )
    )
    sock = socket.socket()
    async with AsyncExitStack() as stack:
        stack.enter_context(sock)
        sock.bind(("127.0.0.1", 0))
        url = "http://127.0.0.1:" + str(sock.getsockname()[1])
        task = asyncio.create_task(server.serve(sockets=[sock]))
        try:
            async with asyncio.timeout(10):
                while not server.started:
                    await asyncio.sleep(0.01)
            clients = [
                await stack.enter_async_context(
                    httpx.AsyncClient(
                        base_url=url,
                        headers=headers,
                        trust_env=False,
                        timeout=10,
                        limits=httpx.Limits(keepalive_expiry=idle + 30),
                    )
                )
                for _ in range(3)
            ]
            a, b, c = clients
            warmed = [await client.get(SOURCES) for client in clients]
            assert all(r.status_code == 200 for r in warmed)
            await asyncio.sleep(6 if FULL_IDLE else 0.1)
            batch_key, invite_key = key(), key()
            first = [
                await a.patch(canvas, json={"credential": secrets.token_urlsafe()}),
                await b.post(ingest, headers=batch_key, json=batch),
                await c.post(invites, headers=invite_key, json={}),
            ]
            assert [r.status_code for r in first] == [200, 200, 201]
            assert first[0].json()["hasCredential"] and first[0].json()["version"] == 2
            for old, current in zip(warmed, first, strict=True):
                assert current.extensions["network_stream"] is old.extensions["network_stream"]
            await asyncio.sleep(idle + 1)
            # 新 PATCH 是新用户操作。两个 POST 重放原键、原参数。
            second = [
                await a.patch(canvas, json={"credential": secrets.token_urlsafe()}),
                await b.post(ingest, headers=batch_key, json=batch),
                await c.post(invites, headers=invite_key, json={}),
            ]
            assert [r.status_code for r in second] == [200, 200, 200]
            for old, current in zip(first, second, strict=True):
                assert current.extensions["network_stream"] is not old.extensions["network_stream"]
            assert second[0].json()["version"] == 3
            assert second[1].json() == first[1].json()
            assert second[2].json()["invitationId"] == first[2].json()["invitationId"]
            assert "token" not in second[2].json()
            assert len((await c.get(invites)).json()["items"]) == 1
            assert len((await b.get(API + "/candidates")).json()["items"]) == 1
            with pytest.raises(httpx.ReadTimeout):
                await a.patch(
                    canvas,
                    headers={"X-Hold": "1"},
                    json={"credential": secrets.token_urlsafe()},
                    timeout=httpx.Timeout(10, read=0.8),
                )
            release.set()
            assert (await a.get(canvas + "/status")).json()["version"] == 4
            assert patch_count == 3
        finally:
            release.set()
            server.should_exit = True
            await asyncio.wait_for(task, 10)
