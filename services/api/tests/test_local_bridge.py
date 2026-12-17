"""只使用合成导出、ASGI 与 MockTransport。禁止访问真实账号或文件。"""

import asyncio
import hashlib
import json
import secrets
from datetime import datetime, timedelta
from uuid import uuid4

import httpx
import pytest

from kaixu_api.local_bridge import files
from kaixu_api.local_bridge.app import create_bridge
from kaixu_api.local_bridge.protocol import HOST, SHANGHAI, Failure
from kaixu_api.local_bridge.providers import READ_ACTIONS
from kaixu_api.local_bridge.share import Share, save_share

BASE = "http://" + HOST
TOKEN = "X-KaiXu-Bridge-Token"
QQ = "/v1/QQ/"
WX = "/v1/WECHAT/"
USER = {"accountId": "a"}
GROUP = {**USER, "groupId": "g"}
SCOPE = {**GROUP, "memberIds": ["u1"]}
FILE = {**SCOPE, "messageId": "m", "sourceAttachmentId": "f"}
DATA = b"demo"
SHA = hashlib.sha256(DATA).hexdigest()


def body(**kw):
    return {"requestId": str(uuid4()), **kw}


@pytest.fixture
async def local(tmp_path):
    env = {"KAIXU_BRIDGE_TOKEN": secrets.token_urlsafe(32)}
    cache = tmp_path / "cache"
    output = tmp_path / "out"
    cache.mkdir()
    output.mkdir()
    env.update(KAIXU_WECHAT_CACHE=str(cache), KAIXU_RECEIVE_DIR=str(output))
    app = create_bridge(env)
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url=BASE) as c:
        yield c, env, cache, output


def export(env, cache, **file):
    path = cache.parent / "source.json"
    env["KAIXU_WECHAT_EXPORT"] = str(path)

    def msg(identifier, user, days):
        return {
            "messageId": identifier,
            "senderId": user,
            "senderName": "合成",
            "occurredAt": (datetime.now(SHANGHAI) - timedelta(days=days, seconds=1)).isoformat(),
            "text": "仅本机",
            "attachments": [
                {
                    "fileName": "demo.txt",
                    "sizeBytes": 4,
                    "sourceAttachmentId": "f",
                    "sha256": SHA,
                    **file,
                }
            ],
        }

    data = {
        "format": "kaixu-wechat-v1",
        "accountId": "a",
        "groups": [
            {
                "groupId": "g",
                "groupName": "群一",
                "members": [
                    {"username": "u1", "nickname": "甲", "remark": "备注", "card": "Lab-甲"},
                    {"username": "u2", "nickname": "乙"},
                ],
                "messages": [
                    msg("m", "u1", 0),
                    msg("m2", "u2", 1),
                    msg("old", "u1", 7),
                    msg("too-old", "u1", 90),
                ],
            },
            {"groupId": "g2", "groupName": "群二", "members": [], "messages": []},
        ],
    }
    path.write_text(json.dumps(data), encoding="utf-8")


