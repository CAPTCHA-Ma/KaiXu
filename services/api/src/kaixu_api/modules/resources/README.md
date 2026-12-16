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
