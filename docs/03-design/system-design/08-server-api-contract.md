# KaiXu 服务端接口联调设计

状态：待评审。首轮接口、请求体、响应体和样例见 [OpenAPI 3.1](../../../contracts/openapi-first-integration.yaml)。[全量端点目录](03-api-design.md)定义后续业务范围；首轮重叠端点的字段与语义以本方案为提案。已实现路由由 FastAPI 另行导出实际契约。

## 首轮接口

| 模块 | 方法和路径（均相对于 `/api/v1`） | 用途 |
| --- | --- | --- |
| 运维 | GET `/healthz`、`/readyz` | 进程存活和依赖就绪；就绪失败返回 503。 |
| 账号 | POST `/auth/register`、`/auth/login`、`/auth/refresh`、`/auth/logout`；GET `/me` | 注册、登录并绑定设备，刷新、退出、核对当前账号。 |
| 工作区 | GET/POST `/workspaces`；GET/PATCH `/workspaces/{workspaceId}`；POST `/workspaces/{workspaceId}:archive`、`/workspaces/{workspaceId}:restore` | 建立私人课程或项目、维护目录和课程关联。桌面账号空间通过同步提交同一组业务命令。 |
| 任务 | GET/POST `/tasks`；GET `/tasks/{taskId}` | Android 在线查询和快速录入；桌面离线创建后由同步上传。可创建未归属工作区的私人任务。 |
| 同步 | POST `/sync/scopes`、`/sync/push`；GET `/sync/operations/{operationId}`、`/sync/pull` | 对账授权范围、推送待同步命令、查询未知回执、分页拉取完整范围。 |

首轮关注账号与私人数据跨端。工作区和同步 DTO 从首版保留共享投影和撤权字段，项目共享动作随协作模块接入。

## 通用约定

- 会话身份决定账号、设备和操作者。注册和登录传安装时生成的 `deviceId`，同步沿用会话绑定。刷新令牌旋转，客户端对同一会话串行刷新并原子替换凭据；丢失刷新响应且旧令牌已失效时重新登录同一账号。本地队列保留。退出撤销当前会话，会话撤销后访问令牌随即失效。
- 客户端创建实体和操作时生成 UUID。首轮接受已有 Kotlin 端生成的 UUIDv4，也接受 UUIDv7；同一对象在两端保留同一 ID。任务标题应用层先去除首尾空白，再按共享规则样本校验长度。任务默认 TODO、MEDIUM。客户端 DTO 将 MEDIUM 映射为本地 NORMAL；接入可写 URGENT 的功能前补齐 Kotlin 的无损表示。
- 时间戳为带偏移的 RFC 3339。仅日期的截止值使用 YYYY-MM-DD；`deadlineDate` 和 `deadlineAt` 至多一个非空。业务日历采用 Asia/Shanghai，时段区间为左闭右开。
- PATCH 缺省字段保持原值，可清空字段显式传 null。课程关联单独使用 `KEEP`、`CLEAR` 或 `SET`。读取返回 `NONE`、`ACCESSIBLE` 或 `PRIVATE`；PRIVATE 只含标签。归档目录可查询；归档工作区的普通编辑和新增任务返回冲突，恢复走显式命令。重复名称的建议口径为同一所有者、同一类型、去首尾空白后区分大小写比较，归档仍占用名称；待评审后落唯一约束。
- 在线列表使用不透明游标，以 `updatedAt DESC, id DESC` 稳定排序；继续分页时保持筛选条件。列表分页服务于展示，同步分页才承诺同一范围版本。账号、会话、业务及同步响应使用 `Cache-Control: no-store`。服务端通过 `X-Request-Id` 回显请求标识，客户端按结构化错误码选择交互文案。

## 同步、并发与授权

1. **先鉴权，再对账。** 桌面把账号库已知范围提交给 `/sync/scopes`，包括仍有待同步操作的已知工作区。结果提供当前授权范围和明确撤权的已知范围。只有显式撤权才清理受限正文，普通 401、404、超时或服务不可用时保留本地成果。收到撤权后同时清理受限投影、草稿和相关队列正文。私人执行数据依据业务规则保留或脱链。
2. **按原标识重试。** REST 在线写入使用 `Idempotency-Key`，桌面命令使用 `operationId`。两者按账号和 ID 共用命令回执。相同逻辑命令规范化为动作、实体 ID、基准版本、业务字段和依赖列表；空依赖与省略等价，同一键配不同命令返回 `OPERATION_ID_REUSED`。不同 ID 但重复实体标识返回 `ENTITY_ID_CONFLICT`。认证及目标当前读写权先于回执重放；重放在线成功响应时用同一确认版本的结果和当前权限投影。回执至少在该账号仍可合法补传旧队列期间保留。
3. **定位未知结果。** `GET /sync/operations/{operationId}` 按当前账号查终态。未查到回执时原样重试，同一事务里提交业务写入、范围版本和终态回执。已归档目标的原成功命令仍可在当前角色具备相应操作权限时确认；业务归档约束适用于新执行。已失权时只返回无正文的撤权结果。
4. **逐项处理批次。** 先检查重复操作 ID、循环依赖及同批依赖顺序，信封无效整批返回 400。批次合法后逐条按顺序处理，每条各自提交；依赖可引用前序命令或已保存的成功回执。业务校验失败返回 `REJECTED`，基准版本过期返回 `CONFLICT`，未确认依赖返回 `SKIPPED`，临时失败返回 `RETRYABLE`。后两者不形成终态，使用原 ID 再试。修正字段、依赖或冲突基准后生成新 ID。版本冲突回执仅提供版本号；客户端重新读取当前授权详情，把本地草稿与最新记录比较后提交。
5. **按授权范围分页拉取。** `me` 首轮包含无工作区的本人任务；`workspace:{id}` 包含该工作区投影和直属任务。后续本人时段、剩余估时和计时数据进入 `me`。范围 revision 必须覆盖增删改以及影响返回内容的授权和投影变化，例如关联课程变更或权限变化。游标绑定账号、范围、revision 和原查询参数。每页在同一数据库读取快照内验证 revision 并读取有序数据；版本变化返回 409，丢弃暂存页并重新对账。
6. **按完整范围落库。** `complete: true` 代表当前是末页。收齐同一版本的全链页后，客户端在一个本地事务内合并记录并更新进度，按外键顺序处理课程和项目。只有完整快照缺少的已确认记录才能进入删除处理，保留待上传记录和冲突草稿。旧账号或已失效空间上下文的迟到响应一律丢弃。

