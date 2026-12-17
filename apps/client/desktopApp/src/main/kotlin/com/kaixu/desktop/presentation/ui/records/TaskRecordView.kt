package com.kaixu.desktop.presentation.ui.records

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopRecordGlyphKind
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.scheduling.SessionManagementDialog
import com.kaixu.desktop.presentation.ui.scheduling.SessionOperation
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import com.kaixu.desktop.presentation.ui.scheduling.WorkSessionPlannerDialog
import com.kaixu.desktop.presentation.ui.scheduling.PersonalEstimateEditor
import com.kaixu.desktop.presentation.ui.scheduling.PersonalEstimateButton
import com.kaixu.domain.usecase.scheduling.SessionWorkload
import com.kaixu.desktop.presentation.viewmodel.records.RecordActionOutcome
import com.kaixu.desktop.presentation.viewmodel.records.RecordDetailContent
import com.kaixu.desktop.presentation.viewmodel.records.RecordDetailViewModel
import com.kaixu.domain.model.scheduling.TaskWorkSessionItem
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionDraft
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.CompleteTaskResult
import com.kaixu.domain.model.tasks.FutureSessionPolicy
import com.kaixu.domain.model.resources.isResourceHttpUrl
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.model.tasks.TaskDraft
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.model.tasks.toDraft
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import com.kaixu.domain.validation.tasks.TaskInput
import com.kaixu.domain.validation.tasks.TaskTitle
import kotlinx.coroutines.launch
import java.util.UUID

private enum class TaskRightView { LIST, SCHEDULE_NEW }
private enum class TaskDeadlineMode { NONE, DATE, EXACT }

private data class TaskEditFormState(
    val title: String,
    val description: String,
    val status: TaskStatus,
    val priority: TaskPriority,
    val workspaceId: String?,
    val deadlineMode: TaskDeadlineMode,
    val deadlineDate: String,
    val deadlineClock: String,
    val estimatedMinutesText: String,
    val blockedNote: String,
    val remaining: String,
    val original: Task,
    val assignee: PreviewCollaborator,
    val stages: List<PreviewTaskStage>,
    val links: RecordLinks,
    val originalIds: Set<String>,
) {
    companion object {
        fun from(task: Task, today: String, extras: TaskExtensionState, ids: Set<String>): TaskEditFormState {
            val (mode, date, clock) = when (val dl = task.deadline) {
                TaskDeadline.None -> Triple(TaskDeadlineMode.NONE, today, "23:00")
                is TaskDeadline.DateOnly -> Triple(TaskDeadlineMode.DATE, dl.date, "23:00")
                is TaskDeadline.ExactTime -> Triple(
                    TaskDeadlineMode.EXACT,
                    RecordZone.localDateOf(dl.epochMillis),
                    RecordTimeFormatter.formatClock(dl.epochMillis),
                )
            }
            return TaskEditFormState(
                title = task.title,
                description = task.description.orEmpty(),
                status = task.status,
                priority = task.priority,
                workspaceId = task.workspaceId,
                deadlineMode = mode,
                deadlineDate = date,
                deadlineClock = clock,
                estimatedMinutesText = task.estimatedMinutes?.toString().orEmpty(),
                blockedNote = task.blockedNote.orEmpty(),
                remaining = task.personalEstimate.minutes?.toString().orEmpty(),
                original = task,
                assignee = extras.assignee,
                stages = extras.stages,
                links = RecordLinks(workspaceIds = ids),
                originalIds = ids,
            )
        }
    }
}

