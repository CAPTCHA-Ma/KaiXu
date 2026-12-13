# #11 阶段 B 协作授权和 Android 在线读取契约

**[ADR-011](../docs/adr/ADR-011-workspace-stage-b-collaboration.md) 已于 2026-12-12 [获批](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7646944631)，八个协作操作已接入服务端。** [#11 分期决定](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7642285194)由 CNnx686 负责，正式 Milestone 按项目负责人决定暂缓。Refs #11、Refs #45。以 [#41 的 7a50b674](https://github.com/CAPTCHA-Ma/KaiXu/tree/7a50b6741c8b48a73d8facbb2fdf0e5ad7fb83bd) 评审，保留 [#40 冻结的 v0.1](openapi-first-integration.yaml) 和[首轮接口文档](kaixu-first-integration-api-doc.md)。[#45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45) 的新权限由独立 PR 实现。

[OpenAPI 3.1 增量](openapi-stage-b.yaml)列出 8 个 UC14 操作，另将原有 4 个 GET 标为 UC12，方便客户端独立查看。导入时保持两个 YAML 同目录。合并规格时仅追加 UC14 路径及其依赖组件，冻结的 20 个操作保持原样。[逐项自动化计划](../docs/04-testing/workspace-sync-stage-b-plan.md)区分现有夹具证据与待执行验收。实际操作见[预览入口](../services/api/src/kaixu_api/modules/collaboration/README.md)和[实测记录](../docs/04-testing/workspace-collaboration-api.md)。

### 前端样例入口

三个 JSON 都是按契约构造的合成数据，按 `exchanges` 顺序取 `request` 和 `response`，遇到 `event=OFFLINE` 只切换客户端状态，`case` 是测试步骤。每个文件独立初始化，凭据只留占位。样例中无响应体的 204 省略 `json`，断网没有 HTTP 状态码。已有实测交换另见[阶段 A 索引](examples/workspace-sync/README.md)。

| 文件 | 页面或契约断言 |
| --- | --- |
| [确认共享、邀请、接受、撤销、移除及退出](examples/stage-b/collaboration.json) | 接受前 404，拒绝自选角色，重放不重复授权，撤权后旧邀请不能恢复访问。退出、归档和过期预览各用独立分支。 |
| [桌面待同步到手机在线重读](examples/stage-b/confirmed-read.json) | 同账号双会话，手机先见 v2，桌面收到 APPLIED 后手机重认证才在本次刷新读到 v3。核对同一 ID、任务日期和空关联。 |
| [仅课程不可见到项目失权](examples/stage-b/access-change.json) | 先替换为 PRIVATE，项目仍可读。后续详情 404 收起正文，对账或快照明确失权才清理。第一段使用权限投影替身。 |

### 名称和证据

本文的 **UC14 为项目协作，UC12 为 Android 在线操作**，沿用本实现仓库的[设计索引](../docs/03-design/system-design/README.md)及 [W11 矩阵](../docs/03-design/workspace-account-integration.md)。[需求仓库 SRS 固定版](https://github.com/KaiXu-SE/SE-Project-KaiXu/blob/4bbc00898f4d04bf71321cf67782e798af3dfc13/docs/requirements/srs.md)使用另一套编号，UC-10 为邀请和撤权，UC-12 为个人安排，UC-14 为 Android，UC-18 为交接和归档。原《KaiXu_用例分解》群文件在本仓库没有固定副本，按仓库内追溯关系核对。

- [模型图 2、5、9](../docs/02-analysis/srs-models/MODEL_NOTES.md)与[共享流程 §7.3](../docs/03-design/system-design/01-architecture-design.md)要求成员确认邀请才获权、共享进度与私人安排分开。
- [路径设计 §4.2](../docs/03-design/system-design/03-api-design.md)、[早期 OpenAPI](../docs/03-design/system-design/openapi.yaml)、[成员与邀请模型 §3.4–3.5](../docs/03-design/system-design/06-lean-schema.md)提供动作和字段原型。实际首轮以 [08 契约](../docs/03-design/system-design/08-server-api-contract.md)、[工作区策略](../services/api/src/kaixu_api/modules/workspaces/policy.py)、[同步服务](../services/api/src/kaixu_api/modules/sync/service.py)及[阶段 A 记录](../docs/04-testing/workspace-sync-server-stage-a.md)为准。沿用 `Problem`、`courseRelation` 及范围快照，不采用旧稿的 Error、linkedCourse、变更日志游标。

## 1. UC14 桌面在线协作

路径均相对 `/api/v1`。令 P 代表 `/workspaces/{workspaceId}`。所有请求用 Bearer，服务端从当前会话取操作者，逐请求核验项目、角色和状态。有资格的项目所有者或 ACTIVE 成员才有读取权。成员派生权限只适用于 `PROJECT + SHARED`。私人工作区仅所有者可见，课程不建立成员行。

| 操作与请求 | 事务成功结果 | 失败或重放边界 |
| --- | --- | --- |
| OWNER `POST P:confirm-sharing`，传 `{baseVersion, revision}` | 200 Workspace，PERSONAL → SHARED，建立唯一 ACTIVE OWNER，记录确认范围，尚无其他访问者 | 同步后展示完整公开清单。取消不发送。预览 revision 不匹配返回 409 SNAPSHOT_CHANGED，须重新预览确认。仅业务版本冲突为 409 VERSION_CONFLICT。 |
| OWNER `POST P/invitations`，传 `{}` 或 `{"expiresInDays":7}` | 首次 201 必含 invitationId、token、expiresAt，单次邀请固定为 MEMBER | 服务端只存令牌摘要。原键同参重放 200，仅含原 ID 与到期时间，token 键必须缺席。令牌遗失须撤销并用新键签发。 |
| OWNER `GET P/invitations`，可选 cursor、limit | 200，items 仅含待接受邀请的 invitationId、expiresAt，另有 nextCursor | 不含令牌、摘要或已处理邀请。 |
| OWNER `DELETE P/invitations/{invitationId}`，无体 | 204，撤销未用邀请 | 已接受返回 409 INVITATION_USED，撤销邀请不撤销成员资格。 |
| 登录用户 `POST /invitations:accept`，传 `{"token":"REDACTED"}` | 明示角色并确认后 200 Workspace，按接受者权限重新投影。有效邀请至多建立一个 MEMBER | 无效 404 NOT_FOUND。过期、已撤、已用分别 409 INVITATION_EXPIRED、INVITATION_REVOKED、INVITATION_USED。原接受者仍持有**同一次**资格才可重复成功。 |
| OWNER / MEMBER `GET P/members`，可选 cursor、limit | 200，items 含 membershipId、userId、displayName、role、status=ACTIVE、joinedAt，另有 nextCursor | 仅列活跃资格，每次翻页复核。成员变更提示到达后废弃旧页。 |
| OWNER `DELETE P/members/{userId}?membershipId=…`，无体 | 204，目标 MEMBER 变 REMOVED，立即撤销后续访问，保留项目历史 | 禁止移除 OWNER。项目与用户、该次资格须一致，重新加入后的旧请求返回 409 MEMBERSHIP_CHANGED。 |
| MEMBER `POST P:leave?membershipId=…`，无体 | 204，本人变 LEFT，关闭受限界面并立即对账 | OWNER 须先交接。不能代表其他成员退出，资格已换时同上。 |

**邀请有效期与令牌。** 默认 7 日，`1..30` 天仅为候选范围。只有首次签发的 201 响应返回非空令牌。接受请求必须使用 `application/json`，对象仅含非空字符串 `token`（`writeOnly: true`）。缺少请求体或字段、空串、类型错误、额外字段（含 userId、role）均返回 400 VALIDATION_FAILED。不得在 URL、查询或请求头中传递邀请令牌。

入口、代理、应用和客户端均不得记录原始令牌或接受请求正文。禁入日志、分析、追踪、审计和幂等重放记录。接受响应不回显令牌，任何 Problem 字段（含 detail、errors）均不得含令牌值。接受失败的 `Problem.instance` 固定为 `/api/v1/invitations:accept`。

**共同规则。** 协作写操作都要求 UUID `Idempotency-Key`，不进桌面离线队列。绑定账号、动作、路径目标、查询与正文摘要。相同键不同输入返回 409 OPERATION_ID_REUSED。当前权限优先于重放。相同撤销或移除原键仅确认原动作，重试本人退出后已失权则返回带该范围的 403 MEMBERSHIP_REVOKED，不能作用于新资格。有效邀请遇到已有活跃成员时不重复建行或改角色，返回当前项目并消耗该邀请。旧邀请即使用户后来用新邀请加入也不能重新生效。接受和撤销并发时只允许先提交的一方改变邀请状态。

错误体为 `application/problem+json`，沿用 type、title、status、code、detail、instance、requestId，`X-Request-Id` 与 requestId 一致。输入无效 400 VALIDATION_FAILED，认证失败 401 UNAUTHENTICATED，角色不足 403 FORBIDDEN，未知或从未授权的对象 404 NOT_FOUND，状态不符 409 INVALID_STATE，限流 429 按 Retry-After 等待，依赖不可用 503 SERVICE_UNAVAILABLE。过期判断依据服务端时间。

**事务与可见性。** 共享确认只包括获准公开的任务和来源、共同事件及项目资料。私人课程、个人执行记录和凭据不进入共享内容。完整预览依赖各模块提供清单并纳入同一 revision，不能只从首轮快照推断内容齐全。若无法确认完整性则暂停确认。成员变更与共享写入串行校验，原子更新资格、相关范围 revision、审计及必要的本人脱链结果。成员变化即使不改项目业务 version 也必须使旧快照失效。撤权先提交则拒绝后续写，不改变原业务版本。反序则保留已提交历史，禁止失权后回放正文。

## 2. 权限和读取边界

| 对象或状态 | 首轮行为 | 客户端约束与阶段 B 增量 |
| --- | --- | --- |
| ACTIVE 工作区 | OWNER 的 allowedActions 为 ARCHIVE、CREATE_TASK、UPDATE。共享 MEMBER 为 CREATE_TASK、UPDATE。 | 动作仅供显示。协作管理另按角色判定，不向冻结枚举擅加值。 |
| ARCHIVED 工作区 | 默认 `GET /workspaces` 只列 ACTIVE。显式 `status=ARCHIVED` 和按 ID 仍可读。OWNER 仅 RESTORE，MEMBER 为空。 | 桌面 OWNER 对 P 发送 `POST :archive` 或 `:restore`，携带 Idempotency-Key 和 baseVersion。保持 id、createdAt、历史关联。恢复清空 archivedAt，不重建已取消时段。 |
| 归档写入 | MEMBER 归档或恢复返回 403 FORBIDDEN。按当前版本改归档项目、在其下建任务为 409 WORKSPACE_ARCHIVED。旧版本冲突 409 VERSION_CONFLICT 含 currentVersion。 | Android 不提供管理入口。归档时签发或接受有效邀请均返回 409 WORKSPACE_ARCHIVED，不消耗邀请。允许撤邀、移除和本人退出。 |
| 课程关系 | NONE 仅 state，隐藏行。ACCESSIBLE 仅 state、courseId、name、status。PRIVATE 严格为 `{"state":"PRIVATE","label":"私人课程"}`。 | 列表、详情、快照、写回与重放一致。PRIVATE 无课程 ID、真名、状态、描述、链接或跳转，项目自身 id、状态及 ownerUserId 按 Workspace 保留。加载失败不可转为 NONE。 |
| 关联写入 | `PATCH P` 传 baseVersion、变更字段及可选 courseRelation。#41 的 UPDATE 允许 ACTIVE MEMBER 显式 CLEAR 或 SET，#45 将其收紧，见下表。 | 普通说明编辑发 KEEP 或省略关联字段。description 省略保留，null 清空。Room 的 PRIVATE 设 course_relation_state=PRIVATE、linked_course_id=null。先降级依赖项目再清受限课程，同事务满足外键。 |
| 命名 | 同一 owner_user_id、kind、name 唯一，去首尾空白、区分大小写，含归档名称。冲突 409 WORKSPACE_NAME_CONFLICT。 | 不同所有者同名合法。按 ID 落库、导航和同步，不能以名称去重。 |

### #45 共享项目关联写权限（已由 #46 实现）

以下均以 ACTIVE 共享项目、当前成员资格、合法输入和正确 baseVersion 为前提。桌面只向 OWNER 开放改绑或解除入口。MEMBER 的 UPDATE 动作仍允许改名和改说明。服务端对两条写入路径独立核验角色。

| 操作者与动作 | 直连 `PATCH P` | `POST /sync/push` 的 WORKSPACE_UPDATE（HTTP 200） | 结果 |
| --- | --- | --- | --- |
| MEMBER 省略 courseRelation 或传 `{"action":"KEEP"}` | 200 | APPLIED | 更新普通字段，保留原关联，包括已归档或对成员不可见的私人课程。 |
| MEMBER 显式 CLEAR 或 SET，即使目标是其自己的 ACTIVE 课程 | 403，`Problem.code = FORBIDDEN`，无 `scopeKey` | `status = REJECTED`、`code = FORBIDDEN` | 原关联、项目 `version` 和范围 `revision` 均不变。保留项目访问和草稿，不触发撤权清理。 |
| OWNER 显式 CLEAR 或 SET(courseId) | 200 | APPLIED | 解除原关联或改绑到操作者可读的 ACTIVE 课程，实际变更推进项目版本与范围版本。 |

所有权交接保留原私人课程关联。无课程权限的新 OWNER 与其他成员仅见 `{"state":"PRIVATE","label":"私人课程"}`，不泄露课程 ID 或真名。交接接口在本批八个操作之外。

### 授权变化、通知和对账

1. 拟用 UC14 的**失效提示**触发重读。提示仅定位 workspaceId 与变化类型（资格或投影），客户端绑定当前 spaceId、accountId、generation 和请求轮次，不传项目标题或正文。提示只触发重读，不能据其删数据。无可依赖的推送接口。重连、登录、前台恢复、刷新和打开详情均独立复核，漏通知仍可收敛。旧会话及旧轮次的结果全部丢弃。
2. 桌面先认证，再 `POST /sync/scopes`，knownScopeKeys 包含已缓存和有待传命令的范围。只有有效响应的 revokedScopeKeys 明列该范围，或同步拉取、回执给出 **HTTP 403 + MEMBERSHIP_REVOKED + 匹配的 scopeKey** 才清理对应账号与范围。直连业务写被拒只停止该范围操作并立即对账。对账缺项、普通 403、404、401、超时和 5xx 均不能触发删除。权限未核实时暂停补传。离线桌面仅可使用此前仍获准的最近快照并标明时间。
3. 明确撤权后关闭详情和返回栈、移除目录项，清理该范围的副本、附件缓存、草稿及 outbox 正文，阻止旧请求回写。按 BR12 脱离任务与阶段，个人时段保留起止及本人备注，清除共享标题、来源及资料摘录。本人估时、计时的净化由各模块确认，不向其他成员移交。其他范围及合法成果保留。授权重新建立后只拉取新投影。
4. 仅对仍获授权的命令先查 `GET /sync/operations/{operationId}`，未知终态 404 OPERATION_NOT_FOUND 时按原 ID 与原正文重试，再 `POST /sync/push`。合法批次 HTTP 200 的 `REJECTED / MEMBERSHIP_REVOKED` 带 scopeKey，停止该范围提交并重新对账，**不把项级码当 HTTP 403**。回执或拉取的明确 403 才按第 2 步处理。
5. 用 `GET /sync/pull?scopeKey=…&revision=…` 拉取同一范围和字符串 revision。分页保持账号、范围、版本、limit 和原游标，complete=true 且 nextCursor=null 后事务合并并推进进度。409 SNAPSHOT_CHANGED 丢弃暂存页并重新对账，第二页命中明确撤权则丢弃暂存页和游标，不推进 revision，按第 3 步清理。当前授权返回 PRIVATE 即替换旧课程投影，课程范围须另有明确撤权证据才能删除其副本。项目仍可读时保留项目。

## 3. UC12 只读视图与字段差异

依据[移动端导航和线框 §2.2、§4](../docs/03-design/system-design/04-ui-ux-design.md)。Android 仅登录且在线时直接 GET，不读桌面 outbox，不建业务库，不以本地缓存继续访问。首轮接口返回完整授权 DTO，客户端按下表选择展示字段。

| 来源 | 当前可直接使用的字段 | 未冻结或依赖 |
| --- | --- | --- |
| `GET /workspaces` | kind、status、q、cursor、limit。items 为 Workspace，卡片用 id、kind、name、visibility、status，若显示 courseRelation 则与详情同投影。nextCursor 为 null 表示末页。 | 汇总仅基于当前账号完整可见结果，不能把当前分页长度当总量。 |
| `GET /workspaces/{workspaceId}` | 上述字段和 ownerUserId、description（可空）、courseRelation、allowedActions、version、createdAt、updatedAt、archivedAt（可空）。 | 归档只读。角色和成员列表由协作接口管理，不能从界面按钮推断授权。 |
| `GET /tasks?workspaceId=…`、`GET /tasks/{taskId}` | items / nextCursor 分页。Task 含 id、workspaceId（可空）、title、description、status、priority、deadlineDate、deadlineAt、version、createdAt、updatedAt。日期与带偏移的精确时刻至多一个非空，均空表示无截止。 | Task 未定义 visibility、allowedActions、指派人。只按已获准工作区上下文展示共享标识，缺失时不猜测。独立字段与指派人显示名待产品确认。 |
| 未来共同事件与本人时段 | 首轮没有日程 DTO。旧稿预留 `GET /events`、`GET /work-sessions`、`GET /tasks/{taskId}/my-state`。 | 建议摘要 id、kind、title、startsAt、endsAt、visibility 及适用的 workspaceId。公共事件按项目授权，个人时段仅本人。脱链后不回填共享标题。 |

**数据分区。** `workspace:{小写 UUID}` 在首轮仅有 WORKSPACE 和直属 TASK，私人课程、私人项目各自独立。共享项目可共享任务、进度以及将来的共同事件、确认公开的资料。本人 `me` 首轮只返回无工作区的本人任务。后续私人时段、本人剩余估时（remainingMinutes）、专注与计时明细只允许按当前身份读取。只在本人视图合成，不进共享快照、成员列表、冲突体、导出或可推知他人安排的统计。OWNER 同样无权查看他人私有执行信息。事件、资料及个人执行类型均未加入冻结 SnapshotPage。

**Android 状态处理。** 当前只能依据四个冻结 GET，均没有提供范围级撤权凭据。没有证据表明 Android 已接入鉴权对账，不能根据这些 GET 删除范围草稿。样例里的 `/sync/*` 仅由桌面发起。后续需 UC01 / UC14 提供绑定当前账号和范围的权威结果，再按与桌面相同的条件核对 code、scopeKey、requestId 或 revokedScopeKeys。无此能力前只收起、隔离与重读。

| 触发条件 | Android 行为 |
| --- | --- |
| 登录、重连、转前台、刷新、打开详情或失效提示 | 独立核实权限。列表刷新先丢旧分页，再按同一筛选读取授权首页。详情必须按 ID 重读。只有成功的首个完整空结果才展示空态。 |
| ACCESSIBLE → PRIVATE | 即使 Workspace.version、updatedAt 都相同，每次成功读取都以当前授权投影替换旧值。移除课程跳转和旧课程详情，保留仍可读的项目。 |
| 从列表点开详情时 404 或普通 403 | 收起正文，移除对应返回栈页面，取消在途请求，递增请求轮次使迟到结果失效。丢弃旧 cursor，以同筛选重拉首页。不得广播撤权或删除草稿。 |
| 断网、超时、服务不可达、5xx 或 401 | 收起业务，暂停操作。断网没有 HTTP 交换，重连收到 401 则需重新认证。仅在同账号重新获准访问同一范围后，才可恢复隔离中的临时输入。 |
| 换号、退出、权限变化 | 隔离旧会话及旧轮次，不让旧结果回填。只有明确命中账号和范围的权威撤权才删除相应草稿。不得从旧业务缓存恢复页面。 |

任务快速录入、改状态、改期与番茄钟不在本次读契约内。

## 4. ADR-011 决策与后续验证

产品、测试与前端对 [5b2610a](https://github.com/CAPTCHA-Ma/KaiXu/commit/5b2610ae0e84038b7263d54edf904e0070d60875) 的意见已纳入本次修订。以下为阶段 B 设计结论，正式非作者审核另由 PR 留痕。

| 决策 | 已确认的处理 | 后续事项 |
| --- | --- | --- |
| D1 失权 | 详情保留 404。范围清理只认对账命中或同步拉取、回执 403 MEMBERSHIP_REVOKED 且范围相符。push HTTP 200 内的单项拒绝只暂停并立即对账。 | Android 的范围级鉴权信号尚未接入，见第 3 节。 |
| D2 课程关联 | 普通编辑省略或 KEEP，显式 CLEAR / SET 仅限 OWNER。交接后保留原关联，无课程权限者只见 PRIVATE。 | 依 #45 在独立 PR 复验两种写入及拒绝时的关联与版本。交接另验。 |
| D3 读取字段 | 保留冻结 Task 及 WORKSPACE、TASK 两类快照。Android 仅在当前获准的上下文中展示共享标记。 | 未接入的日程、资料、私人执行数据与后续字段设计另行评审。 |
| D4 新增协作 | 完整预览与 revision 校验、首次 201 和重放 200 区分令牌、接受请求只在正文传 token、按 membershipId 区分重新加入、归档可收回权限、提示后重读。 | 默认 7 日，`1..30` 天仅为候选。服务端与桌面回环已验证当前公开清单。生产日志链路和通知传输待实际验证。 |

[#11 的 ADR 原文](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7646944631)与 [type:change #45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45)记录了确认结论。[PR #44](https://github.com/CAPTCHA-Ma/KaiXu/pull/44) 仅交付契约、合成样例与验证材料，#11 和 #45 继续开启。
