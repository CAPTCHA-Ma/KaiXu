package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.FutureSessionsDialog
import com.kaixu.desktop.presentation.ui.scheduling.SessionManagementDialog
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import com.kaixu.desktop.presentation.ui.scheduling.WorkSessionPlannerDialog
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.CompleteTaskResult
import com.kaixu.domain.model.tasks.FutureSessionPolicy
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import com.kaixu.domain.usecase.tasks.TaskUseCases
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceOverviewViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.kaixu.domain.usecase.workspaces.WorkspaceOverview
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineWindow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Shanghai = ZoneId.of("Asia/Shanghai")

internal fun currentWorkspaceWindow(): WorkspaceDeadlineWindow {
    val now = Instant.now()
    val today = now.atZone(Shanghai).toLocalDate()
    val end = today.plusDays(7)
    return WorkspaceDeadlineWindow(
        todayDate = today.toString(),
        nowMillis = now.toEpochMilli(),
        upcomingEndDateExclusive = end.toString(),
        upcomingEndMillisExclusive = end.atStartOfDay(Shanghai).toInstant().toEpochMilli(),
    )
}

internal fun localMoment(millis: Long): String =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(Instant.ofEpochMilli(millis).atZone(Shanghai))

private fun WorkSession.timeRange(): String {
    val start = localMoment(startsAt)
    val end = localMoment(endsAt)
    return start + "–" + if (start.take(10) == end.take(10)) end.takeLast(5) else end
}

internal class WorkspaceActions(
    val editable: Boolean,
    val changing: Boolean,
    val error: String?,
    val plan: (String) -> Unit,
    val manage: (SessionRequest) -> Unit,
    val toggle: (Task) -> Unit,
)

@Composable
internal fun workspaceActions(
    workspace: Workspace,
    viewModel: WorkspaceOverviewViewModel,
    actorId: String,
    workSessionUseCases: WorkSessionUseCases,
    taskUseCases: TaskUseCases,
): WorkspaceActions {
    val workspaceId = workspace.id
    val archived = workspace.status == WorkspaceStatus.ARCHIVED
    val scope = rememberCoroutineScope()
    var planningTaskId by remember(workspaceId) { mutableStateOf<String?>(null) }
    var sessionRequest by remember(workspaceId) { mutableStateOf<SessionRequest?>(null) }
    var decision by remember(workspaceId) { mutableStateOf<CompleteTaskResult.NeedsFutureSessionDecision?>(null) }
    var changingTask by remember(workspaceId) { mutableStateOf(false) }
    var taskError by remember(workspaceId) { mutableStateOf<String?>(null) }
    val editable = !archived && workspace.ownerUserId == actorId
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
    return WorkspaceActions(
        editable, changingTask, taskError,
        plan = { if (editable) planningTaskId = it },
        manage = { if (!archived) sessionRequest = it },
        toggle = { toggleTask(it) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskScheduleActions(task: Task, data: WorkspaceOverview, sessions: List<WorkSession>, actions: WorkspaceActions?) {
    val palette = currentKaiXuPalette
    val completed = task.status == TaskStatus.COMPLETED
    val work = data.execution.byTaskId[task.id]?.work
    val next = sessions.firstOrNull { it.status == WorkSessionStatus.PLANNED && it.endsAt > data.execution.nowMillis }
    val summary = buildList {
        if (sessions.isNotEmpty()) add("已排 ${sessions.size} 段") else if (!completed) add("未排期")
        if (!completed && work != null) {
            if (work.excessMinutes > 0) add("超出预估 ${work.excessMinutes} 分钟")
            else work.remainingMinutes?.let { add(if (it > 0) "待排 $it 分钟" else "已排满") }
            if (work.lateMinutes > 0) add("超期 ${work.lateMinutes} 分钟")
        }
        if (next != null) add("下次 ${next.timeRange()}")
    }
    if (summary.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        summary.forEach { label ->
            Text(label, fontSize = 11.sp, color = if ((work?.lateMinutes ?: 0) > 0) palette.liveAccent else palette.muted)
        }
    }
    if (actions?.editable == true) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!completed) DesktopPillButton(if (sessions.isEmpty()) "排期" else "再安排",
                { actions.plan(task.id) }, Modifier.testTag("overview-plan-${task.id}"),
                tone = DesktopPillTone.SOFT, enabled = !actions.changing, padding = PaddingValues(9.dp, 4.dp))
            DesktopPillButton(if (completed) "重新打开" else "完成任务", { actions.toggle(task) },
                Modifier.testTag("overview-toggle-task-${task.id}"), tone = DesktopPillTone.GHOST,
                enabled = !actions.changing, padding = PaddingValues(9.dp, 4.dp))
        }
    }
}
