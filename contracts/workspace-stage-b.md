# #11 阶段 B 协作授权和 Android 在线读取提案

**评阅稿，未批准，未交付新接口。** [#11 分期决定](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7642285194)由 CNnx686 负责，正式 Milestone 按项目负责人决定暂缓。此批仅 Refs #11。以 [#41 的 7a50b674](https://github.com/CAPTCHA-Ma/KaiXu/tree/7a50b6741c8b48a73d8facbb2fdf0e5ad7fb83bd) 评审，保留 [#40 冻结的 v0.1](openapi-first-integration.yaml) 和[首轮接口文档](kaixu-first-integration-api-doc.md)。

[OpenAPI 3.1 增量](openapi-stage-b.yaml)列出 8 个拟新增的 UC14 操作，另将原有 4 个 GET 标为 UC12，方便客户端独立查看。导入时保持两个 YAML 同目录。合并规格时仅追加 UC14 路径及其依赖组件，冻结的 20 个操作保持原样。[逐项自动化计划](../docs/04-testing/workspace-sync-stage-b-plan.md)区分现有夹具证据与待执行验收。

### 前端样例入口

三个 JSON 都是按提案构造的合成数据，按 `exchanges` 顺序取 `request` 和 `response`，`case` 是测试步骤。每个文件独立初始化，凭据只留占位。样例中无响应体的 204 省略 `json`，断网没有 HTTP 状态码。已有实测交换另见[阶段 A 索引](examples/workspace-sync/README.md)。

| 文件 | 页面或契约断言 |
| --- | --- |
| [确认共享、邀请、接受、撤销、移除及退出](examples/stage-b/collaboration.json) | 接受前 404，拒绝自选角色，重放不重复授权，撤权后旧邀请不能恢复访问。末步为本人退出的独立分支。 |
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
| OWNER `POST P:confirm-sharing`，传 `{baseVersion, revision}` | 200 Workspace，PERSONAL → SHARED，建立唯一 ACTIVE OWNER，记录确认范围，尚无其他访问者 | 必须先同步完成并展示全项目可公开项。取消不发送。版本冲突 409 VERSION_CONFLICT，预览范围改变 409 SNAPSHOT_CHANGED，重读重确认。 |
| OWNER `POST P/invitations`，传 `{}` 或 `{"expiresInDays":7}` | 201，首次返回 invitationId、token、expiresAt，单次邀请固定为 MEMBER | 服务端只存令牌摘要。原键重放只返回原 ID 与到期时间。令牌遗失时撤销再签发。 |
| OWNER `GET P/invitations`，可选 cursor、limit | 200，items 仅含待接受邀请的 invitationId、expiresAt，另有 nextCursor | 不含令牌、摘要或已处理邀请。 |
| OWNER `DELETE P/invitations/{invitationId}`，无体 | 204，撤销未用邀请 | 已接受返回 409 INVITATION_USED，撤销邀请不撤销成员资格。 |
| 登录用户 `POST /invitations/{token}:accept`，无体 | 明示角色并确认后 200 Workspace，按接受者权限重新投影。有效邀请至多建立一个 MEMBER | 无效 404 NOT_FOUND。过期、已撤、已用分别 409 INVITATION_EXPIRED、INVITATION_REVOKED、INVITATION_USED。原接受者仍持有**同一次**资格才可重复成功。 |
| OWNER / MEMBER `GET P/members`，可选 cursor、limit | 200，items 含 membershipId、userId、displayName、role、status=ACTIVE、joinedAt，另有 nextCursor | 仅列活跃资格，每次翻页复核。成员变更提示到达后废弃旧页。 |
| OWNER `DELETE P/members/{userId}?membershipId=…`，无体 | 204，目标 MEMBER 变 REMOVED，立即撤销后续访问，保留项目历史 | 禁止移除 OWNER。项目与用户、该次资格须一致，重新加入后的旧请求返回 409 MEMBERSHIP_CHANGED。 |
| MEMBER `POST P:leave?membershipId=…`，无体 | 204，本人变 LEFT，关闭受限界面并立即对账 | OWNER 须先交接。不能代表其他成员退出，资格已换时同上。 |

**共同规则。** 拟新增写操作都要求 UUID `Idempotency-Key`，不进桌面离线队列。绑定账号、动作、路径目标、查询与正文摘要。相同键不同输入返回 409 OPERATION_ID_REUSED。当前权限优先于重放。相同撤销或移除原键仅确认原动作，重试本人退出后已失权则返回带该范围的 403 MEMBERSHIP_REVOKED，不能作用于新资格。有效邀请遇到已有活跃成员时不重复建行或改角色，拟返回当前项目并消耗该邀请。旧邀请即使用户后来用新邀请加入也不能重新生效。接受和撤销并发时只允许先提交的一方改变邀请状态。

错误体为 `application/problem+json`，沿用 type、title、status、code、detail、instance、requestId，`X-Request-Id` 与 requestId 一致。输入无效 400 VALIDATION_FAILED，认证失败 401 UNAUTHENTICATED，角色不足 403 FORBIDDEN，未知或从未授权的对象 404 NOT_FOUND，状态不符 409 INVALID_STATE，限流 429 按 Retry-After 等待，依赖不可用 503 SERVICE_UNAVAILABLE。接受路径中的 token 不得进入访问日志、错误实例、追踪或重放记录，须在入口脱敏。过期判断依据服务端时间。

**事务与可见性。** 共享确认只包括获准公开的任务和来源、共同事件及项目资料。私人课程、个人执行记录和凭据不进入共享内容。完整预览依赖各模块提供清单并纳入同一 revision，不能只从首轮快照推断内容齐全。若无法确认完整性则暂停确认。成员变更与共享写入串行校验，原子更新资格、相关范围 revision、审计及必要的本人脱链结果。成员变化即使不改项目业务 version 也必须使旧快照失效。撤权先提交则拒绝后续写，不改变原业务版本。反序则保留已提交历史，禁止失权后回放正文。

## 2. 冻结的权限和读取边界

| 对象或状态 | 已冻结或在 #41 已核对 | 客户端约束 |
| --- | --- | --- |
| ACTIVE 工作区 | OWNER 的 allowedActions 为 ARCHIVE、CREATE_TASK、UPDATE。共享 MEMBER 为 CREATE_TASK、UPDATE。 | 动作仅供显示。协作管理另按角色判定，不向冻结枚举擅加值。 |
| ARCHIVED 工作区 | 默认 `GET /workspaces` 只列 ACTIVE。显式 `status=ARCHIVED` 和按 ID 仍可读。OWNER 仅 RESTORE，MEMBER 为空。 | 桌面 OWNER 对 P 发送 `POST :archive` 或 `:restore`，携带 Idempotency-Key 和 baseVersion。保持 id、createdAt、历史关联。恢复清空 archivedAt，不重建已取消时段。 |
| 归档写入 | MEMBER 归档或恢复返回 403 FORBIDDEN。按当前版本改归档项目、在其下建任务为 409 WORKSPACE_ARCHIVED。旧版本冲突 409 VERSION_CONFLICT 含 currentVersion。 | Android 不提供管理入口。拟禁止归档中签发及接受邀请，保留撤邀、移除和本人退出，待产品决定。 |
| 课程关系 | NONE 仅 state，隐藏行。ACCESSIBLE 仅 state、courseId、name、status。PRIVATE 严格为 `{"state":"PRIVATE","label":"私人课程"}`。 | 列表、详情、快照、写回与重放一致。PRIVATE 无课程 ID、真名、状态、描述、链接或跳转，项目自身 id、状态及 ownerUserId 按 Workspace 保留。加载失败不可转为 NONE。 |
| 关联写入 | `PATCH P` 传 baseVersion、变更字段及可选 courseRelation。省略或 `{"action":"KEEP"}` 均保留原关系，包括已归档的课程。CLEAR 显式解除，SET 必须带 courseId 且目标是操作者可读的 ACTIVE 课程。 | 普通说明编辑发 KEEP。description 省略保留，null 清空。Room 的 PRIVATE 设 course_relation_state=PRIVATE、linked_course_id=null。先降级依赖项目再清受限课程，同事务满足外键。 |
| 命名 | 同一 owner_user_id、kind、name 唯一，去首尾空白、区分大小写，含归档名称。冲突 409 WORKSPACE_NAME_CONFLICT。 | 不同所有者同名合法。按 ID 落库、导航和同步，不能以名称去重。 |

### 授权变化、通知和对账

1. 拟用 UC14 的**失效提示**触发重读。提示仅定位 workspaceId 与变化类型（资格或投影），客户端绑定当前 spaceId、accountId、generation 和请求轮次，不传项目标题或正文。无可依赖的推送接口。重连、登录、前台恢复、刷新和打开详情均独立复核，漏通知仍可收敛。旧会话及旧轮次的结果全部丢弃。
2. 桌面先认证，再 `POST /sync/scopes`，knownScopeKeys 包含已缓存和有待传命令的范围。只有有效响应的 revokedScopeKeys 明列该范围，或 **HTTP 403 + MEMBERSHIP_REVOKED + 匹配的 scopeKey** 才清理它。对账缺项、普通 403、404、401、超时和 5xx 均不能触发删除。权限未核实时暂停补传。离线桌面仅可使用此前仍获准的最近快照并标明时间。
3. 明确撤权后关闭详情和返回栈、移除目录项，清理该范围的副本、附件缓存、草稿及 outbox 正文，阻止旧请求回写。按 BR12 脱离任务与阶段，个人时段保留起止及本人备注，清除共享标题、来源及资料摘录。本人估时、计时的净化由各模块确认，不向其他成员移交。其他范围及合法成果保留。授权重新建立后只拉取新投影。
4. 仅对仍获授权的命令先查 `GET /sync/operations/{operationId}`，未知终态 404 OPERATION_NOT_FOUND 时按原 ID 与原正文重试，再 `POST /sync/push`。合法批次 HTTP 200 的 `REJECTED / MEMBERSHIP_REVOKED` 带 scopeKey，停止该范围提交并重新对账，**不把项级码当 HTTP 403**。回执或拉取的明确 403 才按第 2 步处理。
5. 用 `GET /sync/pull?scopeKey=…&revision=…` 拉取同一范围和字符串 revision。分页保持账号、范围、版本、limit 和原游标，complete=true 且 nextCursor=null 后事务合并并推进进度。409 SNAPSHOT_CHANGED 丢弃暂存页并重新对账，失权时禁止保留旧页。课程权限单独变化只刷新项目关系，项目仍可用时不得按项目失权清理。

## 3. UC12 只读视图与字段差异

依据[移动端导航和线框 §2.2、§4](../docs/03-design/system-design/04-ui-ux-design.md)。Android 仅登录且在线时直接 GET，不读桌面 outbox，不建业务库，不以本地缓存继续访问。首轮接口返回完整授权 DTO，客户端按下表选择展示字段。

| 来源 | 当前可直接使用的字段 | 未冻结或依赖 |
| --- | --- | --- |
| `GET /workspaces` | kind、status、q、cursor、limit。items 为 Workspace，卡片用 id、kind、name、visibility、status，若显示 courseRelation 则与详情同投影。nextCursor 为 null 表示末页。 | 汇总仅基于当前账号完整可见结果，不能把当前分页长度当总量。 |
| `GET /workspaces/{workspaceId}` | 上述字段和 ownerUserId、description（可空）、courseRelation、allowedActions、version、createdAt、updatedAt、archivedAt（可空）。 | 归档只读。角色和成员列表由协作接口管理，不能从界面按钮推断授权。 |
| `GET /tasks?workspaceId=…`、`GET /tasks/{taskId}` | items / nextCursor 分页。Task 含 id、workspaceId（可空）、title、description、status、priority、deadlineDate、deadlineAt、version、createdAt、updatedAt。日期与带偏移的精确时刻至多一个非空，均空表示无截止。 | Task 未定义 visibility、allowedActions、指派人。只按已获准工作区上下文展示共享标识，缺失时不猜测。独立字段与指派人显示名待产品确认。 |
| 未来共同事件与本人时段 | 首轮没有日程 DTO。旧稿预留 `GET /events`、`GET /work-sessions`、`GET /tasks/{taskId}/my-state`。 | 建议摘要 id、kind、title、startsAt、endsAt、visibility 及适用的 workspaceId。公共事件按项目授权，个人时段仅本人。脱链后不回填共享标题。 |

**数据分区。** `workspace:{小写 UUID}` 在首轮仅有 WORKSPACE 和直属 TASK，私人课程、私人项目各自独立。共享项目可共享任务、进度以及将来的共同事件、确认公开的资料。本人 `me` 首轮只返回无工作区的本人任务。后续私人时段、本人剩余估时（remainingMinutes）、专注与计时明细只允许按当前身份读取。只在本人视图合成，不进共享快照、成员列表、冲突体、导出或可推知他人安排的统计。OWNER 同样无权查看他人私有执行信息。事件、资料及个人执行类型均未加入冻结 SnapshotPage。

**Android 状态处理。** 登录、前台恢复、重连或刷新时进入加载态，丢弃旧分页与过期响应，先取当前授权列表，再按同一 ID 和当前筛选状态重读可见详情。打开详情也必须重新请求。仅成功的首个完整空结果显示空态。断网、超时、服务不可达和 5xx 收起全部业务并暂停操作，401 转重新认证。普通 403 或 404 立即收起目标详情、重读列表，不广播撤权。明确撤权核对 Problem 的 code、scopeKey、requestId，丢弃对应在途结果。恢复后仅展示新响应。Android 不调用桌面同步命令。任务快速录入、改状态、改期与番茄钟不在本次读契约内。

## 4. 请产品协调的决定

| 问题 | 本稿处理与影响 |
| --- | --- |
| D1 是否保留普通详情 404，批内拒绝只触发对账？ | 建议保留。旧设计曾统一写 403，冻结 GET 未声明该响应。统一改码或让项级结果直接触发删除会改变客户端清理条件。 |
| D2 谁有权 CLEAR / SET，交接后如何处理原课程？ | #41 的 UPDATE 允许共享 MEMBER 显式 CLEAR 或 SET 自己的可用课程。建议普通编辑始终 KEEP。若限定 OWNER 或调整交接时关系保留策略，须评估已有写入和同步语义。当前课程只有所有者，动态失权仅模拟。 |
| D3 是否新增 Task 或快照实体？ | 本次保留原 Task 和两类快照。增加 visibility、allowedActions、指派人以及事件、资料、个人执行记录会影响严格 schema、同步范围、映射及版本兼容，需单独评审。 |
| D4 能否接受拟新增的 UC14 请求约束？ | 请确认完整预览与 revision、固定七日邀请、路径令牌脱敏、签发重放省略 token、按 membershipId 区分重新加入、归档后仍允许收回权限，以及通知传输与重读时机。若入口无法保证令牌脱敏，评估改为请求体传递。 |

D1–D3 若涉及已批准基线调整，由产品先建 `type:change` 并取得组内确认，关联文档、测试与追溯再实施。D4 是新增设计提案，关键决策确定后在 #11 关联 ADR。本 PR 不修改冻结接口，不替代非作者批准，也不关闭 #11。
