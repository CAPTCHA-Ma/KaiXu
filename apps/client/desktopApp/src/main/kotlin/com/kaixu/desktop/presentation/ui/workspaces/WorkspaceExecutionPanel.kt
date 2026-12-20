package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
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
import com.kaixu.desktop.presentation.components.desktopInteractive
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
 * 左栏任务面板顶部的进度与概览区块：
 * - 顶部左侧保留任务进度条，右侧精简为单行状态提示（「X 项任务待安排」，去除冗余小字）与主操作按钮；
 * - 底部移除重复的「待排工时」卡片，将「未来七天」「完成时段」「实际专注」收束为统一的瓷感概览条，
 *   点击进入同屏展示未来安排与已完成/专注记录的三合一记录视图。
 */
@Composable
internal fun WorkspaceExecutionPanel(
    data: WorkspaceOverview,
    shared: Boolean,
    editable: Boolean,
    onOpenPage: (ExecutionPage) -> Unit,
    onPlanPendingTasks: (() -> Unit)? = null,
) {
    val stats = data.execution
    val suggestion = data.nextStep(editable)
    val palette = currentKaiXuPalette

    DesktopSubSurface(
        modifier = Modifier.fillMaxWidth().testTag("execution-panel"),
        backgroundColor = DesktopSurfaceTokens.SubCardBg.copy(alpha = .72f),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 660.dp) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        TaskCompletion(data, shared, Modifier.weight(.96f))
                        NextStep(suggestion, Modifier.weight(1.18f)) {
                            if (suggestion.jumpToSchedule && editable && onPlanPendingTasks != null) {
                                onPlanPendingTasks()
                            } else {
                                onOpenPage(suggestion.page)
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                        TaskCompletion(data, shared, Modifier.fillMaxWidth())
                        NextStep(suggestion, Modifier.fillMaxWidth()) {
                            if (suggestion.jumpToSchedule && editable && onPlanPendingTasks != null) {
                                onPlanPendingTasks()
                            } else {
                                onOpenPage(suggestion.page)
                            }
                        }
                    }
                }
            }

            // 收束后的三合一瓷感概览条：未来七天 · 完成时段 · 实际专注
            val summaryInteraction = remember { MutableInteractionSource() }
            val summaryHovered by summaryInteraction.collectIsHoveredAsState()
            val summaryBorder by animateColorAsState(
                targetValue = if (summaryHovered) palette.primaryBorder else DesktopSurfaceTokens.SubCardBorder,
                animationSpec = DesktopSurfaceTokens.colorTween(150),
                label = "exec-summary-border",
            )
            val summaryShape = RoundedCornerShape(11.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(summaryShape)
                    .background(Color.White)
                    .border(1.dp, summaryBorder, summaryShape)
                    .desktopInteractive(
                        interactionSource = summaryInteraction,
                        role = Role.Button,
                        pressScale = .99f,
                        onClick = { onOpenPage(ExecutionPage.WEEK) },
                    )
                    .padding(horizontal = 6.dp, vertical = 7.dp)
                    .testTag("execution-summary-strip"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ConsolidatedMetricSegment(
                    target = ExecutionPage.WEEK,
                    label = "未来七天",
                    value = stats.valueFor(ExecutionPage.WEEK),
                    accent = palette.fixedAccent,
                    onClick = { onOpenPage(ExecutionPage.WEEK) },
                )
                Box(
                    Modifier
                        .width(1.dp)
                        .height(26.dp)
                        .background(DesktopSurfaceTokens.HairlineDivider),
                )
                ConsolidatedMetricSegment(
                    target = ExecutionPage.SESSIONS,
                    label = "完成时段",
                    value = stats.valueFor(ExecutionPage.SESSIONS),
                    accent = palette.sessionAccent,
                    onClick = { onOpenPage(ExecutionPage.SESSIONS) },
                )
                Box(
                    Modifier
                        .width(1.dp)
                        .height(26.dp)
                        .background(DesktopSurfaceTokens.HairlineDivider),
                )
                ConsolidatedMetricSegment(
                    target = ExecutionPage.FOCUS,
                    label = "实际专注",
                    value = stats.valueFor(ExecutionPage.FOCUS),
                    accent = palette.sharedAccent,
                    onClick = { onOpenPage(ExecutionPage.FOCUS) },
                )
                Row(
                    modifier = Modifier
                        .padding(start = 4.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "安排与记录",
                        style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                        color = if (summaryHovered) palette.primary else palette.muted,
                        maxLines = 1,
                    )
                    WorkspaceVectorIcon(
                        kind = WorkspaceIconKind.ARROW_UP_RIGHT,
                        color = if (summaryHovered) palette.primary else palette.subtle,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.ConsolidatedMetricSegment(
    target: ExecutionPage,
    label: String,
    value: String,
    accent: Color,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val segBg by animateColorAsState(
        targetValue = if (hovered) accent.copy(alpha = .065f) else Color.Transparent,
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "exec-seg-bg-$target",
    )
    Row(
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(8.dp))
            .background(segBg)
            .desktopInteractive(
                interactionSource = interaction,
                role = Role.Button,
                pressScale = .975f,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp, vertical = 5.dp)
            .testTag("execution-open-$target"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WorkspaceTintedIconBadge(accent = accent, size = 26.dp, cornerRadius = 7.dp) {
            RecordVectorIcon(target.icon, accent, Modifier.size(13.5.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = label,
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

private data class Suggestion(
    val page: ExecutionPage,
    val title: String,
    val action: String,
    val jumpToSchedule: Boolean = false,
)

private fun WorkspaceOverview.nextStep(editable: Boolean): Suggestion {
    val stats = execution
    val review = stats.review
    val next = stats.upcoming.firstOrNull()
    val gap = stats.gaps.firstOrNull()
    val overdue = stats.gaps.count { it.pastDeadline(stats.nowMillis) }
    val pendingCount = (stats.gaps.map { it.task.id } + stats.unestimated.filter { it.work.coveredMinutes == 0L }.map { it.task.id }).toSet().size
    fun agenda(item: WorkSession): Suggestion {
        val active = item.startsAt <= stats.nowMillis
        val date = RecordTimeFormatter.formatDateTimeCompact(item.startsAt)
        val title = if (active) "当前时段 · 至 ${RecordTimeFormatter.formatDateTimeCompact(item.endsAt)}" else "下一段 · $date"
        return Suggestion(
            if (stats.weekSessionCount > 0) ExecutionPage.WEEK else ExecutionPage.SESSIONS,
            title,
            "查看安排",
        )
    }
    return when {
        review.isNotEmpty() -> {
            val single = review.singleOrNull()
            val title = if (single == null) "${review.size} 个时段待跟进" else stats.reason(single)
            Suggestion(ExecutionPage.SESSIONS, title, if (editable) "去处理" else "查看时段")
        }
        next != null && next.startsAt <= stats.nowMillis -> agenda(next)
        gap != null && overdue > 0 -> Suggestion(
            ExecutionPage.WEEK,
            "$overdue 项任务已逾期",
            if (editable) "去安排" else "查看安排",
            jumpToSchedule = editable,
        )
        gap != null -> Suggestion(
            ExecutionPage.WEEK,
            "${stats.gaps.size} 项任务待安排",
            if (editable) "去安排" else "查看安排",
            jumpToSchedule = editable,
        )
        next != null -> agenda(next)
        stats.unestimated.isNotEmpty() -> Suggestion(
            ExecutionPage.WEEK,
            "$pendingCount 项任务待安排",
            if (editable) "去安排" else "查看安排",
            jumpToSchedule = editable,
        )
        incompleteTaskCount == 0 -> Suggestion(
            ExecutionPage.SESSIONS,
            "全部任务已完成",
            "查看记录",
        )
        else -> Suggestion(
            ExecutionPage.WEEK,
            "任务均已安排",
            "查看安排",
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
            .padding(horizontal = 15.dp, vertical = 12.dp)
            .testTag("execution-suggestion"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = step.title,
            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            color = palette.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        DesktopPillButton(
            text = step.action,
            onClick = onClick,
            modifier = Modifier.testTag("execution-details"),
            tone = DesktopPillTone.PRIMARY,
            padding = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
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
