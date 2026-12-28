package com.kaixu.domain.usecase.scheduling

import com.kaixu.domain.model.scheduling.resolveMilestones
import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.Recurrence
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionConflictItem
import com.kaixu.domain.model.scheduling.WorkSessionConflictKind
import com.kaixu.domain.model.scheduling.WorkSessionDeadlineWarning
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.repository.WorkSessionWriteScope
import com.kaixu.domain.validation.scheduling.SchedulingInput

/**
 * 在写事务内对候选个人工作时段执行统一冲突与超截止审查：
 * 1. 使用 [Recurrence.expand] 按 [zone] 展开本人和共享项目可见的固定事件（含每周重复、跨零点回溯、改期例外与已取消占位）；
 * 2. 检查本人非取消个人工作时段重叠（排除 [excludeIds]），回填关联任务标题；
 * 3. 检查批量候选时段内部两两重叠；
 * 4. 按 [TaskDeadline] 与 [zone] 判定截止超期警告；
 * 5. 生成绑定草稿、任务截止与冲突快照的稳定 [WorkSessionConfirmation.confirmationKey]。
 */
internal object WorkSessionConflictChecker {
    suspend fun review(
        scope: WorkSessionWriteScope,
        proposed: List<WorkSession>,
        editing: WorkSession? = null,
        targetKey: String,
        zone: LocalZone,
        estimate: TaskEstimateChange? = null,
    ): WorkSessionConfirmation {
        if (proposed.isEmpty()) {
            return WorkSessionConfirmation(
                confirmationKey = "$targetKey|${zone.id}|empty",
                proposed = emptyList(),
                conflicts = emptyList(),
                deadlineWarnings = emptyList(),
            )
        }

        // 脱链时段的 taskId 为空，必须在收集关联任务之前独立核对原时段。
        val tasksById = if (editing != null) {
            val task = scope.requireEditableSession(editing).first
            val change = proposed.single()
            require(change.id == editing.id && change.taskId == task.id) { "编辑不能改变时段身份或任务归属" }
            mapOf(task.id to task)
        } else {
            proposed.map { requireNotNull(it.taskId) }.distinct().sorted()
                .associateWith { scope.requirePlannableTask(it).first }
        }
        for (session in proposed) {
            if (session.milestones != editing?.milestones) {
                val task = tasksById.getValue(requireNotNull(session.taskId))
                require(task.resolveMilestones(session.milestones).size == session.milestones.size) {
                    "关联阶段或步骤已变更，请重新选择"
                }
            }
        }
        // 在展示冲突前核对预估，避免用户确认后才发现计划需要重新计算。
        if (estimate != null) estimate.verify(tasksById.getValue(estimate.taskId).estimatedMinutes)

        val minStart = proposed.minOf { it.startsAt }
        val maxEnd = proposed.maxOf { it.endsAt }

        // 仓储已按当前账号过滤。共享项目的固定日程也占用本人的可用时间。
        val visibleEvents = scope.listAllFixedEvents()
        val overrides = scope.listFixedEventOverridesIncludingDeleted()
        val expandedOccurrences = Recurrence.expand(
            events = visibleEvents,
            overridesIncludingCancelled = overrides,
            windowStart = minStart,
            windowEnd = maxEnd,
            zone = zone,
        )

        val eventConflicts = expandedOccurrences.mapNotNull { occurrence ->
            val matchedIds = proposed
                .filter { SchedulingInput.intervalsOverlap(it.startsAt, it.endsAt, occurrence.startsAt, occurrence.endsAt) }
                .map { it.id }
            if (matchedIds.isEmpty()) {
                null
            } else {
                WorkSessionConflictItem(
                    kind = WorkSessionConflictKind.FIXED_EVENT,
                    key = occurrence.key,
                    recordId = occurrence.eventId,
                    title = occurrence.title,
                    startsAt = occurrence.startsAt,
                    endsAt = occurrence.endsAt,
                    isRecurringOccurrence = occurrence.isRecurring,
                    proposedSessionIds = matchedIds,
                )
            }
        }

        val extraTaskTitleCache = hashMapOf<String, String?>()
        suspend fun resolveTaskTitle(taskId: String?): String {
            if (taskId == null) return "我的工作时段"
            tasksById[taskId]?.let { return it.title }
            val cached = if (taskId in extraTaskTitleCache) {
                extraTaskTitleCache[taskId]
            } else {
                scope.findTaskById(taskId)?.title.also { extraTaskTitleCache[taskId] = it }
            }
            return cached ?: "我的工作时段"
        }

        val existingSessionConflicts = scope.listInRange(minStart, maxEnd)
            .filter {
                it.ownerUserId == scope.ownerUserId &&
                    it.id != editing?.id &&
                    it.status != WorkSessionStatus.CANCELLED
            }
            .mapNotNull { existing ->
                val matchedIds = proposed
                    .filter { SchedulingInput.intervalsOverlap(it.startsAt, it.endsAt, existing.startsAt, existing.endsAt) }
                    .map { it.id }
                if (matchedIds.isEmpty()) {
                    null
                } else {
                    WorkSessionConflictItem(
                        kind = WorkSessionConflictKind.WORK_SESSION,
                        key = existing.id,
                        recordId = existing.id,
                        title = resolveTaskTitle(existing.taskId),
                        startsAt = existing.startsAt,
                        endsAt = existing.endsAt,
                        isRecurringOccurrence = false,
                        proposedSessionIds = matchedIds,
                    )
                }
            }

        val proposedOverlapConflicts = buildList {
            for (i in proposed.indices) {
                for (j in i + 1 until proposed.size) {
                    val first = proposed[i]
                    val second = proposed[j]
                    if (SchedulingInput.intervalsOverlap(first.startsAt, first.endsAt, second.startsAt, second.endsAt)) {
                        add(
                            WorkSessionConflictItem(
                                kind = WorkSessionConflictKind.PROPOSED_OVERLAP,
                                key = "${first.id}:${second.id}",
                                recordId = second.id,
                                title = resolveTaskTitle(second.taskId),
                                startsAt = maxOf(first.startsAt, second.startsAt),
                                endsAt = minOf(first.endsAt, second.endsAt),
                                isRecurringOccurrence = false,
                                proposedSessionIds = listOf(first.id, second.id),
                            ),
                        )
                    }
                }
            }
        }

        val conflicts = (eventConflicts + existingSessionConflicts + proposedOverlapConflicts)
            .distinctBy { it.kind to it.key }
            .sortedWith(compareBy({ it.startsAt }, { it.kind.ordinal }, { it.key }))

        val deadlineWarnings = proposed.mapNotNull { session ->
            val taskId = session.taskId ?: return@mapNotNull null
            val task = tasksById.getValue(taskId)
            val deadline = task.deadline
            if (SchedulingInput.exceedsDeadline(session.startsAt, session.endsAt, deadline, zone)) {
                WorkSessionDeadlineWarning(
                    sessionId = session.id,
                    taskId = task.id,
                    taskTitle = task.title,
                    deadline = deadline,
                    sessionEndsAt = session.endsAt,
                )
            } else {
                null
            }
        }

        val key = buildConfirmationKey(
            targetKey = targetKey + estimate?.reviewKey().orEmpty(),
            zoneId = zone.id,
            proposed = proposed,
            tasksById = tasksById,
            conflicts = conflicts,
            deadlineWarnings = deadlineWarnings,
        )
        return WorkSessionConfirmation(
            confirmationKey = key,
            proposed = proposed,
            conflicts = conflicts,
            deadlineWarnings = deadlineWarnings,
        )
    }

