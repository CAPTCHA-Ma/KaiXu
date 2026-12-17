"""用户指定的本机只读导出和 NapCat HTTP 接口。不会启动或注入第三方程序。"""

import asyncio
import hashlib
import json
import re
from datetime import datetime
from pathlib import Path

import httpx

from .protocol import SHANGHAI, Failure, file_id, member, mismatch, unique_rows


def port_number(value):
    if not value or not re.fullmatch("[0-9]{1,5}", value) or not 1 <= int(value) <= 65535:
        raise Failure("SOURCE_NOT_CONFIGURED")
    return int(value)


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

    def __init__(self, env, client):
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


READ_ACTIONS = frozenset(
    {
        "get_status",
        "get_login_info",
        "get_group_list",
        "get_group_member_list",
        "get_group_msg_history",
        "get_group_file_url",
    }
)


class OneBot:
    def __init__(self, env, client):
        self.client = client
        port = port_number(env.get("KAIXU_ONEBOT_PORT"))
        self.origin = f"http://127.0.0.1:{port}"
        self.token = env.get("KAIXU_ONEBOT_TOKEN")
        if not self.token:
            raise Failure("SOURCE_NOT_CONFIGURED")
        self.download_hosts = {
            x.strip().lower() for x in env.get("KAIXU_QQ_FILE_HOSTS", "").split(",") if x.strip()
        }

    async def read(self, action, **payload):
        if action not in READ_ACTIONS:
            raise Failure()
        headers = {"Authorization": "Bearer " + self.token}
        async with self.client.stream(
            "POST",
            self.origin + "/" + action,
            json=payload,
            headers=headers,
            follow_redirects=False,
        ) as response:
            if response.status_code in (401, 403):
                raise Failure("SOURCE_AUTH_FAILED", 401)
            if response.status_code >= 500:
                raise Failure("SOURCE_UNAVAILABLE")
            if response.status_code != 200:
                raise Failure()
            raw = bytearray()
            async for chunk in response.aiter_bytes():
                if len(raw) + len(chunk) > 16 * 1024 * 1024:
                    raise Failure()
                raw.extend(chunk)
            result = json.loads(raw)
        if result.get("retcode") in (401, 403):
            raise Failure("SOURCE_AUTH_FAILED", 401)
        if result.get("status") != "ok" or result.get("retcode") != 0:
            raise Failure()
        return result["data"]

    async def account(self):
        state = await self.read("get_status")
        if state.get("online") is False:
            raise Failure("SOURCE_AUTH_FAILED", 401, scan=True)
        if state.get("online") is not True:
            raise Failure()
        user = (await self.read("get_login_info")).get("user_id")
        if not user or str(user) == "0":
            raise Failure("SOURCE_AUTH_FAILED", 401, scan=True)
        return str(user)

    async def groups(self):
        return [
            {"groupId": str(g["group_id"]), "groupName": g["group_name"]}
            for g in await self.read("get_group_list")
        ]

    async def members(self, gid):
        rows = await self.read("get_group_member_list", group_id=gid)
        if any(str(m.get("group_id", gid)) != gid for m in rows):
            raise mismatch()
        return [
            member(m["user_id"], m.get("nickname"), card=m.get("card"), role=m.get("role"))
            for m in rows
        ]

    async def messages(self, cmd, start, end):
        params = {
            "group_id": cmd.group_id,
            "count": 100,
            "reverse_order": True,
            "disable_get_url": True,
            "parse_mult_msg": False,
        }
        selected = []
        seen = set()
        for _ in range(100):
            if await self.account() != cmd.account_id:
                raise mismatch()
            rows = (await self.read("get_group_msg_history", **params))["messages"]
            if not rows:
                break
            for row in rows:
                if (
                    str(row["group_id"]) != cmd.group_id
                    or str(row.get("self_id", cmd.account_id)) != cmd.account_id
                ):
                    raise mismatch()
                sender = str(row["user_id"])
                stamp = datetime.fromtimestamp(int(row["time"]), SHANGHAI)
                if sender in cmd.member_ids and start <= stamp <= end:
                    selected.append(qq_message(row, stamp, sender))
            oldest = min(rows, key=lambda r: (int(r["time"]), int(r.get("message_seq", 0))))
            if len(rows) < 100 or int(oldest["time"]) < start.timestamp():
                break
            cursor = str(oldest["message_seq"])
            if cursor in seen:
                raise Failure()
            seen.add(cursor)
            params["message_seq"] = cursor
        else:
            raise Failure()
        return unique_rows(selected, "messageId")

    async def download(self, cmd, item):
        if not self.download_hosts:
            raise Failure("SOURCE_NOT_CONFIGURED")
        data = await self.read(
            "get_group_file_url", group_id=cmd.group_id, file_id=item["_id"], busid=item["_busid"]
        )
        url = httpx.URL(data["url"])
        if (
            url.scheme != "https"
            or url.host not in self.download_hosts
            or url.port not in (None, 443)
            or url.userinfo
            or url.fragment
        ):
            raise Failure()
        # 新连接不传 OneBot 令牌、Cookie 或重定向目标。
        async with httpx.AsyncClient(trust_env=False, timeout=20) as files:
            async with files.stream("GET", url, follow_redirects=False) as response:
                if response.status_code in (403, 410):
                    raise Failure("FILE_EXPIRED", 409)
                if response.status_code == 404:
                    raise Failure("FILE_MISSING", 409)
                if response.status_code >= 500:
                    raise Failure("SOURCE_UNAVAILABLE")
                if response.status_code != 200:
                    raise Failure()
                async for chunk in response.aiter_bytes(65536):
                    yield chunk


def qq_message(row, stamp, sender):
    profile = row.get("sender") or {}
    if str(profile.get("user_id", sender)) != sender:
        raise mismatch()
    parts = []
    attachments = []
    segments = row["message"]
    if isinstance(segments, str):
        parts.append(segments)
        segments = []
    for segment in segments:
        kind = segment["type"]
        data = segment["data"]
        if kind == "text":
            parts.append(data["text"])
        elif kind == "file":
            raw_id = data.get("file_id") or data.get("file_unique") or data.get("id")
            if not raw_id:
                raise Failure()
            size = data.get("file_size", data.get("size"))
            attachments.append(
                {
                    "sourceAttachmentId": file_id(raw_id),
                    "fileName": data.get("file") or data["name"],
                    "sizeBytes": int(size) if size is not None else None,
                    "contentType": data.get("content_type"),
                    "sha256": data.get("sha256"),
                    "expired": data.get("expired", False),
                    "_id": raw_id,
                    "_busid": data.get("busid", 102),
                }
            )
        elif kind == "reply":
            parts.append("[引用消息]")
        elif kind in ("json", "xml", "forward"):
            parts.append("[卡片]")
        else:
            parts.append("[其他消息]")
    return {
        "messageId": str(row["message_id"]),
        "senderId": sender,
        "senderName": profile.get("card") or profile.get("nickname") or sender,
        "occurredAt": stamp.isoformat(),
        "text": "".join(parts),
        "attachments": attachments,
    }
