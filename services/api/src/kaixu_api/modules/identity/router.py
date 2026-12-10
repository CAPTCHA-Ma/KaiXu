"""身份与账号路由层（router → service，不写业务逻辑与 SQL）。"""

from __future__ import annotations

from typing import Annotated

from fastapi import APIRouter, Body, Depends, Header, Request, Response, status
from sqlalchemy.ext.asyncio import AsyncSession

from kaixu_api.core.database import get_db_session
from kaixu_api.modules.identity.dependencies import ActorContext, get_current_actor
from kaixu_api.modules.identity.schemas import (
    AuthTokensResponse,
    LoginRequest,
    LogoutRequest,
    RefreshRequest,
    RegisterRequest,
    UpdateMeRequest,
    UserResponse,
)
from kaixu_api.modules.identity.service import ClientMeta, IdentityService

router = APIRouter(tags=["Auth"])

DbSessionDep = Annotated[AsyncSession, Depends(get_db_session)]
CurrentActorDep = Annotated[ActorContext, Depends(get_current_actor)]
DeviceIdHeader = Annotated[str | None, Header(alias="X-Device-Id")]


def _build_service(request: Request, db_session: AsyncSession) -> IdentityService: # 返回身份服务
    return IdentityService(
        db_session=db_session,
        settings=request.app.state.settings,
        password_service=request.app.state.passwords,
        jwt_service=request.app.state.jwt,
    )


def _client_meta(
    request: Request,
    *,
    header_device_id: str | None,
    body_device_id: str | None = None,
) -> ClientMeta:
    ip = request.client.host if request.client else None
    user_agent = request.headers.get("User-Agent", "")
    device_id = (body_device_id or header_device_id or "").strip() or None
    return ClientMeta(device_id=device_id, ip=ip, user_agent=user_agent)


@router.post(
    "/auth/register",  # ← 对应请求行：方法 POST + 路径
    response_model=AuthTokensResponse,  # ← 约束响应体 JSON 结构
    status_code=status.HTTP_201_CREATED,  # ← 对应响应状态行：201 Created
    summary="注册账号",
)
async def register(
    req: RegisterRequest,  # ← 自动解析并校验 HTTP 请求体（Body）
    request: Request,  # ← 原始请求对象（取 client.host、User-Agent、app.state）
    db_session: DbSessionDep,  # ← 依赖注入（非 HTTP 内容，由服务端内部提供）
    x_device_id: DeviceIdHeader = None,  # ← 自动提取 HTTP 请求头 X-Device-Id
) -> AuthTokensResponse:
    service = _build_service(request, db_session) # 构建服务
    meta = _client_meta(
        request,
        header_device_id=x_device_id,
        body_device_id=req.device.device_id if req.device else None,
    )
    return await service.register(req, meta)


@router.post(
    "/auth/login",
    response_model=AuthTokensResponse,
    status_code=status.HTTP_200_OK,
    summary="账号登录",
)
async def login(
    req: LoginRequest,
    request: Request,
    db_session: DbSessionDep,
    x_device_id: DeviceIdHeader = None,
) -> AuthTokensResponse:
    service = _build_service(request, db_session)
    meta = _client_meta(
        request,
        header_device_id=x_device_id,
        body_device_id=req.device.device_id if req.device else None,
    )
    return await service.login(req, meta)


@router.post(
    "/auth/refresh",
    response_model=AuthTokensResponse,
    status_code=status.HTTP_200_OK,
    summary="旋转刷新令牌",
)
async def refresh(
    req: RefreshRequest,
    request: Request,
    db_session: DbSessionDep,
    x_device_id: DeviceIdHeader = None,
) -> AuthTokensResponse:
    service = _build_service(request, db_session)
    meta = _client_meta(request, header_device_id=x_device_id)
    return await service.refresh(req.refresh_token, meta)


@router.post(
    "/auth/logout",
    status_code=status.HTTP_204_NO_CONTENT,
    summary="退出并撤销当前会话",
)
async def logout(
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
    req: Annotated[LogoutRequest | None, Body()] = None,
) -> Response:
    service = _build_service(request, db_session)
    await service.logout(
        session_id=actor.session_id,
        raw_refresh_token=req.refresh_token if req else None,
    )
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.get(
    "/me",
    response_model=UserResponse,
    status_code=status.HTTP_200_OK,
    summary="获取当前用户与基础设置",
)
async def get_me(
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> UserResponse:
    service = _build_service(request, db_session)
    return await service.get_me(actor.user_id)


@router.patch(
    "/me",
    response_model=UserResponse,
    status_code=status.HTTP_200_OK,
    summary="更新当前用户显示名与基础偏好",
)
async def update_me(
    req: UpdateMeRequest,
    request: Request,
    actor: CurrentActorDep,
    db_session: DbSessionDep,
) -> UserResponse:
    service = _build_service(request, db_session)
    return await service.update_me(actor.user_id, req)
