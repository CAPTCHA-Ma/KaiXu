"""#110 合成 OneBot 回归。只从已认证的桥接入口访问临时目录和 MockTransport。"""

import asyncio
import hashlib
import json
import os
import secrets
from copy import deepcopy
from datetime import datetime, timedelta
from types import SimpleNamespace
from uuid import uuid4

import httpx
import pytest

from kaixu_api.local_bridge import files
from kaixu_api.local_bridge.app import create_bridge
from kaixu_api.local_bridge.protocol import HOST, SHANGHAI, Selection, file_id

END = datetime(2026, 12, 17, 10, tzinfo=SHANGHAI)
START = END - timedelta(days=7)
T = int(START.timestamp())
DATA = b"demo"
SHA = hashlib.sha256(DATA).hexdigest()
MD5 = hashlib.md5(DATA, usedforsecurity=False).hexdigest()
RAW = "/opaque-id"
SCOPE = {"accountId": "2", "groupId": "1", "memberIds": ["3"]}
FILE = {"messageId": "42", "sourceAttachmentId": file_id(RAW)}


def event(mid, when, sender=3, **extra):
    return {
        "group_id": 1,
        "self_id": 2,
        "user_id": sender,
        "message_id": mid,
        "time": when,
        "message": [{"type": "text", "data": {"text": "合成消息"}}],
        **extra,
    }


@pytest.fixture
async def qq(tmp_path, monkeypatch):
    cache = tmp_path / "cache"
    output = tmp_path / "out"
    cache.mkdir()
    output.mkdir()
    path = cache / "nested" / "demo.txt"
    path.parent.mkdir()
    path.write_bytes(DATA)
    env = {
        "KAIXU_BRIDGE_TOKEN": secrets.token_urlsafe(32),
        "KAIXU_ONEBOT_TOKEN": secrets.token_urlsafe(32),
        "KAIXU_ONEBOT_PORT": "3000",
        "KAIXU_RECEIVE_DIR": str(output),
        "KAIXU_QQ_FILE_CACHE_DIR": str(cache),
    }
    segment = {"file_id": RAW, "file": "demo.txt", "file_size": "4"}
    row = event(42, T + 1, message=[{"type": "file", "data": segment}])
    state = SimpleNamespace(
        cache=cache,
        output=output,
        path=path,
        env=env,
        calls=[],
        cursors=[],
        segment=segment,
        row=row,
        current=deepcopy(row),
        result={"file": str(path), "file_name": "demo.txt", "file_size": "4"},
        pages={None: [row], "42": []},
        url={"url": "https://files.example/download"},
        payload=DATA,
    )

    def handler(req):
        if req.url.host != "127.0.0.1":
            assert str(req.url) == "https://files.example/download"
            assert "authorization" not in req.headers and "cookie" not in req.headers
            state.calls.append("GET")
            return httpx.Response(200, content=state.payload)
        assert req.method == "POST" and req.url.port == 3000
        assert req.headers["Authorization"] == "Bearer " + env["KAIXU_ONEBOT_TOKEN"]
        payload = json.loads(req.content)
        action = req.url.path[1:]
        state.calls.append(action)
        if action == "get_group_msg_history":
            assert payload["group_id"] == "1" and payload["count"] == 100
            cursor = payload.get("message_seq")
            state.cursors.append(cursor)
            data = {"messages": state.pages[cursor]}
        else:
            if action == "get_msg":
                assert payload == {"message_id": "42"}
            if action == "get_file":
                assert payload == {"file_id": RAW}
            if action == "get_group_file_url":
                assert payload == {"group_id": "1", "file_id": RAW, "busid": 102}
            data = {
                "get_status": {"online": True},
                "get_login_info": {"user_id": 2},
                "get_group_list": [{"group_id": 1, "group_name": "合成群"}],
                "get_group_member_list": [{"user_id": 3}, {"user_id": 4}],
                "get_msg": state.current,
                "get_file": state.result,
                "get_group_file_url": state.url,
            }[action]
        return httpx.Response(200, json={"retcode": 0, "status": "ok", "data": data})

    monkeypatch.setattr(Selection, "window", lambda self: (START, END))
    async with httpx.AsyncClient(
        transport=httpx.ASGITransport(app=create_bridge(env)),
        base_url="http://" + HOST,
        headers={"X-KaiXu-Bridge-Token": env["KAIXU_BRIDGE_TOKEN"]},
    ) as client:
        cls = httpx.AsyncClient
        monkeypatch.setattr(
            httpx, "AsyncClient", lambda **kw: cls(transport=httpx.MockTransport(handler), **kw)
        )

        async def post(action="receive", **fields):
            body = {"requestId": str(uuid4())}
            if action != "cancel":
                body.update(SCOPE)
            if action == "receive":
                body.update(FILE)
            return await client.post("/v1/QQ/" + action, json={**body, **fields})

        state.post = post
        yield state


