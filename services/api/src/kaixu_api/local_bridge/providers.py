"""用户指定的本机只读导出和 NapCat HTTP 接口。不会启动或注入第三方程序。"""

import asyncio
import hashlib
import json
import re
from datetime import datetime
from pathlib import Path

import httpx

from .protocol import SHANGHAI, Failure, file_id, member, mismatch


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
        "get_msg",
        "get_file",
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
        self.cache_dir = env.get("KAIXU_QQ_FILE_CACHE_DIR")
        self.trusted_files = bool(self.cache_dir or self.download_hosts)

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
        selected = {}
        cursors = set()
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
                    or row.get("message_type", "group") != "group"
                ):
                    raise mismatch()
                sender = str(row["user_id"])
                stamp = datetime.fromtimestamp(int(row["time"]), SHANGHAI)
                if sender in cmd.member_ids and start <= stamp <= end:
                    message = qq_message(row, stamp, sender)
                    mid = message["messageId"]
                    # 跨页名片等展示信息可能变化。按 ID 保留首条，授权依据冲突则拒绝。
                    previous = selected.setdefault(mid, message)
                    if not mid or any(
                        previous[key] != message[key]
                        for key in ("senderId", "occurredAt", "attachments")
                    ):
                        raise Failure()
            # NapCat 可缩小每页条数、重复边界记录，起点同一秒还可能有更多消息。
            oldest = min(rows, key=history_order)
            if int(oldest["time"]) < start.timestamp():
                break
            cursor = history_cursor(oldest)
            if not cursor or cursor in cursors:
                raise Failure()
            cursors.add(cursor)
            params["message_seq"] = cursor
        else:
            raise Failure()
        return list(selected.values())

    async def confirm_file(self, cmd, item):
        """在历史授权范围内复查精确消息，拒绝同群其他已选成员的同名附件。"""
        row = await self.read("get_msg", message_id=cmd.message_id)
        if (
            str(row.get("group_id")) != cmd.group_id
            or str(row.get("message_id")) != cmd.message_id
            or str(row.get("self_id", cmd.account_id)) != cmd.account_id
            or row.get("message_type", "group") != "group"
            or str(row.get("user_id")) != item["_sender"]
            or row.get("time") is None
            or int(row["time"]) != item["_time"]
        ):
            raise mismatch()
        stamp = datetime.fromtimestamp(item["_time"], SHANGHAI)
        matches = [
            a
            for a in qq_message(row, stamp, item["_sender"])["attachments"]
            if a["sourceAttachmentId"] == cmd.source_attachment_id
        ]
        if not matches:
            raise Failure("FILE_MISSING", 409)
        if len(matches) != 1:
            raise Failure("FILE_AMBIGUOUS", 409)
        current = matches[0]
        if current.get("expired"):
            raise Failure("FILE_EXPIRED", 409)
        if any(current[k] != item[k] for k in ("_id", "fileName", "sizeBytes")):
            raise Failure("FILE_INVALID", 409)
        return current

    async def locate_file(self, cmd, item):
        if self.cache_dir:
            data = await self.read("get_file", file_id=item["_id"])
        else:
            if not self.download_hosts:
                raise Failure("SOURCE_NOT_CONFIGURED")
            data = await self.read(
                "get_group_file_url",
                group_id=cmd.group_id,
                file_id=item["_id"],
                busid=item["_busid"],
            )
        if (
            not isinstance(data, dict)
            or str(data.get("group_id", cmd.group_id)) != cmd.group_id
            or str(data.get("message_id", cmd.message_id)) != cmd.message_id
            or str(data.get("file_id", item["_id"])) != str(item["_id"])
            or any(data[k] != item["fileName"] for k in ("file_name", "name") if k in data)
            or any(
                byte_count(data[key]) != item["sizeBytes"]
                for key in ("file_size", "size")
                if key in data
            )
        ):
            raise Failure("FILE_INVALID", 409)
        return data

    async def download(self, data):
        if not self.download_hosts:
            raise Failure("SOURCE_NOT_CONFIGURED")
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


def history_cursor(row):
    return str(row.get("message_seq") or row["message_id"])


def history_order(row):
    cursor = history_cursor(row)
    # 序号通常为数字，兼容仅提供不透明消息 ID 的上游。
    return int(row["time"]), int(cursor) if re.fullmatch("-?[0-9]+", cursor) else 0


def byte_count(value):
    if type(value) is int and value >= 0:
        return value
    if isinstance(value, str) and re.fullmatch("[0-9]{1,20}", value):
        return int(value)
    return None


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
            size = byte_count(data.get("file_size", data.get("size")))
            if "size" in data and byte_count(data["size"]) != size:
                size = None
            attachments.append(
                {
                    "sourceAttachmentId": file_id(raw_id),
                    "fileName": data.get("file") or data.get("name"),
                    "sizeBytes": size,
                    "contentType": data.get("content_type"),
                    "sha256": data.get("sha256"),
                    "md5": data.get("md5"),
                    "file_sha256": data.get("file_sha256"),
                    "file_md5": data.get("file_md5"),
                    "expired": data.get("expired", False),
                    "_sender": sender,
                    "_time": int(row["time"]),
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
