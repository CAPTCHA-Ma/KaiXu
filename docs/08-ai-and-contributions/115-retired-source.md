# K12 后端下线 QQ 来源 · AI 使用报告与验收记录

2026-12-18 · CNnx686 · [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · [#115](https://github.com/CAPTCHA-Ma/KaiXu/issues/115) · [后端 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F115-retire-qq-backend)

## 依据与采用范围

[产品结论](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7831057232)及变更单 #115 取代 #110、#112。按 K12 批次交付。起点为 `origin/master` 的 [c4a1e228](https://github.com/CAPTCHA-Ma/KaiXu/commit/c4a1e228f32fa5a70d5b3fae3e611d6aaea79b76)。[ADR-081](../adr/ADR-081-local-bridge.md) 记录风险和对旧数据的取舍。

Codex 使用 Git 和 GitHub CLI 核对决策与差异，修改 Python 服务、桥接、回归测试、[接口契约](../../contracts/81-local-bridge.md)和设计说明。采用了创建类型与历史读取分离、任务分派和入箱拒绝、合成历史响应及以下验证。未修改桌面、迁移或用户实际数据。移除旧连接的集成实现和测试，保留原迁移的历史脱敏逻辑。

## 验收追溯

| #115 验收点 | 证据及实际结果 |
| --- | --- |
| 本机只保留微信 | [桥接回归](../../services/api/tests/test_local_bridge.py) 使用临时目录和 ASGI。带合法回环头、随机令牌和旧环境配置访问 QQ 的登录、状态、群、成员、消息、接收、取消和未知动作均返回 404。微信鉴权、筛选、原子保存、取消与校验仍通过。 |
| 拒绝新增、拉取、重放与跨账号操作 | [下线专项](../../services/api/tests/test_retired_source.py) 覆盖普通和测试账号、新旧幂等键、假称微信的旧来源、暂停、撤权、错误状态、通用端点、旧配置与在途任务。本人相关写入为 422 VALIDATION_FAILED，未登录 401，跨账号 404。旧来源无法下载 Canvas 文件。 |
| 保留历史和 K06 目标 | 临时 SQLite 库插入合成来源、凭据占位、任务标识、候选和既有回执。通过注册后的 API 读取列表、详情，删除为 204 空响应。原来源详情返回 404，凭据消失，旧任务无写回。候选的 sourceId 置空，身份及内容不变。另走 K06 确认为任务后删除来源，仍能读取原任务。[删除前后 API 响应](../../contracts/examples/115-retired-source.json) 每次校验仅替换随机账号决定的稳定键。 |
| 其他来源 | [微信入箱](../../services/api/tests/test_local_batch.py)、[Canvas 适配器](../../services/api/tests/test_intake_adapters.py)、[来源失败恢复及隔离](../../services/api/tests/test_intake.py)与本机桥接四个文件合计 50 项通过。 |

## 本机验证

Windows、Python 3.13.5、uv 0.11.19，在 `services/api` 使用 `KAIXU_ENV=test`。合成快照、临时测试库及 HTTP 模拟均未连接真实外部账号。

- `uv sync --locked --offline`、`uv lock --check`、`uv run --locked ruff check .` 和变更 Python 文件的 `ruff format --check` 通过。
- 首个供桌面联调的 [7064f0e](https://github.com/CAPTCHA-Ma/KaiXu/commit/7064f0e5424ef0b7004daf22f4e1b2f1c3cdd208) 运行 `uv run --locked pytest -q -rs --tb=short`，168 项通过。Starlette TestClient 提示 HTTPX 弃用。补齐状态和契约断言后，`uv run --locked pytest -q tests/test_retired_source.py` 8 项通过。最终全量及三项 GitHub Actions 结果以关联 PR 的固定提交为准。
- 用 `kaixu_api.main.app.openapi()` 导出 81 条路径的临时 JSON。用 `uvx --offline --from openapi-spec-validator==0.7.2 openapi-spec-validator` 分别校验该 JSON 和 `../../contracts/openapi-first-integration.yaml`，均通过。运行时创建类型为 CANVAS、WECHAT、TIMETABLE，本机入箱仅 WECHAT。
- `uv run --locked python ../../scripts/check_stage_b_contract.py` 通过，覆盖 8 项 UC14 操作、4 项冻结读取、38 组交互、8 条计划和 9 个无效邀请请求。仓库根目录 `git diff --check` 通过。

## 人工核验及限制

产品已确认账号与隐私风险及下线边界。Codex 检查全局 400 映射、跨账号隔离和旧任务入口后补充专项测试。尚无人工代码修正或正式批准记录。待非作者在最终提交核对差异、旧回执、权限、凭据及历史身份，再由产品决定合入。未访问真实 QQ 或 NapCat，未复测真实 Canvas、微信、桌面界面和生产数据库。服务端本次没有数据库迁移。
