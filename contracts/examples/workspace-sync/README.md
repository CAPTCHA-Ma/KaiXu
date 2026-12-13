# 工作区账号与同步 HTTP 样例

每个 JSON 文件记录一次独立的本地 ASGI 场景。按 exchanges 顺序阅读。每项包含方法、实际路径、查询参数、相关请求和响应头、HTTP 状态及有正文时的 JSON。204 省略 json。actor 是发起请求的合成账号，anonymous 表示请求没有 Bearer。密码、Bearer、刷新令牌均已替换。不同文件各用新数据库，UUID、版本、时间和游标在文件内保留原始对应关系。

| 样例 | 读取重点 |
| --- | --- |
| [账号与探针](identity-health.json) | 注册、登录、刷新返回 user.id，GET /me 返回同一 id。无体退出为 204，旧会话再读为 401。还记录了兼容请求体、PATCH /me 设置和探针 200/503。 |
| [W11-05 同批依赖](w11-05-ordered-batch.json) | 两项 APPLIED 依请求顺序返回。dependsOn 引用课程的 operationId，linkedCourseId 引用课程的 entityId。 |
| [W11-06 未知结果与重放](w11-06-replay.json) | 对照初次、原样重试、空依赖重试、终态回执、目录与范围版本。异载荷复用同一 ID 时，直连返回 409 OPERATION_ID_REUSED，同步返回 200 和项级 REJECTED / OPERATION_ID_REUSED。原 APPLIED 回执仍可读取。 |
| [W11-07 并发编辑](w11-07-conflict.json) | 合法批次 HTTP 200 中同时出现 CONFLICT / VERSION_CONFLICT、SKIPPED / DEPENDENCY_UNSATISFIED 与 APPLIED。比较 currentVersion、GET 终态及原记录。直接 PATCH 的版本冲突是 HTTP 409。 |
| [W11-08/09 课程关系](w11-08-09-course-privacy.json) | [#45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45) 收紧显式写权限。B 省略课程字段或发 KEEP 可改说明，CLEAR / SET 均被拒。A 可解除及重新关联。交接夹具生效后，C 和 B 的详情、目录与快照只显示“私人课程”。 |
| [W11-10/17 撤权与认证](w11-10-17-revocation.json) | 对账分别给出明确撤权和仅范围缺席。比较普通 403 FORBIDDEN、缺凭据和过期的 401、临时 503、撤权后的回执和快照 403，以及 push 项级 REJECTED / MEMBERSHIP_REVOKED。 |
| [W11-14 命名空间](w11-14-name-namespace.json) | 两位所有者的同名共享项目同时在同一成员目录及各自快照出现。同一所有者同一类型的创建和改名包含已归档名称，冲突返回 409 WORKSPACE_NAME_CONFLICT。 |
| [W11-18 私人范围](w11-18-private-scopes.json) | 私人课程及项目分别有自己的 workspace 范围。B 的详情及快照得到 404 NOT_FOUND，对账只返回 B 自己的 me。 |
| [WORKSPACE 与 TASK 双页快照](snapshot-pages.json) | 同一账号、scopeKey、字符串 revision 与 limit=1。第二页原样使用第一页的 nextCursor。实体变更后旧查询返回 409 SNAPSHOT_CHANGED 和 scopeKey。 |
| [暂时失败后按原 ID 重试](retryable.json) | 一次注入的存储故障使单项返回 RETRYABLE / TEMPORARY_FAILURE。GET 回执先为 404 OPERATION_NOT_FOUND，恢复后推送同一命令得到 APPLIED 和同一 entityVersion。 |

W11-08/09 按文件内的请求顺序核对，序号从 1 开始。

| 请求 | 观察结果 |
| --- | --- |
| 1–8 | A、B 各有一门私人课程。B 在 PATCH 中省略课程字段，在 WORKSPACE_UPDATE 中发送 KEEP。两次只改说明，均省略 name，110 码点的项目名与 A 的关联保留。 |
| 9–23 | B 尝试 CLEAR 和 SET 至自己的活动课程。直连 403 FORBIDDEN，无 scopeKey。合法批次 200，单项和回执均为 REJECTED / FORBIDDEN。逐次重读 A 的项目详情与 B 的范围，原关联、说明、version 3 及项目 revision "4" 均不变。 |
| 24–34 | B 即使主动提交 A 的课程 ID 也得到 FORBIDDEN。A 关联不可见课程返回 404，关联已归档课程在批内返回 VALIDATION_FAILED。B 可以 KEEP 改名。A 解除关联并恢复课程后重新关联。 |
| 35–42 | 交接端点尚未实现。数据库夹具将 C 设为新 OWNER 并保留原关联。C 与 B 的项目详情、目录及同步快照均仅见 PRIVATE 占位，无 A 的课程 ID 和真名。 |

客户端可以用 operationId 定位本地命令，再核对 entityId 和 entityVersion。普通 FORBIDDEN 不触发撤权清理。清理依据是对账明确返回的 revokedScopeKeys，或同步拉取、回执返回的 403 MEMBERSHIP_REVOKED 和匹配的 scopeKey。普通 403、404、401、503 与目录缺席各自有独立含义。Problem 的 requestId 与响应头 X-Request-Id 相同。合法批次应遍历 results，每项按其 status 和 code 处理。

所有样例均执行过 HTTP 路由。共享授权与撤权由数据库夹具布置。RETRYABLE、同步服务 503、探针 Redis ping 成功由各文件注明的局部夹具产生。额外的退出请求体和 PATCH /me 标记为 service-extension，按服务导出的 OpenAPI 校验。冻结端点的请求、响应、头及参数按 [OpenAPI 3.1](../../openapi-first-integration.yaml) 校验。[复测命令与差异清单](../../../docs/04-testing/workspace-sync-server-stage-a.md)
