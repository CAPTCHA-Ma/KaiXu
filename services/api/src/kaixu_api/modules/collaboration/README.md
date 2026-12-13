# collaboration 项目协作模块

负责共享项目的首次共享确认、成员管理、单次邀请令牌签发/撤销/接受、成员移除与退出，以及所有权交接。

## 已实现端点（相对于 `/api/v1`）

- `POST /workspaces/{workspaceId}:confirm-sharing`：首次共享确认（仅 OWNER，仅 PROJECT 且 ACTIVE）
- `GET /workspaces/{workspaceId}/members`：查询项目活跃成员列表
- `DELETE /workspaces/{workspaceId}/members/{userId}`：移除成员（仅 OWNER；同事务撤权、取消其待接任状态、解除任务指派、递增范围版本并写审计）
- `POST /workspaces/{workspaceId}:leave`：成员退出（OWNER 须先交接所有权）
- `POST /workspaces/{workspaceId}/invitations`：创建 1–7 天有效、单次使用的邀请（仅创建响应返回一次明文 `token`，库中只存 SHA-256 哈希）
- `GET /workspaces/{workspaceId}/invitations`：查询邀请记录（仅 OWNER，不含令牌）
- `DELETE /workspaces/{workspaceId}/invitations/{invitationId}`：撤销未使用邀请（仅 OWNER）
- `POST /invitations/{token}:accept`：受邀人接受邀请加入项目
- `GET /workspaces/{workspaceId}/ownership-transfers`：查询所有权交接记录
- `POST /workspaces/{workspaceId}/ownership-transfers`：发起所有权交接（仅 OWNER，同一项目仅允许一条 PENDING）
- `POST /ownership-transfers/{transferId}:accept` / `:decline` / `:cancel`：接受、拒绝或取消所有权交接

## 核心不变量

- 课程工作区（`COURSE`）永不共享，调用协作端点返回 `400 VALIDATION_FAILED`；共享项目关联他人私人课程时只投影 `PRIVATE`（“私人课程”），所有权交接后同样不泄露原所有者的私人课程名称。
- 所有写操作遵守“先锁 `workspace`，再锁子表”的加锁顺序，单事务完成业务表变更、`sync_scope` 版本递增与 `audit_log` 写入。
