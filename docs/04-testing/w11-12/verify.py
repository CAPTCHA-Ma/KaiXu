"""Disposable Android + Windows Room + API W11-12 check. Run only on a fresh W1112_ AVD."""

import asyncio
import logging
import os
import re
import socket
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from uuid import UUID, uuid4

import httpx
import uvicorn
from kaixu_api.core.config import Settings
from kaixu_api.core.database import Base
from kaixu_api.main import create_app
from kaixu_api.modules.collaboration.preview import preview
from sqlalchemy.ext.asyncio import create_async_engine

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / "services/api/tests"))
from check_local_collaboration import BASE, Account

SERIAL, ARGS, OUT = sys.argv[1:]
PACKAGE = "com.kaixu.demo"
ACTIVITY = PACKAGE + "/com.kaixu.android.MainActivity"
APK = ROOT / "apps/client/androidApp/build/outputs/apk/debug/androidApp-debug.apk"


def adb(*args, data=None):
    return subprocess.run(
        ["adb", "-s", SERIAL, *args],
        input=data,
        capture_output=True,
        check=True,
        timeout=60,
    ).stdout


def wait_for(label, *, index=None):
    end = time.monotonic() + 45
    while time.monotonic() < end:
        dump = adb("exec-out", "uiautomator", "dump", "/dev/tty")
        if b"</hierarchy>" not in dump:
            time.sleep(0.5)
            continue
        root = ET.fromstring(
            dump[dump.index(b"<?xml") : dump.index(b"</hierarchy>") + 12]
        )
        nodes = list(root.iter("node"))
        if index is not None:
            fields = [n for n in nodes if n.get("class") == "android.widget.EditText"]
            if len(fields) > index:
                return fields[index], ""
        for node in nodes:
            if label in node.get("text", ""):
                return node, " ".join(n.get("text", "") for n in nodes)
    raise RuntimeError("UI did not reach " + label)


def tap(label, index=None):
    node, _ = wait_for(label, index=index)
    left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
    adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))


def screenshot(name):
    image = adb("exec-out", "screencap", "-p")
    assert image.startswith(b"\x89PNG")
    Path(OUT, name + ".png").write_bytes(image)


def login(email, password):
    wait_for("登录账号")
    for i, value in enumerate([email, password]):
        tap("输入框", i)
        # Only generated hex and the synthetic domain. No credentials in argv or logs.
        adb("shell", data=f"input text {value}\n".encode())
        time.sleep(0.4)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    tap("登录并查看")


def phone_before(email, password):
    adb("shell", "am", "start", "-W", "-n", ACTIVITY)
    tap("在线工作区")
    login(email, password)
    tap("期末展示")
    _, screen = wait_for("已确认原稿")
    assert "私人课程" in screen and "甲的私人课" not in screen
    assert "已确认修订稿" not in screen and "v2" in screen
    screenshot("v2")
    tap("整理展示稿")
    _, screen = wait_for("服务器已确认")
    assert "2026-12-15" in screen and "00:00" not in screen
    screenshot("task")
    tap("返回")
    wait_for("已确认原稿")
    adb("shell", "svc", "wifi", "disable")
    adb("shell", "svc", "data", "disable")
    _, screen = wait_for("网络已断开")
    assert "期末展示" not in screen and "原稿" not in screen
    screenshot("offline")


def reconnect():
    adb("shell", "svc", "data", "enable")
    adb("shell", "svc", "wifi", "enable")


def phone_after():
    reconnect()
    _, screen = wait_for("已确认修订稿")
    assert "v3" in screen and "已确认原稿" not in screen
    screenshot("v3")
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    time.sleep(1)
    adb("shell", "am", "start", "-W", "-n", ACTIVITY)
    wait_for("已确认修订稿")
    tap("返回")
    tap("项目")
    wait_for("期末展示")


def phone_removed():
    tap("期末展示")
    _, screen = wait_for("个人项目")
    assert "期末展示" not in screen and "修订稿" not in screen
    screenshot("after-404")
    tap("个人项目")
    wait_for("查看课程")
    tap("查看课程")
    wait_for("暂无可见的任务")
    _, screen = wait_for("乙的课程")
    assert "查看课程" not in screen


def reauthenticate(email, password):
    tap("刷新")
    _, screen = wait_for("会话已过期")
    assert "乙的课程" not in screen
    screenshot("expired")
    login(email, password)
    _, screen = wait_for("个人项目")
    assert "期末展示" not in screen
    tap("退出")
    wait_for("登录账号")


