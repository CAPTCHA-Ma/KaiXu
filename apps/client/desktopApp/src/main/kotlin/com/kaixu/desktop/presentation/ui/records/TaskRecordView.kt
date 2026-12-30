package com.kaixu.desktop.presentation.ui.records

import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.tasks.TaskStep
import com.kaixu.desktop.sync.ChatPreferences
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.desktop.presentation.ui.home.SharedDateField
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.presentation.ui.resources.AccountTaskResources
import com.kaixu.desktop.presentation.components.DesktopDurationUnit
import com.kaixu.desktop.presentation.components.DesktopDurationUnitInput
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
import com.kaixu.domain.model.tasks.TaskDetails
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
    val assignee: String?,
    val stages: List<TaskStage>,
    val links: RecordLinks,
    val originalIds: Set<String>,
) {
    companion object {
        fun from(task: Task, today: String, ids: Set<String>): TaskEditFormState {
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
                assignee = task.assigneeUserId,
                stages = task.stages,
                links = RecordLinks(workspaceIds = ids),
                originalIds = ids,
            )
        }
    }
}

private fun TaskEditFormState.withNewStage() = copy(
    stages = stages + TaskStage(UUID.randomUUID().toString(), "", 30, TaskStatus.TODO),
)

private data class NewSessionFormState(
    val time: RecordTimeInput,
    val note: String = "",
    val milestones: List<MilestoneRef> = emptyList(),
    val focusTargetMinutesText: String = "",
    val error: String? = null,
) {
    constructor(date: String) : this(RecordTimeInput(date, "19:00", "20:00"))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskRecordView(
    content: RecordDetailContent.TaskContent,
    accountHost: com.kaixu.desktop.app.DesktopAppContainer?,
    workSessionUseCases: WorkSessionUseCases,
    nowMillis: Long,
    busy: Boolean,
    viewModel: RecordDetailViewModel,
    sources: LocalDataSources,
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
    val actorId = sources.actorId
    val workspace = detail.workspace
    val sessions = content.sessions
    val hover = remember(task.id) { SessionHover() }
    var confirmedResources by remember(sources, task.id, task.workspaceId) {
        mutableStateOf(emptyList<Resource>())
    }
    val chat = (accountHost?.state?.value as? com.kaixu.desktop.app.DesktopSpace)
        ?.takeIf { it.sources === sources && !it.invalidChatSettings }?.chatPreferences
    val today = remember(nowMillis) { RecordZone.localDateOf(nowMillis) }
    val isCompleted = task.status == TaskStatus.COMPLETED

    val work = workSessionUseCases.workload(task, sessions.items.map { it.session }, nowMillis, RecordZone)
    var editingPersonal by remember(task.id) { mutableStateOf(false) }
    if (editingPersonal) PersonalEstimateEditor(task, work, workSessionUseCases,
        onClose = { editingPersonal = false }, onSaved = {
            editingPersonal = false
            viewModel.refresh()
        })
    fun currentDraft() = TaskEditFormState.from(task, today, content.linkedResourceIds)
    val editor = remember(task.id) { RecordEditState(currentDraft()) }
    var form by editor.draft
    val editing = editor.editing
    val selectedSpace = if (editing && form.workspaceId != workspace?.id) {
        content.activeWorkspaces.firstOrNull { it.id == form.workspaceId }
    } else workspace
    val shared = selectedSpace?.visibility == "SHARED"
    val online = accountHost?.hasOnlineSession == true
    var memberRequest by remember(task.id) { mutableStateOf(0) }
    var members by remember(selectedSpace?.id, shared, online, editing, memberRequest) {
        mutableStateOf<List<Pair<String, String>>?>(if (shared) null else listOf(actorId to "本人"))
    }
    LaunchedEffect(selectedSpace?.id, shared, online, editing, memberRequest) {
        if (shared && online) {
            members = try {
                val active = accountHost.loadProjectCollaboration(selectedSpace.id, includeInvitations = false)
                    .first.distinctBy { it.userId }
                val counts = active.groupingBy { it.displayName }.eachCount()
                active.map {
                    val label = if (counts[it.displayName] == 1) it.displayName else "${it.displayName} · ${it.userId.take(6)}"
                    it.userId to label
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
    val assigneeName = task.assigneeUserId?.let { id ->
        members?.firstOrNull { it.first == id }?.second ?: if (id == actorId) "本人" else "成员 · ${id.take(8)}"
    } ?: "未分配"

    var rightView by remember(task.id) { mutableStateOf(TaskRightView.LIST) }
    var showCancelled by remember(task.id) { mutableStateOf(false) }
    var planning by remember(task.id) { mutableStateOf(false) }
    var planningStage by remember(task.id) { mutableStateOf<TaskStage?>(null) }
    var newSessionForm by remember(task.id) { mutableStateOf(NewSessionFormState(date = today)) }

    var futureSessionsPrompt by remember(task.id) { mutableStateOf<CompleteTaskResult.NeedsFutureSessionDecision?>(null) }
    var pendingSessionConflict by remember(task.id) { mutableStateOf<Pair<WorkSessionDraft, WorkSessionConfirmation>?>(null) }
    var confirmDeleteTask by remember(task.id) { mutableStateOf(false) }

    var sessionRequest by remember(task.id) { mutableStateOf<SessionRequest?>(null) }
    sessionRequest?.let { request ->
        SessionManagementDialog(request, workSessionUseCases, onDismiss = { sessionRequest = null }) { operation, _ ->
            sessionRequest = null
            onToast(operation.feedback)
        }
    }
    if (planning || planningStage != null) {
        val targetStage = planningStage
        WorkSessionPlannerDialog(
            taskId = task.id,
            useCases = workSessionUseCases,
            initialStageId = targetStage?.id,
            onDismiss = {
                planning = false
                planningStage = null
            },
            onSaved = { saved ->
                planning = false
                planningStage = null
                val label = targetStage?.let { "已为阶段「${it.name}」保存 ${saved.size} 个时段" }
                    ?: "已保存 ${saved.size} 个个人时段"
                onToast(label)
            },
        )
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
        if (form.assignee != null && form.assignee != form.original.assigneeUserId &&
            members.orEmpty().none { it.first == form.assignee }) {
            onToast("请刷新成员列表后重新选择负责人")
            return
        }
        if (form.stages.any { it.name.isBlank() }) {
            onToast("请填写阶段名称")
            return
        }
        validateStepsAndLinks(form.stages.flatMap { it.steps }, form.links)?.let { onToast(it); return }
        editor.clearErrors()
        val draft = TaskDraft(
            title = form.title,
            description = form.description,
            workspaceId = form.workspaceId,
            priority = form.priority,
            deadline = parsedDeadline,
            estimatedMinutes = estimatedMinutes,
            blockedNote = form.blockedNote,
            details = TaskDetails(form.assignee, form.stages.map { stage ->
                stage.copy(name = stage.name.trim(), steps = stage.steps.normalizedSteps())
            }),
        )
        scope.launch {
            val links = form.links.normalized()
            val outcome = viewModel.saveTaskDraft(
                draft, form.status, form.originalIds, links.workspaceIds,
                links.custom.map { RecordDetailViewModel.NewResource(it.name, it.urlOrPreview, it.isLink) },
                original = form.original,
                personalChange = if (remaining != form.original.personalEstimate.minutes) form.original to remaining else null,
            )
            when (outcome) {
                is RecordActionOutcome.Success -> {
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
                milestones = newSessionForm.milestones,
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
                TaskExtrasEditor(
                    form, !busy, isCompleted, members,
                    refreshMembers = if (shared && online) ({ memberRequest++ }) else null,
                ) { form = it }
                if (form.originalIds.isNotEmpty() && task.workspaceId != form.workspaceId) {
                    Text("保存后将解除原工作区的资料关联，资料仍会保留。", color = palette.muted, fontSize = 12.sp)
                }
                if (sources.sync != null && task.workspaceId != null && task.workspaceId == form.workspaceId) {
                    AccountTaskResources(sources, requireNotNull(task.workspaceId), task.id, onOpenResource, editing = true)
                } else if (viewModel.supportsTaskLinks && form.workspaceId != null) {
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
                            value = assigneeName,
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
                    task = task,
                    sessions = sessions,
                    hover = hover,
                    nowMillis = nowMillis,
                    canEdit = detail.canEdit,
                    canSchedule = sessions.canScheduleMore,
                    busy = busy,
                    chat = chat,
                    resources = confirmedResources,
                    onScheduleStage = { stage -> planningStage = stage },
                    onUpdateMilestones = { session, targets ->
                        scope.launchRecordAction(onToast) {
                            viewModel.updateMilestones(session, targets)
                        }
                    },
                    onSync = { minutes ->
                        scope.launchRecordAction(onToast) {
                            viewModel.saveTaskDraft(task.copy(estimatedMinutes = minutes).toDraft(), original = task)
                        }
                    },
                    onChange = { stages ->
                        scope.launchRecordAction(onToast) {
                            viewModel.saveTaskDraft(task.copy(stages = stages).toDraft(), original = task)
                        }
                    },
                )
                val workspaceId = task.workspaceId
                if (sources.sync != null && workspaceId != null) {
                    AccountTaskResources(sources, workspaceId, task.id, onOpenResource, onLinked = { confirmedResources = it })
                } else {
                    RecordLinkedResourcesSection(
                        RecordLinks(workspaceIds = content.linkedResourceIds).resolve(content.workspaceResources),
                        palette.primary, onOpenResource, "task-resources",
                        emptyHint = if (workspaceId == null) "将任务加入工作区后可关联资料。" else "暂未关联资料。",
                        controls = {
                            if (detail.canEdit) {
                                RecordEditButton(if (workspaceId == null) "选择工作区" else "编辑关联", "task-links-edit", !busy) {
                                    editor.begin(currentDraft())
                                }
                            }
                        },
                    )
                }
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
                        hover = hover,
                        onRemaining = { remaining ->
                            scope.launchRecordAction(onToast) { viewModel.syncRemaining(task, remaining) }
                        },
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
                        stages = task.stages,
                        busy = busy || editing,
                        onFormChange = { newSessionForm = it },
                        onBack = { rightView = TaskRightView.LIST },
                        onSave = { submitNewSession() },
                    )
                }
            }
        },
    )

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

private class SessionHover {
    var id by mutableStateOf<String?>(null)

    @Composable
    fun Track(sessionId: String, active: Boolean) {
        DisposableEffect(sessionId, active) {
            if (active) id = sessionId
            onDispose { if (active && id == sessionId) id = null }
        }
    }
}

private fun List<TaskStage>.withoutStage(id: String) = filterNot { it.id == id }.map {
    it.copy(dependsOn = it.dependsOn - id)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskStagesDecompositionSection(
    task: Task,
    sessions: TaskWorkSessionsSnapshot,
    hover: SessionHover,
    nowMillis: Long,
    canEdit: Boolean,
    canSchedule: Boolean,
    busy: Boolean,
    chat: ChatPreferences?,
    resources: List<Resource>,
    onScheduleStage: (TaskStage) -> Unit,
    onUpdateMilestones: (WorkSession, List<MilestoneRef>) -> Unit,
    onSync: (Int) -> Unit,
    onChange: (List<TaskStage>) -> Unit,
) {
    val palette = currentKaiXuPalette
    val stages = task.stages
    val aiProfile = chat?.profile?.collectAsState()?.value
    val aiEnabled = aiProfile?.enabled == true
    var aiTargetStage by remember(task.id) { mutableStateOf<TaskStage?>(null) }
    var showAiDialog by remember(task.id) { mutableStateOf(false) }
    var adding by remember(task.id) { mutableStateOf(false) }

    LaunchedEffect(aiEnabled) {
        if (!aiEnabled) {
            showAiDialog = false
            aiTargetStage = null
        }
    }

    val linkedSessionCountByStageId = remember(stages, sessions.milestoneAnchors) {
        stages.associate { stage ->
            stage.id to sessions.milestoneAnchors[stage.ref]
                .orEmpty()
                .count { it.status != WorkSessionStatus.CANCELLED }
        }.filterValues { it > 0 }
    }

    if (showAiDialog && chat != null && aiProfile != null && aiProfile.enabled) {
        AiBreakdownDialog(
            task = task,
            stage = aiTargetStage,
            preferences = chat,
            profile = aiProfile,
            resources = resources,
            linkedSessionCountByStageId = linkedSessionCountByStageId,
            onDismiss = {
                showAiDialog = false
                aiTargetStage = null
            },
            onApply = { updated ->
                showAiDialog = false
                aiTargetStage = null
                onChange(updated)
            },
        )
    }

    val completedCount = remember(stages) { stages.count { it.status == TaskStatus.COMPLETED } }
    val totalStageMinutes = remember(stages) { stages.sumOf { it.estimatedMinutes ?: 0 } }
    val stageProgress = if (stages.isNotEmpty()) completedCount.toFloat() / stages.size.toFloat() else 0f

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RecordSectionTitle(
            title = "阶段拆分",
            badge = if (stages.isEmpty()) null else buildString {
                append("$completedCount / ${stages.size}")
                if (totalStageMinutes > 0) append(" · ${RecordTimeFormatter.formatDurationMinutes(totalStageMinutes)}")
            },
            trailing = if (canEdit) {
                {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (aiEnabled) {
                            DesktopPillButton(
                                text = "AI 建议",
                                tone = DesktopPillTone.SECONDARY,
                                enabled = !busy && stages.size < 100,
                                padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                onClick = {
                                    aiTargetStage = null
                                    showAiDialog = true
                                },
                                modifier = Modifier.testTag("task-stage-suggest"),
                            )
                        }
                        DesktopPillButton(
                            text = if (adding) "收起" else "+ 添加阶段",
                            tone = DesktopPillTone.SOFT,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                            onClick = { adding = !adding },
                            enabled = !busy && stages.size < 100,
                            modifier = Modifier.testTag("task-stage-create"),
                        )
                    }
                }
            } else null,
        )

        if (canEdit && totalStageMinutes > 0 && task.estimatedMinutes != totalStageMinutes) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.primarySoft.copy(alpha = .55f))
                    .border(1.dp, palette.primaryBorder.copy(alpha = .55f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "阶段估时合计 ${RecordTimeFormatter.formatDurationMinutes(totalStageMinutes)}，与当前任务预估不一致",
                    style = TextStyle(fontSize = 12.sp),
                    color = palette.ink,
                    modifier = Modifier.weight(1f),
                )
                DesktopPillButton(
                    text = "同步预估",
                    tone = DesktopPillTone.SOFT,
                    enabled = !busy,
                    padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    onClick = { onSync(totalStageMinutes) },
                    modifier = Modifier.testTag("sync-stage-total"),
                )
            }
        }

        if (adding && canEdit) {
            var name by remember { mutableStateOf("") }
            var minutes by remember { mutableStateOf<Int?>(null) }
            fun add() {
                if (busy || name.isBlank() || stages.size >= 100) return
                onChange(stages + TaskStage(UUID.randomUUID().toString(), name.trim(), minutes, TaskStatus.TODO))
                name = ""
                minutes = null
                adding = false
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(DesktopSurfaceTokens.SubCardBg)
                    .border(1.dp, palette.primaryBorder.copy(alpha = .65f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RecordCompactInput(
                        label = "",
                        value = name,
                        onValueChange = { name = it },
                        placeholder = "输入新阶段名称，回车添加",
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        inputTag = "inline-stage",
                        onEnter = ::add,
                    )
                    DesktopDurationUnitInput(
                        minutes = minutes,
                        onMinutesChange = { minutes = it },
                        placeholder = "时长（选填）",
                        enabled = !busy,
                        allowNull = true,
                        compact = true,
                        units = DesktopDurationUnit.entries,
                        inputWidth = 112.dp,
                        inputTag = "inline-stage-minutes",
                        unitTriggerTag = "inline-stage-unit",
                        unitItemTagPrefix = "inline-stage-unit",
                        inputContentDescription = "新阶段预计时长",
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                ) {
                    DesktopPillButton("取消", { adding = false }, tone = DesktopPillTone.GHOST, padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp))
                    DesktopPillButton(
                        text = "添加阶段",
                        onClick = ::add,
                        tone = DesktopPillTone.PRIMARY,
                        enabled = !busy && name.isNotBlank(),
                        padding = PaddingValues(horizontal = 12.dp, vertical = 4.5.dp),
                        modifier = Modifier.testTag("inline-stage-add"),
                    )
                }
            }
        }

        if (stages.isEmpty() && !adding) {
            Text(
                text = if (aiEnabled) "还没有拆分阶段，可点击「添加阶段」或使用「AI 建议」快速规划。" else "还没有拆分阶段，可点击右上角「+ 添加阶段」开始拆解。",
                color = palette.muted,
                fontSize = 12.sp,
            )
        }
        if (stages.isNotEmpty()) RecordProgressBar(progress = stageProgress, color = palette.primary)

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            stages.forEachIndexed { index, stage ->
                key(stage.id) {
                    StageDecompositionCard(
                        stage = stage,
                        stages = stages,
                        index = index,
                        sessions = sessions,
                        hover = hover,
                        nowMillis = nowMillis,
                        canEdit = canEdit,
                        canSchedule = canSchedule && task.status != TaskStatus.COMPLETED,
                        busy = busy,
                        aiEnabled = aiEnabled,
                        onScheduleStage = { onScheduleStage(stage) },
                        onUpdateMilestones = onUpdateMilestones,
                        onRefineAi = {
                            aiTargetStage = stage
                            showAiDialog = true
                        },
                        onChangeStages = onChange,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StageDecompositionCard(
    stage: TaskStage,
    stages: List<TaskStage>,
    index: Int,
    sessions: TaskWorkSessionsSnapshot,
    hover: SessionHover,
    nowMillis: Long,
    canEdit: Boolean,
    canSchedule: Boolean,
    busy: Boolean,
    aiEnabled: Boolean,
    onScheduleStage: () -> Unit,
    onUpdateMilestones: (WorkSession, List<MilestoneRef>) -> Unit,
    onRefineAi: () -> Unit,
    onChangeStages: (List<TaskStage>) -> Unit,
) {
    val palette = currentKaiXuPalette
    val done = stage.status == TaskStatus.COMPLETED
    val active = stage.status == TaskStatus.IN_PROGRESS
    var editingStage by remember(stage.id) { mutableStateOf(false) }
    var addingStep by remember(stage.id) { mutableStateOf(false) }
    var linkingSessions by remember(stage.id) { mutableStateOf(false) }

    val planned = remember(sessions.items) { sessions.items.filter { it.canEdit } }
    val linked = sessions.milestoneAnchors[stage.ref].orEmpty().filter { it.status != WorkSessionStatus.CANCELLED }

    fun replace(next: TaskStage) = onChangeStages(stages.map { if (it.id == stage.id) next else it })
    fun cycleStatus() {
        if (!canEdit || busy) return
        val next = when (stage.status) {
            TaskStatus.TODO -> TaskStatus.IN_PROGRESS
            TaskStatus.IN_PROGRESS -> TaskStatus.COMPLETED
            TaskStatus.COMPLETED -> TaskStatus.TODO
        }
        replace(stage.copy(status = next))
    }

    val shape = RoundedCornerShape(12.dp)
    val borderColor by animateColorAsState(
        targetValue = when {
            editingStage -> palette.primaryBorder
            active -> palette.primaryBorder.copy(alpha = .75f)
            else -> DesktopSurfaceTokens.SubCardBorder
        },
        animationSpec = DesktopSurfaceTokens.colorTween(160),
        label = "stage-card-border-${stage.id}",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = spring(dampingRatio = .86f, stiffness = 420f))
            .clip(shape)
            .background(Color.White)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        // 卡片头部：序号/完成态 + 阶段名称与交付目标 + 右上角统一状态与操作区
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val circleInteraction = remember { MutableInteractionSource() }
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
                    )
                    .then(
                        if (canEdit && !editingStage) {
                            Modifier.desktopInteractive(circleInteraction, enabled = !busy, pressScale = .92f, onClick = ::cycleStatus)
                        } else Modifier,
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

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stage.name,
                    style = TextStyle(
                        fontSize = 13.5.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                        textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    color = if (done) palette.muted else palette.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val metaParts = buildList {
                    stage.goal?.takeIf { it.isNotBlank() }?.let { add(it) }
                    val deps = stages.filter { it.id in stage.dependsOn }.map { it.name }
                    if (deps.isNotEmpty()) add("前置：${deps.joinToString("、")}")
                }
                if (metaParts.isNotEmpty() && !editingStage) {
                    Text(
                        text = metaParts.joinToString("  ·  "),
                        style = TextStyle(fontSize = 11.5.sp),
                        color = palette.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (!editingStage) {
                stage.estimatedMinutes?.let { mins ->
                    Text(
                        text = RecordTimeFormatter.formatDurationMinutes(mins),
                        style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                        color = palette.muted,
                    )
                }

                val statusInteraction = remember { MutableInteractionSource() }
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
                        .then(
                            if (canEdit) {
                                Modifier.desktopInteractive(statusInteraction, enabled = !busy, pressScale = .95f, onClick = ::cycleStatus)
                            } else Modifier,
                        )
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                        .testTag("task-stage-row-${index + 1}"),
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

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (canSchedule && !done) {
                        DesktopPillButton(
                            text = "排期",
                            tone = DesktopPillTone.GHOST,
                            enabled = !busy,
                            padding = PaddingValues(horizontal = 7.dp, vertical = 3.5.dp),
                            onClick = onScheduleStage,
                            modifier = Modifier.testTag("stage-schedule-${stage.id}"),
                        )
                    }
                    if (planned.isNotEmpty()) {
                        DesktopPillButton(
                            text = if (linkingSessions) "完成" else if (linked.isEmpty()) "关联时段" else "调整时段",
                            tone = if (linkingSessions) DesktopPillTone.SOFT else DesktopPillTone.GHOST,
                            enabled = !busy,
                            padding = PaddingValues(horizontal = 7.dp, vertical = 3.5.dp),
                            onClick = { linkingSessions = !linkingSessions },
                            modifier = Modifier.testTag("anchor-${stage.id}"),
                        )
                    }
                    if (canEdit) {
                        DesktopPillButton(
                            text = if (addingStep) "收起" else "添加步骤",
                            tone = if (addingStep) DesktopPillTone.SOFT else DesktopPillTone.GHOST,
                            enabled = !busy && stage.steps.size < 100,
                            padding = PaddingValues(horizontal = 7.dp, vertical = 3.5.dp),
                            onClick = { addingStep = !addingStep },
                            modifier = Modifier.testTag("inline-step-open-$index"),
                        )
                        if (aiEnabled) {
                            DesktopPillButton(
                                text = "AI 细化",
                                tone = DesktopPillTone.GHOST,
                                enabled = !busy && stage.steps.size < 100,
                                padding = PaddingValues(horizontal = 7.dp, vertical = 3.5.dp),
                                onClick = onRefineAi,
                                modifier = Modifier.testTag("refine-$index"),
                            )
                        }
                    }
                }
            }

            if (canEdit) {
                DesktopPillButton(
                    text = if (editingStage) "取消" else "编辑",
                    tone = DesktopPillTone.GHOST,
                    enabled = !busy,
                    padding = PaddingValues(horizontal = 7.dp, vertical = 3.5.dp),
                    onClick = {
                        editingStage = !editingStage
                        addingStep = false
                        linkingSessions = false
                    },
                    modifier = Modifier.testTag("inline-edit-$index"),
                )
            }
        }

        if (editingStage) {
            var draft by remember(stage) { mutableStateOf(stage) }
            DesktopHairlineDivider()
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StageFields(draft, stages, index, canEdit && !busy, { draft = it }) {
                    editingStage = false
                    onChangeStages(stages.withoutStage(stage.id))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (stages.size > 1) MoveButtons(stages, index, "stage") {
                            onChangeStages(it)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DesktopPillButton(
                            text = "取消",
                            tone = DesktopPillTone.GHOST,
                            enabled = !busy,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                            onClick = { editingStage = false },
                        )
                        DesktopPillButton(
                            text = "保存阶段",
                            tone = DesktopPillTone.PRIMARY,
                            enabled = canEdit && !busy && draft.name.isNotBlank(),
                            padding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                            onClick = {
                                replace(draft)
                                editingStage = false
                            },
                            modifier = Modifier.testTag("inline-save-$index"),
                        )
                    }
                }
            }
        } else {
            // 已关联时段胶囊展示（操作入口已统一收至右上角）
            if (linked.isNotEmpty() && !linkingSessions) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (session in linked) {
                        val source = remember(session.id) { MutableInteractionSource() }
                        val hovered by source.collectIsHoveredAsState()
                        hover.Track(session.id, hovered)
                        val late = !done && session.endsAt < nowMillis
                        val highlighted = hover.id == session.id
                        val bg = when {
                            late -> palette.liveTint
                            highlighted -> palette.primarySoft
                            else -> palette.sessionTint.copy(alpha = .72f)
                        }
                        val fg = when {
                            late -> palette.liveAccent
                            highlighted -> palette.primary
                            else -> palette.sessionAccent
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(bg)
                                .desktopInteractive(source, !busy && planned.isNotEmpty()) { linkingSessions = true }
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            RecordVectorIcon(RecordMenuIconKind.CALENDAR_LOCATE, fg, Modifier.size(10.dp))
                            Text(
                                text = (if (late) "原定 " else "") + RecordTimeFormatter.formatDateTimeCompact(session.startsAt),
                                style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                                color = fg,
                            )
                        }
                    }
                }
            }
            if (linkingSessions && planned.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(DesktopSurfaceTokens.SubCardBg)
                        .border(1.dp, DesktopSurfaceTokens.HairlineDivider, RoundedCornerShape(9.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    RecordOptionChipRow(
                        options = planned.map { it.session.id to it.session.displayRange() },
                        selected = "",
                        onSelect = { id ->
                            val session = planned.first { it.session.id == id }.session
                            val stageRefs = session.milestones.filter { it.kind == MilestoneTargetKind.STAGE }
                            onUpdateMilestones(
                                session,
                                if (stage.ref in stageRefs) stageRefs - stage.ref else stageRefs + stage.ref,
                            )
                        },
                        enabled = !busy,
                        tagPrefix = "anchor-${stage.id}",
                        selectedValues = linked.map { it.id },
                    )
                }
            }

            // 该阶段下的步骤清单与按需展开的新增输入
            if (stage.steps.isNotEmpty() || (canEdit && addingStep)) {
                DesktopHairlineDivider()
            }
            if (stage.steps.isNotEmpty()) {
                RecordSteps(
                    items = stage.steps,
                    accentColor = palette.primary,
                    tagPrefix = "task-steps-$index",
                    enabled = canEdit && !busy,
                    editing = false,
                    showHeader = false,
                ) { updatedSteps ->
                    replace(stage.copy(steps = updatedSteps))
                }
            }
            if (canEdit && addingStep) {
                QuickStep(
                    stage = stage,
                    index = index,
                    busy = busy,
                    onClose = { addingStep = false },
                    replace = ::replace,
                )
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
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SharedDateField(form.deadlineDate, "task-edit-deadline-date", !busy, label = "截止日期") {
                        onFormChange(form.copy(deadlineDate = it))
                    }
                    if (form.deadlineMode == TaskDeadlineMode.EXACT) {
                        RecordCompactInput(
                            label = "时刻（HH:mm）",
                            value = form.deadlineClock,
                            onValueChange = { onFormChange(form.copy(deadlineClock = it)) },
                            placeholder = "23:00",
                            enabled = !busy,
                            inputTag = "task-edit-deadline-clock",
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("预计总工时", style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = palette.muted)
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
            DesktopDurationUnitInput(
                minutes = form.estimatedMinutesText.toIntOrNull(),
                onMinutesChange = { onFormChange(form.copy(estimatedMinutesText = it?.toString().orEmpty())) },
                placeholder = "自定义时长（选填）",
                enabled = !busy,
                allowNull = true,
                showClearButton = true,
                units = DesktopDurationUnit.entries,
                inputTag = "task-edit-estimate",
                unitTriggerTag = "task-edit-estimate-unit",
                unitItemTagPrefix = "task-edit-estimate-unit",
                inputContentDescription = "预计总工时",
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
                        onFormChange(form.copy(workspaceId = id, links = links, assignee = form.assignee.takeIf { id == form.workspaceId }))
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
    hover: SessionHover,
    onRemaining: (Int) -> Unit,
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
            val remaining = task.stages.filter { it.status != TaskStatus.COMPLETED }.sumOf { it.estimatedMinutes ?: 0 }
            if (sessions.canScheduleMore && task.personalEstimate.minutes != null &&
                task.personalEstimate.minutes != remaining && task.stages.any { it.estimatedMinutes != null }) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.primarySoft.copy(alpha = .50f))
                        .border(1.dp, palette.primaryBorder.copy(alpha = .50f), RoundedCornerShape(9.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "未完阶段合计 ${RecordTimeFormatter.formatDurationMinutes(remaining)}",
                        style = TextStyle(fontSize = 11.5.sp),
                        color = palette.ink,
                        modifier = Modifier.weight(1f),
                    )
                    DesktopPillButton(
                        text = "同步剩余估时",
                        tone = DesktopPillTone.SOFT,
                        enabled = !busy,
                        padding = PaddingValues(horizontal = 9.dp, vertical = 3.5.dp),
                        onClick = { onRemaining(remaining) },
                        modifier = Modifier.testTag("sync-stage-remaining"),
                    )
                }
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
                            hover = hover,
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
    hover: SessionHover,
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
    hover.Track(session.id, fx.isHovered)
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
                restBorder = if (hover.id == session.id) palette.primaryBorder else DesktopSurfaceTokens.HairlineDivider,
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
            item.resolvedMilestones.summary()?.let { summary ->
                Text(
                    text = summary,
                    style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                    color = palette.sessionAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
    stages: List<TaskStage>,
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
                MilestonePickerSection(stages, form.milestones, !busy, "new-session-stage") { refs ->
                    val previous = stages.firstOrNull { it.ref == form.milestones.singleOrNull() }?.name
                    val next = stages.firstOrNull { it.ref == refs.singleOrNull() }?.name.orEmpty()
                    val note = if (form.note.isBlank() || form.note == previous) next else form.note
                    onFormChange(form.copy(milestones = refs, note = note, error = null))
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
            DesktopDurationUnitInput(
                minutes = form.focusTargetMinutesText.toIntOrNull(),
                onMinutesChange = { onFormChange(form.copy(focusTargetMinutesText = it?.toString().orEmpty(), error = null)) },
                label = "专注目标（选填）",
                placeholder = "留空则默认与计划时长一致",
                enabled = !busy,
                allowNull = true,
                showClearButton = true,
                units = listOf(DesktopDurationUnit.MINUTES, DesktopDurationUnit.HOURS),
                inputTag = "new-session-target",
                unitTriggerTag = "new-session-target-unit",
                unitItemTagPrefix = "new-session-target-unit",
                inputContentDescription = "专注目标",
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
    members: List<Pair<String, String>>?,
    refreshMembers: (() -> Unit)?,
    onChange: (TaskEditFormState) -> Unit,
) {
    fun updateStages(stages: List<TaskStage>) {
        onChange(form.copy(stages = stages))
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RecordSectionTitle("负责人", trailing = refreshMembers?.let { refresh ->
            { RecordEditButton("刷新成员", "task-members-refresh", enabled && members != null, refresh) }
        })
        val hint = when {
            members == null && refreshMembers != null -> "正在加载项目成员…"
            members.isNullOrEmpty() -> "暂时无法获取成员，可保留原分配或取消分配。"
            form.assignee != null && members.none { it.first == form.assignee } -> "当前负责人已不在项目中，请重新分配。"
            else -> null
        }
        if (hint != null) Text(hint, color = currentKaiXuPalette.muted, fontSize = 12.sp)
        RecordOptionChipRow(
            options = listOf(null to "未分配") + members.orEmpty(),
            selected = form.assignee,
            onSelect = { id -> onChange(form.copy(assignee = id)) },
            enabled = enabled,
            tagPrefix = "task-assignee",
        )
        if (!completed) {
            DesktopDurationUnitInput(
                minutes = form.remaining.toIntOrNull(),
                onMinutesChange = { onChange(form.copy(remaining = it?.toString().orEmpty())) },
                label = "个人剩余估时",
                placeholder = "留空自动估算，填 0 表示无需再排",
                enabled = enabled,
                allowNull = true,
                allowZero = true,
                showClearButton = true,
                units = DesktopDurationUnit.entries,
                inputTag = "task-edit-remaining",
                unitTriggerTag = "task-edit-remaining-unit",
                unitItemTagPrefix = "task-edit-remaining-unit",
                inputContentDescription = "个人剩余估时",
            )
        }
        RecordSectionTitle("阶段拆分")
        Column(Modifier.animateContentSize(tween(220)), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            form.stages.forEachIndexed { index, stage ->
                key(stage.id) {
                    fun update(next: TaskStage) {
                        updateStages(form.stages.map { if (it.id == stage.id) next else it })
                    }
                    StageFields(stage, form.stages, index, enabled, ::update) {
                        updateStages(form.stages.withoutStage(stage.id))
                    }
                    DesktopHairlineDivider()
                }
            }
        }
        RecordEditButton("添加阶段", "task-add-stage-btn", enabled) {
            onChange(form.withNewStage())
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

@Composable
internal fun <T> MoveButtons(items: List<T>, index: Int, tag: String, change: (List<T>) -> Unit) {
    fun move(to: Int) = change(items.toMutableList().apply { add(to, removeAt(index)) })
    if (index > 0) RecordEditButton("上移", "$tag-up-$index", true) { move(index - 1) }
    if (index < items.lastIndex) RecordEditButton("下移", "$tag-down-$index", true) { move(index + 1) }
}

@Composable
private fun QuickStep(
    stage: TaskStage,
    index: Int,
    busy: Boolean,
    onClose: () -> Unit,
    replace: (TaskStage) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    fun add() {
        if (busy || text.isBlank() || text.length > 240 || stage.steps.size >= 100) return
        replace(stage.copy(steps = stage.steps + TaskStep(UUID.randomUUID().toString(), text.trim(), false)))
        text = ""
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RecordCompactInput(
            label = "",
            value = text,
            onValueChange = { text = it },
            placeholder = "输入步骤，回车继续添加",
            enabled = !busy,
            modifier = Modifier.weight(1f),
            inputTag = "inline-step-$index",
            onEnter = ::add,
        )
        DesktopPillButton(
            text = "添加",
            tone = DesktopPillTone.SOFT,
            enabled = !busy && text.isNotBlank() && text.length <= 240,
            padding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            onClick = ::add,
            modifier = Modifier.testTag("inline-step-add-$index"),
        )
        DesktopPillButton(
            text = "收起",
            tone = DesktopPillTone.GHOST,
            enabled = !busy,
            padding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            onClick = onClose,
        )
    }
}

@Composable
private fun StageFields(
    stage: TaskStage, stages: List<TaskStage>, index: Int, enabled: Boolean,
    update: (TaskStage) -> Unit, remove: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RecordCompactInput(
            label = "", value = stage.name, placeholder = "阶段名称", enabled = enabled,
            onValueChange = { update(stage.copy(name = it)) },
            modifier = Modifier.weight(1f), inputTag = "task-stage-name-$index",
        )
        DesktopDurationUnitInput(
            minutes = stage.estimatedMinutes,
            onMinutesChange = { update(stage.copy(estimatedMinutes = it)) },
            placeholder = "时长",
            enabled = enabled,
            allowNull = true,
            compact = true,
            units = DesktopDurationUnit.entries,
            inputWidth = 112.dp,
            inputTag = "task-stage-minutes-$index",
            unitTriggerTag = "task-stage-unit-$index",
            unitItemTagPrefix = "task-stage-unit-$index",
            inputContentDescription = "阶段预计时长",
        )
        DesktopPillButton(
            text = "删除",
            tone = DesktopPillTone.GHOST,
            accentOverride = currentKaiXuPalette.liveAccent,
            enabled = enabled,
            padding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
            onClick = remove,
            modifier = Modifier.testTag("task-stage-remove-$index"),
        )
    }
    RecordCompactInput(
        label = "交付标准（选填）",
        value = stage.goal.orEmpty(),
        onValueChange = { update(stage.copy(goal = it.takeIf(String::isNotBlank))) },
        placeholder = "完成该阶段时要交付什么",
        enabled = enabled,
        inputTag = "stage-goal-$index",
    )
    if (stages.size > 1) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("前置阶段（可多选）", color = currentKaiXuPalette.muted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            RecordOptionChipRow(stages.filterNot { it.id == stage.id }.map { it.id to it.name }, "", { id ->
                val deps = stage.dependsOn
                update(stage.copy(dependsOn = if (id in deps) deps - id else deps + id))
            }, enabled, "stage-deps-$index", stage.dependsOn)
        }
    }
    RecordSteps(stage.steps, currentKaiXuPalette.primary, "task-steps-$index", enabled, true, reorder = true) {
        update(stage.copy(steps = it))
    }
}
