# KaiXu FastAPI 服务端

服务端覆盖[设计目录](../../docs/03-design/system-design/03-api-design.md)中的健康检查、账号与会话、工作区、协作、任务、日程、资料附件、番茄钟、来源候选与离线同步。首轮冻结契约见 [首轮 OpenAPI 契约](../../contracts/openapi-first-integration.yaml)。第二轮增量见 [来源删除与桥接搜索](../../contracts/81-local-bridge.md) 和 [附件恢复来源](../../contracts/examples/resource-sync.md#恢复版本来源)。

| 模块 | 已实现 |
| --- | --- |
| 健康检查 | 存活探针和 PostgreSQL、Redis 就绪探针 |
| 账号与会话 | 注册、登录、刷新、退出、当前账号查询、设备列表和撤销 |
| 工作区 | 课程和项目列表、详情、新建、更新、归档和恢复 |
| 任务 | 创建、读取、编辑、删除、完成、重开、阶段与本人剩余估时 |
| 项目协作 | 成员列表、邀请、撤权和所有权交接 |
| 日程 | 固定事件、本人工作时段、冲突检查和草案批量确认 |
| 资料 | 文本、链接、版本化附件和同工作区任务引用 |
| 番茄钟 | 开始、暂停、继续、上报时间片、结算、本人详情和单日汇总 |
| 同步 | 范围对账、状态查询、冲突解决、批量命令、终态回执、按范围版本分页拉取 |
| 来源与候选 | 来源管理、检索、课表导入、手动粘贴、候选确认与字段决策 |

接口约定见[服务端接口联调设计](../../docs/03-design/system-design/08-server-api-contract.md)。
阶段 B 新增[八个在线项目协作操作](../../contracts/workspace-stage-b.md)，支持共享确认、签发与管理单次邀请、接受邀请、查看成员、移除及退出。参见[共享预览工具](src/kaixu_api/modules/collaboration/README.md)和[真实多账号复验](../../docs/04-testing/workspace-collaboration-api.md)。

## 本地运行

在仓库根目录按[本地运行说明](../../README.md)创建 `infra/.env`，变量可参考 [env.example](../../infra/env.example)。设置 PostgreSQL 容器的账号密码参数，并填写 `KAIXU_DATABASE_URL` 和 `KAIXU_REDIS_URL`。连接串须与容器的数据库名、用户和端口一致。

```sh
docker compose -f infra/compose.dev.yml --env-file infra/.env up -d --wait
cd services/api
uv sync --locked
uv run --locked alembic upgrade head
uv run --locked python -m kaixu_api --reload
```

Swagger UI 位于 `/docs`，服务端导出的 OpenAPI 位于 `/api/v1/openapi.json`。运行 `uv run pytest` 和 `uv run ruff check .` 检查服务端。

服务入口 `python -m kaixu_api` 关闭访问日志，避免记录下载票据。HTTP 连接空闲超时按命令行 `--timeout-keep-alive`、进程环境 `UVICORN_TIMEOUT_KEEP_ALIVE`、默认 65 秒的顺序选取，低于 65 秒拒绝启动。主机和端口可用 `--host`、`--port` 覆盖 KAIXU_HOST 和 KAIXU_PORT。

部署时若直接使用 Uvicorn，须在启动命令显式传参。命令行优先于进程环境。应用加载的 .env 和 ASGI 应用本身不能改写已经建立的 Uvicorn 配置。

```sh
uv run --locked uvicorn kaixu_api.main:app --host 127.0.0.1 --port 8000 --timeout-keep-alive 65 --no-access-log
```

空闲窗口不约束正在执行的请求。另查代理空闲超时和客户端连接池。响应丢失时，`:ingest` 和项目邀请仅按原幂等键及原参数重试，邀请重放只返回元数据。凭据 PATCH 无幂等回执，先核对来源状态与版本，避免盲目重发。

## 联调行为

- REST 写接口的 `Idempotency-Key` 与同步命令的 `operationId` 按账号共用回执。同一命令重试返回原确认版本，工作区的权限和课程可见性按请求时的授权重新计算。旧日志若只保存了版本号，回执仍保留原版本，REST 重试沿用当前记录。
- `POST /sync/push` 每批最多 100 条，原始请求体上限 1 MiB。批次合法时逐项返回结果。领取快照页期间范围版本发生变化时，返回 `409 SNAPSHOT_CHANGED`。
- 配置 Redis 后，注册和登录按 IP 共享每分钟 10 次配额，登录另按归一化邮箱每 5 分钟限 5 次。刷新按账号每小时限 60 次，范围对账按账号每分钟限 120 次，推送和拉取按账号与设备共享每分钟 120 次配额。达到配额上限后返回 `429 RATE_LIMITED` 和 `Retry-After`。
- 生产环境的限流端点需要 Redis。开发和测试环境可省略 Redis 进行业务测试，就绪探针仍会报告 Redis 未就绪。

## 番茄钟

- 开始请求携带 `clientSessionId`、`taskId`、`targetMinutes`，可附 `workSessionId`。开始响应丢失时，可原样重试以获取当前会话。同一账号最多有一个未结束的会话。
- 暂停和继续携带上一次响应的 `baseVersion`。继续后，客户端以响应的 `activeSince` 为新一段计时的起点。暂停前先上传待确认片段。服务端按 `clientSegmentId` 去重，拒绝重叠片段和落在当前运行区间之外的新片段。
- 结束时按已确认的前后台时间结算。累计达到目标时长的 70% 即达标。客户端负责在断网时暂停本地计时并处理重连。
- `GET /focus-summary?date=YYYY-MM-DD` 按上海自然日汇总本人计时。跨午夜片段按日切分。会话数和达标数按会话开始日归属。

## 在线操作联调

以下路径相对于 `/api/v1`。执行 `uv run alembic upgrade head` 至当前单头。可用 `KAIXU_BUILD_VERSION` 设置构建标识。草案、手动粘贴、候选审核和附件恢复使用 UUID 格式的 `Idempotency-Key`，重试同一操作时保持键和载荷一致。

- `POST /work-sessions:accept-draft` 接收 `sessions` 数组，每项同创建工作时段。未确认的冲突导致整批回滚。`POST /sync/resolve` 使用 push 格式，解决冲突时发送新的 operationId 和更新后的 baseVersion。
- `POST /sources:manual-paste` 接收 text 和可选 title。`POST /timetable:import` 接收 csvText，首行为 `recordId,title,startsAt,endsAt`，时间带时区。默认预览，设置 confirm 为 true 后生成候选。相同日历和记录版本重复导入会复用候选。
- 候选确认传 candidateVersion、targetType（TASK 或 EVENT）、fields 与可选 workspaceId。忽略仅传 candidateVersion。字段决策传 candidateVersion、targetVersion 和 decisions，逐个字段指定 ACCEPT 或 REJECT。
- 来源检索依赖部署方提供的 HTTPS 适配器。设置 `KAIXU_SOURCE_ENDPOINTS`，例如 `{"CANVAS":"https://adapter.example/records"}`。支持 CANVAS、WECHAT、TIMETABLE。按 [#115 历史来源契约](../../contracts/81-local-bridge.md)，QQ 仅供本人查看历史与删除连接，旧端点配置和测试开关均不能重新启用。凭据加密要求 `KAIXU_CREDENTIAL_MASTER_KEY` 为 32 个随机字节的 Base64 编码。适配器接收 POST JSON（externalAccountId 和 scope）与可选 Bearer 凭据，返回记录数组，每项含 recordId、version（字符串）、fields（任务或事件字段）与可选 originalText。每次最多 500 条、4 MiB。进程内后台任务中断后，等待五分钟可再次触发检索。
- 创建 ATTACHMENT 资料，调用 attachments:presign，向返回的相对 uploadUrl PUT 原始文件，再调用对应版本的 :complete。上传与下载均携带账号 Bearer 令牌，链接五分钟有效。单文件最多 20 MiB，使用小写十六进制 SHA-256。默认将文件存入 PostgreSQL BYTEA。配置私有 S3 桶后，新文件写入对象存储，历史版本仍可读取。多实例部署需配置同一组 JWT 签名密钥。
