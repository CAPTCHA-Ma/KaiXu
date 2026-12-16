# #79 固定事件后端验证记录

2026-12-16 · [产品定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/79#issuecomment-7762352020) · [实现提交](https://github.com/CAPTCHA-Ma/KaiXu/commit/26307a1585cfbc23c6547063c36d770048e23934) · [13 组脱敏样例](../../contracts/examples/fixed-event-sync/README.md)

## API 回归

在 Windows、Python 3.13.5、`KAIXU_ENV=test` 下从 `services/api` 运行。全量套件使用隔离的临时 SQLite 数据库。

| 命令 | 结果 |
| --- | --- |
| `uv sync --locked` 和 `uv lock --check` | 依赖与锁文件一致 |
| `uv run --locked pytest -q tests/test_fixed_event_recurrence.py` | 9 项通过 |
| `uv run --locked pytest -q` | 首轮 78 项通过，有 1 条 Starlette 弃用警告。新增两项兼容测试后，最终全量结果见 PR |
| `uv run --locked ruff check .` | 通过 |
| `uv run --locked ruff format --check` 指定本次变更的 Python 文件及 scheduling 模块 | 16 个文件通过 |
| `uv run --locked alembic heads` | 仅 0010_fixed_event_recurrence |
| `uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator ../../contracts/openapi-first-integration.yaml` | 通过 |
| 同一验证器检查 `kaixu_api.main.app.openapi()` 导出 JSON | 77 条路径，通过 |

13 组脱敏记录的请求体、查询参数与响应体已逐条按实时 OpenAPI 校验，同步命令另按载荷模型校验，全部通过。

## PostgreSQL 17.12

使用 Windows 本机临时集群，仅监听回环地址。两个库均使用未修改的仓库迁移和独立连接，完成后关闭集群。

1. 空库执行 `uv run --locked alembic upgrade head`，核验 alembic_version 为 0010，fixed_event 为 0 行。
2. 旧库先升级至 `0009_invitation_membership`，插入合成账号及 version 为 7 的旧事件。再升级至 head，逐列比较全部旧值，标题、时间、版本及原有字段均不变。新列中两个标志为 false，其余为 null。
3. 将旧行更新为每周一规则，提醒 10080 分钟，写入取消占位。重复插入相同系列与原定日触发唯一约束，改成 10081 分钟触发检查约束，最终保留两行。
4. 在迁移完成的空库使用临时 pytest 夹具将 API 数据源指向 PostgreSQL，实测 11 项通过。包括仓库中的 9 项专项测试、1 项并发测试和 1 项样例采集。并发测试运行 4 轮，每轮并发提交同一课次的取消创建和拆分，断言恰有一方成功。另一方只允许返回 `SERIES_HAS_EXCEPTIONS` 或 `VERSION_CONFLICT`，快照只出现成功方的数据。实库夹具与临时集群未提交。

## 验收边界

专项测试分开验证仅有改期和仅有取消两种阻止条件。失败前后快照及 revision 相同，允许记录失败回执。切分点以前的例外保持原身份。测试覆盖原定日跨 UTC 日界、改期跨上海午夜、提醒清空和省略、撤权、归档、共享预览、重放、跨读取模式游标拒绝与同 revision 重拉。

本批不改客户端。PR #72 兼容性按其源码及相同请求验证，未执行实际旧版二进制、Room 升级、双 Windows 实例、应用内定时提醒或生产环境迁移。账号模式暂不支持跨工作区移动例外。CI、人工审核和合并状态以 PR 为准。
