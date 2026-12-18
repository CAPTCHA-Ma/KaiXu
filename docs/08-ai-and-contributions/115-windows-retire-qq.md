# Windows 来源下线 AI 使用报告

2026-12-18 · CNnx686 · K12 · [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · [#115](https://github.com/CAPTCHA-Ma/KaiXu/issues/115) · [Windows PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F115-windows-retire-qq)

## 采用范围

Codex 使用 Git、GitHub CLI 和本地源码核对[组内结论](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7831057232)、原有扫码入口及主线课程群绑定。采用的改动包括移除 QQ 授权、轮询与桥接路径，限制旧来源和候选操作，保留来源删除、缓存解码和只读回看。同步更新了 Windows 测试、隔离联调脚本、验证记录、变更记录和台账。未更改服务端、契约、Android 或数据库结构。

## 实际验证与修正

Codex 在 Windows 运行 Gradle、Compose 测试及临时 SQLite 联调。发现“全部候选”的通用提示可能引导用户确认已下线的记录，已在包含历史 QQ 候选时隐藏该提示。修正联调脚本结尾的数据库会话用法后，重新核对删除结果。专项 63 项通过，另有 1 项由固定后端隔离联调单独执行通过。共享 JVM 全量 266 项通过，桌面全量结果统一记录在 Windows PR。详见[两端提交、实际命令、结果及截图](../04-testing/115-windows-retire-qq/README.md)。

测试只使用随机身份、合成消息、临时回环和经检查的测试界面截图。未使用真实账号、登录态、个人文件或第三方客户端。外部模型与真实上游未参与测试。

## 人工复核

组内已确认下线范围。提交时尚无本次人工代码修正或正式批准记录。请非作者核对删除确认、删后同一候选回读、旧绑定与微信混用、附件入口隔离和实际检查结果。独立验收与合并由项目流程另行记录。