async def test_short_pages_overlap_and_inclusive_window(qq):
    # 连续 20 条短页，首尾记录乱序，时间窗两端等值，第二页最旧记录缺序号。
    first = [event(n, T + n, 4) for n in range(41, 59)]
    first += [event(60, int(END.timestamp())), event(40, T + 40, 4, message_seq=140)]
    second = [event(n, T + n, 4) for n in range(22, 40)]
    second += [first[-1], event(21, T, message_seq=None)]
    qq.pages = {
        None: first,
        "140": second,
        "21": [dict(second[-1], sender={"card": "更新名片"}), event(20, T), event(19, T - 1)],
    }
    response = await qq.post("messages", limit=2)
    assert response.status_code == 200 and qq.cursors == [None, "140", "21"]
    page = response.json()
    assert [m["messageId"] for m in page["items"]] == ["60", "21"]
    last = (await qq.post("messages", limit=2, cursor=page["nextCursor"])).json()
    assert [m["messageId"] for m in last["items"]] == ["20"]
    assert not last["hasMore"] and "get_msg" not in qq.calls and "get_file" not in qq.calls


@pytest.mark.parametrize("count", [2, 100])
async def test_stalled_cursor_or_page_limit_never_publishes_partial_results(qq, count):
    qq.pages = {None: [event(101, T + 101)]}
    for n in range(101, 102 - count, -1):
        qq.pages[str(n)] = [event(n if count == 2 else n - 1, T + n)]
    result = await qq.post("messages")
    assert result.status_code == 503 and result.json()["code"] == "SOURCE_BLOCKED"
    assert len(qq.cursors) == count and "items" not in result.json()


@pytest.mark.parametrize("payload", [DATA, b"", b"x" * 65537])
async def test_authorized_cache_without_digest(qq, payload):
    qq.path.write_bytes(payload)
    qq.segment["file_size"] = str(len(payload))
    detail = qq.current["message"][0]["data"]
    detail["name"] = detail.pop("file")
    detail["file_size"] = len(payload)
    qq.result["file_size"] = str(len(payload))
    listing = await qq.post("messages")
    attachment = listing.json()["items"][0]["attachments"][0]
    assert attachment["status"] == "AVAILABLE" and attachment["sizeBytes"] == len(payload)
    assert RAW not in listing.text and "get_msg" not in qq.calls and "get_file" not in qq.calls
    result = await qq.post(sourceAttachmentId=attachment["sourceAttachmentId"])
    assert result.json() == {
        "fileName": "demo.txt",
        "status": "VERIFIED",
        "sizeBytes": len(payload),
        "sha256": hashlib.sha256(payload).hexdigest(),
    }
    assert [a for a in qq.calls if a in ("get_msg", "get_file")] == ["get_msg", "get_file"]
    target = qq.output / "demo.txt"
    assert target.read_bytes() == payload
    target.write_bytes(b"existing")
    await rejected(qq, "FILE_EXISTS")
    assert target.read_bytes() == b"existing" and qq.calls.count("get_file") == 1


