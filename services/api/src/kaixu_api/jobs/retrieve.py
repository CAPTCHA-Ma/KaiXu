"""按配置的 HTTPS 适配器地址读取来源记录。只传递可撤销的任务 ID 给后台任务。"""

import asyncio
import base64
import os
import re
from collections.abc import Awaitable, Callable
from datetime import UTC, datetime, timedelta
from uuid import UUID

import httpx
from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from pydantic import SecretStr, TypeAdapter, ValidationError
from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession, async_sessionmaker

from kaixu_api.core.config import Settings
from kaixu_api.core.errors import AppError, service_unavailable
from kaixu_api.jobs.canvas import CANVAS_CONCURRENCY, CanvasLimit, discover_courses, fetch_canvas
from kaixu_api.jobs.canvas_http import (
    RATE_MESSAGE,
    private_canvas_request,
    rate_limited,
    retry_seconds,
)
from kaixu_api.jobs.simulator import is_simulated, simulate
from kaixu_api.modules.intake.models import Credential, Source
from kaixu_api.modules.intake.schemas import ACTIVE_SOURCE_TYPES, SourceRecord
from kaixu_api.modules.intake.service import ingest

ERROR_MESSAGES = {
    "SOURCE_RATE_LIMITED": RATE_MESSAGE,
    "SOURCE_NOT_CONFIGURED": "来源尚未配置，请联系管理员配置适配器后重试。",
    "SOURCE_BLOCKED": "尚无已授权的群消息接口，请联系管理员核实平台授权。",
    "SOURCE_AUTH_FAILED": "来源授权缺失或已失效，请核对权限并重新授权后重试。",
    "SOURCE_LIMIT_EXCEEDED": "Canvas 数据达到读取上限，请缩小课程范围后重试。",
    "SOURCE_UNAVAILABLE": "来源暂时不可用，请稍后重试。",
    "INVALID_SOURCE_DATA": "来源数据或范围无效，请检查来源配置后重试。",
    "RETRIEVAL_FAILED": "获取失败，请检查连接后重试。",
}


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


def unavailable(code: str) -> AppError:
    return AppError(
        status_code=503, code=code, title="Source unavailable", detail=ERROR_MESSAGES[code]
    )


def endpoint(
    settings: Settings, source_type: str, account: str, canvas_url: str | None = None
) -> str:
    if canvas_url is not None:
        # 用户只能选择部署方授权的源站，移出白名单后不得回退至另一站点。
        allowed = [settings.canvas_base_url, *settings.canvas_allowed_origins]
        if (
            source_type != "CANVAS"
            or is_simulated(account)
            or canvas_url.removesuffix("/").lower()
            not in {site.removesuffix("/").lower() for site in allowed if site}
        ):
            raise unavailable("SOURCE_NOT_CONFIGURED")
    if source_type not in ACTIVE_SOURCE_TYPES:
        raise unavailable("SOURCE_BLOCKED")
    if is_simulated(account):
        if settings.test_source_enabled and settings.env != "production":
            return "TEST"
        raise unavailable("SOURCE_NOT_CONFIGURED")
    url = settings.source_endpoints.get(source_type, "")
    native = (canvas_url or settings.canvas_base_url) if source_type == "CANVAS" else None
    if native:
        if url:
            # 不能让同一凭据在两种不同的授权目标间静默切换。
            raise unavailable("SOURCE_NOT_CONFIGURED")
        # 原始配置只允许管理员指定的 HTTPS origin；在 URL 规范化前拒绝路径等。
        if not re.fullmatch(r"https://[A-Za-z0-9.-]+(?::[0-9]{1,5})?/?", native):
            raise unavailable("SOURCE_NOT_CONFIGURED")
        url = native.removesuffix("/")
    if not url and source_type == "WECHAT":
        raise unavailable("SOURCE_BLOCKED")
    try:
        parsed = httpx.URL(url)
    except httpx.InvalidURL as exc:
        raise unavailable("SOURCE_NOT_CONFIGURED") from exc
    if parsed.scheme != "https" or not parsed.host or parsed.userinfo or parsed.fragment:
        raise unavailable("SOURCE_NOT_CONFIGURED")
    if native and parsed.raw_path != b"/":
        raise unavailable("SOURCE_NOT_CONFIGURED")
    return url


def credential_headers(settings, source, credential):
    if not credential:
        return {}
    try:
        raw = cipher(settings).decrypt(credential.nonce, credential.ciphertext, source.id.bytes)
        if not re.fullmatch(rb"[!-~]+", raw):
            raise PermissionError
        return {"Authorization": "Bearer " + raw.decode("ascii")}
    except (ValueError, InvalidTag) as exc:
        raise PermissionError from exc


