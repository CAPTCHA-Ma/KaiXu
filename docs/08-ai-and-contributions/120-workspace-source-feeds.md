# 工作区来源动态后端 AI 使用报告

2026-12-18 · CNnx686 · [#120](https://github.com/CAPTCHA-Ma/KaiXu/issues/120) · [#121](https://github.com/CAPTCHA-Ma/KaiXu/issues/121) · [本分支 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F120-121-workspace-source-feeds)

## 使用及采用范围

Codex 借助 Git、GitHub CLI、uv、pytest 和 Ruff 核对两单讨论与既有接口，编写 [ADR-120](../adr/ADR-120-workspace-source-feeds.md)、[契约和样例](../../contracts/120-workspace-source-feeds.md)，实现 Python 来源任务、下载代理、桥接、0016 迁移和合成测试。采用来源级成功观察集合解决候选版本回退，按用户授权的原始文件内容计算微信指纹，移除微信窗口自动点击。未修改桌面代码。调试只使用合成账号、随机测试密钥、临时数据库和自建 HTTPS 回环。

## 人工核验、修正与未验项

产品确认变更批次、版本字段、全群边界、发现变更后的防抖和多账号隔离。按协调者指出的候选版本复用问题补充 A → B → A 核验，明确拒绝显式 allMembers=false。Codex 发现旧 QQ 固定响应缺少新增空字段后同步更新样例，核对旧回执和确认目标。无非作者人工代码评审或实盘通过记录。具体测试结果、未验项和复现命令见[验证记录](../04-testing/120-workspace-source-feeds.md)。人工复核重点为数据库升级、跨账号隔离、撤权后断流、签名处理和本机文件竞态。