@pytest.mark.parametrize("algorithm", ["sha256", "md5"])
async def test_windows_share_to_bridge_refresh(local, caplog, algorithm):
    client, env, cache, output = local
    client.headers[TOKEN] = env["KAIXU_BRIDGE_TOKEN"]
    path = cache.parent / "shares.json"
    env["KAIXU_WECHAT_EXPORT"] = str(path)

    async def items(action, **scope):
        response = await client.post(WX + action, json=body(**scope))
        assert response.status_code == 200
        return response.json()["items"]

    base = {"account": "a", "group": "g", "group_name": "群一"}
    save_share(env, Share(account="a", group="g2", group_name="群二"))
    save_share(env, Share(**base, sender="u2", nickname="乙"))
    sender = dict(**base, sender="u1", nickname="甲", remark="备注")
    stamp = datetime.now(SHANGHAI).replace(tzinfo=None, microsecond=0).isoformat(" ")
    first = Share(**sender, occurred=stamp, text="本机合成正文")
    save_share(env, first)
    snapshot = path.read_bytes()
    save_share(env, first)
    assert snapshot == path.read_bytes()
    assert len(await items("groups", **USER)) == 2
    assert len(await items("members", **GROUP)) == 2
    assert (await items("members", **GROUP, query="备注"))[0]["memberId"] == "u1"
    assert not await items("messages", **GROUP, memberIds=["u2"])
    (message,) = await items("messages", **SCOPE)
    assert message["text"] == first.text and message["occurredAt"].endswith("+08:00")
    selected = cache / "demo.txt"
    selected.write_bytes(DATA)
    updated = Share(**sender, occurred=stamp, message=message["messageId"], text="更新后")
    digest = hashlib.new(algorithm, DATA, usedforsecurity=False).hexdigest()
    save_share(env, updated, selected=selected, size=len(DATA), digest=digest.upper())
    (new,) = await items("messages", **SCOPE)
    assert new["messageId"] == message["messageId"] and new["text"] == updated.text
    (attachment,) = new["attachments"]
    assert attachment["status"] == "AVAILABLE" and digest not in str(attachment)
    command = dict(
        **SCOPE, messageId=new["messageId"], sourceAttachmentId=attachment["sourceAttachmentId"]
    )
    selected.write_bytes(b"xxxx")
    result = await client.post(WX + "receive", json=body(**command))
    assert result.json()["code"] == "FILE_INVALID" and not list(output.iterdir())
    selected.write_bytes(DATA)
    result = await client.post(WX + "receive", json=body(**command))
    assert result.json()["sha256"] == SHA and (output / selected.name).read_bytes() == DATA
    assert first.text not in caplog.text and updated.text not in caplog.text
    assert str(cache) not in path.read_text(encoding="utf8")


async def test_share_rejects_scope_and_file_errors(local, monkeypatch):
    _, env, cache, _ = local
    path = cache.parent / "shares.json"
    env["KAIXU_WECHAT_EXPORT"] = str(path)
    source = Share(
        account="a",
        group="g",
        group_name="群",
        sender="u1",
        message="m",
        occurred="2026-10-01T09:00:00+08:00",
        text="仅合成",
    )
    save_share(env, source)
    before = path.read_bytes()
    selected = cache / "demo.txt"
    selected.write_bytes(DATA)
    outside = cache.parent / "demo.txt"
    outside.write_bytes(DATA)
    for file, size, digest in (
        (selected, 5, SHA),
        (selected, 4, ""),
        (selected, 4, "0" * 64),
        (outside, 4, SHA),
        (cache / ".." / "demo.txt", 4, SHA),
    ):
        with pytest.raises(Failure):
            save_share(env, source, selected=file, size=size, digest=digest)
    for change in ({"account": "b"}, {"sender": "u2"}, {"sender": None}, {"occurred": None}):
        with pytest.raises(Failure):
            save_share(env, source.model_copy(update=change))

    def fail(*args):
        raise OSError

    monkeypatch.setattr(files.os, "replace", fail)
    with pytest.raises(OSError):
        save_share(env, source.model_copy(update={"text": "新版本"}))
    assert path.read_bytes() == before
    assert not list(cache.parent.glob("*.part")) and not list(cache.parent.glob("*.lock"))
    export(env, cache)
    with pytest.raises(Failure):
        save_share(env, source)


