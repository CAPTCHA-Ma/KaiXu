package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.CalendarDate
import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.tasks.*

enum class WeekPace { EARLY, EVEN, FOCUS }

data class WeekRules(
    val date: String, val days: Int = 7, val from: Int = 9 * 60, val until: Int = 18 * 60,
    val block: Int = 45, val rest: Int = 10, val pace: WeekPace = WeekPace.EARLY,
    // Absence uses the common window. An explicitly empty day is a rest day.
    val availability: Map<String, List<TimeWindow>> = emptyMap(),
    // Automatic placement always uses windows. Only explicit edits may opt out.
    val allowOutsideHours: Boolean = false,
    val minBlock: Int = 25,
) {
    init {
        require(CalendarDate.isValidDate(date) && days in 1..14) { "请选择 1 至 14 天。" }
        require(from in 0..1439 && until in from + 1..1440) { "结束时间必须晚于开始时间。" }
        require(availability.keys.all { it in dates }) { "可用时间超出排期日期。" }
        availability.values.forEach { it.validateWindows() }
        require(minBlock in 5..240 && block in 5..240 && rest in 0..90) { "单段 5–240 分钟，休息 0–90 分钟。" }
        require(minBlock <= block) { "每段下限不能大于每段上限。" }
    }
    val dates get() = List(days) { CalendarDate.plusDays(date, it.toLong()) }
    fun windows(day: String) = availability[day] ?: listOf(TimeWindow(from, until))
    fun ranges(zone: LocalZone) = dates.flatMap { day -> windows(day).map { it.range(day, zone) } }
    val displayStart get() = dates.flatMap(::windows).minOfOrNull { it.from } ?: from
    val displayEnd get() = dates.flatMap(::windows).maxOfOrNull { it.until } ?: until
}

data class TimeWindow(val from: Int, val until: Int) {
    init {
        require(from in 0..1439 && until in from + 1..1440) { "结束时间必须晚于开始时间。" }
    }

    fun range(day: String, zone: LocalZone) = WeekRange(
        zone.atLocalDateTimeMillis(day, from * MINUTE),
        if (until == 1440) zone.startOfNextDayMillis(day) else zone.atLocalDateTimeMillis(day, until * MINUTE),
    )
}

internal fun List<TimeWindow>.validateWindows() {
    require(zipWithNext().all { (a, b) -> a.until <= b.from }) { "时段重叠，请调整起止时间。" }
}

/** Monday first. Only the recurring hours are stored, never tasks, dates or calendar contents. */
data class WeeklyRoutine(val days: List<List<TimeWindow>>) {
    init {
        require(days.size == 7 && days.any { it.isNotEmpty() }) { "每周作息至少需要一段可用时间。" }
        days.forEach { it.validateWindows() }
    }
    fun on(date: String): List<TimeWindow> = days[CalendarDate.isoWeekday(date) - 1]
}

data class WeekRange(val start: Long, val end: Long)
data class WeekInput(
    val owner: String, val tasks: List<Task>, val versions: Map<String, Pair<Long, Long?>?>,
    val sessions: List<WorkSession>, val events: List<ScheduleOccurrence>, val now: Long,
)

data class WeekGap(val load: SessionWorkload, val missing: Int?, val reason: String?)
data class WeekChange(val before: WorkSession?, val after: WorkSession?) {
    val session get() = requireNotNull(after ?: before)
    val label get() = when {
        before == null -> "新增"
        after == null -> "移除"
        before.startsAt != after.startsAt -> "移动"
        before.endsAt != after.endsAt -> "调时"
        before.isLocked != after.isLocked -> if (after.isLocked) "锁定" else "解锁"
        else -> "保留"
    }
}

fun weekChanges(before: List<WorkSession>, after: List<WorkSession>): List<WeekChange> {
    val old = before.associateBy { it.id }
    val new = after.associateBy { it.id }
    return (old.keys + new.keys).map { WeekChange(old[it], new[it]) }.sortedBy { it.session.startsAt }
}

