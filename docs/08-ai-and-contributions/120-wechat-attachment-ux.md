# AI 使用报告 · Windows 微信附件下载与上传提示修复

2026-12-19 · [#120](https://github.com/CAPTCHA-Ma/KaiXu/issues/120) · [#121](https://github.com/CAPTCHA-Ma/KaiXu/issues/121) · [桌面修复 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afix%2F120-wechat-attachment-ux)

## 工具和采用范围

AI 编码助手（Antigravity）依据 [ADR-081](../adr/ADR-081-local-bridge.md) 与 [ADR-120](../adr/ADR-120-workspace-source-feeds.md) 核对桌面端微信附件下载与「存为工作区资料」调用链，仅修改桌面端代码与测试：

- 在 `FeedFiles.kt`、`DesktopFeeds.kt`、`FeedEntryCard.kt` 中避免已校验微信附件重复触发桥接 `receipt()`，补充非错误中性提示与「已接收」按钮文案，并将非 `VERIFIED` 接收状态映射为明确中文 `FeedTransferError`。
- 在 `ResourceRecordRoute.kt`、`FeedFiles.kt`、`WorkspaceFeedScreen.kt` 中为 `showFileDialog` 增加可选初始目录参数，对 `KAIXU_RECEIVE_DIR` 做绝对路径、非 UNC、真实目录且非符号链接校验后传入微信选文件框，并精确反馈文件名或内容校验不匹配及 `ResourceFileError`，严禁泄露任何本机路径、选错文件名、令牌或 SHA-256。
- 未改变服务端、本机桥接防覆盖策略或契约。

## 复核与验证

- 人工已确认范围见 #120 与 #121 讨论；代码、测试与隐私边界在本 PR 提交非作者人工复核，本报告不代替独立测试、产品评审或正式批准。
- 本机定向执行 `./gradlew.bat --no-daemon --console=plain -PdesktopOnly=true :shared:jvmTest :desktopApp:test --tests "*Feed*" --tests "*WorkspaceFeed*"`，`:shared:jvmTest` 282/282 通过，桌面端定向 34 项中 33 项通过、1 项跳过（`WorkspaceFeedLiveTest` 需显式开启隔离联调开关），0 失败、0 错误。全量 `:desktopApp:test` 由 GitHub Actions `Client tests` CI 复验。
- 测试均使用临时目录、合成账号、假桥接与文件框替身，未读取真实微信导出目录、用户原文件或生产凭据。
- [AI 使用与贡献台账](README.md)。Windows 原生文件框初始目录定位与实盘微信桥接端到端联调仍待人工核验。
