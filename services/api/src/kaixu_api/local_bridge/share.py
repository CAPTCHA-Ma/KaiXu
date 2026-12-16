"""把用户逐条确认的系统分享合并到专用本机快照，不连接任何服务。"""

import hashlib
import json
import os
import tempfile
from datetime import datetime

from pydantic import BaseModel, ConfigDict, Field, field_validator

from .files import expected, valid_name
from .protocol import SHANGHAI, Failure, Id, file_id, mismatch
from .providers import local_path, read_export

ORIGIN = "kaixu-windows-share-v1"


class Share(BaseModel):
    """只接受用户可见、主动提供的字段。缺失平台标识时使用约定的本机别名。"""

    model_config = ConfigDict(extra="forbid", hide_input_in_errors=True)
    account: Id
    group: Id
    group_name: str = Field(min_length=1, max_length=256)
    sender: Id | None = None
    nickname: str | None = Field(None, min_length=1, max_length=256)
    remark: str | None = Field(None, max_length=256)
    message: Id | None = None
    occurred: str | None = None
    text: str = Field("", max_length=32000)

    @field_validator("account", "group", "group_name", "sender", "nickname", "remark", "message")
    @classmethod
    def visible(cls, value):
        if value is not None and (
            not value.strip() or value != value.strip() or not value.isprintable()
        ):
            raise ValueError
        return value


def checked_path(value):
    path = local_path(value)
    if ".." in path.parts or any(not valid_name(part) for part in path.parts[1:]):
        raise Failure()
    if os.name == "nt":
        import ctypes

        # 不访问映射网络盘；先检查卷，再检查从根目录到目标的每一层。
        if ctypes.windll.kernel32.GetDriveTypeW(path.anchor) != 3:
            raise Failure()
    for part in (*reversed(path.parents), path):
        if part.is_symlink() or part.is_junction():
            raise Failure()
    return path


def attachment(env, selected, size, digest):
    """仅核对用户在专用缓存中选中的一个文件，大小和摘要来自独立的可信信息。"""
    root = checked_path(env.get("KAIXU_WECHAT_CACHE"))
    path = checked_path(selected)
    if (
        path.parent != root
        or not path.is_file()
        or path.stat().st_nlink != 1
        or path.suffix.lower() in {".db", ".sqlite", ".sqlite3", ".db-wal", ".db-shm"}
        or path == checked_path(env.get("KAIXU_WECHAT_EXPORT"))
    ):
        raise Failure("FILE_INVALID", 409)
    key = "md5" if len(digest) == 32 else "sha256"
    item = {"fileName": path.name, "sizeBytes": size, key: digest}
    checks = expected(item, "WECHAT")
    if path.stat().st_size != size:
        raise Failure("FILE_INVALID", 409)
    with path.open("rb") as stream:
        value = hashlib.file_digest(stream, lambda: hashlib.new(key, usedforsecurity=False))
        if value.hexdigest() != checks[key] or os.fstat(stream.fileno()).st_size != size:
            raise Failure("FILE_INVALID", 409)
    return {**item, key: checks[key], "sourceAttachmentId": file_id([path.name, size, checks])}


def upsert(rows, key, values):
    matches = [row for row in rows if row[key] == values[key]]
    if len(matches) > 1:
        raise mismatch()
    if matches:
        return matches[0]
    rows.append(values)
    return values


def merge(data, share, files):
    if (
        data.get("format") != "kaixu-wechat-v1"
        or data.get("origin") != ORIGIN
        or data.get("accountId") != share.account
        or data.get("loggedIn") is False
    ):
        raise mismatch()
    group = upsert(
        data["groups"],
        "groupId",
        {
            "groupId": share.group,
            "members": [],
            "messages": [],
        },
    )
    group["groupName"] = share.group_name
    if not share.sender:
        if any((share.nickname, share.remark, share.message, share.occurred, share.text, files)):
            raise mismatch()
        return
    person = upsert(group["members"], "username", {"username": share.sender})
    if share.nickname:
        person["nickname"] = share.nickname
    if share.remark:
        person["remark"] = share.remark
    if not share.text.strip() and not files:
        if share.message or share.occurred:
            raise mismatch()
        return
    if not share.occurred or " " not in share.occurred and "T" not in share.occurred:
        raise Failure("VALIDATION_FAILED", 400)
    stamp = datetime.fromisoformat(share.occurred)
    if stamp.tzinfo is None:
        stamp = stamp.replace(tzinfo=SHANGHAI)
    when = stamp.astimezone(SHANGHAI).isoformat()
    identifier = share.message or file_id([share.sender, when, share.text, files])
    row = upsert(group["messages"], "messageId", {"messageId": identifier})
    if row.get("senderId", share.sender) != share.sender:
        raise mismatch()
    row.update(
        senderId=share.sender,
        senderName=person.get("nickname") or share.sender,
        occurredAt=when,
        text=share.text,
        attachments=files,
    )


def save_share(env, share: Share, *, selected=None, size=None, digest=""):
    """同目录临时文件原子发布。协作写入互斥，失败不修改上一版。"""
    output = checked_path(env.get("KAIXU_WECHAT_EXPORT"))
    if output.suffix.lower() != ".json" or any((p / ".git").exists() for p in output.parents):
        raise Failure()
    if selected is None and (size is not None or digest):
        raise Failure("FILE_INVALID", 409)
    files = [attachment(env, selected, size, digest)] if selected is not None else []
    lock = output.with_suffix(".json.lock")
    lock.mkdir()
    try:
        old = None
        if output.exists():
            old, data = read_export(output)
        else:
            data = {
                "format": "kaixu-wechat-v1",
                "origin": ORIGIN,
                "accountId": share.account,
                "groups": [],
            }
        merge(data, share, files)
        raw = json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode()
        if len(raw) > 32 * 1024 * 1024:
            raise Failure()
        with tempfile.NamedTemporaryFile(
            dir=output.parent, suffix=".part", delete_on_close=False
        ) as tmp:
            tmp.write(raw)
            tmp.flush()
            os.fsync(tmp.fileno())
            tmp.close()
            if old is None:
                os.link(tmp.name, output)
            else:
                if read_export(output)[0] != old:
                    raise mismatch()
                os.replace(tmp.name, output)
    finally:
        lock.rmdir()
