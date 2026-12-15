package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordMenuIconKind
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
import com.kaixu.desktop.presentation.ui.scheduling.CalendarChevronGlyph
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.usecase.workspaces.TaskPlan
import com.kaixu.domain.usecase.workspaces.WorkspaceExecution
import com.kaixu.domain.usecase.workspaces.WorkspaceOverview

internal enum class ExecutionPage(val label: String, val icon: RecordMenuIconKind) {
    WORKLOAD("待排工时", RecordMenuIconKind.CLOCK),
    WEEK("未来七天", RecordMenuIconKind.CALENDAR_LOCATE),
    SESSIONS("时段执行", RecordMenuIconKind.STOP_CHECK),
    FOCUS("实际专注", RecordMenuIconKind.PLAY),
}

internal fun workTime(minutes: Long): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours == 0L -> "$rest 分钟"
        rest == 0L -> "$hours 小时"
        else -> "$hours 小时 $rest 分"
    }
}

internal fun duration(millis: Long): String =
    if (millis in 1L..59_999L) "不足 1 分钟" else workTime(millis / 60_000)

internal fun WorkspaceExecution.valueFor(page: ExecutionPage): String = when (page) {
    ExecutionPage.WORKLOAD -> when {
        plans.isNotEmpty() && plans.size == unestimated.size -> "未估时"
        gaps.isEmpty() && unestimated.isNotEmpty() -> "${unestimated.size} 项未估时"
        remainingMinutes == 0L -> if (plans.isEmpty()) "无待办" else "已覆盖"
        else -> workTime(remainingMinutes)
    }
    ExecutionPage.WEEK -> if (weekMillis == 0L) "未安排" else duration(weekMillis)
    ExecutionPage.SESSIONS -> if (sessionCount == 0) "暂无时段" else "${completed.size} / $sessionCount 段"
    ExecutionPage.FOCUS -> if (focusMillis == 0L) "暂无记录" else duration(focusMillis)
}

@Composable
internal fun WorkspaceExecutionPanel(
    workspaceName: String,
    data: WorkspaceOverview,
    editable: Boolean,
    onPlan: (String) -> Unit,
    onManage: (SessionRequest) -> Unit,
    onOpen: (LocalRecordTarget) -> Unit,
) {
    val stats = data.execution
    var page by remember { mutableStateOf<ExecutionPage?>(null) }
    DesktopPanelSurface(Modifier.fillMaxWidth().testTag("execution-panel"), fillMaxSize = false) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            val suggestion = data.nextStep(editable)
            BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                if (maxWidth >= 700.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                        TaskCompletion(data, Modifier.weight(.85f))
                        NextStep(suggestion, Modifier.weight(1.35f)) { page = suggestion.page }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        TaskCompletion(data, Modifier.fillMaxWidth())
                        NextStep(suggestion, Modifier.fillMaxWidth()) { page = suggestion.page }
                    }
                }
            }
            DesktopHairlineDivider()
            BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                val columns = when {
                    maxWidth >= 800.dp -> 4
                    maxWidth >= 420.dp -> 2
                    else -> 1
                }
                Column {
                    for (pages in ExecutionPage.entries.chunked(columns)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            pages.forEach { target ->
                                ExecutionShortcut(target, stats.valueFor(target)) { page = target }
                            }
                        }
                    }
                }
            }
        }
    }
    page?.let { selected ->
        ExecutionDetails(workspaceName, data, selected, editable, onPage = { page = it },
            onPlan = onPlan, onManage = onManage, onOpen = { page = null; onOpen(it) }, onClose = { page = null })
    }
}

@Composable
private fun RowScope.ExecutionShortcut(target: ExecutionPage, value: String, onClick: () -> Unit) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    Row(Modifier.weight(1f).testTag("execution-open-$target")
        .desktopInteractive(interaction, onClick = onClick)
        .background(if (hover) palette.primarySoft else Color.Transparent, RoundedCornerShape(9.dp))
        .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
        RecordVectorIcon(target.icon, if (hover) palette.primary else palette.muted, Modifier.size(16.dp))
        Text(if (target == ExecutionPage.SESSIONS) "完成时段" else target.label, fontSize = 13.sp, color = palette.muted)
        Text(value, Modifier.weight(1f), fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold, color = if (hover) palette.primary else palette.ink)
        CalendarChevronGlyph(true, if (hover) palette.primary else palette.subtle, Modifier.size(12.dp))
    }
}

internal fun WorkspaceExecution.reason(item: WorkSession): String = when {
    item.endsAt <= nowMillis -> "已结束待确认"
    item.id in lateIds && item.id in overlapIds -> "超期且重叠"
    item.id in lateIds -> "超出任务截止时间"
    item.id in overlapIds -> "时段重叠"
    item.startsAt <= nowMillis -> "当前时段"
    else -> "已安排"
}

internal fun TaskPlan.pastDeadline(now: Long) = cutoff?.let { it <= now } == true

private data class Suggestion(val page: ExecutionPage, val title: String, val context: String, val action: String)

