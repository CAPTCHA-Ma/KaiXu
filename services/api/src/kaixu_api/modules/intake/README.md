# #81 来源检索与 K06 对接

[变更 #115](https://github.com/CAPTCHA-Ma/KaiXu/issues/115) 后，历史 QQ 来源仅支持本人读取和删除。K06 仍能读取原候选，删除连接后 sourceId 为空，sourceType、稳定标识与目标保留。请按类型禁用附件下载，见[删除前后响应](../../../../../../contracts/examples/115-retired-source.json)。

## Canvas 连接（#139）

在 `services/api` 执行 `uv run --locked alembic upgrade head`，确认已应用 `0019_source_canvas_url`。API 与 worker 使用相同的环境配置。

- `KAIXU_CANVAS_BASE_URL` 为旧连接的默认站点，也可供新连接选择。
- `KAIXU_CANVAS_ALLOWED_ORIGINS=["https://canvas.example.edu","https://courses.example.edu"]` 可追加多个受信任的 HTTPS 站点。只填源站地址，不含路径。不要同时设置通用 CANVAS 网关。
- 桌面端在设置中连接 Canvas。创建时通过 `canvasUrl` 绑定站点，`externalAccountId` 由客户端自动生成。同一站点可以添加多个账号。为避免已保存的令牌被发往其他站点，更换网址请新建连接。站点不再授权后，已有连接不会回退到默认站点。
- 获取课程列表默认仅显示课程数。展开「选择课程」并保存 1–20 门课程后，即可在工作区绑定。

原生 Canvas 按[动态增量契约](../../../../../../contracts/120-workspace-source-feeds.md)核对 canvasObservation 的任务及候选集合。上游 429 为 SOURCE_RATE_LIMITED，等待提示取 retryAfterSeconds。改选课、改凭据或撤权后旧集合失效。

阶段二以[接口与边界表](../../../../../../contracts/81-local-bridge.md)为准，参阅[本机启动与授权导出说明](../../local_bridge/README.md)与[架构决策](../../../../../../docs/adr/ADR-081-local-bridge.md)。下文为首轮联调记录。部署前先执行 `uv run --locked alembic upgrade head`，确认 0012_source_warnings。配置 `KAIXU_CANVAS_BASE_URL=https://canvas.tongji.edu.cn` 作为默认 HTTPS 源站，不能同时配置通用 CANVAS 网关。使用独立的 KAIXU_CREDENTIAL_MASTER_KEY（Base64 编码的 32 字节主密钥），仅向登录 API 传递本人授权的 Canvas PAT。

本轮归属 K12/P1，GitHub Milestone 和日期未设。以 [产品定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7762354249) 为准。[K06 讨论](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7762301019) 中的发送者、群名与撤回标记仍待确认。仅实现服务端输出，用户在 K06 确认时再选择目标工作区。

## 联调

仅在隔离开发或测试环境设置 `KAIXU_TEST_SOURCE_ENABLED=true`，重启 API。生产环境始终禁用。以下请求需登录，前缀为 `/api/v1`。用 `POST /sources` 创建来源，示例如下。

```json
{
  "sourceType": "CANVAS",
  "externalAccountId": "kaixu-test:demo",
  "displayName": "课程联调（模拟）",
  "scope": {"scenario": ["ok"]}
}
```

- 仅 `kaixu-test:` 前缀账号走模拟器，拒绝传入凭据。来源和候选均返回 `isTest: true`，界面应显著标注。可创建的来源类型为 CANVAS、WECHAT、TIMETABLE。
- 使用响应的 `sourceId`（与旧 `id` 相同）定位连接。改显示名不改变 ID。`PATCH /sources/{sourceId}` 传 `{"scope":{"scenario":["updated"]}}` 可切换情景。ok 返回固定 v1，updated 返回同记录 v2，slow 等待 5 秒方便取消，unauthorized 模拟失权，unavailable 模拟超时。测试情景均不访问网络。
- `POST /sources/{sourceId}:retrieve` 首次和重试使用同一入口，202 只代表已排队。5 分钟内重复触发同一活动任务返回相同 jobId，每连接每分钟最多请求 5 次。轮询 `GET /sources/{sourceId}/status`。连接 status 为 CONNECTED / ERROR / PAUSED / REVOKED。jobStatus 为 RUNNING（已排队或正在执行）、IDLE（无任务）、FAILED（最近一次失败）。另有 jobId（可空）、updatedAt、lastSuccessAt（首次成功前为空）、lastErrorCode、lastErrorMessage、retryable。
- `POST /sources/{sourceId}:cancel` 必带 `{"jobId":"当前任务 UUID"}`。成功返回 cancelledJobId，连接可继续使用。任务已结束或已更换返回 409 JOB_CHANGED，需刷新。取消、暂停、改配置和撤权会清空活动任务标识，丢弃旧任务的成功与失败结果。已经发出的 HTTPS 请求无法撤回。取消保留凭据、历史候选与上次成功时间。
- 同路径 POST `:pause` 终止本次并阻止新检索，`:resume` 恢复连接后需主动发起检索，`:revoke` 永久撤权并删除凭据。当前无定时轮询。
- 未配置 SOURCE_NOT_CONFIGURED、群消息渠道未获授权 SOURCE_BLOCKED 在受理前返回 503，并写来源状态。401/403 对应 SOURCE_AUTH_FAILED，网络、超时和 5xx 对应 SOURCE_UNAVAILABLE，数据错误 INVALID_SOURCE_DATA，其他失败 RETRIEVAL_FAILED。失败不更新 lastSuccessAt。按提示修正配置或授权后重试，阻塞项需先开通接口。不得展示上游错误正文。

## 预览与入箱

`GET /sources` 按来源 ID 升序，`GET /candidates?sourceId={sourceId}` 按候选 ID 降序（UUIDv7，同一毫秒仍按 ID 排序）。两者使用 limit（默认 50，1–200）和 cursor，返回 items、hasMore、nextCursor。翻页沿用原筛选条件。候选无需单独预览接口。用 `GET /candidates/{candidateId}` 读取详情。以下为模拟详情节选，省略运行时生成的 ID、摘要和入箱时间。

```json
{
  "sourceType":"CANVAS", "isTest":true, "sourceRecordId":"a1", "sourceVersion":"1",
  "candidateVersion":1, "status":"PENDING", "type":"NEW",
  "occurredAt":"2031-05-01T09:00:00+08:00", "occurredDate":null,
  "originalText":"【测试】提交实验报告，请阅读附件。",
  "attachments":[{"sourceAttachmentId":"demo-file","fileName":"实验.pdf","contentType":"application/pdf","sizeBytes":123}],
  "fields":{"title":"【测试】提交实验报告","deadlineAt":"2031-05-03T18:00:00+08:00"},
  "fieldChanges":[]
}
```

- [K12 第三轮契约及确认正文、附件下载样例](../../../../../../contracts/81-local-bridge.md)适用于 #81、#99。仅用户勾选并二次确认的微信正文可入箱。列表和详情的 sourceMessageId 可空，旧定位缺失时不能用散列替代。真实 Canvas 候选的文件通过本人来源的受控端点读取。微信原文件仍只由本机桥接核验并保存。

- 列表和详情均含 candidateId（兼容 id）、candidateVersion（兼容 version）、sourceId、sourceRecordKey、sourceType、sourceRecordId、sourceVersion、title、type、status、isTest、attachments 及时间。详情另含 originalText、fields、fieldChanges。原文只作不可信文本展示，不执行 HTML 或加载内嵌资源。
- occurredAt 是带偏移的发生时刻，occurredDate 是仅日期，最多一项非空。两者均空时由人工核实，禁止用入箱时间 receivedAt 或截止时间替代。附件仅带元数据，来源附件 ID、类型和大小可空。无下载 URL，无自动下载或资料入库。
- sourceRecordKey 是按用户 ID、来源类型、外部账号 ID、原始记录 ID 计算的 SHA-256，不依赖显示名、内容、版本或抓取时间。账号须稳定区分平台实例。按键和 sourceVersion 去重，同版本重抓沿用原候选，新版本保留同一键和独立候选 ID。手工粘贴无来源标识，键为空。已接受事项沿用现有逐字段审阅流程。
- HTTPS 通用适配器沿用服务端 `KAIXU_SOURCE_ENDPOINTS` 配置。POST 发送 externalAccountId 和 scope，接收最多 500 条、4 MiB 的 JSON 数组。每条包含 recordId、version、originalText、occurredAt 或 occurredDate、attachments 与 fields（任务或固定事件创建字段，不预填 workspaceId）。适配器须按已授权账号与范围过滤并保证单批 ID 唯一。来源凭据仅在服务端加密保存。严禁向客户端返回凭据。
- 数据库沿用 `intake_candidate` 原唯一约束和 fields JSON。在内部键 `_kaixu_intake` 保存有版本标识的元数据，服务端输出时剥离，字段比较只考虑正式事项字段。上游禁传保留键。旧行缺少元数据时返回空时间和空附件列表，无需 0012 迁移。
