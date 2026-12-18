"""独立回环服务，不共享 KaiXu 会话、中间件或 OpenAPI。"""

import asyncio
import hmac
import os
import re
from contextlib import nullcontext
from uuid import UUID

import httpx
from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse

from .files import public_file, receive
from .protocol import (
    ACTIONS,
    HOST,
    Command,
    Failure,
    Groups,
    Members,
    Receive,
    mismatch,
    page,
    unique_rows,
)
from .providers import OneBot, WeChat, port_number


def guard(request, secret):
    headers = request.headers
    if headers.getlist("host") != [HOST] or headers.getlist("origin") not in (
        [],
        ["http://" + HOST],
    ):
        raise Failure("FORBIDDEN", 403)
    if "authorization" in headers:
        raise Failure("UNEXPECTED_AUTHORIZATION", 400)
    supplied = headers.getlist("x-kaixu-bridge-token")
    if len(supplied) != 1 or not hmac.compare_digest(supplied[0].encode(), secret):
        raise Failure("SOURCE_AUTH_FAILED", 401)
    if (
        request.url.query
        or headers.get("content-type", "").split(";")[0].strip().lower() != "application/json"
    ):
        raise Failure("VALIDATION_FAILED", 400)


def matching(rows, query, keys):
    query = query.strip().casefold()
    if not query:
        return rows
    return [row for row in rows if any(query in (row[k] or "").casefold() for k in keys)]


async def run(env, platform, action, cmd, secret):
    if action == "login":
        if platform != "QQ":
            raise Failure()
        port = port_number(env.get("KAIXU_NAPCAT_WEBUI_PORT"))
        return {"state": "INTERACTIVE", "loginUrl": f"http://127.0.0.1:{port}/webui/qq_login"}
    connection = (
        httpx.AsyncClient(trust_env=False, timeout=12, follow_redirects=False)
        if platform == "QQ"
        else nullcontext()
    )
    async with connection as client:
        provider = (OneBot if platform == "QQ" else WeChat)(env, client)
        account = await provider.account()
        if action == "status":
            return {"platform": platform, "accountId": account, "state": "READY"}

        async def check_account():
            if await provider.account() != cmd.account_id:
                raise mismatch()

        if account != cmd.account_id:
            raise mismatch()
        groups = unique_rows(await provider.groups(), "groupId")
        if type(cmd) is Groups:
            rows = matching(groups, cmd.query, ("groupName", "groupId"))
        else:
            if cmd.group_id not in {g["groupId"] for g in groups}:
                raise mismatch()
            members = unique_rows(await provider.members(cmd.group_id), "memberId")
            if isinstance(cmd, Members):
                rows = matching(
                    members, cmd.query, ("nickname", "memberId", "card", "remark", "username")
                )
            else:
                if not set(cmd.member_ids) <= {m["memberId"] for m in members}:
                    raise mismatch()
                rows = unique_rows(await provider.messages(cmd, *cmd.window()), "messageId")
                if isinstance(cmd, Receive):
                    matches = [
                        a
                        for row in rows
                        if row["messageId"] == cmd.message_id
                        for a in row["attachments"]
                        if a["sourceAttachmentId"] == cmd.source_attachment_id
                    ]
                    if not matches:
                        raise Failure("FILE_MISSING", 409)
                    if len(matches) != 1:
                        raise Failure("FILE_AMBIGUOUS", 409)
                    return await receive(env, platform, provider, cmd, matches[0], check_account)
                trusted_qq = platform == "QQ" and provider.trusted_files
                for row in rows:
                    row["attachments"] = [
                        public_file(a, platform, trusted_qq=trusted_qq) for a in row["attachments"]
                    ]
                rows.sort(key=lambda r: (r["occurredAt"], r["messageId"]), reverse=True)
        await check_account()
        return page(platform, cmd, rows, secret)


def create_bridge(env=None):
    env = os.environ if env is None else env
    token = env.get("KAIXU_BRIDGE_TOKEN", "")
    if not re.fullmatch(r"[A-Za-z0-9_-]{43,128}", token) or len(set(token)) < 12:
        raise RuntimeError("请在本机生成独立的随机桥接令牌。")
    secret = token.encode()
    app = FastAPI(openapi_url=None, docs_url=None, redoc_url=None, redirect_slashes=False)
    running: dict[tuple[str, UUID], tuple[Command, asyncio.Task]] = {}

    async def dispatch(platform, action, cmd):
        key = (platform, cmd.request_id)
        if action == "cancel":
            task = running.get(key)
            return {"cancelled": bool(task and task[1].cancel())}
        if key in running:
            raise Failure("VALIDATION_FAILED", 409)
        # 同平台单个桌面视图，切换选择后旧操作不可返回成功或发布文件。
        for (kind, _), (prior, task) in running.items():
            if kind != platform:
                continue
            if (
                getattr(cmd, "account_id", None)
                and getattr(prior, "account_id", None)
                and cmd.account_id != prior.account_id
            ) or (
                getattr(cmd, "group_id", None)
                and getattr(prior, "group_id", None)
                and cmd.group_id != prior.group_id
            ):
                task.cancel()
        task = asyncio.create_task(run(env, platform, action, cmd, secret))
        running[key] = (cmd, task)
        try:
            async with asyncio.timeout(120):
                return await task
        except asyncio.CancelledError:
            raise Failure("CANCELLED", 409) from None
        finally:
            running.pop(key, None)

    @app.post("/v1/{platform}/{action}")
    async def bridge(request: Request, platform: str, action: str):
        headers = {"Cache-Control": "no-store"}
        try:
            guard(request, secret)
            if platform not in ("QQ", "WECHAT") or action not in ACTIONS:
                raise Failure("FORBIDDEN", 403)
            data = bytearray()
            async for chunk in request.stream():
                if len(data) + len(chunk) > 131072:
                    raise Failure("VALIDATION_FAILED", 400)
                data.extend(chunk)
            try:
                cmd = ACTIONS[action].model_validate_json(data)
            except ValueError:
                raise Failure("VALIDATION_FAILED", 400) from None
            try:
                result = await dispatch(platform, action, cmd)
                return JSONResponse(result, headers=headers)
            except Failure:
                raise
            except (TimeoutError, httpx.HTTPError):
                raise Failure("SOURCE_UNAVAILABLE") from None
            except Exception:
                # 受控目录、名称、上游正文和解析异常都不得进入响应或日志。
                raise Failure() from None
        except Failure as exc:
            return JSONResponse(exc.body, status_code=exc.status, headers=headers)

    return app
