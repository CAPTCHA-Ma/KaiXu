# #11 阶段 B 自动化契约测试计划

**阶段 B 服务端与桌面联调已有[实测记录](workspace-collaboration-api.md)，各条中的夹具与依赖描述为 #44 制订计划时的基线。** 本文与[增量 OpenAPI](../../contracts/openapi-stage-b.yaml)、[权限与读取契约](../../contracts/workspace-stage-b.md)配套。按[原始矩阵 §7](../03-design/workspace-account-integration.md)、[分期决定](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7642285194)、[ADR-011](../adr/ADR-011-workspace-stage-b-collaboration.md) 和 [#45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45) 验收。共用前缀 `/api/v1`，P 代表 `/workspaces/{workspaceId}`，S 代表 `workspace:{小写项目 UUID}`。夹具仅说明现有证据边界，Then 包含仍需实现和验证的目标。

| 合成账号 | 角色与隔离 |
| --- | --- |
| A · a@example.test | 默认所有者，拥有私人课程 K 和关联项目 P |
| B · b@example.test | 默认项目 MEMBER，无 A 的课程权限。W11-14 改为第二位所有者，W11-18 从未授权 |
| C · viewer@example.test | W11-14 共同成员，其他场景需要时作为非成员对照 |

各条独立建库及会话。每条写入用唯一 UUID，只有同一请求的重放保留原键。端到端组使用受控测试环境、真实登录与服务，桌面用账号库和真实 outbox，手机用独立会话。共享项目须先同步并确认公开范围，OWNER 签发邀请，受邀人明确接受。数据库直接布置成员、Mock 网络、替代 ViewModel 和手写 JSON 均只计夹具证据。

### W11-08 私人课程与普通编辑

- **Given** A 拥有 K 和 P，B 已接受 P 的邀请，能 UPDATE，不能读取 K。
- **When** B 调用 `GET /workspaces`、`GET P`、`GET /sync/pull` 读取 S。只改说明，对 `PATCH P` 和 `POST /sync/push` 的 WORKSPACE_UPDATE 各测省略 courseRelation 与显式 KEEP，另测 K 已归档。A 重读。
- **Then** 各投影 200，B 的 courseRelation 恰为 `{"state":"PRIVATE","label":"私人课程"}`，整个响应无 K 的 UUID、真名、状态或跳转。直连 200，批内 APPLIED，说明更新，A 仍见 ACCESSIBLE 与原 courseId。B 直接读 K 得 404 NOT_FOUND。Room 中 PRIVATE 与空外键同时成立，普通编辑不能产生 CLEAR 或 SET。
- **夹具** [阶段 A 08/09](../../contracts/examples/workspace-sync/w11-08-09-course-privacy.json)覆盖 B 详情、改名、KEEP、A 重读。补测 S 首页也只含 PRIVATE。未覆盖交接。
- **自动化** pytest 比对序列化字段集合与课程标记，Kotlin mapper、Room 外键检查及桌面编辑回归，再以 A/B 双会话复读。
- **依赖与未验** UC14 真实邀请、交接，Room v7、账号同步与编辑 UI。交接 API 不在本批八个操作内。另验 A 交接给 B 后原关联仍在。无课程权限的新 OWNER B 和成员 C 均只见上述 PRIVATE 两个字段，无 K 的 ID 或真名。A 若仍有项目权限则仍见原 ID。

### W11-09 关联写权限与目标课程不可用

- **Given** ACTIVE 共享项目 P 关联 A 的私人课程 K。A 是 OWNER，B 是 ACTIVE MEMBER。两人各有另一门自己可读的 ACTIVE 课程。另备 A 可读的已归档课程、已保存和未保存的两份草稿。
- **When** 每例重置初态，记录 P 的关联、version 和 S 的 revision。以正确 baseVersion 和独立新键分别调用 `PATCH P` 和 `POST /sync/push` 的 WORKSPACE_UPDATE。按下表测试后由 A 重读项目和范围，再由 B 修改说明并传 KEEP。
- **Then** 按 #45 核对下表。拒绝时原关联、业务 `version`、范围 `revision` 三者均不变。B 的 KEEP 仍可成功。B 仍有项目访问权，客户端不得把 FORBIDDEN 当作撤权或清理草稿、队列和副本。

