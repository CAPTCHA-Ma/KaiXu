"""实验性 Windows UIAutomation (UIA) 只读微信适配器（Spike #136）。

严格边界：
- 仅限纯只读 UIA 探测与规范化输出标准 `kaixu-wechat-v1` 快照；
- 严禁调用、封装或暴露任何发消息、回复、群发、加好友、点击发送等写操作；
- 严禁读取微信进程内存、提取密钥或解密任何本地加密数据库；
- 默认关闭，必须显式设置 `KAIXU_EXPERIMENTAL_PYWECHAT_UIA=true` 才开放实验端点；
- 强制服务端冷却保护（>= 120 秒），禁止高频后台轮询。
"""

from __future__ import annotations

import hashlib
import json
import math
import os
import sys
import tempfile
import threading
import time
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path
from typing import Protocol

from pydantic import Field, field_validator

from kaixu_api.modules.intake.privacy import locator

from .files import valid_name
from .protocol import SHANGHAI, Command, Failure, file_id
from .providers import MAX_EXPORT, account_id
from .share import checked_path

EXPERIMENTAL_ENV_FLAG = "KAIXU_EXPERIMENTAL_PYWECHAT_UIA"
COOLDOWN_ENV_KEY = "KAIXU_EXPERIMENTAL_PYWECHAT_UIA_COOLDOWN_SECONDS"
MIN_COOLDOWN_SECONDS = 120
ORIGIN = "kaixu-experimental-pywechat-uia-v1"
READONLY_CAPABILITIES = frozenset({"probe_window", "read_groups", "read_members", "read_messages"})


def is_experimental_uia_enabled(env: dict[str, str] | os._Environ[str]) -> bool:
    """默认关闭：仅当 KAIXU_EXPERIMENTAL_PYWECHAT_UIA=true 时启用。"""
    return str(env.get(EXPERIMENTAL_ENV_FLAG, "")).strip().lower() == "true"


def cooldown_seconds(env: dict[str, str] | os._Environ[str]) -> int:
    """服务端强制最低 120 秒冷却，不允许通过环境变量调低。"""
    raw = str(env.get(COOLDOWN_ENV_KEY, "")).strip()
    if raw.isdigit():
        return max(MIN_COOLDOWN_SECONDS, int(raw))
    return MIN_COOLDOWN_SECONDS


class ExperimentalUiaRefresh(Command):
    """实验性 UIA 只读刷新请求体：不接受本机路径、凭据或任何写操作参数。"""

    group_names: list[str] = Field(default_factory=list, max_length=20)
    max_messages_per_group: int = Field(20, ge=1, le=200, strict=True)

    @field_validator("group_names")
    @classmethod
    def clean_group_names(cls, values: list[str]) -> list[str]:
        cleaned: list[str] = []
        seen: set[str] = set()
        for value in values:
            item = value.strip()
            if not item or len(item) > 256 or not item.isprintable():
                raise ValueError("invalid group name")
            if item not in seen:
                seen.add(item)
                cleaned.append(item)
        return cleaned


@dataclass(frozen=True)
class RawUiaAttachment:
    file_name: str
    size_bytes: int | None = None
    sha256: str | None = None
    md5: str | None = None
    source_attachment_id: str | None = None
    expired: bool = False


@dataclass(frozen=True)
class RawUiaMessage:
    sender_name: str
    text: str
    occurred_at: str | datetime
    sender_id: str | None = None
    message_id: str | None = None
    attachments: tuple[RawUiaAttachment, ...] = ()


@dataclass(frozen=True)
class RawUiaMember:
    nickname: str
    username: str | None = None
    remark: str | None = None
    card: str | None = None


@dataclass(frozen=True)
class RawUiaGroup:
    group_name: str
    group_id: str | None = None
    members: tuple[RawUiaMember, ...] = ()
    messages: tuple[RawUiaMessage, ...] = ()


@dataclass(frozen=True)
class RawUiaSnapshot:
    account_id: str
    groups: tuple[RawUiaGroup, ...] = field(default_factory=tuple)
    logged_in: bool = True


