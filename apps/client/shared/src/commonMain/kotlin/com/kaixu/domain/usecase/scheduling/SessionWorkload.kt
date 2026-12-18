package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.CalendarDate
import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.model.tasks.deadline

internal const val MINUTE = 60_000L

internal fun TaskDeadline.cutoff(zone: LocalZone): Long? = when (this) {
    TaskDeadline.None -> null
    is TaskDeadline.ExactTime -> epochMillis
    is TaskDeadline.DateOnly -> zone.startOfDayMillis(CalendarDate.plusDays(date, 1))
}

/** 排期覆盖量，以标为完成的计划时长计入已完成部分。实际专注时长由专注模块独立统计。 */
data class SessionWorkload(
    val estimateMinutes: Int?,
    val completedMinutes: Long,
    val scheduledMinutes: Long,
    val draftMinutes: Long,
    val elapsedMinutes: Long,
    val lateMinutes: Long,
    val personalMinutes: Int? = null,
) {
    /** 手动估时已经扣除了历史工作量。自动模式才根据任务总预估扣除已完成时段。 */
    val requiredMinutes get() = personalMinutes ?: estimateMinutes?.let { (it - completedMinutes).coerceAtLeast(0).toInt() }
    val planningTarget get() = personalMinutes ?: estimateMinutes
    val savedMinutes get() = (if (personalMinutes == null) completedMinutes else 0L) + scheduledMinutes
    val coveredMinutes get() = savedMinutes + draftMinutes
    val excessMinutes get() = planningTarget?.let { (coveredMinutes - it).coerceAtLeast(0) } ?: 0L
    val remainingMinutes get() = planningTarget?.let { (it - coveredMinutes).coerceAtLeast(0).toInt() }
}

internal fun List<WorkSession>.forPlanning(taskId: String, ownerId: String) = filter {
    it.taskId == taskId && it.ownerUserId == ownerId && it.detachedAt == null && it.status != WorkSessionStatus.CANCELLED
}

/** 概览与排期面板共用一套工时规则，概览只使用已经保存的本人时段。 */
fun Task.planningWorkload(sessions: List<WorkSession>, ownerId: String, now: Long, zone: LocalZone) =
    sessionWorkload(estimatedMinutes, sessions.forPlanning(id, ownerId), emptyList(), now, deadline.cutoff(zone),
        personalEstimate.minutes)

/** 合并同一任务的重叠区间，在整段求和后再换算成分钟。 */
private fun List<WorkSessionSlot>.coveredMinutes(): Long = coveredMillis() / MINUTE

internal fun List<WorkSessionSlot>.coveredMillis(): Long {
    var end = Long.MIN_VALUE
    var total = 0L
    for (slot in sortedBy { it.startsAt }) {
        val start = maxOf(end, slot.startsAt)
        if (slot.endsAt <= start) continue
        total += slot.endsAt - start
        end = slot.endsAt
    }
    return total
}

private fun WorkSessionSlot.clip(from: Long, until: Long): WorkSessionSlot? {
    val start = maxOf(startsAt, from)
    val end = minOf(endsAt, until)
    return if (start < end) WorkSessionSlot(start, end) else null
}

/** 全部日期的本人时段参与估算，翻页只改变本页候选空档。 */
internal fun sessionWorkload(
    estimate: Int?,
    sessions: List<WorkSession>,
    drafts: List<WorkSessionSlot>,
    now: Long,
    cutoff: Long?,
    personal: Int? = null,
): SessionWorkload {
    val done = mutableListOf<WorkSessionSlot>()
    val pending = mutableListOf<WorkSessionSlot>()
    for (session in sessions) {
        when (session.status) {
            WorkSessionStatus.COMPLETED -> done += WorkSessionSlot(session.startsAt, session.endsAt)
            WorkSessionStatus.PLANNED -> pending += WorkSessionSlot(session.startsAt, session.endsAt)
            WorkSessionStatus.CANCELLED -> Unit
        }
    }
    val until = cutoff ?: Long.MAX_VALUE
    val saved = done + pending.mapNotNull { it.clip(now, until) }
    val covered = saved + drafts.mapNotNull { it.clip(now, until) }
    val completed = done.coveredMinutes()
    val booked = saved.coveredMinutes()
    return SessionWorkload(
        estimateMinutes = estimate?.takeIf { it > 0 },
        personalMinutes = personal,
        completedMinutes = completed,
        scheduledMinutes = booked - completed,
        draftMinutes = covered.coveredMinutes() - booked,
        elapsedMinutes = pending.mapNotNull { it.clip(Long.MIN_VALUE, now) }.coveredMinutes(),
        lateMinutes = (pending + drafts).mapNotNull { it.clip(maxOf(now, until), Long.MAX_VALUE) }.coveredMinutes(),
    )
}
