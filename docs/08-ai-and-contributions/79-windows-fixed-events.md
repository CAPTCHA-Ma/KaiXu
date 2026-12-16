# AI 使用报告 · Windows 固定事件和站内提醒

2026-12-16 · [Issue #79](https://github.com/CAPTCHA-Ma/KaiXu/issues/79) · [PR #86](https://github.com/CAPTCHA-Ma/KaiXu/pull/86)

## 使用与采用

Codex 读取项目规则、需求与产品确认，核对 #72 合入前后的差异和 #85 已冻结接口。生成并采用 Windows 事件编辑与提醒代码、共享账号写入和快照必要改动、Room/Compose 回归、脱敏夹具及双目录 HTTP 联调程序。复用现有账号队列、Room v9 和课次展开算法。此 PR 不改服务端、Android 页面或课程导入。

## 核验与修正

- 产品确认后采用受影响范围有例外时拒绝整项修改的规则。#72 合入后回到主线的 `AccountEvents`、`enqueueChange`、挂载后首次重拉和导航入口。
- 初次 Compose 用例直接点击时遇到主线程限制，改为仓库已有的语义点击并核对详情。对照后端样例补上跨日结束日期，另覆盖两端竞争、回执拒绝后的课表和提醒。
- [验证记录](../04-testing/windows-fixed-event-sync.md)列出固定提交、实测结果、命令和测试边界。测试账号和标识在临时服务运行时生成。截图仅含合成课程，未提交口令、令牌或个人数据库。

## 人工复核

已采用 [Issue 中的产品规则](https://github.com/CAPTCHA-Ma/KaiXu/issues/79#issuecomment-7762352020)。代码、自动化结果和截图尚待独立非作者评审。建议在两个实际 Windows 窗口复核编辑提示、课次详情跳转及切换账号后提醒清除。当前没有人工验收或合并结论。
