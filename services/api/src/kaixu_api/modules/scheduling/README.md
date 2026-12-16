# scheduling 日程模块

负责固定事件（`fixed_event`）与本人工作时段（`work_session`）的读写、半开区间 `[startsAt, endsAt)` 重叠检测、截止超期提示及与同步命令/范围快照的衔接。

## 已实现端点（相对于 `/api/v1`）

- 固定事件：`GET/POST /events`、`GET/PATCH/DELETE /events/{eventId}`
- 本人工作时段（严格私有）：`GET/POST /work-sessions`、`PATCH/DELETE /work-sessions/{sessionId}`、`POST /work-sessions:check-conflicts`

## 隐私与时间约定

- 所有区间采用半开区间 `[startsAt, endsAt)`，相邻时段（如 `19:00–19:30` 与 `19:30–20:00`）不冲突。
- 仅日期截止任务按 `Asia/Shanghai` 当日结束判定超期（BR13）。
- `work_session` 仅本人可见可写，且仅进入 `me` 同步范围，永不出现在共享工作区快照或他人查询中。

## 个人时段的同步规则

服务端先升级到 `0013_private_session_state`。创建时省略 `isLocked` 表示未锁定，更新时省略则保留现值。旧客户端的创建命令和默认未锁定的创建命令使用相同的幂等摘要。

| 操作 | 桌面同步命令 | REST | 回读 |
| --- | --- | --- | --- |
| 调整时间、备注或锁定 | `WORK_SESSION_UPDATE` | PATCH | 只修改明确提供的字段 |
| 完成时段 | `WORK_SESSION_UPDATE` 携带 `{"action":"COMPLETE"}` | PATCH | 设置 `completedAt`，任务状态保持不变 |
| 取消时段 | `WORK_SESSION_DELETE` | DELETE | 设置 `cancelledAt`，可用 `includeCancelled=true` 查看 |
| 删除记录 | `WORK_SESSION_UPDATE` 携带 `{"action":"REMOVE"}` | PATCH | 设置 `deletedAt`，列表和冲突检测忽略该记录，本人快照保留删除标记 |

PATCH 请求体需要 `baseVersion`，同步命令将它放在载荷外。完成和删除均单独提交，不能同时编辑字段。已完成或取消的时段仍可删除。版本冲突时客户端保留本机草稿，用户核对后可采用账号版本。
