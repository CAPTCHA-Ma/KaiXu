# AI 使用报告 · Windows 第二轮实盘反馈

2026-12-16 · CNnx686 · [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · [#80](https://github.com/CAPTCHA-Ma/KaiXu/issues/80) · [#79](https://github.com/CAPTCHA-Ma/KaiXu/issues/79) · [综合 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F81-80-79-windows-round2)

## 使用工具与采用范围

Codex 在 Orca 中核对 Issue 定稿、既有 Windows 客户端和服务端回执实现。通过 Git、GitHub CLI、Gradle、JDK 21 和 JBR 21 进行集成与验证。桌面改动包括 HTTP 连接与幂等重连、邀请码回执提示、删除来源与历史候选、群搜索和名片、勾选导入提示，以及并行工作树贡献的历史版本、引用任务和重复日期交互。合成回环与 Compose 测试、截图及说明一并提交。未改 Android、Room、服务端或真实桥接配置。

## 核验与修正

产品范围以三条 Issue 定稿为准。AI 对照 [#94](https://github.com/CAPTCHA-Ma/KaiXu/pull/94) 和[固定契约](https://github.com/CAPTCHA-Ma/KaiXu/commit/26ed2bc84965afe66bd482daee098fb21df5924b)复查。根据 JBR 探针排除已收部分响应的重试，按端点限制重放。当同键邀请回执没有明文时，提醒用户先撤销。候选解析区分 JSON null、缺少字段和其他来源。旧桥接只在首页明确拒绝附加查询字段时切换到本机匹配。

所有测试输入与截图均为合成数据。未向外部服务提交账号凭据、学号、聊天记录或个人文件。未使用真实 Canvas PAT、微信快照、QQ 登录态或既有桥接服务。

## 验证与人工审核

[Windows 复验记录](../04-testing/windows-round2/README.md)列出命令、实际结果、截图和替身范围。最新推送与 PR 检查在综合 PR 中核对。自动化和 AI 检查不计作人工验收，尚待独立复验和非作者正式批准。请重点检查重复提交边界、账号切换、历史候选归属、名片可见范围、引用保护及日期联动。真实来源需另行授权。
