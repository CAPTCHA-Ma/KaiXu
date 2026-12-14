# #40 服务端全量接口实现验证记录

2026-12-13（UTC+8）在 macOS 本机及 Docker 容器（PostgreSQL 16.16 + Redis 7.4.12）验证，对应分支 `feat/40-server-implementation`（已合并最新 `master` 至 `55adcb1`，涵盖 PR #42、#44、#46、#49、#50、#51）。服务端已覆盖设计目录中的全部 93 个接口，FastAPI 共导出 98 个 OpenAPI 操作。本机自动化测试、静态检查、OpenAPI 契约校验、真实 PostgreSQL 16 空库全链迁移及真实 PostgreSQL + Redis 端到端回环验证全部通过；跨端客户端联调与非作者代码评审仍待完成。[Issue #40](https://github.com/CAPTCHA-Ma/KaiXu/issues/40) · [架构实施方案](../03-design/system-design/07-server-implementation-plan.md) · [接口联调设计](../03-design/system-design/08-server-api-contract.md)

## 验证环境与版本

- 操作系统与容器：macOS（Apple Silicon）、Docker 29.10.1、`postgres:16-alpine`（PostgreSQL 16.16）、`redis:7-alpine`（Redis 7.4.12）
- 工具链：CPython 3.12.14、uv 0.12.15、FastAPI 0.166.0、SQLAlchemy 2.1.10、Alembic 1.20.1、SQLite 3.53.4、pytest 9.2.0、Ruff 0.17.6、openapi-spec-validator 0.7.2
- Alembic 迁移链：单头线性链 `0001_identity_tables` → `0002_workspace_table` → `0003_tasks_and_sync_tables` → `0004_project_invitation` → `0004_collaboration_and_audit` → `0005_task_state_and_scheduling` → `0006_resources_tables` → `0007_focus_sessions` → `0008_online` → `0009_invitation_membership`

## 已实现模块与路由覆盖

| 模块 | OpenAPI 操作数 | 覆盖范围 |
| --- | :---: | --- |
| 运维（`ops`） | 3 | `/healthz`、`/readyz`（PostgreSQL + Redis 检查）、`/version` |
| 账号与设备 | 8 | 注册、登录、刷新旋转与家族撤权、退出、`/me`、设备列举与撤销 |
| 工作区 | 6 | 课程/项目 CRUD、归档与恢复、私人课程占位投影、仅所有者改绑课程关联 |
| 项目协作与交接 | 13 | 8 项 Stage B 协作操作（共享确认、单次邀请、成员列举/移除/退出）+ 5 项所有权交接操作 |
| 任务 | 15 | 任务 CRUD、完成（含本人未来时段处理）/重开、私有剩余估时 `/my-state`、阶段与 DAG 依赖校验 |
| 日程 | 11 | 固定事件 CRUD、本人工作时段 CRUD、左闭右开冲突检查、草案批量确认 `:accept-draft` |
| 资料与附件 | 14 | 文本/链接/附件资料 CRUD、同工作区任务引用、版本化附件预签/上传/完成/下载/恢复 |
| 番茄钟 | 7 | 开始、暂停、继续、时间片去重上报、结算、本人详情、上海自然日跨午夜汇总 |
| 同步 | 6 | `/sync/scopes`、`/sync/push`（20 种命令）、`/sync/pull`、`/sync/operations/{id}`、`/sync/status`、`/sync/resolve` |
| 来源与候选 | 15 | 来源连接/启停/撤权/检索、AES-GCM 凭据加密、课表 CSV 导入、手动粘贴、候选确认/忽略/字段决策 |

> 同步快照投影边界：
> - `workspace:{id}`：`WORKSPACE`、`TASK`、`FIXED_EVENT`、`RESOURCE`
> - `me`：无工作区 `TASK`、无工作区 `FIXED_EVENT`、本人 `WORK_SESSION`、本人 `TASK_USER_STATE`

## 检查项与结果

