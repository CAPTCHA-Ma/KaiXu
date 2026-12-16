"""真实 TCP/HTTP 回环，合成来源和独立临时库，不依赖外部服务。"""

import asyncio
import os
import socket
from uuid import uuid4

import httpx
import pytest
import uvicorn

from kaixu_api.jobs import retrieve

SOURCES = "/api/v1/sources"
IDLE_SECONDS = int(os.environ.get("KX_TEST_IDLE_SECONDS", "2"))


@pytest.fixture
async def live(api_app, register_user, monkeypatch):
    api_app.state.settings.test_source_enabled = True
    headers = (await register_user("loopback@example.com"))["headers"]
    release = asyncio.Event()
    calls = []
    simulate = retrieve.simulate

    async def slow(scope):
        calls.append(1)
        await release.wait()
        return await simulate(scope)

    monkeypatch.setattr(retrieve, "simulate", slow)

    async def app(scope, receive, send):
        # 在服务端已经决定返回 202 后阻塞响应，让真实客户端发生读取超时。
        async def transmit(message):
            if message["type"] == "http.response.start" and message["status"] == 202:
                if (b"x-test-delay", b"1") in scope["headers"]:
                    await release.wait()
            await send(message)

        await api_app(scope, receive, transmit)

    config = uvicorn.Config(
        app,
        lifespan="off",
        access_log=False,
        log_config=None,
        proxy_headers=False,
        timeout_keep_alive=5 if IDLE_SECONDS > 5 else 1,
    )
    server = uvicorn.Server(config)
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        url = "http://127.0.0.1:" + str(sock.getsockname()[1])
        task = asyncio.create_task(server.serve(sockets=[sock]))
        try:
            async with asyncio.timeout(5):
                while not server.started:
                    await asyncio.sleep(0.01)
            async with httpx.AsyncClient(
                base_url=url,
                trust_env=False,
                headers=headers,
                limits=httpx.Limits(keepalive_expiry=60),
            ) as client:
                response = await client.post(
                    SOURCES,
                    json={
                        "sourceType": "CANVAS",
                        "externalAccountId": "kaixu-test:tcp",
                        "displayName": "loopback",
                    },
                )
                assert response.status_code == 201
                yield client, SOURCES + "/" + response.json()["id"], release, calls
        finally:
            release.set()
            server.should_exit = True
            await asyncio.wait_for(task, 10)


async def finished(client, path):
    async with asyncio.timeout(5):
        while True:
            response = await client.get(path + "/status")
            state = response.json()
            if state["jobStatus"] != "RUNNING":
                assert state["jobId"] is None and state["jobStatus"] == "IDLE"
                assert state["lastSuccessAt"]
                return response
            await asyncio.sleep(0.02)


async def test_repeat_idle_and_same_key(live):
    client, path, release, calls = live
    headers = {"Idempotency-Key": str(uuid4())}

    async def click():
        response = await client.post(path + ":retrieve", headers=headers)
        assert response.status_code == 202 and response.json()["jobStatus"] == "RUNNING"
        return response

    first = (await click()).json()["jobId"]
    assert first and (await click()).json()["jobId"] == first
    release.set()
    await finished(client, path)
    second = (await click()).json()["jobId"]
    previous = await finished(client, path)
    await asyncio.sleep(IDLE_SECONDS)
    third = await click()
    assert third.extensions["network_stream"] is not previous.extensions["network_stream"]
    assert len({first, second, third.json()["jobId"]}) == 3
    await finished(client, path)
    assert len(calls) == 3
    assert len((await client.get("/api/v1/candidates")).json()["items"]) == 1


async def test_parallel_first_click(live):
    client, path, release, calls = live
    responses = await asyncio.gather(*(client.post(path + ":retrieve") for _ in range(4)))
    assert [response.status_code for response in responses] == [202] * 4
    assert len({response.json()["jobId"] for response in responses}) == 1
    release.set()
    await finished(client, path)
    assert len(calls) == 1


async def test_lost_response_reconcile(live):
    client, path, release, calls = live
    with pytest.raises(httpx.ReadTimeout):
        await client.post(
            path + ":retrieve", headers={"X-Test-Delay": "1"}, timeout=httpx.Timeout(5, read=0.5)
        )
    running = (await client.get(path + "/status")).json()
    assert running["jobStatus"] == "RUNNING" and running["jobId"]
    release.set()
    await finished(client, path)
    assert len(calls) == 1
