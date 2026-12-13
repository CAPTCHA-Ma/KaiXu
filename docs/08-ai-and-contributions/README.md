# AI 使用与贡献台账

| 日期 | 关联事项 | 工具与用途 | 核验记录 |
| --- | --- | --- | --- |
| 2026-12-13 | [#40](https://github.com/CAPTCHA-Ma/KaiXu/issues/40) | AI 助手，服务端全量模块实现、与 `master` 冲突合并、迁移链统一及 Docker PG16/Redis7 实库核验 | [AI 使用报告](40-server-implementation.md) · [验证记录](../04-testing/server-implementation-verification.md)。跨端联调与非作者复核待完成。 |
| 2026-12-13 | [#11](https://github.com/CAPTCHA-Ma/KaiXu/issues/11) · [#45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45) · [PR #51](https://github.com/CAPTCHA-Ma/KaiXu/pull/51) | Codex，在线共享、邀请、撤权、迁移及多账号桌面回环 | [AI 使用报告](11-workspace-collaboration-api.md) · [实测记录](../04-testing/workspace-collaboration-api.md)。待非作者复核。 |
| 2026-12-13 | [#11](https://github.com/CAPTCHA-Ma/KaiXu/issues/11) · [#45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45) · [PR #49](https://github.com/CAPTCHA-Ma/KaiXu/pull/49) | Codex，工作区仓储、领域用例、Room 原子入队与权限联调 | [AI 使用报告](11-workspace-room.md) · [验收记录](../04-testing/workspace-room-sync-verification.md)。非作者复核待完成。 |
| 2026-12-11 | [#11](https://github.com/CAPTCHA-Ma/KaiXu/issues/11) · [PR #41](https://github.com/CAPTCHA-Ma/KaiXu/pull/41) | Codex，契约与权限修正、测试、脱敏 HTTP 样例、本机复验记录 | [AI 使用报告](11-workspace-sync-server.md) · [阶段 A 验收记录](../04-testing/workspace-sync-server-stage-a.md)。产品基线已确认，已由非作者核对并合入 `feat/40-server-implementation`。 |
| 2026-12-12 | [#45 课程关联权限报告](45-owner-only-course-link.md) · [PR #46](https://github.com/CAPTCHA-Ma/KaiXu/pull/46) | Codex，工作区授权策略、双入口回归测试、脱敏样例与复验记录 | 产品规则已确认，代码、样例及跨端行为待人工复核 |
| 2026-12-11 | [#11](https://github.com/CAPTCHA-Ma/KaiXu/issues/11) · [PR #43](https://github.com/CAPTCHA-Ma/KaiXu/pull/43) | Codex 编写 Room v7 迁移、账号分库与桌面切换隔离，运行 Windows 测试并核对 CI | [AI 使用报告](pr-43-ai-usage.md) · [验证记录](../04-testing/workspace-space-context-verification.md)。前端协调者核对最新提交及证据后合并。 |
| 2026-12-11 | [#11 阶段 B 报告](11-workspace-stage-b.md) · [PR #44](https://github.com/CAPTCHA-Ma/KaiXu/pull/44) | Codex，协作与 Android 读取草案、脱敏样例、契约校验和测试计划 | 已按协调者转达的产品、测试和前端意见修订，待复阅与非作者正式批准 |
| 2026-12-12 | [#11、#45 阶段 B 报告](11-workspace-stage-b.md) · [PR #44](https://github.com/CAPTCHA-Ma/KaiXu/pull/44) | Codex，整理 ADR-011，更新邀请传递、课程关联权限决策、示例、校验及验收计划 | [项目负责人已确认 D1–D4](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7646944631)，最新差异待独立复验及非作者正式批准 |
| 2026-12-11 | [#10](https://github.com/CAPTCHA-Ma/KaiXu/issues/10) · [PR #25](https://github.com/CAPTCHA-Ma/KaiXu/pull/25) | Codex 协助集成重复课次与分屏日历、执行 Windows 回归及整理证据 | [AI 使用报告](pr-25-ai-usage.md) · [实际验证与原生窗口复验步骤](../04-testing/workspace-recurring-overview-verification.md)。项目负责人授权协调人核对最终 SHA 和验收证据并合并。 |
| 2026-12-11 | [#11 服务端 CI 报告](11-server-tests-ci.md) · [PR #42](https://github.com/CAPTCHA-Ma/KaiXu/pull/42) | Codex，编写 PR 工作流、核对触发路径与权限、复跑服务端测试和契约校验 | 待非作者核对工作流及最新提交的 Actions 日志 |