private data class NewSessionFormState(
    val time: RecordTimeInput,
    val note: String = "",
    val stageId: String? = null,
    val focusTargetMinutesText: String = "",
    val error: String? = null,
) {
    constructor(date: String) : this(RecordTimeInput(date, "19:00", "20:00"))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskRecordView(
    content: RecordDetailContent.TaskContent,
    workSessionUseCases: WorkSessionUseCases,
    nowMillis: Long,
    busy: Boolean,
    viewModel: RecordDetailViewModel,
    extensions: RecordExtensionStore,
    onBack: () -> Unit,
    onOpenRecord: (LocalRecordTarget) -> Unit,
    onOpenWorkspace: (String) -> Unit,
    onOpenResource: (String) -> Unit = {},
    onToast: (String) -> Unit,
) {
    val palette = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    val detail = content.detail
    val task = detail.task
    val workspace = detail.workspace
    val sessions = content.sessions
    val today = remember(nowMillis) { RecordZone.localDateOf(nowMillis) }
    val isCompleted = task.status == TaskStatus.COMPLETED

    val work = workSessionUseCases.workload(task, sessions.items.map { it.session }, nowMillis, RecordZone)
    val extState = extensions.taskStateFor(task)
    var editingPersonal by remember(task.id) { mutableStateOf(false) }
    if (editingPersonal) PersonalEstimateEditor(task, work, workSessionUseCases,
        onClose = { editingPersonal = false }, onSaved = {
            editingPersonal = false
            viewModel.refresh()
        })
    fun currentDraft() = TaskEditFormState.from(task, today, extState, content.linkedResourceIds)
    val editor = remember(task.id) { RecordEditState(currentDraft()) }
    var form by editor.draft
    val editing = editor.editing

    var rightView by remember(task.id) { mutableStateOf(TaskRightView.LIST) }
    var showCancelled by remember(task.id) { mutableStateOf(false) }
    var planning by remember(task.id) { mutableStateOf(false) }
    var newSessionForm by remember(task.id) { mutableStateOf(NewSessionFormState(date = today)) }

    var futureSessionsPrompt by remember(task.id) { mutableStateOf<CompleteTaskResult.NeedsFutureSessionDecision?>(null) }
    var pendingSessionConflict by remember(task.id) { mutableStateOf<Pair<WorkSessionDraft, WorkSessionConfirmation>?>(null) }
    var confirmDeleteTask by remember(task.id) { mutableStateOf(false) }

    var aiModalOpen by remember(task.id) { mutableStateOf(false) }
    var aiItems by remember(task.id) { mutableStateOf(extensions.buildAiSuggestions()) }

    var sessionRequest by remember(task.id) { mutableStateOf<SessionRequest?>(null) }
    sessionRequest?.let { request ->
        SessionManagementDialog(request, workSessionUseCases, onDismiss = { sessionRequest = null }) { operation, _ ->
            sessionRequest = null
            onToast(operation.feedback)
        }
    }
    if (planning) {
        WorkSessionPlannerDialog(task.id, workSessionUseCases, onDismiss = { planning = false },
            onSaved = { saved ->
                planning = false
                onToast("已保存 ${saved.size} 个个人时段")
            })
    }

    fun saveEdit() {
        val tErr = TaskTitle.errorOrNull(form.title)
        if (tErr != null) {
            editor.titleError = tErr
            return
        }
        val parsedDeadline = when (form.deadlineMode) {
            TaskDeadlineMode.NONE -> TaskDeadline.None
            TaskDeadlineMode.DATE -> {
                val clean = form.deadlineDate.trim()
                if (!TaskInput.isValidDate(clean)) {
                    editor.error = "截止日期格式需为 YYYY-MM-DD"
                    return
                }
                TaskDeadline.DateOnly(clean)
            }
            TaskDeadlineMode.EXACT -> {
                val millis = RecordTimeFormatter.parseDateAndClock(form.deadlineDate, form.deadlineClock)
                if (millis == null) {
                    editor.error = "截止日期或时刻格式不正确（示例：2026-11-12 与 23:00）"
                    return
                }
                TaskDeadline.ExactTime(millis)
            }
        }
        val estimatedMinutes = form.estimatedMinutesText.trim().takeIf { it.isNotEmpty() }?.let { raw ->
            val v = raw.toIntOrNull()
            if (v == null || v <= 0) {
                editor.error = "预计工时需为正整数（分钟）"
                return
            }
            v
        }
        val remaining = form.remaining.toIntOrNull()
        if (form.remaining.isNotEmpty() && (remaining == null || remaining !in 0..100_000)) {
            onToast("剩余估时应在 0 至 100000 分钟之间")
            return
        }
        if (form.stages.any { it.name.isBlank() || it.estimatedMinutes <= 0 }) {
            onToast("请填写阶段名称和有效分钟数")
            return
        }
        form.links.error()?.let { onToast(it); return }
        editor.clearErrors()
        val draft = TaskDraft(
            title = form.title,
            description = form.description,
            workspaceId = form.workspaceId,
            priority = form.priority,
            deadline = parsedDeadline,
            estimatedMinutes = estimatedMinutes,
            blockedNote = form.blockedNote,
        )
        scope.launch {
            val links = form.links.normalized()
            val outcome = viewModel.saveTaskDraft(
                draft, form.status, form.originalIds, links.workspaceIds,
                links.custom.map { RecordDetailViewModel.NewResource(it.name, it.urlOrPreview, it.isLink) },
                personalChange = if (remaining != form.original.personalEstimate.minutes) form.original to remaining else null,
            )
            when (outcome) {
                is RecordActionOutcome.Success -> {
                    extensions.updateTaskState(task.id, extState) {
                        it.copy(
                            stages = form.stages.map { stage -> stage.copy(name = stage.name.trim()) },
                            assignee = form.assignee,
                        )
                    }
                    editor.close()
                    outcome.message?.let(onToast)
                }
                is RecordActionOutcome.Failed -> editor.error = outcome.message
                else -> Unit
            }
        }
    }

    fun triggerComplete(policy: FutureSessionPolicy? = null) {
        scope.launch {
            when (val outcome = viewModel.completeTask(policy, futureSessionsPrompt)) {
                is RecordActionOutcome.NeedsFutureSessionDecision -> futureSessionsPrompt = outcome.decision
                is RecordActionOutcome.Success -> {
                    futureSessionsPrompt = null
                    editor.close()
                    outcome.message?.let(onToast)
                }
                is RecordActionOutcome.Failed -> onToast(outcome.message)
                else -> Unit
            }
        }
    }

    fun submitNewSession(confirmed: WorkSessionConfirmation? = null, existingDraft: WorkSessionDraft? = null) {
        val draft = existingDraft ?: run {
            val (start, end) = newSessionForm.time.validated {
                newSessionForm = newSessionForm.copy(error = it)
                return
            }
            val targetSec = parseFocusTargetSeconds(newSessionForm.focusTargetMinutesText) {
                newSessionForm = newSessionForm.copy(error = it)
                return
            }
            WorkSessionDraft(
                taskId = task.id,
                startsAt = start,
                endsAt = end,
                note = newSessionForm.note.trim().ifEmpty { null },
                focusTargetSeconds = targetSec,
            )
        }
        newSessionForm = newSessionForm.copy(error = null)
        scope.launch {
            when (val outcome = viewModel.scheduleWorkSessionForTask(draft, confirmed)) {
                is RecordActionOutcome.Success -> {
                    val stageId = newSessionForm.stageId
                    val sessionId = outcome.savedRecordId
                    if (stageId != null && sessionId != null) {
                        val extras = extensions.sessionStateFor(sessionId)
                        extensions.updateSessionState(sessionId, extras) { it.copy(selectedStageId = stageId) }
                    }
                    pendingSessionConflict = null
                    rightView = TaskRightView.LIST
                    newSessionForm = NewSessionFormState(date = today)
                    outcome.message?.let(onToast)
                }
                is RecordActionOutcome.NeedsWorkSessionConfirmation -> {
                    pendingSessionConflict = draft to outcome.confirmation
                }
                is RecordActionOutcome.Failed -> {
                    pendingSessionConflict = null
                    newSessionForm = newSessionForm.copy(error = outcome.message)
                }
                else -> Unit
            }
        }
    }

    val readOnlyNotice = when {
        detail.canEdit -> null
        workspace?.status == WorkspaceStatus.ARCHIVED -> "工作区已归档，任务只读"
        sessions.canScheduleMore -> "任务只读，可安排个人时间"
        else -> "只读"
    }
    val deadlineDisplay = remember(task.deadline, isCompleted, nowMillis) {
        RecordTimeFormatter.formatDeadline(task.deadline, isCompleted, nowMillis)
    }

    val overflowActions = buildList {
        if (detail.canEdit) {
            add(
                RecordOverflowAction(
                    label = "删除任务",
                    icon = RecordMenuIconKind.TRASH,
                    tag = "task-delete-action",
                    danger = true,
                    onClick = { confirmDeleteTask = true },
                ),
            )
        }
    }

    RecordThreePanelScaffold(
        editing = editing && detail.canEdit,
        leftWeight = .58f,
        entranceKey = task.id,
        accentAuraColor = palette.primary,
        banner = {
            RecordHeroBanner(
                kindGlyph = DesktopRecordGlyphKind.TASK_DIAMOND,
                kindLabel = "任务",
                kindAccent = palette.primary,
                title = task.title,
                onBack = onBack,
                workspaceName = workspace?.name,
                workspaceArchived = workspace?.status == WorkspaceStatus.ARCHIVED,
                onOpenWorkspace = workspace?.let { ws -> { onOpenWorkspace(ws.id) } },
                readOnlyNotice = readOnlyNotice,
                titleStruckThrough = isCompleted,
                isEditing = editing && detail.canEdit,
                editingTitle = editing && detail.canEdit,
                titleDraft = form.title,
                titleInputTag = "task-edit-title",
                titleError = editor.titleError,
                onTitleDraftChange = {
                    form = form.copy(title = it)
                    editor.clearErrors()
                },
                actions = {
                    if (detail.canEdit) {
                        RecordEditActions(
                            "task", editor, detail.canEdit, busy,
                            onEdit = { editor.begin(currentDraft()) },
                            onSave = ::saveEdit,
                        ) {
                            if (isCompleted) {
                                DesktopPillButton(
                                    text = "重新打开",
                                    tone = DesktopPillTone.SECONDARY,
                                    enabled = !busy,
                                    onClick = {
                                        scope.launchRecordAction(onToast) { viewModel.reopenTask() }
                                    },
                                    modifier = Modifier.testTag("task-reopen-button"),
                                )
                            } else {
                                DesktopPillButton(
                                    text = "完成任务",
                                    tone = DesktopPillTone.PRIMARY,
                                    enabled = !busy,
                                    onClick = { triggerComplete(null) },
                                    modifier = Modifier.testTag("task-complete-button"),
                                )
                            }
                        }
                    }
                },
                overflowActions = if (editing || busy) emptyList() else overflowActions,
                signals = if (editing) null else {
                    {
                        val (statusLabel, statusBg, statusFg, statusDot) = when (task.status) {
                            TaskStatus.TODO -> RecordStatus("待办", DesktopSurfaceTokens.PillTrackBg, palette.muted, palette.subtle)
                            TaskStatus.IN_PROGRESS -> RecordStatus("进行中", palette.primarySoft, palette.primary, palette.primary)
                            TaskStatus.COMPLETED -> {
                                val suffix = task.completedAt?.let { " · ${RecordTimeFormatter.formatDateTimeCompact(it)}" }.orEmpty()
                                RecordStatus("已完成$suffix", Color(0xFFECFDF5), Color(0xFF047857), Color(0xFF059669))
                            }
                        }
                        RecordSignalPill(
                            text = statusLabel,
                            backgroundColor = statusBg,
                            contentColor = statusFg,
                            dotColor = statusDot,
                            onClick = if (detail.canEdit && !isCompleted && !busy) {
                                {
                                    scope.launchRecordAction(onToast) { viewModel.toggleTaskTodoInProgress() }
                                }
                            } else {
                                null
                            },
                            modifier = Modifier.testTag("task-status-pill"),
                        )

                        deadlineDisplay?.let { dl ->
                            val text = if (dl.hint != null) "${dl.label} · ${dl.hint}" else dl.label
                            RecordSignalPill(
                                text = text,
                                backgroundColor = if (dl.isOverdue) palette.liveTint else Color(0xFFF4F6FA),
                                contentColor = if (dl.isOverdue) palette.liveAccent else palette.muted,
                            )
                        }

                        task.estimatedMinutes?.let { mins ->
                            RecordSignalPill(
                                text = "预计 ${RecordTimeFormatter.formatDurationMinutes(mins)}",
                                backgroundColor = Color.Transparent,
                                contentColor = palette.muted,
                            )
                        }
                    }
                },
                alertStrip = task.blockedNote?.takeIf { it.isNotBlank() && !editing }?.let { note ->
                    {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.liveTint)
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                                .testTag("task-blocked-strip"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                Modifier
                                    .width(3.dp)
                                    .height(16.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(palette.liveAccent),
                            )
                            Text(
                                text = "阻塞",
                                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.liveAccent,
                            )
                            Text(
                                text = note,
                                style = TextStyle(fontSize = 12.5.sp),
                                color = palette.ink,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (detail.canEdit) {
                                DesktopPillButton(
                                    text = "解除",
                                    tone = DesktopPillTone.GHOST,
                                    enabled = !busy,
                                    padding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                                    onClick = {
                                        scope.launchRecordAction(onToast, successMessage = "已解除阻塞") {
                                            viewModel.saveTaskDraft(task.toDraft().copy(blockedNote = null))
                                        }
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        leftPanel = {
            if (editing && detail.canEdit) {
                RecordTextBlock(
                    title = "说明",
                    text = form.description,
                    editPlaceholder = "添加任务说明或背景要点…",
                    onDraftChange = {
                        form = form.copy(description = it)
                        editor.error = null
                    },
                    enabled = !busy,
                    inputTag = "task-edit-description",
                )

                DesktopHairlineDivider()

                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    RecordSectionTitle(title = "详细设置")
                    TaskInlineAttributesEditor(
                        form = form,
                        isCompleted = isCompleted,
                        activeWorkspaces = content.activeWorkspaces,
                        busy = busy,
                        error = editor.error,
                        onFormChange = {
                            form = it
                            editor.error = null
                        },
                    )
                }
                TaskExtrasEditor(form, !busy, isCompleted) { form = it }
                if (form.originalIds.isNotEmpty() && task.workspaceId != form.workspaceId) {
                    Text("保存后将解除原工作区的资料关联，资料仍会保留。", color = palette.muted, fontSize = 12.sp)
                }
                if (viewModel.supportsTaskLinks && form.workspaceId != null) {
                    RecordWorkspaceLinksEditor(viewModel, form.workspaceId, form.links, "task-resources", !busy) {
                        form = form.copy(links = it)
                    }
                }
            } else {
                RecordEditorialMetricsGrid(
                    items = listOf(
                        RecordMetricItem(
                            label = "截止要求",
                            value = deadlineDisplay?.label ?: "未设截止",
                            icon = RecordMenuIconKind.CALENDAR_LOCATE,
                            valueColor = when {
                                deadlineDisplay?.isOverdue == true -> palette.liveAccent
                                deadlineDisplay == null -> palette.subtle
                                else -> palette.ink
                            },
                        ),
                        RecordMetricItem(
                            label = "优先级",
                            value = when (task.priority) {
                                TaskPriority.URGENT -> "紧急"
                                TaskPriority.HIGH -> "高优先级"
                                TaskPriority.NORMAL -> "普通优先级"
                                TaskPriority.LOW -> "低优先级"
                            },
                            icon = RecordMenuIconKind.ALERT_FLAG,
                            valueColor = if (task.priority == TaskPriority.HIGH || task.priority == TaskPriority.URGENT) {
                                palette.liveAccent
                            } else palette.ink,
                        ),
                        RecordMetricItem(
                            label = "个人剩余估时",
                            value = if (isCompleted) "0 分钟" else work.requiredMinutes?.let {
                                RecordTimeFormatter.formatDurationMinutes(it)
                            } ?: "未设置",
                            icon = RecordMenuIconKind.CLOCK,
                            valueColor = palette.primary,
                            tag = "task-remaining-metric",
                        ),
                        RecordMetricItem(
                            label = "负责人",
                            value = extState.assignee.name,
                            icon = RecordMenuIconKind.USER,
                            tag = "task-assignee-metric",
                        ),
                    ),
                )

                RecordTextBlock(
                    title = "说明",
                    text = task.description,
                    accentColor = palette.primary,
                )

                TaskStagesDecompositionSection(
                    stages = extState.stages,
                    canEdit = detail.canEdit,
                    onOpenAiSuggest = { aiModalOpen = true },
                    onToggleStage = { stageId ->
                        extensions.updateTaskState(task.id, extState) { it.toggleStage(stageId) }
                    },
                )
                RecordLinkedResourcesSection(
                    RecordLinks(workspaceIds = content.linkedResourceIds).resolve(content.workspaceResources),
                    palette.primary, onOpenResource, "task-resources",
                )
                if (!task.sourceExcerpt.isNullOrBlank() || !task.sourceUrl.isNullOrBlank()) {
                    TaskSource(task.sourceExcerpt, task.sourceUrl)
                }
            }
        },
        rightPanel = {
            RecordRightSubviewHost(
                currentState = rightView,
                isRoot = { it == TaskRightView.LIST },
            ) { activeView ->
                when (activeView) {
                    TaskRightView.LIST -> TaskSessionsListPanel(
                        task = task,
                        sessions = sessions,
                        work = work,
                        onPersonal = { editingPersonal = true },
                        canEdit = detail.canEdit,
                        busy = busy || editing,
                        showCancelled = showCancelled,
                        onToggleCancelled = { showCancelled = !showCancelled },
                        onPlan = { planning = true },
                        onOpenNewSession = {
                            newSessionForm = NewSessionFormState(date = today)
                            rightView = TaskRightView.SCHEDULE_NEW
                        },
                        onOpenSession = { onOpenRecord(LocalRecordTarget(RecordKind.SESSION, it.id)) },
                        onCompleteSession = { session ->
                            sessionRequest = SessionRequest(session, SessionOperation.COMPLETE)
                        },
                        onCancelSession = { session ->
                            sessionRequest = SessionRequest(session, SessionOperation.CANCEL)
                        },
                    )
                    TaskRightView.SCHEDULE_NEW -> TaskScheduleNewSessionPanel(
                        form = newSessionForm,
                        stages = extState.stages,
                        busy = busy || editing,
                        onFormChange = { newSessionForm = it },
                        onBack = { rightView = TaskRightView.LIST },
                        onSave = { submitNewSession() },
                    )
                }
            }
        },
    )

    if (aiModalOpen) {
        RecordModalShell(
            title = "AI 辅助拆解与建议",
            onDismiss = { aiModalOpen = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                aiItems.forEach { item ->
                    val interaction = remember { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    val bg by animateColorAsState(
                        when {
                            item.selected -> palette.primarySoft
                            hovered -> DesktopSurfaceTokens.SubCardBg
                            else -> Color.White
                        },
                        DesktopSurfaceTokens.colorTween(140),
                        label = "ai-item-bg-${item.id}",
                    )
                    val bd by animateColorAsState(
                        if (item.selected) palette.primaryBorder else DesktopSurfaceTokens.NeutralBorder,
                        DesktopSurfaceTokens.colorTween(140),
                        label = "ai-item-bd-${item.id}",
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(bg)
                            .border(1.dp, bd, RoundedCornerShape(12.dp))
                            .desktopInteractive(interaction, role = Role.Checkbox, pressScale = .985f) {
                                aiItems = aiItems.map {
                                    if (it.id == item.id) it.copy(selected = !it.selected) else it
                                }
                            }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(17.dp)
                                .clip(CircleShape)
                                .background(if (item.selected) palette.primary else Color.White)
                                .border(1.2.dp, if (item.selected) palette.primary else DesktopSurfaceTokens.StrongNeutralBorder, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (item.selected) {
                                RecordVectorIcon(RecordMenuIconKind.CHECK, color = Color.White, modifier = Modifier.size(10.dp))
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = item.category,
                                style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                                color = palette.primary,
                            )
                            Text(
                                text = item.title,
                                style = TextStyle(fontSize = 12.8.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.ink,
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                DesktopPillButton(text = "取消", tone = DesktopPillTone.GHOST, onClick = { aiModalOpen = false })
                DesktopPillButton(
                    text = "采纳所选建议",
                    tone = DesktopPillTone.PRIMARY,
                    enabled = aiItems.any { it.selected },
                    onClick = {
                        val chosen = aiItems.filter { it.selected }.map { it.id }.toSet()
                        val next = extState.adoptSuggestions(task.id, chosen)
                        scope.launch {
                            try {
                                if ("ai-estimate" in chosen) {
                                    workSessionUseCases.savePersonalEstimate(task, next.stages.remainingMinutes())
                                }
                                extensions.updateTaskState(task.id, extState) { next }
                                aiModalOpen = false
                                onToast("已采纳 ${chosen.size} 项 AI 规划建议")
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                onToast((failure as? IllegalArgumentException)?.message ?: "估时未保存，请重试")
                            }
                        }
                    },
                    modifier = Modifier.testTag("task-ai-adopt-confirm"),
                )
            }
        }
    }

    // L4：UC11 未来时段去留决策弹窗
    futureSessionsPrompt?.let { decision ->
        FutureSessionsDialog(decision, busy, onDismiss = { futureSessionsPrompt = null }, onChoose = ::triggerComplete)
    }

    // L4：新建工作时段冲突 / 超截止确认弹窗
    pendingSessionConflict?.let { (draft, confirmation) ->
        RecordWorkSessionConflictModal(
            confirmation = confirmation,
            busy = busy,
            onConfirm = { submitNewSession(confirmed = confirmation, existingDraft = draft) },
            onDismiss = { pendingSessionConflict = null },
        )
    }

    // L4：BR15 删除任务二次确认
    if (confirmDeleteTask) {
        RecordConfirmModal(
            title = "删除任务？",
            message = "删除后保留工作时段和专注记录，并解除与任务的关联。",
            confirmLabel = "确认删除",
            busy = busy,
            confirmTag = "task-delete-confirm",
            onConfirm = {
                scope.launchRecordDelete(onBack, onToast, { confirmDeleteTask = false }) {
                    viewModel.deleteTask()
                }
            },
            onDismiss = { confirmDeleteTask = false },
        )
    }
}

@Composable
private fun TaskStagesDecompositionSection(
    stages: List<PreviewTaskStage>,
    canEdit: Boolean,
    onOpenAiSuggest: () -> Unit,
    onToggleStage: (String) -> Unit,
) {
    val palette = currentKaiXuPalette
    val completedCount = remember(stages) { stages.count { it.status == TaskStatus.COMPLETED } }
    val totalStageMinutes = remember(stages) { stages.sumOf { it.estimatedMinutes } }
    val stageProgress = if (stages.isNotEmpty()) completedCount.toFloat() / stages.size.toFloat() else 0f

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RecordSectionTitle(
            title = "阶段拆分",
            badge = "$completedCount / ${stages.size} · ${RecordTimeFormatter.formatDurationMinutes(totalStageMinutes)}",
            trailing = if (canEdit) {
                {
                    DesktopPillButton(
                        text = "AI 建议",
                        tone = DesktopPillTone.SOFT,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                        onClick = onOpenAiSuggest,
                        modifier = Modifier.testTag("task-ai-suggest-btn"),
                    )
                }
            } else null,
        )

        RecordProgressBar(progress = stageProgress, color = palette.primary)

        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            stages.forEachIndexed { index, stage ->
                val done = stage.status == TaskStatus.COMPLETED
                val active = stage.status == TaskStatus.IN_PROGRESS
                val fx = rememberRecordPointerFx()
                val corner = 11.dp
                val shape = RoundedCornerShape(corner)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .recordHoverLift(
                            fx = fx,
                            shape = shape,
                            shadowTint = palette.primary,
                            lift = 1.dp,
                            hoverElevation = 5.dp,
                            pressScale = .988f,
                        )
                        .clip(shape)
                        .recordPorcelainCard(
                            fx = fx,
                            restBorder = if (active) palette.primaryBorder else DesktopSurfaceTokens.HairlineDivider,
                            hoverBorder = palette.primary.copy(alpha = .45f),
                            cornerRadius = corner,
                        )
                        .recordSpotlight(fx, glow = palette.primary, cornerRadius = corner, radius = 140.dp)
                        .recordTrackPointer(fx)
                        .then(
                            if (canEdit) {
                                Modifier.desktopInteractive(fx.interaction, pressScale = .988f) {
                                    onToggleStage(stage.id)
                                }
                            } else Modifier,
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("task-stage-row-${index + 1}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    done -> Color(0xFFECFDF5)
                                    active -> palette.primarySoft
                                    else -> DesktopSurfaceTokens.PillTrackBg
                                },
                            )
                            .border(
                                width = 1.dp,
                                color = when {
                                    done -> Color(0xFF10B981).copy(alpha = .45f)
                                    active -> palette.primaryBorder
                                    else -> Color.Transparent
                                },
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) {
                            RecordVectorIcon(
                                kind = RecordMenuIconKind.CHECK,
                                color = Color(0xFF059669),
                                modifier = Modifier.size(11.dp),
                            )
                        } else {
                            Text(
                                text = "${index + 1}",
                                style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                                color = if (active) palette.primary else palette.muted,
                            )
                        }
                    }

                    Text(
                        text = stage.name,
                        modifier = Modifier.weight(1f),
                        style = TextStyle(
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                            textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None,
                        ),
                        color = if (done) palette.muted else palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Text(
                        text = "${stage.estimatedMinutes}m",
                        style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        color = palette.muted,
                    )

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                when {
                                    done -> Color(0xFFECFDF5)
                                    active -> palette.primarySoft
                                    else -> DesktopSurfaceTokens.PillTrackBg
                                },
                            )
                            .padding(horizontal = 8.dp, vertical = 2.5.dp),
                    ) {
                        Text(
                            text = when (stage.status) {
                                TaskStatus.COMPLETED -> "已完成"
                                TaskStatus.IN_PROGRESS -> "进行中"
                                TaskStatus.TODO -> "待办"
                            },
                            style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                            color = when {
                                done -> Color(0xFF047857)
                                active -> palette.primary
                                else -> palette.muted
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskInlineAttributesEditor(
    form: TaskEditFormState,
    isCompleted: Boolean,
    activeWorkspaces: List<Workspace>,
    busy: Boolean,
    error: String?,
    onFormChange: (TaskEditFormState) -> Unit,
) {
    val palette = currentKaiXuPalette
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (!isCompleted) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("状态", style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = palette.muted)
                RecordOptionChipRow(
                    options = listOf(TaskStatus.TODO to "待办", TaskStatus.IN_PROGRESS to "进行中"),
                    selected = form.status,
                    onSelect = { onFormChange(form.copy(status = it)) },
                    enabled = !busy,
                    tagPrefix = "task-edit-status",
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("优先级", style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = palette.muted)
            RecordOptionChipRow(
                options = listOf(
                    TaskPriority.URGENT to "紧急",
                    TaskPriority.HIGH to "高优先级",
                    TaskPriority.NORMAL to "普通",
                    TaskPriority.LOW to "低优先级",
                ),
                selected = form.priority,
                onSelect = { onFormChange(form.copy(priority = it)) },
                enabled = !busy,
                tagPrefix = "task-edit-priority",
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("截止要求", style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = palette.muted)
            RecordOptionChipRow(
                options = listOf(
                    TaskDeadlineMode.NONE to "无截止",
                    TaskDeadlineMode.DATE to "仅日期",
                    TaskDeadlineMode.EXACT to "精确时刻",
                ),
                selected = form.deadlineMode,
                onSelect = { onFormChange(form.copy(deadlineMode = it)) },
                enabled = !busy,
                tagPrefix = "task-edit-deadline-mode",
            )
            if (form.deadlineMode != TaskDeadlineMode.NONE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RecordCompactInput(
                        label = "日期（YYYY-MM-DD）",
                        value = form.deadlineDate,
                        onValueChange = { onFormChange(form.copy(deadlineDate = it)) },
                        placeholder = "2026-11-12",
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        inputTag = "task-edit-deadline-date",
                    )
                    if (form.deadlineMode == TaskDeadlineMode.EXACT) {
                        RecordCompactInput(
                            label = "时刻（HH:mm）",
                            value = form.deadlineClock,
                            onValueChange = { onFormChange(form.copy(deadlineClock = it)) },
                            placeholder = "23:00",
                            enabled = !busy,
                            modifier = Modifier.weight(.8f),
                            inputTag = "task-edit-deadline-clock",
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("预计总工时（分钟）", style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = palette.muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("30" to "30m", "60" to "1h", "120" to "2h", "180" to "3h", "" to "不设").forEach { (value, label) ->
                    DesktopPillButton(
                        text = label,
                        tone = if (form.estimatedMinutesText == value) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY,
                        enabled = !busy,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        onClick = { onFormChange(form.copy(estimatedMinutesText = value)) },
                    )
                }
            }
            RecordCompactInput(
                label = "",
                value = form.estimatedMinutesText,
                onValueChange = { onFormChange(form.copy(estimatedMinutesText = it.filter(Char::isDigit))) },
                placeholder = "自定义分钟数（选填）",
                enabled = !busy,
                inputTag = "task-edit-estimate",
            )
        }

        if (activeWorkspaces.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("所属工作区", style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = palette.muted)
                RecordWorkspaceSelector(
                    workspaces = activeWorkspaces,
                    selectedWorkspaceId = form.workspaceId,
                    onSelect = { id ->
                        val links = if (id == null) RecordLinks() else form.links.forWorkspace(id != form.workspaceId)
                        onFormChange(form.copy(workspaceId = id, links = links))
                    },
                    enabled = !busy,
                )
            }
        }

        RecordCompactInput(
            label = "阻塞说明（选填）",
            value = form.blockedNote,
            onValueChange = { onFormChange(form.copy(blockedNote = it)) },
            placeholder = "填写当前阻塞原因，留空则不显示阻塞条",
            enabled = !busy,
            inputTag = "task-edit-blocked",
        )

        RecordFormError(error)
    }
}

@Composable
private fun TaskSessionsListPanel(
    task: Task,
    sessions: com.kaixu.domain.model.scheduling.TaskWorkSessionsSnapshot,
    work: SessionWorkload,
    onPersonal: () -> Unit,
    canEdit: Boolean,
    busy: Boolean,
    showCancelled: Boolean,
    onToggleCancelled: () -> Unit,
    onPlan: () -> Unit,
    onOpenNewSession: () -> Unit,
    onOpenSession: (WorkSession) -> Unit,
    onCompleteSession: (WorkSession) -> Unit,
    onCancelSession: (WorkSession) -> Unit,
) {
    val palette = currentKaiXuPalette
    val activeItems = remember(sessions.items) {
        sessions.items.filter { it.session.status != WorkSessionStatus.CANCELLED }
    }
    val cancelledItems = remember(sessions.items) {
        sessions.items.filter { it.session.status == WorkSessionStatus.CANCELLED }
    }
    val scroll = rememberScrollState()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "我的排期",
                    style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                    color = palette.ink,
                )
                if (activeItems.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.sessionTint)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "${activeItems.size}",
                            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                            color = palette.sessionAccent,
                        )
                    }
                }
            }
            if (sessions.canScheduleMore) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DesktopPillButton("单段安排", onOpenNewSession, Modifier.testTag("task-schedule-session"),
                        enabled = !busy, padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp))
                    DesktopPillButton(if (canEdit) "智能排期" else "为我排期", onPlan, Modifier.testTag("task-plan-batch"), DesktopPillTone.SOFT,
                        enabled = !busy, padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp))
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
            DesktopHairlineDivider()
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RecordSummaryCell(
                    label = "已排期",
                    value = RecordTimeFormatter.formatDurationMillis(sessions.totalPlannedMillis),
                    color = palette.ink,
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.width(1.dp).fillMaxHeight().background(DesktopSurfaceTokens.HairlineDivider))
                RecordSummaryCell(
                    label = "已专注",
                    value = RecordTimeFormatter.formatCompactMinutes(sessions.totalFocusDuration.totalMillis),
                    color = if (sessions.totalFocusDuration.totalMillis > 0L) palette.sessionAccent else palette.muted,
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.width(1.dp).fillMaxHeight().background(DesktopSurfaceTokens.HairlineDivider))
                RecordSummaryCell(
                    label = "待排工时",
                    value = if (task.status == TaskStatus.COMPLETED) "0m" else work.remainingMinutes?.let { "${it}m" } ?: "—",
                    color = palette.primary,
                    modifier = Modifier.weight(1f),
                )
            }
            val denominatorMinutes = work.requiredMinutes?.takeIf { it > 0 && sessions.canScheduleMore }
            if (denominatorMinutes != null) {
                val ratio = (work.scheduledMinutes.toFloat() / denominatorMinutes).coerceIn(0f, 1f)
                RecordProgressBar(
                    progress = ratio,
                    color = palette.sessionAccent,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            if (sessions.canScheduleMore) {
                Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    PersonalEstimateButton(task, work, !busy, "personal-open", onPersonal)
                    if (work.scheduledMinutes != sessions.totalPlannedMillis / 60_000L) {
                        Spacer(Modifier.width(10.dp))
                        Text("计入排期 ${work.scheduledMinutes} 分钟", color = palette.muted, fontSize = 12.sp)
                    }
                }
            }
            DesktopHairlineDivider()
        }

        if (activeItems.isEmpty() && cancelledItems.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(palette.sessionTint),
                    contentAlignment = Alignment.Center,
                ) {
                    RecordVectorIcon(
                        kind = RecordMenuIconKind.CALENDAR_LOCATE,
                        color = palette.sessionAccent,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "暂未安排执行时段",
                    style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
                    color = palette.ink,
                )
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scroll),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    activeItems.forEach { item ->
                        TaskSessionRowCard(
                            item = item,
                            busy = busy,
                            onOpen = { onOpenSession(item.session) },
                            onComplete = { onCompleteSession(item.session) },
                            onCancel = { onCancelSession(item.session) },
                        )
                    }

                    if (cancelledItems.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        val toggleInteraction = remember { MutableInteractionSource() }
                        val toggleHovered by toggleInteraction.collectIsHoveredAsState()
                        Text(
                            text = "已取消 (${cancelledItems.size}) ${if (showCancelled) "▴" else "▾"}",
                            style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                            color = if (toggleHovered) palette.muted else palette.subtle,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .desktopInteractive(toggleInteraction, onClick = onToggleCancelled)
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                                .testTag("task-toggle-cancelled-sessions"),
                        )
                        AnimatedVisibility(
                            visible = showCancelled,
                            enter = fadeIn(tween(140)) + expandVertically(tween(150)),
                            exit = fadeOut(tween(100)) + shrinkVertically(tween(120)),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                cancelledItems.forEach { item ->
                                    val cancelledInteraction = remember { MutableInteractionSource() }
                                    val cancelledHovered by cancelledInteraction.collectIsHoveredAsState()
                                    val cancelledBg by animateColorAsState(
                                        if (cancelledHovered) DesktopSurfaceTokens.SubCardHoverBg else DesktopSurfaceTokens.SubCardBg,
                                        DesktopSurfaceTokens.colorTween(150),
                                        label = "cancelled-row-bg",
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(cancelledBg)
                                            .desktopInteractive(cancelledInteraction, onClick = { onOpenSession(item.session) })
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "${RecordTimeFormatter.formatDateTimeCompact(item.session.startsAt)} – ${RecordTimeFormatter.formatClock(item.session.endsAt)}",
                                            style = TextStyle(
                                                fontSize = 12.sp,
                                                fontFeatureSettings = "tnum",
                                                textDecoration = TextDecoration.LineThrough,
                                            ),
                                            color = palette.subtle,
                                        )
                                        Text("已取消", style = TextStyle(fontSize = 11.5.sp), color = palette.subtle)
                                    }
                                }
                            }
                        }
                    }
                }
                RecordVerticalScrollbar(scroll, Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}


@Composable
private fun TaskSessionRowCard(
    item: TaskWorkSessionItem,
    busy: Boolean,
    onOpen: () -> Unit,
    onComplete: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val session = item.session
    val done = session.status == WorkSessionStatus.COMPLETED
    val fx = rememberRecordPointerFx()
    val corner = 12.dp
    val shape = RoundedCornerShape(corner)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .recordHoverLift(
                fx = fx,
                shape = shape,
                shadowTint = palette.sessionAccent,
                lift = 1.3.dp,
                hoverElevation = 6.dp,
                pressScale = .985f,
            )
            .clip(shape)
            .recordPorcelainCard(
                fx = fx,
                restBorder = DesktopSurfaceTokens.HairlineDivider,
                hoverBorder = palette.sessionAccent.copy(alpha = .40f),
                cornerRadius = corner,
            )
            .recordSpotlight(fx, glow = palette.sessionAccent, cornerRadius = corner, radius = 140.dp)
            .recordTrackPointer(fx)
            .desktopInteractive(fx.interaction, pressScale = .985f, onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 11.dp)
            .testTag("task-session-row-${session.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(30.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(if (done) Color(0xFFCBD5E1) else palette.sessionAccent),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = session.displayRange(),
                    style = TextStyle(
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                        textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    color = if (done) palette.muted else palette.ink,
                    maxLines = 1,
                )
                if (item.focusDuration.totalMillis > 0L) {
                    Text(
                        text = "专注 ${RecordTimeFormatter.formatCompactMinutes(item.focusDuration.totalMillis)}",
                        style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                        color = palette.sessionAccent,
                    )
                }
            }
            if (!session.note.isNullOrBlank()) {
                Text(
                    text = session.note.orEmpty(),
                    style = TextStyle(fontSize = 12.sp),
                    color = palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!done && (item.canComplete || item.canCancel)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                if (item.canComplete) SessionQuickIconButton(
                    symbol = "✓",
                    restBg = palette.sessionTint,
                    hoverBg = lerp(palette.sessionTint, palette.sessionAccent, .18f),
                    fg = palette.sessionAccent,
                    enabled = !busy,
                    tag = "task-session-complete-${session.id}",
                    onClick = onComplete,
                )
                if (item.canCancel) SessionQuickIconButton(
                    symbol = "×",
                    restBg = DesktopSurfaceTokens.PillTrackBg,
                    hoverBg = palette.liveTint,
                    fg = palette.muted,
                    hoverFg = palette.liveAccent,
                    enabled = !busy,
                    tag = "task-session-cancel-${session.id}",
                    onClick = onCancel,
                )
            }
        } else {
            Text("→", style = TextStyle(fontSize = 12.sp), color = if (fx.isHovered) palette.primary else palette.subtle)
        }
    }
}

@Composable
private fun SessionQuickIconButton(
    symbol: String,
    restBg: Color,
    hoverBg: Color,
    fg: Color,
    hoverFg: Color = fg,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        if (hovered && enabled) hoverBg else restBg,
        DesktopSurfaceTokens.colorTween(150),
        label = "quick-btn-bg",
    )
    val textColor by animateColorAsState(
        if (hovered && enabled) hoverFg else fg,
        DesktopSurfaceTokens.colorTween(150),
        label = "quick-btn-fg",
    )
    Box(
        modifier = Modifier
            .size(25.dp)
            .clip(CircleShape)
            .background(bg)
            .desktopInteractive(interaction, enabled = enabled, pressScale = .90f, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Bold), color = textColor)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskScheduleNewSessionPanel(
    form: NewSessionFormState,
    stages: List<PreviewTaskStage>,
    busy: Boolean,
    onFormChange: (NewSessionFormState) -> Unit,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val scroll = rememberScrollState()
    Column(modifier = Modifier.fillMaxSize().testTag("task-new-session-panel")) {
        RecordSubviewHeader(
            backLabel = "返回排期",
            title = "安排新时段",
            onBack = onBack,
            modifier = Modifier.padding(bottom = 16.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RecordTimeRangeEditor(form.time, "new-session", !busy, overnight = true) {
                onFormChange(form.copy(time = it, error = null))
            }
            if (stages.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    RecordStageSelector(stages, form.stageId, !busy, "new-session-stage") { id ->
                        val previous = stages.firstOrNull { it.id == form.stageId }?.name
                        val next = stages.firstOrNull { it.id == id }?.name.orEmpty()
                        val note = if (form.note.isBlank() || form.note == previous) next else form.note
                        onFormChange(form.copy(stageId = id, note = note, error = null))
                    }
                }
            }
            RecordCompactInput(
                label = "本段目标（选填）",
                value = form.note,
                onValueChange = { onFormChange(form.copy(note = it, error = null)) },
                placeholder = "记录本时段希望推进的子目标",
                enabled = !busy,
                inputTag = "new-session-note",
            )
            RecordCompactInput(
                label = "专注目标（分钟，选填）",
                value = form.focusTargetMinutesText,
                onValueChange = { onFormChange(form.copy(focusTargetMinutesText = it.filter(Char::isDigit), error = null)) },
                placeholder = "留空则默认与计划时长一致",
                enabled = !busy,
                inputTag = "new-session-target",
            )
            RecordFormError(form.error)
        }
        DesktopHairlineDivider(Modifier.padding(vertical = 12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            DesktopPillButton(
                text = "取消",
                tone = DesktopPillTone.GHOST,
                enabled = !busy,
                onClick = onBack,
            )
            DesktopPillButton(
                text = if (busy) "保存中…" else "保存安排",
                tone = DesktopPillTone.PRIMARY,
                enabled = !busy,
                onClick = onSave,
                modifier = Modifier.testTag("task-new-session-save"),
            )
        }
    }
}

@Composable
private fun TaskExtrasEditor(
    form: TaskEditFormState,
    enabled: Boolean,
    completed: Boolean,
    onChange: (TaskEditFormState) -> Unit,
) {
    fun updateStages(stages: List<PreviewTaskStage>) {
        onChange(form.copy(stages = stages))
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RecordSectionTitle("负责人")
        RecordOptionChipRow(
            options = RecordExtensionStore.Collaborators.map { it.id to it.name },
            selected = form.assignee.id,
            onSelect = { id -> onChange(form.copy(assignee = RecordExtensionStore.Collaborators.first { it.id == id })) },
            enabled = enabled,
            tagPrefix = "task-assignee",
        )
        if (!completed) {
            RecordCompactInput(
                label = "个人剩余估时（分钟）",
                placeholder = "留空自动估算，填 0 表示无需再排",
                value = form.remaining,
                onValueChange = { onChange(form.copy(remaining = it.filter(Char::isDigit))) },
                enabled = enabled,
                inputTag = "task-edit-remaining",
            )
        }
        RecordSectionTitle("阶段拆分")
        form.stages.forEachIndexed { index, stage ->
            key(stage.id) {
                fun update(next: PreviewTaskStage) {
                    updateStages(form.stages.map { if (it.id == stage.id) next else it })
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RecordCompactInput(
                        label = "", value = stage.name, placeholder = "阶段名称", enabled = enabled,
                        onValueChange = { update(stage.copy(name = it)) },
                        modifier = Modifier.weight(1f), inputTag = "task-stage-name-$index",
                    )
                    RecordCompactInput(
                        label = "", value = stage.estimatedMinutes.takeIf { it > 0 }?.toString().orEmpty(),
                        onValueChange = { value ->
                            if (value.isEmpty()) update(stage.copy(estimatedMinutes = 0))
                            else value.toIntOrNull()?.takeIf { it > 0 }?.let { update(stage.copy(estimatedMinutes = it)) }
                        },
                        placeholder = "分钟", enabled = enabled,
                        modifier = Modifier.width(68.dp), inputTag = "task-stage-minutes-$index",
                    )
                    Text("分钟", color = currentKaiXuPalette.muted, fontSize = 12.sp)
                    RecordEditButton("移除", "task-stage-remove-$index", enabled) { updateStages(form.stages - stage) }
                }
            }
        }
        RecordEditButton("添加阶段", "task-add-stage-btn", enabled) {
            updateStages(form.stages + PreviewTaskStage(UUID.randomUUID().toString(), "", 30, TaskStatus.TODO))
        }
    }
}

@Composable
private fun TaskSource(excerpt: String?, url: String?) {
    val uriHandler = LocalUriHandler.current
    var expanded by remember { mutableStateOf(false) }
    var openFailed by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RecordEditButton(if (expanded) "收起来源" else "查看来源", "task-source-toggle-excerpt", true) {
            expanded = !expanded
        }
        if (expanded) {
            Column(Modifier.testTag("task-source-excerpt-card")) {
                if (!excerpt.isNullOrBlank()) Text(excerpt, fontSize = 13.sp)
                if (!url.isNullOrBlank()) {
                    if (isResourceHttpUrl(url)) {
                        RecordEditButton("打开原文 ↗", "task-source-open", true) {
                            openFailed = runCatching { uriHandler.openUri(url) }.isFailure
                        }
                    }
                    if (openFailed || !isResourceHttpUrl(url)) Text(url, fontSize = 12.sp)
                }
            }
        }
    }
}