| #45 目标用例 | 直连 HTTP 与 Problem | 批内 HTTP 200 的单项结果 | 额外断言 |
| --- | --- | --- | --- |
| B 显式 CLEAR | 403 FORBIDDEN，无 scopeKey | REJECTED / FORBIDDEN | A 仍见 K，B 只见 PRIVATE |
| B 显式 SET，分别指向 B 自己的活动课程和不可见的 K | 403 FORBIDDEN，无 scopeKey | REJECTED / FORBIDDEN | 禁止通过错误区分目标课程可见性 |
| A 显式 CLEAR 或 SET 到自己另一门活动课程 | 200 | APPLIED | 分别为 NONE 或新关联，version、revision 随实际变更推进 |
| A 显式 SET 到自己不可读的课程 | 404 NOT_FOUND | REJECTED / NOT_FOUND | 仅对有改绑权的角色检查目标 |
| A 显式 SET 到自己可读的已归档课程 | 400 VALIDATION_FAILED | REJECTED / VALIDATION_FAILED | errors 字段路径为 courseRelation.courseId，区别于项目归档 |

- **夹具** 冻结的 [#41（7a50b674）](https://github.com/CAPTCHA-Ma/KaiXu/tree/7a50b6741c8b48a73d8facbb2fdf0e5ad7fb83bd) 允许 B 显式 CLEAR 或 SET 到自己的活动课程，B 对不可见 K 的 SET 会进入目标校验，得到 NOT_FOUND。阶段 A 样例及临时补测只记录该旧行为、归档目标拒绝与 KEEP。#45 由独立 PR 实施并复验，不能以旧测试通过判定新权限生效。
- **自动化** pytest 参数化角色、动作、目标与传输方式，逐项比对写前写后读数。桌面仅 OWNER 有解除或改绑入口。① 保存前已知不可用则本地拒绝，保留草稿，业务和队列均不写。② 离线已保存后服务拒绝，保留有权内容，显示失败与修正入口，修正另用新 operationId。③ 明确课程失权后事务内先将相关项目降级 PRIVATE 并置空外键，再清受限课程，核对外键和项目仍在。
- **依赖与未验** #45 的独立实现、Room、队列、编辑器、权限变更来源及 UC14 交接。用投影替身模拟仅课程失权。授权重读得到 PRIVATE 时立即降级项目投影，只有课程自身范围明确撤权才清理其副本。SET 的 404 或 403 FORBIDDEN 均不够。

### W11-10 成员撤权、通知与重连

- **Given** A 为 OWNER，B 有 S 的快照、已确认操作 O、草稿、附件、本人时段和离线编辑，记录 P 的 version 与 S 的 revision。C 从未加入。
- **When** 分两轮运行 OWNER `DELETE P/members/{userId}` 和 B `POST P:leave`，携带当前 membershipId，预期 204。模拟通知及时、遗漏、重复、晚于重连和拉取中途失权。B 用当前会话按下表核对。拒写由独立服务端用例验证，桌面一旦明确撤权必须停止上传。
- **Then** 提交撤权即拒绝后续访问。A 仍见历史，成员列表不含 B，S 的 revision 变化。拒写后 A 的项目内容、版本和撤权后 revision 不再改变。B 关闭受限页面、移除目录、草稿、附件缓存、暂存页和 outbox 正文，清理不波及其他项目。个人时段解除任务与阶段关系，保留起止和本人备注，不含共享标题、来源或资料摘录。
- **夹具** [阶段 A 10/17](../../contracts/examples/workspace-sync/w11-10-17-revocation.json)直接将资格标成 REMOVED，验证下列同步响应和拒写后的原版本。另以三账号补测前后 revision、列表、普通详情、直连写、跨页失权及回执。没有调用实际 UC14 移除或退出接口。
- **自动化** pytest 校验同步、读写、回执以及成员变化和写入的两种提交顺序。桌面重启并记录认证→对账→局部清理→有权操作恢复的调用顺序。移动端断言旧轮次结果不回填，重复通知处理幂等。
- **依赖与未验** UC14 两条真实撤权路径、通知与重新加入，UC20 桌面队列，资料模块元数据和附件下载逐次授权，日程 UC17.3 / BR12 脱链与计时净化，Android 和真实双端证据。

**W11-10 权限矩阵。** 使用当前会话、正确业务版本、有效请求与独立新键。B 代表曾获权现已移除者，C 从未获权，O 为 B 在撤权前已成功的操作。S 必须同时匹配账号和目标工作区。下表中 403 撤权均指 MEMBERSHIP_REVOKED，普通 404 均指 NOT_FOUND。列表、详情与同步撤权已通过真实 API 补测。

| 请求 | B 的响应 | C 的响应 |
| --- | --- | --- |
| `GET /workspaces`、未指定工作区的 `GET /tasks` | 200，过滤 P 及其任务，无 scopeKey | 同左 |
| `GET P`、`GET /tasks?workspaceId=…`、`GET /tasks/{taskId}` | 404，无 scopeKey | 同左 |
| `PATCH P`、`POST P:archive`、`POST P:restore`、`POST /tasks` 在 P 下创建 | 403 撤权，scopeKey=S。暂停操作并对账 | 404，无 scopeKey |
| `GET P/members`、`GET P/invitations` | 404，无 scopeKey | 同左 |
| `POST /sync/scopes` 带 knownScopeKeys=[S] | 200，scopes 不含 S，revokedScopeKeys 含 S | 200，两处均无 S |
| `GET /sync/pull` 拉 S | 403 撤权，scopeKey=S，无 items | 404，无 scopeKey |
| `GET /sync/operations/{operationId}` 查 O | 403 撤权，scopeKey=S，无原回执正文 | 404 OPERATION_NOT_FOUND，无 scopeKey |
| `POST /sync/push` 的合法 WORKSPACE_UPDATE | 200，项 REJECTED / MEMBERSHIP_REVOKED，含 operationId 和 scopeKey=S | 200，项 REJECTED / NOT_FOUND，无 scopeKey |

仍为活跃 MEMBER 时读取成员列表可得 200，读取邀请列表、归档或恢复则为 403 FORBIDDEN，无 scopeKey。成员与邀请列表已接入。附件元数据与下载须由资料模块独立复核，当前没有冻结的下载端点。

1. 失效提示只触发重读。仅鉴权成功的 revokedScopeKeys 明列 S 或同步拉取、回执的 403 撤权且 scopeKey=S 才按当前账号清理。核对 Problem.requestId 与 X-Request-Id 一致。其他账号、其他范围、旧 generation 与迟到回调均不能触发清理。
2. 直连业务写拒绝或 push 的 HTTP 200 项级撤权只暂停该范围并立即重新对账，不能据此直接删除草稿。401 UNAUTHENTICATED、超时、断网、503 SERVICE_UNAVAILABLE、普通 403/404 或目录缺项均不得清空范围。恢复认证后先对账，再按原 operationId 查回执或重试。
3. [跨页撤权分支](../../contracts/examples/stage-b/access-change.json)要求 S 含至少一项直属任务。以 limit=1 拉首页得 200、complete=false 和 nextCursor，仅暂存。两页之间撤权，携相同账号、S、revision、limit 与原 cursor 拉第二页，命中 403 撤权且 scopeKey=S。丢弃首屏暂存和游标，禁止合并或推进 revision，清理该范围。仍有权限但版本变化为 409 SNAPSHOT_CHANGED，丢弃暂存后重新对账从首页拉，不做失权清理。

### W11-12 Android 在线读取与恢复

- **Given** B 在桌面、Android 各持独立会话，项目 v2 已确认，桌面离线保存 v3，尚未上传。
- **When** 手机读取 `GET /workspaces` 与 `GET P`。桌面对账并推送，手机分别经历断网、超时、服务不可达、503 SERVICE_UNAVAILABLE、401 UNAUTHENTICATED、恢复在线或重新登录。检查旧响应迟到及详情打开前撤权。
- **Then** 首次 200 仅有 v2。断网没有 HTTP 响应，业务收起且操作暂停，认证失败须重新认证。恢复后重新取当前账号列表和详情，只有服务端 APPLIED 后才显示同 ID 的 v3。首个完整空列表 200 才显示空态。从列表点开时若详情 404 NOT_FOUND，收起旧正文，移除相应返回栈，废弃在途结果和旧游标，用同一筛选重拉首页。仅在同一账号重新获准读取该范围后才恢复临时输入，失权或换号后阻止旧结果回填。
- **夹具** 临时 ASGI 双会话仅证实相同账号读到服务端 v2 与提交后的 v3。[时序样例](../../contracts/examples/stage-b/confirmed-read.json)分为无 HTTP 请求与响应的 OFFLINE 事件、重连后发起 GET 并收到 401 两步。[授权变化样例](../../contracts/examples/stage-b/access-change.json)中项目 version 和 updatedAt 相同，前端仍须用新 PRIVATE 投影替换旧课程跳转与详情，保留可读项目。未执行 Android。
- **自动化** API 双会话集成，Kotlin 网络替身与状态机覆盖成功、失败、恢复和迟到结果。真实 Windows 队列配 Android 仪器测试，逐步比对屏幕、ID 和版本。
- **依赖与未验** UC01 登录、桌面离线重启及 UC20 补传，UC12 真机前后台、网络切换、退出重登、重读与无业务缓存检查。Android 现有四个 GET 不能证明范围撤权，禁止据此删除草稿。待 UC01 / UC14 提供权威信号后补测命中账号和范围才删除。

### W11-13 归档与恢复

- **Given** A 为 OWNER，B 为 MEMBER。P 有课程关联、历史任务和已取消的私人时段，保存 id、createdAt 和原关系。
- **When** 桌面分别以两种角色发送 `POST P:archive` 和 `POST P:restore`。在归档期间取默认目录、`GET /workspaces?status=ARCHIVED` 及详情，按当前版本编辑或 `POST /tasks`。Android 在线刷新。
- **Then** A 归档和恢复为 200，B 均为 403 FORBIDDEN。归档从默认目录隐藏，显式筛选只读，A 的 allowedActions 仅 RESTORE，B 为空。编辑及创建任务为 409 WORKSPACE_ARCHIVED。恢复后 ACTIVE、archivedAt=null，保留原 ID、创建时间及关系。Android 不提供恢复，已取消时段不得重新生成。
- **夹具** 阶段 A 覆盖归档、恢复和 B 归档被拒。临时补测项目双角色、目录、只读、B 恢复被拒及 A 恢复后三字段一致。无日程模块动作。
- **自动化** pytest 角色 × 状态 × 动作，Room 跨端快照合并，桌面只允许授权入口，Android 只读视图与时段数量回归。
- **依赖与未验** 实际共享、桌面归档/恢复、Android 在线刷新、日程模块已取消记录和恢复前后对照。

### W11-14 三账号同名共享项目

- **Given** A、B 各拥有同名项目 P1、P2，ID 不同。C 分别接受两份邀请，成为两者的 MEMBER。
- **When** C 调用 `GET /workspaces?q=同名项目`、`POST /sync/scopes`、分别 `GET /sync/pull`，合并后从两个条目导航。A 归档前后以 `POST /workspaces` 创建同名项目或用 PATCH 改名。
- **Then** C 的目录 200 含两组正确的 ownerUserId 和 id，各自范围、详情及返回栈按 ID 隔离。A 同类型重名含归档为 409 WORKSPACE_NAME_CONFLICT，跨所有者或不同类型合法。
- **夹具** [阶段 A 14](../../contracts/examples/workspace-sync/w11-14-name-namespace.json)以 viewer 为 C，实测两个快照、搜索、同名创建与改名。资格由夹具授予。
- **自动化** API 三会话集成，Room v6→v7 迁移核对唯一索引 (owner_user_id, kind, name) 与两行持久化，重启后桌面和手机分别按 ID 导航。
- **依赖与未验** 真实 UC14 双邀请、账号分库、Room 迁移、客户端双 ID 展示与导航。

### W11-16 公共事项与本人执行数据（未验证）

- **Given** P 由 A、B 共享，含公共任务 T、共同事件与获准资料。两人各有带不同标记的本人时段、剩余估时和专注明细。C 无权。
- **When** A/B 分别查 `GET /tasks?workspaceId=…`、`GET /tasks/{taskId}`、S 与 me 的快照，并查看桌面概览、手机摘要。拟接入各自的 `GET /work-sessions` 与 `GET /tasks/{taskId}/my-state`。
- **Then** 200 的公共投影只含获准事项，不返回任何成员的私人时段、估时、专注或衍生统计。个人视图只组合本人记录，OWNER 同样受限。仅改 B 的个人数据，A 的结果保持不变。C 指定工作区查询或读 T 得 404 NOT_FOUND。明确撤权 403 的适用入口按 10 执行。
- **夹具** 临时补测 B 创建、A 快照读取同一直属 TASK。冻结 Task 无私人执行字段，不能凭空表或无字段判定多账号隔离已经验收。
- **自动化** pytest 比较共享 DTO 白名单与个人投影，检查 A/B 互换及仅 B 变化时的输出。桌面、Android 端到端分别核对私有标记、时段数、估时值和展示。
- **依赖与未验** UC14 授权，事件、资料、来源、本人工作时段、估时、专注计时与 me 扩展，真实双端聚合。依赖接口尚无冻结错误码。

### W11-18 私人工作区和 me 分区（仅工作区与任务夹具部分通过）

- **Given** A 有私人课程、私人项目，各含直属任务、事件及资料，另有无工作区任务、本人时段、估时及计时。B 从未获权。
- **When** 双方对账，A 分别拉取两个 workspace 范围与 me。B 查询目录、任务、A 的工作区详情及其快照，检查另一端重读。
- **Then** A 的两个范围各有对应 WORKSPACE 与直属 TASK，me 首轮只有无工作区的本人任务。未来事件和资料跟随所在范围，个人执行记录只进本人范围。B 自己的空目录为 200，指定私人工作区的详情与拉取为 404 NOT_FOUND，既无正文也无 scopeKey，revokedScopeKeys 为空。B 不能因“从未授权”收到 403 MEMBERSHIP_REVOKED。
- **夹具** [阶段 A 18](../../contracts/examples/workspace-sync/w11-18-private-scopes.json)已覆盖两个私人范围、直属任务、B 的拒绝与空列表。[双页样例](../../contracts/examples/workspace-sync/snapshot-pages.json)仅验证分页。不能证明未实现的个人执行类型。
- **自动化** 两账号 API 分页比对记录集合、工作区 ID 与 me 范围，数据库落库断言、桌面重启及 Android 独立会话复读。
- **依赖与未验** 事件、资料、工作时段、剩余估时与计时的服务端同步模型，UC20 客户端合并和 UC12 实际读取。按 D3 保持 SnapshotPage 仅有 WORKSPACE 和 TASK，扩展另行评审。

## UC14 新契约的共用前置测试

实测结果见[在线协作记录](workspace-collaboration-api.md)，使用 [授权样例](../../contracts/examples/stage-b/collaboration.json)作为输入参考。每例还检查失败时成员数量和业务版本不变，错误响应没有受限正文。

| 场景 | 操作与断言 |
| --- | --- |
| 确认范围 | A 取消则仍为 PERSONAL，完整预览后 revision 不一致返回 409 SNAPSHOT_CHANGED。仅 baseVersion 过期返回 409 VERSION_CONFLICT。重新确认得到 SHARED，B 接受前仍为 404。 |
| 邀请 | B 无管理权时为 403 FORBIDDEN。A 签发指定角色返回 400 VALIDATION_FAILED。首次 201 必含 token，原键同参重放 200 仅含 invitationId、expiresAt，token 键缺席，null 也不接受。服务端只存摘要，遗失撤销后换键重发。默认 7 日，`1..30` 天仅为候选范围。同键异参 409 OPERATION_ID_REUSED。 |
| 接受资格 | B 接受 200 后只有一条 ACTIVE MEMBER。重复接受不增加成员数。C 使用已用邀请 409 INVITATION_USED，过期 409 INVITATION_EXPIRED，撤邀后 409 INVITATION_REVOKED。 |
| 接受请求 | 仅 `POST /invitations:accept`，必填 JSON 对象只允许非空字符串 token（writeOnly）。缺请求体、缺字段、空串、错误类型、额外 role、userId 或其他字段均为 400 VALIDATION_FAILED。确认 URL、查询和请求头均不携带邀请令牌。 |
| 令牌保护 | 用合成标记检查成功、过期、已用、撤销、归档、校验失败和异常路径。客户端、入口、代理、应用日志、追踪、分析及重放记录均不得含原始令牌。接受响应及 Problem 全部字段（含 detail、errors）不得回显。接受失败的 instance 固定为 `/api/v1/invitations:accept`。 |
| 归档权限 | 对归档项目签发或接受有效邀请均为 409 WORKSPACE_ARCHIVED。已签邀请不得被本次失败消耗。有权者仍可撤邀、移除或本人退出，各为 204。 |
| 并发与重新加入 | 接受与撤邀同时执行只允许一方改变状态。移除或退出后用旧邀请不能恢复访问。新邀请加入获得新 membershipId，旧资格的延迟撤权不能移除新资格，预期 409 MEMBERSHIP_CHANGED。 |

## 执行证据

2026-12-12（纽约），按 ADR-011 修订后，在 #44 本地工作分支复验。两份契约和同步修订的早期 OpenAPI 草案均通过 openapi-spec-validator 0.7.2。离线校验脚本通过，含 9 个非法 JSON 正文负例。另在内存中复制样例交给 `WireContract._check_operation`，3 个正常对照通过，以下 15 个错误交换全部被拒绝。

- 接受请求 11 例，分别删除正文、删除幂等头，或替换正文为 null、空对象、裸字符串、空串 token、null token、数值 token、附加 role、附加 userId、附加其他字段。其中 9 种正文与脚本负例重叠。
- 首次签发 201 缺少 token 或返回空串，重放 200 带 token 键且值为 null 或占位字符串，共 4 例。

脚本和服务端 Ruff 检查通过。服务端专项 14 项、全套 37 项通过，仍有 1 条 Starlette TestClient 弃用提示。服务端按冻结行为测试，未执行 #45 新权限、真实 UC14、生产链路日志脱敏或双端验收。

2026-12-11（纽约），Windows、Python 3.13.5。在 #41 固定基线上复跑服务端 14 项专项通过，服务端完整套件 37 项通过，1 条 Starlette TestClient 弃用提示。另用一次性本地 ASGI / SQLite 检查复用 [grant_member、revoke_member 和 wire](../../services/api/tests/test_workspace_sync_contract.py)，首轮 32 次 HTTP 交换覆盖课程、双会话、归档与撤权。复阅时另跑三账号 32 次交换，核对 W11-10 表中既有列表、详情、业务写、对账、快照与回执，包含页间撤权。补测批内拒绝另用 4 次交换，确认 B 的结果含 S，C 的结果不含 scopeKey。临时检查没有加入常规套件，复验时按相应 Given / When / Then 重建。阶段 B 的静态检查通过只能证明契约和示例一致。

从仓库根目录执行以下命令。校验器解析两份文件的相对引用，比较四个 GET、检查 8 个新增 operationId 与原 20 个操作不冲突，校验 38 条合成 HTTP 交换的参数、头、请求及响应模型，另验一次无请求断网事件。自选角色负例要求请求未通过 schema 且 Problem 合法。八个场景只核对编号和必备段落，未自动执行真实业务。

```powershell
uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator contracts/openapi-first-integration.yaml
uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator contracts/openapi-stage-b.yaml
uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator docs/03-design/system-design/openapi.yaml
uv run --project services/api --locked python scripts/check_stage_b_contract.py
uv run --project services/api --locked ruff check --config services/api/pyproject.toml scripts/check_stage_b_contract.py
uv run --directory services/api --locked ruff check .
uv run --project services/api --locked pytest -q services/api/tests/test_workspace_sync_contract.py
uv run --project services/api --locked pytest -q services/api/tests
git diff --check
```

后续工作流接入点为上面的两条 OpenAPI 校验及 `scripts/check_stage_b_contract.py`。本批仅本机执行，未更改独立 #42 或任何 CI 配置。

真实验收每轮记录日期、端与构建 SHA、账号角色、初态、实际操作、响应状态及 requestId、前后 ID 和版本、预期与实测差异、脱敏证据链接和非作者结论。记录夹具来源，不保留密码、原始令牌或个人信息。缺少依赖或端上证据时保持待验，#11 继续开启。
