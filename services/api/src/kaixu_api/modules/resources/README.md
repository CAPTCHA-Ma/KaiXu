# resources 资料与任务引用模块

负责工作区内的链接/文本资料（`resource`）与同工作区任务引用（`resource_task_link`）的读写、引用保护及离线同步支持。附件保存在数据库中，支持签名上传、校验、下载和版本恢复。

## 已实现端点（相对于 `/api/v1`）

- `GET/POST /workspaces/{workspaceId}/resources`：分页查询/搜索与新建工作区资料（`LINK` / `TEXT` / `ATTACHMENT`）
- `GET/PATCH/DELETE /resources/{resourceId}`：详情、乐观锁更新、无有效任务引用才允许软删除
- `POST /resources/{resourceId}/links`、`DELETE /resources/{resourceId}/links/{taskId}`：同工作区任务关联与解除引用

## 核心不变量

- `LINK` 资料仅允许 `http://` / `https://` URL，且与 `textContent` 互斥；`TEXT` 资料必须提供非空 `textContent`。
- 任务与资料必须同工作区（应用层 + PostgreSQL 触发器 `trg_resource_task_link_same_workspace` 双重校验），无工作区的独立任务不可关联资料。
- 存在有效引用时返回 409 RESOURCE_IN_USE 与可读 linkedTaskIds。删除无引用资料成功后，写 `audit_log`（`RESOURCE_DELETE`），同步推进 `workspace:{id}` 范围版本。

## 附件上传、重试和恢复

新客户端对 `POST /resources/{id}/attachments:presign` 传 UUID 格式的 `Idempotency-Key`，正文含 `fileName`、`contentType`、`sizeBytes`（1 到 20,971,520）与小写十六进制 `sha256`。旧客户端可省略键，每次视为新申请。相同账号、键与参数续签原 attachmentId 和 versionNo（兼容 nextVersionNo）。异参返回 409 OPERATION_ID_REUSED。上传中断后使用同键获取新地址并重新上传完整内容。

使用 Bearer 凭据向 uploadUrl PUT 字节流，再 `POST /resources/{id}/attachments/{versionNo}:complete` 提交 attachmentId 与 sha256。每次请求均校验当前权限。历史列表 `GET /resources/{id}/attachments` 仅含已确认版本。通过 `GET /attachments/{attachmentId}/download-url` 获取五分钟下载地址，实际下载仍需本人凭据和当前授权。

`POST /resources/{id}/attachments/{versionNo}:restore` 使用新的幂等键。恢复者成为新版本上传人。确认、历史及恢复响应均提供 uploadedByUserId、uploadedByDisplayName、createdAt、completedAt、sizeBytes、sha256、versionNo、isCurrent。详见 [ADR-080](../../../../../../docs/adr/ADR-080-resource-versions.md)。
