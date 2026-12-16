# #81 外部来源核验记录

2026-12-16 · [Issue #81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · [后端联调协议及合成样例](../../services/api/src/kaixu_api/modules/intake/README.md)

## 真实来源

负责人尚未确认获准环境。本次只访问公开平台文档，未请求第三方账号数据。以下三个来源均无真实抓取样例，未在真实来源执行暂停、恢复、取消或失权重试。

| 来源 | 授权和能力核查 | 当前结果和解除条件 |
| --- | --- | --- |
| Canvas | [OAuth2 规则](https://developerdocs.instructure.com/services/canvas/oauth2/file.oauth)规定多人应用通过 OAuth 取得授权。个人手工生成的访问凭据只适合开发者自身测试。 | **阻塞**。需要学校批准的测试域、开发者密钥与 OAuth 授权流程、使用者授权和可读取的课程及测试内容。当前实现只消费已授权凭据，未实现 OAuth 签发和续期。不要向他人索取手工令牌。 |
| 微信 | [网站微信登录](https://developers.weixin.qq.com/doc/oplatform/Website_App/WeChat_Login/Wechat_Login.html)提供身份授权，未核实可读取个人微信群通知的官方范围。[企业微信会话内容存档](https://developer.work.weixin.qq.com/document/path/91774)涉及企业权限和 SDK 解密，与普通微信登录分属不同场景。 | **阻塞**。需产品确认目标平台、官方可用消息通道、群组和参与者授权、数据处理范围及获准测试环境。若改用企业微信，需先确认适用范围和基线，再由开通存档的测试企业提供合规网关。当前仅保留通用 HTTPS 契约，无个人微信群直连。 |
| QQ | [接入](https://bot.q.qq.com/wiki/develop/api-v2/)需要机器人应用。官方[群消息事件](https://bot.q.qq.com/wiki/develop/api-v2/autogen/event/group_message_create.html)包括群 @ 机器人和开启全量接收后的群消息，能力取决于机器人授权。 | **阻塞**。需获准测试机器人、测试群、事件订阅与接收权限，以及已验签、能绑定账号和群权限并筛选通知的 HTTPS 网关。尚无此网关或已授权事件。未验证群公告历史拉取能力。 |

### 适配范围

- 管理员在受控环境注入 `KAIXU_CREDENTIAL_MASTER_KEY`（32 字节密钥的 Base64 表示）。启用新通道前确认账号与授权目标一致，切换域或网关时撤销旧授权、隔离旧凭据。客户端不可配置上游地址。HTTPS 禁止重定向。同类专用地址和 `KAIXU_SOURCE_ENDPOINTS` 通用地址同时设置时拒绝检索。
- Canvas 使用 `KAIXU_CANVAS_BASE_URL` 指定单一 HTTPS 站点根地址。scope 示例为 `{"courseIds":["7"]}`。按选中课程读取 [课程详情](https://developerdocs.instructure.com/services/canvas/resources/courses)、[作业列表](https://developerdocs.instructure.com/services/canvas/resources/assignments)、[经典测验](https://developerdocs.instructure.com/services/canvas/resources/quizzes) 和 [公告](https://developerdocs.instructure.com/services/canvas/resources/announcements)。需对这些 GET 路径授予只读权限。公告按 context_codes[] 查询，使用平台默认时间窗。未覆盖 New Quizzes 专用字段、全部历史公告或正文内嵌文件。
- ID 由课程、对象种类和对象 ID 组成。关联经典测验的作业优先保留测验。name/title 映射候选标题，description/message 为原文，缺失时回退标题。created_at/posted_at 对应发生时间，due_at 对应 deadlineAt。仅映射显式附件元数据。每次限 1–20 门课程、500 个原始对象、4 MiB，单列表最多 20 页。逐页检查同站点、路径、公告课程范围及任务状态，任一失败丢弃整批。未自动创建正式课程、事件或任务。
- QQ 使用 `KAIXU_QQ_EVENT_ENDPOINT` 指定受信 HTTPS 网关。scope 示例为 `{"groupIds":["g1"]}`。POST 协议同通用适配器，网关必须用授权凭据核实账号和群权限，禁止仅按请求中的 ID 放行。响应为已验签、已筛选的 `{t,d}` 事件数组。服务端再次按 group_openid 筛查，处理 GROUP_AT_MESSAGE_CREATE 和 GROUP_MESSAGE_CREATE，群和消息 ID 共同定键，映射 content、timestamp 与附件名称、类型、大小。同一消息重复投递只保留一次。未实现公网回调或验签服务，禁止把机器人 AppSecret 当作网关凭据。
- 解除阻塞后逐源以授权账号选择课程或群，抓取一条脱敏记录，核对 GET /candidates 的原始标识、版本、原文、时间和附件。重复抓取后核对键和数量，修改来源内容后再查版本。分别在抓取中暂停、恢复后重试、按 jobId 取消、模拟失权再授权，记录实际结果与时间，确认日志和响应无密钥。只附脱敏凭证，不在仓库登记账号、令牌或原始聊天。

## 模拟器与本地回归

- 本轮仅后端。Windows 上使用 Python 3.13.5、FastAPI 与临时 SQLite。模拟账号依次测试 ok、重复 ok、unavailable、unauthorized、updated，同一来源的 v1 和 v2 共享键，旧待审候选转 SUPERSEDED。并发测试在上游返回前发出取消、暂停、撤权或修改范围，验证成功与失败迟到结果均不会重写状态。重试保留上一次成功时间，成功后才刷新。
- HTTPS 测试使用 httpx.MockTransport。Canvas 合成课程、作业、测验和公告覆盖分页、附件、关联测验去重、字段变更与取消。QQ 仅测试网关合成群事件。微信仅测试通用协议日期字段。以上均不证明平台接通。
- PostgreSQL 17.12 独立临时实例，执行 `alembic heads`、`alembic upgrade 0008_online`，用注册账号手工粘贴候选，再执行 `alembic upgrade head` 和 `alembic current --check-heads`。确认单头 `0009_invitation_membership`，旧行标题和内容可读。第二账号模拟获取 ok、ok、updated，只能看到自己的两个版本，键一致、旧版 SUPERSEDED、附件大小 123。无新增迁移。#79 合并后应在合并基线上复跑。
- 真实来源验证、桌面 UI 与 K06 联调、非作者评审仍待完成。