async def test_guards_login_and_no_send(local, caplog):
    c, env, *_ = local
    token = env["KAIXU_BRIDGE_TOKEN"]
    with pytest.raises(RuntimeError):
        create_bridge({"KAIXU_BRIDGE_TOKEN": "0" * 64})
    for headers, status, code in [
        ({}, 401, "SOURCE_AUTH_FAILED"),
        ({TOKEN: "invalid"}, 401, "SOURCE_AUTH_FAILED"),
        ({"Origin": "http://localhost:17881"}, 403, "FORBIDDEN"),
        ({"Host": "spoof.example"}, 403, "FORBIDDEN"),
        ({"Authorization": "unexpected-secret"}, 400, "UNEXPECTED_AUTHORIZATION"),
    ]:
        r = await c.post(QQ + "status", headers=headers, json=body(unexpected="private-field"))
        assert r.status_code == status and r.json()["code"] == code
        assert "unexpected-secret" not in r.text + caplog.text and "private-field" not in r.text
    c.headers.update({TOKEN: token, "Origin": BASE})
    for action in ["send_msg", "send_group_msg", "send_private_msg", "unknown"]:
        assert (await c.post(QQ + action, json=body())).status_code == 403
    assert READ_ACTIONS == {
        "get_login_info",
        "get_status",
        "get_group_list",
        "get_group_member_list",
        "get_group_msg_history",
        "get_group_file_url",
        "get_msg",
        "get_file",
    }
    for action in ["login", "status"]:
        assert (await c.post(QQ + action, json=body())).json()["code"] == "SOURCE_NOT_CONFIGURED"
    env["KAIXU_NAPCAT_WEBUI_PORT"] = "6099?unsafe"
    assert (await c.post(QQ + "login", json=body())).status_code == 503
    env["KAIXU_NAPCAT_WEBUI_PORT"] = "6099"
    r = await c.post(QQ + "login", json=body())
    assert r.json() == {"state": "INTERACTIVE", "loginUrl": "http://127.0.0.1:6099/webui/qq_login"}
    assert r.headers["cache-control"] == "no-store" and token not in caplog.text


async def test_export_scoped_paging_and_time(local):
    c, env, cache, _ = local
    c.headers[TOKEN] = env["KAIXU_BRIDGE_TOKEN"]
    env["KAIXU_WECHAT_EXPORT"] = str(cache / "missing")
    assert (await c.post(WX + "status", json=body())).json()["code"] == "SOURCE_BLOCKED"
    (cache / "missing").write_text('{"loggedIn":false}', encoding="utf8")
    assert (await c.post(WX + "status", json=body())).json()["code"] == "SOURCE_AUTH_FAILED"
    export(env, cache)
    assert (await c.post(WX + "status", json=body())).json()["accountId"] == "a"
    for action, req, key in [("groups", USER, "groupId"), ("members", GROUP, "memberId")]:
        r = (await c.post(WX + action, json=body(**req, limit=1))).json()
        assert r["hasMore"] and r["nextCursor"]
        second = (
            await c.post(WX + action, json=body(**req, limit=1, cursor=r["nextCursor"]))
        ).json()
        assert r["items"][0][key] != second["items"][0][key] and not second["hasMore"]
    for query in ("甲", "备注", "U1", " laB- "):
        r = (await c.post(WX + "members", json=body(**GROUP, query=query))).json()
        assert len(r["items"]) == 1 and r["items"][0]["username"] == "u1"
        assert r["items"][0]["card"] == "Lab-甲" and r["items"][0]["nickname"] == "甲"
        assert r["items"][0]["remark"] == "备注"
    second = (await c.post(WX + "members", json=body(**GROUP, query="U2"))).json()
    assert second["items"][0]["card"] is None
    for days in (0, 91, True):
        assert (await c.post(WX + "messages", json=body(**SCOPE, days=days))).status_code == 400
    for args, ids in [
        ({}, ["m"]),
        ({"days": 1}, ["m"]),
        ({"days": 90}, ["m", "old"]),
        ({"memberIds": ["u1", "u2"]}, ["m", "m2"]),
    ]:
        rows = (await c.post(WX + "messages", json=body(**{**SCOPE, **args}))).json()["items"]
        assert [r["messageId"] for r in rows] == ids and rows[0]["occurredAt"].endswith("+08:00")
        assert SHA not in str(rows)
    for fields in [{"accountId": "a2"}, {"groupId": "missing"}, {"memberIds": ["unknown"]}]:
        assert (await c.post(WX + "messages", json=body(**{**SCOPE, **fields}))).status_code == 403