async def check(port, folder, exchanges):
    async with httpx.AsyncClient(
        base_url=f"http://127.0.0.1:{port}", trust_env=False
    ) as client:
        owner = await Account.register(client, "甲")
        email, password = uuid4().hex[:12] + "@example.test", uuid4().hex
        auth = await client.post(
            BASE + "/auth/register",
            json={
                "email": email,
                "password": password,
                "deviceId": str(uuid4()),
                "displayName": "乙",
            },
        )
        assert auth.status_code == 201
        member = Account(client, auth.json())
        course = await owner.create("COURSE", "甲的私人课")
        project = await owner.create(
            name="期末展示", description="已确认原稿", linkedCourseId=course
        )
        task = str(uuid4())
        await owner.call(
            "POST",
            "/tasks",
            201,
            {
                "id": task,
                "workspaceId": project,
                "title": "整理展示稿",
                "deadlineDate": "2026-12-15",
            },
        )
        client.headers.update(owner.headers)
        data = await preview(client, UUID(project))
        del client.headers["Authorization"]
        path = f"/workspaces/{project}"
        await owner.call("POST", path + ":confirm-sharing", body=data["confirmation"])
        await member.accept(await owner.issue(project))
        membership = await member.membership(project)
        mine = await member.create("COURSE", "乙的课程")
        personal = await member.create(name="个人项目", linkedCourseId=mine)
        java = Path(os.environ["JBR_HOME"], "bin", "java")
        desktop = await asyncio.create_subprocess_exec(
            str(java),
            "@" + str(Path(ARGS).resolve()),
            cwd=folder,
            stdin=asyncio.subprocess.PIPE,
            stdout=asyncio.subprocess.PIPE,
        )
        try:
            desktop.stdin.write(f"{port}\n{email}\n{password}\n{project}\n".encode())
            assert (
                await asyncio.wait_for(desktop.stdout.readline(), 90)
            ).strip() == b"PENDING"
            assert (await member.call("GET", path))["version"] == 2
            print(
                "PASS Windows Room reopened with one pending update. Server v2.",
                flush=True,
            )
            await asyncio.to_thread(phone_before, email, password)
            assert ("GET", path, 200) in exchanges and (
                "GET",
                "/tasks/" + task,
                200,
            ) in exchanges
            count = len(exchanges)
            desktop.stdin.write(b"SYNC\n")
            assert (
                await asyncio.wait_for(desktop.stdout.readline(), 60)
            ).strip() == b"CONFIRMED"
            assert await desktop.wait() == 0
            assert (await member.call("GET", path))["version"] == 3
            assert len(exchanges) == count
            print(
                "PASS Android v2, private course, task, offline. Windows confirmed v3.",
                flush=True,
            )
            await asyncio.to_thread(phone_after)
            assert exchanges[count:].count(("GET", path, 200)) >= 2
            await owner.call(
                "DELETE",
                path + "/members/" + member.id + "?membershipId=" + membership,
                204,
            )
            await asyncio.to_thread(phone_removed)
            pos = exchanges.index(("GET", path, 404))
            assert exchanges[pos + 1] == ("GET", "/workspaces?kind=PROJECT", 200)
            print(
                "PASS Android same ID v3, foreground, 404, same filter, other scope and course."
            )
            # 测试控制端撤销本次合成账号的手机会话，桌面已退出。
            devices = (await member.call("GET", "/devices"))["items"]
            (phone,) = [d for d in devices if not d["current"]]
            await member.call("DELETE", "/devices/" + phone["deviceId"], 204)
            await asyncio.to_thread(reauthenticate, email, password)
            # 从关联进入课程，刷新先复核父项目。父项目拒绝后不能继续读课程。
            assert exchanges[-3] == ("GET", "/workspaces/" + personal, 401)
            assert exchanges[-2:] == [
                ("POST", "/auth/login", 200),
                ("GET", "/workspaces?kind=PROJECT", 200),
            ]
            print("PASS Android 401, login again, independent authorized directory.")
        finally:
            if desktop.returncode is None:
                desktop.kill()
                await desktop.wait()


async def main(folder):
    if not __debug__ or not re.fullmatch(r"emulator-\d+", SERIAL):
        raise RuntimeError("Use a dedicated emulator and run with assertions enabled")
    if (
        not adb("emu", "avd", "name").startswith(b"W1112_")
        or adb("shell", "getprop", "ro.kernel.qemu").strip() != b"1"
        or adb("shell", "pm", "list", "packages", PACKAGE).strip()
    ):
        raise RuntimeError("Use a clean W1112_ emulator")
    Path(OUT).mkdir(exist_ok=True, parents=True)
    url = f"sqlite+aiosqlite:///{folder / 'test.db'}"
    app = create_app(
        Settings(env="test", database_url=url, redis_url=None, debug=False)
    )
    logging.disable(logging.CRITICAL)
    engine = create_async_engine(url)
    async with engine.begin() as conn:
        await conn.run_sync(Base.metadata.create_all)
    await engine.dispose()
    exchanges = []

    @app.middleware("http")
    async def trace(request, call_next):
        result = await call_next(request)
        if request.headers.get("user-agent", "").startswith("Dalvik/"):
            route = request.url.path.removeprefix(BASE)
            if request.url.query:
                route += "?" + request.url.query
            exchanges.append((request.method, route, result.status_code))
        return result

    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        port = listener.getsockname()[1]
        server = uvicorn.Server(
            uvicorn.Config(app, access_log=False, log_level="critical", timeout_keep_alive=65)
        )
        serving = asyncio.create_task(server.serve(sockets=[listener]))
        try:
            while not server.started:
                if serving.done():
                    await serving
                    raise RuntimeError("API startup failed")
                await asyncio.sleep(0.1)
            adb("reverse", "--no-rebind", "tcp:8000", f"tcp:{port}")
            try:
                adb("install", str(APK))
                await check(port, folder, exchanges)
                assert exchanges[0] == ("POST", "/auth/login", 200)
                assert all(
                    (method, route) == ("POST", "/auth/login")
                    or method == "GET"
                    and re.fullmatch(
                        r"/(workspaces(\?kind=PROJECT|/[a-f0-9-]+)?|tasks(\?workspaceId=|/)[a-f0-9-]+)",
                        route,
                    )
                    for method, route, _ in exchanges[1:]
                )
            finally:
                reconnect()
                adb("reverse", "--remove", "tcp:8000")
        finally:
            server.should_exit = True
            await serving


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="w1112-") as directory:
        asyncio.run(main(Path(directory)))
