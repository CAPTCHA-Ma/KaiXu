"""身份与账号路由层（router → service，不写业务逻辑与 SQL）。"""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Body, Depends, Request, Response, status
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.database import get_db_session
from kaixu_api.core.errors import problem_responses
from kaixu_api.core.rate_limit import get_rate_limiter
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor
from kaixu_api.modules.identity.schemas import (
    AccountResponse,
    AuthTokensResponse,
    LoginRequest,
    LogoutRequest,
    RefreshRequest,
    RegisterRequest,
    UpdateMeRequest,
    UserResponse,
)
from kaixu_api.modules.identity.service import ClientMeta, IdentityService

router = APIRouter(tags=["Auth"], responses=problem_responses(503))

DbSessionDep = Annotated[AsyncSession, Depends(get_db_session)]
CurrentActorDep = Annotated[ActorContext, Depends(get_current_actor)]


def _build_service(request: Request, db_session: AsyncSession) -> IdentityService:
    return IdentityService(
        db_session=db_session,
        settings=request.app.state.settings,
        password_service=request.app.state.passwords,
        jwt_service=request.app.state.jwt,
    )


def _client_meta(request: Request, *, device_id: str | None = None) -> ClientMeta:
    """整理会话元数据：设备 ID 来自请求体 deviceId（刷新时沿用原会话绑定）。"""
    ip = request.client.host if request.client else None
    user_agent = request.headers.get("User-Agent", "")
    return ClientMeta(device_id=device_id, ip=ip, user_agent=user_agent)


@router.post(
    "/auth/register",  # ← 对应请求行：方法 POST + 路径
    operation_id="register",
    response_model=AuthTokensResponse,  # ← 约束响应体 JSON 结构
    status_code=status.HTTP_201_CREATED,  # ← 对应响应状态行：201 Created
    responses=problem_responses(400, 409, 429),
    summary="注册账号",
)
async def register(
    req: RegisterRequest,  # ← 自动解析并校验 HTTP 请求体（Body）
    request: Request,  # ← 原始请求对象（取 client.host、User-Agent、app.state）
    db_session: DbSessionDep,  # ← 依赖注入（非 HTTP 内容，由服务端内部提供）
) -> AuthTokensResponse:
    service = _build_service(request, db_session)  # 构建服务
    meta = _client_meta(request, device_id=str(req.device_id))
    await get_rate_limiter(request).check("auth-ip", meta.ip or "unknown", 10, 60)
    return await service.register(req, meta)


@router.post(
    "/auth/login",
    operation_id="login",
    response_model=AuthTokensResponse,
    status_code=status.HTTP_200_OK,
    responses=problem_responses(400, 401, 429),
    summary="账号登录",
)
async def login(
    req: LoginRequest,
    request: Request,
    db_session: DbSessionDep,
) -> AuthTokensResponse:
    service = _build_service(request, db_session)
    meta = _client_meta(request, device_id=str(req.device_id))
    limiter = get_rate_limiter(request)
    await limiter.check("auth-ip", meta.ip or "unknown", 10, 60)
    await limiter.check("login-email", req.email, 5, 300)
    return await service.login(req, meta)


@router.post(
    "/auth/refresh",
    operation_id="refreshSession",
    response_model=AuthTokensResponse,
    status_code=status.HTTP_200_OK,
    responses=problem_responses(400, 401, 429),
    summary="旋转刷新令牌",
)
async def refresh(
    req: RefreshRequest,
    request: Request,
    db_session: DbSessionDep,
) -> AuthTokensResponse:
    service = _build_service(request, db_session)
    return await service.refresh(
        req.refresh_token, _client_meta(request), get_rate_limiter(request)
    )


@router.post(
    "/auth/logout",
    operation_id="logout",
    status_code=status.HTTP_204_NO_CONTENT,
    responses=problem_responses(400, 401),
    summary="退出并撤销当前会话",
)
async def logout(
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    legacy_body: Annotated[LogoutRequest | None, Body()] = None,
) -> Response:
    service = _build_service(request, db_session)
    await service.logout(actor.session_id)
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.get(
    "/me",
    operation_id="getMe",
    response_model=AccountResponse,
    status_code=status.HTTP_200_OK,
    responses=problem_responses(401),
    summary="当前会话绑定的账号",
)
async def get_me(
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> AccountResponse:
    service = _build_service(request, db_session)
    return await service.get_me(actor.user_id)


@router.patch(
    "/me",
    response_model=UserResponse,
    status_code=status.HTTP_200_OK,
    responses=problem_responses(400, 401),
    summary="更新当前用户显示名与基础偏好（首轮契约外的扩展接口）",
)
async def update_me(
    req: UpdateMeRequest,
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> UserResponse:
    service = _build_service(request, db_session)
    return await service.update_me(actor.user_id, req)
