"""独立回环服务，不共享 KaiXu 会话、中间件或 OpenAPI。"""

import asyncio
import hmac
import os
import re
from uuid import UUID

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
from .providers import StatusCache, WeChat
from .pywechat_uia import (
    CooldownGuard,
    ExperimentalUiaRefresh,
    PyWeChatUiaReader,
    is_experimental_uia_enabled,
    refresh_via_uia,
)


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


async def run(env, action, cmd, secret, cache):
    if action == "status":
        return await asyncio.to_thread(cache.status, env)
    provider = WeChat(env)
    account = await provider.account()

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
            roster = {m["memberId"] for m in members}
            selected = set(cmd.member_ids)
            if not selected <= roster:
                raise mismatch()
            if not isinstance(cmd, Receive) and cmd.all_members:
                selected = roster
            rows = unique_rows(await provider.messages(cmd, selected, *cmd.window()), "messageId")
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
                return await receive(env, cmd, matches[0], check_account)
            for row in rows:
                row["attachments"] = [public_file(a) for a in row["attachments"]]
            rows.sort(key=lambda r: (r["occurredAt"], r["messageId"]), reverse=True)
    await check_account()
    return page("WECHAT", cmd, rows, secret)


def create_bridge(env=None, *, uia_reader=None, clock=None):
    env = os.environ if env is None else env
    token = env.get("KAIXU_BRIDGE_TOKEN", "")
    if not re.fullmatch(r"[A-Za-z0-9_-]{43,128}", token) or len(set(token)) < 12:
        raise RuntimeError("请在本机生成独立的随机桥接令牌。")
    secret = token.encode()
    app = FastAPI(openapi_url=None, docs_url=None, redoc_url=None, redirect_slashes=False)
    cache = StatusCache()
    running: dict[UUID, tuple[Command, asyncio.Task]] = {}
    uia_cooldown = CooldownGuard(clock=clock)
    reader = uia_reader if uia_reader is not None else PyWeChatUiaReader()

    async def dispatch(action, cmd):
        key = cmd.request_id
        if action == "cancel":
            task = running.get(key)
            return {"cancelled": bool(task and task[1].cancel())}
        if key in running:
            raise Failure("VALIDATION_FAILED", 409)
        # 切换选择后旧操作不可返回成功或发布文件。
        for prior, task in running.values():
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
        task = asyncio.create_task(run(env, action, cmd, secret, cache))
        running[key] = (cmd, task)
        try:
            async with asyncio.timeout(120):
                return await task
        except asyncio.CancelledError:
            raise Failure("CANCELLED", 409) from None
        finally:
            running.pop(key, None)

    @app.post("/v1/WECHAT/experimental-uia-refresh")
    async def experimental_uia_refresh(request: Request):
        headers = {"Cache-Control": "no-store"}
        try:
            if not is_experimental_uia_enabled(env):
                raise Failure("NOT_FOUND", 404)
            guard(request, secret)
            data = bytearray()
            async for chunk in request.stream():
                if len(data) + len(chunk) > 131072:
                    raise Failure("VALIDATION_FAILED", 400)
                data.extend(chunk)
            try:
                cmd = ExperimentalUiaRefresh.model_validate_json(data)
            except ValueError:
                raise Failure("VALIDATION_FAILED", 400) from None
            try:
                async with asyncio.timeout(120):
                    result = await asyncio.to_thread(
                        refresh_via_uia,
                        env,
                        cmd,
                        reader=reader,
                        cooldown=uia_cooldown,
                    )
                return JSONResponse(result, headers=headers)
            except Failure:
                raise
            except TimeoutError:
                raise Failure("SOURCE_UNAVAILABLE") from None
            except Exception:
                # 受控目录、名称、上游正文和解析异常都不得进入响应或日志。
                raise Failure() from None
        except Failure as exc:
            return JSONResponse(
                exc.body, status_code=exc.status, headers={**headers, **exc.headers}
            )

    @app.post("/v1/WECHAT/{action}")
    async def bridge(request: Request, action: str):
        headers = {"Cache-Control": "no-store"}
        try:
            guard(request, secret)
            if action not in ACTIONS:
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
                result = await dispatch(action, cmd)
                return JSONResponse(result, headers=headers)
            except Failure:
                raise
            except TimeoutError:
                raise Failure("SOURCE_UNAVAILABLE") from None
            except Exception:
                # 受控目录、名称、上游正文和解析异常都不得进入响应或日志。
                raise Failure() from None
        except Failure as exc:
            return JSONResponse(
                exc.body, status_code=exc.status, headers={**headers, **exc.headers}
            )

    return app
