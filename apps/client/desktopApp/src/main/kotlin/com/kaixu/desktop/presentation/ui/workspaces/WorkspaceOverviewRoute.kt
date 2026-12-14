package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.records.RecordOptionChipRow
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.scheduling.FixedEventEditorDialog
import com.kaixu.desktop.presentation.ui.scheduling.ReadOnlyOccurrenceDialog
import com.kaixu.desktop.presentation.ui.scheduling.WorkSessionPlannerDialog
import com.kaixu.domain.model.scheduling.FixedEventDetail
import com.kaixu.domain.model.scheduling.FixedEventTarget
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineFilter
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineWindow
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceOverviewViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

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
    LaunchedEffect(workspaceId, workspaces) {
        if (workspaces.account) workspaces.changes.collect { viewModel.refresh(workspaceId) }
        else viewModel.refresh(workspaceId)
    }
    var showAllTasks by androidx.compose.runtime.saveable.rememberSaveable(workspaceId) { mutableStateOf(false) }
    val data = state.overview?.takeIf { it.workspaceId == workspaceId }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("workspace-overview")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("本地概览", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(20.dp))
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                if (data != null) {
                    val metrics = listOf("未完成" to data.incompleteTaskCount, "已完成" to data.completedTaskCount,
                        "近期截止" to data.upcomingTasks.size)
                    metrics.forEach { (label, value) ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(label, style = MaterialTheme.typography.bodySmall, color = currentKaiXuPalette.muted)
                            Text(value.toString(), style = MaterialTheme.typography.titleMedium, color = currentKaiXuPalette.primaryDeep)
                        }
                    }
                }
            }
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
            Text("工作区已归档；已有任务、日程和工作时段继续显示，只读。", style = MaterialTheme.typography.bodySmall)
        }
        if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.loadError?.let { message ->
            Text(message, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { viewModel.refresh(workspaceId) }) { Text("重试概览") }
        }
        if (data != null) {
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
                    val ordered = data.tasks.sortedBy { it.status == TaskStatus.COMPLETED }
                    val shown = if (showAllTasks) ordered else ordered.take(4)
                    val sessionsByTask = remember(data.workSessions) {
                        data.workSessions.filter { it.status != WorkSessionStatus.CANCELLED }.groupBy { it.taskId }
                    }
                    val now = System.currentTimeMillis()
                    if (shown.isEmpty()) Text("没有符合条件的任务")
                    shown.forEach { task ->
                        WorkspaceTaskRow(
                            task, sessionsByTask[task.id].orEmpty(), now,
                            canPlan = !archived && workspace.ownerUserId == workspaces.actorId && task.status != TaskStatus.COMPLETED,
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
                    data.workSessions.forEach { session ->
                        WorkspaceSessionRow(session, data.sessionTaskTitles[session.taskId] ?: "我的工作时段", archived) {
                            onOpenRecord(LocalRecordTarget(RecordKind.SESSION, session.id))
                        }
                    }
                }
            }
        }
    }
    planningTaskId?.let { taskId ->
        WorkSessionPlannerDialog(taskId, workSessionUseCases,
            onDismiss = { planningTaskId = null },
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
    canPlan: Boolean,
    onOpen: () -> Unit,
    onPlan: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val completed = task.status == TaskStatus.COMPLETED
    val due = RecordTimeFormatter.formatDeadline(task.deadline, completed, now)
    val next = sessions.firstOrNull { it.status == WorkSessionStatus.PLANNED && it.endsAt > now }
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
                    Text("未排期", fontSize = 12.sp, color = palette.muted)
                } else {
                    DesktopRecordGlyph(DesktopRecordGlyphKind.SESSION_PILL, palette.sessionAccent,
                        modifier = Modifier.size(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("已排 ${sessions.size} 段", color = palette.ink, fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold)
                        if (next != null) Text(next.timeRange(), color = palette.muted, fontSize = 12.sp)
                    }
                }
            }
            if (canPlan) DesktopPillButton(if (sessions.isEmpty()) "排期" else "再安排",
                onPlan, Modifier.testTag("overview-plan-${task.id}"), tone = DesktopPillTone.SOFT)
        }
    }
}

@Composable
private fun WorkspaceSessionRow(session: WorkSession, title: String, archived: Boolean, onOpen: () -> Unit) {
    val palette = currentKaiXuPalette
    val label = when (session.status) {
        WorkSessionStatus.PLANNED -> "已安排"
        WorkSessionStatus.COMPLETED -> "已完成"
        WorkSessionStatus.CANCELLED -> "已取消"
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    DesktopSubSurface(
        Modifier.fillMaxWidth().testTag("overview-session-${session.id}")
            .desktopInteractive(interaction, pressScale = .99f, onClick = onOpen),
        backgroundColor = if (hovered) DesktopSurfaceTokens.SubCardHoverBg else DesktopSurfaceTokens.SubCardBg,
    ) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            DesktopRecordGlyph(DesktopRecordGlyphKind.SESSION_PILL, palette.sessionAccent,
                filled = session.status == WorkSessionStatus.PLANNED, modifier = Modifier.size(14.dp))
            Text(session.timeRange(), color = palette.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(title, Modifier.weight(1f), color = palette.ink, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(label + if (archived) " · 已归档" else "", color = palette.muted, fontSize = 12.sp)
        }
    }
}