async def rejected(qq, code="FILE_INVALID", status=409, **fields):
    response = await qq.post(**fields)
    assert response.status_code == status and response.json()["code"] == code
    assert not list(qq.output.glob("*.part"))
    if code != "FILE_EXISTS":
        assert not list(qq.output.iterdir())


@pytest.mark.parametrize("field", ["group_id", "message_id", "user_id", "time", "self_id"])
async def test_get_msg_must_still_match_selected_event(qq, field):
    qq.current[field] = 4
    await rejected(qq, "SOURCE_SCOPE_MISMATCH", 403, memberIds=["3", "4"])
    assert "get_file" not in qq.calls


async def test_mismatched_selections_and_attachment(qq):
    await rejected(qq, "SOURCE_SCOPE_MISMATCH", 403, groupId="9")
    await rejected(qq, "FILE_MISSING", memberIds=["4"])
    await rejected(qq, "FILE_MISSING", sourceAttachmentId="other")
    await rejected(qq, "FILE_MISSING", messageId="other")
    assert "get_msg" not in qq.calls
    segment = qq.current["message"][0]["data"]
    segment["file_id"] = "other"
    await rejected(qq, "FILE_MISSING")
    segment.update(file_id=RAW, file="other.txt")
    await rejected(qq)
    segment["file"] = "demo.txt"
    qq.current["message"] *= 2
    await rejected(qq, "FILE_AMBIGUOUS")
    assert "get_file" not in qq.calls


async def test_mismatched_get_file_metadata_and_invalid_name(qq):
    original = qq.result.copy()
    for change in (
        {"file_id": "other"},
        {"file_name": "other.txt"},
        {"file_size": "5"},
        {"group_id": 9},
        {"message_id": 9},
    ):
        qq.result = {**original, **change}
        await rejected(qq)
    qq.result = original
    qq.segment["file"] = "../demo.txt"
    before = qq.calls.count("get_msg")
    await rejected(qq)
    assert qq.calls.count("get_msg") == before


async def test_conflicting_digests_and_md5_only(qq):
    qq.segment["md5"] = MD5
    qq.current["message"][0]["data"]["md5"] = "0" * 32
    await rejected(qq)
    assert "get_file" not in qq.calls
    qq.current["message"][0]["data"]["md5"] = MD5
    assert (await qq.post()).json()["sha256"] == SHA


@pytest.mark.parametrize("size", [None, -1, True, 4.5, "4.0", "unknown"])
async def test_exact_size_required(qq, size):
    qq.segment["file_size"] = size
    await rejected(qq)
    assert "get_msg" not in qq.calls


async def test_invalid_components_and_length(qq):
    outside = qq.cache.parent / "demo.txt"
    outside.write_bytes(DATA)
    qq.env["KAIXU_QQ_FILE_HOSTS"] = "files.example"
    for value in (
        None,
        str(outside),
        str(qq.cache),
        str(qq.path.parent),
        "demo.txt",
        str(qq.cache / ".." / "demo.txt"),
        r"\\server\share\demo.txt",
        "//server/share/demo.txt",
        str(qq.path) + ":stream",
    ):
        qq.result["file"] = value
        await rejected(qq)
    qq.result["file"] = str(qq.path)
    for value in ("relative", r"\\server\share", str(qq.path)):
        qq.env["KAIXU_QQ_FILE_CACHE_DIR"] = value
        await rejected(qq)
    qq.env["KAIXU_QQ_FILE_CACHE_DIR"] = str(qq.cache)
    for value in (DATA + b"x", DATA[:-1]):
        qq.path.write_bytes(value)
        await rejected(qq)
    assert "GET" not in qq.calls


async def test_hard_link_rejected(qq):
    link = qq.cache / "link"
    os.link(qq.path, link)
    qq.result["file"] = str(link)
    await rejected(qq)