class ReadOnlyUiaReader(Protocol):
    """纯只读 UIA 读取器协议，便于单元测试使用合成替身。"""

    def capture(
        self, *, group_names: tuple[str, ...], max_messages_per_group: int
    ) -> RawUiaSnapshot:
        """只读抓取当前微信可见窗口中的群与最近消息。"""
        ...


class CooldownGuard:
    """服务端最小冷却与单飞保护：冷却期内返回 429 SOURCE_RATE_LIMITED + Retry-After。"""

    def __init__(self, clock: Callable[[], float] | None = None):
        self._clock = clock or time.monotonic
        self._lock = threading.Lock()
        self._last_started_at: float | None = None
        self._in_flight = False

    def acquire(self, min_interval: int) -> None:
        effective = max(MIN_COOLDOWN_SECONDS, min_interval)
        with self._lock:
            now = self._clock()
            if self._in_flight:
                raise Failure(
                    "SOURCE_RATE_LIMITED",
                    429,
                    headers={"Retry-After": str(effective)},
                )
            if self._last_started_at is not None:
                elapsed = now - self._last_started_at
                remaining = effective - elapsed
                if remaining > 0:
                    retry_after = max(1, math.ceil(remaining))
                    raise Failure(
                        "SOURCE_RATE_LIMITED",
                        429,
                        headers={"Retry-After": str(retry_after)},
                    )
            self._last_started_at = now
            self._in_flight = True

    def release(self) -> None:
        with self._lock:
            self._in_flight = False


def _clean_text(value: str | None, *, max_len: int = 256, allow_empty: bool = False) -> str:
    if value is None:
        if allow_empty:
            return ""
        raise Failure()
    cleaned = value.strip()
    if (not cleaned and not allow_empty) or len(cleaned) > max_len or not cleaned.isprintable():
        raise Failure()
    return cleaned


def _stable_alias(prefix: str, key: str) -> str:
    digest = hashlib.sha256(key.encode("utf-8")).hexdigest()[:16]
    return f"{prefix}-{digest}"


def _format_timestamp(value: str | datetime) -> str:
    if isinstance(value, datetime):
        stamp = value
    elif isinstance(value, str) and value.strip():
        raw = value.strip()
        if " " not in raw and "T" not in raw:
            raise Failure()
        try:
            stamp = datetime.fromisoformat(raw)
        except ValueError:
            raise Failure() from None
    else:
        raise Failure()
    if stamp.tzinfo is None:
        stamp = stamp.replace(tzinfo=SHANGHAI)
    return stamp.astimezone(SHANGHAI).isoformat()


def _normalize_attachment(item: RawUiaAttachment) -> dict:
    name = _clean_text(item.file_name, max_len=256)
    if not valid_name(name):
        raise Failure()
    result: dict = {"fileName": name}
    if item.size_bytes is not None:
        if isinstance(item.size_bytes, bool) or item.size_bytes < 0:
            raise Failure()
        result["sizeBytes"] = item.size_bytes
    if item.sha256:
        sha = item.sha256.strip().lower()
        if len(sha) != 64 or any(c not in "0123456789abcdef" for c in sha):
            raise Failure()
        result["sha256"] = sha
    if item.md5:
        md5 = item.md5.strip().lower()
        if len(md5) != 32 or any(c not in "0123456789abcdef" for c in md5):
            raise Failure()
        result["md5"] = md5
    if item.expired:
        result["expired"] = True
    att_id = item.source_attachment_id
    if att_id is not None:
        if not locator(att_id):
            raise Failure()
        result["sourceAttachmentId"] = att_id
    else:
        result["sourceAttachmentId"] = file_id(
            [name, result.get("sizeBytes"), result.get("sha256"), result.get("md5")]
        )
    return result


