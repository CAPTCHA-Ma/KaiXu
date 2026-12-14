"""安全原语：Argon2id 密码哈希、不透明令牌摘要与 JWT（EdDSA/RS256）签发验签。"""

from __future__ import annotations

import hashlib
import logging
import secrets
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from uuid import UUID

import jwt
from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError, VerifyMismatchError
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from kaixu_api.core.config import Settings
from kaixu_api.core.ids import generate_uuid7

logger = logging.getLogger("kaixu_api.security")


class PasswordService:
    """使用 Argon2id 对用户密码做单向加盐哈希，参数从配置注入。"""

    def __init__(self, settings: Settings) -> None:
        self._hasher = PasswordHasher(
            time_cost=settings.argon2_time_cost,
            memory_cost=settings.argon2_memory_cost,
            parallelism=settings.argon2_parallelism,
            hash_len=32,
            salt_len=16,
        )

    def hash_password(self, plain_password: str) -> str:
        return self._hasher.hash(plain_password)

    def verify_password(self, password_hash: str, plain_password: str) -> bool:
        try:
            return self._hasher.verify(password_hash, plain_password)
        except (VerifyMismatchError, VerificationError, InvalidHashError):
            return False

    def needs_rehash(self, password_hash: str) -> bool:
        return self._hasher.check_needs_rehash(password_hash)


def generate_opaque_token(num_bytes: int = 32) -> str:
    """生成 256-bit 随机不透明令牌（用于 refresh token / 邀请 token）。"""
    return secrets.token_urlsafe(num_bytes)


def hash_token_bytes(raw_token: str) -> bytes:
    """返回 32 字节 SHA-256 原始摘要（对应 refresh_session.token_hash bytea）。"""
    return hashlib.sha256(raw_token.encode("utf-8")).digest()


def hash_token(raw_token: str) -> str:
    """返回 SHA-256 十六进制摘要（用于文本比较或审计标识）。"""
    return hash_token_bytes(raw_token).hex()


@dataclass(frozen=True, slots=True)
class AccessTokenClaims:
    user_id: UUID
    session_id: UUID
    device_id: str | None
    jti: UUID
    scope: str
    issued_at: datetime
    expires_at: datetime


class TokenVerificationError(Exception):
    """JWT 验签失败、过期或声明不合法。"""


class JwtService:
    """短时 Access Token 签发与校验（不携带角色/权限快照，权限每次由服务端复核）。"""

    def __init__(self, settings: Settings) -> None:
        self._issuer = settings.jwt_issuer
        self._kid = settings.jwt_kid
        self._algorithm = settings.jwt_algorithm
        self._ttl_seconds = settings.access_token_ttl_seconds

        private_pem = settings.jwt_private_key
        public_pem = settings.jwt_public_key

        if private_pem and public_pem:
            self._private_key: str | bytes = private_pem.replace("\\n", "\n")
            self._public_key: str | bytes = public_pem.replace("\\n", "\n")
        elif settings.env == "production":
            raise RuntimeError(
                "生产环境必须通过 KAIXU_JWT_PRIVATE_KEY 和 KAIXU_JWT_PUBLIC_KEY 注入非对称密钥。"
            )
        else:
            # 仅开发/测试期未配置密钥时生成进程内临时 Ed25519 密钥，重启后旧令牌自动失效。
            ephemeral_priv = Ed25519PrivateKey.generate()
            self._algorithm = "EdDSA"
            self._private_key = ephemeral_priv.private_bytes(
                encoding=serialization.Encoding.PEM,
                format=serialization.PrivateFormat.PKCS8,
                encryption_algorithm=serialization.NoEncryption(),
            )
            self._public_key = ephemeral_priv.public_key().public_bytes(
                encoding=serialization.Encoding.PEM,
                format=serialization.PublicFormat.SubjectPublicKeyInfo,
            )
            logger.warning(
                "未配置 KAIXU_JWT_PRIVATE_KEY，已为 %s 环境生成临时 Ed25519 签名密钥。",
                settings.env,
            )

    @property
    def ttl_seconds(self) -> int:
        return self._ttl_seconds

    def sign_attachment(self, user: UUID, file: UUID, method: str, expires: datetime) -> str:
        return jwt.encode(
            {
                "iss": self._issuer,
                "sub": str(user),
                "aud": "attachment",
                "file": str(file),
                "method": method,
                "exp": expires,
            },
            self._private_key,
            algorithm=self._algorithm,
        )

    def valid_attachment(self, token: str, user: UUID, file: UUID, method: str) -> bool:
        try:
            data = jwt.decode(
                token,
                self._public_key,
                algorithms=[self._algorithm],
                issuer=self._issuer,
                audience="attachment",
                options={"require": ["exp", "iss", "aud", "sub"]},
            )
        except jwt.PyJWTError:
            return False
        return (
            data["sub"] == str(user)
            and data.get("file") == str(file)
            and data.get("method") == method
        )

    def issue_access_token(
        self,
        *,
        user_id: UUID,
        session_id: UUID,
        device_id: str | None = None,
        now: datetime | None = None,
    ) -> tuple[str, UUID]:
        issued_at = now or datetime.now(UTC)
        expires_at = issued_at + timedelta(seconds=self._ttl_seconds)
        jti = generate_uuid7()
        payload: dict[str, object] = {
            "iss": self._issuer,
            "sub": str(user_id),
            "sid": str(session_id),
            "device_id": device_id,
            "jti": str(jti),
            "iat": int(issued_at.timestamp()),
            "nbf": int(issued_at.timestamp()),
            "exp": int(expires_at.timestamp()),
            "scope": "user",
        }
        encoded = jwt.encode(
            payload,
            self._private_key,
            algorithm=self._algorithm,
            headers={"kid": self._kid},
        )
        return encoded, jti

    def verify_access_token(self, token: str) -> AccessTokenClaims:
        try:
            payload = jwt.decode(
                token,
                self._public_key,
                algorithms=[self._algorithm],
                issuer=self._issuer,
                options={
                    "require": ["iss", "sub", "sid", "jti", "iat", "exp", "nbf", "scope"],
                },
            )
        except jwt.PyJWTError as exc:
            raise TokenVerificationError("访问令牌无效或已过期。") from exc

        if payload.get("scope") != "user":
            raise TokenVerificationError("访问令牌作用域不合法。")

        try:
            user_id = UUID(str(payload["sub"]))
            session_id = UUID(str(payload["sid"]))
            jti = UUID(str(payload["jti"]))
            issued_at = datetime.fromtimestamp(int(payload["iat"]), tz=UTC)
            expires_at = datetime.fromtimestamp(int(payload["exp"]), tz=UTC)
        except (ValueError, TypeError) as exc:
            raise TokenVerificationError("访问令牌声明格式错误。") from exc

        device_id_raw = payload.get("device_id")
        device_id = str(device_id_raw) if device_id_raw is not None else None
        return AccessTokenClaims(
            user_id=user_id,
            session_id=session_id,
            device_id=device_id,
            jti=jti,
            scope="user",
            issued_at=issued_at,
            expires_at=expires_at,
        )
