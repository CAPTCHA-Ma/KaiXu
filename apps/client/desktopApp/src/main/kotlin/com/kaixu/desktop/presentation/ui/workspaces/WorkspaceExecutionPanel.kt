package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordMenuIconKind
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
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

/**
 * 左栏任务面板顶部的进度与工时入口区块：
 * 移除嵌套阴影面板，采用轻量底色分区 + 4 张白瓷追光指标卡片，点击后直接打开全画布统计界面。
 */
@Composable
internal fun WorkspaceExecutionPanel(
    data: WorkspaceOverview,
    shared: Boolean,
    editable: Boolean,
    onOpenPage: (ExecutionPage) -> Unit,
) {
    val stats = data.execution
    val suggestion = data.nextStep(editable)

    DesktopSubSurface(
        modifier = Modifier.fillMaxWidth().testTag("execution-panel"),
        backgroundColor = DesktopSurfaceTokens.SubCardBg.copy(alpha = .72f),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 680.dp) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        TaskCompletion(data, shared, Modifier.weight(.92f))
                        NextStep(suggestion, Modifier.weight(1.28f)) { onOpenPage(suggestion.page) }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        TaskCompletion(data, shared, Modifier.fillMaxWidth())
                        NextStep(suggestion, Modifier.fillMaxWidth()) { onOpenPage(suggestion.page) }
                    }
                }
            }

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = when {
                    maxWidth >= 780.dp -> 4
                    maxWidth >= 380.dp -> 2
                    else -> 1
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (pages in ExecutionPage.entries.chunked(columns)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            pages.forEach { target ->
                                ExecutionShortcut(target, stats.valueFor(target)) { onOpenPage(target) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ExecutionShortcut(
    target: ExecutionPage,
    value: String,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val accent = when (target) {
        ExecutionPage.WORKLOAD -> palette.primary
        ExecutionPage.WEEK -> palette.fixedAccent
        ExecutionPage.SESSIONS -> palette.sessionAccent
        ExecutionPage.FOCUS -> palette.sharedAccent
    }
    WorkspacePorcelainCard(
        accent = accent,
        onClick = onClick,
        cornerRadius = 11.dp,
        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 9.dp),
        modifier = Modifier
            .weight(1f)
            .testTag("execution-open-$target"),
    ) {
        WorkspaceTintedIconBadge(accent = accent, size = 26.dp, cornerRadius = 7.dp) {
            RecordVectorIcon(target.icon, accent, Modifier.size(13.5.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                text = if (target == ExecutionPage.SESSIONS) "完成时段" else target.label,
                style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                color = palette.muted,
                maxLines = 1,
            )
            Text(
                text = value,
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        WorkspaceVectorIcon(
            kind = WorkspaceIconKind.ARROW_UP_RIGHT,
            color = palette.subtle,
            modifier = Modifier.size(11.dp),
        )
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

private fun WorkspaceOverview.nextStep(editable: Boolean): Suggestion {
    val stats = execution
    val review = stats.review
    val next = stats.upcoming.firstOrNull()
    val gap = stats.gaps.firstOrNull()
    val overdue = stats.gaps.count { it.pastDeadline(stats.nowMillis) }
    fun agenda(item: WorkSession): Suggestion {
        val active = item.startsAt <= stats.nowMillis
        val date = RecordTimeFormatter.formatDateTimeCompact(item.startsAt)
        val title = if (active) "当前时段 · 至 ${RecordTimeFormatter.formatDateTimeCompact(item.endsAt)}" else "下一段 · $date"
        return Suggestion(
            if (stats.weekSessionCount > 0) ExecutionPage.WEEK else ExecutionPage.SESSIONS,
            title,
            sessionTaskTitles[item.taskId].orEmpty(),
            "查看安排",
        )
    }
    return when {
        review.isNotEmpty() -> {
            val single = review.singleOrNull()
            val reasons = review.groupingBy { stats.reason(it) }.eachCount()
            val context = if (single == null) {
                reasons.entries.joinToString(" · ") { (reason, n) -> "$n 段$reason" }
            } else {
                sessionTaskTitles[single.taskId].orEmpty()
            }
            val title = if (single == null) "${review.size} 个时段待跟进" else stats.reason(single)
            Suggestion(ExecutionPage.SESSIONS, title, context, if (editable) "去处理" else "查看时段")
        }
        next != null && next.startsAt <= stats.nowMillis -> agenda(next)
        gap != null && overdue > 0 -> Suggestion(
            ExecutionPage.WORKLOAD,
            "$overdue 项任务已逾期",
            "${gap.task.title} · 差 ${workTime(gap.gapMinutes)}",
            "查看工时",
        )
        gap != null -> Suggestion(
            ExecutionPage.WORKLOAD,
            "${stats.gaps.size} 项任务待补齐",
            "${gap.task.title} · 差 ${workTime(gap.gapMinutes)}",
            if (editable) "去补齐" else "查看工时",
        )
        next != null -> agenda(next)
        stats.unestimated.isNotEmpty() -> Suggestion(
            ExecutionPage.WORKLOAD,
            "${stats.unestimated.size} 项任务未估时",
            stats.unestimated.first().task.title,
            "查看任务",
        )
        incompleteTaskCount == 0 -> Suggestion(
            ExecutionPage.SESSIONS,
            "全部任务已完成",
            "已完成 ${stats.completed.size} 段",
            "回顾时段",
        )
        else -> Suggestion(
            ExecutionPage.WORKLOAD,
            "预估工时已覆盖",
            "余 $incompleteTaskCount 项未完成",
            "查看工时",
        )
    }
}

@Composable
private fun NextStep(step: Suggestion, modifier: Modifier, onClick: () -> Unit) {
    val palette = currentKaiXuPalette
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(palette.primarySoft.copy(alpha = .78f))
            .border(1.dp, palette.primaryBorder.copy(alpha = .65f), shape)
            .padding(horizontal = 14.dp, vertical = 11.dp)
            .testTag("execution-suggestion"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = step.title,
                style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (step.context.isNotBlank()) {
                Text(
                    text = step.context,
                    style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                    color = palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        DesktopPillButton(
            text = step.action,
            onClick = onClick,
            modifier = Modifier.testTag("execution-details"),
            tone = DesktopPillTone.PRIMARY,
            padding = PaddingValues(horizontal = 13.dp, vertical = 6.5.dp),
        )
    }
}

@Composable
private fun TaskCompletion(data: WorkspaceOverview, shared: Boolean, modifier: Modifier) {
    val palette = currentKaiXuPalette
    val done = data.completedTaskCount
    val total = data.allTaskCount
    Column(
        modifier = modifier.testTag("execution-tasks").padding(horizontal = 2.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (shared) "项目任务进度" else "任务进度",
                modifier = Modifier.weight(1f),
                style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
                color = palette.ink,
            )
            Text(
                text = "$done / $total",
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                color = palette.primaryDeep,
            )
        }
        Canvas(
            Modifier.fillMaxWidth().height(6.5.dp).semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(done.toFloat() / total, 0f..1f)
            },
        ) {
            val slots = if (size.width / total >= 14.dp.toPx()) total else 1
            val gap = 3.5.dp.toPx()
            val width = (size.width - gap * (slots - 1)) / slots
            val radius = CornerRadius(size.height / 2)
            repeat(slots) { i ->
                val start = Offset(i * (width + gap), 0f)
                val fraction = if (slots == 1) done.toFloat() / total else if (i < done) 1f else 0f
                drawRoundRect(DesktopSurfaceTokens.NeutralBorder, start, Size(width, size.height), radius)
                if (fraction > 0f) drawRoundRect(palette.primary, start, Size(width * fraction, size.height), radius)
            }
        }
        val due = data.upcomingTasks.size
        val caption = when {
            done == total -> "全部完成"
            data.incompleteTaskCount == 1 -> {
                val deadline = RecordTimeFormatter.formatDeadline(
                    data.execution.plans.single().task.deadline,
                    false,
                    data.execution.nowMillis,
                )
                "余 1 项" + (deadline?.label?.let { " · $it" } ?: "")
            }
            due > 0 -> "${data.incompleteTaskCount} 项未完成 · 七天内截止 $due 项"
            else -> "${data.incompleteTaskCount} 项未完成"
        }
        Text(
            text = caption,
            style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
            color = palette.muted,
        )
    }
}
