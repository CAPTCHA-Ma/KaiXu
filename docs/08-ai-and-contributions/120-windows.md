# Windows 工作区来源动态 AI 使用报告

关联 [#120](https://github.com/CAPTCHA-Ma/KaiXu/issues/120) 与 [#121](https://github.com/CAPTCHA-Ma/KaiXu/issues/121)，负责人 CNnx686，交付批次为工作区来源动态。见 [Windows 综合 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F120-121-windows-source-feeds)、[后端 PR #122](https://github.com/CAPTCHA-Ma/KaiXu/pull/122) 和 [UI 使用报告](120-feed-ui.md)。

## 使用工具及采用范围

Codex 根据仓库源代码、产品确认与固定契约生成并修订 Kotlin、合成测试、回环验证脚本和本文。采用范围包括迁移 DPAPI 配置、工作区本机动态、按来源合并刷新、权限撤销与迟到响应处理、可选候选提炼、工作区入口和附件操作。没有修改服务端或接触真实微信、学校账号、外部模型和现用接收目录。合成测试使用随机账号、一次性回环令牌、临时库和虚构正文。

## 核对与修正

项目负责人已确认基线变更、AI 出站边界与防抖计时口径。根据后端确认，从历史候选中定位最近一次完整观察的候选 ID，按稳定记录键比较版本。确认失败轮保留上一次观察，回退到已经出现过的版本仍视为更新。将跨工作区状态、用户确认、附件校验和旧会话迟到回包列为专项检查。

[验证记录](../04-testing/120-windows/README.md) 给出执行命令、结果、覆盖范围和限制。代码修正和自动化复跑由 Codex 完成。非作者正式评审、共享工作区真实环境授权复核、原生文件选择与安装包实盘均待人工完成。
