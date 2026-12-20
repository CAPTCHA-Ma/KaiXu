package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPanelSurface
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.DesktopChromeColors
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordMenuIconKind
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.desktop.presentation.ui.scheduling.CalendarChevronGlyph
import com.kaixu.desktop.presentation.ui.scheduling.SessionOperation
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.usecase.workspaces.ExecutionDay
import com.kaixu.domain.usecase.workspaces.WorkspaceOverview
import kotlin.math.roundToInt

/**
 * 工作区「安排与记录」三合一全画布界面：
 * 将原分散的「未来七天」「完成时段」「实际专注」收束在同一界面中同屏展示：
 * - 顶部：返回工作区 + 工作区名称 + 三项核心汇总徽章
 * - 左栏：待跟进时段提醒（如有） + 未来七天安排（7日切换 + 当日时段轴）
 * - 右栏：实际专注统计（圆环占比 + 可展开任务明细） + 已完成/已取消时段记录
 */
@Composable
internal fun ExecutionDetails(
    workspaceName: String,
    overview: WorkspaceOverview,
    page: ExecutionPage,
    editable: Boolean,
    onPage: (ExecutionPage) -> Unit,
    onPlan: (String) -> Unit,
    onManage: (SessionRequest) -> Unit,
    onOpen: (LocalRecordTarget) -> Unit,
    onClose: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val stats = overview.execution
    val actions = remember(editable, onManage, onOpen) { SessionActions(editable, onManage, onOpen) }
    val gap = DesktopSurfaceTokens.PanelGap

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0)
            .testTag("execution-dialog"),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        // 顶部统一导航与三项核心指标汇总面板
        DesktopPanelSurface(
            modifier = Modifier
                .fillMaxWidth()
                .workspaceStaggeredEntrance(key = "exec-header", slideDp = 4.dp),
            fillMaxSize = false,
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 14.dp),
            ) {
                val wide = maxWidth >= 780.dp
                if (wide) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            WorkspaceBackPill(
                                label = "← 返回工作区",
                                onClick = onClose,
                                modifier = Modifier.testTag("execution-close"),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = "$workspaceName · 安排与记录",
                                    style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.15).sp),
                                    color = palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "同屏查看未来七天安排、实际专注与已完成内容",
                                    style = TextStyle(fontSize = 11.5.sp),
                                    color = palette.muted,
                                    maxLines = 1,
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            HeaderMetricChip("未来七天", stats.valueFor(ExecutionPage.WEEK), palette.fixedAccent)
                            HeaderMetricChip("完成时段", stats.valueFor(ExecutionPage.SESSIONS), palette.sessionAccent)
                            HeaderMetricChip("实际专注", stats.valueFor(ExecutionPage.FOCUS), palette.sharedAccent)
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            WorkspaceBackPill(
                                label = "← 返回工作区",
                                onClick = onClose,
                                modifier = Modifier.testTag("execution-close"),
                            )
                            Text(
                                text = "$workspaceName · 安排与记录",
                                style = TextStyle(fontSize = 15.5.sp, fontWeight = FontWeight.Bold),
                                color = palette.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HeaderMetricChip("未来七天", stats.valueFor(ExecutionPage.WEEK), palette.fixedAccent)
                            HeaderMetricChip("完成时段", stats.valueFor(ExecutionPage.SESSIONS), palette.sessionAccent)
                            HeaderMetricChip("实际专注", stats.valueFor(ExecutionPage.FOCUS), palette.sharedAccent)
                        }
                    }
                }
            }
        }

        // 下方响应式双栏同屏内容区
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val dualColumn = maxWidth >= 860.dp
            if (dualColumn) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1.08f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        if (stats.review.isNotEmpty()) {
                            ReviewSessionsCard(overview, actions)
                        }
                        UpcomingSevenDaysCard(overview, actions)
                    }
                    Column(
                        modifier = Modifier
                            .weight(.92f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        FocusSummaryCard(overview, actions)
                        CompletedRecordsCard(overview, actions)
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    if (stats.review.isNotEmpty()) {
                        ReviewSessionsCard(overview, actions)
                    }
                    UpcomingSevenDaysCard(overview, actions)
                    FocusSummaryCard(overview, actions)
                    CompletedRecordsCard(overview, actions)
                }
            }
        }
    }
}