async def test_group_query_before_paging_and_bound_cursor(local):
    c, env, cache, _ = local
    c.headers[TOKEN] = env["KAIXU_BRIDGE_TOKEN"]
    export(env, cache)
    path = cache.parent / "source.json"
    data = json.loads(path.read_text("utf8"))
    data["groups"].extend(
        [
            {"groupId": "AB1", "groupName": "Lab"},
            {"groupId": "lab2", "groupName": "讨论组"},
        ]
    )
    path.write_text(json.dumps(data), encoding="utf8")

    async def groups(query, cursor=None):
        return await c.post(WX + "groups", json=body(**USER, limit=1, query=query, cursor=cursor))

    query = " laB "
    first = (await groups(query)).json()
    assert first["items"] == [{"groupId": "AB1", "groupName": "Lab"}] and first["hasMore"]
    second = (await groups(query, first["nextCursor"])).json()
    assert second["items"] == [{"groupId": "lab2", "groupName": "讨论组"}]
    assert not second["hasMore"] and second["nextCursor"] is None
    assert (await groups("AB", first["nextCursor"])).status_code == 400
    assert (await groups("  ")).json()["items"][0]["groupId"] == "g"
    assert (await groups("x" * 256)).json()["items"] == []
    for invalid in (None, 1, "x" * 257):
        assert (await groups(invalid)).status_code == 400
    assert (await c.post(WX + "messages", json=body(**SCOPE, query="x"))).status_code == 400


async def test_unique_atomic_receive(local, monkeypatch):
    c, env, cache, output = local
    c.headers[TOKEN] = env["KAIXU_BRIDGE_TOKEN"]

    async def receive(**kw):
        return await c.post(WX + "receive", json=body(**{**FILE, **kw}))

    for name in ("CON.txt", "..", "a/b", "a\\b", "X:ADS", "a.", "com1.py", "LPT1 "):
        export(env, cache, fileName=name)
        r = await receive()
        assert r.status_code == 409 and r.json()["code"] == "FILE_INVALID"
    export(env, cache, expired=True)
    assert (await receive()).json()["code"] == "FILE_EXPIRED"
    export(env, cache)
    assert (await receive()).json()["code"] == "FILE_MISSING"
    assert (await receive(allowUiDownload=True)).json()["code"] == "SOURCE_BLOCKED"
    export(env, cache, sha256=None, md5=hashlib.md5(DATA, usedforsecurity=False).hexdigest())
    src = cache / "demo.txt"
    src.write_bytes(b"xxxx")
    assert (await receive()).json()["code"] == "FILE_INVALID"
    src.write_bytes(DATA)
    (cache / "duplicate").mkdir()
    dup = cache / "duplicate/demo.txt"
    dup.write_bytes(DATA)
    assert (await receive()).json()["code"] == "FILE_AMBIGUOUS"
    assert not list(output.iterdir())
    dup.write_bytes(b"xxxx")
    assert (await receive(allowUiDownload=True)).json()["sha256"] == SHA
    assert (output / "demo.txt").read_bytes() == DATA
    assert (await receive()).json()["code"] == "FILE_EXISTS"
    assert (await receive(messageId="old")).json()["code"] == "FILE_MISSING"
    assert not list(output.glob("*.part"))


@pytest.mark.parametrize("change", ["cancel", "account", "group"])
async def test_cancel_during_file_copy(local, monkeypatch, change):
    c, env, cache, output = local
    c.headers[TOKEN] = env["KAIXU_BRIDGE_TOKEN"]
    export(env, cache)
    (cache / "demo.txt").write_bytes(DATA)
    event = asyncio.Event()
    original = files.verify

    async def stall(chunks, stream, item, checks):
        if stream is not None and str(stream.name).endswith(".part"):
            event.set()
            await asyncio.sleep(20)
        return await original(chunks, stream, item, checks)

    monkeypatch.setattr(files, "verify", stall)
    req = body(**FILE)
    work = asyncio.create_task(c.post(WX + "receive", json=req))
    await asyncio.wait_for(event.wait(), 5)
    if change == "cancel":
        r = await c.post(WX + "cancel", json={"requestId": req["requestId"]})
        assert r.json() == {"cancelled": True}
    elif change == "group":
        await c.post(WX + "members", json=body(**USER, groupId="g2"))
    else:
        await c.post(WX + "groups", json=body(accountId="b"))
    assert (await work).json()["code"] == "CANCELLED" and not list(output.iterdir())


