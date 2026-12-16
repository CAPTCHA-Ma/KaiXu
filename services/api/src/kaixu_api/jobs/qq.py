"""已授权 HTTPS 网关返回的 QQ 机器人群消息事件。网关负责平台验签与授权绑定。"""

import hashlib
import json

from kaixu_api.modules.intake.schemas import SourceRecord


def group_records(data: bytes, scope: dict[str, list[str]]) -> list[SourceRecord]:
    groups = set(scope.get("groupIds", []))
    events = json.loads(data)
    if not groups or not isinstance(events, list) or len(events) > 500:
        raise ValueError("invalid QQ selection or feed")
    records = {}
    for event in events:
        if event.get("t") not in {"GROUP_AT_MESSAGE_CREATE", "GROUP_MESSAGE_CREATE"}:
            raise ValueError("unsupported QQ event")
        message = event["d"]
        group = message["group_openid"]
        identifier = message["id"]
        if group not in groups or not isinstance(identifier, str) or not identifier.strip():
            raise ValueError("unexpected QQ group or id")
        # 仅保留平台消息身份与必要元数据，不存作者、下载 URL、场景鉴权参数。
        key = hashlib.sha256(json.dumps([group, identifier]).encode()).hexdigest()
        text = message.get("content") or ""
        attachments = [
            {
                "fileName": item.get("filename") or "附件",
                "contentType": item.get("content_type"),
                "sizeBytes": item.get("size"),
            }
            for item in message.get("attachments") or []
        ]
        if not text.strip() and not attachments:
            raise ValueError("empty QQ message")
        title = (text.strip() or "群消息附件").splitlines()[0]
        payload = {
            "originalText": text,
            "occurredAt": message["timestamp"],
            "attachments": attachments,
            "fields": {"title": title.encode("utf-16-le")[:240].decode("utf-16-le", "ignore")},
        }
        version = hashlib.sha256(json.dumps(payload, sort_keys=True).encode()).hexdigest()
        record = SourceRecord(recordId="message:" + key, version=version, **payload)
        if key in records and records[key] != record:
            raise ValueError("conflicting QQ delivery")
        records[key] = record
    return list(records.values())
