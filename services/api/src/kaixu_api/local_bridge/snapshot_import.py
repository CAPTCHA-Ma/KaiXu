"""手动导入已授权的完整快照。仅写入本机配置，和 status 共用发布锁。"""

import hashlib
import math
import os
import re
import tempfile
from datetime import datetime
from time import monotonic

from kaixu_api.modules.intake.privacy import LOCAL_PATH, decoded, locator

from .files import public_file, valid_name
from .protocol import SHANGHAI, Failure, unique_rows
from .providers import account_id, parse_export, read_export
from .share import checked_path

COOLDOWN = 60


def reject_constant(_):
    raise ValueError


def unique_object(pairs):
    data = dict(pairs)
    if len(data) != len(pairs):
        raise ValueError
    return data


STRICT_JSON = {"object_pairs_hook": unique_object, "parse_constant": reject_constant}


def fields(row, allowed, identifiers=()):
    if not isinstance(row, dict) or row.keys() - allowed:
        raise ValueError
    if any(not locator(row.get(key)) for key in identifiers):
        raise ValueError
    for value in row.values():
        if isinstance(value, str):
            value.encode("utf-8")  # JSON 转义可能引入孤立代理码点。
            if LOCAL_PATH.search(re.sub(r"https?://[^\s\\]+", "", decoded(value), flags=re.I)):
                raise ValueError


def validate_rows(data):
    """检查实际会经 groups、members、messages 读出的结构，不解析任何文件引用。"""
    fields(data, {"format", "accountId", "groups", "loggedIn", "origin"})
    if data.get("loggedIn", True) is not True or not isinstance(data.get("origin", ""), str):
        raise ValueError
    for group in data["groups"]:
        fields(group, {"groupId", "groupName", "members", "messages"}, ("groupId",))
        if not isinstance(group["groupName"], str):
            raise ValueError
        if not isinstance(group["members"], list) or not isinstance(group["messages"], list):
            raise ValueError
        for person in group["members"]:
            fields(person, {"username", "nickname", "remark", "card"}, ("username",))
            if any(v is not None and not isinstance(v, str) for v in person.values()):
                raise ValueError
        for row in group["messages"]:
            fields(
                row,
                {"messageId", "senderId", "senderName", "occurredAt", "text", "attachments"},
                ("messageId", "senderId"),
            )
            stamp = datetime.fromisoformat(row["occurredAt"])
            if stamp.tzinfo is None:
                raise ValueError
            stamp.astimezone(SHANGHAI)
            if not isinstance(row["senderName"], str) or not isinstance(row.get("text", ""), str):
                raise ValueError
            if not isinstance(row.get("attachments", []), list):
                raise ValueError
            for item in row.get("attachments", []):
                fields(
                    item,
                    {
                        "sourceAttachmentId", "fileName", "sizeBytes", "contentType", "sha256",
                        "md5", "file_sha256", "file_md5", "expired", "missing",
                    },
                    ("sourceAttachmentId",),
                )
                public_file(item)
                if not valid_name(item["fileName"]) or type(item["sizeBytes"]) is not int:
                    raise ValueError
                if item.get("contentType") is not None and not isinstance(item["contentType"], str):
                    raise ValueError
        unique_rows(group["members"], "username")
        unique_rows(group["messages"], "messageId")
    unique_rows(data["groups"], "groupId")


def current(path, account):
    try:
        info = path.lstat()
    except FileNotFoundError:
        return None
    except OSError:
        raise Failure("SOURCE_BLOCKED", 409) from None
    try:
        if info.st_nlink != 1:
            raise Failure()
        digest, data = read_export(path, **STRICT_JSON)
        old = account_id(data)
    except (Failure, OSError, ValueError, RecursionError):
        raise Failure("SOURCE_BLOCKED", 409) from None
    if old != account:
        raise Failure("SOURCE_SCOPE_MISMATCH", 409)
    return digest


class SnapshotImport:
    def __init__(self, cache):
        self.cache = cache
        self.next_allowed = 0.0

    def publish(self, env, raw, cancelled):
        try:
            data = parse_export(raw, **STRICT_JSON)
            account = account_id(data)
            validate_rows(data)
        except (Failure, ValueError, TypeError, KeyError, RecursionError, OverflowError):
            raise Failure("VALIDATION_FAILED", 400) from None
        digest = hashlib.sha256(raw).hexdigest()
        with self.cache.lock:
            remaining = self.next_allowed - monotonic()
            if remaining > 0:
                error = Failure("SOURCE_RATE_LIMITED", 429)
                error.body["retryAfterSeconds"] = math.ceil(remaining)
                raise error
            path = checked_path(env.get("KAIXU_WECHAT_EXPORT"))
            # 与手动分享工具使用同一把目录锁，不能抢占另一写入者的锁。
            lock = path.with_suffix(".json.lock")
            try:
                lock.mkdir()
            except FileExistsError:
                raise Failure("SOURCE_BLOCKED", 409) from None
            try:
                before = current(path, account)
                with tempfile.NamedTemporaryFile(
                    dir=path.parent, suffix=".part", delete_on_close=False
                ) as tmp:
                    if tmp.write(raw) != len(raw):
                        raise Failure()
                    tmp.flush()
                    os.fsync(tmp.fileno())
                    tmp.close()
                    if (
                        checked_path(env.get("KAIXU_WECHAT_EXPORT")) != path
                        or current(path, account) != before
                    ):
                        raise Failure("SOURCE_BLOCKED", 409)
                    if cancelled.is_set() or env.get("KAIXU_DEMO_SNAPSHOT_IMPORT") != "true":
                        raise Failure("CANCELLED", 409)
                    os.replace(tmp.name, path)
                    self.cache.entry = None
                    self.next_allowed = monotonic() + COOLDOWN
            finally:
                lock.rmdir()
        return {"state": "READY", "snapshotVersion": digest, "cooldownSeconds": COOLDOWN}
