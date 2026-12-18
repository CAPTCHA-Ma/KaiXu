# 工作区来源动态后端验证记录

2026-12-18 · Refs [#120](https://github.com/CAPTCHA-Ma/KaiXu/issues/120) · Refs [#121](https://github.com/CAPTCHA-Ma/KaiXu/issues/121) · [ADR-120](../adr/ADR-120-workspace-source-feeds.md) · [契约](../../contracts/120-workspace-source-feeds.md) · [样例](../../contracts/examples/120-workspace-source-feeds.json)

Windows、Python 3.13.5，services/api 下设置 KAIXU_ENV=test。从 master@9e1b9fc 开工，后同步 [#119](https://github.com/CAPTCHA-Ma/KaiXu/pull/119) 合入的 master@1212afe。合成来源通过 httpx MockTransport，登录、路由、后台任务、加密凭据、临时 SQLite 事务和独立 ASGI 桥接均走实际代码。

## 验收证据

| 条件 | 复现入口与断言 |
| --- | --- |
| AC1 | [并发与预算](../../services/api/tests/test_canvas_pool.py)及[实际任务](../../services/api/tests/test_intake_adapters.py)覆盖分页、隐藏和锁定、可选页签 403/404、同源限制及取消。校验 499/500 个原始对象、4194303/4194304 解压字节临界值，失败不写部分候选。 |
| AC2 | [下载](../../services/api/tests/test_canvas_files.py)覆盖只有独立记录可授权的文件，跨账号、移除选课、实时锁定均 404，元数据与字节流分别限长，签名和 PAT 不出现在下游响应、跳转头和 HTTP 日志。 |
| AC3 | [桥接](../../services/api/tests/test_local_bridge.py)校验并发相同快照只解析一次、原子替换保留 mtime 且字节数相同、同内容同摘要、桥接实例隔离、读取期间替换、文件缺失、无效 JSON 和登出。全群只读包含第 201 名成员，游标跨范围失败。旧接收开关不能触发进程。 |
| AC4 | [正常入口](../../services/api/tests/test_intake_adapters.py)的 test_observed_versions_from_normal_retrieval 覆盖四类内容、期限、课程与带偏移时间。核对 202、来源列表、异步 status、每页 2 条的候选及详情。初始 A 确认为任务，改为 B 后遇 429（有、无和非法等待提示）、503、断线和 401，保留 B。恢复 A 再抓 A，复用原候选、receivedAt 和任务回执，只推进成功观察。 |
| 兼容 | 0016 自 0015 增加两个可空列，SQLite 旧行升级及降级保留原字段。原生成功拉取包含课程根，空集用替换上游返回值的合成场景走 :retrieve 和 status。旧服务缺字段须等待首次可信观察。新群、越成员和扩大 days 的[人工入箱反例](../../services/api/tests/test_local_batch.py)均为 403。 |

## 本机执行

- uv sync --locked、uv lock --check、uv run --locked ruff check . 通过。
- 初轮 7 个专项文件 80 通过、1 失败，原因是 #115 历史响应少两个新增可空字段。补样例后含该用例、版本回退、独立下载、空集合、迁移与本机范围的 9 项定向复验通过。
- 文件分页、隐藏重复项、预算边界及 Retry-After 提示的 9 项补测通过。服务端运行时 app.openapi() 导出 81 条路径，openapi-spec-validator 0.7.2 校验通过。
- 首次本机全量 uv run --locked pytest -q --tb=short --show-capture=no 为 184 通过、1 失败。[首轮 CI](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/50260115256/job/155016397151) 复现同一问题。新增文件测试的模拟服务把故意篡改的响应 ID 当作请求 ID，使断言在返回错误元数据前中断。固定请求 ID 后保留原校验，uv run --locked pytest -q tests/test_canvas_files.py 共 14 项通过。最终全量与三项 CI 见 [PR #122](https://github.com/CAPTCHA-Ma/KaiXu/pull/122) 最新提交。Starlette TestClient 的 HTTPX 弃用警告仍存在。
- uv run --locked python tests/check_canvas_pool.py 首次在启动 Uvicorn 的 5 秒等待内超时。原命令复跑成功。四课共 20 个 HTTPS 请求，串行和并发分别使用 1 与 4 个连接，峰值为 1 与 4，输出一致。
- uv run --locked python tests/check_wechat_share.py 合成表单取消、确认、附件和清空通过。
- uv run --locked python ../../scripts/check_stage_b_contract.py 通过，覆盖 8 项 UC14 操作、4 项冻结读取、38 组交互、8 条计划和 9 个无效邀请请求。uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator 分别检查 contracts/openapi-first-integration.yaml 与 contracts/openapi-stage-b.yaml 均通过。

## 部署和限制

先用 uv run --locked alembic upgrade head 升级至 0016_canvas_observation。降级会丢弃观察集合与限流截止时间，不更改候选及审核记录。未在生产数据库执行。快照以原子替换发布，避免文件标识、长度和所有可观测时间都不变的原地覆写。无真实学校 PAT、微信实盘或桌面交互测试。桌面端负责轮询、隔离、提示和确认界面。待独立测试、人工审核及产品验收。
