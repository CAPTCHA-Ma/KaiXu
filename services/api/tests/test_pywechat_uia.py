"""实验性纯只读 UIA 微信适配器与门控端点单元测试（仅使用合成替身，零真实数据）。"""

import ast
import hashlib
import json
import secrets
from datetime import datetime
from pathlib import Path
from uuid import uuid4

import httpx
import pytest

from kaixu_api.local_bridge import pywechat_uia
from kaixu_api.local_bridge.app import create_bridge
from kaixu_api.local_bridge.protocol import ACTIONS, HOST, SHANGHAI, Failure
from kaixu_api.local_bridge.pywechat_uia import (
    EXPERIMENTAL_ENV_FLAG,
    MIN_COOLDOWN_SECONDS,
    READONLY_CAPABILITIES,
    RawUiaAttachment,
    RawUiaGroup,
    RawUiaMember,
    RawUiaMessage,
    RawUiaSnapshot,
)

BASE = "http://" + HOST
TOKEN = "X-KaiXu-Bridge-Token"
WX = "/v1/WECHAT/"
REFRESH_PATH = WX + "experimental-uia-refresh"


def req_body(**kw):
    return {"requestId": str(uuid4()), **kw}


class FakeClock:
    def __init__(self, start: float = 1000.0):
        self.now = start

    def __call__(self) -> float:
        return self.now

    def advance(self, seconds: float) -> None:
        self.now += seconds


class SyntheticUiaReader:
    def __init__(self, snapshots: list[RawUiaSnapshot | Exception]):
        self._snapshots = list(snapshots)
        self.calls: list[tuple[tuple[str, ...], int]] = []

    def capture(
        self, *, group_names: tuple[str, ...], max_messages_per_group: int
    ) -> RawUiaSnapshot:
        self.calls.append((group_names, max_messages_per_group))
        item = self._snapshots.pop(0) if len(self._snapshots) > 1 else self._snapshots[0]
        if isinstance(item, Exception):
            raise item
        return item


def make_synthetic_snapshot(
    *,
    account_id: str = "synthetic-acc-1",
    group_name: str = "合成课程群",
    text: str = "合成通知：本周五前提交实验报告",
    occurred_at: str | None = None,
    logged_in: bool = True,
) -> RawUiaSnapshot:
    when = occurred_at or datetime.now(SHANGHAI).replace(microsecond=0).isoformat()
    sample_bytes = b"synthetic-attachment-bytes"
    return RawUiaSnapshot(
        account_id=account_id,
        logged_in=logged_in,
        groups=(
            RawUiaGroup(
                group_name=group_name,
                members=(
                    RawUiaMember(nickname="合成助教甲", remark="助教", card="TA-甲"),
                    RawUiaMember(nickname="合成同学乙"),
                ),
                messages=(
                    RawUiaMessage(
                        sender_name="合成助教甲",
                        text=text,
                        occurred_at=when,
                        attachments=(
                            RawUiaAttachment(
                                file_name="synthetic-guide.pdf",
                                size_bytes=len(sample_bytes),
                                sha256=hashlib.sha256(sample_bytes).hexdigest(),
                            ),
                        ),
                    ),
                ),
            ),
        ),
    )


def write_initial_snapshot(path: Path, account_id: str = "synthetic-acc-1") -> str:
    payload = {
        "format": "kaixu-wechat-v1",
        "accountId": account_id,
        "groups": [
            {
                "groupId": "seed-group",
                "groupName": "初始合成群",
                "members": [{"username": "seed-u1", "nickname": "初始成员"}],
                "messages": [],
            }
        ],
    }
    raw = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    path.write_bytes(raw)
    return hashlib.sha256(raw).hexdigest()


@pytest.mark.parametrize("flag_value", [None, "", "false", "FALSE", "0", "1", "yes"])
async def test_experimental_endpoint_disabled_by_default_returns_404(tmp_path, flag_value):
    token = secrets.token_urlsafe(32)
    export_path = tmp_path / "snapshot.json"
    env = {"KAIXU_BRIDGE_TOKEN": token, "KAIXU_WECHAT_EXPORT": str(export_path)}
    if flag_value is not None:
        env[EXPERIMENTAL_ENV_FLAG] = flag_value

    reader = SyntheticUiaReader([make_synthetic_snapshot()])
    app = create_bridge(env, uia_reader=reader, clock=FakeClock())
    headers = {TOKEN: token, "Origin": BASE}
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url=BASE) as client:
        resp = await client.post(REFRESH_PATH, headers=headers, json=req_body())
        assert resp.status_code == 404
        assert resp.json()["code"] == "NOT_FOUND"
        assert resp.headers["cache-control"] == "no-store"
        assert str(export_path) not in resp.text
        assert not export_path.exists()
        assert reader.calls == []