## 错误与客户端处理

| HTTP | code | 客户端行为 |
| --- | --- | --- |
| 400 | `VALIDATION_FAILED`、`INVALID_CURSOR` | 根据 `errors[].field` 提示字段问题；游标失效时从该范围第一页重拉。 |
| 401 | `UNAUTHENTICATED` | 刷新会话或重新登录；保留待同步记录。 |
| 403 | `FORBIDDEN` | 当前角色无法执行该动作；停止提交并保留有权查看的数据。 |
| 403 | `MEMBERSHIP_REVOKED` | 仅对已核实失权的原成员返回，并携带 `scopeKey`。触发指定范围清理。 |
| 404 | `NOT_FOUND`、`OPERATION_NOT_FOUND` | 隐藏无权访问的未知对象；查不到回执时按原命令重新提交。 |
| 409 | `VERSION_CONFLICT`、`SNAPSHOT_CHANGED` | 前者重新读授权记录并解决冲突；后者丢弃未完成分页并重新对账。 |
| 409 | `WORKSPACE_ARCHIVED`、`WORKSPACE_NAME_CONFLICT`、`ENTITY_ID_CONFLICT`、`OPERATION_ID_REUSED` | 显示业务原因，由用户或客户端修正后发起新操作。 |
| 413 / 429 / 5xx | `REQUEST_TOO_LARGE`、`RATE_LIMITED`、`SERVICE_UNAVAILABLE` 等 | 批次过大时拆批；限流按 `Retry-After` 重试；临时失败按原 ID 查回执或退避重试。 |

REST 错误返回 `application/problem+json`。同步请求的 HTTP 200 只表示批次已处理，业务结果逐项读取；同一错误码可出现在单项中。

## 后续业务接口边界

| 模块 | 端点与契约要点 |
| --- | --- |
| 项目协作 | `/workspaces/{id}/members`、`/invitations`、`/ownership-transfers` 承载邀请、退出、移除和所有权交接。成员或角色变更在一个事务内影响授权范围、版本及审计。邀请令牌签发与接受采用独立动作。 |
| 任务与日程 | `PATCH /tasks/{id}`、`POST /tasks/{id}:complete`、`:reopen`、`/events` 与 `/work-sessions`。完成命令接受基准版本和本人未来时段的保留或取消策略；状态和时段同事务。阶段随任务版本比较，私有估时通过 `/tasks/{id}/my-state` 单独读取。 |
| 资料 | `/workspaces/{id}/resources`、`/resources/{id}/links`。资料和任务须位于同一工作区；存在有效引用时拒绝删除，返回 `409 RESOURCE_IN_USE` 和可读的 `linkedTaskIds`。附件上传确认版本及下载权限由附件子资源处理。 |
| 来源和候选 | `POST /sources/{id}:retrieve` 发起异步检索；`POST /candidates/{id}:accept` 由用户确认，按候选版本和操作 ID 原子创建目标并记录结果。 |
| 番茄钟 | `/focus-sessions` 管理会话和时间片，按客户端时间片 ID 去重。结束命令原子计算有效时长；响应仅限本人。 |

## 首轮验收

| 场景 | 预期 |
| --- | --- |
| 桌面离线新建，重启后同步；第一次提交成功但响应丢失 | 查回执或原 ID 重试后，Android 只读到一条同 ID 任务。 |
| 两个客户端基于同一版本编辑工作区 | 一次更新成功，另一次返回 VERSION_CONFLICT。 |
| 项目关联不可见课程，客户端只改项目名称 | 响应显示“私人课程”，重命名保留原课程关系。 |
| 拉取第二页前发生写入或撤权 | 版本变化后重拉；明确撤权后清理。两种情况下均不合并未完成快照。 |
| 会话过期、接口超时或普通 404 | 账号库已保存的记录和待同步命令均可恢复。 |

设计依据见[工作区账号联调约定](../workspace-account-integration.md)和[服务端架构实施方案](07-server-implementation-plan.md)。
