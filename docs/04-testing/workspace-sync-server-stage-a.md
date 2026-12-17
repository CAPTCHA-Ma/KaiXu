# #11 阶段 A 服务端验收

2026-12-11（纽约）在 Windows 11 验证。工作区身份、任务及同步的 20 个冻结端点全部执行过，有 100 条脱敏 HTTP 请求响应覆盖七组专项与兼容行为。服务端阶段通过本机自动化验收。桌面、Android 和正式共享撤权流程仍待跨端验收。[产品范围与分期](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7642285194) · [HTTP 样例与场景索引](../../contracts/examples/workspace-sync/README.md)

## 版本与证据

- 负责人 CNnx686。工作分支 `CNnx686/backend-11-workspace-sync-contract` 起于 `28f92fabe53c4462eb0af04bd560c14a93d567d7`，与 #40 上游服务端分支一致。项目负责人已确认阶段 A 按现有拆单交付，暂缓建立正式 Milestone，版本归属待组内统一规划。[Issue #11](https://github.com/CAPTCHA-Ma/KaiXu/issues/11) · [阶段 A 评审 PR #41](https://github.com/CAPTCHA-Ma/KaiXu/pull/41)
- 本机 CPython 3.13.5、uv 0.11.19、FastAPI 0.166.0、SQLAlchemy 2.1.10、SQLite 3.49.1、pytest 9.2.0。原套件在补齐 Windows 时区依赖后 23 项通过。全套 37 项通过（23 项原测试、14 项新增），有 1 条上游 Starlette TestClient 的 httpx 弃用提示。Ruff 及 uv 锁文件检查通过。
- openapi-spec-validator 0.7.2 校验冻结文件成功。对每个端点比较独立导出的 method、path、operationId、鉴权、参数名和必填性、请求体、响应状态及媒体类型。样例再以 JSON Schema 2020-12 对请求参数、JSON、响应体及相关头做校验。样例覆盖具体分支，未穷举全部业务输入。[冻结 OpenAPI](../../contracts/openapi-first-integration.yaml) · [首轮接口文档](../../contracts/kaixu-first-integration-api-doc.md) · [工作区验收矩阵](../03-design/workspace-account-integration.md)
- PostgreSQL 16.2、Redis 7.0.15 在 WSL Ubuntu 24.04 的项目专用本地实例运行。Alembic 1.20.1 从空库依次完成 0001、0002、0003，`alembic current` 输出 `0003_tasks_and_sync_tables (head)`。Windows Uvicorn 0.56.0 在回环地址完成 10 条 HTTP 断言，含真实双依赖就绪、账号、同批依赖、重放、回执、授权范围、快照和无体退出。[回环验证程序](../../services/api/tests/check_local_sync.py)
- Compose 2.40.3 的 `config --quiet` 通过。本机未安装 Docker Engine，`compose up` 待有 Docker 的机器复验。SQLite 场景使用实际 ASGI 路由及每例独立数据库。共享与撤销由测试夹具布置，RETRYABLE 和同步 503 为注入故障后的实际 HTTP 响应。[专项测试](../../services/api/tests/test_workspace_sync_contract.py)

## 逐端点结果

下表状态取自已提交的 JSON。路径共用 `/api/v1` 前缀。

| 方法与路径 | operationId | 样例中的状态与核对内容 |
| --- | --- | --- |
| GET /healthz | getLiveness | 200，服务、环境与时区 |
| GET /readyz | getReadiness | 200 / 503，数据库和 Redis 探针，依赖异常 Problem |
| POST /auth/register | register | 201，嵌套 user.id 及会话字段 |
| POST /auth/login | login | 200，登录同一账号 |
| POST /auth/refresh | refreshSession | 200，轮转后 user.id 保持一致 |
| POST /auth/logout | logout | 204，无请求体、无响应体 |
| GET /me | getMe | 200 / 401，顶层 id 等于认证响应 user.id，退出后会话失效 |
| GET /workspaces | listWorkspaces | 200，授权目录、跨所有者同名项目及空列表 |
| POST /workspaces | createWorkspace | 201 / 409，客户端 UUID、Idempotency-Key、名称与幂等冲突 |
| GET /workspaces/{workspaceId} | getWorkspace | 200 / 404，完整字段、权限、版本、私人关联与不可见记录 |
| PATCH /workspaces/{workspaceId} | updateWorkspace | 200 / 404 / 409，baseVersion、说明省略与 null、课程关联、名称及版本冲突 |
| POST /workspaces/{workspaceId}:archive | archiveWorkspace | 200 / 403，归档时间与普通成员的 FORBIDDEN |
| POST /workspaces/{workspaceId}:restore | restoreWorkspace | 200，归档后按版本恢复 |
| GET /tasks | listTasks | 200，按工作区筛选与 B 的空目录 |
| POST /tasks | createTask | 201，客户端 UUID 与直属工作区 |
| GET /tasks/{taskId} | getTask | 200，详情与列表、快照的记录一致 |
| POST /sync/scopes | reconcileSyncScopes | 200 / 401 / 503，授权范围、明确撤权、认证和依赖故障 |
| POST /sync/push | pushOperations | 200，APPLIED、CONFLICT、REJECTED、SKIPPED、RETRYABLE 和同批部分成功 |
| GET /sync/operations/{operationId} | getOperationReceipt | 200 / 403 / 404，三种终态、失权与尚无终态 |
| GET /sync/pull | pullScopeSnapshot | 200 / 403 / 404 / 409，双页连续快照、明确撤权、私人范围与旧版本 |