async def test_experimental_endpoint_enforces_guard_and_validation(tmp_path, caplog):
    token = secrets.token_urlsafe(32)
    export_path = tmp_path / "snapshot.json"
    env = {
        "KAIXU_BRIDGE_TOKEN": token,
        "KAIXU_WECHAT_EXPORT": str(export_path),
        EXPERIMENTAL_ENV_FLAG: "true",
    }
    clock = FakeClock()
    reader = SyntheticUiaReader([make_synthetic_snapshot()])
    app = create_bridge(env, uia_reader=reader, clock=clock)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url=BASE) as client:
        for headers, status, code in [
            ({}, 401, "SOURCE_AUTH_FAILED"),
            ({TOKEN: "wrong-token"}, 401, "SOURCE_AUTH_FAILED"),
            ({TOKEN: token, "Origin": "http://localhost:17881"}, 403, "FORBIDDEN"),
            ({TOKEN: token, "Host": "evil.example"}, 403, "FORBIDDEN"),
            ({TOKEN: token, "Authorization": "Bearer secret-jwt"}, 400, "UNEXPECTED_AUTHORIZATION"),
        ]:
            resp = await client.post(REFRESH_PATH, headers=headers, json=req_body())
            assert resp.status_code == status and resp.json()["code"] == code
            assert "secret-jwt" not in resp.text + caplog.text

        # 参数校验失败不得消耗冷却配额，也不得触发 UIA 读取。
        valid_headers = {TOKEN: token, "Origin": BASE}
        for invalid_payload in [
            req_body(sendMessage="forbidden"),
            req_body(exportPath=str(export_path)),
            req_body(maxMessagesPerGroup=0),
            req_body(maxMessagesPerGroup=True),
            req_body(groupNames=["   "]),
        ]:
            resp = await client.post(REFRESH_PATH, headers=valid_headers, json=invalid_payload)
            assert resp.status_code == 400 and resp.json()["code"] == "VALIDATION_FAILED"
        assert reader.calls == []

        # 随后合法请求立即成功（未被前面的 400 消耗冷却）。
        ok = await client.post(REFRESH_PATH, headers=valid_headers, json=req_body())
        assert ok.status_code == 200
        assert len(reader.calls) == 1


async def test_atomic_refresh_updates_snapshot_version_and_hides_paths(tmp_path, caplog):
    token = secrets.token_urlsafe(32)
    export_path = tmp_path / "private-uia-snapshot.json"
    old_version = write_initial_snapshot(export_path)
    env = {
        "KAIXU_BRIDGE_TOKEN": token,
        "KAIXU_WECHAT_EXPORT": str(export_path),
        EXPERIMENTAL_ENV_FLAG: "true",
    }
    clock = FakeClock()
    reader = SyntheticUiaReader([make_synthetic_snapshot(text="第一轮合成 UIA 消息")])
    app = create_bridge(env, uia_reader=reader, clock=clock)
    headers = {TOKEN: token, "Origin": BASE}

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url=BASE, headers=headers
    ) as client:
        before_status = await client.post(WX + "status", json=req_body())
        assert before_status.status_code == 200
        assert before_status.json()["snapshotVersion"] == old_version

        refresh = await client.post(
            REFRESH_PATH,
            json=req_body(groupNames=["合成课程群"], maxMessagesPerGroup=10),
        )
        assert refresh.status_code == 200
        assert refresh.headers["cache-control"] == "no-store"
        body = refresh.json()
        assert body["platform"] == "WECHAT"
        assert body["accountId"] == "synthetic-acc-1"
        assert body["state"] == "READY"
        assert body["experimental"] is True
        assert body["cooldownSeconds"] == MIN_COOLDOWN_SECONDS
        assert body["groupCount"] == 1
        assert body["messageCount"] == 1
        assert body["snapshotVersion"] != old_version
        # 零本机路径、零令牌泄露。
        assert str(export_path) not in refresh.text + caplog.text
        assert export_path.name not in refresh.text + caplog.text
        assert token not in refresh.text + caplog.text
        # 无残留临时文件或锁目录。
        assert not list(tmp_path.glob("*.part"))
        assert not list(tmp_path.glob("*.lock"))

        # 既有 /status 立即观察到新的 snapshotVersion。
        after_status = await client.post(WX + "status", json=req_body())
        assert after_status.status_code == 200
        assert after_status.json()["snapshotVersion"] == body["snapshotVersion"]

        # 既有 groups / members / messages 契约完全兼容新生成的标准快照。
        groups = (
            await client.post(WX + "groups", json=req_body(accountId="synthetic-acc-1"))
        ).json()["items"]
        assert len(groups) == 1 and groups[0]["groupName"] == "合成课程群"
        gid = groups[0]["groupId"]

        members = (
            await client.post(
                WX + "members", json=req_body(accountId="synthetic-acc-1", groupId=gid)
            )
        ).json()["items"]
        assert {m["nickname"] for m in members} == {"合成助教甲", "合成同学乙"}
        ta_id = next(m["memberId"] for m in members if m["nickname"] == "合成助教甲")

        msgs = (
            await client.post(
                WX + "messages",
                json=req_body(accountId="synthetic-acc-1", groupId=gid, memberIds=[ta_id], days=7),
            )
        ).json()["items"]
        assert len(msgs) == 1
        assert msgs[0]["text"] == "第一轮合成 UIA 消息"
        assert msgs[0]["occurredAt"].endswith("+08:00")


