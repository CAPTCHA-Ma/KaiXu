"""在临时 SQLite 或已迁移的独立 K11_TEST_DATABASE_URL 上核验附件版本。"""

import asyncio
import os
from contextlib import asynccontextmanager
from datetime import UTC, datetime, timedelta
from hashlib import sha256
from uuid import UUID, uuid4

import httpx
import pytest
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import create_async_engine

from kaixu_api.core.config import Settings
from kaixu_api.core.database import Base
from kaixu_api.core.online import OnlineReceipt
from kaixu_api.main import create_app
from kaixu_api.modules.resources import attachments
from kaixu_api.modules.resources.models import Attachment, Resource

BASE = "/api/v1"


@pytest.fixture
async def api_app(tmp_path):
    # 两台实例仅共享数据库与部署签名密钥。外部库必须已经过真实 Alembic 迁移。
    url = os.environ.get("K11_TEST_DATABASE_URL")
    if not url:
        url = f"sqlite+aiosqlite:///{tmp_path / 'attachments.db'}"
        engine = create_async_engine(url)
        async with engine.begin() as conn:
            await conn.run_sync(Base.metadata.create_all)
        await engine.dispose()
    key = Ed25519PrivateKey.generate()
    settings = Settings(
        env="test",
        database_url=url,
        redis_url=None,
        argon2_time_cost=1,
        argon2_memory_cost=8192,
        argon2_parallelism=1,
        jwt_private_key=key.private_bytes(
            serialization.Encoding.PEM,
            serialization.PrivateFormat.PKCS8,
            serialization.NoEncryption(),
        ).decode(),
        jwt_public_key=key.public_key()
        .public_bytes(
            serialization.Encoding.PEM,
            serialization.PublicFormat.SubjectPublicKeyInfo,
        )
        .decode(),
    )
    app = create_app(settings)
    async with app.router.lifespan_context(app):
        yield app


@asynccontextmanager
async def another_instance(settings):
    app = create_app(settings)
    async with (
        app.router.lifespan_context(app),
        httpx.AsyncClient(
            transport=httpx.ASGITransport(app=app), base_url="http://another"
        ) as client,
    ):
        yield client


def keyed(headers):
    return {**headers, "Idempotency-Key": str(uuid4())}


def metadata(data):
    return {
        "fileName": "笔记.txt",
        "contentType": "text/plain",
        "sizeBytes": len(data),
        "sha256": sha256(data).hexdigest(),
    }


@pytest.fixture
async def shared(api_client, register_user):
    owner = await register_user(f"{uuid4()}@example.com", "所有者")
    member = await register_user(f"{uuid4()}@example.com", "协作者")
    wid, rid = str(uuid4()), str(uuid4())
    h = owner["headers"]
    ws = f"{BASE}/workspaces/{wid}"
    created = await api_client.post(
        f"{BASE}/workspaces",
        headers=keyed(h),
        json={"id": wid, "kind": "PROJECT", "name": "资料项目"},
    )
    assert created.status_code == 201
    assert (
        await api_client.post(
            f"{ws}:confirm-sharing", headers=keyed(h), json={"baseVersion": 1, "revision": "1"}
        )
    ).status_code == 200
    invite = await api_client.post(f"{ws}/invitations", headers=keyed(h), json={})
    assert (
        await api_client.post(
            f"{BASE}/invitations:accept",
            headers=keyed(member["headers"]),
            json={"token": invite.json()["token"]},
        )
    ).status_code == 200
    response = await api_client.post(
        f"{ws}/resources",
        headers=keyed(h),
        json={"id": rid, "name": "共享笔记", "kind": "ATTACHMENT"},
    )
    assert response.status_code == 201
    return owner, member, wid, f"{BASE}/resources/{rid}/attachments"


async def upload(client, path, headers, data):
    presign = await client.post(path + ":presign", headers=headers, json=metadata(data))
    assert presign.status_code == 200, presign.text
    slot = presign.json()
    assert (await client.put(slot["uploadUrl"], headers=headers, content=data)).status_code == 204
    complete = await client.post(
        f"{path}/{slot['versionNo']}:complete",
        headers=headers,
        json={"attachmentId": slot["attachmentId"], "sha256": sha256(data).hexdigest()},
    )
    assert complete.status_code == 200, complete.text
    assert complete.json()["restoredFromVersionNo"] is None
    return complete.json()


async def ticket(client, headers, version):
    url = f"{BASE}/attachments/{version['attachmentId']}/download-url"
    result = await client.get(url, headers=headers)
    assert result.status_code == 200
    return result.json()["downloadUrl"]


