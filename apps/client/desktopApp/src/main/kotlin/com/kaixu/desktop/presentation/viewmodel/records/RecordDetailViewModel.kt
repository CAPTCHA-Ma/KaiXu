package com.kaixu.desktop.presentation.viewmodel.records

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kaixu.core.platform.CalendarDate
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.ResourceDataSource
import com.kaixu.data.datasource.WorkspaceDataSource
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.scheduling.EditScope
import com.kaixu.data.datasource.EventResources
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.scheduling.FixedEventTarget
import com.kaixu.domain.model.scheduling.FocusMode
import com.kaixu.domain.model.scheduling.FocusSegment
import com.kaixu.domain.model.scheduling.FocusSessionStatus
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionDraft
import com.kaixu.domain.model.scheduling.WorkSessionEditDraft
import com.kaixu.domain.model.scheduling.WorkSessionSaveResult
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.CompleteTaskResult
import com.kaixu.domain.model.tasks.FutureSessionPolicy
import com.kaixu.domain.model.tasks.TaskDraft
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.toDraft
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.FixedEventConfirmation
import com.kaixu.domain.usecase.scheduling.FixedEventSaveResult
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.scheduling.FocusUseCases
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import com.kaixu.domain.usecase.tasks.TaskUseCases
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * 桌面端统一事项详情 ViewModel：
 * 订阅四类仓储共享的本地修订信号，统一驱动任务、固定事件与个人工作时段的加载、编辑、冲突核对与专注计时。
 */
