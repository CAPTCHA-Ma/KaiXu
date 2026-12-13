# KaiXu FastAPI 服务端

首轮联调的 20 个接口已接入 FastAPI，覆盖健康检查、账号与会话、工作区、任务创建和读取，以及离线同步。接口定义见 [首轮 OpenAPI 契约](../../contracts/openapi-first-integration.yaml)。

| 模块 | 首轮支持 |
| --- | --- |
| 健康检查 | 存活探针和 PostgreSQL、Redis 就绪探针 |
| 账号与会话 | 注册、登录、刷新、退出和当前账号查询 |
| 工作区 | 课程和项目列表、详情、新建、更新、归档和恢复 |
| 任务 | 新建、列表、详情。支持私人任务和工作区任务 |
| 同步 | 范围对账、批量命令、终态回执、按范围版本分页拉取 |

阶段 B 新增[八个在线项目协作操作](../../contracts/workspace-stage-b.md)，支持共享确认、签发与管理单次邀请、接受邀请、查看成员、移除及退出。参见[共享预览工具](src/kaixu_api/modules/collaboration/README.md)和[真实多账号复验](../../docs/04-testing/workspace-collaboration-api.md)。日程、任务编辑和完成等后续业务见[服务端接口联调设计](../../docs/03-design/system-design/08-server-api-contract.md)。

## 本地运行

在仓库根目录配置 `infra/.env`，变量可参考 [env.example](../../infra/env.example)。设置 PostgreSQL 容器的账号密码参数，并填写 `KAIXU_DATABASE_URL` 和 `KAIXU_REDIS_URL`。连接串须与容器的数据库名、用户和端口一致。

```sh
docker compose -f infra/compose.dev.yml --env-file infra/.env up -d
cd services/api
uv sync
uv run alembic upgrade head
uv run uvicorn kaixu_api.main:app --reload
```

Swagger UI 位于 `/docs`，服务端导出的 OpenAPI 位于 `/api/v1/openapi.json`。运行 `uv run pytest` 和 `uv run ruff check .` 检查服务端。

## 联调行为

- REST 写接口的 `Idempotency-Key` 与同步命令的 `operationId` 按账号共用回执。同一命令重试返回原确认版本，工作区的权限和课程可见性按请求时的授权重新计算。旧日志若只保存了版本号，回执仍保留原版本，REST 重试沿用当前记录。
- `POST /sync/push` 每批最多 100 条，原始请求体上限 1 MiB。批次合法时逐项返回结果。领取快照页期间范围版本发生变化时，返回 `409 SNAPSHOT_CHANGED`。
- 配置 Redis 后，注册和登录按 IP 共享每分钟 10 次配额，登录另按归一化邮箱每 5 分钟限 5 次。刷新按账号每小时限 60 次，范围对账按账号每分钟限 120 次，推送和拉取按账号与设备共享每分钟 120 次配额。达到配额上限后返回 `429 RATE_LIMITED` 和 `Retry-After`。
- 生产环境的限流端点需要 Redis。开发和测试环境可省略 Redis 进行业务测试，就绪探针仍会报告 Redis 未就绪。
