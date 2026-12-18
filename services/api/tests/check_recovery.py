"""Opt-in drill: uv run --locked pytest -qs tests/check_recovery.py"""

import asyncio
import secrets
import subprocess
import sys
from uuid import uuid4

import httpx
import pytest
from botocore.exceptions import BotoCoreError, ClientError
from sqlalchemy import text
from test_attachment_versions import keyed, ticket, upload
from test_attachment_versions import shared as shared

from kaixu_api.core.config import Settings
from kaixu_api.main import create_app
from kaixu_api.modules.resources.objects import client
from kaixu_api.recovery import backup, restore


@pytest.fixture
async def api_app(monkeypatch):
    password = secrets.token_hex(24)
    monkeypatch.setenv("DRILL_PASSWORD", password)
    compose = [
        "docker",
        "compose",
        "-p",
        "kaixu-drill-" + uuid4().hex[:12],
        "-f",
        "../../infra/compose.recovery.yml",
    ]

    def run(*args):
        return subprocess.check_output([*compose, *args], text=True).strip()

    def port(service, internal):
        return run("port", service, str(internal)).rsplit(":", 1)[1]

    try:
        run("up", "-d", "--wait")
        url = f"postgresql+asyncpg://postgres:{password}@127.0.0.1:{port('postgres', 5432)}/kaixu"
        env = {
            "KAIXU_DATABASE_URL": url,
            "KAIXU_REDIS_URL": f"redis://127.0.0.1:{port('redis', 6379)}/0",
            "KAIXU_ENV": "test",
            "KAIXU_RETRIEVAL_BACKEND": "arq",
            "KAIXU_TEST_SOURCE_ENABLED": "true",
            "KAIXU_S3_ENDPOINT": f"http://127.0.0.1:{port('objects', 8333)}",
            "KAIXU_S3_BUCKET": "drill-source",
            "KAIXU_S3_REGION": "us-east-1",
            "AWS_ACCESS_KEY_ID": "drill",
            "AWS_SECRET_ACCESS_KEY": password,
            "AWS_REQUEST_CHECKSUM_CALCULATION": "when_required",
        }
        for key, value in env.items():
            monkeypatch.setenv(key, value)
        subprocess.run([sys.executable, "-m", "alembic", "upgrade", "head"], check=True)
        settings = Settings(_env_file=None)
        with client(settings) as storage:
            async with asyncio.timeout(60):
                while True:
                    try:
                        storage.create_bucket(Bucket=settings.s3_bucket)
                        break
                    except (BotoCoreError, ClientError):
                        await asyncio.sleep(1)
        app = create_app(settings)
        async with app.router.lifespan_context(app):
            app.state.container = run("ps", "-q", "postgres")
            yield app
    finally:
        run("down", "-v", "--remove-orphans")


async def test_recovery(api_app, api_client, shared, tmp_path):
    owner, member, _, path = shared
    auth = owner["headers"]
    root = "/api/v1/sources"
    source = await api_client.post(
        root,
        headers=auth,
        json={
            "sourceType": "CANVAS",
            "externalAccountId": "kaixu-test:recovery",
            "displayName": "drill",
        },
    )
    assert source.status_code == 201
    url = root + "/" + source.json()["id"]
    queued = await api_client.post(url + ":retrieve", headers=keyed(auth))
    assert queued.status_code == 202 and queued.json()["jobStatus"] == "RUNNING"
    # The request is durable before a worker or even an Arq queue exists.
    worker = subprocess.Popen([sys.executable, "-m", "kaixu_api.jobs.worker"])
    try:
        async with asyncio.timeout(40):
            while True:
                assert worker.poll() is None
                status = (await api_client.get(url + "/status", headers=auth)).json()
                if status["jobStatus"] != "RUNNING":
                    assert status["lastSuccessAt"] and status["jobStatus"] == "IDLE"
                    break
                await asyncio.sleep(1)
    finally:
        worker.terminate()
        worker.wait(timeout=10)
    print("PASS independent Arq worker consumed committed job")
    item = await upload(api_client, path, keyed(auth), b"original")
    await upload(api_client, path, keyed(auth), b"newer")
    restored = await api_client.post(path + "/1:restore", headers=keyed(auth))
    assert restored.status_code == 200 and restored.json()["versionNo"] == 3
    h = member["headers"]
    for version in (item, restored.json()):
        assert (
            await api_client.get(await ticket(api_client, h, version), headers=h)
        ).content == b"original"
    settings = api_app.state.settings
    async with api_app.state.db.session_factory()() as db:
        key = await db.scalar(text("SELECT object_key FROM resource_attachment LIMIT 1"))
    async with httpx.AsyncClient(trust_env=False) as anonymous:
        url = f"{settings.s3_endpoint}/{settings.s3_bucket}/{key}"
        assert (await anonymous.get(url)).status_code == 403
    print("PASS private S3 upload, anonymous access denied, member download and version restore")
    container = api_app.state.container
    folder = tmp_path / "backup"
    await backup(folder, settings, container)
    blob = folder / "0.blob"
    data = blob.read_bytes()
    blob.write_bytes(b"corrupt")
    with pytest.raises(ValueError, match="integrity"):
        await restore(folder, settings, container)
    blob.write_bytes(data)
    name, bucket = await restore(folder, settings, container)
    replica = create_app(
        settings.model_copy(
            update={
                "database_url": settings.database_url.rsplit("/", 1)[0] + "/" + name,
                "s3_bucket": bucket,
            }
        )
    )
    async with replica.router.lifespan_context(replica):
        async with replica.state.db.session_factory()() as db:
            assert await db.scalar(text("SELECT count(*) FROM intake_candidate")) > 0
            assert (
                await db.scalar(
                    text(
                        "SELECT count(*) FROM resource_attachment "
                        "WHERE data IS NULL AND object_key IS NOT NULL"
                    )
                )
                == 3
            )
            assert (
                await db.scalar(
                    text(
                        "SELECT count(*) FROM resource r JOIN resource_attachment a "
                        "ON r.current_attachment_id=a.id WHERE a.version_no=3"
                    )
                )
                == 1
            )
        async with httpx.AsyncClient(
            transport=httpx.ASGITransport(app=replica), base_url="http://restored"
        ) as restored_client:
            login = await restored_client.post(
                "/api/v1/auth/login",
                json={
                    "email": member["user"]["email"],
                    "password": "StrongPassword123!",
                    "deviceId": str(uuid4()),
                },
            )
            assert login.status_code == 200
            headers = {"Authorization": "Bearer " + login.json()["accessToken"]}
            link = await ticket(restored_client, headers, restored.json())
            assert (await restored_client.get(link, headers=headers)).content == b"original"
    print("PASS corrupt archive rejected, isolated restore, login and member download")
