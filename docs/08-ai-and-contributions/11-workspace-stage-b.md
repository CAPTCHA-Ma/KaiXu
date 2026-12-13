# #11、#45 阶段 B 契约 AI 使用报告

## 2026-12-12 · ADR-011 定稿

- 负责人 CNnx686。关联 [#11 负责人确认记录](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7646944631)、[变更单 #45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45)、[PR #44](https://github.com/CAPTCHA-Ma/KaiXu/pull/44)。正式 Milestone 按项目决定暂缓。
- Codex 对照批准原文和冻结实现，整理 [ADR-011](../adr/ADR-011-workspace-stage-b-collaboration.md)，同步协作契约、早期设计引用、邀请样例、校验脚本及 W11-08/09 等验收条件。只使用合成数据和脱敏占位值，未修改 #40、#41 的冻结契约、服务端、客户端或 CI。
- 人工确认内容包括接受请求正文传令牌、OWNER 独占显式关联写入及 D1–D4 边界。Codex 依此修订，尚待测试独立复验、前端复核及非作者正式评审。
- [验证证据与复测命令](../04-testing/workspace-sync-stage-b-plan.md)覆盖两份契约和早期 OpenAPI 草案、38 条 HTTP 交换、1 条离线事件、8 项计划结构及 9 类非法正文。另做内存负例 15 项（含上述 9 类）与 3 项正常对照，结果符合预期。脚本和服务端 Ruff 通过，冻结服务端专项 14 项、全套 37 项通过，有 1 条上游弃用提示。
- #45 实现与复验另走独立 PR。未实测 UC14 真实邀请、交接、日志与追踪脱敏、桌面与 Android 联调及尚未提供的私人执行数据模块。Actions 和非作者评审以 PR 最新提交为准。

## 2026-12-11 · 初稿与三方评阅

- 2026-12-11（纽约），负责人 CNnx686。[Issue #11](https://github.com/CAPTCHA-Ma/KaiXu/issues/11) 分批评阅，[PR #44](https://github.com/CAPTCHA-Ma/KaiXu/pull/44)，工作分支 `CNnx686/docs-11-stage-b-contract`，基于 [#41](https://github.com/CAPTCHA-Ma/KaiXu/pull/41) 的 7a50b674。
- Codex 读取仓库资料、公开的需求版本和 #11 产品结论，对照现有 OpenAPI、授权策略、成员模型和 W11 验收矩阵。采用范围为[阶段 B 设计提案](../../contracts/workspace-stage-b.md)、[增量 OpenAPI](../../contracts/openapi-stage-b.yaml)、三份合成 HTTP 时序、[自动化契约测试计划](../04-testing/workspace-sync-stage-b-plan.md)及离线校验脚本。
- 仅使用合成账号和占位凭据。样例没有复制真实会话、个人信息或测试环境密钥。未改动服务端、客户端、冻结稿或 CI 配置。
- 已按前端与测试评阅建议区分冻结 DTO 和待定字段、普通 404 和明确撤权、直连与批内拒绝、夹具与真实端到端。产品已冻结阶段 A 和分期范围，协调者转达了产品、测试、前端对 5b2610a 的意见。Codex 据此修订撤权矩阵、跨页断言、邀请重放、移动端输入隔离及状态样例。此记录不代表非作者正式批准。
- 本机两份 OpenAPI 3.1 语法校验通过。离线解析引用，比较 4 个冻结 GET，核对 8 个拟新增操作、38 条合成 HTTP 交换、1 条离线事件及八项场景结构。Ruff 和阶段 A 服务端 14 项专项通过，全套 37 项通过，1 条上游弃用提示。一次性 ASGI 夹具分三轮额外核对 32 + 32 + 4 次交换，范围和复测命令见测试计划。未执行 UC14 实际授权、Windows 与 Android 端到端及尚未提供的数据模块。