async def test_onebot_login_scoping_and_file(local, monkeypatch, caplog):
    c, env, cache, output = local
    c.headers[TOKEN] = env["KAIXU_BRIDGE_TOKEN"]
    env.update(
        KAIXU_ONEBOT_PORT="3000",
        KAIXU_ONEBOT_TOKEN=secrets.token_urlsafe(32),
        KAIXU_QQ_FILE_HOSTS="files.example",
    )
    mode = "offline"

    def handler(req):
        if req.url.host == "files.example":
            assert "authorization" not in req.headers and req.method == "GET"
            return httpx.Response(200, content=DATA)
        assert req.url.host == "127.0.0.1" and req.method == "POST"
        assert req.headers["Authorization"] == "Bearer " + env["KAIXU_ONEBOT_TOKEN"]
        if mode == "error":
            return httpx.Response(500, text="do-not-forward")
        if mode == "timeout":
            raise httpx.ReadTimeout("private")
        if mode == "invalid":
            return httpx.Response(401)
        payload = json.loads(req.content)
        event = {
            "group_id": 1,
            "self_id": 2,
            "user_id": 3,
            "message_id": 42,
            "message_seq": 42,
            "time": int(datetime.now(SHANGHAI).timestamp()) - 10,
            "sender": {"nickname": "Alice", "card": "A"},
            "message": [
                {"type": "text", "data": {"text": "test"}},
                {"type": "reply", "data": {"id": "xyz"}},
                {
                    "type": "file",
                    "data": {
                        "file_id": "/synthetic",
                        "file": "demo.txt",
                        "file_size": "4",
                        "sha256": SHA,
                    },
                },
            ],
        }
        actions = {
            "get_status": {"online": mode != "offline"},
            "get_login_info": {"user_id": 2},
            "get_group_list": [{"group_id": 1, "group_name": "group"}],
            "get_group_member_list": [
                {"group_id": 1, "user_id": 3, "nickname": "Alice", "card": "A", "role": "admin"}
            ],
            "get_group_msg_history": {
                "messages": []
                if "message_seq" in payload
                else [event, dict(event, user_id=4, message_id=43)]
            },
            "get_group_file_url": {"url": "https://files.example/demo"},
        }
        if "group_id" in payload:
            assert str(payload["group_id"]) == "1"
        return httpx.Response(
            200, json={"status": "ok", "retcode": 0, "data": actions[req.url.path[1:]]}
        )

    cls = httpx.AsyncClient
    monkeypatch.setattr(
        httpx, "AsyncClient", lambda **kw: cls(transport=httpx.MockTransport(handler), **kw)
    )
    for mode, code in [
        ("offline", "SOURCE_AUTH_FAILED"),
        ("invalid", "SOURCE_AUTH_FAILED"),
        ("timeout", "SOURCE_UNAVAILABLE"),
        ("error", "SOURCE_UNAVAILABLE"),
    ]:
        r = await c.post(QQ + "status", json=body())
        assert r.json()["code"] == code and "do-not-forward" not in r.text
        if mode == "offline":
            assert r.json()["state"] == "SCAN_REQUIRED"
    mode = "ready"
    assert (await c.post(QQ + "status", json=body())).json()["accountId"] == "2"
    for query in ("gROup", "1"):
        groups = await c.post(QQ + "groups", json=body(accountId="2", query=query))
        assert groups.json()["items"] == [{"groupId": "1", "groupName": "group"}]
    member = (
        await c.post(QQ + "members", json=body(accountId="2", groupId="1", query="A"))
    ).json()["items"][0]
    assert member["memberId"] == "3" and member["card"] == "A" and member["role"] == "admin"
    req = body(accountId="2", groupId="1", memberIds=["3"])
    rows = (await c.post(QQ + "messages", json=req)).json()["items"]
    assert len(rows) == 1 and rows[0]["text"] == "test[引用消息]" and "/synthetic" not in str(rows)
    req.update(messageId="42", sourceAttachmentId=rows[0]["attachments"][0]["sourceAttachmentId"])
    assert (await c.post(QQ + "receive", json=req)).json()["sha256"] == SHA
    assert (output / "demo.txt").read_bytes() == DATA
    assert env["KAIXU_ONEBOT_TOKEN"] not in caplog.text and "do-not-forward" not in caplog.text