def normalize_snapshot(raw: RawUiaSnapshot) -> dict:
    """将纯只读 UIA 采集结果规范化为标准 `kaixu-wechat-v1` 结构。"""
    if not isinstance(raw, RawUiaSnapshot):
        raise Failure()
    if raw.logged_in is False:
        raise Failure("SOURCE_AUTH_FAILED", 401)
    if not locator(raw.account_id):
        raise Failure()

    groups_out: list[dict] = []
    seen_groups: set[str] = set()

    for raw_group in raw.groups:
        group_name = _clean_text(raw_group.group_name, max_len=256)
        group_id = raw_group.group_id or _stable_alias("uia-group", group_name)
        if not locator(group_id) or group_id in seen_groups:
            raise Failure()
        seen_groups.add(group_id)

        members_by_id: dict[str, dict] = {}
        for raw_member in raw_group.members:
            nickname = _clean_text(raw_member.nickname, max_len=256)
            username = raw_member.username or _stable_alias(
                "uia-member", f"{group_id}\x00{nickname}"
            )
            if not locator(username):
                raise Failure()
            entry: dict = {"username": username, "nickname": nickname}
            if raw_member.remark is not None:
                remark = _clean_text(raw_member.remark, max_len=256, allow_empty=True)
                if remark:
                    entry["remark"] = remark
            if raw_member.card is not None:
                card = _clean_text(raw_member.card, max_len=256, allow_empty=True)
                if card:
                    entry["card"] = card
            members_by_id[username] = entry

        messages_out: list[dict] = []
        seen_messages: set[str] = set()
        for raw_msg in raw_group.messages:
            sender_name = _clean_text(raw_msg.sender_name, max_len=256)
            sender_id = raw_msg.sender_id or _stable_alias(
                "uia-member", f"{group_id}\x00{sender_name}"
            )
            if not locator(sender_id):
                raise Failure()
            if sender_id not in members_by_id:
                members_by_id[sender_id] = {"username": sender_id, "nickname": sender_name}

            occurred_at = _format_timestamp(raw_msg.occurred_at)
            if not isinstance(raw_msg.text, str) or len(raw_msg.text) > 32000:
                raise Failure()
            attachments = [_normalize_attachment(att) for att in raw_msg.attachments]
            if not raw_msg.text.strip() and not attachments:
                raise Failure()

            msg_id = raw_msg.message_id or file_id(
                [group_id, sender_id, occurred_at, raw_msg.text, attachments]
            )
            if not locator(msg_id):
                raise Failure()
            if msg_id in seen_messages:
                continue
            seen_messages.add(msg_id)

            messages_out.append(
                {
                    "messageId": msg_id,
                    "senderId": sender_id,
                    "senderName": sender_name,
                    "occurredAt": occurred_at,
                    "text": raw_msg.text,
                    "attachments": attachments,
                }
            )

        groups_out.append(
            {
                "groupId": group_id,
                "groupName": group_name,
                "members": list(members_by_id.values()),
                "messages": messages_out,
            }
        )

    payload = {
        "format": "kaixu-wechat-v1",
        "origin": ORIGIN,
        "accountId": raw.account_id,
        "groups": groups_out,
    }
    account_id(payload)
    return payload


def write_snapshot_atomic(env: dict[str, str] | os._Environ[str], payload: dict) -> dict:
    """校验 ≤ 32 MiB 后同目录临时文件原子替换 KAIXU_WECHAT_EXPORT，失败保留旧快照。"""
    output = checked_path(env.get("KAIXU_WECHAT_EXPORT"))
    if output.suffix.lower() != ".json" or any((p / ".git").exists() for p in output.parents):
        raise Failure()
    if not output.parent.is_dir():
        raise Failure("SOURCE_NOT_CONFIGURED")

    account = account_id(payload)
    raw = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    if len(raw) > MAX_EXPORT:
        raise Failure()
    # 写入前再次确认序列化字节可回读并通过标准快照校验。
    reparsed = json.loads(raw.decode("utf-8"))
    if account_id(reparsed) != account:
        raise Failure()
    digest = hashlib.sha256(raw).hexdigest()

    lock = output.with_suffix(".json.lock")
    try:
        lock.mkdir()
    except FileExistsError:
        raise Failure("SOURCE_BLOCKED", 503) from None

    tmp_path: Path | None = None
    try:
        with tempfile.NamedTemporaryFile(
            mode="wb", dir=output.parent, suffix=".part", delete=False
        ) as tmp:
            tmp_path = Path(tmp.name)
            tmp.write(raw)
            tmp.flush()
            os.fsync(tmp.fileno())
        os.replace(tmp_path, output)
        tmp_path = None
    finally:
        if tmp_path is not None:
            try:
                tmp_path.unlink(missing_ok=True)
            except OSError:
                pass
        try:
            lock.rmdir()
        except OSError:
            pass

    message_count = sum(len(group.get("messages", [])) for group in payload["groups"])
    return {
        "platform": "WECHAT",
        "accountId": account,
        "state": "READY",
        "snapshotVersion": digest,
        "groupCount": len(payload["groups"]),
        "messageCount": message_count,
        "cooldownSeconds": cooldown_seconds(env),
        "experimental": True,
    }


