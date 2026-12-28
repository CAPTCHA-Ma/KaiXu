package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.tasks.*
import com.kaixu.domain.repository.WorkSessionRepository
import com.kaixu.domain.repository.WorkSessionWriteScope
import com.kaixu.domain.validation.scheduling.SchedulingInput

private suspend fun WorkSessionWriteScope.checkedTask(expected: WorkSession): Task {
    require(findById(expected.id) == expected) { "时段已变化，请刷新后重试" }
    return requireEditableSession(expected).first
}

class UpdateSessionMilestonesUseCase(private val repository: WorkSessionRepository) {
    suspend operator fun invoke(expected: WorkSession, refs: List<MilestoneRef>) = repository.writeTransaction {
        val task = checkedTask(expected)
        require(task.resolveMilestones(refs).size == refs.size) { "目标已变化，请重新选择" }
        expected.withMilestones(refs).also { if (it != expected) check(replaceSession(it)) }
    }
}

data class StageCompletionSuggestion(val stageId: String, val name: String)

class ToggleMilestoneStepFromSessionUseCase(private val repository: WorkSessionRepository) {
    suspend operator fun invoke(expected: WorkSession, stepId: String, done: Boolean): StageCompletionSuggestion? =
        repository.writeTransaction {
            val task = checkedTask(expected)
            val stage = task.stages.single { stage -> stage.steps.any { it.id == stepId } }
            require(stage.ref in expected.milestones || MilestoneRef(MilestoneTargetKind.STEP, stepId) in expected.milestones)
            val updated = stage.copy(steps = stage.steps.map { if (it.id == stepId) it.copy(done = done) else it })
            check(updateTaskProgress(task, task.copy(stages = task.stages.map { if (it == stage) updated else it })))
            if (updated.status != TaskStatus.COMPLETED && updated.steps.all { it.done })
                StageCompletionSuggestion(stage.id, stage.name) else null
        }

    suspend fun completeStage(expected: WorkSession, id: String) = repository.writeTransaction {
        val task = checkedTask(expected)
        val stage = task.resolveMilestones(expected.milestones).first { it.stage.id == id }.stage
        require(stage.steps.all { it.done }) { "请先核对阶段内的所有步骤" }
        check(updateTaskProgress(task, task.copy(stages = task.stages.map {
            if (it.id == id) it.copy(status = TaskStatus.COMPLETED) else it
        })))
    }

    suspend fun block(expected: WorkSession, reason: String) = repository.writeTransaction {
        val task = checkedTask(expected)
        require(reason.isNotBlank() && reason.length <= 240) { "请填写 1 至 240 字的阻塞原因" }
        check(updateTaskProgress(task, task.copy(blockedNote = reason.trim())))
    }
}

/** 结算和接管共用一个写事务，避免空档被抢占后仍然结束原时段。 */
class RolloverSessionMilestonesUseCase(
    private val repository: WorkSessionRepository,
    private val zone: LocalZone,
) {
    suspend operator fun invoke(
        expected: WorkSession,
        next: WorkSession? = null,
        draft: WorkSessionDraft? = null,
        reviewedFocusIds: Set<String> = emptySet(),
    ): WorkSession = repository.writeTransaction {
        require((next == null) != (draft == null))
        val task = checkedTask(expected)
        requireTransitionableSession(expected, WorkSessionStatus.COMPLETED)
        verifyOpenFocus(expected.id, reviewedFocusIds)
        val pending = task.resolveMilestones(expected.milestones).filterNot { it.done }.map { it.ref }
        require(pending.isNotEmpty()) { "当前目标已全部完成" }
        val target = next ?: SchedulingInput.toNewWorkSession(requireNotNull(draft), ownerUserId)
        require(target.taskId == task.id && target.id != expected.id && target.startsAt >= expected.endsAt)
        val moved = target.withMilestones(target.milestones + pending)
        if (next != null) {
            checkedTask(next)
            check(replaceSession(moved))
        } else {
            require(target.milestones.isEmpty())
            val review = WorkSessionConflictChecker.review(this, listOf(moved), targetKey = "rollover", zone = zone)
            require(!review.requiresConfirmation) { "空档或截止时间已变化，请重新选择" }
            check(insertSessions(listOf(moved)).size == 1)
        }
        check(replaceSession(expected.withMilestones(expected.milestones - pending.toSet())
            .copy(status = WorkSessionStatus.COMPLETED)))
        moved
    }
}
