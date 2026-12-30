package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kaixu.core.platform.CalendarDate
import com.kaixu.desktop.presentation.ui.records.FutureSessionsDialog
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordConfirmModal
import com.kaixu.desktop.presentation.ui.records.RecordEventScopeModal
import com.kaixu.desktop.presentation.ui.records.RecordFixedEventConflictModal
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordWorkSessionConflictModal
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.desktop.presentation.ui.records.RepeatUntilInput
import com.kaixu.domain.model.scheduling.EditScope
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.scheduling.FixedEventTarget
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionDraft
import com.kaixu.domain.model.scheduling.WorkSessionSaveResult
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.scheduling.openFocusIds
import com.kaixu.domain.model.scheduling.plannedDurationMillis
import com.kaixu.domain.model.scheduling.resolveMilestones
import com.kaixu.domain.model.scheduling.summary
import com.kaixu.domain.model.scheduling.toEditDraft
import com.kaixu.domain.model.tasks.CompleteTaskResult
import com.kaixu.domain.model.tasks.FutureSessionPolicy
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.model.tasks.TaskDraft
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.model.tasks.localDateOrNull
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.repository.WorkSessionSync
import com.kaixu.domain.usecase.scheduling.FixedEventConfirmation
import com.kaixu.domain.usecase.scheduling.FixedEventSaveResult
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.scheduling.WorkSessionSlot
import com.kaixu.domain.usecase.scheduling.WorkSessionSuggestions
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import com.kaixu.domain.usecase.tasks.TaskUseCases
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class CalendarPlanRequest(
    val taskId: String,
    val workspaceId: String?,
    val draft: WorkSessionDraft? = null,
)