async def test_concurrent_retry_expiry_size_and_interruption(api_app, api_client, shared):
    owner, member, _, path = shared
    h = owner["headers"]
    k = keyed(member["headers"])
    first = await upload(api_client, path, keyed(h), b"before")
    data = b"x" * 20_971_520
    body = metadata(data)
    url = path + ":presign"
    oversized = await api_client.post(
        url, headers=keyed(h), json={**body, "sizeBytes": len(data) + 1}
    )
    assert oversized.status_code == 413 and oversized.json()["code"] == "FILE_TOO_LARGE"
    async with another_instance(api_app.state.settings) as second:
        a, b = await asyncio.gather(
            *(c.post(url, headers=k, json=body) for c in (api_client, second))
        )
        assert a.status_code == b.status_code == 200
        slot = a.json()
        assert slot["attachmentId"] == b.json()["attachmentId"]
        assert slot["versionNo"] == b.json()["nextVersionNo"] == 2
        bad = await second.post(url, headers=k, json={**body, "fileName": "another.txt"})
        assert (bad.status_code, bad.json()["code"]) == (409, "OPERATION_ID_REUSED")
        failed = await second.put(slot["uploadUrl"], headers=k, content=data[:5])
        assert failed.status_code == 409
        too_big = await second.put(slot["uploadUrl"], headers=k, content=data + b"!")
        assert too_big.status_code == 413
        done = {"attachmentId": slot["attachmentId"], "sha256": body["sha256"]}
        assert (await second.post(path + "/2:complete", headers=k, json=done)).status_code == 409
        assert (await second.get(path, headers=h)).json()["items"] == [first]
        async with api_app.state.db.session_factory()() as db:
            pending = await db.get(Attachment, UUID(slot["attachmentId"]))
            pending.expires_at = datetime.now(UTC) - timedelta(seconds=10)
            await db.commit()
        renewed = (await second.post(url, headers=k, json=body)).json()
        assert renewed["attachmentId"] == slot["attachmentId"]
        assert (await second.put(renewed["uploadUrl"], headers=k, content=data)).status_code == 204
        responses = await asyncio.gather(
            *(c.post(path + "/2:complete", headers=k, json=done) for c in (api_client, second))
        )
        assert responses[0].status_code == responses[1].status_code == 200
        assert responses[0].json() == responses[1].json()
        assert responses[0].json()["sizeBytes"] == 20_971_520
        replay = (await second.post(url, headers=k, json=body)).json()
        assert replay["attachmentId"] == slot["attachmentId"]
        assert replay["versionNo"] == 2
        resource = (await second.get(path.removesuffix("/attachments"), headers=h)).json()
        assert resource["version"] == 3 and resource["currentAttachmentId"] == slot["attachmentId"]
        async with api_app.state.db.session_factory()() as db:
            assert (
                await db.scalar(
                    select(func.count())
                    .select_from(Attachment)
                    .where(Attachment.resource_id == UUID(resource["id"]))
                )
                == 2
            )


