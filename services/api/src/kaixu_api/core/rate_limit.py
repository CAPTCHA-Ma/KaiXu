"""Redis-backed request quotas shared by all API workers."""

from __future__ import annotations

import hashlib

from fastapi import Request
from redis.asyncio import Redis
from redis.exceptions import RedisError

from kaixu_api.core.errors import AppError, service_unavailable

_TAKE_SLOT = """
local count = redis.call('INCR', KEYS[1])
if count == 1 then
    redis.call('EXPIRE', KEYS[1], ARGV[1])
end
if count <= tonumber(ARGV[2]) then
    return 0
end
return math.max(1, redis.call('TTL', KEYS[1]))
"""


class RateLimiter:
    def __init__(self, redis: Redis | None, *, required: bool) -> None:
        self._redis = redis
        self._required = required

    async def check(self, bucket: str, subject: str, limit: int, seconds: int) -> None:
        if self._redis is None:
            if self._required:
                raise service_unavailable("限流服务尚未配置。")
            return

        key = f"kaixu:quota:{bucket}:{hashlib.sha256(subject.encode()).hexdigest()}"
        try:
            retry_after = int(await self._redis.eval(_TAKE_SLOT, 1, key, seconds, limit))
        except RedisError as exc:
            raise service_unavailable("限流服务暂不可用，请稍后重试。") from exc

        if retry_after > 0:
            raise AppError(
                status_code=429,
                code="RATE_LIMITED",
                title="Rate limited",
                detail="请求过于频繁，请稍后重试。",
                headers={"Retry-After": str(retry_after)},
            )


def get_rate_limiter(request: Request) -> RateLimiter:
    state = request.app.state
    return RateLimiter(state.redis, required=state.settings.env == "production")
