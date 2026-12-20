package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.repository.WorkSessionRepository
import com.kaixu.domain.repository.WorkSessionWriteScope

class WeeklyPlanning(private val repository: WorkSessionRepository) {
    suspend fun preview(
        ids: Set<String>, rules: WeekRules, now: Long, zone: LocalZone, previous: WeeklyPlan? = null,
    ): WeeklyPlan {
        // An empty period still previews existing commitments. Applying an empty change set is forbidden.
        require(ids.size <= 50) { "最多选择 50 项任务。" }
        val input = repository.writeTransaction { snapshot(ids, rules, now, zone) }
        require(previous == null || previous.input.owner == input.owner)
        val protected = previous?.proposed.orEmpty().filter { it.isLocked }
        require(protected.all { it.taskId in ids }) { "移除任务前，请先解锁它的草案时段。" }
        require(protected.all { zone.localDateOf(it.startsAt) in rules.dates }) {
            "切换日期前，请先解锁范围外的草案时段。"
        }
        val edits = previous?.edits.orEmpty()
        for (id in edits.keys) {
            val before = previous?.input?.sessions?.singleOrNull { it.id == id }
            require(before != null && before.taskId in ids && before in input.sessions) {
                "原计划已变更，请先撤销相关调整再重算。"
            }
            val after = edits[id]
            require(zone.localDateOf(before.startsAt) in rules.dates &&
                (after == null || zone.localDateOf(after.startsAt) in rules.dates)) {
                "日期范围外有未保存的调整，请先核对或撤销。"
            }
        }
        val retainedSuppressed = previous?.suppressedMinutes.orEmpty().filterKeys { it in ids }
        return WeeklyPlan(
            input, rules, zone,
            previous?.proposed.orEmpty().filter { it.taskId in ids },
            edits,
            retainedSuppressed,
        ).recalculate()
    }

    private suspend fun WorkSessionWriteScope.snapshot(
        ids: Set<String>, rules: WeekRules, now: Long, zone: LocalZone,
    ): WeekInput {
        val tasks = ids.sorted().map { requirePlannableTask(it).first }
        val start = zone.startOfDayMillis(rules.date)
        val end = zone.startOfNextDayMillis(rules.dates.last())
        val sessions = (listInRange(start - rules.rest * MINUTE, end + rules.rest * MINUTE) +
            tasks.flatMap { listByTask(it.id) }).filter { it.ownerUserId == ownerUserId }
            .distinctBy { it.id }.sortedBy { it.id }
        return WeekInput(ownerUserId, tasks, tasks.associate { it.id to planningVersion(it.id) }, sessions,
            Recurrence.expand(listAllFixedEvents(), listFixedEventOverridesIncludingDeleted(), start, end, zone)
                .sortedWith(compareBy({ it.startsAt }, { it.eventId })), now)
    }

    suspend fun apply(plan: WeeklyPlan, now: Long) = repository.writeTransaction {
        val ids = plan.input.tasks.mapTo(mutableSetOf(), Task::id)
        require(plan.changes.size in 1..100) { "每批请选择 1 至 100 项变更。" }
        require(snapshot(ids, plan.rules, plan.input.now, plan.zone) == plan.input) {
            "任务或日程已变化，请重新计算并核对差异。"
        }
        require(plan.violations().isEmpty()) { "请先处理草案中的冲突。" }
        for ((id, next) in plan.edits) {
            val old = requireNotNull(findById(id))
            require(old in plan.input.sessions && old.taskId in ids && old.startsAt >= now)
            requireEditableSession(old)
            require(!old.isLocked || next != null && !next.isLocked) { "请先明确解锁原计划。" }
            require(next == null || next == old.copy(startsAt = next.startsAt, endsAt = next.endsAt,
                isLocked = next.isLocked)) { "调整不能改变原计划身份。" }
            require(listFocusSessions(id).isEmpty()) { "已有专注记录的时段不可批量调整。" }
        }
        val additions = plan.proposed.map { slot ->
            require(slot.taskId in ids && slot.ownerUserId == ownerUserId && slot.status == WorkSessionStatus.PLANNED)
            slot.copy(id = newSchedulingId())
        }
        val proposed = additions + plan.timedEdits()
        require(proposed.all { it.startsAt >= now }) { "时间已过，请重新计算。" }
        // Exclude exactly the originals being replaced. The checker sees the whole final batch.
        val reviewScope = object : WorkSessionWriteScope by this {
            override suspend fun listInRange(start: Long, end: Long) =
                this@writeTransaction.listInRange(start, end).filterNot { it.id in plan.edits }
        }
        val review = WorkSessionConflictChecker.review(reviewScope, proposed, targetKey = "weekly", zone = plan.zone)
        require(review.deadlineWarnings.isEmpty()) { "发现新的冲突或超期，请重新核对。" }
        val conflictedIds = review.conflicts.flatMapTo(hashSetOf()) { it.proposedSessionIds }
        plan.edits.forEach { (id, next) ->
            check(if (next == null) removeSessionById(id) else
                replaceSession(if (next in plan.timedEdits()) next.copy(overlapConfirmed = id in conflictedIds) else next))
        }
        check(insertSessions(additions.map { it.copy(overlapConfirmed = it.id in conflictedIds) }).size == additions.size)
        plan.changes.size
    }
}