    fun accepted(review: WorkSessionConfirmation): List<WorkSession> = review.proposed.map { candidate ->
        candidate.copy(
            overlapConfirmed = review.conflicts.any { candidate.id in it.proposedSessionIds },
        )
    }

    private fun buildConfirmationKey(
        targetKey: String,
        zoneId: String,
        proposed: List<WorkSession>,
        tasksById: Map<String, Task>,
        conflicts: List<WorkSessionConflictItem>,
        deadlineWarnings: List<WorkSessionDeadlineWarning>,
    ): String {
        val proposedPart = proposed.joinToString(";") { s ->
            listOf(
                s.id,
                s.taskId.orEmpty(),
                s.startsAt.toString(),
                s.endsAt.toString(),
                s.note.orEmpty(),
                s.isLocked.toString(),
                s.focusTargetSeconds?.toString().orEmpty(),
                s.milestones.joinToString { "${it.kind}:${it.targetId}" },
            ).joinToString(",")
        }
        val taskPart = tasksById.entries
            .sortedBy { it.key }
            .joinToString(";") { (id, task) -> "$id:${encodeDeadline(task.deadline)}" }
        val conflictPart = conflicts.joinToString(";") { c ->
            "${c.kind.name}:${c.key}:${c.startsAt}-${c.endsAt}:${c.proposedSessionIds.joinToString(",")}"
        }
        val deadlinePart = deadlineWarnings.joinToString(";") { w ->
            "${w.sessionId}:${w.taskId}:${encodeDeadline(w.deadline)}:${w.sessionEndsAt}"
        }
        return "$targetKey|$zoneId##$proposedPart##$taskPart##$conflictPart##$deadlinePart"
    }

    private fun encodeDeadline(deadline: TaskDeadline): String = when (deadline) {
        TaskDeadline.None -> "none"
        is TaskDeadline.DateOnly -> "date:${deadline.date}"
        is TaskDeadline.ExactTime -> "at:${deadline.epochMillis}"
    }
}
