package com.kaixu.domain.usecase.scheduling

import com.kaixu.domain.model.scheduling.stageRefs
import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionDraft
import com.kaixu.domain.model.scheduling.WorkSessionEditDraft
import com.kaixu.domain.model.scheduling.WorkSessionReschedule
import com.kaixu.domain.model.scheduling.WorkSessionSaveResult
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.scheduling.openFocusIds
import com.kaixu.domain.repository.FocusRepository
import com.kaixu.domain.repository.WorkSessionRepository
import com.kaixu.domain.repository.WorkSessionWriteScope
import com.kaixu.domain.usecase.tasks.canEditTask
import com.kaixu.domain.validation.scheduling.SchedulingInput

class TaskEstimateChangedException : IllegalArgumentException("任务预估已变更，请重新核对")

/** 只合并预估字段。任务编辑权限与个人时段权限独立，复核期间不提前写入。 */
data class TaskEstimateChange(val taskId: String, val expectedMinutes: Int?, val minutes: Int?) {
    init { require(minutes == null || minutes > 0 || minutes == expectedMinutes) { "任务预估应为正整数分钟" } }

    internal fun verify(currentMinutes: Int?) {
        if (currentMinutes != expectedMinutes) throw TaskEstimateChangedException()
    }

    internal suspend fun applyTo(scope: WorkSessionWriteScope) {
        val (task, workspace) = scope.requirePlannableTask(taskId)
        verify(task.estimatedMinutes)
        if (minutes == expectedMinutes) return
        require(canEditTask(task, scope.ownerUserId, workspace)) { "只能修改本人创建的任务预估" }
        check(scope.updateEstimate(task, minutes)) { "未能保存任务预估" }
    }

    internal fun reviewKey() = "|estimate:$expectedMinutes:$minutes"
}

/**
 * 创建单条或批量个人工作时段：
 * 保留客户端稳定 ID 幂等重试语义（全部命中相同内容直接返回已保存项，部分命中或不同内容拒绝），
 * 在同一写事务内展开固定事件重复序列、检查已有时段与超截止警告，确认后写入 `overlapConfirmed`。
 */
class CreateWorkSessionsCommandUseCase(
    private val repository: WorkSessionRepository,
    private val defaultZone: LocalZone = LocalZone.systemDefault(),
) {
    suspend operator fun invoke(
        drafts: List<WorkSessionDraft>,
        confirmed: WorkSessionConfirmation? = null,
        zone: LocalZone = defaultZone,
        estimate: TaskEstimateChange? = null,
    ): WorkSessionSaveResult {
        if (drafts.isEmpty()) {
            require(estimate == null) { "单独修改预估请使用任务预估操作" }
            return WorkSessionSaveResult.Saved(emptyList())
        }
        require(estimate == null || drafts.all { it.taskId == estimate.taskId }) { "任务与预估不匹配" }
        val proposed = drafts.map { SchedulingInput.toNewWorkSession(it, repository.ownerUserId) }
        require(proposed.map { it.id }.distinct().size == proposed.size) { "批量时段 ID 不能重复" }

        return repository.writeTransaction {
            val existing = proposed.map { findById(it.id) }
            if (existing.any { it != null }) {
                require(existing.all { it != null }) { "批量请求中的部分时段 ID 已被使用，请重新核对" }
                val saved = existing.filterNotNull()
                require(saved.zip(proposed).all { (old, value) -> old.copy(overlapConfirmed = false) == value }) {
                    "同一时段 ID 已用于不同的排期内容，请刷新"
                }
                require(estimate == null || findTaskById(estimate.taskId)?.estimatedMinutes == estimate.minutes) {
                    "任务预估已变化，请重新核对"
                }
                return@writeTransaction WorkSessionSaveResult.Saved(saved)
            }

            val review = WorkSessionConflictChecker.review(
                scope = this,
                proposed = proposed,
                targetKey = "create",
                estimate = estimate,
                zone = zone,
            )
            if (review.requiresConfirmation && confirmed != review) {
                WorkSessionSaveResult.NeedsConfirmation(review)
            } else {
                estimate?.applyTo(this)
                WorkSessionSaveResult.Saved(insertSessions(WorkSessionConflictChecker.accepted(review)))
            }
        }
    }

    suspend operator fun invoke(
        draft: WorkSessionDraft,
        confirmed: WorkSessionConfirmation? = null,
        zone: LocalZone = defaultZone,
    ): WorkSessionSaveResult = invoke(listOf(draft), confirmed, zone)
}

/**
 * 按 ID 编辑个人工作时段：
 * 支持可选 [expectedOriginal] 乐观并发核对；若已存在计时历史，禁止修改 `focusTargetSeconds`，
 * 但仍允许调整计划时间、说明与锁定标记，未指定阶段变更时保留原 `stageId`。
 */