async def test_user_initiated_download_rechecks_digest(local, monkeypatch):
    c, env, cache, out = local
    c.headers[TOKEN] = env["KAIXU_BRIDGE_TOKEN"]
    export(env, cache)
    clicks = []

    async def download(env, item, root):
        clicks.append(item["fileName"])
        candidate = root / item["fileName"]
        candidate.write_bytes(b"bad!")
        return [candidate]

    monkeypatch.setattr(files, "visible_download", download)
    assert (await c.post(WX + "receive", json=body(**FILE))).json()["code"] == "FILE_MISSING"
    assert not clicks
    response = await c.post(WX + "receive", json=body(**FILE, allowUiDownload=True))
    assert response.json()["code"] == "FILE_INVALID"
    assert clicks == ["demo.txt"] and not list(out.iterdir())
    (cache / "demo.txt").write_bytes(DATA)
    result = await c.post(WX + "receive", json=body(**FILE, allowUiDownload=True))
    assert result.json()["sha256"] == SHA and clicks == ["demo.txt"]


async def test_onebot_history_pages_and_order(monkeypatch):
    from kaixu_api.local_bridge.protocol import Messages
    from kaixu_api.local_bridge.providers import OneBot

    client = OneBot(
        {"KAIXU_ONEBOT_PORT": "3000", "KAIXU_ONEBOT_TOKEN": secrets.token_urlsafe(32)}, None
    )
    cmd = Messages(**body(**SCOPE))
    now = int(datetime.now(SHANGHAI).timestamp())

    def event(n):
        return {
            "self_id": "a",
            "group_id": "g",
            "message_id": n,
            "message_seq": n,
            "user_id": "u1",
            "time": now - 200 + n,
            "message": [{"type": "text", "data": {"text": "test"}}],
        }

    pages = []

    async def response(action, **params):
        if action == "get_status":
            return {"online": True}
        if action == "get_login_info":
            return {"user_id": "a"}
        assert action == "get_group_msg_history" and params["group_id"] == "g"
        pages.append(params.get("message_seq"))
        if len(pages) == 1:
            return {"messages": [event(n) for n in range(2, 102)]}
        return {"messages": [event(1), event(2)] if len(pages) == 2 else []}

    monkeypatch.setattr(client, "read", response)
    rows = await client.messages(cmd, *cmd.window())
    assert len(rows) == 101 and pages == [None, "2", "1"]


async def test_replaced_export_cannot_publish(local, monkeypatch):
    c, env, cache, output = local
    c.headers[TOKEN] = env["KAIXU_BRIDGE_TOKEN"]
    export(env, cache)
    (cache / "demo.txt").write_bytes(DATA)
    original = files.verify

    async def replace(chunks, stream, item, checks):
        digest = await original(chunks, stream, item, checks)
        if stream is not None:
            # 同账号撤去原群，已经核验的文件也要丢弃。
            (cache.parent / "source.json").write_text(
                '{"accountId":"a","format":"kaixu-wechat-v1","groups":[]}', encoding="utf8"
            )
        return digest

    monkeypatch.setattr(files, "verify", replace)
    r = await c.post(WX + "receive", json=body(**FILE))
    assert r.status_code == 403 and r.json()["code"] == "SOURCE_SCOPE_MISMATCH"
    assert not list(output.iterdir())


def test_untrusted_qq_cache_requires_independent_sha():
    from kaixu_api.local_bridge.protocol import Failure

    with pytest.raises(Failure, match="FILE_INVALID"):
        files.expected({"fileName": "ok", "sizeBytes": 4, "md5": "a" * 32}, "QQ")