async def test_restore_rollback_history_and_revoked_tickets(
    api_app, api_client, shared, monkeypatch
):
    owner, member, wid, path = shared
    h, m = owner["headers"], member["headers"]
    first = await upload(api_client, path, keyed(h), b"one")
    upload_key = keyed(m)
    restore_key = keyed(m)
    async with another_instance(api_app.state.settings) as other:
        second = await upload(other, path, upload_key, b"two")
        before = (await other.get(path, headers=m)).json()
        assert before["currentAttachmentId"] == second["attachmentId"]
        assert before["items"][1] == {**first, "isCurrent": False}
        download = await ticket(other, m, first)
        assert (await api_client.get(download, headers=m)).content == b"one"

    async with another_instance(api_app.state.settings) as other:
        restore = path + "/1:restore"
        original_publish = attachments.publish

        async def fail_after_flush(db, resource, row, user):
            await original_publish(db, resource, row, user)
            await db.flush()
            raise RuntimeError("injected transaction failure")

        with monkeypatch.context() as patch:
            patch.setattr(attachments, "publish", fail_after_flush)
            with pytest.raises(RuntimeError, match="injected transaction failure"):
                await other.post(restore, headers=restore_key)
        assert (await api_client.get(path, headers=h)).json() == before
        async with api_app.state.db.session_factory()() as db:
            assert (
                await db.get(
                    OnlineReceipt,
                    (UUID(member["user"]["id"]), UUID(restore_key["Idempotency-Key"])),
                )
                is None
            )
        a, b = await asyncio.gather(
            *(c.post(restore, headers=restore_key) for c in (api_client, other))
        )
        assert a.status_code == b.status_code == 200
        third = a.json()
        assert third == b.json() and third["versionNo"] == 3
        assert third["restoredFromVersionNo"] == 1
        assert third["attachmentId"] != first["attachmentId"]
        history = (await other.get(path, headers=h)).json()
        assert history["currentAttachmentId"] == third["attachmentId"]
        scope = f"workspace:{wid}"
        scopes = await other.post(
            f"{BASE}/sync/scopes", headers=m, json={"knownScopeKeys": [scope]}
        )
        revision = next(s["revision"] for s in scopes.json()["scopes"] if s["scopeKey"] == scope)
        page = await other.get(
            f"{BASE}/sync/pull", headers=m, params={"scopeKey": scope, "revision": revision}
        )
        record = next(i["record"] for i in page.json()["items"] if i["entityType"] == "RESOURCE")
        assert record["createdBy"] == owner["user"]["id"]
        assert (
            record["linkedTaskIds"] == [] and record["currentAttachmentId"] == third["attachmentId"]
        )
        assert history["items"] == [
            third,
            {**second, "isCurrent": False},
            {**first, "isCurrent": False},
        ]
        for version, author, data in (
            (first, owner, b"one"),
            (second, member, b"two"),
            (third, member, b"one"),
        ):
            assert version["uploadedByUserId"] == author["user"]["id"]
            assert version["uploadedByDisplayName"] == author["user"]["displayName"]
            assert datetime.fromisoformat(version["createdAt"]).tzinfo
            assert version["createdAt"] == version["completedAt"]
            assert version["sha256"] == sha256(data).hexdigest() and version["sizeBytes"] == 3
            url = await ticket(api_client, h, version)
            assert (await other.get(url, headers=h)).content == data

        ws = f"{BASE}/workspaces/{wid}"
        members = (await other.get(ws + "/members", headers=h)).json()["items"]
        uid = member["user"]["id"]
        mid = next(item["membershipId"] for item in members if item["userId"] == uid)
        pending = (
            await other.post(path + ":presign", headers=keyed(m), json=metadata(b"four"))
        ).json()

        async def revoke_during_upload():
            yield b"fo"
            removed = await api_client.delete(
                f"{ws}/members/{uid}", headers=keyed(h), params={"membershipId": mid}
            )
            assert removed.status_code == 204
            yield b"ur"

        revoked = await other.put(pending["uploadUrl"], headers=m, content=revoke_during_upload())
        assert revoked.status_code == 403
        for request in (
            other.get(path, headers=m),
            other.get(download, headers=m),
            other.get(f"{BASE}/attachments/{first['attachmentId']}/download-url", headers=m),
            other.post(restore, headers=restore_key),
            other.post(restore, headers=keyed(m)),
            other.post(path + ":presign", headers=upload_key, json=metadata(b"two")),
            other.post(
                path + "/4:complete",
                headers=m,
                json={
                    "attachmentId": pending["attachmentId"],
                    "sha256": metadata(b"four")["sha256"],
                },
            ),
        ):
            denied = await request
            assert (denied.status_code, denied.json()["code"]) == (403, "MEMBERSHIP_REVOKED")
        assert (await other.get(path, headers=h)).json() == history
        assert (await other.get(await ticket(other, h, first), headers=h)).content == b"one"


async def test_preexisting_attachment_row(api_app, api_client, shared):
    owner, member, _, path = shared
    rid = UUID(path.split("/")[-2])
    data = b"before K11"
    timestamp = datetime(2026, 12, 10, 8, tzinfo=UTC)
    async with api_app.state.db.session_factory()() as db:
        old = Attachment(
            id=uuid4(),
            resource_id=rid,
            version_no=1,
            created_by=UUID(owner["user"]["id"]),
            data=data,
            file_name="original.txt",
            content_type="text/plain",
            size_bytes=len(data),
            sha256=sha256(data).hexdigest(),
            completed_at=timestamp,
            expires_at=timestamp,
        )
        db.add(old)
        resource = await db.get(Resource, rid)
        resource.current_attachment_id = old.id
        await db.commit()
    h = member["headers"]
    item = (await api_client.get(path, headers=h)).json()["items"][0]
    assert item["restoredFromVersionNo"] is None
    assert item["isCurrent"] and datetime.fromisoformat(item["createdAt"]) == timestamp
    assert item["uploadedByDisplayName"] == "所有者"
    assert (await api_client.get(await ticket(api_client, h, item), headers=h)).content == data
    key = keyed(h)
    second = (await api_client.post(path + "/1:restore", headers=key)).json()
    assert second["versionNo"] == 2 and second["restoredFromVersionNo"] == 1
    third = (await api_client.post(path + "/2:restore", headers=keyed(h))).json()
    assert third["versionNo"] == 3 and third["restoredFromVersionNo"] == 2
    replay = (await api_client.post(path + "/1:restore", headers=key)).json()
    assert replay == {**second, "isCurrent": False}
    wrong = await api_client.post(path + "/2:restore", headers=key)
    assert wrong.status_code == 409 and wrong.json()["code"] == "OPERATION_ID_REUSED"
    assert (await api_client.get(path, headers=h)).json()["items"] == [
        third,
        replay,
        {**item, "isCurrent": False},
    ]
    assert (await api_client.get(await ticket(api_client, h, third), headers=h)).content == data
