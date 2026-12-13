# 共享项目课程关联写权限 AI 使用报告

2026-12-12（纽约） · 负责人 CNnx686 · [Issue #11](https://github.com/CAPTCHA-Ma/KaiXu/issues/11) · [变更 #45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45) · [PR #46](https://github.com/CAPTCHA-Ma/KaiXu/pull/46)

## 采用范围

产品负责人已批准 [ADR-011 D2](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7646944631)。正式 Milestone 按项目决定暂缓。Codex 从 #41 冻结提交 `7a50b6741c8b48a73d8facbb2fdf0e5ad7fb83bd` 核对两个入口的共用调用链，修改工作区策略和更新服务，补充[契约测试](../../services/api/tests/test_workspace_sync_contract.py)、[接口说明](../../contracts/kaixu-first-integration-api-doc.md)与[脱敏样例](../../contracts/examples/workspace-sync/README.md)。样例来自合成账号在本地 ASGI 路由的真实请求，采集器替换 Bearer 等凭据。未改动客户端、数据库结构或 #44 的阶段 B 契约。

## 验证记录

在 Windows、CPython 3.13.5 和独立 SQLite 测试库执行。新增的成员 CLEAR 断言先在冻结代码上复现了直连 200。修复后成员显式 CLEAR / SET 均被拒绝，原关联、说明、业务版本 3 和范围版本 "4" 逐次核对一致。两入口均允许普通成员省略课程字段或 KEEP 修改说明，保留既有的长名称与已归档或不可见的关联。OWNER 解除、改绑到另一门可读活动课程，以及交接后的隐私投影均通过。

下列命令在 `services/api` 运行。

| 命令 | 结果 |
| --- | --- |
| `uv sync --locked`、`uv lock --check`、`uv run --locked ruff check .` | 均通过 |
| `uv run --locked pytest -q --w11-example-dir .venv/w45-recapture` | 49 项通过，1 条 Starlette TestClient 的 httpx 弃用提示。覆盖 20 个冻结端点和 10 份脱敏文件的 127 条 HTTP 交换。 |
| `uv run --locked pytest -q tests/test_workspace_sync_contract.py -k w11_08_09 --w11-example-dir .venv/w45-capture` | 单独采集 42 条课程样例，与全套测试重采结果归一化动态 ID、时间戳和范围列表顺序后逐项一致。 |
| `uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator ../../contracts/openapi-first-integration.yaml` | 首轮 OpenAPI 校验通过 |
| `uv run --locked alembic heads` | 仍为 `0003_tasks_and_sync_tables (head)`，此次授权调整无需迁移，未执行升级。 |
| `git diff --check` | 通过 |

## 人工复核与待验收项

产品人员确认了权限和交接规则。代码、样例与客户端行为的人工核验尚待记录，未将自动化检查计作人工批准。请非作者复核普通 FORBIDDEN 与明确撤权的区分、拒绝后无部分写入、交接后无原课程 ID 或真名，并在 PR 留下评审及修正记录。

共享及交接状态由测试夹具布置，交接端点尚未实现。本次未复验真实交接流程、PostgreSQL / Redis 回环或桌面、Android 联调。合入前须重新核对上游路径、最新提交的检查和正式批准，不向 #40、#41 冻结分支合入。
