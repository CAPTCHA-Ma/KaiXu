# K10 固定事件同步对接

[产品规则](https://github.com/CAPTCHA-Ma/KaiXu/issues/79#issuecomment-7762352020) · [ADR-079](../../../docs/adr/ADR-079-fixed-event-sync.md) · [请求和响应](exchanges.json)

## 13 组脱敏样例

样例按请求顺序排列，使用本机 PostgreSQL 17.12、FastAPI 和合成账号。认证头、登录及注册请求未采集。将 request.idempotencyKey 用作 Idempotency-Key 请求头。替换成测试环境的工作区 ID 后再提交。

| 序号 | 可核对结果 |
| --- | --- |
| 1–3 | 上海周一 00:30 的规则，3 月 8 日改到 9 日 23:30 至 10 日 01:00，3 月 15 日取消。 |
| 4–7 | 在 3 月 8 日拆分，两种写入方式均拒绝，工作区 revision 保持 4。 |
| 8–9 | 同版本新端收到一条规则和两条例外，旧端只收到工作区。改期行先于父行返回。 |
| 10–13 | 独立事件没有例外，拆分后旧规则截止 3 月 7 日，版本为 2。新规则从 3 月 8 日开始，版本为 1。 |

## 客户端读取

- K10 的新客户端每页都在 `GET /api/v1/sync/pull` 传 `includeRecurring=true`。升级时清除旧游标，按账号和范围标记读取能力。即使服务端 revision 未变，也要从第一页重拉，等 `complete=true` 再一次性替换已同步记录，保留本地待提交项。切换模式沿用旧游标得到 `400 INVALID_CURSOR`，翻页期间范围变化得到 `409 SNAPSHOT_CHANGED`。
- K03 展开日历前先收齐 `FIXED_EVENT`。分页按行 ID 排序，例外可能先于父行出现。按 `(seriesId, originalDate)` 建索引，使用 Asia/Shanghai，ISO 星期为周一 1 到周日 7，`repeatUntil` 包含当天。先压制原课次，再按改期后的区间判断是否进入窗口。取消行只压制原课次，不显示、不提醒。区间左闭右开，跨午夜归属按原定开始日确定。
- K09 / #78 创建工作区事件时传 `workspaceId`，独立事件省略或传 `null`。账号例外须与父行同范围，其他归属返回 `VALIDATION_FAILED`，请明确提示用户。不要将例外重试成独立事件。此批不提供跨工作区移动或多课程导入的跨命令事务。
- 未传参数的旧版快照与 `GET /api/v1/events` 只含普通单次事件。事件列表开启参数后返回存储行，时间过滤针对该行起止时间。按日、周和工作区展开请用完整范围快照。

## 写入与回执

REST 新建事件用 `POST /api/v1/events`，请求体含 `id`。修改用 `PATCH /api/v1/events/{id}`，请求体含 `baseVersion`。删除用 `DELETE /api/v1/events/{id}?baseVersion=…`。写入均传 UUID 格式的 `Idempotency-Key`。同步写入用 `POST /api/v1/sync/push`，操作信封传 `operationId`、`entityId` 和更新或删除的 `baseVersion`。单条成功回执确认该实体的版本，完整记录从快照读取。

| 操作 | 输入和结果 |
| --- | --- |
| 新建规则 | `FIXED_EVENT_CREATE` 带标题、RFC 3339 起止时间、`repeatWeekdays` 和 `repeatUntil`。单次事件省略两项重复字段。 |
| 单次改期或取消 | 另建一条 `FIXED_EVENT_CREATE`，提供新的行 ID，带 `isOverride=true`、`seriesId`、`seriesVersion`、`originalDate`、标题、有效起止时间及 `isCancelled`。取消时按规则还原原定区间。父版本过期返回 `VERSION_CONFLICT`，同一课次已有例外返回 `OCCURRENCE_CONFLICT`。 |
| 编辑已有例外 | 对例外自己的 ID 和版本做 `FIXED_EVENT_UPDATE`，身份字段保持不变。取消传 `isCancelled=true`，保留最后一次有效起止时间。删除例外同样留下取消占位。删除完整系列才连同其例外一起软删。 |
| 修改本次及后续 | 一条 `FIXED_EVENT_UPDATE` 指向原系列，传原系列版本及 `splitFrom`、`nextSeriesId`、新起止时间。未提供的新字段继承原值。首课起修改用普通整条更新。后续拆分要求切分日是原有课次，新起点不得早于切分日且须符合新星期。成功时原系列截断到前一日，版本加一，新系列版本为 1。 |
| 已有例外 | 整条更新或拆分影响到已有例外时，REST 返回 409，同步返回 `REJECTED / SERIES_HAS_EXCEPTIONS` 和 `errors[].message`。保留本地草稿，提示仅改本次或先处理例外。失败只记录幂等回执，业务记录和范围版本不动。 |
| 提醒 | `reminderOffsetMinutes` 是 0 到 10080 的整数，0 表示开始时提醒。更新省略保留，显式 `null` 关闭。客户端应按最终课次和当前例外行的提醒配置调度。 |
| 版本和重试 | 同一命令原样重发复用回执。过期版本返回 `CONFLICT / VERSION_CONFLICT` 和 `currentVersion`。刷新后重新确认，用新操作 ID 发起新的修改。 |