async def list_canvas_courses(settings, source, credential, active):
    if source.source_type != "CANVAS" or is_simulated(source.external_account_id):
        raise unavailable("SOURCE_BLOCKED")
    if not (source.canvas_url or settings.canvas_base_url):
        raise unavailable("SOURCE_NOT_CONFIGURED")
    origin = endpoint(settings, "CANVAS", source.external_account_id, source.canvas_url)
    if not credential:
        raise unavailable("SOURCE_AUTH_FAILED")
    try:
        headers = credential_headers(settings, source, credential)
        async with asyncio.timeout(60), httpx.AsyncClient(timeout=15, trust_env=False) as client:
            with private_canvas_request():
                return await discover_courses(client, origin, headers, active)
    except CanvasLimit:
        raise unavailable("SOURCE_LIMIT_EXCEEDED") from None
    except PermissionError:
        raise unavailable("SOURCE_AUTH_FAILED") from None
    except httpx.HTTPStatusError as exc:
        if exc.response.status_code in (401, 403):
            raise unavailable("SOURCE_AUTH_FAILED") from None
        if exc.response.status_code == 429:
            raise rate_limited(exc.response) from None
        raise unavailable("SOURCE_UNAVAILABLE") from None
    except (TimeoutError, httpx.HTTPError):
        raise unavailable("SOURCE_UNAVAILABLE") from None
    except (ValueError, TypeError, KeyError, httpx.InvalidURL):
        raise unavailable("INVALID_SOURCE_DATA") from None


async def fetch_records(
    settings: Settings,
    source: Source,
    credential: Credential | None,
    active: Callable[[], Awaitable[bool]],
    warnings: list[dict],
):
    url = endpoint(settings, source.source_type, source.external_account_id, source.canvas_url)
    if is_simulated(source.external_account_id):
        return await simulate(source.scope)
    headers = credential_headers(settings, source, credential)
    canvas = source.source_type == "CANVAS" and (source.canvas_url or settings.canvas_base_url)
    if canvas and not credential:
        raise PermissionError
    payload = {"externalAccountId": source.external_account_id, "scope": source.scope}
    # 仅在同一次获取中共享池，避免跨来源、账号共享 Cookie 或授权上下文。
    limits = httpx.Limits(
        max_connections=CANVAS_CONCURRENCY,
        max_keepalive_connections=CANVAS_CONCURRENCY,
        keepalive_expiry=30,
    )
    async with httpx.AsyncClient(
        timeout=15, follow_redirects=False, trust_env=False, limits=limits
    ) as client:
        if canvas:
            with private_canvas_request():
                records = await fetch_canvas(client, url, source.scope, headers, active, warnings)
        else:
            if not await active():
                raise InterruptedError
            async with client.stream("POST", url, headers=headers, json=payload) as response:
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
        Source.id == source_id,
        Source.job_id == job_id,
        Source.status == "CONNECTED",
        Source.source_type.in_(ACTIVE_SOURCE_TYPES),
    )

    async def active() -> bool:
        async with factory() as session:
            return await session.scalar(query.with_only_columns(Source.id)) is not None

    error = "RETRIEVAL_FAILED"
    retry_at = None
    try:
        async with factory() as db:
            source = await db.scalar(query)
            if source is None:
                return
            credential = await db.get(Credential, source_id)
            await db.commit()
            async with asyncio.timeout(120):
                warnings = []
                records = await fetch_records(settings, source, credential, active, warnings)
        # 检索期间发生暂停、撤权或配置变化时丢弃迟到的结果。
        async with factory.begin() as db:
            source = await db.scalar(query.with_for_update())
            if source is None:
                return
            candidates = await ingest(
                db,
                source.user_id,
                source.source_type,
                source.external_account_id,
                records,
                source_id,
            )
            # 同一事务记录最后一次成功观察，复用历史 A 也能区分 A → B → A。
            if (
                source.source_type == "CANVAS"
                and (source.canvas_url or settings.canvas_base_url)
                and not is_simulated(source.external_account_id)
            ):
                source.canvas_observation = {
                    "jobId": str(job_id),
                    "candidateIds": [str(item.id) for item in candidates],
                }
            else:
                source.canvas_observation = None
            source.retry_after_at = None
            source.warnings = warnings
            source.last_success_at = datetime.now(UTC)
            source.last_error_code = None
            source.job_id = None
            source.queued_at = None
        return
    except CanvasLimit:
        error = "SOURCE_LIMIT_EXCEEDED"
    except (ValidationError, ValueError, KeyError, TypeError, AttributeError):
        error = "INVALID_SOURCE_DATA"
    except AppError as exc:
        error = exc.code if exc.code in ERROR_MESSAGES else "SOURCE_NOT_CONFIGURED"
    except PermissionError:
        error = "SOURCE_AUTH_FAILED"
    except httpx.HTTPStatusError as exc:
        if exc.response.status_code in (401, 403):
            error = "SOURCE_AUTH_FAILED"
        elif exc.response.status_code == 429:
            error = "SOURCE_RATE_LIMITED"
            if seconds := retry_seconds(exc.response):
                retry_at = datetime.now(UTC) + timedelta(seconds=seconds)
        else:
            error = "SOURCE_UNAVAILABLE"
    except (TimeoutError, httpx.HTTPError):
        error = "SOURCE_UNAVAILABLE"
    except Exception:
        # 不向日志或客户端转发上游错误正文或解密异常。
        error = "RETRIEVAL_FAILED"
    async with factory.begin() as db:
        source = await db.scalar(query.with_for_update())
        if source:
            source.status = "ERROR"
            source.last_error_code = error
            source.retry_after_at = retry_at
            source.job_id = None
            source.queued_at = None