| 检查项 | 命令（仓库根目录或 `services/api`） | 结果 |
| --- | --- | --- |
| 全量自动化测试 | `KAIXU_ENV=test uv run --locked pytest -q` | **71 passed**（11 个测试文件；1 条上游 Starlette TestClient `httpx` 弃用提示） |
| 代码静态检查 | `uv run --locked ruff check .` | **All checks passed** |
| 依赖锁文件一致性 | `uv lock --check` | 通过（55 packages） |
| 首轮 OpenAPI 契约校验 | `uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator contracts/openapi-first-integration.yaml` | **OK** |
| 阶段 B OpenAPI 与样例校验 | `uv run --project services/api --locked python scripts/check_stage_b_contract.py` | **OK**（8 UC14 operations, 4 frozen reads, 38 exchanges, 8 plan entries） |
| 迁移单头校验 | `uv run --locked alembic heads` | `0009_invitation_membership (head)` |
| PostgreSQL 离线迁移 SQL | `uv run --locked alembic upgrade head --sql` | `0001` 至 `0009` 全链生成成功 |
| 真实 PostgreSQL 16 空库迁移 | Docker `postgres:16-alpine` 隔离库执行 `alembic upgrade head` | **通过**：`0001`→`0009_invitation_membership (head)`，创建 22 张表及触发器 `trg_resource_task_link_same_workspace` |
| 真实 Postgres + Redis 首轮回环 | Uvicorn + Docker PG 16.16 + Redis 7.4.12 运行 `tests/check_local_sync.py` | **通过**：10 条回环 HTTP 断言通过，`/readyz` 返回 `database: ok`、`redis: ok` |
| 真实 Postgres + Redis 协作回环与竞态 | 运行 `tests/check_local_collaboration.py` | **通过**：预览、共享、邀请、私人课程、同步撤权、重加、退出及并发接受/撤销竞态全部通过 |
| 真实 Postgres + Redis 全新模块端到端 | 针对任务/阶段 DAG/私有估时/日程草案/资料引用与 `BYTEA` 附件版本恢复/番茄钟/所有权交接/手动粘贴与课表导入/设备与同步状态实测 | **通过**：全部断言通过，测试后已清理隔离测试库与 Redis DB 15 |
| 开发 Compose 语法校验 | `POSTGRES_PASSWORD=dummy docker compose -f infra/compose.dev.yml config --quiet` | 通过 |

## 已知架构简化与待验范围

1. **端到端跨端联调与非作者评审待完成**：本机自动化套件（71 项 SQLite 测试）与真实 Docker PostgreSQL 16 + Redis 7 服务端回环均已通过；与桌面端 / Android 客户端的新增模块联调及非作者代码评审仍待推进。
2. **后台检索采用进程内异步任务**：[retrieve.py](../../services/api/src/kaixu_api/jobs/retrieve.py) 当前在 API 进程内调度外部 HTTPS 适配器检索，未单独拆出独立 Arq Worker 进程；后续接入真实外部来源高并发场景时再独立 Worker。
3. **附件内容暂存 PostgreSQL `BYTEA`**：单文件上限 20 MiB，历史版本全量保留，通过 Bearer 鉴权的 `/attachments/{attachmentId}/content` 传输，未接入独立对象存储（如 S3/MinIO）。
4. **同步快照边界**：`me` 范围暂不包含 `focus_session` 和 `intake_candidate`（当前按在线 REST 读写）。
5. **生产部署与备份恢复演练归入后续交付**：仓库现提供本地开发 [compose.dev.yml](../../infra/compose.dev.yml)、[Caddyfile](../../infra/Caddyfile) 与 [env.example](../../infra/env.example)；生产 `Dockerfile`、完整部署 Compose 及隔离环境备份恢复演练另行补充。

## 本地复测步骤

```bash
cd services/api
uv sync --locked
KAIXU_ENV=test uv run --locked pytest -q
uv run --locked ruff check .
uv lock --check
uv run --locked alembic heads
uv run --locked alembic upgrade head --sql > /dev/null
cd ../..
uv run --project services/api --locked python scripts/check_stage_b_contract.py
uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator contracts/openapi-first-integration.yaml
```