class RecordDetailViewModel(
    private val target: LocalRecordTarget,
    private val taskUseCases: TaskUseCases,
    private val fixedEventUseCases: FixedEventUseCases,
    private val workSessionUseCases: WorkSessionUseCases,
    private val focusUseCases: FocusUseCases,
    private val workspaceSource: WorkspaceDataSource? = null,
    private val resourceSource: ResourceDataSource? = null,
    private val revocations: StateFlow<Long>? = null,
    private val zone: LocalZone = LocalZone.of("Asia/Shanghai"),
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val mutableState = MutableStateFlow(RecordDetailUiState(nowMillis = clock()))
    val uiState = mutableState.asStateFlow()

    private val reloadToken = MutableStateFlow(0L)
    // 编辑单次例外或拆分序列后，详情必须跟随保存结果的新 ID。
    private var eventTarget = target
    // 仓储修订通知与主动保存都会刷新详情，串行执行以免旧快照覆盖刚保存的状态。
    private val snapshotMutex = Mutex()

    init {
        // 撤权会直接清理 Room，可能没有用例修订通知。丢弃旧详情和草稿后重新核验。
        if (revocations != null) viewModelScope.launch {
            revocations.collect { revision ->
                if (revision != mutableState.value.accessRevision) {
                    mutableState.update {
                        it.copy(accessRevision = revision, loading = true, content = null, loadError = null)
                    }
                    refresh()
                }
            }
        }
        viewModelScope.launch {
            combine(
                taskUseCases.revision,
                fixedEventUseCases.revision,
                workSessionUseCases.revision,
                focusUseCases.revision,
                reloadToken,
            ) { a, b, c, d, r -> "$a:$b:$c:$d:$r" }
                .collect { snapshotMutex.withLock { loadSnapshot() } }
        }
    }

    fun refresh() {
        mutableState.update { it.copy(loading = it.content == null, loadError = null, nowMillis = clock()) }
        reloadToken.update { it + 1L }
    }

    fun tick() {
        mutableState.update { it.copy(nowMillis = clock()) }
    }

    private suspend fun loadSnapshot() {
        val revision = mutableState.value.accessRevision
        val now = clock()
        try {
            val loaded = when (target.kind) {
                RecordKind.TASK -> loadTask(now)
                RecordKind.EVENT -> loadEvent()
                RecordKind.SESSION -> loadSession()
            }
            mutableState.update { current ->
                if (current.accessRevision != revision) return@update current
                val activeSegStart = resolveActiveFocusSegmentStart(loaded, current.activeFocusSegmentStartMillis, now)
                current.copy(
                    loading = false,
                    content = loaded,
                    loadError = null,
                    nowMillis = now,
                    activeFocusSegmentStartMillis = activeSegStart,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            mutableState.update {
                if (it.accessRevision != revision) it
                else it.copy(loading = false, loadError = "读取详情失败，请重试。", nowMillis = now)
            }
        }
    }

    private fun resolveActiveFocusSegmentStart(
        loaded: RecordDetailContent?,
        existingStart: Long?,
        now: Long,
    ): Long? {
        val sessionContent = loaded as? RecordDetailContent.SessionContent ?: return null
        val open = sessionContent.openFocusSession
        return if (open?.status == FocusSessionStatus.ACTIVE) {
            existingStart ?: open.startedAt.coerceAtMost(now)
        } else {
            null
        }
    }

    private suspend fun loadTask(now: Long): RecordDetailContent.TaskContent? {
        val detail = taskUseCases.getDetail(target.id, nowMillis = now, zone = zone) ?: return null
        val sessions = workSessionUseCases.queryByTask(target.id)
        val workspaces = loadActiveWorkspaces()
        val resources = loadWorkspaceResources(detail.task.workspaceId)
        return RecordDetailContent.TaskContent(
            detail = detail,
            sessions = sessions,
            linkedResourceIds = resourceSource?.linkedResourceIds(detail.task.id).orEmpty(),
            activeWorkspaces = workspaces,
            workspaceResources = resources,
        )
    }

    private suspend fun loadEvent(): RecordDetailContent.EventContent? {
        val id = eventTarget.id
        val date = eventTarget.occurrenceDate
        val initial = fixedEventUseCases.getDetail(FixedEventTarget.SingleOrSeries(id), zone = zone) ?: return null
        val detail = if (date != null && initial.record.isRecurring && !initial.supportsScopeSelection) {
            fixedEventUseCases.getDetail(FixedEventTarget.Occurrence(id, date), zone = zone) ?: return null
        } else initial
        val workspaces = loadActiveWorkspaces()
        val resources = loadWorkspaceResources(detail.record.workspaceId)
        val occDate = zone.localDateOf(detail.occurrenceStart)
        val neighbors = loadSameDayNeighbors(
            date = occDate,
            selfStart = detail.occurrenceStart,
            selfEnd = detail.occurrenceEnd,
            excludeEventId = detail.record.id,
            excludeSeriesId = detail.series?.id ?: detail.record.seriesId,
            excludeSessionId = null,
        )
        val upcomingDates = loadUpcomingEventDates(detail, occDate)
        return RecordDetailContent.EventContent(
            eventResources = resourceSource?.eventResources(detail.record.id) ?: EventResources(),
            detail = detail,
            activeWorkspaces = workspaces,
            workspaceResources = resources,
            sameDayNeighbors = neighbors,
            upcomingOccurrenceDates = upcomingDates,
        )
    }

    private suspend fun loadSession(): RecordDetailContent.SessionContent? {
        val detail = workSessionUseCases.getDetail(target.id) ?: return null
        val resources = loadWorkspaceResources(detail.task?.workspaceId ?: detail.workspace?.id)
        val sessionDate = zone.localDateOf(detail.session.startsAt)
        val neighbors = loadSameDayNeighbors(
            date = sessionDate,
            selfStart = detail.session.startsAt,
            selfEnd = detail.session.endsAt,
            excludeEventId = null,
            excludeSeriesId = null,
            excludeSessionId = detail.session.id,
        )
        return RecordDetailContent.SessionContent(
            linkedResourceIds = detail.task?.let { resourceSource?.linkedResourceIds(it.id) }.orEmpty(),
            detail = detail,
            workspaceResources = resources,
            sameDayNeighbors = neighbors,
        )
    }

    internal suspend fun loadWorkspaceResources(workspaceId: String?): List<Resource> {
        if (workspaceId.isNullOrBlank()) return emptyList()
        val source = resourceSource ?: return emptyList()
        return runCatching { source.listResourcesByWorkspace(workspaceId) }.getOrDefault(emptyList())
    }

    private suspend fun loadSameDayNeighbors(
        date: String,
        selfStart: Long,
        selfEnd: Long,
        excludeEventId: String?,
        excludeSeriesId: String?,
        excludeSessionId: String?,
    ): List<SameDayScheduleNeighbor> = runCatching {
        val dayStart = zone.startOfDayMillis(date)
        val dayEnd = zone.startOfDayMillis(CalendarDate.plusDays(date, 1))
        val eventNeighbors = fixedEventUseCases.occurrences(dayStart, dayEnd, zone)
            .filterNot { occ ->
                (excludeEventId != null && occ.eventId == excludeEventId) ||
                    (excludeSeriesId != null && (occ.seriesId == excludeSeriesId || occ.eventId == excludeSeriesId) && occ.startsAt == selfStart)
            }
            .map { occ ->
                SameDayScheduleNeighbor(
                    recordId = occ.seriesId ?: occ.eventId,
                    occurrenceDate = occ.originalDate ?: zone.localDateOf(occ.startsAt),
                    kind = RecordKind.EVENT,
                    title = occ.title,
                    startsAt = occ.startsAt,
                    endsAt = occ.endsAt,
                    overlapsCurrent = occ.startsAt < selfEnd && occ.endsAt > selfStart,
                )
            }
        val sessionNeighbors = workSessionUseCases.listInRange(dayStart, dayEnd)
            .filter { s -> s.status != WorkSessionStatus.CANCELLED && s.id != excludeSessionId }
            .map { s ->
                val taskTitle = s.taskId?.let { tid -> runCatching { taskUseCases.getDetail(tid, zone = zone)?.task?.title }.getOrNull() }
                SameDayScheduleNeighbor(
                    recordId = s.id,
                    kind = RecordKind.SESSION,
                    title = taskTitle ?: s.note?.takeIf { it.isNotBlank() } ?: "个人工作时段",
                    startsAt = s.startsAt,
                    endsAt = s.endsAt,
                    overlapsCurrent = s.startsAt < selfEnd && s.endsAt > selfStart,
                )
            }
        (eventNeighbors + sessionNeighbors)
            .sortedWith(compareByDescending<SameDayScheduleNeighbor> { it.overlapsCurrent }
                .thenBy { maxOf(0L, it.startsAt - selfEnd, selfStart - it.endsAt) })
            .take(4)
            .sortedBy { it.startsAt }
    }.getOrDefault(emptyList())

    private suspend fun loadUpcomingEventDates(
        detail: com.kaixu.domain.model.scheduling.FixedEventDetail,
        occDate: String,
    ): List<String> = runCatching {
        val series = detail.series ?: detail.record
        val until = series.repeatUntil ?: return emptyList()
        val start = CalendarDate.plusDays(occDate, 1)
        if (start > until) return emptyList()
        val end = minOf(CalendarDate.plusDays(start, 42), CalendarDate.plusDays(until, 1))
        fixedEventUseCases.occurrences(zone.startOfDayMillis(start), zone.startOfDayMillis(end), zone)
            .filter { it.seriesId == series.id || it.eventId == series.id }
            .map { zone.localDateOf(it.startsAt) }
            .distinct().sorted().take(3)
    }.getOrDefault(emptyList())

    private suspend fun loadActiveWorkspaces(): List<Workspace> {
        val source = workspaceSource ?: return emptyList()
        return runCatching {
            source.listWorkspaces(null)
                .filter { it.ownerUserId == source.actorId && it.status == WorkspaceStatus.ACTIVE }
                .sortedBy { it.name }
        }.getOrDefault(emptyList())
    }

    // ==================== Task Commands ====================

    suspend fun toggleTaskTodoInProgress(): RecordActionOutcome = runAction {
        val task = currentTask() ?: return@runAction RecordActionOutcome.Failed("任务已不可用，请刷新后重试。")
        val next = when (task.status) {
            TaskStatus.TODO -> TaskStatus.IN_PROGRESS
            TaskStatus.IN_PROGRESS -> TaskStatus.TODO
            TaskStatus.COMPLETED -> return@runAction RecordActionOutcome.Failed("已完成任务请先重新打开。")
        }
        taskUseCases.updateFromDraft(
            taskId = task.id,
            draft = task.toDraft(),
            nextStatus = next,
            expectedOriginal = task,
        )
        RecordActionOutcome.Success(if (next == TaskStatus.IN_PROGRESS) "已切换为进行中" else "已切换为待办")
    }

    val supportsTaskLinks get() = resourceSource != null

    data class NewResource(val name: String, val content: String, val isLink: Boolean)

    suspend fun saveTaskDraft(
        draft: TaskDraft,
        nextStatus: TaskStatus? = null,
        originalIds: Set<String> = emptySet(),
        selectedIds: Set<String> = originalIds,
        additions: List<NewResource> = emptyList(),
        personalChange: Pair<Task, Int?>? = null,
        original: Task? = null,
    ): RecordActionOutcome = runAction {
        val task = currentTask() ?: return@runAction RecordActionOutcome.Failed("任务已不可用，请刷新后重试。")
        taskUseCases.updateFromDraft(
            taskId = task.id,
            draft = draft,
            nextStatus = nextStatus ?: task.status,
            expectedOriginal = original ?: task,
            saveResources = save@{ saved ->
                personalChange?.let { (expected, minutes) ->
                    require(expected.id == saved.id)
                    workSessionUseCases.savePersonalEstimate(expected, minutes)
                }
                // 移动任务时由 TaskDao 清理旧关联，未编辑的引用不覆盖其他窗口的更改。
                if (selectedIds == originalIds && additions.isEmpty()) return@save
                if (saved.workspaceId == null && selectedIds.isEmpty() && additions.isEmpty()) return@save
                val workspaceId = requireNotNull(saved.workspaceId) { "请先选择工作区。" }
                val source = checkNotNull(resourceSource) { "当前空间不支持关联资料。" }
                val expected = if (workspaceId == task.workspaceId) originalIds else emptySet()
                check(source.linkedResourceIds(saved.id) == expected) { "关联已变化，请取消编辑并刷新。" }
                val ids = selectedIds.toMutableSet()
                for (item in additions) {
                    val created = source.createResource(
                        workspaceId, item.name, null,
                        if (item.isLink) ResourceKind.LINK else ResourceKind.TEXT,
                        url = item.content.takeIf { item.isLink },
                        textContent = item.content.ifBlank { item.name }.takeUnless { item.isLink },
                    )
                    ids.add(created.id)
                }
                source.replaceTaskLinks(saved.id, ids)
            },
        )
        RecordActionOutcome.Success("已保存任务修改")
    }

    suspend fun completeTask(
        policy: FutureSessionPolicy? = null,
        reviewed: CompleteTaskResult.NeedsFutureSessionDecision? = null,
    ): RecordActionOutcome = runAction {
        val task = currentTask() ?: return@runAction RecordActionOutcome.Failed("任务已不可用，请刷新后重试。")
        when (val result = taskUseCases.complete(task.id, clock(), policy, reviewed)) {
            is CompleteTaskResult.NeedsFutureSessionDecision ->
                RecordActionOutcome.NeedsFutureSessionDecision(result)
            is CompleteTaskResult.Completed -> {
                val msg = when {
                    result.cancelledFutureCount > 0 -> "任务已完成，已取消 ${result.cancelledFutureCount} 个未来时段"
                    result.retainedFutureCount > 0 -> "任务已完成，已保留 ${result.retainedFutureCount} 个未来时段"
                    else -> "任务已完成"
                }
                RecordActionOutcome.Success(msg)
            }
        }
    }

    suspend fun reopenTask(targetStatus: TaskStatus = TaskStatus.IN_PROGRESS): RecordActionOutcome = runAction {
        val task = currentTask() ?: return@runAction RecordActionOutcome.Failed("任务已不可用，请刷新后重试。")
        taskUseCases.reopen(taskId = task.id, targetStatus = targetStatus)
        RecordActionOutcome.Success("任务已重新打开（此前取消的时段不会自动恢复）")
    }

    suspend fun deleteTask(): RecordActionOutcome = runAction {
        val task = currentTask() ?: return@runAction RecordActionOutcome.Failed("任务已不可用。")
        val deleted = taskUseCases.delete(task.id)
        if (deleted) RecordActionOutcome.Success("任务已删除", navigateBack = true)
        else RecordActionOutcome.Failed("任务已不存在或已被移除。")
    }

    suspend fun scheduleWorkSessionForTask(
        draft: WorkSessionDraft,
        confirmed: WorkSessionConfirmation? = null,
    ): RecordActionOutcome = runAction {
        when (val result = workSessionUseCases.create(draft = draft, confirmed = confirmed, zone = zone)) {
            is WorkSessionSaveResult.Saved -> RecordActionOutcome.Success("已安排新工作时段", savedRecordId = result.session.id)
            is WorkSessionSaveResult.NeedsConfirmation ->
                RecordActionOutcome.NeedsWorkSessionConfirmation(result.confirmation)
        }
    }

    suspend fun quickChangeWorkSessionStatus(
        session: WorkSession,
        status: WorkSessionStatus,
    ): RecordActionOutcome = runAction {
        workSessionUseCases.changeStatus(sessionId = session.id, status = status, expectedOriginal = session)
        val msg = if (status == WorkSessionStatus.COMPLETED) "时段已标记完成" else "时段已取消"
        RecordActionOutcome.Success(msg)
    }

    // ==================== Fixed Event Commands ====================

    suspend fun setEventStepDone(stepId: String, done: Boolean): RecordActionOutcome = runAction {
        val detail = checkNotNull(currentEventDetail()) { "事件已不可用。" }
        require(detail.canEdit) { "事件只读。" }
        fixedEventUseCases.setStepDone(detail.record, zone.localDateOf(detail.occurrenceStart), stepId, done)
        RecordActionOutcome.Success()
    }

    suspend fun saveFixedEvent(
        draft: FixedEventDraft,
        scope: EditScope = EditScope.THIS_OCCURRENCE,
        confirmed: FixedEventConfirmation? = null,
        saveResources: (suspend (FixedEvent) -> Unit)? = null,
    ): RecordActionOutcome = runAction {
        val detail = currentEventDetail() ?: return@runAction RecordActionOutcome.Failed("事件已不可用，请刷新后重试。")
        val result = fixedEventUseCases.update(
            target = detail.target,
            saveResources = saveResources,
            draft = draft,
            scope = scope,
            confirmed = confirmed,
            zone = zone,
        )
        when (result) {
            is FixedEventSaveResult.Saved -> {
                val date = if (detail.supportsScopeSelection && result.event.isRecurring) {
                    val first = zone.localDateOf(result.event.startsAt)
                    val days = result.event.repeatWeekdays.orEmpty()
                    (0L..6L).map { CalendarDate.plusDays(first, it) }.firstOrNull {
                        it <= result.event.repeatUntil.orEmpty() && CalendarDate.isoWeekday(it) in days
                    }
                } else null
                eventTarget = target.copy(id = result.event.id, occurrenceDate = date)
                RecordActionOutcome.Success("已保存事件修改", savedRecordId = result.event.id)
            }
            is FixedEventSaveResult.NeedsConfirmation ->
                RecordActionOutcome.NeedsFixedEventConfirmation(result.confirmation)
        }
    }

    suspend fun deleteFixedEvent(scope: EditScope = EditScope.THIS_OCCURRENCE): RecordActionOutcome = runAction {
        val detail = currentEventDetail() ?: return@runAction RecordActionOutcome.Failed("事件已不可用。")
        val deleted = fixedEventUseCases.delete(target = detail.target, scope = scope, zone = zone)
        if (deleted) RecordActionOutcome.Success("事件已删除", navigateBack = true)
        else RecordActionOutcome.Failed("事件已不存在或无法删除。")
    }

    // ==================== Work Session & Focus Commands ====================

    suspend fun rollover(session: WorkSession, next: WorkSession?, draft: WorkSessionDraft?) = runAction {
        workSessionUseCases.rollover(session, next, draft)
        RecordActionOutcome.Success("已保存专注记录，未完成目标已顺延")
    }

    suspend fun updateMilestones(session: WorkSession, refs: List<com.kaixu.domain.model.scheduling.MilestoneRef>) = runAction {
        workSessionUseCases.updateMilestones(session, refs)
        RecordActionOutcome.Success()
    }

    suspend fun syncRemaining(task: Task, minutes: Int) = runAction {
        workSessionUseCases.savePersonalEstimate(task, minutes)
        RecordActionOutcome.Success("个人剩余估时已同步")
    }

    suspend fun setSessionStepDone(session: WorkSession, stepId: String, done: Boolean) = runAction {
        workSessionUseCases.setStepDone(session, stepId, done)
        RecordActionOutcome.Success()
    }

    suspend fun saveWorkSession(
        draft: WorkSessionEditDraft,
        confirmed: WorkSessionConfirmation? = null,
        original: WorkSession? = null,
    ): RecordActionOutcome = runAction {
        val detail = currentSessionDetail() ?: return@runAction RecordActionOutcome.Failed("工作时段已不可用，请刷新后重试。")
        val result = workSessionUseCases.update(
            sessionId = detail.session.id,
            draft = draft,
            expectedOriginal = original ?: detail.session,
            confirmed = confirmed,
            zone = zone,
        )
        when (result) {
            is WorkSessionSaveResult.Saved -> RecordActionOutcome.Success("已保存时段设置")
            is WorkSessionSaveResult.NeedsConfirmation ->
                RecordActionOutcome.NeedsWorkSessionConfirmation(result.confirmation)
        }
    }

    suspend fun rescheduleWorkSession(
        startsAt: Long,
        endsAt: Long,
        confirmed: WorkSessionConfirmation? = null,
        original: WorkSession? = null,
    ): RecordActionOutcome = runAction {
        val detail = currentSessionDetail() ?: return@runAction RecordActionOutcome.Failed("工作时段已不可用，请刷新后重试。")
        val result = workSessionUseCases.reschedule(
            sessionId = detail.session.id,
            startsAt = startsAt,
            endsAt = endsAt,
            expectedOriginal = original ?: detail.session,
            confirmed = confirmed,
            zone = zone,
        )
        when (result) {
            is WorkSessionSaveResult.Saved -> RecordActionOutcome.Success("改期已保存")
            is WorkSessionSaveResult.NeedsConfirmation ->
                RecordActionOutcome.NeedsWorkSessionConfirmation(result.confirmation)
        }
    }

    suspend fun changeCurrentWorkSessionStatus(status: WorkSessionStatus): RecordActionOutcome = runAction {
        val detail = currentSessionDetail() ?: return@runAction RecordActionOutcome.Failed("工作时段已不可用。")
        workSessionUseCases.changeStatus(
            sessionId = detail.session.id,
            status = status,
            expectedOriginal = detail.session,
        )
        mutableState.update { it.copy(activeFocusSegmentStartMillis = null) }
        val msg = if (status == WorkSessionStatus.COMPLETED) {
            "本时段已完成（关联任务状态不变）"
        } else {
            "本时段已取消"
        }
        RecordActionOutcome.Success(msg)
    }

    suspend fun deleteCurrentWorkSession(): RecordActionOutcome = runAction {
        val detail = currentSessionDetail() ?: return@runAction RecordActionOutcome.Failed("工作时段已不可用。")
        val deleted = workSessionUseCases.delete(
            sessionId = detail.session.id,
            expectedOriginal = detail.session,
        )
        if (deleted) {
            mutableState.update { it.copy(activeFocusSegmentStartMillis = null) }
            RecordActionOutcome.Success("工作时段已删除", navigateBack = true)
        } else {
            RecordActionOutcome.Failed("时段已不存在或已被移除。")
        }
    }

    suspend fun startOrResumeFocus(): RecordActionOutcome = runAction {
        val content = mutableState.value.content as? RecordDetailContent.SessionContent
            ?: return@runAction RecordActionOutcome.Failed("工作时段已不可用。")
        val now = clock()
        val open = content.openFocusSession
        when (open?.status) {
            FocusSessionStatus.PAUSED -> {
                focusUseCases.resume(open.id)
                mutableState.update { it.copy(activeFocusSegmentStartMillis = now, nowMillis = now) }
                RecordActionOutcome.Success("已继续专注")
            }
            FocusSessionStatus.ACTIVE -> RecordActionOutcome.Success()
            else -> {
                focusUseCases.start(workSessionId = content.detail.session.id, startedAt = now)
                mutableState.update { it.copy(activeFocusSegmentStartMillis = now, nowMillis = now) }
                RecordActionOutcome.Success("已开始专注计时")
            }
        }
    }

    suspend fun pauseFocus(): RecordActionOutcome = runAction {
        val content = mutableState.value.content as? RecordDetailContent.SessionContent
            ?: return@runAction RecordActionOutcome.Failed("工作时段已不可用。")
        val open = content.openFocusSession?.takeIf { it.status == FocusSessionStatus.ACTIVE }
            ?: return@runAction RecordActionOutcome.Failed("当前没有进行中的专注会话。")
        val now = clock()
        val segment = buildForegroundSegment(open.id, mutableState.value.activeFocusSegmentStartMillis, now)
        focusUseCases.pause(sessionId = open.id, finalSegment = segment)
        mutableState.update { it.copy(activeFocusSegmentStartMillis = null, nowMillis = now) }
        RecordActionOutcome.Success("专注已暂停")
    }

    suspend fun finishFocus(
        feedback: String?,
        interrupted: Boolean = false,
    ): RecordActionOutcome = runAction {
        val content = mutableState.value.content as? RecordDetailContent.SessionContent
            ?: return@runAction RecordActionOutcome.Failed("工作时段已不可用。")
        val open = content.openFocusSession
            ?: return@runAction RecordActionOutcome.Failed("当前没有可结束的专注会话。")
        val now = clock()
        val segment = if (open.status == FocusSessionStatus.ACTIVE) {
            buildForegroundSegment(open.id, mutableState.value.activeFocusSegmentStartMillis, now)
        } else {
            null
        }
        val safeEndedAt = now.coerceAtLeast(open.startedAt + 1L)
        focusUseCases.finish(
            sessionId = open.id,
            endedAt = safeEndedAt,
            feedback = feedback?.trim()?.ifEmpty { null },
            finalSegment = segment,
            interrupted = interrupted,
        )
        mutableState.update { it.copy(activeFocusSegmentStartMillis = null, nowMillis = now) }
        RecordActionOutcome.Success("专注记录已保存")
    }

    private fun buildForegroundSegment(sessionId: String, startedAt: Long?, endedAt: Long): FocusSegment? {
        if (startedAt == null || endedAt <= startedAt) return null
        val id = UUID.randomUUID().toString()
        return FocusSegment(
            id = id,
            sessionId = sessionId,
            clientSegmentId = id,
            startsAt = startedAt,
            endsAt = endedAt,
            mode = FocusMode.FOREGROUND,
        )
    }

    private fun currentTask() = (mutableState.value.content as? RecordDetailContent.TaskContent)?.detail?.task
    private fun currentEventDetail() = (mutableState.value.content as? RecordDetailContent.EventContent)?.detail
    private fun currentSessionDetail() = (mutableState.value.content as? RecordDetailContent.SessionContent)?.detail

    private suspend fun runAction(block: suspend () -> RecordActionOutcome): RecordActionOutcome {
        if (mutableState.value.busy) return RecordActionOutcome.Failed("操作进行中，请稍候。")
        mutableState.update { it.copy(busy = true) }
        return try {
            snapshotMutex.withLock {
                val outcome = block()
                if (outcome is RecordActionOutcome.Success && !outcome.navigateBack) loadSnapshot()
                outcome
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IllegalArgumentException) {
            RecordActionOutcome.Failed(error.message ?: "输入或操作不符合规则，请核对后重试。")
        } catch (error: IllegalStateException) {
            RecordActionOutcome.Failed(error.message ?: "当前状态无法完成此操作，请刷新后重试。")
        } catch (_: Exception) {
            RecordActionOutcome.Failed("操作失败，输入已保留，请重试。")
        } finally {
            mutableState.update { it.copy(busy = false) }
        }
    }
}
