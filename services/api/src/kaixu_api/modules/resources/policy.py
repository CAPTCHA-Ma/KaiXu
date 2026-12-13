"""资料模块授权与业务规则策略（纯判定，不写库）。"""

from __future__ import annotations

from urllib.parse import urlparse

from kaixu_api.core.errors import AppError
from kaixu_api.modules.resources.models import Resource


def not_found() -> AppError:
    return AppError(
        status_code=404,
        code="NOT_FOUND",
        title="Not found",
        detail="资料不存在或当前账号无权访问。",
    )


def link_not_found() -> AppError:
    return AppError(
        status_code=404,
        code="NOT_FOUND",
        title="Not found",
        detail="资料与该任务的关联不存在。",
    )


def entity_deleted() -> AppError:
    return AppError(
        status_code=409,
        code="ENTITY_DELETED",
        title="Entity deleted",
        detail="该资料已被删除，无法继续修改。",
    )


def ensure_version(resource: Resource, base_version: int) -> None:
    if resource.version != base_version:
        raise AppError(
            status_code=409,
            code="VERSION_CONFLICT",
            title="Version conflict",
            detail="资料已被其他端修改，请重新读取后再提交。",
            extra={"currentVersion": resource.version},
        )


def validate_http_url(url: str) -> str:
    cleaned = url.strip()
    parsed = urlparse(cleaned)
    if parsed.scheme not in ("http", "https") or not parsed.netloc:
        raise ValueError("链接资料 URL 必须以 http:// 或 https:// 开头且包含有效主机名。")
    if len(cleaned) > 2048:
        raise ValueError("链接 URL 长度不能超过 2048 个字符。")
    return cleaned