class PyWeChatUiaReader:
    """基于纯 Windows UIA 的只读探测器（不依赖写操作，不读取内存或加密库）。

    注意：在微信 4.2.x 上若账号未开放无障碍 UI 树（如仅暴露 Qt51514QWindowIcon /
    MMUIRenderSubWindow 空树），本读取器直接返回 SOURCE_BLOCKED 止损，不抢占焦点、
    不模拟键盘鼠标点击，也不启动讲述人或修改系统注册表。
    """

    def capture(
        self, *, group_names: tuple[str, ...], max_messages_per_group: int
    ) -> RawUiaSnapshot:
        if sys.platform != "win32":
            raise Failure("SOURCE_BLOCKED", 503)
        try:
            import psutil
            import win32gui
            import win32process
            from pywinauto import Desktop
        except ImportError:
            raise Failure("SOURCE_NOT_CONFIGURED", 503) from None

        weixin_pids: set[int] = set()
        for proc in psutil.process_iter(["pid", "name"]):
            name = (proc.info.get("name") or "").lower()
            if name in ("weixin.exe", "wechat.exe"):
                weixin_pids.add(proc.info["pid"])
        if not weixin_pids:
            raise Failure("SOURCE_AUTH_FAILED", 401)

        hwnds: list[int] = []

        def _enum_cb(hwnd: int, _extra: object) -> bool:
            try:
                _, pid = win32process.GetWindowThreadProcessId(hwnd)
                if pid in weixin_pids and win32gui.IsWindowVisible(hwnd):
                    hwnds.append(hwnd)
            except Exception:
                pass
            return True

        win32gui.EnumWindows(_enum_cb, None)
        if not hwnds:
            raise Failure("SOURCE_BLOCKED", 503)

        desktop = Desktop(backend="uia")
        main_wrapper = None
        for hwnd in hwnds:
            try:
                wrapper = desktop.window(handle=hwnd).wrapper_object()
                if wrapper.class_name() == "mmui::MainWindow":
                    main_wrapper = wrapper
                    break
            except Exception:
                continue

        # 微信 4.2.x 未暴露 mmui::MainWindow UI 树时立即只读止损。
        if main_wrapper is None:
            raise Failure("SOURCE_BLOCKED", 503)

        # 仅在 UI 树真正可读的窗口上做非侵入式只读属性遍历（不置顶、不点击、不按键）。
        raise Failure("SOURCE_BLOCKED", 503)


def refresh_via_uia(
    env: dict[str, str] | os._Environ[str],
    cmd: ExperimentalUiaRefresh,
    *,
    reader: ReadOnlyUiaReader,
    cooldown: CooldownGuard,
) -> dict:
    """执行一次受冷却保护的只读 UIA 抓取并原子写入标准快照。"""
    interval = cooldown_seconds(env)
    cooldown.acquire(interval)
    try:
        raw_snapshot = reader.capture(
            group_names=tuple(cmd.group_names),
            max_messages_per_group=cmd.max_messages_per_group,
        )
        normalized = normalize_snapshot(raw_snapshot)
        return write_snapshot_atomic(env, normalized)
    finally:
        cooldown.release()
