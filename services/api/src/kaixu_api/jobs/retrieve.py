"""按配置的 HTTPS 适配器地址读取来源记录。只传递可撤销的任务 ID 给后台任务。"""

import base64
import os
from datetime import UTC, datetime
from uuid import UUID

import httpx
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from pydantic import SecretStr, TypeAdapter, ValidationError
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from kaixu_api.core.config import Settings
from kaixu_api.core.errors import service_unavailable
from kaixu_api.modules.intake.models import Credential, Source
from kaixu_api.modules.intake.schemas import SourceRecord
from kaixu_api.modules.intake.service import ingest


def cipher(settings: Settings):
    try:
        key = base64.b64decode(settings.credential_master_key or "", validate=True)
        if len(key) != 32:
            raise ValueError
        return AESGCM(key)
    except ValueError as exc:
        raise service_unavailable("来源凭据主密钥未配置或长度不正确。") from exc


async def save_secret(db: AsyncSession, settings: Settings, source_id: UUID, secret: SecretStr):
    nonce = os.urandom(12)
    ciphertext = cipher(settings).encrypt(
        nonce, secret.get_secret_value().encode(), source_id.bytes
    )
    await db.merge(Credential(source_connection_id=source_id, nonce=nonce, ciphertext=ciphertext))


def endpoint(settings: Settings, source_type: str):
    url = settings.source_endpoints.get(source_type, "")
    if not url.startswith("https://"):
        raise service_unavailable("该来源尚未配置 HTTPS 适配器。")
    return url


async def fetch_records(settings: Settings, source: Source, credential: Credential | None):
    headers = {}
    if credential:
        token = cipher(settings).decrypt(credential.nonce, credential.ciphertext, source.id.bytes)
        headers["Authorization"] = "Bearer " + token.decode()
    payload = {"externalAccountId": source.external_account_id, "scope": source.scope}
    async with httpx.AsyncClient(timeout=15, follow_redirects=False) as client:
        async with client.stream(
            "POST", endpoint(settings, source.source_type), headers=headers, json=payload
        ) as response:
            response.raise_for_status()
            data = bytearray()
            async for chunk in response.aiter_bytes():
                if len(data) + len(chunk) > 4194304:
                    raise ValueError("feed too large")
                data.extend(chunk)
    records = TypeAdapter(list[SourceRecord]).validate_json(data)
    if len(records) > 500 or len({record.record_id for record in records}) != len(records):
        raise ValueError("invalid record count or repeated ID")
    return records


async def retrieve(
    factory: async_sessionmaker[AsyncSession], settings: Settings, source_id: UUID, job_id: UUID
):
    query = select(Source).where(
        Source.id == source_id, Source.job_id == job_id, Source.status == "CONNECTED"
    )
    error = "RETRIEVAL_FAILED"
    try:
        async with factory() as db:
            source = await db.scalar(query)
            if source is None:
                return
            credential = await db.get(Credential, source_id)
            await db.commit()
            records = await fetch_records(settings, source, credential)
        # 检索期间发生暂停、撤权或配置变化时丢弃迟到的结果。
        async with factory.begin() as db:
            source = await db.scalar(query.with_for_update())
            if source is None:
                return
            await ingest(
                db,
                source.user_id,
                source.source_type,
                source.external_account_id,
                records,
                source_id,
            )
            source.last_success_at = datetime.now(UTC)
            source.last_error_code = None
            source.job_id = None
            source.queued_at = None
        return
    except (ValidationError, ValueError):
        error = "INVALID_SOURCE_DATA"
    except httpx.HTTPError:
        error = "SOURCE_UNAVAILABLE"
    except Exception:
        # 不向日志或客户端转发上游错误正文或解密异常。
        error = "RETRIEVAL_FAILED"
    async with factory.begin() as db:
        source = await db.scalar(query.with_for_update())
        if source:
            source.status = "ERROR"
            source.last_error_code = error
            source.job_id = None
            source.queued_at = None