/** 一次只给一个明确的去向。待确认、超期、重叠可能同时存在，同一段只报一次。 */
private fun WorkspaceOverview.nextStep(editable: Boolean): Suggestion {
    val stats = execution
    val review = stats.review
    val next = stats.upcoming.firstOrNull()
    val gap = stats.gaps.firstOrNull()
    val overdue = stats.gaps.count { it.pastDeadline(stats.nowMillis) }
    fun agenda(item: WorkSession): Suggestion {
        val active = item.startsAt <= stats.nowMillis
        val date = RecordTimeFormatter.formatDateTimeCompact(item.startsAt)
        val title = if (active) "当前时段    至 ${RecordTimeFormatter.formatDateTimeCompact(item.endsAt)}" else "下一段    $date"
        return Suggestion(if (stats.weekSessionCount > 0) ExecutionPage.WEEK else ExecutionPage.SESSIONS,
            title, sessionTaskTitles[item.taskId].orEmpty(), "查看安排")
    }
    return when {
        review.isNotEmpty() -> {
            val single = review.singleOrNull()
            val reasons = review.groupingBy { stats.reason(it) }.eachCount()
            val context = if (single == null) reasons.entries.joinToString("   ·   ") { (reason, n) -> "$n 段$reason" }
                else sessionTaskTitles[single.taskId].orEmpty()
            val title = if (single == null) "${review.size} 个时段需要跟进" else stats.reason(single)
            Suggestion(ExecutionPage.SESSIONS, title, context, if (editable) "去处理" else "查看时段")
        }
        next != null && next.startsAt <= stats.nowMillis -> agenda(next)
        gap != null && overdue > 0 -> Suggestion(ExecutionPage.WORKLOAD, "$overdue 项任务已过截止时间",
            "${gap.task.title}   ·   还差 ${workTime(gap.gapMinutes)}", "查看工时")
        gap != null -> Suggestion(ExecutionPage.WORKLOAD, "${stats.gaps.size} 项任务待补齐",
            "${gap.task.title}   ·   还差 ${workTime(gap.gapMinutes)}", if (editable) "去补齐" else "查看工时")
        next != null -> agenda(next)
        stats.unestimated.isNotEmpty() -> Suggestion(ExecutionPage.WORKLOAD, "${stats.unestimated.size} 项任务未估时",
            "设置预估后即可计算待排工时", "查看任务")
        incompleteTaskCount == 0 -> Suggestion(ExecutionPage.SESSIONS, "全部任务已完成",
            "已完成 ${stats.completed.size} 个工作时段", "回顾时段")
        else -> Suggestion(ExecutionPage.WORKLOAD, "预估工时已覆盖", "尚有 $incompleteTaskCount 项任务未完成", "查看工时")
    }
}

@Composable
private fun NextStep(step: Suggestion, modifier: Modifier, onClick: () -> Unit) {
    val palette = currentKaiXuPalette
    Row(modifier.testTag("execution-suggestion").background(palette.primarySoft, RoundedCornerShape(12.dp))
        .padding(horizontal = 18.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(step.title, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = palette.ink)
            Text(step.context, fontSize = 13.sp, lineHeight = 18.sp, color = palette.muted,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        DesktopPillButton(step.action, onClick, Modifier.testTag("execution-details"), DesktopPillTone.PRIMARY,
            padding = PaddingValues(horizontal = 18.dp, vertical = 9.dp))
    }
}

@Composable
private fun TaskCompletion(data: WorkspaceOverview, modifier: Modifier) {
    val palette = currentKaiXuPalette
    val done = data.completedTaskCount
    val total = data.allTaskCount
    Column(modifier.testTag("execution-tasks").padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("任务进度", Modifier.weight(1f), color = palette.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text("已完成 $done / $total 项", color = palette.primaryDeep, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        // 少量任务每项一格，项目庞大时切换为连续进度，避免密集细线。
        Canvas(Modifier.fillMaxWidth().height(7.dp).semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(done.toFloat() / total, 0f..1f)
        }) {
            val slots = if (size.width / total >= 14.dp.toPx()) total else 1
            val gap = 4.dp.toPx()
            val width = (size.width - gap * (slots - 1)) / slots
            val radius = CornerRadius(size.height / 2)
            repeat(slots) { i ->
                val start = Offset(i * (width + gap), 0f)
                val fraction = if (slots == 1) done.toFloat() / total else if (i < done) 1f else 0f
                drawRoundRect(DesktopSurfaceTokens.HairlineDivider, start, Size(width, size.height), radius)
                if (fraction > 0f) drawRoundRect(palette.primary, start, Size(width * fraction, size.height), radius)
            }
        }
        val due = data.upcomingTasks.size
        val caption = when {
            done == total -> "所有任务均已完成"
            data.incompleteTaskCount == 1 -> {
                val deadline = RecordTimeFormatter.formatDeadline(data.execution.plans.single().task.deadline,
                    false, data.execution.nowMillis)
                "剩余 1 项   ·   " + (deadline?.label ?: "无截止时间")
            }
            due > 0 -> "${data.incompleteTaskCount} 项未完成，$due 项将在七天内截止"
            else -> "${data.incompleteTaskCount} 项未完成，七天内无截止任务"
        }
        Text(caption, color = palette.muted, fontSize = 13.sp, lineHeight = 18.sp)
    }
}
