package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.CalendarDate
import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.scheduling.plannedDurationMillis
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.repository.WorkSessionRepository

private const val MINUTE = 60_000L

data class WorkSessionSlot(val startsAt: Long, val endsAt: Long) {
    init { require(endsAt > startsAt) }
    val minutes: Long get() = (endsAt - startsAt) / MINUTE
    fun overlaps(other: WorkSessionSlot) = startsAt < other.endsAt && other.startsAt < endsAt
}

data class DailyWorkWindow(val startMinute: Int = 480, val endMinute: Int = 1320) {
    init { require(startMinute in 0 until endMinute && endMinute <= 1440) { "请检查每日时间范围" } }
}

/** 一页日程只读取一次。调整时长、拆分、移动草稿只在这份快照上重新计算。 */
data class WorkSessionSuggestions(
    val task: Task,
    val fromDate: String,
    val durationMinutes: Int,
    val occupied: List<WorkSessionSlot>,
    val nowMillis: Long,
    val alreadyPlannedMinutes: Long,
    private val zone: LocalZone,
    val sameTaskSlots: List<WorkSessionSlot> = emptyList(),
) {
    val slots: List<WorkSessionSlot> get() = freeTime().fitSessions(durationMinutes)

    /** 对每日窗口减去日程与其他草稿的并集。半开区间向内取整到分钟，保留紧邻会议的零碎时间。 */
    fun freeTime(
        window: DailyWorkWindow = DailyWorkWindow(),
        reserved: List<WorkSessionSlot> = emptyList(),
        notBefore: Long = nowMillis,
    ): List<WorkSessionSlot> {
        val busy = (occupied + reserved).sortedBy { it.startsAt }
        val deadline = when (val due = task.deadline) {
            TaskDeadline.None -> Long.MAX_VALUE
            is TaskDeadline.ExactTime -> due.epochMillis
            is TaskDeadline.DateOnly -> zone.startOfDayMillis(CalendarDate.plusDays(due.date, 1))
        }
        val result = mutableListOf<WorkSessionSlot>()
        fun gap(start: Long, end: Long) {
            if (start >= end) return
            val first = start + (MINUTE - start.mod(MINUTE)) % MINUTE
            val last = end - end.mod(MINUTE)
            if (first < last) result += WorkSessionSlot(first, last)
        }
        for (offset in 0L..6L) {
            val date = CalendarDate.plusDays(fromDate, offset)
            val open = zone.atLocalDateTimeMillis(date, window.startMinute * MINUTE)
            val close = if (window.endMinute == 1440) zone.startOfDayMillis(CalendarDate.plusDays(date, 1))
                else zone.atLocalDateTimeMillis(date, window.endMinute * MINUTE)
            var cursor = maxOf(nowMillis, notBefore, open)
            val until = minOf(close, deadline)
            if (cursor >= until) continue
            for (block in busy) {
                if (block.startsAt >= until || cursor >= until) break
                if (block.endsAt <= cursor) continue
                gap(cursor, block.startsAt)
                cursor = maxOf(cursor, block.endsAt)
            }
            gap(cursor, until)
        }
        return result
    }
}

/** 每个连续空档提供一个最早可用起点，界面可在整个空档中选择任意分钟。 */
fun List<WorkSessionSlot>.fitSessions(minutes: Int): List<WorkSessionSlot> {
    require(minutes > 0) { "请选择有效时长" }
    return filter { it.minutes >= minutes }.map { WorkSessionSlot(it.startsAt, it.startsAt + minutes * MINUTE) }
}

