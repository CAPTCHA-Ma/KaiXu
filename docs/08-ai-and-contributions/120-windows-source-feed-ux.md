# AI 使用报告 · Windows 来源动态体验修复

2026-12-18 · [#120](https://github.com/CAPTCHA-Ma/KaiXu/issues/120) · [#121](https://github.com/CAPTCHA-Ma/KaiXu/issues/121) · [前端 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afix%2F120-121-windows-source-feed-ux)

## 工具和采用范围

Codex 根据[首轮实盘记录](https://github.com/CAPTCHA-Ma/KaiXu/issues/120#issuecomment-7840459368)和 [ADR-120](../adr/ADR-120-workspace-source-feeds.md) 核对桌面调用链，修改选课器、账号私有课程名缓存、保存框调用与卡片反馈、消息标题及旧日志回读，补充快照说明、合成测试和验证文档。未更改服务端、契约、更新频率、消息去重键或人工确认流程。

## 复核与验证

- 人工已确认范围见 #121 和 #120 实盘评论。代码及测试在本 PR 提交非作者复验，本报告不代替独立测试、产品判断或正式批准。
- Codex 核对候选列表的排序、成功观察、已有文件发布保护及任务标题长度上限。验证使用临时目录、合成账号、一次性回环和原生保存框替身，未读取实际快照、生产凭据、用户附件或现用桥接，未调用外部模型。
- 首轮桌面专项 42 项通过。检查截图后去除卡片正文重复的首行，保留完整消息。新版服务归档与旧迁移脚本不匹配，改用实盘基线服务归档完成 64 项隔离回放。两轮用例有重叠，均无失败或跳过。
- [命令、结果和合成截图](../04-testing/120-windows-source-feed-ux/README.md) · [AI 使用与贡献台账](README.md)。Windows 原生窗口归属、实盘授权恢复与共享工作区隔离仍待人工核验。
