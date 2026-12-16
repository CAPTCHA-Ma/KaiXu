# AI 使用报告 · Windows 课程发现与本机群消息

- 关联 [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · K12/P1 阶段二 · [对应 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F81-real-sources-desktop)。GitHub 未设置 Milestone。
- Codex 核对产品评论、固定后端源码与接口样例，编写 Windows 来源编辑器、回环客户端、白名单入箱逻辑、测试和复验说明。沿用 #87 的导航、状态与候选预览，保留 #88 的资料入口与会话变更。
- 采用范围限桌面端、测试和记录。未改 Android、Room、后端与 K06 确认逻辑。凭据值仅在隔离进程中随机生成，材料和截图只含合成数据。
- 自动核对并修正了输入框清空断言、未选课程的拉取条件、微信导出状态文案、异步取消和本机元数据校验。来源回归发现旧网关标识与本机标识规则不同，已保留旧格式并补充测试。执行过程、验收证据与未验边界见[验证记录](../04-testing/81-real-sources/README.md)。
- 尚无人工审查或人工修正记录。请非作者检查令牌和会话隔离、显式确认、误选与取消、文件失败反馈与 CI。三个真实平台及 K06 入库需在取得相应授权后分别复核。
