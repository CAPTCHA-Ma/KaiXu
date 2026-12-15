package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.WorkspaceDataSource
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.FutureSessionsDialog
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.records.RecordOptionChipRow
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.desktop.presentation.ui.scheduling.FixedEventEditorDialog
import com.kaixu.desktop.presentation.ui.scheduling.ReadOnlyOccurrenceDialog
import com.kaixu.desktop.presentation.ui.scheduling.SessionManagementDialog
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import com.kaixu.desktop.presentation.ui.scheduling.WorkSessionPlannerDialog
import com.kaixu.desktop.presentation.ui.scheduling.dayOf
import com.kaixu.domain.model.scheduling.FixedEventDetail
import com.kaixu.domain.model.scheduling.FixedEventTarget
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.CompleteTaskResult
import com.kaixu.domain.model.tasks.FutureSessionPolicy
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import com.kaixu.domain.usecase.scheduling.SessionWorkload
import com.kaixu.domain.usecase.tasks.TaskUseCases
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineFilter
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineWindow
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceOverviewViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

private val Shanghai = ZoneId.of("Asia/Shanghai")

internal fun currentWorkspaceWindow(): WorkspaceDeadlineWindow {
    val now = Instant.now()
    val today = now.atZone(Shanghai).toLocalDate()
    val end = today.plusDays(7)
    return WorkspaceDeadlineWindow(today.toString(), now.toEpochMilli(), end.toString(), end.atStartOfDay(Shanghai).toInstant().toEpochMilli())
}

internal fun localMoment(millis: Long): String =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(Instant.ofEpochMilli(millis).atZone(Shanghai))

