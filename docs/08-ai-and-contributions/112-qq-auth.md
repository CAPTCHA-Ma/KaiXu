# Windows QQ 扫码授权 AI 使用报告

2026-12-17 · CNnx686 · K12 · [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · [变更 #112](https://github.com/CAPTCHA-Ma/KaiXu/issues/112) · [前端 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F112-qq-auth-status-polling)

## 工具与采用范围

Codex 使用 Git 和 GitHub CLI 核对主线、[变更定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/112#issuecomment-7812764044)和[主单结论](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7812765909)，修改 Windows 来源编辑面板、授权等待与导航清理，收紧回环客户端对未扫码响应的识别。沿用既有授权页地址校验和账号挂载检查。没有修改后端、契约、配置或 Android。

Codex 编写合成回环与协程虚拟时间测试，运行 Gradle 和 Compose 桌面测试，整理变更记录与[Windows 验证结果](../04-testing/112-qq-auth/README.md)。测试通过注入的浏览器替身记录调用，截图只取 KaiXu 的合成界面。未使用第三方管理凭据、真实账号或真实扫码页。

## 人工核验

负责人已确认 #112 的功能范围。尚无本 PR 的人工代码修正或正式批准记录。请非作者复核授权入口、异常响应、120 秒边界、取消及切换后的迟到响应隔离。实际浏览器分派、NapCat 授权和真实群列表需要在单独获授权的环境中验证。
