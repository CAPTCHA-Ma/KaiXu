# scheduling 日程模块

负责固定事件（`fixed_event`）与本人工作时段（`work_session`）的读写、半开区间 `[startsAt, endsAt)` 重叠检测、截止超期提示及与同步命令/范围快照的衔接。

## 已实现端点（相对于 `/api/v1`）

- 固定事件：`GET/POST /events`、`GET/PATCH/DELETE /events/{eventId}`
- 本人工作时段（严格私有）：`GET/POST /work-sessions`、`PATCH/DELETE /work-sessions/{sessionId}`、`POST /work-sessions:check-conflicts`

## 隐私与时间约定

- 所有区间采用半开区间 `[startsAt, endsAt)`，相邻时段（如 `19:00–19:30` 与 `19:30–20:00`）不冲突。
- 仅日期截止任务按 `Asia/Shanghai` 当日结束判定超期（BR13）。
- `work_session` 仅本人可见可写，且仅进入 `me` 同步范围，永不出现在共享工作区快照或他人查询中。
