# K12 阶段二接口与验收索引

Refs #81 · [范围](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7767352303) · [五项细则](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7767561659) · [合成请求响应](examples/81-local-bridge.json)

## QQ 群历史和附件 · [产品定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7808591046) · [变更 #110](https://github.com/CAPTCHA-Ma/KaiXu/issues/110)

沿用 Windows 回环鉴权与原有请求、响应字段。`get_msg` 和 `get_file` 仅供桥接内部访问本机已授权的 OneBot v11 服务。桌面不能指定上游动作、下载 URL、原始文件 ID 或路径。配置见[本机说明](../services/api/src/kaixu_api/local_bridge/README.md#qq)，验收见[合成回归](../services/api/tests/test_qq_bridge.py)。

1. `POST /v1/QQ/messages` 与 `receive` 都重新核对当前账号、群、成员和本次上海时间闭区间。每次上游请求最多取 100 条，20 条等短页仍继续。取时间最早的记录，同秒优先按数字序号定位，用其 `message_seq`，缺省时用 `message_id`，作为下一次 `message_seq`。空页或最早时间**严格早于**起点时结束。按消息 ID 去重，保留首次展示信息。游标重复或翻到第 100 页仍未结束时返回 503 SOURCE_BLOCKED，避免将部分历史当作完整结果。桌面签名分页仍在筛选、去重之后执行。
2. `POST /v1/QQ/receive` 只接收在上述结果内唯一匹配 `messageId` 与 `sourceAttachmentId` 的附件。配置 `KAIXU_QQ_FILE_CACHE_DIR` 时优先走受控缓存。先用 `get_msg` 核对群、消息、原发送者、时刻和唯一附件的 ID、名称及长度，再将上游文件 ID 交给 `get_file`。只读其 `file` 指向的普通文件，拒绝 UNC、网络盘、链接、联接、目录和解析越界。校验失败不会改用其他路径。未配置时保留 `get_group_file_url` 与精确主机白名单 HTTPS 下载。旧 `KAIXU_QQ_CACHE` 按名称查找仍要求独立 SHA-256。
3. 消息文件段必须有合法文件名和已知的非负整数长度，允许零字节。历史、复查消息及文件定位结果给出的 SHA-256 和 MD5 都必须格式正确、彼此一致且逐项匹配实算值。无上游摘要仅允许上述受控目录或白名单 HTTPS，必须按流核对精确长度。`AVAILABLE` 代表可尝试接收，缺少必要条件的附件显示 `UNVERIFIED`。`VERIFIED` 表示来源限制、长度和所有已提供的摘要均通过。返回的 `sha256` 是本机实算的内容指纹，无上游摘要时无法独立证明内容未被等长替换。
4. 越界、非法文件名、大小或摘要缺失且不满足上述条件、大小或摘要不符均返回 409 FILE_INVALID。选择已变化时按下文权限及匹配错误处理。接收目录中同名或并发抢先创建均返回 409 FILE_EXISTS。发布前复查账号，同卷硬链接排他创建，失败或取消清理临时文件。原始文件及校验材料留在本机。

## [第三轮验收](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7796925569) · [变更 #99](https://github.com/CAPTCHA-Ma/KaiXu/issues/99)

[可直接读取的合成 JSON](examples/81-candidate-files.json) 含两份候选详情、入箱、下载字节与本机接收。示例时间随测试时钟调整。以下规则适用于 K12 第三轮。

### 确认正文

只在用户主动勾选、核对标题和正文并显式二次确认后调用 `:ingest`。批次 `confirmed` 必须为 JSON 布尔 true。每条 records 可带 `content`。标题默认取首行摘要或附件名，仍可编辑，最多 120 个 UTF-16 单元。未选消息、附件原字节、路径和本机凭据均留在本机。

1. 缺省或 null 直接回退 title。字符串按**输入原值**计数，最多 4000 个 Unicode 码点，补充平面字符算一个。先拒超长、控制字符（Unicode Cc，含 CR、LF、TAB、DEL、C1，含首尾）和本机绝对路径（盘符、UNC、根路径、file URI 等），再判断空串或全空白回退。桌面端可将换行统一成 U+2028 行分隔符后展示给用户核对。无效批次 422 VALIDATION_FAILED，整批不入箱。
2. 按纯文本核对与展示，剥离链接敏感参数，禁止传标记、密钥或凭据。非空正文经脱敏写入 originalText，参与版本和幂等校验。同键改正文 409 OPERATION_ID_REUSED，新键变更正文会生成同一 sourceRecordKey 的新版本。
3. 本人候选列表和详情均含可空字符串 groupId、senderId、senderName、sourceMessageId 以及 attachments 数组。仅详情另有 originalText、fields、fieldChanges。sourceMessageId 等于写入时的 messageId，历史只使用可验证的原消息标识，缺失返回 null。不得将 sourceRecordId 的散列当作 messageId。历史缺定位、来源已删除（sourceId 为 null）、已撤权、暂停、测试来源或范围不符时仍可查看，禁用相应下载。

### Canvas 文件

GET `/api/v1/sources/{sourceId}/files/{fileId}` 只带 KaiXu 登录头。fileId 取附件 sourceAttachmentId（1–20 位正整数字符串，无前导零）。按本人、当前有效 Canvas 连接、选课、该课程作业/测验/公告候选附件和上游实时权限核验。附件只含 sourceAttachmentId、fileName、sizeBytes 和 contentType，后两者未知时可空。候选类型和大小仅供展示，名称仅作建议。

- 200 二进制流，统一 application/octet-stream、Content-Disposition attachment（UTF-8 filename*）、nosniff、no-store。上游媒体类型缺失或变化不影响保存，不按其打开或渲染。以上游本次元数据或响应声明为准，已知长度返回 Content-Length，未知时客户端仍逐块计数。单文件最大 20971520 字节，等值允许。已知大小冲突、短读、超限、超时或断连均须放弃临时文件，禁止覆盖。流开始后失败会中断传输，不能依赖第二份 JSON。
- 开流前按 Problem.code 处理。400 VALIDATION_FAILED 参数无效，401 UNAUTHENTICATED 登录失效，404 NOT_FOUND 非本人、已删除、无匹配选课/附件或上游不存在，409 SOURCE_REVOKED / SOURCE_PAUSED / JOB_CHANGED 需刷新来源，413 SOURCE_LIMIT_EXCEEDED 文件过大，503 SOURCE_NOT_CONFIGURED / SOURCE_AUTH_FAILED / SOURCE_UNAVAILABLE / INVALID_SOURCE_DATA 分别对应服务未配、上游失权、暂不可用和上游数据或目的地不可信。禁止跟随重定向或请求上游链接。

### 微信与 QQ 文件

刷新本人来源和本机 status，核对平台、accountId、groupId、senderId、days 与 occurredAt。沿用下文 receive，memberIds 仅传该发送者，messageId 取 sourceMessageId。过窗需用户重新选择并验证当前授权时间窗，禁止自动扩大范围。候选 ID 没有授权效力。桥接每次重新查找原消息及附件。候选和 messages 的 status 均不能证明已接收。只有本机 receive 返回 VERIFIED、大小和 SHA-256 才能确认本次校验成功。409 FILE_EXISTS 表示本机已有同名文件，未核验内容，提示核对，禁止覆盖或推断同一文件。大小或必要摘要缺失/不符为 FILE_INVALID，媒体类型可空。其他错误见下文，另有 403 SOURCE_SCOPE_MISMATCH 需重新选择账号、群或成员。

## [第二轮联调定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7793235214)

- 登录后 `DELETE /api/v1/sources/{sourceId}`，UUID 路径，无请求体，无需幂等键。本人任何状态（含已撤权）成功返回 **204 空响应**。未登录 401，他人、已删除或不存在统一 404 NOT_FOUND。删除连接、凭据及当前检索，迟到结果失效。客户端同时取消本机操作、丢弃迟到响应并刷新来源。
- 删除后原 `sourceId` 筛选为空。本人不带该筛选仍可分页查看、处理历史候选，列表及详情的 `sourceId` 为 null，`sourceRecordKey`、确认目标和正式任务保留。同账号重建连接会分配新 ID，再次导入同一记录同一版本时沿用候选并关联新连接。请以最新列表或详情的候选版本提交确认。
- QQ、WECHAT 的 `POST /v1/{platform}/groups` 与 `members` 均在 JSON 中接受可选字符串 `query`（最多 256 字符，省略或空白表示全部）。去除两端空白后忽略大小写做子串匹配，先筛选再分页。群查 groupName 或 groupId，成员查 nickname、memberId、username、remark 或 card。微信 card 为可空群名片，保留昵称和备注。更换查询条件清空 cursor，续页携带相同筛选及 limit。
- 示例群查询 `{"requestId":"9de4bb1f-c4c3-465e-982b-cfa694100a0f","accountId":"example","query":"LAB","limit":20}`。响应示例 `{"items":[{"groupId":"g1","groupName":"Lab 1"}],"hasMore":false,"nextCursor":null}`。
- 服务端正常启动使用 65 秒 HTTP 空闲窗口。客户端仍须应对更短的代理或连接池时限。仅在接口支持幂等回执时使用原键和原参重试（如 :ingest），无回执的写入遇到不明结果先核对状态。

同批 [#80 附件历史与恢复响应](examples/resource-sync.md#恢复版本来源)。

## KaiXu API

沿用 /api/v1、登录 Authorization Bearer 与 Problem（code/detail）。禁止传本机令牌。

- POST /sources 和 PATCH /sources/{sourceId} 沿用原字段，Canvas credential 仅写，省略保留。所有来源视图增加 hasCredential 布尔和 warnings 数组（最近成功拉取的降级计数，空为 []）。允许先存 PAT 和空 scope.courseIds。GET /sources/{sourceId}/courses 一次返回合并去重的 {items:[{id,name}]}，均字符串。仅本人未撤权正式 Canvas；失权 503 SOURCE_AUTH_FAILED。选课或手填后 PATCH scope.courseIds 为 1–20 个不同正整数字符串。空选课 :retrieve 返回 409 COURSE_SELECTION_REQUIRED。沿用 jobId 与 :cancel。
- 本机来源 POST /sources 使用 sourceType QQ 或 WECHAT，externalAccountId 取桥接 accountId，scope 为 {"groupIds":["g1"],"memberIds":["u1","u2"],"days":["7"]}，一次保存一个群，切群时 PATCH 整个 scope。days 省略默认 7。禁止传本机凭据。本机获取不调用 :retrieve。
- POST /sources/{sourceId}:ingest 必带 Idempotency-Key（新操作用新 UUID，重试原样重发）。用户预览后显式勾选并二次确认，传 confirmed:true、sourceType、externalAccountId、groupId、days（整数默认 7）、records（1–200，UTF-8 JSON ≤2097152 字节）。只传勾选项的 messageId、senderId、senderName、occurredAt、用户核对的 title、可选 content 和 attachments（仅 sourceAttachmentId/fileName/sizeBytes/contentType，最多 50 个）。返回 200 {candidateIds:[...]}，按原顺序。GET /candidates 沿用 sourceId 筛选。
- 每次含重放校验本人、来源、账号、已保存群/成员和天数范围。非本人 404，撤权/暂停 409 SOURCE_REVOKED/SOURCE_PAUSED，越权 403 SOURCE_SCOPE_MISMATCH，异参复用键 409 OPERATION_ID_REUSED，批量超限 413 SOURCE_LIMIT_EXCEEDED，全批原子。新键同版本复用候选。入箱提交后无法通过本机取消撤销，断网按原键重试。

## Windows 本机

仅 http://127.0.0.1:17881/v1/{platform}/{action}，platform 为大写 QQ 或 WECHAT。全部 POST JSON，头 X-KaiXu-Bridge-Token 读本机环境变量 KAIXU_BRIDGE_TOKEN（随机 32 字节以上，桥接与桌面共享），Host 必须为 127.0.0.1:17881，原生请求省略 Origin，若有必须与上述源完全一致。不要发送 KaiXu 登录头或记录请求正文。每次操作生成新 UUID requestId。错误非 2xx 返回 {code,detail}，未扫码另有 state:"SCAN_REQUIRED"，在已授权的 NapCat 可见窗口扫码后刷新 status，不转发二维码。

| action | 输入（均另带 requestId） | 成功响应 |
| --- | --- | --- |
| status | 无 | {state:"READY",accountId,platform} |
| login（仅 QQ） | 无，仅用户点击后调用 | {state:"INTERACTIVE",loginUrl:"http://127.0.0.1:6099/webui/qq_login"}；端口取用户配置 KAIXU_NAPCAT_WEBUI_PORT，未配返回 SOURCE_NOT_CONFIGURED。桌面校验回环、固定路径、无参数后打开系统浏览器。用户在 NapCat 自己的授权页查看与刷新二维码，扫码后重新调用 status。禁止自动打开、转发登录参数、轮询提取二维码或以页面已打开推断登录成功 |
| groups | accountId，可选 query 字符串 | items 中有 groupId、groupName |
| members | accountId、groupId，可选 query 字符串 | items 中有 memberId、nickname、card、role、username、remark，后四项可空 |
| messages | accountId、groupId、memberIds（1–200 个不同字符串）、days（整数默认 7，1–90） | items 中有 messageId、senderId、senderName、occurredAt、text（本机预览，勾选并二次确认后可提交 content）、attachments |
| receive | 同 messages，另带 messageId、sourceAttachmentId、allowUiDownload（布尔默认 false） | {status:"VERIFIED",fileName,sizeBytes,sha256}，保存在本机配置接收目录，禁止传路径 |
| cancel | requestId 直接使用待取消操作的 ID | {cancelled:true}，已结束为 false |

groups/members/messages 另有可选 limit（默认 50，1–200）、cursor（续页原值）。统一 {items,hasMore,nextCursor}。ID 均为字符串。消息时间为上海带偏移 ISO 8601，窗口为上海当前时刻向前推 days 天至当前时刻。附件含 status（AVAILABLE、MISSING、EXPIRED 或 UNVERIFIED），入箱去掉 status。切号或切群立即 cancel、取消桌面协程并以账号/群/请求代次丢弃迟到回包。取消中操作 409 CANCELLED，既不改服务端 lastSuccessAt 也不撤权。接收失败用 409 FILE_MISSING、FILE_AMBIGUOUS、FILE_EXPIRED、FILE_INVALID、FILE_EXISTS。未配置 503 SOURCE_NOT_CONFIGURED，未登录/令牌失效 401 SOURCE_AUTH_FAILED，不可达/超时/5xx 503 SOURCE_UNAVAILABLE（无法连接时由桌面映射），授权只读能力受阻 503 SOURCE_BLOCKED。

## 接口与断言对照

[本机配置及快照格式](../services/api/src/kaixu_api/local_bridge/README.md) · [验证范围与未验项](../docs/04-testing/81-local-bridge.md)

边界按以下规则验收。

- C2 发现与抓取分别按整次操作、合并去重前对象数与解压后字节数累计。达到 500 或 4194304 即拒绝。
- B1 缺失或错误本机令牌为 401 SOURCE_AUTH_FAILED，非法 Host/Origin 为 403 FORBIDDEN，意外携带 Authorization 为 400 UNEXPECTED_AUTHORIZATION。均不得回显请求头值和正文。
- B2 不安全 Windows 文件名（含路径、保留名）为 409 FILE_INVALID，同名无法唯一核实为 409 FILE_AMBIGUOUS，取消或校验失败清理临时文件。
- I1 缺少字面量 true 的 confirmed、重复 messageId 或记录格式无效为 422 VALIDATION_FAILED。合法格式但时间窗或成员越界为 403 SOURCE_SCOPE_MISMATCH。原始 UTF-8 JSON 恰 2097152 字节且 200 条可接收。首次成功同事务更新 lastSuccessAt，同键同参重放须仍符合现有范围，返回原回执且不更新成功时间。
- 对有 memberIds 的 QQ/微信本机连接，上传 credential 或调用 :retrieve 分别返回 409 LOCAL_CREDENTIAL、LOCAL_SELECTION_REQUIRED，避免误走服务端网关。

| 编号 | 接口 | 必验 |
| --- | --- | --- |
| C1 | sources、courses | 无密钥回显，仅 hasCredential，空选课保存可发现不可抓取，省略保留，测试来源带凭据 409 TEST_CREDENTIAL，非本人和撤权拒绝 |
| C2 | courses、:retrieve、status | HTTPS 纯源白名单及同源分页、无 token 链接、去重；本体 401/403 失权，仅本体成功后 quizzes/announcements 403/404 降级；499/500 与 4 MiB 前一字节/等值，触达 SOURCE_LIMIT_EXCEEDED，不部分入箱 |
| B1 | 全部本机接口 | 仅回环，随机令牌、Host、Origin、只读动作白名单，四种异常逐一断言，无发送或隐式授权 |
| B2 | members、messages、receive、cancel | 搜索与分页、单多成员、上海 0/1/默认7/90/91 天，切群切号取消与迟到丢弃，缓存优先、唯一匹配、过期、大小/哈希、临时文件清理、原子无覆盖 |
| I1 | :ingest、candidates | 登录与本人、暂停/撤权、账号群成员范围、明确确认、同键重放/异参、版本与发送者、200/201 和 2 MiB 等值/超一字节、失败零写入 |
