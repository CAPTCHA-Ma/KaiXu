"""用户指定的本机只读导出。不会启动或注入第三方程序。"""

import asyncio
import hashlib
import json
import os
import stat
import threading
from datetime import datetime
from pathlib import Path

from kaixu_api.modules.intake.privacy import locator

from .protocol import SHANGHAI, Failure, member, mismatch


def local_path(value):
    if not value or not Path(value).is_absolute() or str(value).startswith(("\\\\", "//")):
        raise Failure("SOURCE_NOT_CONFIGURED")
    return Path(value)


MAX_EXPORT = 32 * 1024 * 1024


def identity(info):
    if not stat.S_ISREG(info.st_mode) or info.st_size > MAX_EXPORT:
        raise Failure()
    return info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns, info.st_ctime_ns


def fingerprint(path):
    if path.is_junction() or any(p.is_symlink() or p.is_junction() for p in path.parents):
        raise Failure()
    return identity(path.stat(follow_symlinks=False))


def parse_export(raw, **options):
    return json.loads(raw.decode("utf-8-sig"), **options)


def read_export(path, **options):
    before = fingerprint(path)
    with path.open("rb") as stream:
        opened = identity(os.fstat(stream.fileno()))
        raw = stream.read(MAX_EXPORT + 1)
        if len(raw) != opened[2] or identity(os.fstat(stream.fileno())) != opened:
            raise Failure()
    digest = hashlib.sha256(raw).digest()
    data = parse_export(raw, **options)
    if fingerprint(path) != before:
        raise Failure()
    return digest, data


def account_id(data):
    if not isinstance(data, dict):
        raise Failure()
    if data.get("loggedIn") is False:
        raise Failure("SOURCE_AUTH_FAILED", 401)
    if (
        data.get("format") != "kaixu-wechat-v1"
        or not locator(data.get("accountId"))
        or not isinstance(data.get("groups"), list)
    ):
        raise Failure()
    return data["accountId"]


class StatusCache:
    """每个桥接实例只保留一份状态，不缓存消息、群或附件授权。"""

    def __init__(self):
        self.lock = threading.Lock()
        self.entry = None

    def status(self, env):
        with self.lock:
            cached, self.entry = self.entry, None
            path = local_path(env.get("KAIXU_WECHAT_EXPORT"))
            stamp = fingerprint(path)
            if cached and cached[:2] == (path, stamp) and stamp[1]:
                # 即使元数据相同也要确保仍获准读取，且打开的确实是原文件。
                with path.open("rb") as stream:
                    if identity(os.fstat(stream.fileno())) != cached[2]:
                        raise Failure()
                _, _, opened, account, digest = cached
            else:
                with path.open("rb") as stream:
                    opened = identity(os.fstat(stream.fileno()))
                digest, data = read_export(path)
                account = account_id(data)
            if local_path(env.get("KAIXU_WECHAT_EXPORT")) != path or fingerprint(path) != stamp:
                raise Failure()
            self.entry = (path, stamp, opened, account, digest)
            return {
                "platform": "WECHAT",
                "accountId": account,
                "state": "READY",
                "snapshotVersion": digest.hex(),
            }


class WeChat:
    """仅访问用户指定的 UTF-8 JSON 快照，不探测客户端、数据库或其他目录。"""

    def __init__(self, env):
        self.path = local_path(env.get("KAIXU_WECHAT_EXPORT"))
        self.data = None
        self.snapshot = None

    async def account(self):
        digest, data = await asyncio.to_thread(read_export, self.path)
        account = account_id(data)
        # 同账号也可能刷新导出或缩小授权范围。旧快照的结果不能再发布。
        if self.snapshot is not None and digest != self.snapshot:
            raise mismatch()
        self.snapshot, self.data = digest, data
        return account

    async def groups(self):
        return [{"groupId": g["groupId"], "groupName": g["groupName"]} for g in self.data["groups"]]

    def group(self, gid):
        matches = [g for g in self.data["groups"] if g["groupId"] == gid]
        if len(matches) != 1:
            raise mismatch()
        return matches[0]

    async def members(self, gid):
        return [
            member(
                m["username"],
                m.get("nickname"),
                username=m["username"],
                remark=m.get("remark"),
                card=m.get("card"),
            )
            for m in self.group(gid)["members"]
        ]

    async def messages(self, cmd, selected_ids, start, end):
        selected = []
        for row in self.group(cmd.group_id)["messages"]:
            if row["senderId"] not in selected_ids:
                continue
            stamp = datetime.fromisoformat(row["occurredAt"])
            if stamp.tzinfo is None:
                raise Failure()
            if start <= stamp <= end:
                selected.append(
                    {
                        "messageId": row["messageId"],
                        "senderId": row["senderId"],
                        "senderName": row["senderName"],
                        "occurredAt": stamp.astimezone(SHANGHAI).isoformat(),
                        "text": row.get("text", ""),
                        "attachments": row.get("attachments", []),
                    }
                )
        return selected