class UpdateWorkSessionCommandUseCase(
    private val repository: WorkSessionRepository,
    private val defaultZone: LocalZone = LocalZone.systemDefault(),
    private val fallbackFocus: FocusRepository? = null,
) {
    suspend operator fun invoke(
        sessionId: String,
        draft: WorkSessionEditDraft,
        expectedOriginal: WorkSession? = null,
        confirmed: WorkSessionConfirmation? = null,
        zone: LocalZone = defaultZone,
        estimate: TaskEstimateChange? = null,
    ): WorkSessionSaveResult {
        SchedulingInput.requireId(sessionId)
        if (expectedOriginal != null) {
            require(expectedOriginal.id == sessionId) { "基准时段 ID 与目标时段不一致" }
        }
        val clean = SchedulingInput.normalizedEditDraft(draft)
        return repository.writeTransaction {
            val current = requireNotNull(findById(sessionId)) { "计划时段不存在或不属于本人" }
            if (expectedOriginal != null) {
                require(current == expectedOriginal) { "计划时段已变更，请刷新后重新核对" }
            }
            require(estimate == null || estimate.taskId == current.taskId) { "任务与预估不匹配" }
            val proposed = SchedulingInput.workSession(
                current.copy(
                    startsAt = clean.startsAt,
                    endsAt = clean.endsAt,
                    note = clean.note,
                    isLocked = clean.isLocked,
                    focusTargetSeconds = clean.focusTargetSeconds,
                    localNotes = clean.localNotes ?: current.localNotes,
                    milestones = clean.milestones ?: clean.stageChange?.let { stageRefs(it.stageId) } ?: current.milestones,
                    overlapConfirmed = false,
                ),
            )
            val hasFocusHistory = listFocusSessions(current.id).isNotEmpty() ||
                fallbackFocus?.listSessions(current.id)?.isNotEmpty() == true
            if (hasFocusHistory) {
                require(proposed.focusTargetSeconds == current.focusTargetSeconds) { "开始计时后不能改写计时目标" }
            }
            val review = WorkSessionConflictChecker.review(
                scope = this,
                proposed = listOf(proposed),
                editing = current,
                targetKey = "update:${current.id}",
                estimate = estimate,
                zone = zone,
            )
            if (review.requiresConfirmation && confirmed != review) {
                WorkSessionSaveResult.NeedsConfirmation(review)
            } else {
                val accepted = WorkSessionConflictChecker.accepted(review).single()
                // 未改预估时只写个人时段，归档后仍不允许修改任务。
                if (estimate != null && estimate.minutes != estimate.expectedMinutes) estimate.applyTo(this)
                check(replaceSession(accepted)) { "计划时段保存失败" }
                WorkSessionSaveResult.Saved(listOf(accepted))
            }
        }
    }

    suspend operator fun invoke(
        sessionId: String,
        draft: WorkSessionDraft,
        expectedOriginal: WorkSession? = null,
        confirmed: WorkSessionConfirmation? = null,
        zone: LocalZone = defaultZone,
    ): WorkSessionSaveResult {
        SchedulingInput.requireId(sessionId)
        require(draft.id == sessionId) { "编辑不能改变时段身份或任务归属" }
        val clean = SchedulingInput.normalizedDraft(draft)
        return repository.writeTransaction {
            val current = requireNotNull(findById(sessionId)) { "计划时段不存在或不属于本人" }
            if (expectedOriginal != null) {
                require(expectedOriginal.id == sessionId && current == expectedOriginal) {
                    "计划时段已变更，请刷新后重新核对"
                }
            }
            require(clean.taskId == current.taskId) { "编辑不能改变时段身份或任务归属" }
            val proposed = SchedulingInput.workSession(
                current.copy(
                    startsAt = clean.startsAt,
                    endsAt = clean.endsAt,
                    note = clean.note,
                    isLocked = clean.isLocked,
                    focusTargetSeconds = clean.focusTargetSeconds,
                    milestones = clean.milestones ?: current.milestones,
                    overlapConfirmed = false,
                ),
            )
            val hasFocusHistory = listFocusSessions(current.id).isNotEmpty() ||
                fallbackFocus?.listSessions(current.id)?.isNotEmpty() == true
            if (hasFocusHistory) {
                require(proposed.focusTargetSeconds == current.focusTargetSeconds) { "开始计时后不能改写计时目标" }
            }
            val review = WorkSessionConflictChecker.review(
                scope = this,
                proposed = listOf(proposed),
                editing = current,
                targetKey = "update:${current.id}",
                zone = zone,
            )
            if (review.requiresConfirmation && confirmed != review) {
                WorkSessionSaveResult.NeedsConfirmation(review)
            } else {
                val accepted = WorkSessionConflictChecker.accepted(review).single()
                check(replaceSession(accepted)) { "计划时段保存失败" }
                WorkSessionSaveResult.Saved(listOf(accepted))
            }
        }
    }
}

