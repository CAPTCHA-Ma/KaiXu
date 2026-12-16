# #81 来源检索后端 AI 使用报告

- 关联 [Issue #81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · [PR #84](https://github.com/CAPTCHA-Ma/KaiXu/pull/84)。分支 `feat/81-intake-adapters`，本批使用 Refs #81。
- 2026-12-16 使用 Codex 查阅仓库、公开平台文档及 Issue 讨论，编写服务端候选投影、来源控制、受控模拟器、Canvas 与 QQ 网关映射、自动化测试及联调说明。未改客户端、K06 确认流程或数据库结构。
- 已按产品与前端反馈保留正式来源枚举、区分任务和连接、绑定 jobId，区分发生时间、日期和入箱时间。公开样例均为合成内容。未向外部平台提交私人数据或凭据。
- 本地执行 `uv run --locked pytest tests/test_intake.py tests/test_online.py -q`（16 项通过）及 `uv run --locked pytest tests/test_intake_adapters.py -q`（10 项通过），Ruff 和 `uv lock --check` 通过。临时 PostgreSQL 17.12 从 0008 携带候选升级至 0009，核对旧数据、去重、版本、JSON 元数据与隔离。详见[核验记录](../04-testing/81-intake-adapters.md)。
- 人工核验待完成。请非作者复核 HTTPS 目标、账号和群范围、取消与迟到结果、候选字段兼容性及 CI 记录。K06 发送者和撤回字段待确认。三个外部来源均缺获准环境，真实授权、实际抓取和桌面联调尚未验证。