/** 输入为 freeTime 返回的一周空档。优先均分成最少段，均分不可行时才利用零碎时间。 */
fun List<WorkSessionSlot>.splitSession(
    minutes: Int,
    maxMinutes: Int,
    breakMinutes: Int,
): List<WorkSessionSlot> {
    require(minutes > 0 && maxMinutes > 0 && breakMinutes >= 0)
    if (sumOf { it.minutes } < minutes) return emptyList()
    val result = mutableListOf<WorkSessionSlot>()
    var remaining = minutes
    var ready = first().startsAt
    for (window in this) {
        var cursor = maxOf(ready, window.startsAt)
        while (remaining > 0) {
            val parts = (remaining - 1) / maxMinutes + 1
            val length = (remaining - 1) / parts + 1
            val end = cursor + length * MINUTE
            if (end > window.endsAt) break
            result += WorkSessionSlot(cursor, end)
            remaining -= length
            if (remaining == 0) return result
            ready = end + breakMinutes * MINUTE
            cursor = ready
        }
    }

    // 休息可能跨过日程，抢占下个空档。按分钟反推每个起点之后最多还能排多久。
    val origin = first().startsAt
    val span = (last().endsAt - origin) / MINUTE
    require(span in 1L..8 * 1440L) { "请在当前周内拆分" }
    val room = IntArray(span.toInt())
    for (window in this) {
        val start = ((window.startsAt - origin) / MINUTE).toInt()
        val end = ((window.endsAt - origin) / MINUTE).toInt()
        for (i in start until end) room[i] = minOf(end - i, maxMinutes)
    }
    val best = IntArray(room.size + 1)
    fun after(i: Int, length: Int) = minOf(span, i + length + breakMinutes.toLong()).toInt()
    for (i in room.indices.reversed()) {
        val length = room[i]
        // 延长一段 n 分钟，后续可排时长最多减少 n 分钟，因此只需比较尽量排满和跳过。
        best[i] = if (length == 0) best[i + 1] else maxOf(best[i + 1], length + best[after(i, length)])
    }
    if (best[0] < minutes) return emptyList()
    result.clear()
    remaining = minutes
    var i = 0
    while (remaining > 0) {
        val length = minOf(remaining, room[i])
        if (length == 0 || length + best[after(i, length)] < remaining) {
            i++
            continue
        }
        result += WorkSessionSlot(origin + i * MINUTE, origin + (i + length) * MINUTE)
        remaining -= length
        i = after(i, length)
    }
    return result
}

/** 写入前仍由 create 在同一事务内复查最新任务、课次和时段。 */
class SuggestWorkSessionSlotsUseCase(
    private val repository: WorkSessionRepository,
    private val defaultZone: LocalZone = LocalZone.systemDefault(),
) {
    private val schedule = GetPersonalScheduleUseCase(repository)

    suspend operator fun invoke(
        taskId: String,
        nowMillis: Long,
        fromDate: String? = null,
        durationMinutes: Int? = null,
        zone: LocalZone = defaultZone,
        editing: WorkSession? = null,
    ): WorkSessionSuggestions {
        val (task, _) = repository.requirePlannableTask(taskId)
        val sessions = repository.listByTask(taskId)
            .filter { it.status != WorkSessionStatus.CANCELLED && it.ownerUserId == repository.ownerUserId }
        if (editing != null) {
            require(editing.taskId == taskId && editing.status == WorkSessionStatus.PLANNED &&
                editing.detachedAt == null && editing in sessions) { "时段已变更，请返回重新打开" }
        }
        val planned = sessions.filterNot { it == editing }.sumOf { it.plannedDurationMillis } / MINUTE
        val remaining = (task.estimatedMinutes ?: 0) - planned
        val minutes = durationMinutes ?: editing?.let { (it.plannedDurationMillis / MINUTE).coerceAtLeast(1).toInt() }
            ?: remaining.takeIf { it > 0 }?.toInt() ?: 60
        require(minutes > 0) { "请选择有效时长" }
        val date = fromDate ?: zone.localDateOf(nowMillis)
        require(CalendarDate.isValidDate(date)) { "请选择有效日期" }
        val personal = schedule(zone.startOfDayMillis(date), zone.startOfDayMillis(CalendarDate.plusDays(date, 7)), zone)
        val others = personal.workSessions.filterNot { it == editing }
        val busy = (personal.events.map { WorkSessionSlot(it.startsAt, it.endsAt) } +
            others.map { WorkSessionSlot(it.startsAt, it.endsAt) }).sortedBy { it.startsAt }
        val related = others.filter { it.taskId == taskId }.map { WorkSessionSlot(it.startsAt, it.endsAt) }
        return WorkSessionSuggestions(task, date, minutes, busy, nowMillis, planned, zone, related)
    }
}
