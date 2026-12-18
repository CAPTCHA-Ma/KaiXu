package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.scheduling.SessionOperation
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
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
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineWindow
import com.kaixu.domain.usecase.workspaces.WorkspaceOverview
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
    return WorkspaceDeadlineWindow(
        todayDate = today.toString(),
        nowMillis = now.toEpochMilli(),
        upcomingEndDateExclusive = end.toString(),
        upcomingEndMillisExclusive = end.atStartOfDay(Shanghai).toInstant().toEpochMilli(),
    )
}

internal fun localMoment(millis: Long): String =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(Instant.ofEpochMilli(millis).atZone(Shanghai))

internal fun WorkSession.timeRange(): String {
    val start = localMoment(startsAt)
    val end = localMoment(endsAt)
    return start + "–" + if (start.take(10) == end.take(10)) end.takeLast(5) else end
}

internal class WorkspaceActions(
    val editable: Boolean,
    val canPlan: Boolean,
    val changing: Boolean,
    val error: String?,
    val planningTaskId: String?,
    val sessionRequest: SessionRequest?,
    val decision: CompleteTaskResult.NeedsFutureSessionDecision?,
    val plan: (String) -> Unit,
    val dismissPlan: () -> Unit,
    val onEstimateSaved: () -> Unit,
    val onPlanSaved: (List<WorkSession>) -> Unit,
    val manage: (SessionRequest) -> Unit,
    val dismissManage: () -> Unit,
    val onManageApplied: (SessionOperation, WorkSession) -> Unit,
    val dismissDecision: () -> Unit,
    val chooseDecision: (FutureSessionPolicy) -> Unit,
    val toggle: (Task) -> Unit,
)

@Composable
internal fun rememberWorkspaceActions(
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
    val editable = !archived && (workspace.ownerUserId == actorId ||
        workspace.visibility == "SHARED" && "CREATE_TASK" in workspace.allowedActions.orEmpty())
    val canPlan = !archived && workspace.allowsPersonalSchedule(actorId)

    fun toggleTask(task: Task, policy: FutureSessionPolicy? = null) {
        if (!editable || changingTask) return
        changingTask = true
        taskError = null
        val reviewed = decision
        scope.launch {
            try {
                if (task.status == TaskStatus.COMPLETED) {
                    taskUseCases.reopen(task.id)
                } else {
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
            } catch (failure: Exception) {
                decision = null
                taskError = (failure as? IllegalArgumentException)?.message ?: "任务状态未更新，请刷新概览后重试。"
            } finally {
                changingTask = false
            }
        }
    }

    return WorkspaceActions(
        editable = editable,
        canPlan = canPlan,
        changing = changingTask,
        error = taskError,
        planningTaskId = planningTaskId,
        sessionRequest = sessionRequest,
        decision = decision,
        plan = { if (canPlan) planningTaskId = it },
        dismissPlan = { planningTaskId = null },
        onEstimateSaved = {
            planningTaskId = null
            viewModel.refresh(workspaceId)
        },
        onPlanSaved = {
            planningTaskId = null
            viewModel.refresh(workspaceId)
        },
        manage = { if (canPlan) sessionRequest = it },
        dismissManage = {
            sessionRequest = null
            viewModel.refresh(workspaceId)
        },
        onManageApplied = { _, _ ->
            sessionRequest = null
            viewModel.refresh(workspaceId)
        },
        dismissDecision = { decision = null },
        chooseDecision = { policy ->
            decision?.let { pending -> toggleTask(pending.task, policy) }
        },
        toggle = { toggleTask(it) },
    )
}

internal fun buildTaskScheduleSignals(
    task: Task,
    data: WorkspaceOverview,
    sessions: List<WorkSession>,
): List<Pair<String, Boolean>> {
    val completed = task.status == TaskStatus.COMPLETED
    val work = data.execution.byTaskId[task.id]?.work
    val next = sessions.firstOrNull { it.status == WorkSessionStatus.PLANNED && it.endsAt > data.execution.nowMillis }
    val late = (work?.lateMinutes ?: 0) > 0
    return buildList {
        if (sessions.isNotEmpty()) add("已排 ${sessions.size} 段" to false)
        else if (!completed) add("未排期" to false)
        if (!completed && work != null) {
            if (work.excessMinutes > 0) {
                add("超出预估 ${work.excessMinutes} 分钟" to late)
            } else {
                work.remainingMinutes?.let { rem ->
                    add((if (rem > 0) "待排 $rem 分钟" else "已排满") to late)
                }
            }
            if (work.lateMinutes > 0) add("超期 ${work.lateMinutes} 分钟" to true)
        }
        if (next != null) add("下次 ${next.timeRange()}" to false)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskMetaSignalsRow(
    signals: List<Pair<String, Boolean>>,
    accentSignals: List<Pair<String, androidx.compose.ui.graphics.Color>> = emptyList(),
) {
    if (accentSignals.isEmpty() && signals.isEmpty()) return
    val palette = currentKaiXuPalette
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        var idx = 0
        accentSignals.forEach { (label, color) ->
            if (idx > 0) {
                Text(
                    text = "·",
                    style = TextStyle(fontSize = 11.sp),
                    color = palette.subtle,
                    modifier = androidx.compose.ui.Modifier.align(Alignment.CenterVertically),
                )
            }
            Text(
                text = label,
                style = TextStyle(
                    fontSize = 11.5.sp,
                    fontWeight = if (color == palette.liveAccent) FontWeight.SemiBold else FontWeight.Normal,
                    fontFeatureSettings = "tnum",
                ),
                color = color,
                maxLines = 1,
            )
            idx++
        }
        signals.forEach { (label, alert) ->
            if (idx > 0) {
                Text(
                    text = "·",
                    style = TextStyle(fontSize = 11.sp),
                    color = palette.subtle,
                    modifier = androidx.compose.ui.Modifier.align(Alignment.CenterVertically),
                )
            }
            Text(
                text = label,
                style = TextStyle(
                    fontSize = 11.5.sp,
                    fontWeight = if (alert) FontWeight.SemiBold else FontWeight.Normal,
                    fontFeatureSettings = "tnum",
                ),
                color = if (alert) palette.liveAccent else palette.muted,
                maxLines = 1,
            )
            idx++
        }
    }
}
