# K11 资料清单与同步样例

适用于 [#80 产品定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/80#issuecomment-7762353193)、[#75](https://github.com/CAPTCHA-Ma/KaiXu/issues/75) 和 [#82](https://github.com/CAPTCHA-Ma/KaiXu/issues/82)。下列路径相对 `/api/v1`，均使用当前账号 Bearer 凭据。标识、内容和时间为示例值。

## K03 读取

`GET /workspaces/{workspaceId}/resources?limit=50` 的 `items[]`、`GET /resources/{id}` 与 `GET /sync/pull?scopeKey=workspace:{workspaceId}&revision={revision}` 的 `RESOURCE.record` 使用同一投影。先从 `POST /sync/scopes` 获取有权范围和 revision，按 nextCursor 拉完同一 revision 的全部页。以下展示一条快照项。

```json
{
  "entityType": "RESOURCE",
  "record": {
    "id": "02afc227-7fc7-4408-b801-8162ecde52a9",
    "workspaceId": "1c25d08b-90ab-4407-9348-a08e845a2ecb",
    "createdBy": "a332ef46-0e6a-4daf-978c-d0fcb2741aa9",
    "kind": "TEXT",
    "name": "课程笔记",
    "description": null,
    "textContent": "整理分工",
    "url": null,
    "linkedTaskIds": ["36b34a8c-850b-4067-8332-fff79135d7a2"],
    "linkedTaskCount": 1,
    "currentAttachmentId": null,
    "createdAt": "2026-12-16T10:00:00+08:00",
    "updatedAt": "2026-12-16T10:20:00+08:00",
    "version": 2
  }
}
```

个人工作区默认私有，参加另一个共享项目不会公开个人资料。成员每次请求均需授权。被移除后返回 403 MEMBERSHIP_REVOKED，携带 scopeKey。客户端应清理对应范围，断网仅展示个人私有缓存元数据，隐藏共享资料及所有需在线授权的附件。#72 的 SyncProtocol.kt 需从 record 读取 createdBy、linkedTaskIds 和 currentAttachmentId。升级时为已有账号全量拉取一次，避免沿用旧缓存中的全零创建者。

## K05 关联与删除

- `POST /resources/{id}/links` 请求体为 `{"taskId":"36b34a8c-850b-4067-8332-fff79135d7a2"}`。同一工作区首次关联返回 201，重复返回 200。任务详情可按 linkedTaskIds 反查资料。
- `DELETE /resources/{id}/links/{taskId}` 只解除指定引用，返回 204。同步命令 RESOURCE_LINK_CREATE 和 RESOURCE_LINK_DELETE 的 entityId 均为资料 ID，payload 同上，不传 baseVersion。关联变化推进工作区 revision。
- `DELETE /resources/{id}?baseVersion=2` 需 UUID 格式的 Idempotency-Key。仍有有效引用时返回 409，问题响应包含下列字段。批量同步的 RESOURCE_DELETE 带 baseVersion 与空 payload，HTTP 200 的对应 results 项为 REJECTED，携带相同 code 与 linkedTaskIds。

```json
{"code":"RESOURCE_IN_USE","linkedTaskIds":["36b34a8c-850b-4067-8332-fff79135d7a2"]}
```

拒绝时原内容、版本和引用保留。仅返回调用方当前可读的有效任务标识。解除所有引用后用新的操作 ID 删除，成功返回 resourceId 与 unlinkedTaskCount 为 0。回执重放再次校验权限。

在 `services/api` 运行 `uv run --locked pytest -q tests/test_resources.py` 可复现双账号场景。

## 恢复版本来源

按 [#80 第二轮定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/80#issuecomment-7793236226)，`GET /resources/{resourceId}/attachments` 的 `items[]`、`POST /resources/{resourceId}/attachments/{versionNo}:restore` 及 `:complete` 返回的附件视图增加 `restoredFromVersionNo`（整数或 null）。仅显示用户直接选中的版本号，普通上传和迁移前的版本为 null，兼容旧服务器时缺失按 null 处理。恢复仍须 Idempotency-Key，同键同参复用同一新版本，按最新指针计算 isCurrent。#82 的任务引用保护保持不变。

以下节选按版本降序返回的字段。v3 由 v1 恢复，v4 再从 v3 恢复。

```json
[
  {"versionNo":4,"restoredFromVersionNo":3,"isCurrent":true},
  {"versionNo":3,"restoredFromVersionNo":1,"isCurrent":false},
  {"versionNo":2,"restoredFromVersionNo":null,"isCurrent":false},
  {"versionNo":1,"restoredFromVersionNo":null,"isCurrent":false}
]
```
