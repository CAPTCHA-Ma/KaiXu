package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.CalendarDate
import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.scheduling.bookedStageMinutes
import com.kaixu.domain.model.scheduling.isEffectiveForStage
import com.kaixu.domain.model.scheduling.linkedStageIds
import com.kaixu.domain.model.scheduling.plannedDurationMillis
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.prerequisites
import com.kaixu.domain.usecase.tasks.canEditTask
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.repository.WorkSessionRepository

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
    private val taskSessions: List<WorkSession>,
    private val zone: LocalZone,
    val sameTaskSlots: List<WorkSessionSlot> = emptyList(),
    val canEditEstimate: Boolean = false,
    val sharedProjectName: String? = null,
) {
    val deadlineMillis = task.deadline.cutoff(zone)
    val pageEndMillis = zone.startOfDayMillis(CalendarDate.plusDays(fromDate, 7))
    val alreadyPlannedMinutes get() = workload().savedMinutes

    fun workload(drafts: List<WorkSessionSlot> = emptyList()) =
        sessionWorkload(task.estimatedMinutes, taskSessions, drafts, nowMillis, deadlineMillis, task.personalEstimate.minutes)

    fun bookedStageMinutes(stageId: String): Int =
        task.bookedStageMinutes(taskSessions, nowMillis)[stageId] ?: 0

    fun stageSuggestedDuration(stage: TaskStage): Int {
        val booked = bookedStageMinutes(stage.id)
        val estimated = stage.estimatedMinutes
        return if (estimated != null) {
            val remaining = estimated - booked
            if (remaining > 0) remaining.coerceAtLeast(15) else minOf(estimated, 60).coerceAtLeast(1)
        } else {
            durationMinutes.takeIf { it > 0 } ?: 60
        }
    }

    fun stageEarliestStart(stage: TaskStage): Long {
        if (stage.dependsOn.isEmpty()) return nowMillis
        val prior = task.stages.prerequisites(skipCompleted = true)[stage.id].orEmpty()
        if (prior.isEmpty()) return nowMillis
        val priorLatestEnd = taskSessions
            .asSequence()
            .filter { it.isEffectiveForStage(task.id, nowMillis) }
            .filter { session -> session.linkedStageIds().any { it in prior } }
            .maxOfOrNull { it.endsAt }
        return maxOf(nowMillis, priorLatestEnd ?: nowMillis)
    }

    fun allocate(
        minutes: Int,
        maxMinutes: Int,
        breakMinutes: Int,
        pace: SessionPace,
        window: DailyWorkWindow = DailyWorkWindow(),
        reserved: List<WorkSessionSlot> = emptyList(),
        notBefore: Long = nowMillis,
    ): SessionAllocation {
        require(minutes > 0 && maxMinutes > 0 && breakMinutes >= 0)
        // 同任务的既有时段和保留草稿也要留出休息，其他日程只占用自身区间。
        val rest = breakMinutes * MINUTE
        val buffered = (reserved + taskSessions.filter { it.status == WorkSessionStatus.PLANNED }
            .map { WorkSessionSlot(it.startsAt, it.endsAt) }).map {
            WorkSessionSlot(it.startsAt - rest, it.endsAt + rest)
        }
        return freeTime(window, buffered, notBefore).allocateSessions(minutes, maxMinutes, breakMinutes, pace, zone)
    }

    val slots: List<WorkSessionSlot> get() =
        if (durationMinutes == 0) emptyList() else freeTime().fitSessions(durationMinutes)

    /** 对每日窗口减去日程与其他草稿的并集。半开区间向内取整到分钟，保留紧邻会议的零碎时间。 */
    fun freeTime(
        window: DailyWorkWindow = DailyWorkWindow(),
        reserved: List<WorkSessionSlot> = emptyList(),
        notBefore: Long = nowMillis,
    ): List<WorkSessionSlot> {
        val busy = (occupied + reserved).sortedBy { it.startsAt }
        val deadline = deadlineMillis ?: Long.MAX_VALUE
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
        val (task, workspace) = repository.requirePlannableTask(taskId, editing)
        val sessions = repository.listByTask(taskId).forPlanning(taskId, repository.ownerUserId)
        if (editing != null) {
            require(editing.taskId == taskId && editing.status == WorkSessionStatus.PLANNED &&
                editing.detachedAt == null && editing in sessions) { "时段已变更，请返回重新打开" }
        }
        val saved = sessions.filterNot { it == editing }
        val workload = sessionWorkload(task.estimatedMinutes, saved, emptyList(), nowMillis, task.deadline.cutoff(zone),
            task.personalEstimate.minutes)
        require(durationMinutes == null || durationMinutes > 0) { "请选择有效时长" }
        val minutes = durationMinutes ?: editing?.let { (it.plannedDurationMillis / MINUTE).coerceAtLeast(1).toInt() }
            ?: workload.remainingMinutes?.takeIf { it > 0 || workload.personalMinutes != null } ?: 60
        val date = fromDate ?: zone.localDateOf(nowMillis)
        require(CalendarDate.isValidDate(date)) { "请选择有效日期" }
        val personal = schedule(zone.startOfDayMillis(date), zone.startOfDayMillis(CalendarDate.plusDays(date, 7)), zone)
        val others = personal.workSessions.filterNot { it == editing }
        val busy = (personal.events.map { WorkSessionSlot(it.startsAt, it.endsAt) } +
            others.map { WorkSessionSlot(it.startsAt, it.endsAt) }).sortedBy { it.startsAt }
        val related = others.filter { it.taskId == taskId }.map { WorkSessionSlot(it.startsAt, it.endsAt) }
        return WorkSessionSuggestions(task, date, minutes, busy, nowMillis, saved, zone, related,
            sharedProjectName = workspace?.takeIf { it.visibility == "SHARED" }?.name,
            canEditEstimate = repository.supportsEstimateUpdates && canEditTask(task, repository.ownerUserId, workspace))
    }
}
