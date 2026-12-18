# 工作区来源动态联调契约

Refs [#120](https://github.com/CAPTCHA-Ma/KaiXu/issues/120) · Refs [#121](https://github.com/CAPTCHA-Ma/KaiXu/issues/121) · [ADR-120](../docs/adr/ADR-120-workspace-source-feeds.md) · [可复用合成样例](examples/120-workspace-source-feeds.json)。以下增量优先于 [#81](81-local-bridge.md)。样例为固定输入、响应体和预期断言，UUID、时钟和游标由运行环境生成。无工作区动态上传端点。

## Canvas 本人登录 API

前缀 /api/v1。每个已启用来源合并为一次 POST /sources/{sourceId}:retrieve，无请求体。当前 scope.courseIds 为 1–20 个不同的正整数字符串。5 分钟内相同活动任务复用 jobId。每个本人来源每分钟最多 5 次请求（启用限流器时）。202 返回**完整来源视图**，status=CONNECTED、jobStatus=RUNNING、jobId 非空，只代表受理。

轮询 GET /sources/{sourceId}/status，HTTP 200 仍须看 jobStatus。成功为 IDLE、jobId=null、lastSuccessAt 更新。失败为 ERROR / FAILED，jobId=null，lastSuccessAt 和 warnings 保留上次成功值。任务取消、改配置或其他任务替代时，不凭 IDLE 推断成功。检查来源、配置、jobId、lastSuccessAt 和本机请求代次。取消使用 POST :cancel，带当前 jobId。失败及取消不部分写入候选。

| 触发点 | 返回 | 桌面行为 |
| --- | --- | --- |
| KaiXu 同步配额 | HTTP 429 Problem，code=RATE_LIMITED，可读 Retry-After 秒 | 指数退避，遵守合法等待值 |
| 上游 Canvas 429 | 异步 lastErrorCode=SOURCE_RATE_LIMITED，旧服务可为 SOURCE_UNAVAILABLE | 指数退避，不早于 retryAfterSeconds |
| 上游网络、超时、5xx | SOURCE_UNAVAILABLE | 指数退避，不停用账号 |
| 必需资源 401/403、可选资源 401、PAT 无效 | SOURCE_AUTH_FAILED | 暂停该来源自动轮询，更新授权后手动重试 |
| 可选 quizzes、announcements、files 的 403/404 | 成功 warnings 按 resource、status 汇总 count。丢弃该课程该分支所有页 | 提示模块不可用，继续其他分支 |
| 空选课、已暂停、已撤权 | 同步 409 COURSE_SELECTION_REQUIRED、SOURCE_PAUSED、SOURCE_REVOKED | 等待处理来源 |
| 超预算、无效数据 | SOURCE_LIMIT_EXCEEDED、INVALID_SOURCE_DATA | 提示缩小选课或核对数据 |

来源视图新增可空整数 retryAfterSeconds，仅上游 429 且有效时为剩余秒数（向上取整，最多 86400）。解析单一正整数秒或未来的 HTTP 日期。缺失、非法、已过期返回 null，旧服务可能省略字段。异步结果不靠初始 202 或 status 的 HTTP 头传递。同步查课和下载遇上游 429 返回 HTTP 429 SOURCE_RATE_LIMITED，可带净化后的 Retry-After 秒。无等待提示仍退避。retryable 表示可以再次手动请求，兼容旧版，不能覆盖鉴权暂停。KaiXu 登录 401 或工作区 403 单独处理，不推断 PAT 无效。

### 如何确定本次实际命中的版本

本人来源视图新增可空字段 `canvasObservation`，包括 202 回执、列表、状态中的来源对象。非空时为 `{"jobId":"任务 UUID","candidateIds":["候选 UUID"]}`，表示原生 Canvas 最近成功拉取的**完整命中集合**，包括课程本体，顺序无语义。202 中的活动 jobId 与上次成功观察分离（nextRetrieve202）。服务端在入箱事务内替换集合，包括重复版本复用的原候选。失败、取消和过期任务不推进，修改选课或凭据、撤权清空。部署先执行 `uv run --locked alembic upgrade head` 至 0016，旧数据不推测回填。

1. 记录 202 的 jobId。仅在同来源成功 IDLE 且 canvasObservation.jobId 与之吻合时处理本轮。按下文分页关联 candidateIds，须全部命中，缺项或翻页后复查发现任务、授权或观察已变则丢弃本轮，重新核对。可选模块关闭只表示本次未观察到，不能推断历史已删除。
2. 按 sourceRecordKey 比较每个绑定上次成功处理的 sourceVersion。固定样例 fileObservationSequence 为首次 A、更新 B、失败保留 B、更新回 A、重复 A。回到 A 时复用原 candidateId、receivedAt 和审核关联。即使 A 审核状态为 SUPERSEDED 也以本轮命中为准。B → A 计一次 UPDATED，可聚合提醒，不重建候选、不回写审核状态或已建任务。重复 A 只更新观察，零 NEW、零 UPDATED，不重置已读。
3. 缺字段的旧服务（legacyStatus200）、null 的旧数据或无法验证的结果仅展示历史并提示尚无本次结果，不推断最新版本、不推进水位、不发提醒。首次可信观察静默建立基线。旧客户端可忽略新增字段。

四种结果分列 success200（本轮实际集合）、emptySuccess200（成功空集合，仍带 jobId）、unobserved200（未成功、非原生或模拟来源为 null）、legacyStatus200（旧版缺字段）。正常原生选课会产生课程本体，空集为合成兼容场景。桌面过滤课程根。观察仅用于定位候选，不能授权下载。选课收窄或失权立即收起相关数据。分页前后均须核对账号、来源、选课与绑定范围、观察 jobId 和完整 ID 集合。

### 分页与记录身份

GET /candidates?sourceId={sourceId}&limit=50，limit 1–200。按候选 ID 降序取 items，hasMore 时沿用原筛选和 nextCursor 作为 cursor。仅支持 sourceId、审核 status 和候选 type 筛选，无课程查询参数。审核状态可能为 SUPERSEDED、IGNORED 等，不能当作本机动态状态。先核对本人、来源及 sourceType=CANVAS，仅使用观察集合中精确命中的候选 ID。列表和 GET /candidates/{candidateId} 详情均对 sourceRecordId 做**整串匹配**：

```text
^course:([1-9][0-9]{0,19}):(announcement|assignment|quiz|file):([1-9][0-9]{0,19})$
```

三段依次为课程、记录类型和上游 ID。按 scope.courseIds 与启用绑定交集精确匹配，忽略 course:{course} 本体和不识别的键。type=NEW 等仅描述候选审核类别。sourceRecordKey 按用户、类型、来源账号和记录 ID 固定。sourceVersion 为小写 SHA-256，重复版本沿用原候选。公告 posted_at、作业/测验 created_at、文件 updated_at 或 modified_at 或 created_at 投影为 occurredAt，缺失为 null。详情另含 originalText、fields、fieldChanges，作业与测验截止时间在 fields.deadlineAt（可空）。时间带偏移，禁止拿 receivedAt 当发生或截止时间。

必需课程和作业、可选测验、公告与 GET /api/v1/courses/{course}/files 复用每次拉取的同源分页、最多 4 门课程并发、每资源最多 20 页、active() 与事务。过滤或去重前按原始对象和解压后字节累计，达到 500 或 4194304 即拒绝。显式课程上下文须一致。隐藏、锁定、删除、禁止下载或未就绪的文件不生成独立候选。

独立文件只有一个附件，sourceAttachmentId 等于文件 ID，fileName 优先 display_name 再 filename，不安全或缺失用 canvas-{fileId}。sizeBytes 为非负整数，contentType 取合法 content-type 或 content_type，缺失用 null。版本输入为固定顺序 JSON 数组 `[fileId,fileName,sizeBytes,updated_at,modified_at,contentType]`。fileId 为字符串，时间为非空上游带偏移 ISO 字符串或 null。UTF-8、保留 Unicode、无额外空白。公告、作业及测验沿用脱敏标题、正文、发生时间、附件元数据和适用截止时间。排除抓取时间、签名与临时下载地址。

GET /sources/{sourceId}/files/{fileId} 只传 KaiXu 登录头。本人候选须精确命中唯一已选课程。每次实时复查课程文件 ID、上下文和可见性，只有元数据请求带 PAT。同源限定路径，最多两次跳转，声明与实际流均 ≤20 MiB。200 二进制，断流丢弃临时文件。越权、移除选课、文件隐藏/锁定或文件端点 403/404 返回 404 NOT_FOUND，不暂停来源。401 失权映射 503 SOURCE_AUTH_FAILED。过大 413 SOURCE_LIMIT_EXCEEDED。禁止记录凭据、签名、上游正文或复用上游 URL。

## 微信本机回环

沿用 #81 的回环地址、令牌和 POST JSON，每次用新 requestId。POST /v1/WECHAT/status 立即返回 platform、accountId、state 和 snapshotVersion（授权导出原始字节 SHA-256 小写十六进制，客户端仅作不透明相等比较）。不返回路径。未配置 503 SOURCE_NOT_CONFIGURED，失效 401 SOURCE_AUTH_FAILED，异常 503 SOURCE_BLOCKED，失败不能回放旧 READY。默认每 5 分钟探测，**观察到变化后**防抖 2–3 秒再合并刷新。旧版缺字段按有界轮询和手动刷新读取，不把缺失当作变更。先核对账号，异常时不推进水位。

- POST /v1/WECHAT/messages 须有 accountId、groupId 和选择范围。默认指定 1–200 个不同 memberIds。仅明确授权全群时用布尔 allMembers=true 且省略 memberIds，仅返回该群当前名册成员。指定成员须省略 allMembers。显式 false（无论有无列表）、空列表、两者皆无或全群同时带列表返回 400 VALIDATION_FAILED。未知账号、群或成员 403 SOURCE_SCOPE_MISMATCH。旧桥接拒绝新参数时提示升级，不能悄悄扩大范围。
- days 整数 1–90，默认 7，上海当前时刻往前 days 天至当前时刻，含端点。按 occurredAt、messageId 降序，limit 默认 50，范围 1–200。续页传原筛选、limit 和签名 cursor，范围或结果变动导致游标校验失败时从首页重读。无 since 参数。桌面按绑定时刻、水位和消息 ID 本地去重，完整成功后再推进。跨群切换取消旧操作，按群串行。
- 全群仅本机预览，不送 AI。receive 只传原发送者的 memberIds，复核账号、群、时窗、消息、附件和授权缓存摘要。旧 allowUiDownload 字段保留兼容，绝不调用 UI 自动化。无后台 :ingest。原人工入口仍需勾选、二次确认、confirmed=true、幂等键及已保存的单群成员与时窗授权，全群参数不授予任何上传权限。
- 桌面切号或失去共享工作区权限时立即隔离动态、未读与后台任务，取消旧请求，丢弃迟到回包。其他仍有效的绑定独立处理。未转化并确认前严禁上传个人消息、附件或未确认记录。服务端保留按本人隔离的 Canvas 候选。

### 跨范围确认负例

样例 confirmedIngestDenied 在 #81 的已保存范围上新增本机群 20002。重放时将 occurredAt 调整到当前时窗。即使是 confirmed=true，越群、越成员或扩大 days 均为 403 SOURCE_SCOPE_MISMATCH，全批零写入。只读全群选项不能传给 :ingest。用户主动转化时可在既有工作区表单核对目标、内容和当前权限，确认后仅提交所选正式字段，保存资料另行确认上传。不要为转化自动 PATCH 来源、扩大授权或后台入箱。
