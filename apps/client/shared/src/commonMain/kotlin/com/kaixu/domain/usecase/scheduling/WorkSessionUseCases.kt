package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.repository.WorkSessionRepository
import com.kaixu.domain.repository.WorkSessionSync
import kotlinx.coroutines.flow.StateFlow

/** 个人工作时段的统一领域用例门面；共用同一个仓储与本地修订信号。 */
class WorkSessionUseCases(
    private val repository: WorkSessionRepository,
    defaultZone: LocalZone = LocalZone.systemDefault(),
    val sync: WorkSessionSync? = null,
    private val savePersonal: (suspend (Task, Int?, Boolean) -> Unit)? = null,
) {
    suspend fun savePersonalEstimate(task: Task, minutes: Int?, acceptRemote: Boolean = false) {
        require(minutes == null || minutes in 0..100_000) { "剩余估时应在 0 至 100000 分钟之间" }
        requireNotNull(savePersonal)(task, minutes, acceptRemote)
    }

    val updateMilestones = UpdateSessionMilestonesUseCase(repository)
    val toggleMilestone = ToggleMilestoneStepFromSessionUseCase(repository)
    val rollover = RolloverSessionMilestonesUseCase(repository, defaultZone)
    val create = CreateWorkSessionsCommandUseCase(repository, defaultZone)
    val suggestSlots = SuggestWorkSessionSlotsUseCase(repository, defaultZone)
    val weekly = WeeklyPlanning(repository)
    val update = UpdateWorkSessionCommandUseCase(repository, defaultZone)
    val reschedule = RescheduleWorkSessionCommandUseCase(repository, defaultZone)
    val changeStatus = ChangeWorkSessionStatusCommandUseCase(repository)
    val delete = DeleteWorkSessionCommandUseCase(repository)
    val getDetail = GetWorkSessionDetailUseCase(repository)
    val queryByTask = QueryTaskWorkSessionsUseCase(repository)

    val revision: StateFlow<Long> get() = repository.revision

    fun workload(task: Task, sessions: List<WorkSession>, now: Long, zone: LocalZone) =
        task.planningWorkload(sessions, repository.ownerUserId, now, zone)

    suspend fun setLocked(expected: WorkSession, locked: Boolean): WorkSession = repository.writeTransaction {
        val current = requireNotNull(findById(expected.id)) { "时段已移除" }
        require(current == expected) { "时段已变化，请重新打开后再调整锁定。" }
        requireEditableSession(current)
        if (current.isLocked == locked) return@writeTransaction current
        current.copy(isLocked = locked).also { check(replaceSession(it)) { "锁定状态未能保存" } }
    }

    suspend fun saveEstimate(change: TaskEstimateChange) = repository.writeTransaction {
        change.applyTo(this)
    }

    suspend fun findById(id: String): WorkSession? = repository.findById(id)

    /** 单独勾选不触发排期重算，也不改变重叠确认。 */
    suspend fun setStepDone(expected: WorkSession, stepId: String, done: Boolean) = repository.writeTransaction {
        val current = requireNotNull(findById(expected.id)) { "时段已移除" }
        require(current == expected) { "时段已变化，请刷新后重试。" }
        requireEditableSession(current)
        val notes = current.localNotes
        require(notes.steps.any { it.id == stepId }) { "步骤已变化，请刷新后重试。" }
        val steps = notes.steps.map { if (it.id == stepId) it.copy(done = done) else it }
        check(replaceSession(current.copy(localNotes = notes.copy(steps = steps)))) { "步骤保存失败" }
    }

    suspend fun listByTask(taskId: String): List<WorkSession> = repository.listByTask(taskId)

    suspend fun listInRange(start: Long, end: Long): List<WorkSession> = repository.listInRange(start, end)
}
