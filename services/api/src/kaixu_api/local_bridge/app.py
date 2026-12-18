"""独立回环服务，不共享 KaiXu 会话、中间件或 OpenAPI。"""

import asyncio
import hmac
import os
import re
import threading
from uuid import UUID

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse
from starlette.requests import ClientDisconnect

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
from .providers import MAX_EXPORT, StatusCache, WeChat
from .snapshot_import import SnapshotImport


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


async def read_body(request, *, importing):
    limit = MAX_EXPORT if importing else 131072
    data = bytearray()
    async for chunk in request.stream():
        if len(data) + len(chunk) > limit:
            if importing:
                raise Failure("SOURCE_LIMIT_EXCEEDED", 413)
            raise Failure("VALIDATION_FAILED", 400)
        data.extend(chunk)
    return data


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


def create_bridge(env=None):
    env = os.environ if env is None else env
    token = env.get("KAIXU_BRIDGE_TOKEN", "")
    if not re.fullmatch(r"[A-Za-z0-9_-]{43,128}", token) or len(set(token)) < 12:
        raise RuntimeError("请在本机生成独立的随机桥接令牌。")
    secret = token.encode()
    app = FastAPI(openapi_url=None, docs_url=None, redoc_url=None, redirect_slashes=False)
    cache = StatusCache()
    importer = SnapshotImport(cache)
    running: dict[UUID, tuple[Command, asyncio.Task]] = {}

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

    @app.post("/v1/WECHAT/{action}")
    async def bridge(request: Request, action: str):
        headers = {"Cache-Control": "no-store"}
        try:
            guard(request, secret)
            importing = action == "import-snapshot"
            if importing:
                if env.get("KAIXU_DEMO_SNAPSHOT_IMPORT") != "true":
                    raise Failure("NOT_FOUND", 404)
                types = request.headers.getlist("content-type")
                if len(types) != 1 or not re.fullmatch(
                    r'application/json(?:\s*;\s*charset\s*=\s*(?:utf-8|"utf-8"))?',
                    types[0].strip(), re.I,
                ):
                    raise Failure("VALIDATION_FAILED", 400)
            elif action not in ACTIONS:
                raise Failure("FORBIDDEN", 403)
            data = await read_body(request, importing=importing)
            try:
                if importing:
                    cancelled = threading.Event()
                    try:
                        result = await asyncio.to_thread(importer.publish, env, data, cancelled)
                    except asyncio.CancelledError:
                        cancelled.set()
                        raise
                else:
                    try:
                        cmd = ACTIONS[action].model_validate_json(data)
                    except ValueError:
                        raise Failure("VALIDATION_FAILED", 400) from None
                    result = await dispatch(action, cmd)
                return JSONResponse(result, headers=headers)
            except Failure:
                raise
            except TimeoutError:
                raise Failure("SOURCE_UNAVAILABLE") from None
            except Exception:
                # 受控目录、名称、上游正文和解析异常都不得进入响应或日志。
                raise Failure() from None
        except ClientDisconnect:
            return JSONResponse(Failure("CANCELLED", 409).body, status_code=409, headers=headers)
        except Failure as exc:
            if exc.status == 429:
                headers["Retry-After"] = str(exc.body["retryAfterSeconds"])
            return JSONResponse(exc.body, status_code=exc.status, headers=headers)

    return app
