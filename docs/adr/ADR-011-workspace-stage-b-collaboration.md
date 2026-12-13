# ADR-011 工作区阶段 B 协作授权、课程关联权限与邀请令牌传递

**已批准** · 2026-12-12 · 负责人 CNnx686 · [项目负责人确认记录（#11）](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7646944631)

[分期决定](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7642285194) · [基线变更 #45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45) · [契约 PR #44](https://github.com/CAPTCHA-Ma/KaiXu/pull/44) · [阶段 A 后端 PR #41](https://github.com/CAPTCHA-Ma/KaiXu/pull/41)

## 背景与约束

UC14 项目协作与 UC12 Android 在线读取共用首轮工作区投影。客户端需要区分对象不可见、操作越权与成员资格撤销。阶段 A 仍依赖 [#41 的 7a50b674](https://github.com/CAPTCHA-Ma/KaiXu/tree/7a50b6741c8b48a73d8facbb2fdf0e5ad7fb83bd) 和 [#40 的 v0.1 契约](../../contracts/openapi-first-integration.yaml)。本记录确定阶段 B 的规则，保留现有 20 个操作的冻结文件。

## 备选方案、决策与理由

### D1 详情不可见和批内拒绝仅触发复核

普通详情不可见与未知对象统一返回 `404 NOT_FOUND`，避免泄露对象是否存在。客户端收起内容并重读。把详情 404 或批内失败直接视为撤权会误删成果。

桌面仅在当前账号的 `POST /sync/scopes` 返回的 `revokedScopeKeys` 明列目标范围，或同步拉取、回执返回 `HTTP 403 MEMBERSHIP_REVOKED` 且 `scopeKey` 匹配时清理该范围。若 `POST /sync/push` 返回 HTTP 200，单项 `REJECTED / MEMBERSHIP_REVOKED` 仅停止该范围提交并重新对账。Android 首轮仅依赖四个冻结 GET，不能据此删除范围草稿。

### D2 共享项目的关联写入与所有权交接

冻结实现允许 ACTIVE MEMBER 显式解除或改绑课程。成员可能误删自己看不到的私人课程关联，也可能改绑为自己的课程。[#45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45) 将 `PATCH /workspaces/{workspaceId}` 和 `POST /sync/push` 的 `WORKSPACE_UPDATE` 统一为以下规则。

- 只有 OWNER 可显式 `CLEAR` 或 `SET(courseId)`，SET 的目标仍须为操作者可读的 ACTIVE 课程。
- MEMBER 改名或改说明可省略 `courseRelation` 或传 `{"action":"KEEP"}`。保留原关联，包括已归档或成员不可见的课程。
- MEMBER 显式 CLEAR 或 SET 即使指向自己的活动课程，直连也返回 HTTP 403，`Problem.code = FORBIDDEN` 且无 `scopeKey`。批量同步为 HTTP 200，该项 `status = REJECTED`、`code = FORBIDDEN`。两条路径均不得改变原关联、项目 `version` 或范围 `revision`，不得触发撤权清理。
- 交接后保留原私人课程关联。无该课程权限的新 OWNER 和其他成员只能看到 `{"state":"PRIVATE","label":"私人课程"}`，不得泄露原课程 ID 或真实名称。

### D3 Task 和快照实体

向冻结结构直接增加字段或实体会破坏严格 schema。本期沿用 v0.1 的 `Task` 与仅含 `WORKSPACE`、`TASK` 两类记录的 `SnapshotPage`。Android 只按已获准的工作区上下文展示共享标记，其他模块实体留待对应迭代评审。

### D4 共享确认、邀请与成员资格

1. 共享确认前展示完整公开清单并校验 `revision`，变化时返回 `409 SNAPSHOT_CHANGED` 并重新预览。首轮快照不足以证明清单完整。
2. 邀请默认有效期 7 日，`1..30` 天仅为候选范围。首次签发的 201 响应必含非空 `token`，服务端只存摘要。原键同参重放 200，仅返回 invitationId 和 expiresAt，严格省略 token 键。
3. URL 传递令牌可能泄露到代理访问日志、错误实例和分布式追踪。接受邀请仅用 `POST /invitations:accept`，JSON 对象只允许必填非空字符串 `token`，标为 `writeOnly: true`。接受请求中的 token 禁入日志、追踪、分析、重放记录、接受响应和 Problem 的任何字段。
4. 用 `membershipId` 区分退出与重新加入。旧资格的移除或退出请求返回 `409 MEMBERSHIP_CHANGED`，不能作用于新资格。
5. 归档后签发或接受有效邀请均返回 `409 WORKSPACE_ARCHIVED`，不消耗邀请。仍允许有权者撤邀、移除成员和本人退出，成功均返回 204。
6. 失效提示只触发重读。登录、重连、转前台、刷新、打开详情时各自独立复核，避免遗漏通知后继续依赖旧授权。

## 影响与验证

- **后端** 在 #44 同步[阶段 B 契约](../../contracts/workspace-stage-b.md)、[OpenAPI](../../contracts/openapi-stage-b.yaml)和[合成样例](../../contracts/examples/stage-b/collaboration.json)。#45 的权限校验、服务端测试和阶段 A 脱敏样例由基于 #41 的独立 PR 实施，#41 和 #40 保持冻结。
- **客户端** 桌面共享项目编辑仅对 OWNER 开放改绑或解除入口，普通成员默认 KEEP 或省略。接受邀请按 D4 提交。Android 首轮按 D1、D3 在线只读。
- **测试** 按 [#45 的验收条件](https://github.com/CAPTCHA-Ma/KaiXu/issues/45)及[阶段 B 计划](../04-testing/workspace-sync-stage-b-plan.md)独立复验。静态验证覆盖结构与合成交换，权限变更、交接、令牌脱敏及真实端到端另验。产品确认与 PR 非作者审核分别留痕。
