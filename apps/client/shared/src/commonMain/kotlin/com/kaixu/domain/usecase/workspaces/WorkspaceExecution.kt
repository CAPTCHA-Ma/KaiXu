package com.kaixu.domain.usecase.workspaces

import com.kaixu.core.platform.CalendarDate
import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.usecase.scheduling.SessionWorkload
import com.kaixu.domain.usecase.scheduling.WorkSessionSlot
import com.kaixu.domain.usecase.scheduling.coveredMillis
import com.kaixu.domain.usecase.scheduling.cutoff
import com.kaixu.domain.usecase.scheduling.planningWorkload

data class TaskPlan(val task: Task, val work: SessionWorkload, val cutoff: Long?) {
    val gapMinutes = work.remainingMinutes?.toLong() ?: 0L
}

data class ExecutionDay(
    val date: String,
    val sessions: List<WorkSession>,
    private val from: Long,
    private val until: Long,
) {
    // 明细与当天占用使用同一段时间，但点击管理仍使用完整的原始时段。
    fun portionOf(item: WorkSession) = WorkSessionSlot(maxOf(from, item.startsAt), minOf(until, item.endsAt))
    val busyMillis = sessions.map(::portionOf).coveredMillis()
}

/** 由一次本人工作区快照派生。任务估时、日历占用和已确认的专注分别计算，不能相互抵扣。 */
data class WorkspaceExecution(
    val nowMillis: Long,
    val plans: List<TaskPlan>,
    val days: List<ExecutionDay>,
    val upcoming: List<WorkSession>,
    val elapsed: List<WorkSession>,
    val completed: List<WorkSession>,
    val cancelled: List<WorkSession>,
    val overlapIds: Set<String>,
    val focusMillisBySession: Map<String, Long>,
) {
    val byTaskId = plans.associateBy { it.task.id }
    val gaps = plans.filter { it.gapMinutes > 0 }
    val unestimated = plans.filter { it.work.estimateMinutes == null }
    val remainingMinutes = gaps.sumOf { it.gapMinutes }
    val weekMillis = days.sumOf { it.busyMillis }
    val weekSessionCount = days.flatMap { it.sessions }.distinctBy { it.id }.size
    val sessionCount = completed.size + elapsed.size + upcoming.size
    val lateIds = upcoming.filter { it.endsAt > (byTaskId[it.taskId]?.cutoff ?: Long.MAX_VALUE) }
        .mapTo(mutableSetOf()) { it.id }
    val review = elapsed + upcoming.filter(::needsReview)
    val ready = upcoming.filterNot(::needsReview)
    val focusMillis = focusMillisBySession.values.sum()

    fun needsReview(session: WorkSession) = session.status == WorkSessionStatus.PLANNED &&
        (session.endsAt <= nowMillis || session.id in lateIds || session.id in overlapIds)
}

/** 输入的时段已按起点排序，并限定为当前工作区的本人记录，包含已取消时段的计时历史。 */
internal fun workspaceExecution(
    tasks: List<Task>,
    sessions: List<WorkSession>,
    focus: Map<String, Long>,
    ownerId: String,
    window: WorkspaceDeadlineWindow,
    zone: LocalZone,
): WorkspaceExecution {
    val now = window.nowMillis
    val byTask = sessions.groupBy { it.taskId }
    val plans = tasks.filter { it.status != TaskStatus.COMPLETED }.map {
        TaskPlan(it, it.planningWorkload(byTask[it.id].orEmpty(), ownerId, now, zone), it.deadline.cutoff(zone))
    }.sortedWith(compareBy<TaskPlan> { it.cutoff ?: Long.MAX_VALUE }.thenByDescending { it.work.remainingMinutes })
    val (elapsed, upcoming) = sessions.filter { it.status == WorkSessionStatus.PLANNED }.partition { it.endsAt <= now }
    val days = List(7) { offset ->
        val date = CalendarDate.plusDays(window.todayDate, offset.toLong())
        val start = maxOf(now, zone.startOfDayMillis(date))
        val end = zone.startOfDayMillis(CalendarDate.plusDays(date, 1))
        val items = upcoming.filter { it.startsAt < end && it.endsAt > start }
        ExecutionDay(date, items, start, end)
    }
    return WorkspaceExecution(
        nowMillis = now,
        plans = plans,
        days = days,
        upcoming = upcoming,
        elapsed = elapsed.sortedByDescending { it.endsAt },
        completed = sessions.filter { it.status == WorkSessionStatus.COMPLETED }.asReversed(),
        cancelled = sessions.filter { it.status == WorkSessionStatus.CANCELLED }.asReversed(),
        overlapIds = upcoming.overlappingIds(now),
        focusMillisBySession = buildMap {
            for (item in sessions) focus[item.id]?.takeIf { it > 0 }?.let { put(item.id, it) }
        },
    )
}

/** 保留结束最晚的前序时段，即可发现嵌套区间；已经过去的交叠无需重新处理。 */
private fun List<WorkSession>.overlappingIds(now: Long): Set<String> = buildSet {
    var latest: WorkSession? = null
    for (item in this@overlappingIds) {
        val previous = latest
        if (previous != null && maxOf(now, item.startsAt) < previous.endsAt) {
            add(previous.id)
            add(item.id)
        }
        if (previous == null || item.endsAt > previous.endsAt) latest = item
    }
}
