package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.repository.WorkSessionRepository
import com.kaixu.domain.repository.WorkSessionSync
import kotlinx.coroutines.flow.StateFlow

/** 个人工作时段的统一领域用例门面；共用同一个仓储与本地修订信号。 */
class WorkSessionUseCases(
    private val repository: WorkSessionRepository,
    defaultZone: LocalZone = LocalZone.systemDefault(),
    val sync: WorkSessionSync? = null,
) {
    val create = CreateWorkSessionsCommandUseCase(repository, defaultZone)
    val suggestSlots = SuggestWorkSessionSlotsUseCase(repository, defaultZone)
    val update = UpdateWorkSessionCommandUseCase(repository, defaultZone)
    val reschedule = RescheduleWorkSessionCommandUseCase(repository, defaultZone)
    val changeStatus = ChangeWorkSessionStatusCommandUseCase(repository)
    val delete = DeleteWorkSessionCommandUseCase(repository)
    val getDetail = GetWorkSessionDetailUseCase(repository)
    val queryByTask = QueryTaskWorkSessionsUseCase(repository)

    val revision: StateFlow<Long> get() = repository.revision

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

    suspend fun listByTask(taskId: String): List<WorkSession> = repository.listByTask(taskId)

    suspend fun listInRange(start: Long, end: Long): List<WorkSession> = repository.listInRange(start, end)
}
