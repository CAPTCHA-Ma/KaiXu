package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.Recurrence
import com.kaixu.domain.model.scheduling.ScheduleOccurrence
import com.kaixu.domain.repository.FixedEventRepository
import com.kaixu.domain.validation.scheduling.FixedEventForm
import com.kaixu.domain.validation.scheduling.SchedulingInput
import kotlinx.coroutines.flow.StateFlow

/** 固定事件与日/周平铺日程查询的统一业务入口；共用同一个固定事件仓储与本地修订信号。 */
class FixedEventUseCases(
    private val repository: FixedEventRepository,
    private val defaultZone: LocalZone = LocalZone.systemDefault(),
) {
    val getDetail = GetFixedEventDetailUseCase(repository, defaultZone)
    val create = CreateFixedEventCommandUseCase(repository, defaultZone)
    val importCourseTimetable = ImportCourseTimetable(repository, defaultZone)
    val update = UpdateFixedEventCommandUseCase(repository, defaultZone)
    val delete = DeleteFixedEventCommandUseCase(repository, defaultZone)
    val queryCalendar = QueryCalendarWindowUseCase(repository, defaultZone)

    val revision: StateFlow<Long> get() = repository.revision

    fun observe(): StateFlow<List<FixedEvent>> = repository.events

    /** 勾选只更新这次的本机进度，不拆分序列或重新提交日程时间。 */
    suspend fun setStepDone(event: FixedEvent, date: String, stepId: String, done: Boolean) {
        repository.writeTransaction {
            val current = checkNotNull(findEventById(event.id)) { "事件已不可用。" }
            requireEditableEvent(current)
            check(current == event) { "事件已变化，请刷新后重试。" }
            val key = if (current.isRecurring) date else ""
            val notes = current.localNotes
            check(notes.steps.any { it.id == stepId }) { "步骤已变化，请刷新后重试。" }
            val steps = notes.steps.map { step ->
                if (step.id != stepId) step
                else step.copy(completedOn = if (done) step.completedOn + key else step.completedOn - key)
            }
            check(replaceEvent(current.copy(localNotes = notes.copy(steps = steps)))) { "事件已不可用。" }
        }
    }

    suspend fun refresh() = repository.refresh()

    suspend fun findById(id: String): FixedEvent? {
        FixedEventForm.requireId(id)
        return repository.findById(id)
    }

    suspend fun listByWorkspace(workspaceId: String): List<FixedEvent> {
        SchedulingInput.requireId(workspaceId)
        return repository.listByWorkspace(workspaceId)
    }

    suspend fun listInRange(ownerId: String, start: Long, end: Long): List<FixedEvent> {
        SchedulingInput.requireId(ownerId)
        SchedulingInput.requireRange(start, end)
        return repository.listInRange(ownerId, start, end)
    }

    /** 只展开本工作区相关的系列。单次课可改至另一个工作区，仍需读取原系列和取消记录。 */
    suspend fun workspaceOccurrences(
        workspaceId: String, windowStart: Long, windowEnd: Long, zone: LocalZone = defaultZone,
    ): List<ScheduleOccurrence> {
        SchedulingInput.requireRange(windowStart, windowEnd)
        val ids = repository.listWorkspaces(null).filter { it.visibility == "SHARED" }.mapTo(mutableSetOf()) { it.id }
        val rows = listByWorkspace(workspaceId).filter { isVisibleFixedEvent(it, repository.ownerUserId, ids) }
        if (rows.isEmpty()) return emptyList()
        val localIds = rows.mapTo(mutableSetOf()) { it.id }
        val movedFrom = rows.mapNotNull { it.seriesId }.toSet() - localIds
        val series = movedFrom.mapNotNull { repository.findById(it) }.filter { isVisibleFixedEvent(it, repository.ownerUserId, ids) }
        val overrides = if (series.isEmpty() && rows.none { it.isRecurring }) emptyList()
            else repository.listOverridesIncludingDeleted()
        return Recurrence.expand(rows + series, overrides, windowStart, windowEnd, zone)
            .filter { it.workspaceId == workspaceId && (it.createdBy == repository.ownerUserId || workspaceId in ids) }
    }

    suspend fun occurrences(
        windowStart: Long,
        windowEnd: Long,
        zone: LocalZone = defaultZone,
    ): List<ScheduleOccurrence> {
        SchedulingInput.requireRange(windowStart, windowEnd)
        val ids = repository.listWorkspaces(null).filter { it.visibility == "SHARED" }.mapTo(mutableSetOf()) { it.id }
        val ownerEvents = repository.listAll().filter { isVisibleFixedEvent(it, repository.ownerUserId, ids) }
        val overrides = repository.listOverridesIncludingDeleted()
        return Recurrence.expand(ownerEvents, overrides, windowStart, windowEnd, zone)
    }
}
