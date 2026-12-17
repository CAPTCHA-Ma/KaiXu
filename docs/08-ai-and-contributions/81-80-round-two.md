# K12 / K11 第二轮服务端 AI 使用报告

2026-12-16 · CNnx686 · Refs [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81)、[#80](https://github.com/CAPTCHA-Ma/KaiXu/issues/80) · [PR #97](https://github.com/CAPTCHA-Ma/KaiXu/pull/97)

- Codex 使用本地 Git、GitHub CLI、Python、uv、Uvicorn 和临时 PostgreSQL 核对约定、编写契约、实现与测试，并整理[验证记录](../04-testing/81-80-round-two.md)。测试使用随机生成的临时材料与合成数据，未使用真实外部来源凭据或原始聊天。
- [实现提交](https://github.com/CAPTCHA-Ma/KaiXu/commit/5e52d002eaf04bb8c8f5ece740c6762cc0f5213a)包括来源删除与候选重关联、桥接搜索和群名片、附件恢复来源、迁移、服务启动配置、回归与文档。[#82](https://github.com/CAPTCHA-Ma/KaiXu/issues/82) 的资料引用保护保持不变。
- 产品已指定需求与验收范围。主线新增 0013 后，协调者确认改以 0014 接续。自动核验发现并修正旧审核回执的来源投影和已有资料索引的 ORM 声明。数据库仅增加一个可空列。
- 沿用独立 QQ 调研中 Codex 整理的公开源码、隔离启动及 17 次合成请求结论，列出续页和文件核验限制，未引入候选程序或更换适配器。
- 待非作者核对行锁和并发写回、历史与权限、降级丢失来源信息的风险、连接参数及桌面恢复策略。目前没有非作者人工审查或修改记录。真实微信、QQ、生产代理与桌面实盘均未据此验收。
