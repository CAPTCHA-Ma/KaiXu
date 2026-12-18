"""Private S3 objects. Only a verified, authorized attachment can be read."""

import asyncio
from contextlib import closing
from hashlib import sha256

import boto3
from botocore.config import Config
from botocore.exceptions import BotoCoreError, ClientError

from kaixu_api.core.errors import service_unavailable
from kaixu_api.core.online import conflict


def client(settings):
    return closing(
        boto3.client(
            "s3",
            endpoint_url=settings.s3_endpoint,
            region_name=settings.s3_region,
            config=Config(
                signature_version="s3v4",
                connect_timeout=3,
                read_timeout=15,
                retries={"max_attempts": 2},
                s3={"addressing_style": "path"},
            ),
        )
    )


def transfer(settings, key, size, content=None):
    if not settings.s3_bucket:
        raise service_unavailable("未配置附件对象存储。")
    args = {"Bucket": settings.s3_bucket, "Key": key}
    try:
        with client(settings) as storage:
            if content is not None:
                storage.put_object(**args, Body=content)
                return
            response = storage.get_object(**args)
            with closing(response["Body"]) as stream:
                return stream.read(size + 1)
    except (ClientError, BotoCoreError, OSError):
        raise service_unavailable("附件对象存储暂不可用。") from None


async def save_payload(row, settings, data):
    if settings.s3_bucket:
        key = f"attachments/{row.id}/{row.sha256}"
        await asyncio.to_thread(transfer, settings, key, row.size_bytes, data)
        row.object_key = key
        row.data = None
    else:
        row.data = data
        row.object_key = None


async def read_payload(db, row, settings):
    if row.object_key:
        data = await asyncio.to_thread(transfer, settings, row.object_key, row.size_bytes)
    else:
        await db.refresh(row, ["data"])
        data = row.data
    if data is None or len(data) != row.size_bytes or sha256(data).hexdigest() != row.sha256:
        raise conflict("CHECKSUM_MISMATCH", "附件内容校验失败。")
    return data