/** 面向日历拖拽与边缘拉伸的轻量改期命令：仅更新起止时刻，复用完整权限、冲突与截止审查。 */
class RescheduleWorkSessionCommandUseCase(
    private val repository: WorkSessionRepository,
    private val defaultZone: LocalZone = LocalZone.systemDefault(),
) {
    suspend operator fun invoke(
        sessionId: String,
        startsAt: Long,
        endsAt: Long,
        expectedOriginal: WorkSession? = null,
        confirmed: WorkSessionConfirmation? = null,
        zone: LocalZone = defaultZone,
    ): WorkSessionSaveResult {
        SchedulingInput.requireId(sessionId)
        SchedulingInput.requireRange(startsAt, endsAt)
        if (expectedOriginal != null) {
            require(expectedOriginal.id == sessionId) { "基准时段 ID 与目标时段不一致" }
        }
        return repository.writeTransaction {
            val current = requireNotNull(findById(sessionId)) { "计划时段不存在或不属于本人" }
            if (expectedOriginal != null) {
                require(current == expectedOriginal) { "计划时段已变更，请刷新后重新核对" }
            }
            val proposed = SchedulingInput.workSession(
                current.copy(
                    startsAt = startsAt,
                    endsAt = endsAt,
                    overlapConfirmed = false,
                ),
            )
            val review = WorkSessionConflictChecker.review(
                scope = this,
                proposed = listOf(proposed),
                editing = current,
                targetKey = "reschedule:${current.id}",
                zone = zone,
            )
            if (review.requiresConfirmation && confirmed != review) {
                WorkSessionSaveResult.NeedsConfirmation(review)
            } else {
                val accepted = WorkSessionConflictChecker.accepted(review).single()
                check(replaceSession(accepted)) { "计划时段保存失败" }
                WorkSessionSaveResult.Saved(listOf(accepted))
            }
        }
    }

    suspend operator fun invoke(
        sessionId: String,
        reschedule: WorkSessionReschedule,
        expectedOriginal: WorkSession? = null,
        confirmed: WorkSessionConfirmation? = null,
        zone: LocalZone = defaultZone,
    ): WorkSessionSaveResult {
        val clean = SchedulingInput.normalizedReschedule(reschedule)
        return invoke(sessionId, clean.startsAt, clean.endsAt, expectedOriginal, confirmed, zone)
    }
}

internal suspend fun WorkSessionWriteScope.verifyOpenFocus(id: String, reviewed: Set<String>?) {
    if (reviewed == null) return
    require(listFocusSessions(id).openFocusIds() == reviewed) { "专注计时已变化，请返回重新打开时段再确认。" }
}

/**
 * 变更个人工作时段状态（仅允许 `PLANNED -> COMPLETED | CANCELLED`）：
 * 不自动恢复为 `PLANNED`，且绝不自动完成关联任务；结束时段会由 DAO 原子中断运行或暂停中的计时。
 */
class ChangeWorkSessionStatusCommandUseCase(
    private val repository: WorkSessionRepository,
) {
    suspend operator fun invoke(
        sessionId: String,
        status: WorkSessionStatus,
        expectedOriginal: WorkSession? = null,
        reviewedFocusIds: Set<String>? = null,
    ): WorkSession {
        SchedulingInput.requireId(sessionId)
        require(status != WorkSessionStatus.PLANNED) { "不自动恢复已结束或取消的安排，请另行创建" }
        if (expectedOriginal != null) {
            require(expectedOriginal.id == sessionId) { "基准时段 ID 与目标时段不一致" }
        }
        return repository.writeTransaction {
            val current = requireNotNull(findById(sessionId)) { "计划时段不存在或不属于本人" }
            if (expectedOriginal != null) {
                require(current == expectedOriginal) { "计划时段已变更，请刷新" }
            }
            requireTransitionableSession(current, status)
            if (current.status == status) return@writeTransaction current
            require(current.status == WorkSessionStatus.PLANNED) { "只能结束计划中的时段" }
            verifyOpenFocus(sessionId, reviewedFocusIds)
            val saved = current.copy(status = status)
            check(replaceSession(saved)) { "计划时段保存失败" }
            saved
        }
    }
}

/** 按 ID 软删除本人个人工作时段（含脱链时段）；由 DAO 原子中断活动计时并保留有效计时历史。 */
class DeleteWorkSessionCommandUseCase(
    private val repository: WorkSessionRepository,
) {
    suspend operator fun invoke(
        sessionId: String,
        expectedOriginal: WorkSession? = null,
        reviewedFocusIds: Set<String>? = null,
    ): Boolean {
        if (sessionId.isBlank()) return false
        if (expectedOriginal != null) {
            require(expectedOriginal.id == sessionId) { "基准时段 ID 与目标时段不一致" }
        }
        return repository.writeTransaction {
            val current = findById(sessionId) ?: return@writeTransaction false
            if (expectedOriginal != null) {
                require(current == expectedOriginal) { "计划时段已变更，请刷新后重新确认删除" }
            }
            verifyOpenFocus(sessionId, reviewedFocusIds)
            removeSessionById(current.id)
        }
    }
}