/** 时间轴只提供入口。使用详情快照，避免读到跨天切片的时间或被任务筛选隐藏的字段。 */
internal class CalendarDrawerEditor(
    private val scope: CoroutineScope,
    private val events: FixedEventUseCases,
    private val tasks: TaskUseCases,
    private val sessions: WorkSessionUseCases,
) {
    var draft by mutableStateOf(CalendarEditorDraft())
        private set
    var planning by mutableStateOf<CalendarPlanRequest?>(null)
        private set
    var managing by mutableStateOf<SessionRequest?>(null)
        private set
    var smartAdjustOpen by mutableStateOf(false)
        private set
    var smartAdjustEarliest by mutableStateOf<LocalDate?>(null)
        private set
    var smartAdjustLoading by mutableStateOf(false)
        private set
    var smartAdjustError by mutableStateOf<String?>(null)
        private set
    private val smartAdjustSnapshots = mutableStateMapOf<LocalDate, WorkSessionSuggestions>()
    val smartAdjustSnapshotCount get() = smartAdjustSnapshots.size
    private var smartAdjustJob: Job? = null
    private var initial by mutableStateOf(draft)
    private var loading: Job? = null
    private var writing: Job? = null
    val changed get() = draft != initial
    val sessionSync: WorkSessionSync? get() = sessions.sync
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var prompt by mutableStateOf<DrawerPrompt?>(null)

    private fun resetSmartAdjust() {
        smartAdjustJob?.cancel()
        smartAdjustJob = null
        smartAdjustOpen = false
        smartAdjustEarliest = null
        smartAdjustLoading = false
        smartAdjustError = null
        smartAdjustSnapshots.clear()
    }

    fun reset(value: CalendarEditorDraft = CalendarEditorDraft()) {
        loading?.cancel()
        resetSmartAdjust()
        error = null
        prompt = null
        planning = null
        managing = null
        draft = value
        initial = value
    }

    fun toggleSmartAdjust() {
        if (smartAdjustOpen) {
            smartAdjustJob?.cancel()
            smartAdjustOpen = false
            smartAdjustLoading = false
            smartAdjustError = null
            return
        }
        val current = draft.session ?: return
        if (busy || draft.sessionDetail?.canEdit != true || current.taskId == null) return
        val today = dayOf(System.currentTimeMillis())
        val base = runCatching { LocalDate.parse(draft.date) }.getOrNull()?.takeIf { !it.isBefore(today) } ?: today
        smartAdjustOpen = true
        smartAdjustEarliest = base
        loadSmartAdjust(base)
    }

    fun updateSmartAdjustEarliest(date: LocalDate) {
        if (busy || !smartAdjustOpen) return
        smartAdjustEarliest = date
        loadSmartAdjust(date)
    }

    fun retrySmartAdjust() {
        val earliest = smartAdjustEarliest ?: dayOf(System.currentTimeMillis())
        smartAdjustSnapshots.clear()
        loadSmartAdjust(earliest)
    }

    private fun loadSmartAdjust(fromDate: LocalDate) {
        val current = draft.session ?: return
        val taskId = current.taskId ?: return
        if (coveringSmartSnapshot(fromDate) != null) {
            smartAdjustError = null
            smartAdjustLoading = false
            return
        }
        smartAdjustJob?.cancel()
        smartAdjustLoading = true
        smartAdjustError = null
        smartAdjustJob = scope.launch {
            try {
                val data = sessions.suggestSlots(
                    taskId = taskId,
                    nowMillis = System.currentTimeMillis(),
                    fromDate = fromDate.toString(),
                    zone = RecordZone,
                    editing = current,
                )
                smartAdjustSnapshots[fromDate] = data
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                smartAdjustError = (failure as? IllegalArgumentException)?.message ?: "读取空闲时段失败，请重试。"
            } finally {
                smartAdjustLoading = false
            }
        }
    }

    private fun coveringSmartSnapshot(target: LocalDate): WorkSessionSuggestions? {
        smartAdjustSnapshots[target]?.let { return it }
        return smartAdjustSnapshots.entries
            .filter { (start, _) -> !target.isBefore(start) && target.isBefore(start.plusDays(7)) }
            .maxByOrNull { it.key }
            ?.value
    }

    fun smartAdjustCandidates(limit: Int = 4): List<WorkSessionSlot> {
        val earliest = smartAdjustEarliest ?: return emptyList()
        val snapshot = coveringSmartSnapshot(earliest) ?: return emptyList()
        val minutes = currentSessionDurationMinutes()
        return computeSlotCandidates(snapshot, earliest, minutes, limit = limit)
    }

    private fun currentSessionDurationMinutes(): Int {
        val original = draft.session
        val parsed = runCatching { draft.times(original?.startsAt, original?.endsAt) }.getOrNull()
        val millis = parsed?.let { (s, e) -> e - s } ?: original?.plannedDurationMillis ?: (60 * MINUTE_MS)
        return (millis / MINUTE_MS).toInt().coerceAtLeast(1)
    }

    fun applySmartCandidate(slot: WorkSessionSlot) {
        if (busy || draft.readOnlyHint != null) return
        change(draft.withTimes(slot.startsAt, slot.endsAt))
    }

    fun updateSmartStartClock(text: String) {
        if (busy || draft.readOnlyHint != null) return
        val durationMinutes = currentSessionDurationMinutes()
        val startDay = runCatching { LocalDate.parse(draft.date) }.getOrNull()
        val startMs = if (startDay != null) {
            clockMillis(text)?.let { RecordZone.atLocalDateTimeMillis(startDay.toString(), it) }
        } else null
        val updated = if (startDay != null && startMs != null) {
            val endMs = startMs + durationMinutes * MINUTE_MS
            val endDay = dayOf(endMs)
            draft.copy(
                startTimeText = RecordTimeFormatter.formatClock(startMs),
                endTimeText = RecordTimeFormatter.formatClock(endMs),
                endDate = endDay.toString().takeUnless { it == startDay.toString() },
            )
        } else {
            draft.copy(startTimeText = text)
        }
        change(updated)
    }

    fun currentSessionPreview(): Pair<List<CalendarPreviewSessionItem>, Set<String>> {
        val original = draft.session ?: return emptyList<CalendarPreviewSessionItem>() to emptySet()
        if (!smartAdjustOpen && !changed) return emptyList<CalendarPreviewSessionItem>() to emptySet()
        val range = runCatching { draft.times(original.startsAt, original.endsAt) }.getOrNull()
            ?: return emptyList<CalendarPreviewSessionItem>() to emptySet()
        val (start, end) = range
        if (start == original.startsAt && end == original.endsAt && draft.milestones == original.milestones) {
            return emptyList<CalendarPreviewSessionItem>() to emptySet()
        }
        val item = CalendarPreviewSessionItem(
            sessionId = original.id,
            taskId = original.taskId,
            title = draft.linkedTaskTitle ?: "个人时段",
            milestoneSummary = draft.sessionDetail?.task?.resolveMilestones(draft.milestones)?.summary(),
            startsAt = start,
            endsAt = end,
            isDraft = true,
        )
        return listOf(item) to setOf(original.id)
    }

    fun openSessionPlanner() = toggleSmartAdjust()

    fun openSessionConflictReview() {
        if (busy) return
        draft.session?.let { managing = SessionRequest(it, SessionOperation.MANAGE) }
    }

    fun toggleSessionLock() {
        val current = draft.session ?: return
        if (draft.sessionDetail?.canEdit != true) return
        submit {
            val updated = sessions.setLocked(current, !current.isLocked)
            draft = draft.copy(
                session = updated,
                sessionDetail = draft.sessionDetail?.copy(session = updated),
            )
            initial = initial.copy(
                session = updated,
                sessionDetail = initial.sessionDetail?.copy(session = updated),
            )
        }
    }

    fun applySessionAction(operation: SessionOperation, onApplied: () -> Unit) {
        val detail = draft.sessionDetail ?: return
        val original = draft.session ?: return
        val openFocusIds = detail.focusSessions.openFocusIds()
        submit(onSuccess = onApplied) {
            when (operation) {
                SessionOperation.COMPLETE -> sessions.changeStatus(original.id, WorkSessionStatus.COMPLETED, original, openFocusIds)
                SessionOperation.CANCEL -> sessions.changeStatus(original.id, WorkSessionStatus.CANCELLED, original, openFocusIds)
                SessionOperation.DELETE -> check(sessions.delete(original.id, original, openFocusIds)) { "时段已移除，请返回刷新。" }
                else -> return@submit
            }
            reset()
        }
    }

    fun dismissSession() {
        managing = null
    }

    fun planTask(task: CalendarTaskCardModel) {
        if (task.canPlan && !task.isCompleted) leave {
            planning = CalendarPlanRequest(task.id, task.workspaceId)
        }
    }

    // 复制侧栏当前值。放弃多段编辑时，侧栏仍保留切换前的输入。
    fun planDraft() {
        if (busy || !draft.isCreating || draft.kind != CalendarEditorKind.WORK_SESSION || draft.readOnlyHint != null) return
        val taskId = draft.linkedTaskId ?: return
        try {
            val (start, end) = draft.times(null, null)
            error = null
            planning = CalendarPlanRequest(
                taskId, draft.workspaceId, WorkSessionDraft(taskId, start, end, id = draft.draftId, note = draft.description),
            )
        } catch (invalid: IllegalArgumentException) {
            error = invalid.message
        }
    }

    fun dismissPlanner() {
        planning = null
    }

    fun cancel() = reset(initial)

    fun invalidate() {
        writing?.cancel()
        reset()
    }

    fun change(value: CalendarEditorDraft) {
        if (busy || draft.readOnlyHint != null || value.draftId != draft.draftId) return
        loading?.cancel()
        draft = if (value.kind == CalendarEditorKind.FIXED_EVENT && value.date != draft.date) {
            value.copy(repeatUntil = value.repeatUntil.onStartChanged(draft.date, value.date, value.repeatEnabled))
        } else value
        error = draft.repeatError
    }

    fun open(target: LocalRecordTarget, show: (CalendarEditorDraft) -> Unit) {
        if (busy) return
        loading?.cancel()
        loading = scope.launch {
            try {
                val value = checkNotNull(load(target))
                loading = null
                show(value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                prompt = DrawerPrompt.Failure("事项已变更或不可访问，请刷新日程。")
            }
        }
    }

    fun leave(action: () -> Unit) {
        if (busy) return
        loading?.cancel()
        if (changed) prompt = DrawerPrompt.Discard(action) else action()
    }

    private fun submit(
        failureMessage: String? = null,
        onSuccess: (() -> Unit)? = null,
        action: suspend () -> Unit,
    ) {
        if (busy) return
        loading?.cancel()
        busy = true
        error = null
        prompt = null
        writing = scope.launch {
            var succeeded = false
            try {
                action()
                succeeded = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (failureMessage != null) prompt = DrawerPrompt.Failure(failureMessage)
                else error = when (failure) {
                    is IllegalArgumentException, is IllegalStateException -> failure.message
                    else -> null
                } ?: "保存失败，请重试。"
            } finally {
                busy = false
            }
            if (succeeded) onSuccess?.invoke()
        }
    }

    fun save(onSaved: () -> Unit) {
        if (busy || draft.readOnlyHint != null || (!draft.isCreating && !changed)) return
        loading?.cancel()
        draft.repeatError?.let { error = it; return }
        if (draft.isOccurrence) prompt = DrawerPrompt.Scope
        else persist(onSaved)
    }

    private fun persist(
        onSaved: () -> Unit,
        editScope: EditScope = EditScope.THIS_OCCURRENCE,
        eventConfirmation: FixedEventConfirmation? = null,
        sessionConfirmation: WorkSessionConfirmation? = null,
    ) {
        val input = draft
        submit {
            when (input.kind) {
                CalendarEditorKind.TASK -> saveTask(input)
                CalendarEditorKind.FIXED_EVENT -> {
                    val result = saveEvent(input, editScope, eventConfirmation)
                    if (result is FixedEventSaveResult.NeedsConfirmation) {
                        prompt = DrawerPrompt.EventConflict(editScope, result.confirmation)
                        return@submit
                    }
                }
                CalendarEditorKind.WORK_SESSION -> {
                    val result = saveSession(input, sessionConfirmation)
                    if (result is WorkSessionSaveResult.NeedsConfirmation) {
                        prompt = DrawerPrompt.SessionConflict(result.confirmation)
                        return@submit
                    }
                }
            }
            initial = input
            onSaved()
        }
    }

    fun toggleTask(
        task: CalendarTaskCardModel,
        policy: FutureSessionPolicy? = null,
        reviewed: CompleteTaskResult.NeedsFutureSessionDecision? = null,
    ) {
        if (!task.canEdit) return
        submit("任务状态未更新，请刷新后重试。") {
            if (task.isCompleted) tasks.reopen(task.id)
            else {
                val result = tasks.complete(task.id, policy = policy, reviewed = reviewed)
                if (result is CompleteTaskResult.NeedsFutureSessionDecision) {
                    prompt = DrawerPrompt.Complete(task, result)
                }
            }
        }
    }

    @Composable
    fun Dialogs(onSaved: () -> Unit) {
        val dismiss = { prompt = null }
        when (val action = prompt) {
            null -> Unit
            DrawerPrompt.Scope -> RecordEventScopeModal(
                date = requireNotNull(draft.target?.occurrenceDate ?: draft.event?.record?.originalDate),
                ruleChanged = draft.ruleChanged,
                busy = busy,
                onDismiss = dismiss,
                onSelect = { persist(onSaved, editScope = it) },
            )
            is DrawerPrompt.EventConflict -> RecordFixedEventConflictModal(
                action.confirmation, busy,
                onConfirm = { persist(onSaved, action.scope, eventConfirmation = action.confirmation) },
                onDismiss = dismiss,
            )
            is DrawerPrompt.SessionConflict -> RecordWorkSessionConflictModal(
                action.confirmation, busy,
                onConfirm = { persist(onSaved, sessionConfirmation = action.confirmation) },
                onDismiss = dismiss,
            )
            is DrawerPrompt.Complete -> FutureSessionsDialog(action.decision, busy, dismiss) {
                toggleTask(action.task, it, action.decision)
            }
            is DrawerPrompt.Discard -> RecordConfirmModal(
                title = "放弃未保存的修改？",
                message = "离开后将丢弃当前草稿。",
                confirmLabel = "放弃修改",
                confirmTag = "schedule-editor-discard",
                onConfirm = {
                    cancel()
                    action.proceed()
                },
                onDismiss = dismiss,
            )
            is DrawerPrompt.Failure -> RecordConfirmModal(
                title = "操作未完成", message = action.message, confirmLabel = "知道了",
                danger = false, onConfirm = dismiss, onDismiss = dismiss,
            )
        }
    }

    private suspend fun load(target: LocalRecordTarget): CalendarEditorDraft? {
        val base = CalendarEditorDraft(target = target)
        return when (target.kind) {
            RecordKind.EVENT -> {
                val key = target.occurrenceDate?.let { FixedEventTarget.Occurrence(target.id, it) }
                    ?: FixedEventTarget.SingleOrSeries(target.id)
                val detail = events.getDetail(key, RecordZone) ?: return null
                val draft = detail.initialDraft
                base.withTimes(draft.startsAt, draft.endsAt).copy(
                    event = detail,
                    kind = CalendarEditorKind.FIXED_EVENT,
                    title = draft.title,
                    description = draft.description.orEmpty(),
                    workspaceId = draft.workspaceId,
                    workspaceName = detail.workspace?.name,
                    reminderMinutes = draft.reminderOffsetMinutes,
                    repeatEnabled = draft.repeatWeekdays != null,
                    repeatWeekdays = draft.repeatWeekdays.orEmpty(),
                    repeatUntil = RepeatUntilInput(draft.repeatUntil.orEmpty()),
                    readOnlyHint = when {
                        detail.isSharedReadOnly -> "共享事件 · 仅创建者可编辑"
                        detail.workspaceArchived -> "工作区已归档，事件只读"
                        !detail.canEdit -> "事件只读"
                        else -> null
                    },
                )
            }
            RecordKind.TASK -> {
                val detail = tasks.getDetail(target.id, zone = RecordZone) ?: return null
                val task = detail.task
                base.copy(
                    task = task,
                    title = task.title,
                    description = task.description.orEmpty(),
                    workspaceId = task.workspaceId,
                    workspaceName = detail.workspace?.name,
                    priority = task.priority,
                    estimatedMinutes = task.estimatedMinutes,
                    deadlineDateText = task.deadline.localDateOrNull(RecordZone).orEmpty(),
                    deadlineTimeText = task.deadlineAt?.let(::millisToClock).orEmpty(),
                    readOnlyHint = when {
                        detail.workspace?.status == WorkspaceStatus.ARCHIVED -> "工作区已归档，任务只读"
                        !detail.canEdit -> "任务只读"
                        else -> null
                    },
                )
            }
            RecordKind.SESSION -> {
                val detail = sessions.getDetail(target.id) ?: return null
                val session = detail.session
                base.withTimes(session.startsAt, session.endsAt).copy(
                    session = session,
                    sessionDetail = detail,
                    kind = CalendarEditorKind.WORK_SESSION,
                    linkedTaskId = session.taskId,
                    linkedTaskTitle = detail.task?.title,
                    milestones = session.milestones,
                    workspaceId = detail.task?.workspaceId,
                    workspaceName = detail.workspace?.name,
                    description = session.note.orEmpty(),
                    readOnlyHint = when {
                        !detail.canEdit -> "时段只读"
                        else -> null
                    },
                )
            }
        }
    }

    private fun CalendarEditorDraft.withTimes(start: Long, end: Long): CalendarEditorDraft {
        val day = RecordZone.localDateOf(start)
        return copy(
            date = day,
            endDate = RecordZone.localDateOf(end).takeUnless { it == day },
            startTimeText = millisToClock(start),
            endTimeText = millisToClock(end),
        )
    }

    private suspend fun saveTask(input: CalendarEditorDraft) {
        val original = input.task
        val date = input.deadlineDateText.trim()
        val clock = input.deadlineTimeText.trim()
        val deadline = when {
            clock.isNotEmpty() -> TaskDeadline.ExactTime(timestamp(date, clock, original?.deadlineAt))
            date.isNotEmpty() -> TaskDeadline.DateOnly(date)
            else -> TaskDeadline.None
        }
        val draft = TaskDraft(
            title = input.title,
            description = input.description.ifBlank { null },
            deadline = deadline,
            workspaceId = input.workspaceId,
            priority = input.priority,
            estimatedMinutes = input.estimatedMinutes,
            blockedNote = original?.blockedNote,
        )
        if (original == null) tasks.createFromDraft(draft)
        else tasks.updateFromDraft(original.id, draft, expectedOriginal = original)
    }

    private suspend fun saveEvent(
        input: CalendarEditorDraft,
        scope: EditScope,
        confirmed: FixedEventConfirmation?,
    ): FixedEventSaveResult {
        val detail = input.event
        val (start, end) = input.times(detail?.occurrenceStart, detail?.occurrenceEnd)
        val until = input.repeatUntil.text.trim()
        if (input.repeatEnabled && !input.isOccurrence) {
            require(input.repeatWeekdays.isNotEmpty()) { "请至少选择一个重复星期" }
            require(CalendarDate.isValidDate(until)) { "请输入有效的重复截止日期" }
            val first = RecordZone.localDateOf(start)
            val span = CalendarDate.daysBetween(first, until)
            require((0L..minOf(6L, span)).any { offset ->
                CalendarDate.isoWeekday(CalendarDate.plusDays(first, offset)) in input.repeatWeekdays
            }) { "所选日期范围内没有对应的重复日" }
        }
        val draft = FixedEventDraft(
            title = input.title,
            startsAt = start,
            endsAt = end,
            description = input.description.ifBlank { null },
            workspaceId = input.workspaceId,
            reminderOffsetMinutes = input.reminderMinutes,
            repeatWeekdays = input.repeatWeekdays.takeIf { input.repeatEnabled },
            repeatUntil = until.takeIf { input.repeatEnabled },
        )
        if (detail == null) return events.create(draft, confirmed, RecordZone)
        val current = events.getDetail(detail.target, RecordZone)
        check(current?.canEdit == true && current.initialDraft == detail.initialDraft &&
            current.record.id == detail.record.id) { "事件已变更或不可编辑，请重新打开。" }
        return events.update(detail.target, draft, scope, confirmed, RecordZone)
    }

    private suspend fun saveSession(input: CalendarEditorDraft, confirmed: WorkSessionConfirmation?): WorkSessionSaveResult {
        val original = input.session
        val (start, end) = input.times(original?.startsAt, original?.endsAt)
        val note = input.description.trim().ifBlank { null }
        if (original != null) {
            val draft = original.toEditDraft().copy(
                startsAt = start,
                endsAt = end,
                note = note,
                milestones = input.milestones,
            )
            return sessions.update(original.id, draft, original, confirmed, RecordZone)
        }
        val draft = WorkSessionDraft(
            taskId = requireNotNull(input.linkedTaskId) { "请选择关联任务" },
            startsAt = start, endsAt = end, note = note, id = input.draftId, milestones = input.milestones,
        )
        return sessions.create(draft, confirmed, RecordZone)
    }

    private fun CalendarEditorDraft.times(start: Long?, end: Long?): Pair<Long, Long> {
        val from = timestamp(date, startTimeText, start)
        val until = timestamp(endDate ?: date, endTimeText, end)
        require(until > from) { "结束时间必须晚于开始时间" }
        return from to until
    }

    // 输入框显示到分钟，未改动时保留原始时间戳的秒和毫秒。同时兼容 0930 / 2100 等紧凑输入。
    private fun timestamp(date: String, clock: String, original: Long?): Long {
        val normalizedClock = clockMillis(clock)?.let { RecordTimeFormatter.formatClock(RecordZone.atLocalDateTimeMillis(date, it)) } ?: clock
        if (original != null && RecordZone.localDateOf(original) == date && millisToClock(original) == normalizedClock) {
            return original
        }
        return requireNotNull(RecordTimeFormatter.parseDateAndClock(date, normalizedClock)) { "请输入有效的日期和时间" }
    }
}

private sealed interface DrawerPrompt {
    data object Scope : DrawerPrompt
    data class EventConflict(val scope: EditScope, val confirmation: FixedEventConfirmation) : DrawerPrompt
    data class SessionConflict(val confirmation: WorkSessionConfirmation) : DrawerPrompt
    data class Complete(val task: CalendarTaskCardModel, val decision: CompleteTaskResult.NeedsFutureSessionDecision) : DrawerPrompt
    data class Discard(val proceed: () -> Unit) : DrawerPrompt
    data class Failure(val message: String) : DrawerPrompt
}