async def test_cooldown_enforces_120s_minimum_with_429_and_retry_after(tmp_path):
    token = secrets.token_urlsafe(32)
    export_path = tmp_path / "cooldown-snapshot.json"
    env = {
        "KAIXU_BRIDGE_TOKEN": token,
        "KAIXU_WECHAT_EXPORT": str(export_path),
        EXPERIMENTAL_ENV_FLAG: "true",
        # 尝试调低到 5 秒也必须被服务端强制钳位到 >= 120 秒。
        "KAIXU_EXPERIMENTAL_PYWECHAT_UIA_COOLDOWN_SECONDS": "5",
    }
    clock = FakeClock(start=2000.0)
    reader = SyntheticUiaReader(
        [
            make_synthetic_snapshot(text="第一次只读抓取"),
            make_synthetic_snapshot(text="冷却后第二次只读抓取"),
        ]
    )
    app = create_bridge(env, uia_reader=reader, clock=clock)
    headers = {TOKEN: token, "Origin": BASE}

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url=BASE, headers=headers
    ) as client:
        first = await client.post(REFRESH_PATH, json=req_body())
        assert first.status_code == 200
        v1 = first.json()["snapshotVersion"]

        clock.advance(0.5)
        limited_early = await client.post(REFRESH_PATH, json=req_body())
        assert limited_early.status_code == 429
        assert limited_early.json()["code"] == "SOURCE_RATE_LIMITED"
        assert limited_early.headers["retry-after"] == "120"
        assert limited_early.headers["cache-control"] == "no-store"

        clock.advance(118.6)  # total elapsed = 119.1s -> remaining 0.9s -> ceil = 1
        limited_late = await client.post(REFRESH_PATH, json=req_body())
        assert limited_late.status_code == 429
        assert limited_late.json()["code"] == "SOURCE_RATE_LIMITED"
        assert limited_late.headers["retry-after"] == "1"
        assert len(reader.calls) == 1

        clock.advance(0.9)  # total elapsed = 120.0s
        second = await client.post(REFRESH_PATH, json=req_body())
        assert second.status_code == 200
        assert second.json()["snapshotVersion"] != v1
        assert len(reader.calls) == 2