private fun WorkSession.timeRange(): String {
    val start = localMoment(startsAt)
    val end = localMoment(endsAt)
    return start + "–" + if (start.take(10) == end.take(10)) end.takeLast(5) else end
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkspaceOverviewRoute(
    workspace: Workspace,
    viewModel: WorkspaceOverviewViewModel,
    workspaces: WorkspaceDataSource,
    fixedEventUseCases: FixedEventUseCases,
    workSessionUseCases: WorkSessionUseCases,
    taskUseCases: TaskUseCases,
    onOpenRecord: (LocalRecordTarget) -> Unit,
) {
    val workspaceId = workspace.id
    val archived = workspace.status == WorkspaceStatus.ARCHIVED
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var selectedOccurrence by remember(workspaceId) { mutableStateOf<FixedEventDetail?>(null) }
    var eventError by remember(workspaceId) { mutableStateOf<String?>(null) }
    var openingEvent by remember(workspaceId) { mutableStateOf(false) }
    var planningTaskId by remember(workspaceId) { mutableStateOf<String?>(null) }
    var sessionRequest by remember(workspaceId) { mutableStateOf<SessionRequest?>(null) }
    var decision by remember(workspaceId) { mutableStateOf<CompleteTaskResult.NeedsFutureSessionDecision?>(null) }
    var changingTask by remember(workspaceId) { mutableStateOf(false) }
    var taskError by remember(workspaceId) { mutableStateOf<String?>(null) }
    var includeCancelled by remember(workspaceId) { mutableStateOf(false) }
    val editable = !archived && workspace.ownerUserId == workspaces.actorId
    fun toggleTask(task: Task, policy: FutureSessionPolicy? = null) {
        if (!editable || changingTask) return
        changingTask = true
        taskError = null
        val reviewed = decision
        scope.launch {
            try {
                if (task.status == TaskStatus.COMPLETED) taskUseCases.reopen(task.id)
                else {
                    val result = taskUseCases.complete(task.id, policy = policy, reviewed = reviewed)
                    if (result is CompleteTaskResult.NeedsFutureSessionDecision) {
                        decision = result
                        return@launch
                    }
                }
                decision = null
                viewModel.refresh(workspaceId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                decision = null
                taskError = "任务状态未更新，请刷新概览后重试。"
            } finally {
                changingTask = false
            }
        }
    }
    // 本地任务、时段和专注共用修订信号。账号同步另有远端变更通知。
    LaunchedEffect(workspaceId, workspaces, workSessionUseCases) {
        launch { workSessionUseCases.revision.collect { viewModel.refresh(workspaceId, background = true) } }
        if (workspaces.account) launch {
            workspaces.changes.collect { viewModel.refresh(workspaceId, background = true) }
        }
        while (true) {
            delay(60_000L - System.currentTimeMillis().mod(60_000L))
            viewModel.advanceClock()
        }
    }
    var showAllTasks by androidx.compose.runtime.saveable.rememberSaveable(workspaceId) { mutableStateOf(false) }
    val data = state.overview?.takeIf { it.workspaceId == workspaceId }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("workspace-overview")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (workspaces.account) "工作区概览" else "本地概览",
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (archived) {
                Text(
                    "已归档",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("overview-archived"),
                )
                Spacer(Modifier.width(8.dp))
            }
            DesktopPillButton("刷新概览", { viewModel.refresh(workspaceId) }, enabled = !state.isLoading, tone = DesktopPillTone.GHOST)
        }
        if (archived) {
            Text("工作区已归档。可在日历中调整或取消本人已有的工作时段。", style = MaterialTheme.typography.bodySmall)
        }
        if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.loadError?.let { message ->
            Text(message, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { viewModel.refresh(workspaceId) }) { Text("重试概览") }
        }
        if (data != null) {
            if (data.allTaskCount > 0) key(workspaceId) {
                WorkspaceExecutionPanel(workspace.name, data, editable,
                    onPlan = { planningTaskId = it }, onManage = { sessionRequest = it },
                    onOpen = onOpenRecord)
            }
            Surface(shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("工作区任务", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (data.tasks.size > 4) DesktopPillButton(if (showAllTasks) "收起任务" else "全部任务",
                            onClick = { showAllTasks = !showAllTasks }, tone = DesktopPillTone.GHOST)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(22.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        RecordOptionChipRow(
                            options = listOf("ALL" to "全部状态", "TODO" to "待办", "IN_PROGRESS" to "进行中",
                                "COMPLETED" to "已完成"),
                            selected = state.statusFilter?.name ?: "ALL",
                            onSelect = { viewModel.onStatusFilterChanged(if (it == "ALL") null else TaskStatus.valueOf(it)) },
                            tagPrefix = "overview-status",
                        )
                        RecordOptionChipRow(
                            options = listOf(
                                WorkspaceDeadlineFilter.ALL to "全部截止",
                                WorkspaceDeadlineFilter.OVERDUE to "已过截止",
                                WorkspaceDeadlineFilter.NEXT_SEVEN_DAYS to "近七天",
                                WorkspaceDeadlineFilter.NO_DEADLINE to "无截止",
                            ),
                            selected = state.deadlineFilter, onSelect = viewModel::onDeadlineFilterChanged,
                            tagPrefix = "overview-deadline",
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    taskError?.let { Text(it, color = currentKaiXuPalette.liveAccent) }
                    val ordered = data.tasks.sortedBy { it.status == TaskStatus.COMPLETED }
                    val shown = if (showAllTasks) ordered else ordered.take(4)
                    val sessionsByTask = remember(data.workSessions) {
                        data.workSessions.filter { it.status != WorkSessionStatus.CANCELLED }.groupBy { it.taskId }
                    }
                    val now = data.execution.nowMillis
                    if (shown.isEmpty()) Text("没有符合条件的任务")
                    shown.forEach { task ->
                        WorkspaceTaskRow(
                            task, sessionsByTask[task.id].orEmpty(), now, data.execution.byTaskId[task.id]?.work,
                            editable = editable, changing = changingTask,
                            onToggle = { toggleTask(task) },
                            onOpen = { onOpenRecord(LocalRecordTarget(RecordKind.TASK, task.id)) },
                            onPlan = { planningTaskId = task.id },
                        )
                    }
                    if (!showAllTasks && ordered.size > 4) Text("显示 ${shown.size} / ${ordered.size} 项")
                }
            }
            Surface(shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("日程与我的工作时段", style = MaterialTheme.typography.titleMedium)
                    if (data.recurringOccurrences.isNotEmpty()) Text("重复事件显示近七天课次", style = MaterialTheme.typography.bodySmall)
                    eventError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (data.fixedEvents.isEmpty() && data.workSessions.isEmpty()) Text("暂无相关日程")
                    val occurrences = remember(data.recurringOccurrences) {
                        data.recurringOccurrences.associateBy { it.eventId to it.startsAt }
                    }
                    data.fixedEvents.forEach { event ->
                        val occurrence = occurrences[event.id to event.startsAt]
                        OutlinedButton(
                            onClick = {
                                if (occurrence == null) {
                                    onOpenRecord(LocalRecordTarget(RecordKind.EVENT, event.id))
                                } else if (!openingEvent) {
                                    openingEvent = true
                                    eventError = null
                                    scope.launch {
                                        try {
                                            val target = FixedEventTarget.Occurrence(
                                                requireNotNull(occurrence.seriesId), requireNotNull(occurrence.originalDate),
                                            )
                                            val detail = fixedEventUseCases.getDetail(target, LocalZone.of("Asia/Shanghai"))
                                            if (detail == null || detail.record.workspaceId != workspaceId) {
                                                eventError = "课次已变更，请刷新概览。"
                                            } else {
                                                selectedOccurrence = detail
                                            }
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            eventError = "读取事件失败，请重试。"
                                        } finally { openingEvent = false }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().testTag(
                                if (occurrence == null) "overview-event-${event.id}" else "overview-event-${occurrence.key}"
                            ),
                        ) { Text("${event.title}   ${localMoment(event.startsAt)}   固定事件" + (if (occurrence == null) "" else " · 重复") + if (archived) " · 已归档" else "") }
                    }
                    val cancelled = data.workSessions.count { it.status == WorkSessionStatus.CANCELLED }
                    if (data.workSessions.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val stats = data.execution
                            val pending = if (stats.review.isEmpty()) "" else "   ·   待跟进 ${stats.review.size} 段"
                            Text("待执行 ${stats.ready.size} 段$pending   ·   已完成 ${stats.completed.size} 段", Modifier.weight(1f),
                                fontSize = 13.sp, color = currentKaiXuPalette.muted)
                            if (cancelled > 0) DesktopPillButton(
                                if (includeCancelled) "收起已取消" else "查看已取消 $cancelled 段",
                                { includeCancelled = !includeCancelled }, Modifier.testTag("overview-toggle-cancelled"),
                                tone = DesktopPillTone.GHOST,
                            )
                        }
                    }
                    val visible = data.workSessions.filter { includeCancelled || it.status != WorkSessionStatus.CANCELLED }
                    if (visible.isNotEmpty()) Column {
                        visible.forEachIndexed { i, session ->
                            key(session.id) {
                                if (i > 0) DesktopHairlineDivider()
                                WorkspaceSessionRow(session, data.sessionTaskTitles[session.taskId] ?: "我的工作时段", archived,
                                    annotation = if (session.status == WorkSessionStatus.PLANNED) data.execution.reason(session) else null,
                                    highlight = data.execution.needsReview(session),
                                    onManage = { sessionRequest = SessionRequest(session) },
                                    onOpen = { onOpenRecord(LocalRecordTarget(RecordKind.SESSION, session.id)) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    decision?.let { pending ->
        FutureSessionsDialog(pending, changingTask, onDismiss = { decision = null }) {
            toggleTask(pending.task, it)
        }
    }
    sessionRequest?.let { request ->
        SessionManagementDialog(request, workSessionUseCases,
            onDismiss = {
                sessionRequest = null
                viewModel.refresh(workspaceId)
            },
            onApplied = { _, _ ->
                sessionRequest = null
                viewModel.refresh(workspaceId)
            },
        )
    }
    planningTaskId?.let { taskId ->
        WorkSessionPlannerDialog(taskId, workSessionUseCases,
            onDismiss = { planningTaskId = null },
            onEstimateSaved = { planningTaskId = null; viewModel.refresh(workspaceId) },
            onSaved = {
                planningTaskId = null
                viewModel.refresh(workspaceId)
            },
        )
    }
    selectedOccurrence?.let { detail ->
        val dismiss = { selectedOccurrence = null }
        if (detail.canEdit) {
            FixedEventEditorDialog(detail, workspaces, fixedEventUseCases, onDismiss = dismiss, onSaved = {
                selectedOccurrence = null
                viewModel.refresh(workspaceId)
            })
        } else {
            ReadOnlyOccurrenceDialog(detail, onDismiss = dismiss)
        }
    }
}

@Composable
private fun WorkspaceTaskRow(
    task: Task,
    sessions: List<WorkSession>,
    now: Long,
    workload: SessionWorkload?,
    editable: Boolean,
    changing: Boolean,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onPlan: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val completed = task.status == TaskStatus.COMPLETED
    val due = RecordTimeFormatter.formatDeadline(task.deadline, completed, now)
    val next = sessions.firstOrNull { it.status == WorkSessionStatus.PLANNED && it.endsAt > now }
    val remaining = workload?.remainingMinutes
    val coverage = when {
        workload == null -> null
        remaining != null && remaining > 0 -> "待排 $remaining 分钟"
        workload.excessMinutes > 0 -> "超出预估 ${workload.excessMinutes} 分钟"
        remaining == 0 -> "已排满"
        else -> null
    }
    val status = when (task.status) {
        TaskStatus.TODO -> "待办"
        TaskStatus.IN_PROGRESS -> "进行中"
        TaskStatus.COMPLETED -> "已完成"
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    DesktopSubSurface(backgroundColor = if (hovered) DesktopSurfaceTokens.SubCardHoverBg else DesktopSurfaceTokens.SubCardBg) {
        Row(Modifier.fillMaxWidth().padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).testTag("overview-task-${task.id}")
                    .desktopInteractive(interaction, pressScale = .99f, onClick = onOpen).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DesktopRecordGlyph(DesktopRecordGlyphKind.TASK_DIAMOND, palette.primary,
                    filled = !completed, modifier = Modifier.size(13.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(task.title, color = palette.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(status, due?.label ?: "无截止", task.estimatedMinutes?.takeIf { it > 0 }?.let { "预计 $it 分钟" })
                        .joinToString("  ·  "), color = if (due?.isOverdue == true) palette.liveAccent else palette.muted,
                        fontSize = 12.sp)
                }
                if (sessions.isEmpty()) {
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("未排期", fontSize = 12.sp, color = palette.muted)
                        coverage?.let { Text(it, fontSize = 12.sp, color = palette.muted) }
                    }
                } else {
                    DesktopRecordGlyph(DesktopRecordGlyphKind.SESSION_PILL, palette.sessionAccent,
                        modifier = Modifier.size(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("已排 ${sessions.size} 段", color = palette.ink, fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold)
                            if (coverage != null) Text(coverage,
                                color = palette.muted, fontSize = 12.sp)
                        }
                        if (workload != null && workload.lateMinutes > 0) {
                            Text("超期 ${workload.lateMinutes} 分钟", color = palette.liveAccent, fontSize = 12.sp)
                        } else if (next != null) Text(next.timeRange(), color = palette.muted, fontSize = 12.sp)
                    }
                }
            }
            if (editable) DesktopPillButton(if (completed) "重新打开" else "完成任务", onToggle,
                Modifier.testTag("overview-toggle-task-${task.id}"), DesktopPillTone.GHOST, enabled = !changing)
            if (editable && !completed) DesktopPillButton(if (sessions.isEmpty()) "排期" else "再安排",
                onPlan, Modifier.testTag("overview-plan-${task.id}"), tone = DesktopPillTone.SOFT)
        }
    }
}

@Composable
private fun WorkspaceSessionRow(
    session: WorkSession,
    title: String,
    archived: Boolean,
    onManage: () -> Unit,
    onOpen: () -> Unit,
    annotation: String? = null,
    highlight: Boolean = false,
) {
    val palette = currentKaiXuPalette
    val label = when (session.status) {
        WorkSessionStatus.PLANNED -> "已安排"
        WorkSessionStatus.COMPLETED -> "已完成"
        WorkSessionStatus.CANCELLED -> "已取消"
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val tint = if (highlight) palette.liveAccent else when (session.status) {
        WorkSessionStatus.PLANNED -> palette.sessionAccent
        WorkSessionStatus.COMPLETED -> palette.primary
        WorkSessionStatus.CANCELLED -> palette.muted
    }
    Row(Modifier.fillMaxWidth().background(if (hovered) DesktopSurfaceTokens.SubCardBg else Color.Transparent,
        RoundedCornerShape(10.dp)).padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).testTag("overview-session-${session.id}")
            .desktopInteractive(interaction, pressScale = .99f, onClick = onOpen)
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(3.dp, 34.dp).background(tint, RoundedCornerShape(2.dp)))
            Column(Modifier.width(174.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val start = RecordZone.localDateOf(session.startsAt)
                val days = dayOf(session.endsAt).toEpochDay() - dayOf(session.startsAt).toEpochDay()
                val range = RecordTimeFormatter.formatClockRange(session.startsAt, session.endsAt)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(range,
                        color = palette.ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1)
                    if (days > 0) {
                        Surface(color = palette.primarySoft, shape = RoundedCornerShape(6.dp)) {
                            Text(if (days == 1L) "次日" else "+$days 天", Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                color = palette.primary, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
                val date = RecordTimeFormatter.formatMonthDay(start) + " " + RecordTimeFormatter.weekdayLabel(start)
                Text("$date  ·  ${duration(session.endsAt - session.startsAt)}", color = palette.muted, fontSize = 12.sp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = palette.ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                session.note?.let { Text(it, fontSize = 12.sp, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Text(annotation ?: (label + if (archived) " · 已归档" else ""), color = tint, fontSize = 12.sp)
        }
        if (!archived) DesktopPillButton(if (highlight) "处理" else "管理", onManage,
            Modifier.testTag("overview-manage-${session.id}"),
            tone = if (highlight) DesktopPillTone.SOFT else DesktopPillTone.GHOST,
            padding = PaddingValues(horizontal = 12.dp, vertical = 5.dp))
    }
}
