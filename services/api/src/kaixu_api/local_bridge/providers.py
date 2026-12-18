"""用户指定的本机只读导出。不会启动或注入第三方程序。"""

import asyncio
import hashlib
import json
from datetime import datetime
from pathlib import Path

from .protocol import SHANGHAI, Failure, member, mismatch


def local_path(value):
    if not value or not Path(value).is_absolute() or str(value).startswith(("\\\\", "//")):
        raise Failure("SOURCE_NOT_CONFIGURED")
    return Path(value)


def read_export(path):
    if not path.is_file() or path.is_symlink() or path.stat().st_size > 32 * 1024 * 1024:
        raise Failure()
    with path.open("rb") as stream:
        raw = stream.read(32 * 1024 * 1024 + 1)
    if len(raw) > 32 * 1024 * 1024:
        raise Failure()
    return hashlib.sha256(raw).digest(), json.loads(raw.decode("utf-8-sig"))


class WeChat:
    """仅访问用户指定的 UTF-8 JSON 快照，不探测客户端、数据库或其他目录。"""

    def __init__(self, env):
        self.path = local_path(env.get("KAIXU_WECHAT_EXPORT"))
        self.data = None
        self.snapshot = None

    async def account(self):
        digest, data = await asyncio.to_thread(read_export, self.path)
        if data.get("loggedIn") is False:
            raise Failure("SOURCE_AUTH_FAILED", 401)
        if (
            data.get("format") != "kaixu-wechat-v1"
            or not isinstance(data.get("accountId"), str)
            or not data["accountId"].strip()
            or not isinstance(data.get("groups"), list)
        ):
            raise Failure()
        # 同账号也可能刷新导出或缩小授权范围。旧快照的结果不能再发布。
        if self.snapshot is not None and digest != self.snapshot:
            raise mismatch()
        self.snapshot, self.data = digest, data
        return self.data["accountId"]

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

    async def messages(self, cmd, start, end):
        selected = []
        for row in self.group(cmd.group_id)["messages"]:
            if row["senderId"] not in cmd.member_ids:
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