async def test_validation_or_write_failure_preserves_old_snapshot(tmp_path, monkeypatch):
    token = secrets.token_urlsafe(32)
    export_path = tmp_path / "stable-snapshot.json"
    old_version = write_initial_snapshot(export_path)
    old_bytes = export_path.read_bytes()
    env = {
        "KAIXU_BRIDGE_TOKEN": token,
        "KAIXU_WECHAT_EXPORT": str(export_path),
        EXPERIMENTAL_ENV_FLAG: "true",
    }
    clock = FakeClock(start=5000.0)
    reader = SyntheticUiaReader(
        [
            # 1) 未登录
            make_synthetic_snapshot(logged_in=False),
            # 2) 非法时间戳（缺少日期/时间格式）
            make_synthetic_snapshot(occurred_at="not-a-timestamp"),
            # 3) 账号含非法路径字符
            make_synthetic_snapshot(account_id="C:\\Users\\secret"),
            # 4) 合法数据，但 os.replace 失败
            make_synthetic_snapshot(text="应回滚的新快照"),
        ]
    )
    app = create_bridge(env, uia_reader=reader, clock=clock)
    headers = {TOKEN: token, "Origin": BASE}

    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=app), base_url=BASE, headers=headers
    ) as client:
        # Case 1: logged_in=False -> 401
        r1 = await client.post(REFRESH_PATH, json=req_body())
        assert r1.status_code == 401 and r1.json()["code"] == "SOURCE_AUTH_FAILED"
        assert export_path.read_bytes() == old_bytes

        # Case 2: invalid timestamp -> 503
        clock.advance(125.0)
        r2 = await client.post(REFRESH_PATH, json=req_body())
        assert r2.status_code == 503 and r2.json()["code"] == "SOURCE_BLOCKED"
        assert export_path.read_bytes() == old_bytes

        # Case 3: path-like accountId -> 503
        clock.advance(125.0)
        r3 = await client.post(REFRESH_PATH, json=req_body())
        assert r3.status_code == 503 and r3.json()["code"] == "SOURCE_BLOCKED"
        assert export_path.read_bytes() == old_bytes

        # Case 4: os.replace raises OSError -> 503 and cleans up .part + .lock
        def fail_replace(_src, _dst):
            raise OSError("disk full")

        monkeypatch.setattr(pywechat_uia.os, "replace", fail_replace)
        clock.advance(125.0)
        r4 = await client.post(REFRESH_PATH, json=req_body())
        assert r4.status_code == 503 and r4.json()["code"] == "SOURCE_BLOCKED"
        assert export_path.read_bytes() == old_bytes
        assert not list(tmp_path.glob("*.part"))
        assert not list(tmp_path.glob("*.lock"))

        # 旧快照依然可读且版本不变
        status = await client.post(WX + "status", json=req_body())
        assert status.status_code == 200
        assert status.json()["snapshotVersion"] == old_version


def test_oversized_snapshot_rejected_without_touching_existing_file(tmp_path, monkeypatch):
    export_path = tmp_path / "size-capped.json"
    write_initial_snapshot(export_path)
    before = export_path.read_bytes()
    env = {"KAIXU_WECHAT_EXPORT": str(export_path)}

    monkeypatch.setattr(pywechat_uia, "MAX_EXPORT", 128)
    payload = pywechat_uia.normalize_snapshot(make_synthetic_snapshot(text="x" * 200))
    with pytest.raises(Failure) as exc_info:
        pywechat_uia.write_snapshot_atomic(env, payload)
    assert exc_info.value.status == 503
    assert export_path.read_bytes() == before
    assert not list(tmp_path.glob("*.part"))
    assert not list(tmp_path.glob("*.lock"))


def test_static_readonly_and_zero_send_redlines():
    """静态 AST + 源码检查：严禁引入发消息/写操作、内存读取或数据库解密。"""
    bridge_dir = Path(pywechat_uia.__file__).parent
    adapter_source = (bridge_dir / "pywechat_uia.py").read_text(encoding="utf-8")
    tree = ast.parse(adapter_source)

    forbidden_tokens = {
        "send_msg",
        "send_messages",
        "send_messages_to_friend",
        "send_messages_to_friends",
        "send_audios_to_friend",
        "reply_with_quote",
        "auto_reply",
        "auto_reply_messages",
        "auto_reply_to_friend",
        "AutoReply",
        "add_new_friend",
        "FriendSettings",
        "voice_call",
        "video_call",
        "open_red_packet",
        "click_input",
        "type_keys",
        "send_keys",
        "pyautogui",
        "ReadProcessMemory",
        "OpenProcess",
        "sqlcipher",
        "pysqlcipher3",
        "sqlite3",
        "WeChatAuto",
        "Narrator",
    }

    imported_names: set[str] = set()
    called_names: set[str] = set()
    referenced_names: set[str] = set()

    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            for alias in node.names:
                imported_names.update(alias.name.split("."))
        elif isinstance(node, ast.ImportFrom):
            if node.module:
                imported_names.update(node.module.split("."))
            for alias in node.names:
                imported_names.add(alias.name)
        elif isinstance(node, ast.Call):
            if isinstance(node.func, ast.Name):
                called_names.add(node.func.id)
            elif isinstance(node.func, ast.Attribute):
                called_names.add(node.func.attr)
        elif isinstance(node, ast.Name):
            referenced_names.add(node.id)
        elif isinstance(node, ast.Attribute):
            referenced_names.add(node.attr)

    all_symbols = imported_names | called_names | referenced_names
    violations = sorted(all_symbols & forbidden_tokens)
    assert not violations, f"发现禁止的写操作/内存/解密符号: {violations}"

    # 确认标准只读动作白名单未被扩展任何写操作。
    assert set(ACTIONS.keys()) == {"status", "groups", "members", "messages", "receive", "cancel"}
    assert READONLY_CAPABILITIES == frozenset(
        {"probe_window", "read_groups", "read_members", "read_messages"}
    )