## 实际导出与冻结稿的差异

1. 实际导出多 `PATCH /me`，返回用户偏好的扩展模型。旧版 `POST /auth/logout` 可附 `{"refreshToken":"…"}`，认证来自 Bearer，撤销当前会话。首轮客户端发送无体退出并接收 204。两种兼容请求已实测并按服务导出的 schema 校验。
2. 实际导出对退出、工作区详情、任务详情、终态回执多列 400，分别用于可选旧请求体或路径参数校验。冻结的 20 个 operationId 均保留。
3. FastAPI 导出的探针成功模型较宽松。同步信封的 payload 与部分跨字段约束由应用校验器处理，冻结稿用 oneOf、anyOf 和条件 schema 描述。样例同时经过冻结稿和实际导出的约束校验。合法批次的失败保留在 results，HTTP 409 见异载荷复用直连写样例。[回放样例](../../contracts/examples/workspace-sync/w11-06-replay.json)

## #40 上游缺陷与本 PR 的修正

| 证据 | 修正与复验 |
| --- | --- |
| 干净 Windows 环境首次加载原套件在 `ZoneInfo("Asia/Shanghai")` 抛出 ZoneInfoNotFoundError，pytest 未收集测试 | 添加仅 Windows 的 tzdata 运行依赖。原有 23 项通过，Uvicorn 在同一解释器正常启动。 |
| 本机使用 GBK 读取 alembic.ini 时在 UTF-8 注释处抛出 UnicodeDecodeError，尚未执行数据库迁移 | 将该行注释改为 ASCII。以默认区域设置在 PostgreSQL 空库成功迁移到 head。 |
| 工作区成员角色判定与目录查询的共享分支仅检查项目类型和成员关系，缺少 visibility 条件 | 详情、写权限、目录及使用目录谓词的范围/任务查询共同要求 SHARED。纯策略与 W11-18 验证了私人读取和共享成员读取的边界。 |
| dependsOn 的实现曾允许显式 null，而冻结信封规定该字段可省略、提供时必须为无重复项数组 | 改用空数组默认值。显式 null 验证为 400，省略与空数组对同一命令均重放原 APPLIED。 |

## 本地复测

PowerShell 从仓库根目录运行。单元和 ASGI 集成测试自建独立临时 SQLite 库。

```powershell
Set-Location services/api
uv sync --locked
uv run --locked pytest -q
uv run --locked ruff check .
uv lock --check
uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator ../../contracts/openapi-first-integration.yaml
```

需要重新采集时，把输出放到新的本地目录再比较。UUID、时间、requestId 和签发的游标随运行产生。

```powershell
uv run --locked pytest -q tests/test_workspace_sync_contract.py -k 'not published' --w11-example-dir .venv/w11-examples
```

以下为新本地 Compose 环境的启动步骤，使用 PostgreSQL 16 和 Redis 7，只映射回环地址。已有开发数据库时沿用其凭据与端口。示例生成的密码与当前数据库卷配套，再次启动同一卷时使用相同密码。

```powershell
# 从仓库根目录开始
$env:POSTGRES_USER = 'w11'
$env:POSTGRES_DB = 'kaixu_w11'
$env:POSTGRES_PASSWORD = [guid]::NewGuid().ToString('N')
$env:POSTGRES_PORT = '55411'
$env:REDIS_PORT = '56311'
$env:KAIXU_ENV = 'development'
$env:KAIXU_DATABASE_URL = "postgresql+asyncpg://w11:$($env:POSTGRES_PASSWORD)@127.0.0.1:55411/kaixu_w11"
$env:KAIXU_REDIS_URL = 'redis://127.0.0.1:56311/0'
docker compose -p kaixu-w11 -f infra/compose.dev.yml config --quiet
docker compose -p kaixu-w11 -f infra/compose.dev.yml up -d --wait
Set-Location services/api
uv sync --locked
uv run --locked alembic upgrade head
uv run --locked alembic current
uv run --locked uvicorn kaixu_api.main:app --host 127.0.0.1 --port 8000 --timeout-keep-alive 65 --no-access-log
```

在另一终端进入 `services/api`，运行以下验证。程序注册一个新的合成账号，核对真实服务、回执和持久化结果，最后退出会话。

```powershell
uv run --locked python tests/check_local_sync.py --port 8000
```

## 后续验收与合入

阶段 B 仍需 UC14 真实邀请和撤权，以及 Android 在线摘要、断网恢复和双端同 ID 实测。桌面分库与换号、离线队列的本地事务和重启、清理受限副本、错误恢复 UI 由对应阶段 A 客户端 PR 验收。#11 保持开启。

本 PR 以 `feat/40-server-implementation` 作为差异评审基线。默认待 #40 通过独立审核进入 `master`，再调整 base、复核差异、复跑检查，交非作者批准。若服务端分支所有者明确确认其他合入路径，由协调者留痕并安排审核。[维护人合入路径征询](https://github.com/CAPTCHA-Ma/KaiXu/issues/40#issuecomment-7642729461)
