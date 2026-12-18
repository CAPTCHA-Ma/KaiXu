"""Default CI coverage without external Redis or S3."""

from io import BytesIO
from unittest.mock import AsyncMock

import pytest
from botocore.exceptions import EndpointConnectionError
from test_attachment_versions import keyed, ticket, upload
from test_attachment_versions import shared as shared

from kaixu_api.core.config import Settings
from kaixu_api.jobs.worker import dispatch, fetch_source
from kaixu_api.main import create_app
from kaixu_api.modules.resources import objects


def test_worker_requires_explicit_services():
    with pytest.raises(ValueError, match="Arq"):
        create_app(Settings(retrieval_backend="arq", redis_url=None, database_url=None))


async def test_durable_dispatch_and_cancellation(api_app, api_client, register_user):
    settings = api_app.state.settings
    settings.retrieval_backend = "arq"
    settings.test_source_enabled = True
    h = (await register_user("worker@example.test"))["headers"]
    root = "/api/v1/sources"
    result = await api_client.post(
        root,
        headers=h,
        json={
            "sourceType": "CANVAS",
            "externalAccountId": "kaixu-test:worker",
            "displayName": "demo",
        },
    )
    source = result.json()["id"]
    path = root + "/" + source
    job = (await api_client.post(path + ":retrieve", headers=keyed(h))).json()["jobId"]
    ctx = {
        "redis": AsyncMock(),
        "sessions": api_app.state.db.session_factory(),
        "settings": settings,
    }
    await dispatch(ctx)
    await dispatch(ctx)
    calls = ctx["redis"].enqueue_job.await_args_list
    assert len(calls) == 2 and calls[0] == calls[1]
    assert calls[0].args == ("fetch_source", source, job)
    assert calls[0].kwargs["_job_id"] == "source:" + job
    assert (await api_client.post(path + ":pause", headers=h)).status_code == 200
    await fetch_source(ctx, source, job)
    await dispatch(ctx)
    assert ctx["redis"].enqueue_job.await_count == 2
    assert (await api_client.get(path + "/status", headers=h)).json()["lastSuccessAt"] is None


async def test_s3_integrity_and_no_silent_fallback(api_app, api_client, shared, monkeypatch):
    from unittest.mock import Mock

    owner, member, _, path = shared
    h = owner["headers"]
    legacy = await upload(api_client, path, keyed(h), b"legacy")
    api_app.state.settings.s3_bucket = "isolated"
    storage = Mock()
    monkeypatch.setattr(objects.boto3, "client", lambda *args, **kwargs: storage)
    storage.get_object.side_effect = lambda **kw: {"Body": BytesIO(b"sample")}
    item = await upload(api_client, path, keyed(h), b"sample")
    assert storage.close.call_count == 2
    assert storage.put_object.call_args.kwargs["Key"].startswith(
        "attachments/" + item["attachmentId"] + "/"
    )
    url = await ticket(api_client, h, item)
    assert (await api_client.get(url, headers=h)).content == b"sample"
    assert (
        await api_client.get(await ticket(api_client, h, legacy), headers=h)
    ).content == b"legacy"
    storage.get_object.side_effect = lambda **kw: {"Body": BytesIO(b"broken")}
    assert (await api_client.get(url, headers=h)).status_code == 409
    storage.get_object.side_effect = EndpointConnectionError(endpoint_url="http://invalid")
    assert (await api_client.get(url, headers=h)).status_code == 503
    storage.get_object.reset_mock()
    other = await api_client.get(url, headers=member["headers"])
    assert other.status_code == 404
    storage.get_object.assert_not_called()


def test_upgrade_preserves_bytea_and_pending_jobs():
    from pathlib import Path
    from runpy import run_path

    import sqlalchemy as sa
    from alembic.migration import MigrationContext
    from alembic.operations import Operations

    path = Path(__file__).parents[1] / "migrations/versions/0018_attachment_object.py"
    with sa.create_engine("sqlite://").begin() as db:
        db.exec_driver_sql("CREATE TABLE resource_attachment(data BLOB)")
        db.exec_driver_sql("INSERT INTO resource_attachment VALUES (?)", (b"legacy",))
        db.exec_driver_sql(
            "CREATE TABLE source_connection(id INTEGER, queued_at TEXT, job_id TEXT)"
        )
        db.exec_driver_sql("INSERT INTO source_connection VALUES (1, 'now', 'pending')")
        with Operations.context(MigrationContext.configure(db)):
            run_path(str(path))["upgrade"]()
        assert db.exec_driver_sql("SELECT data, object_key FROM resource_attachment").one() == (
            b"legacy",
            None,
        )
        assert db.exec_driver_sql("SELECT job_id FROM source_connection").scalar() == "pending"