@Composable
private fun HeaderMetricChip(label: String, value: String, accent: Color) {
    val palette = currentKaiXuPalette
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(accent.copy(alpha = .08f))
            .border(1.dp, accent.copy(alpha = .22f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).background(accent, CircleShape))
        Text(label, fontSize = 11.sp, color = palette.muted, fontWeight = FontWeight.Medium)
        Text(
            value,
            style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            color = palette.ink,
        )
    }
}

@Composable
private fun SectionCardHeader(
    title: String,
    subtitle: String,
    icon: RecordMenuIconKind,
    accent: Color,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = currentKaiXuPalette
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        WorkspaceTintedIconBadge(accent = accent, size = 30.dp, cornerRadius = 8.5.dp) {
            RecordVectorIcon(icon, accent, Modifier.size(15.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = palette.ink)
            Text(subtitle, fontSize = 11.5.sp, color = palette.muted)
        }
        trailing?.invoke()
    }
}

@Composable
private fun ReviewSessionsCard(overview: WorkspaceOverview, actions: SessionActions) {
    val palette = currentKaiXuPalette
    val stats = overview.execution
    DesktopPanelSurface(
        modifier = Modifier
            .fillMaxWidth()
            .workspaceStaggeredEntrance(key = "exec-review", delayMillis = 16, slideDp = 5.dp),
        borderColor = palette.liveAccent.copy(alpha = .32f),
        fillMaxSize = false,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SectionCardHeader(
                title = "待跟进时段",
                subtitle = "共 ${stats.review.size} 段已结束待确认或需调整时间",
                icon = RecordMenuIconKind.ALERT_FLAG,
                accent = palette.liveAccent,
            )
            DesktopHairlineDivider()
            stats.review.forEach { item ->
                val elapsed = item.endsAt <= stats.nowMillis
                val accent = if (elapsed) palette.primary else palette.liveAccent
                WorkspacePorcelainCard(
                    accent = accent,
                    cornerRadius = 11.dp,
                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("execution-session-${item.id}")
                            .desktopInteractive(remember { MutableInteractionSource() }, pressScale = .992f) {
                                actions.details(item)
                            },
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(stats.reason(item), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = accent)
                        Text(
                            overview.titleOf(item),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            listOfNotNull(item.planTime(), item.note?.takeIf { it.isNotBlank() }).joinToString(" · "),
                            style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                            color = palette.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (actions.editable && (elapsed || item.taskId in stats.byTaskId)) {
                        val operation = if (elapsed) SessionOperation.COMPLETE else SessionOperation.EDIT
                        DesktopPillButton(
                            text = if (elapsed) "确认完成" else "调整时间",
                            onClick = { actions.request(item, operation) },
                            modifier = Modifier.testTag("execution-resolve-${item.id}"),
                            tone = DesktopPillTone.SOFT,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                    ManageSessionPill(item, actions)
                }
            }
        }
    }
}

@Composable
private fun UpcomingSevenDaysCard(overview: WorkspaceOverview, actions: SessionActions) {
    val palette = currentKaiXuPalette
    val stats = overview.execution
    val days = stats.days
    var date by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedDay = days.firstOrNull { it.date == date } ?: days.firstOrNull { it.sessions.isNotEmpty() } ?: days.first()

    DesktopPanelSurface(
        modifier = Modifier
            .fillMaxWidth()
            .workspaceStaggeredEntrance(key = "exec-week", delayMillis = 28, slideDp = 6.dp),
        fillMaxSize = false,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp).animateContentSize(spring(dampingRatio = .86f, stiffness = 360f)),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCardHeader(
                title = "未来七天安排",
                subtitle = if (stats.weekSessionCount == 0) "未来七天暂无已排时段" else "共 ${stats.weekSessionCount} 段 · ${duration(stats.weekMillis)}",
                icon = RecordMenuIconKind.CALENDAR_LOCATE,
                accent = palette.fixedAccent,
            )

            // 横向七日选择条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                days.forEachIndexed { index, day ->
                    val active = day == selectedDay
                    val dayLabel = when (index) {
                        0 -> "今天"
                        1 -> "明天"
                        else -> RecordTimeFormatter.weekdayLabel(day.date)
                    }
                    val interaction = remember { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    val bg by animateColorAsState(
                        targetValue = when {
                            active -> palette.primary
                            hovered -> palette.primarySoft.copy(alpha = .75f)
                            else -> DesktopSurfaceTokens.SubCardBg
                        },
                        animationSpec = DesktopSurfaceTokens.colorTween(140),
                        label = "exec-day-bg-$index",
                    )
                    val border by animateColorAsState(
                        targetValue = when {
                            active -> palette.primary
                            day.sessions.isNotEmpty() -> palette.primaryBorder.copy(alpha = .65f)
                            else -> DesktopSurfaceTokens.SubCardBorder
                        },
                        animationSpec = DesktopSurfaceTokens.colorTween(140),
                        label = "exec-day-bd-$index",
                    )
                    Column(
                        modifier = Modifier
                            .width(72.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(bg)
                            .border(1.dp, border, RoundedCornerShape(10.dp))
                            .desktopInteractive(interaction, role = Role.Tab, pressScale = .96f) { date = day.date }
                            .padding(vertical = 8.dp, horizontal = 6.dp)
                            .semantics { selected = active }
                            .testTag("execution-day-${day.date}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            dayLabel,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (active) Color.White else palette.ink,
                        )
                        Text(
                            day.date.takeLast(5).replace('-', '/'),
                            style = TextStyle(fontSize = 10.5.sp, fontFeatureSettings = "tnum"),
                            color = if (active) Color.White.copy(alpha = .85f) else palette.muted,
                        )
                        Text(
                            if (day.busyMillis == 0L) "空闲" else duration(day.busyMillis).replace(" ", ""),
                            style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                            color = when {
                                active -> Color.White
                                day.busyMillis > 0L -> palette.primary
                                else -> palette.subtle
                            },
                            maxLines = 1,
                        )
                    }
                }
            }

            DesktopHairlineDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    RecordTimeFormatter.formatDateWithWeekday(selectedDay.date, days.first().date),
                    modifier = Modifier.weight(1f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.ink,
                )
                if (selectedDay.sessions.isNotEmpty()) {
                    Text(
                        "${selectedDay.sessions.size} 段",
                        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                        color = palette.muted,
                    )
                }
            }

            if (selectedDay.sessions.isEmpty()) {
                DesktopSubSurface(Modifier.fillMaxWidth()) {
                    Text(
                        text = "当天无待执行时段",
                        modifier = Modifier.fillMaxWidth().padding(vertical = 26.dp).testTag("execution-empty"),
                        textAlign = TextAlign.Center,
                        fontSize = 12.5.sp,
                        color = palette.muted,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    selectedDay.sessions.forEach { item ->
                        key(item.id) {
                            ConsolidatedAgendaRow(item, selectedDay, overview, actions)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConsolidatedAgendaRow(
    item: WorkSession,
    day: ExecutionDay,
    overview: WorkspaceOverview,
    actions: SessionActions,
) {
    val palette = currentKaiXuPalette
    val slot = day.portionOf(item)
    val from = RecordTimeFormatter.formatClock(slot.startsAt)
    val until = if (RecordZone.localDateOf(slot.endsAt) == day.date) RecordTimeFormatter.formatClock(slot.endsAt) else "24:00"
    val stats = overview.execution
    val alert = stats.needsReview(item)
    val color = if (alert) palette.liveAccent else palette.sessionAccent
    val cropped = item.startsAt != slot.startsAt || item.endsAt != slot.endsAt
    val note = listOfNotNull(
        if (cropped) "完整时段 ${duration(item.endsAt - item.startsAt)}" else null,
        item.note?.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    WorkspacePorcelainCard(
        accent = color,
        cornerRadius = 11.dp,
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .testTag("execution-session-${item.id}")
                .desktopInteractive(remember { MutableInteractionSource() }, pressScale = .992f) {
                    actions.details(item)
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$from – $until",
                modifier = Modifier.width(98.dp),
                color = palette.ink,
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            )
            Box(Modifier.size(7.dp).background(color, CircleShape))
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = overview.titleOf(item),
                    color = palette.ink,
                    style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (note.isNotEmpty()) {
                    Text(
                        text = note,
                        color = palette.muted,
                        style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = duration(slot.endsAt - slot.startsAt),
                    color = palette.muted,
                    style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                )
                if (alert || item.startsAt <= stats.nowMillis) {
                    Text(
                        text = stats.reason(item),
                        color = color,
                        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
        ManageSessionPill(item, actions)
    }
}

private data class ConsolidatedTaskFocus(val id: String, val sessions: List<WorkSession>, val millis: Long)

@Composable
private fun FocusSummaryCard(overview: WorkspaceOverview, actions: SessionActions) {
    val palette = currentKaiXuPalette
    val focus = overview.execution.focusMillisBySession
    val total = overview.execution.focusMillis
    val tasks = remember(overview.workSessions, focus) {
        overview.workSessions
            .asReversed()
            .filter { it.id in focus }
            .groupBy { requireNotNull(it.taskId) }
            .map { (id, items) -> ConsolidatedTaskFocus(id, items, items.sumOf { focus.getValue(it.id) }) }
            .sortedByDescending { it.millis }
    }
    var selectedTaskId by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = listOf(palette.primary, palette.sessionAccent, palette.sharedAccent, Color(0xFF8975D6))
    val other = palette.subtle

    DesktopPanelSurface(
        modifier = Modifier
            .fillMaxWidth()
            .workspaceStaggeredEntrance(key = "exec-focus", delayMillis = 36, slideDp = 6.dp),
        fillMaxSize = false,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp).animateContentSize(spring(dampingRatio = .86f, stiffness = 360f)),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCardHeader(
                title = "实际专注",
                subtitle = if (total == 0L) "暂无专注计时记录" else "${tasks.size} 项任务 · ${focus.size} 段记录",
                icon = RecordMenuIconKind.PLAY,
                accent = palette.sharedAccent,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                        val stroke = 10.dp.toPx()
                        if (total == 0L) drawCircle(DesktopSurfaceTokens.NeutralBorder, style = Stroke(stroke))
                        var start = -90f
                        for (index in 0..minOf(colors.size, tasks.lastIndex)) {
                            val sweep = if (index == colors.size) 270f - start else 360f * tasks[index].millis / total
                            val gap = if (tasks.size < 2) 0f else minOf(sweep * .12f, 2.5f)
                            drawArc(
                                color = colors.getOrElse(index) { other },
                                startAngle = start + gap / 2,
                                sweepAngle = sweep - gap,
                                useCenter = false,
                                style = Stroke(stroke, cap = StrokeCap.Butt),
                            )
                            start += sweep
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (total == 0L) "0 分钟" else duration(total).replace(" ", ""),
                            modifier = Modifier.testTag("execution-headline"),
                            style = TextStyle(
                                fontSize = if (duration(total).length < 10) 13.5.sp else 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum",
                            ),
                            color = palette.ink,
                        )
                        Text("累计专注", fontSize = 10.sp, color = palette.muted)
                    }
                }

                if (tasks.isEmpty()) {
                    Text("开始工作时段专注计时后，这里会汇总各任务的投入占比。", fontSize = 12.5.sp, color = palette.muted, modifier = Modifier.weight(1f))
                } else {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        tasks.take(4).forEachIndexed { idx, task ->
                            val color = colors.getOrElse(idx) { other }
                            val share = ((100.0 * task.millis / total).roundToInt()).coerceAtLeast(1)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Box(Modifier.size(8.dp).background(color, CircleShape))
                                Text(
                                    overview.sessionTaskTitles[task.id].orEmpty(),
                                    fontSize = 12.sp,
                                    color = palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    "$share%",
                                    style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                                    color = palette.muted,
                                )
                            }
                        }
                    }
                }
            }

            if (tasks.isNotEmpty()) {
                DesktopHairlineDivider()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    tasks.forEachIndexed { idx, task ->
                        val open = selectedTaskId == task.id
                        val color = colors.getOrElse(idx) { other }
                        val chevronDeg by animateFloatAsState(
                            targetValue = if (open) 90f else 0f,
                            animationSpec = spring(dampingRatio = .72f, stiffness = 500f),
                            label = "focus-chevron-${task.id}",
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            WorkspacePorcelainCard(
                                accent = color,
                                onClick = { selectedTaskId = if (open) null else task.id },
                                cornerRadius = 10.dp,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("execution-focus-${task.id}")
                                    .semantics { stateDescription = if (open) "已展开" else "已收起" },
                            ) {
                                Box(Modifier.size(8.dp).background(color, CircleShape))
                                Text(
                                    text = overview.sessionTaskTitles[task.id].orEmpty(),
                                    modifier = Modifier.weight(1f),
                                    color = palette.ink,
                                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = duration(task.millis),
                                    color = palette.ink,
                                    style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                                )
                                CalendarChevronGlyph(true, palette.muted, Modifier.size(12.dp).rotate(chevronDeg))
                            }
                            AnimatedVisibility(
                                visible = open,
                                enter = fadeIn() + expandVertically(),
                                exit = fadeOut() + shrinkVertically(),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(start = 18.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    task.sessions.forEach { item ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(9.dp))
                                                .background(DesktopSurfaceTokens.SubCardBg)
                                                .desktopInteractive(remember { MutableInteractionSource() }, pressScale = .992f) {
                                                    actions.details(item)
                                                }
                                                .padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                "计划 ${item.planTime()}",
                                                modifier = Modifier.weight(1f),
                                                style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                                                color = palette.muted,
                                            )
                                            Text(
                                                "专注 ${duration(focus.getValue(item.id))}",
                                                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                                                color = palette.ink,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompletedRecordsCard(overview: WorkspaceOverview, actions: SessionActions) {
    val palette = currentKaiXuPalette
    val stats = overview.execution
    var showCancelled by rememberSaveable { mutableStateOf(false) }
    val items = if (showCancelled) stats.cancelled else stats.completed

    DesktopPanelSurface(
        modifier = Modifier
            .fillMaxWidth()
            .workspaceStaggeredEntrance(key = "exec-completed", delayMillis = 48, slideDp = 6.dp),
        fillMaxSize = false,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp).animateContentSize(spring(dampingRatio = .86f, stiffness = 360f)),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCardHeader(
                title = "已完成内容",
                subtitle = "已完成 ${stats.completed.size} 段 · 全部 ${stats.sessionCount} 段",
                icon = RecordMenuIconKind.STOP_CHECK,
                accent = palette.sessionAccent,
                trailing = {
                    if (stats.cancelled.isNotEmpty() || showCancelled) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(DesktopSurfaceTokens.PillTrackBg)
                                .padding(2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            listOf(false to "已完成", true to "已取消 ${stats.cancelled.size}").forEach { (cancelledTab, text) ->
                                val active = showCancelled == cancelledTab
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(if (active) Color.White else Color.Transparent)
                                        .desktopInteractive(remember { MutableInteractionSource() }, role = Role.Tab, pressScale = .97f) {
                                            showCancelled = cancelledTab
                                        }
                                        .padding(horizontal = 9.dp, vertical = 4.dp)
                                        .semantics { selected = active }
                                        .testTag(if (cancelledTab) "execution-sessions-CANCELLED" else "execution-sessions-DONE"),
                                ) {
                                    Text(
                                        text,
                                        fontSize = 11.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (active) palette.primary else palette.muted,
                                    )
                                }
                            }
                        }
                    }
                },
            )

            DesktopHairlineDivider()

            if (items.isEmpty()) {
                DesktopSubSurface(Modifier.fillMaxWidth()) {
                    Text(
                        text = if (showCancelled) "暂无已取消时段" else "暂无已完成时段记录",
                        modifier = Modifier.fillMaxWidth().padding(vertical = 22.dp),
                        textAlign = TextAlign.Center,
                        fontSize = 12.5.sp,
                        color = palette.muted,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    items.forEach { item ->
                        val color = if (showCancelled) palette.muted else palette.sessionAccent
                        val icon = if (showCancelled) RecordMenuIconKind.CLOSE_CIRCLE else RecordMenuIconKind.CHECK
                        WorkspacePorcelainCard(
                            accent = color,
                            cornerRadius = 10.dp,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("execution-session-${item.id}")
                                    .desktopInteractive(remember { MutableInteractionSource() }, pressScale = .992f) {
                                        actions.details(item)
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                WorkspaceTintedIconBadge(accent = color, size = 26.dp, cornerRadius = 7.dp) {
                                    RecordVectorIcon(icon, color, Modifier.size(13.dp))
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp), modifier = Modifier.weight(1f)) {
                                    Text(
                                        overview.titleOf(item),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        listOfNotNull(item.planTime(), item.note?.takeIf { it.isNotBlank() }).joinToString(" · "),
                                        style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                                        color = palette.muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    duration(item.endsAt - item.startsAt),
                                    style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                                    color = palette.muted,
                                )
                            }
                            ManageSessionPill(item, actions)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DetailPanes(
    side: @Composable ColumnScope.() -> Unit,
    main: @Composable ColumnScope.() -> Unit,
) {
    val gap = DesktopSurfaceTokens.PanelGap
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val railWidth = if (maxWidth >= 780.dp) 236.dp else 204.dp
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            DesktopPanelSurface(
                modifier = Modifier
                    .width(railWidth)
                    .fillMaxHeight()
                    .workspaceStaggeredEntrance(key = "exec-side", delayMillis = 20, slideDp = 6.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    content = side,
                )
            }

            DesktopPanelSurface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .workspaceStaggeredEntrance(key = "exec-main", delayMillis = 36, slideDp = 7.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 22.dp, vertical = 18.dp),
                    content = main,
                )
            }
        }
    }
}

@Composable
internal fun DetailTotal(label: String, value: String) {
    val palette = currentKaiXuPalette
    Column(Modifier.padding(start = 10.dp, top = 2.dp, bottom = 14.dp)) {
        Text(label, style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = palette.muted)
        Text(
            text = value,
            modifier = Modifier.testTag("execution-headline").padding(top = 4.dp),
            color = palette.ink,
            style = TextStyle(fontWeight = FontWeight.Bold, fontSize = if (value.length > 11) 20.sp else 23.sp, fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
internal fun SideChoice(
    label: String,
    detail: String,
    active: Boolean,
    tag: String,
    compact: Boolean = false,
    onSelect: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        when {
            active -> palette.primarySoft
            hover -> DesktopSurfaceTokens.SubCardBg
            else -> Color.Transparent
        },
        DesktopSurfaceTokens.colorTween(130),
        label = "side-choice-$tag",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compact) 38.dp else 42.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .then(if (active) Modifier.border(1.dp, palette.primaryBorder, RoundedCornerShape(10.dp)) else Modifier)
            .testTag(tag)
            .semantics { selected = active }
            .desktopInteractive(interaction, role = Role.Tab, pressScale = .98f, onClick = onSelect)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            color = if (active) palette.primary else palette.ink,
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
        Text(
            detail,
            color = if (active) palette.primary else palette.muted,
            style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"),
            maxLines = 1,
        )
    }
}

@Composable
internal fun <T> DetailList(
    values: List<T>,
    id: (T) -> String,
    empty: String,
    row: @Composable (T) -> Unit,
) {
    val palette = currentKaiXuPalette
    if (values.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(vertical = 32.dp).testTag("execution-empty"), contentAlignment = Alignment.Center) {
            Text(empty, color = palette.muted, fontSize = 13.sp)
        }
        return
    }
    LazyColumn(
        state = rememberLazyListState(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(values, key = { _, item -> id(item) }) { _, item ->
            row(item)
        }
    }
}