async def test_symlink_and_parent_rejected(qq):
    link = qq.cache / "link"
    qq.result["file"] = str(link)
    try:
        link.symlink_to(qq.path)
    except OSError as exc:
        if getattr(exc, "winerror", None) == 1314:
            pytest.skip("Windows 当前用户无符号链接权限，目录联接另测")
        raise
    await rejected(qq)
    link.unlink()
    link.symlink_to(qq.path.parent, target_is_directory=True)
    qq.result["file"] = str(link / qq.path.name)
    await rejected(qq)
    qq.env["KAIXU_QQ_FILE_CACHE_DIR"] = str(link)
    await rejected(qq)


@pytest.mark.skipif(os.name != "nt", reason="Windows 目录联接")
async def test_windows_junction_inside_cache(qq):
    import _winapi

    link = qq.cache / "junction"
    _winapi.CreateJunction(str(qq.path.parent), str(link))
    assert link.is_junction()
    qq.result["file"] = str(link / qq.path.name)
    await rejected(qq)
    qq.env["KAIXU_QQ_FILE_CACHE_DIR"] = str(link)
    await rejected(qq)


@pytest.mark.parametrize("layer", ["history", "message", "file"])
async def test_all_upstream_digests_must_match(qq, layer):
    data = {
        "history": qq.segment,
        "message": qq.current["message"][0]["data"],
        "file": qq.result,
    }[layer]
    for sha, md5 in (("0" * 64, MD5), (SHA, "0" * 32), (SHA, "invalid")):
        data.update(sha256=sha, md5=md5)
        await rejected(qq)
    data.update(sha256=SHA.upper(), md5=MD5.upper())
    assert (await qq.post()).json()["sha256"] == SHA


async def test_legacy_cache_cannot_substitute_for_authorized_download(qq):
    del qq.env["KAIXU_QQ_FILE_CACHE_DIR"]
    qq.env["KAIXU_QQ_CACHE"] = str(qq.cache)
    qq.path.write_bytes(b"fake")
    listing = (await qq.post("messages")).json()
    assert listing["items"][0]["attachments"][0]["status"] == "UNVERIFIED"
    await rejected(qq)
    qq.env["KAIXU_QQ_FILE_HOSTS"] = "files.example"
    for url in ("https://other.example/x", "http://files.example/x", "https://files.example:441/x"):
        qq.url["url"] = url
        await rejected(qq, "SOURCE_BLOCKED", 503)
    assert "GET" not in qq.calls
    qq.url["url"] = "https://files.example/download"
    qq.payload = b"x"
    await rejected(qq)
    qq.payload = DATA
    assert (await qq.post()).json()["sha256"] == SHA
    assert (qq.output / "demo.txt").read_bytes() == DATA
    assert "get_file" not in qq.calls


async def test_cancel_mid_copy_and_race_at_publish(qq, monkeypatch):
    ready = asyncio.Event()
    original = files.qq_cached

    async def stall(*args):
        yield DATA[:1]
        ready.set()
        await asyncio.sleep(30)

    monkeypatch.setattr(files, "qq_cached", stall)
    rid = str(uuid4())
    task = asyncio.create_task(qq.post(requestId=rid))
    await asyncio.wait_for(ready.wait(), 5)
    assert list(qq.output.glob("*.part"))
    assert (await qq.post("cancel", requestId=rid)).json() == {"cancelled": True}
    assert (await task).json()["code"] == "CANCELLED" and not list(qq.output.iterdir())
    monkeypatch.setattr(files, "qq_cached", original)
    link = os.link

    def concurrent_create(src, dst):
        dst.write_bytes(b"existing")
        link(src, dst)

    monkeypatch.setattr(os, "link", concurrent_create)
    await rejected(qq, "FILE_EXISTS")
    assert (qq.output / "demo.txt").read_bytes() == b"existing"