/** Existing sessions remain protected unless explicitly edited or removed in the review. */
data class WeeklyPlan(
    val input: WeekInput, val rules: WeekRules, val zone: LocalZone,
    val proposed: List<WorkSession> = emptyList(), val edits: Map<String, WorkSession?> = emptyMap(),
    val suppressedMinutes: Map<String, Int> = emptyMap(),
) {
    val existing get() = input.sessions.mapNotNull { if (it.id in edits) edits[it.id] else it }
    val changes get() = weekChanges(input.sessions, existing + proposed).filter { it.before != it.after }
    val visible get() = (existing + proposed).filter {
        it.endsAt > zone.startOfDayMillis(rules.date) &&
            it.startsAt < zone.startOfNextDayMillis(rules.dates.last()) && it.status != WorkSessionStatus.CANCELLED
    }.sortedBy { it.startsAt }

    fun change(slot: WorkSession, next: WorkSession?): WeeklyPlan {
        require(next == null || next.id == slot.id && next.taskId == slot.taskId)
        require(!slot.isLocked || next == slot.copy(isLocked = false)) { "请先解锁再调整。" }
        if (slot in proposed) {
            val nextSuppressed = if (next == null && slot.taskId != null) {
                val removedMinutes = ((slot.endsAt - slot.startsAt) / MINUTE).toInt().coerceAtLeast(0)
                if (removedMinutes > 0) {
                    suppressedMinutes + (slot.taskId to ((suppressedMinutes[slot.taskId] ?: 0) + removedMinutes))
                } else suppressedMinutes
            } else suppressedMinutes
            return copy(
                proposed = proposed.mapNotNull { if (it.id == slot.id) next else it },
                suppressedMinutes = nextSuppressed,
            )
        }
        require(slot in existing && slot.taskId in input.tasks.map { it.id } &&
            slot.status == WorkSessionStatus.PLANNED && slot.startsAt >= input.now && slot.detachedAt == null)
        val original = input.sessions.single { it.id == slot.id }
        require(!original.isLocked || next != null && (next == original || !next.isLocked)) {
            "原计划已锁定，请先保存解锁。"
        }
        return copy(edits = if (next == original) edits - slot.id else edits + (slot.id to next))
    }

    fun workload(task: Task): WeekGap {
        val load = sessionWorkload(task.estimatedMinutes, existing.forPlanning(task.id, input.owner),
            proposed.forPlanning(task.id, input.owner).map { WorkSessionSlot(it.startsAt, it.endsAt) },
            input.now, task.deadline.cutoff(zone), task.personalEstimate.minutes)
        val missing = load.remainingMinutes
        val deadline = task.deadline.cutoff(zone)
        val reason = when {
            missing == null -> "请先填写预估"
            missing == 0 -> null
            !task.blockedNote.isNullOrBlank() -> "任务受阻，先处理依赖"
            rules.dates.all { rules.windows(it).isEmpty() } -> "全为休息日，请添加可用时间"
            deadline != null && deadline <= maxOf(input.now, rules.ranges(zone).first().start) -> "截止前已无可用时间"
            proposed.size >= 100 -> "已达单批 100 段，请分批安排"
            else -> capacityReason(task, missing)
        }
        return WeekGap(load, missing, reason)
    }

    private data class StageWindow(val stage: TaskStage?, val quota: Int, val earliest: Long, val latest: Long)

    private fun stageWindows(task: Task, need: Int, bookings: List<WorkSession>, first: Long): List<StageWindow> {
        val active = task.stages.filter { it.status != TaskStatus.COMPLETED }
        val work = bookings.filter { it.isEffectiveForStage(task.id, input.now) }
        val bookedByStage = task.bookedStageMinutes(work, input.now)
        val explicit = task.stages.any { it.dependsOn.isNotEmpty() }
        val budgets = active.map { stage ->
            val booked = bookedByStage[stage.id] ?: 0
            when {
                stage.estimatedMinutes != null -> (stage.estimatedMinutes - booked).coerceAtLeast(0)
                !explicit -> need
                booked > 0 -> 0
                else -> minOf(need, rules.block)
            }
        }
        if (explicit && budgets.any { it > 0 }) {
            val remaining = active.mapIndexed { i, stage -> stage.id to budgets[i] }.toMap()
            val deps = task.stages.prerequisites(skipCompleted = true)
            return active.mapNotNull { stage ->
                val prior = deps.getValue(stage.id)
                val minutes = remaining.getValue(stage.id)
                if (minutes == 0 || prior.any { (remaining[it] ?: 0) > 0 }) return@mapNotNull null
                val earliest = work
                    .filter { s -> s.linkedStageIds().any { it in prior } }
                    .maxOfOrNull { it.endsAt } ?: first
                val latest = work
                    .filter { s ->
                        val ids = s.linkedStageIds()
                        stage.id !in ids && ids.any { stage.id in deps[it].orEmpty() }
                    }
                    .minOfOrNull { it.startsAt }
                StageWindow(stage, minOf(need, minutes), earliest, latest ?: Long.MAX_VALUE)
            }
        }
        val index = budgets.indexOfFirst { it > 0 }
        val stage = active.getOrNull(index)
        val quota = minOf(need, budgets.getOrNull(index) ?: need)
        val priorIds = (if (index < 0) active else active.take(index)).mapTo(mutableSetOf()) { it.id }
        val earliest = work
            .filter { s -> s.linkedStageIds().any { it in priorIds } }
            .maxOfOrNull { it.endsAt } ?: first
        val laterIds = if (index < 0) emptySet() else active.drop(index + 1).mapTo(mutableSetOf()) { it.id }
        val latest = if (stage == null || laterIds.isEmpty()) Long.MAX_VALUE else work
            .filter { s ->
                if (s.status != WorkSessionStatus.PLANNED) return@filter false
                val ids = s.linkedStageIds()
                stage.id !in ids && ids.any { it in laterIds }
            }
            .minOfOrNull { it.startsAt } ?: Long.MAX_VALUE
        return listOf(StageWindow(stage, quota, earliest, latest))
    }

    private fun capacityReason(task: Task, missing: Int): String {
        val first = ((input.now / (5 * MINUTE)) + 1) * 5 * MINUTE
        val cutoff = task.deadline.cutoff(zone) ?: Long.MAX_VALUE
        val bookings = (existing + proposed).filter { it.status != WorkSessionStatus.CANCELLED }
        val step = stageWindows(task, missing, bookings, first).firstOrNull() ?: return "请检查阶段依赖"
        val minLength = minOf(step.quota, rules.block, if (rules.pace == WeekPace.FOCUS) rules.block else rules.minBlock) * MINUTE
        val rest = rules.rest * MINUTE
        val fixed = input.events.map { WeekRange(it.startsAt, it.endsAt) }
        val ranges = rules.ranges(zone)
        // Only attribute a shortage to a lock if taking it out actually opens a usable gap.
        fun longest(ignoreLocks: Boolean = false, stages: Boolean = true): Long {
            val busy = (fixed + bookings.filterNot { ignoreLocks && it.isLocked && it.status == WorkSessionStatus.PLANNED }
                .map { WeekRange(it.startsAt - rest, it.endsAt + rest) }).sortedBy { it.start }
            return ranges.maxOf { window ->
                var cursor = maxOf(window.start, if (stages) step.earliest else first, first)
                val end = minOf(window.end, cutoff, if (stages) step.latest else Long.MAX_VALUE)
                var gap = 0L
                for (block in busy) {
                    if (block.start >= end || cursor >= end) break
                    gap = maxOf(gap, block.start - cursor)
                    cursor = maxOf(cursor, block.end)
                }
                maxOf(gap, end - cursor)
            }
        }
        val gap = longest()
        return when {
            gap >= minLength -> "有可用时间，可重新计算"
            longest(stages = false) >= minLength -> "阶段顺序受限，调整前后阶段"
            longest(ignoreLocks = true) >= minLength -> "锁定时段占用，试解锁调整"
            gap > 0 -> "连续空档不足，试缩短单段或休息"
            cutoff <= zone.startOfNextDayMillis(rules.dates.last()) -> "截止前容量不足，试提前开始"
            else -> "可用时间不足，试延长排期"
        }
    }

    fun hoursWarning(slot: WorkSession): String? {
        val date = zone.localDateOf(slot.startsAt)
        val windows = rules.windows(date)
        if (windows.isEmpty()) return "当天为休息日"
        if (windows.none {
                val range = it.range(date, zone)
                slot.startsAt >= range.start && slot.endsAt <= range.end
            }) return "超出可用时间"
        return null
    }

    private fun eventConflict(slot: WorkSession, compact: Boolean): String? =
        input.events.firstOrNull { it.startsAt < slot.endsAt && it.endsAt > slot.startsAt }?.let {
            if (compact) "与日程冲突" else "与「${it.title}」冲突"
        }

    private fun sessionOverlapOrShortBreak(slot: WorkSession): Pair<Boolean, Boolean> {
        val rest = rules.rest * MINUTE
        var overlapped = false
        var shortBreak = false
        for (other in existing + proposed) {
            if (other.id == slot.id || other.status == WorkSessionStatus.CANCELLED) continue
            if (other.startsAt < slot.endsAt && other.endsAt > slot.startsAt) {
                overlapped = true
                break
            }
            if (other.startsAt < slot.endsAt + rest && other.endsAt + rest > slot.startsAt) {
                shortBreak = true
            }
        }
        return overlapped to shortBreak
    }

    fun overlapWarning(slot: WorkSession, compact: Boolean = false): String? {
        eventConflict(slot, compact)?.let { return it }
        val (overlapped, shortBreak) = sessionOverlapOrShortBreak(slot)
        if (overlapped) return "时段重叠"
        if (shortBreak) return "需间隔 ${rules.rest} 分钟"
        return null
    }

    fun warning(slot: WorkSession, compact: Boolean = false): String? {
        eventConflict(slot, compact)?.let { return it }
        val (overlapped, shortBreak) = sessionOverlapOrShortBreak(slot)
        if (overlapped) return "时段重叠"
        hoursWarning(slot)?.let { return it }
        if (shortBreak) return "需间隔 ${rules.rest} 分钟"
        return null
    }

    fun problem(slot: WorkSession, compact: Boolean = false): String? {
        val task = input.tasks.find { it.id == slot.taskId } ?: return "任务已不可用"
        val date = zone.localDateOf(slot.startsAt)
        if (slot.endsAt <= slot.startsAt || slot.startsAt < input.now) return "时间已过或无效"
        if (date !in rules.dates) return "超出排期日期"
        if (slot.endsAt > zone.startOfNextDayMillis(date)) return "时段不能跨天"
        if (!rules.allowOutsideHours) hoursWarning(slot)?.let { return it }
        if (slot.endsAt > (task.deadline.cutoff(zone) ?: Long.MAX_VALUE)) return "晚于截止时间"
        if (!task.blockedNote.isNullOrBlank()) return "任务受阻"
        val stageIds = slot.linkedStageIds()
        val stageById = task.stages.associateBy { it.id }
        if (stageIds.any { id -> val stage = stageById[id]; stage == null || stage.status == TaskStatus.COMPLETED }) {
            return "阶段已变化"
        }
        if (stageIds.isNotEmpty() && task.stages.any { it.dependsOn.isNotEmpty() }) {
            val deps = task.stages.prerequisites(skipCompleted = true)
            // 侧栏还未提交时，旧时段不能继续抵扣前置阶段的工时。
            val work = (existing + proposed).filter {
                it.id != slot.id && it.taskId == task.id && it.status != WorkSessionStatus.CANCELLED
            }
            val bookedByStage = task.bookedStageMinutes(work + slot, input.now)
            val slotStageSet = stageIds.toSet()
            val allPriors = stageIds.flatMap { deps[it].orEmpty() }.toSet() - slotStageSet
            for (prior in allPriors) {
                val priorSessions = work.filter {
                    it.isEffectiveForStage(task.id, input.now) && prior in it.linkedStageIds()
                }
                val required = stageById.getValue(prior).estimatedMinutes ?: 1
                val bookedMinutes = bookedByStage[prior] ?: 0
                if (priorSessions.any { it.endsAt > slot.startsAt } || bookedMinutes < required) {
                    return "请先安排前置阶段"
                }
            }
            if (work.any { other ->
                    val otherIds = other.linkedStageIds()
                    other.startsAt < slot.endsAt && slotStageSet.any { stageId ->
                        stageId !in otherIds && otherIds.any { succ -> stageId in deps[succ].orEmpty() }
                    }
                }) return "晚于后续阶段"
            return null
        }
        if (stageIds.isNotEmpty()) {
            val indexById = task.stages.mapIndexed { idx, s -> s.id to idx }.toMap()
            val indices = stageIds.map { indexById.getValue(it) }
            val minIndex = indices.min()
            val plannedPeers = (existing + proposed).filter {
                it.id != slot.id && it.taskId == task.id && it.status == WorkSessionStatus.PLANNED
            }
            if (plannedPeers.any { other ->
                    val otherIndices = other.linkedStageIds().mapNotNull(indexById::get)
                    otherIndices.any { it < minIndex } && other.endsAt > slot.startsAt
                }) return "请先安排前置阶段"
            if (plannedPeers.any { other ->
                    val otherIndices = other.linkedStageIds().mapNotNull(indexById::get)
                    other.startsAt < slot.endsAt && indices.any { idx ->
                        idx !in otherIndices && otherIndices.any { it > idx }
                    }
                }) return if (compact) "晚于后续阶段" else "不能晚于后续阶段，请一并调整"
        }
        return null
    }

    // Newly arrived events can collide with protected plans. Keep those warnings
    // separate from validation of the edits the user actually intends to save.
    fun lockWarnings(): Map<String, String> = visible.filter {
        it.isLocked && it.status == WorkSessionStatus.PLANNED && it in existing
    }.mapNotNull { slot ->
        val event = input.events.firstOrNull { it.startsAt < slot.endsAt && it.endsAt > slot.startsAt }
        val other = existing.any { it.id != slot.id && it.status != WorkSessionStatus.CANCELLED &&
            it.startsAt < slot.endsAt && it.endsAt > slot.startsAt }
        when {
            event != null -> slot.id to "原计划与「${event.title}」冲突，可保留或解锁调整"
            other -> slot.id to "原计划与其他时段重叠，可保留或解锁调整"
            else -> null
        }
    }.toMap()

    fun timedEdits() = edits.values.filterNotNull().filter { slot ->
        input.sessions.none { it.id == slot.id && it.startsAt == slot.startsAt && it.endsAt == slot.endsAt }
    }

    fun violations() = (proposed + timedEdits()).mapNotNull { slot ->
        problem(slot)?.let { slot.id to it }
    }.toMap()

    fun recalculate(): WeeklyPlan {
        val (preferred, missing) = allocate(compact = false)
        if (missing.values.none { it > 0 } || preferred.proposed.none { !it.isLocked }) return preferred
        // A late start can strand minutes in small gaps. Recover them only if no task
        // loses coverage. Both passes respect the same locks, deadlines and rest.
        val (compact, remaining) = allocate(compact = true)
        return if (remaining != missing && remaining.all { (task, minutes) -> minutes <= missing.getValue(task) })
            compact else preferred
    }

    private fun allocate(compact: Boolean): Pair<WeeklyPlan, Map<Task, Int>> {
        val result = proposed.filter { it.isLocked }.toMutableList()
        val pool = proposed.filterNot { it.isLocked }.toMutableList()
        val used = (proposed + input.sessions).mapTo(mutableSetOf()) { it.id }
        var serial = 0
        fun nextId(task: Task): String {
            val prior = pool.firstOrNull { it.taskId == task.id }
            if (prior != null) { pool.remove(prior); return prior.id }
            while (!used.add("draft-${++serial}")) continue
            return "draft-$serial"
        }

        val saved = existing
        val rest = rules.rest * MINUTE
        val busy = input.events.map { WeekRange(it.startsAt, it.endsAt) }.toMutableList()
        fun occupy(slot: WorkSession) {
            busy += WeekRange(slot.startsAt - rest, slot.endsAt + rest)
        }
        val targets = input.tasks.sortedWith(compareBy<Task> { it.deadline.cutoff(zone) ?: Long.MAX_VALUE }
            .thenByDescending { it.priority.ordinal }.thenBy { it.id })
        val remaining = targets.associateWith { task ->
            if (!task.blockedNote.isNullOrBlank()) 0
            else {
                val need = task.planningWorkload(saved + result, input.owner, input.now, zone).remainingMinutes ?: 0
                (need - (suppressedMinutes[task.id] ?: 0)).coerceAtLeast(0)
            }
        }.toMutableMap()
        val placement = WeeklyPlacement(rules, zone, remaining.values.sumOf { it.toLong() })
        val commitments = (saved + result).filter { it.status != WorkSessionStatus.CANCELLED }
        placement.includeExisting(busy, commitments)
        commitments.forEach(::occupy)
        // Leave time to review a plan that starts today, even at an exact minute boundary.
        val first = ((input.now / (5 * MINUTE)) + 1) * 5 * MINUTE
        while (result.size < 100) {
            busy.sortBy { it.start }
            var placed = false
            val ordered = if (rules.pace == WeekPace.EVEN) targets.sortedWith(
                compareBy<Task> { it.deadline.cutoff(zone) ?: Long.MAX_VALUE }
                    .thenBy { task -> result.count { it.taskId == task.id } }) else targets
            for (task in ordered) {
                val need = remaining.getValue(task)
                if (need <= 0) continue
                val (stage, chosen) = stageWindows(task, need, saved + result, first)
                    .mapNotNull { (stage, quota, earliest, latest) ->
                        placement.choose(
                            busy, maxOf(first, earliest), minOf(latest, task.deadline.cutoff(zone) ?: Long.MAX_VALUE),
                            quota, task.id, result.lastOrNull { it.taskId == task.id }?.endsAt, compact,
                        )?.let { stage to it }
                    }.minByOrNull { it.second.start } ?: continue
                val refs = stageRefs(stage?.id)
                val slot = WorkSession(
                    id = nextId(task),
                    taskId = task.id,
                    startsAt = chosen.start,
                    endsAt = chosen.end,
                    ownerUserId = input.owner,
                    stageId = stage?.id,
                    milestones = refs,
                )
                result += slot
                occupy(slot)
                placement.include(slot)
                remaining[task] = need - ((slot.endsAt - slot.startsAt) / MINUTE).toInt()
                placed = true
                break
            }
            if (!placed) break
        }
        return copy(proposed = result.sortedBy { it.startsAt }) to remaining
    }
}
