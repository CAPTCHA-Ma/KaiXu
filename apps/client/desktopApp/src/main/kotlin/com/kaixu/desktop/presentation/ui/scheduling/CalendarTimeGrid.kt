package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kaixu.core.platform.CalendarDate
import com.kaixu.domain.validation.scheduling.ShanghaiTime

/** 右侧留出与按周步进按钮一致的边距，保证日期列头、截止带与下方 24h 时间列严格对齐。 */
private val RightGutterWidth = 36.dp

/**
 * 日历视图画布：
 * - 顶部固定日期区（按日为同周 7 日快捷胶囊条，按周为 7 列星期与日期圆章头），左右两侧对称放置按周切换按钮；
 * - 可折叠任务截止胶囊带（不进入时间网格，仅在存在截止项时柔滑展开）；
 * - 24 小时平铺时间轴（含此刻线、悬停槽位、重叠分列、点击空白格新建预览）。
 */
@Composable
internal fun CalendarTimeGrid(
    snapshot: CalendarSnapshotUiModel,
    scopeMode: CalendarScopeMode,
    anchorDate: String,
    today: String,
    nowMillis: Long,
    selectedBlockKey: String?,
    selectedSlot: CalendarSlotSelection?,
    onStepWeek: (Int) -> Unit,
    onSelectDate: (String) -> Unit,
    onClickBlock: (CalendarBlockCardModel) -> Unit,
    onClickDeadline: (CalendarDeadlineChipModel) -> Unit,
    onClickSlot: (String, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasAnyDeadlines = remember(snapshot) { snapshot.columns.any { it.deadlines.isNotEmpty() } }
    val scrollState = rememberScrollState()
    val density = LocalDensity.current

    LaunchedEffect(Unit) {
        val initialPx = with(density) { (CalendarWorkspaceStyle.HourHeight * 7.5f).roundToPx() }
        scrollState.scrollTo(initialPx)
    }

    val nowMinuteOfDay = remember(nowMillis) {
        val clock = ShanghaiTime.format(nowMillis).substring(11)
        val h = clock.substring(0, 2).toIntOrNull() ?: 9
        val m = clock.substring(3, 5).toIntOrNull() ?: 0
        (h * 60 + m).coerceIn(0, 24 * 60 - 1)
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 按日与按周共用左右对称的按周步进按钮；按日模式直接用同周 7 日胶囊条选日。
        if (scopeMode == CalendarScopeMode.DAY) {
            DayQuickStrip(
                anchorDate = anchorDate,
                today = today,
                onStepWeek = onStepWeek,
                onSelectDate = onSelectDate,
            )
        } else {
            CalendarColumnsHeader(
                columns = snapshot.columns,
                today = today,
                onStepWeek = onStepWeek,
                onSelectDate = onSelectDate,
            )
        }

        // 截止胶囊带（有截止项时平滑展开）
        AnimatedVisibility(
            visible = hasAnyDeadlines,
            enter = fadeIn(tween(180)) + expandVertically(tween(200)),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(180)),
        ) {
            CalendarDeadlinesBand(
                columns = snapshot.columns,
                onClickDeadline = onClickDeadline,
            )
        }

        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(CalendarWorkspaceStyle.SubtleDivider),
        )

        // 24 小时可滚动时间轴主体
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val totalHeight = CalendarWorkspaceStyle.HourHeight * 24
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(end = RightGutterWidth),
            ) {
                TimeAxisColumn(
                    todayVisible = snapshot.columns.any { it.date == today },
                    nowMinuteOfDay = nowMinuteOfDay,
                    totalHeight = totalHeight,
                )

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(totalHeight),
                ) {
                    snapshot.columns.forEachIndexed { index, column ->
                        CalendarDayGridColumn(
                            column = column,
                            isToday = column.date == today,
                            nowMinuteOfDay = nowMinuteOfDay,
                            showLeftDivider = index > 0,
                            selectedBlockKey = selectedBlockKey,
                            selectedSlot = selectedSlot?.takeIf { it.date == column.date },
                            onClickBlock = onClickBlock,
                            onClickSlot = { startMinute -> onClickSlot(column.date, startMinute) },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                }
            }

            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(scrollState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 6.dp, horizontal = 4.dp),
                style = ScrollbarStyle(
                    minimalHeight = 32.dp,
                    thickness = 5.dp,
                    shape = RoundedCornerShape(999.dp),
                    hoverDurationMillis = 300,
                    unhoverColor = CalendarWorkspaceStyle.AxisText.copy(alpha = .28f),
                    hoverColor = CalendarWorkspaceStyle.Muted.copy(alpha = .48f),
                ),
            )
        }
    }
}

@Composable
private fun WeekStepCircleButton(
    forward: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.FixedEventTint else CalendarWorkspaceStyle.CardSurface,
        animationSpec = tween(130),
        label = "week-step-bg-$tag",
    )
    val border by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.FixedEventAccent.copy(alpha = .32f) else CalendarWorkspaceStyle.CardBorderTop,
        animationSpec = tween(130),
        label = "week-step-bd-$tag",
    )
    val fg by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.Muted,
        animationSpec = tween(130),
        label = "week-step-fg-$tag",
    )
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape)
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = if (forward) "下一周" else "上一周" }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        CalendarChevronGlyph(forward = forward, color = fg, modifier = Modifier.size(12.dp))
    }
}

@Composable
private fun DayQuickStrip(
    anchorDate: String,
    today: String,
    onStepWeek: (Int) -> Unit,
    onSelectDate: (String) -> Unit,
) {
    val monday = remember(anchorDate) { CalendarDate.weekStartMonday(anchorDate) }
    val weekDates = remember(monday) { (0L..6L).map { CalendarDate.plusDays(monday, it) } }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.width(CalendarWorkspaceStyle.TimeAxisWidth),
            contentAlignment = Alignment.Center,
        ) {
            WeekStepCircleButton(
                forward = false,
                tag = "schedule-prev-week",
                onClick = { onStepWeek(-1) },
            )
        }

        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (date in weekDates) {
                val selected = date == anchorDate
                val isToday = date == today
                val dayNum = date.substring(8, 10).toIntOrNull() ?: 1
                val bg by animateColorAsState(
                    targetValue = when {
                        selected -> CalendarWorkspaceStyle.FixedEventAccent
                        isToday -> CalendarWorkspaceStyle.FixedEventTint
                        else -> CalendarWorkspaceStyle.CardSurface
                    },
                    animationSpec = tween(150),
                    label = "day-strip-bg-$date",
                )
                val border by animateColorAsState(
                    targetValue = when {
                        selected -> CalendarWorkspaceStyle.FixedEventAccent
                        isToday -> CalendarWorkspaceStyle.FixedEventAccent.copy(alpha = .28f)
                        else -> CalendarWorkspaceStyle.CardBorderTop
                    },
                    animationSpec = tween(150),
                    label = "day-strip-bd-$date",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(30.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(bg)
                        .border(1.dp, border, RoundedCornerShape(999.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelectDate(date) },
                        )
                        .testTag("schedule-quick-day-$date"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = "${shortWeekdayLabel(date)} $dayNum",
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        fontWeight = if (selected || isToday) FontWeight.SemiBold else FontWeight.Medium,
                        color = when {
                            selected -> Color.White
                            isToday -> CalendarWorkspaceStyle.FixedEventAccent
                            else -> CalendarWorkspaceStyle.Muted
                        },
                        maxLines = 1,
                    )
                }
            }
        }

        Box(
            modifier = Modifier.width(RightGutterWidth),
            contentAlignment = Alignment.Center,
        ) {
            WeekStepCircleButton(
                forward = true,
                tag = "schedule-next-week",
                onClick = { onStepWeek(1) },
            )
        }
    }
}

@Composable
private fun CalendarColumnsHeader(
    columns: List<CalendarDayUiColumn>,
    today: String,
    onStepWeek: (Int) -> Unit,
    onSelectDate: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.width(CalendarWorkspaceStyle.TimeAxisWidth),
            contentAlignment = Alignment.Center,
        ) {
            WeekStepCircleButton(
                forward = false,
                tag = "schedule-prev-week",
                onClick = { onStepWeek(-1) },
            )
        }

        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (column in columns) {
                val isToday = column.date == today
                val dayNum = column.date.substring(8, 10).toIntOrNull() ?: 1
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onSelectDate(column.date) },
                        )
                        .padding(vertical = 4.dp)
                        .testTag("schedule-col-header-${column.date}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = shortWeekdayLabel(column.date),
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        color = if (isToday) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.Muted,
                        fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Medium,
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(if (isToday) CalendarWorkspaceStyle.FixedEventAccent else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = dayNum.toString(),
                            style = CalendarWorkspaceStyle.PillTextStyle,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.SemiBold,
                            color = if (isToday) Color.White else CalendarWorkspaceStyle.Text,
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier.width(RightGutterWidth),
            contentAlignment = Alignment.Center,
        ) {
            WeekStepCircleButton(
                forward = true,
                tag = "schedule-next-week",
                onClick = { onStepWeek(1) },
            )
        }
    }
}

@Composable
private fun CalendarDeadlinesBand(
    columns: List<CalendarDayUiColumn>,
    onClickDeadline: (CalendarDeadlineChipModel) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val maxVisiblePerCol = if (expanded) 8 else 2

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = RightGutterWidth, bottom = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(CalendarWorkspaceStyle.TimeAxisWidth)
                .padding(top = 4.dp, end = 8.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Text(
                text = "截止",
                style = CalendarWorkspaceStyle.SmallPillTextStyle,
                color = CalendarWorkspaceStyle.AxisText,
            )
        }
        for (column in columns) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 3.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val visible = column.deadlines.take(maxVisiblePerCol)
                for (deadline in visible) {
                    DeadlineChipPill(deadline, onClick = { onClickDeadline(deadline) })
                }
                val hiddenCount = column.deadlines.size - visible.size
                if (hiddenCount > 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(999.dp))
                            .background(CalendarWorkspaceStyle.PillTrackBg)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = { expanded = true },
                            )
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = "+$hiddenCount 项截止",
                            style = CalendarWorkspaceStyle.SmallPillTextStyle,
                            color = CalendarWorkspaceStyle.Muted,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeadlineChipPill(
    deadline: CalendarDeadlineChipModel,
    onClick: () -> Unit,
) {
    val bg = if (deadline.isOverdue) CalendarWorkspaceStyle.HighlightOngoingTint else CalendarWorkspaceStyle.DeadlineTint
    val border = if (deadline.isOverdue) {
        CalendarWorkspaceStyle.HighlightOngoing.copy(alpha = .28f)
    } else {
        CalendarWorkspaceStyle.CardBorderTop
    }
    val glyphColor = if (deadline.isOverdue) CalendarWorkspaceStyle.HighlightOngoing else CalendarWorkspaceStyle.Muted

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("schedule-deadline-${deadline.taskId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        CalendarKindGlyph(
            type = CalendarGlyphType.DEADLINE_DIAMOND,
            color = glyphColor,
            modifier = Modifier.size(6.dp),
        )
        Text(
            text = deadline.title,
            style = CalendarWorkspaceStyle.SmallPillTextStyle,
            color = if (deadline.isOverdue) CalendarWorkspaceStyle.HighlightOngoing else CalendarWorkspaceStyle.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun TimeAxisColumn(
    todayVisible: Boolean,
    nowMinuteOfDay: Int,
    totalHeight: Dp,
) {
    Box(
        modifier = Modifier
            .width(CalendarWorkspaceStyle.TimeAxisWidth)
            .height(totalHeight),
    ) {
        for (hour in 1..23) {
            val overlapsNowBadge = todayVisible && kotlin.math.abs(hour * 60 - nowMinuteOfDay) < 22
            if (!overlapsNowBadge) {
                val y = CalendarWorkspaceStyle.HourHeight * hour - 7.dp
                Text(
                    text = "${hour.toString().padStart(2, '0')}:00",
                    style = CalendarWorkspaceStyle.TimeAxisStyle,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(y = y)
                        .padding(end = 10.dp),
                )
            }
        }
        if (todayVisible) {
            val nowY = (CalendarWorkspaceStyle.HourHeight * (nowMinuteOfDay / 60f) - 9.dp)
                .coerceIn(0.dp, totalHeight - 18.dp)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(y = nowY)
                    .padding(end = 6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(CalendarWorkspaceStyle.HighlightOngoingTint)
                    .border(.8.dp, CalendarWorkspaceStyle.HighlightOngoing.copy(alpha = .32f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text(
                    text = minuteToClock(nowMinuteOfDay),
                    style = TextStyleNow,
                    color = CalendarWorkspaceStyle.HighlightOngoing,
                    maxLines = 1,
                )
            }
        }
    }
}

private val TextStyleNow = androidx.compose.ui.text.TextStyle(
    fontSize = 10.sp,
    fontWeight = FontWeight.SemiBold,
    fontFeatureSettings = "tnum",
)

@Composable
private fun CalendarDayGridColumn(
    column: CalendarDayUiColumn,
    isToday: Boolean,
    nowMinuteOfDay: Int,
    showLeftDivider: Boolean,
    selectedBlockKey: String?,
    selectedSlot: CalendarSlotSelection?,
    onClickBlock: (CalendarBlockCardModel) -> Unit,
    onClickSlot: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hourHeight = CalendarWorkspaceStyle.HourHeight

    BoxWithConstraints(
        modifier = modifier.testTag("schedule-day-${column.date}"),
    ) {
        val columnWidth = maxWidth

        Canvas(Modifier.fillMaxSize()) {
            val lineColor = CalendarWorkspaceStyle.GridLine
            val hourPx = hourHeight.toPx()
            if (showLeftDivider) {
                drawLine(
                    color = lineColor.copy(alpha = .85f),
                    start = Offset(0f, 0f),
                    end = Offset(0f, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            for (hour in 0..23) {
                val y = hour * hourPx
                drawLine(
                    color = lineColor,
                    start = Offset(0f, y),
                    end = Offset(size.width, y),
                    strokeWidth = 1.dp.toPx(),
                )
            }
        }

        Column(Modifier.fillMaxSize()) {
            for (hour in 0..23) {
                EmptyHourSlot(
                    hour = hour,
                    date = column.date,
                    onClick = { onClickSlot(hour * 60) },
                    modifier = Modifier.fillMaxWidth().height(hourHeight),
                )
            }
        }

        if (selectedSlot != null) {
            val topY = hourHeight * (selectedSlot.startMinuteOfDay / 60f)
            val slotHeight = (hourHeight * ((selectedSlot.endMinuteOfDay - selectedSlot.startMinuteOfDay) / 60f))
                .coerceAtLeast(32.dp)
            Box(
                modifier = Modifier
                    .offset(x = 3.dp, y = topY + 1.dp)
                    .width((columnWidth - 6.dp).coerceAtLeast(12.dp))
                    .height((slotHeight - 2.dp).coerceAtLeast(24.dp))
                    .clip(RoundedCornerShape(12.dp))
                    .background(CalendarWorkspaceStyle.FixedEventTint.copy(alpha = .88f))
                    .border(1.2.dp, CalendarWorkspaceStyle.FixedEventAccent.copy(alpha = .45f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "新建安排 · ${minuteToClock(selectedSlot.startMinuteOfDay)}–${minuteToClock(selectedSlot.endMinuteOfDay)}",
                    style = CalendarWorkspaceStyle.SmallPillTextStyle,
                    fontWeight = FontWeight.SemiBold,
                    color = CalendarWorkspaceStyle.FixedEventAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        for (slice in column.slices) {
            val colCount = slice.columnCount.coerceAtLeast(1)
            val usableWidth = (columnWidth - 6.dp).coerceAtLeast(20.dp)
            val sliceWidth = usableWidth / colCount
            val xOffset = 3.dp + sliceWidth * slice.columnIndex
            val topY = hourHeight * (slice.startMinuteOfDay / 60f)
            val durationMinutes = (slice.endMinuteOfDay - slice.startMinuteOfDay).coerceAtLeast(26)
            val blockHeight = (hourHeight * (durationMinutes / 60f) - 2.dp).coerceAtLeast(24.dp)
            val cardWidth = (sliceWidth - 2.dp).coerceAtLeast(16.dp)

            CalendarBlockCard(
                slice = slice,
                selected = selectedBlockKey == slice.key,
                cardWidth = cardWidth,
                cardHeight = blockHeight,
                onClick = { onClickBlock(slice) },
                modifier = Modifier
                    .offset(x = xOffset, y = topY + 1.dp)
                    .width(cardWidth)
                    .height(blockHeight),
            )
        }

        if (isToday) {
            val nowY = hourHeight * (nowMinuteOfDay / 60f)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .offset(y = nowY - 6.dp)
                    .zIndex(5f),
            ) {
                val cy = size.height / 2f
                drawCircle(CalendarWorkspaceStyle.HighlightOngoing.copy(alpha = .20f), 5.5.dp.toPx(), Offset(4.dp.toPx(), cy))
                drawCircle(CalendarWorkspaceStyle.HighlightOngoing, 3.dp.toPx(), Offset(4.dp.toPx(), cy))
                drawLine(
                    color = CalendarWorkspaceStyle.HighlightOngoing,
                    start = Offset(6.dp.toPx(), cy),
                    end = Offset(size.width, cy),
                    strokeWidth = 1.6.dp.toPx(),
                )
            }
        }
    }
}

@Composable
private fun EmptyHourSlot(
    hour: Int,
    date: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val slotBg by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.HoverSlotBg.copy(alpha = .65f) else Color.Transparent,
        animationSpec = tween(120),
        label = "slot-hover-$date-$hour",
    )
    Box(
        modifier = modifier
            .padding(horizontal = 3.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(slotBg)
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .testTag("schedule-slot-$date-$hour"),
    ) {
        if (hovered) {
            Text(
                text = "+ ${hour.toString().padStart(2, '0')}:00",
                style = TextStyleNow,
                color = CalendarWorkspaceStyle.FixedEventAccent.copy(alpha = .72f),
                modifier = Modifier.align(Alignment.TopStart).padding(horizontal = 8.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
private fun CalendarBlockCard(
    slice: CalendarBlockCardModel,
    selected: Boolean,
    cardWidth: Dp,
    cardHeight: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val isNarrow = cardWidth < 110.dp
    val isCompact = cardWidth < 96.dp
    val isUltraNarrow = cardWidth < 68.dp

    val accent = when {
        slice.isOngoing -> CalendarWorkspaceStyle.HighlightOngoing
        slice.kind == CalendarBlockKindUi.FIXED_EVENT -> CalendarWorkspaceStyle.FixedEventAccent
        slice.kind == CalendarBlockKindUi.SHARED_EVENT -> CalendarWorkspaceStyle.SharedEventAccent
        else -> CalendarWorkspaceStyle.WorkSessionAccent
    }
    val tint = when {
        slice.isOngoing -> CalendarWorkspaceStyle.HighlightOngoingTint
        slice.kind == CalendarBlockKindUi.FIXED_EVENT -> CalendarWorkspaceStyle.FixedEventTint
        slice.kind == CalendarBlockKindUi.SHARED_EVENT -> CalendarWorkspaceStyle.SharedEventTint
        else -> CalendarWorkspaceStyle.WorkSessionTint
    }
    val cornerRadius = if (cardHeight < 44.dp || isUltraNarrow) 10.dp else 14.dp
    val shape = RoundedCornerShape(cornerRadius)

    val hoverScale by animateFloatAsState(
        targetValue = if (hovered) 1.015f else 1f,
        animationSpec = spring(dampingRatio = .78f, stiffness = 280f),
        label = "block-scale-${slice.key}",
    )
    val shadowDp by animateDpAsState(
        targetValue = if (hovered || selected) 6.dp else 2.dp,
        animationSpec = spring(dampingRatio = .82f, stiffness = 280f),
        label = "block-shadow-${slice.key}",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            selected -> accent
            hovered -> accent.copy(alpha = .50f)
            else -> accent.copy(alpha = .24f)
        },
        animationSpec = tween(140),
        label = "block-border-${slice.key}",
    )

    val glyphType = when (slice.kind) {
        CalendarBlockKindUi.FIXED_EVENT, CalendarBlockKindUi.SHARED_EVENT -> CalendarGlyphType.EVENT_DOT
        CalendarBlockKindUi.WORK_SESSION -> CalendarGlyphType.SESSION_PILL
    }
    val timeText = buildString {
        append(millisToClock(slice.sliceStartMillis))
        if (!isUltraNarrow) {
            append("–")
            append(millisToClock(slice.sliceEndMillis))
        }
        if (slice.continuesFromPreviousDay) append(" 接前日")
        if (slice.continuesToNextDay) append(" 续次日")
    }

    Surface(
        modifier = modifier
            .zIndex(if (hovered || selected) 4f else 1f)
            .graphicsLayer {
                scaleX = hoverScale
                scaleY = hoverScale
            }
            .shadow(
                elevation = shadowDp,
                shape = shape,
                clip = false,
                ambientColor = CalendarWorkspaceStyle.CardShadow.copy(alpha = .08f),
                spotColor = CalendarWorkspaceStyle.CardShadow.copy(alpha = .14f),
            )
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .testTag("schedule-entry-${slice.recordId}"),
        shape = shape,
        color = tint,
        border = BorderStroke(if (selected) 1.4.dp else 1.dp, borderColor),
    ) {
        val cornerPx = with(LocalDensity.current) { cornerRadius.toPx() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawFrostedCardSurface(
                        cornerRadiusPx = cornerPx,
                        baseTint = tint,
                        topTint = Color.White.copy(alpha = .72f),
                        bottomTint = tint,
                    )
                }
                .padding(
                    horizontal = if (isNarrow) 6.dp else 8.dp,
                    vertical = if (cardHeight < 42.dp) 4.dp else 7.dp,
                ),
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(if (isNarrow) 5.dp else 7.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(if (isNarrow) 2.5.dp else 3.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(accent),
                )

                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (!isNarrow) {
                            CalendarKindGlyph(
                                type = glyphType,
                                color = accent,
                                modifier = if (glyphType == CalendarGlyphType.SESSION_PILL) {
                                    Modifier.size(9.dp, 5.dp)
                                } else {
                                    Modifier.size(6.dp)
                                },
                            )
                        }
                        Text(
                            text = slice.title,
                            style = if (isUltraNarrow) {
                                CalendarWorkspaceStyle.CardTitleStyle.copy(fontSize = 11.5.sp, lineHeight = 14.sp)
                            } else {
                                CalendarWorkspaceStyle.CardTitleStyle
                            },
                            color = if (slice.isCompleted) CalendarWorkspaceStyle.Muted else CalendarWorkspaceStyle.Text,
                            maxLines = if (cardHeight >= 80.dp) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (slice.kind == CalendarBlockKindUi.WORK_SESSION && cardHeight >= 38.dp && !isCompact) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color.White.copy(alpha = .85f))
                                    .border(.7.dp, accent.copy(alpha = .24f), RoundedCornerShape(999.dp))
                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                            ) {
                                Text("仅我", style = TextStyleNow, color = accent, maxLines = 1)
                            }
                        }
                    }

                    if (cardHeight >= 46.dp) {
                        val meta = buildString {
                            append(timeText)
                            if (isCompact && slice.kind == CalendarBlockKindUi.WORK_SESSION) append(" · 仅我")
                            if (slice.kind == CalendarBlockKindUi.SHARED_EVENT) append(" · 共享")
                            if (!isUltraNarrow) {
                                slice.workspaceName?.let { append(" · $it") }
                                if (slice.isRecurring) append(" · 重复")
                            }
                        }
                        Text(
                            text = meta,
                            style = if (isUltraNarrow) {
                                CalendarWorkspaceStyle.CardMetaStyle.copy(fontSize = 10.sp)
                            } else {
                                CalendarWorkspaceStyle.CardMetaStyle
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (slice.kind == CalendarBlockKindUi.WORK_SESSION && isCompact) {
                        Text(
                            text = "仅我",
                            style = TextStyleNow,
                            color = accent,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 平铺视图初版预览：
 * 复用当前的日期范围与工作区筛选，顶部保留同款按周快捷条，下方按自然日自上而下连续平铺。
 */
@Composable
internal fun CalendarStreamPreview(
    columns: List<CalendarDayUiColumn>,
    scopeMode: CalendarScopeMode,
    anchorDate: String,
    today: String,
    selectedBlockKey: String?,
    onStepWeek: (Int) -> Unit,
    onSelectDate: (String) -> Unit,
    onClickBlock: (CalendarBlockCardModel) -> Unit,
    onClickDeadline: (CalendarDeadlineChipModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    Column(modifier = modifier.fillMaxSize().testTag("schedule-stream-view")) {
        DayQuickStrip(
            anchorDate = anchorDate,
            today = today,
            onStepWeek = onStepWeek,
            onSelectDate = onSelectDate,
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(CalendarWorkspaceStyle.SubtleDivider),
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp, end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                items(columns, key = { it.date }) { column ->
                    StreamDaySection(
                        column = column,
                        isToday = column.date == today,
                        selectedBlockKey = selectedBlockKey,
                        onClickBlock = onClickBlock,
                        onClickDeadline = onClickDeadline,
                    )
                }
            }

            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 8.dp, horizontal = 4.dp),
                style = ScrollbarStyle(
                    minimalHeight = 32.dp,
                    thickness = 5.dp,
                    shape = RoundedCornerShape(999.dp),
                    hoverDurationMillis = 300,
                    unhoverColor = CalendarWorkspaceStyle.AxisText.copy(alpha = .28f),
                    hoverColor = CalendarWorkspaceStyle.Muted.copy(alpha = .48f),
                ),
            )
        }
    }
}

@Composable
private fun StreamDaySection(
    column: CalendarDayUiColumn,
    isToday: Boolean,
    selectedBlockKey: String?,
    onClickBlock: (CalendarBlockCardModel) -> Unit,
    onClickDeadline: (CalendarDeadlineChipModel) -> Unit,
) {
    val month = column.date.substring(5, 7).toIntOrNull() ?: 1
    val day = column.date.substring(8, 10).toIntOrNull() ?: 1
    Column(
        modifier = Modifier.fillMaxWidth().testTag("schedule-day-${column.date}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isToday) {
                Box(
                    Modifier
                        .size(7.dp)
                        .background(CalendarWorkspaceStyle.FixedEventAccent, CircleShape),
                )
            }
            Text(
                text = "${month}月${day}日 · ${fullWeekdayLabel(column.date)}",
                style = CalendarWorkspaceStyle.CardTitleStyle.copy(fontSize = 14.sp),
                color = if (isToday) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.Text,
            )
            if (isToday) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(CalendarWorkspaceStyle.FixedEventTint)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "今天",
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        color = CalendarWorkspaceStyle.FixedEventAccent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Box(Modifier.weight(1f).height(1.dp).background(CalendarWorkspaceStyle.SubtleDivider))
        }

        if (column.slices.isEmpty() && column.deadlines.isEmpty()) {
            Text(
                text = "当日暂无安排",
                style = CalendarWorkspaceStyle.CardMetaStyle,
                color = CalendarWorkspaceStyle.AxisText,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        } else {
            for (slice in column.slices) {
                StreamBlockRowCard(
                    slice = slice,
                    selected = selectedBlockKey == slice.key,
                    onClick = { onClickBlock(slice) },
                )
            }
            if (column.deadlines.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (deadline in column.deadlines) {
                        StreamDeadlinePill(deadline, onClick = { onClickDeadline(deadline) })
                    }
                }
            }
        }
    }
}

@Composable
private fun StreamDeadlinePill(
    deadline: CalendarDeadlineChipModel,
    onClick: () -> Unit,
) {
    val bg = if (deadline.isOverdue) CalendarWorkspaceStyle.HighlightOngoingTint else CalendarWorkspaceStyle.DeadlineTint
    val border = if (deadline.isOverdue) {
        CalendarWorkspaceStyle.HighlightOngoing.copy(alpha = .28f)
    } else {
        CalendarWorkspaceStyle.CardBorderTop
    }
    val glyphColor = if (deadline.isOverdue) CalendarWorkspaceStyle.HighlightOngoing else CalendarWorkspaceStyle.Muted

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 11.dp, vertical = 6.dp)
            .testTag("schedule-deadline-${deadline.taskId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CalendarKindGlyph(
            type = CalendarGlyphType.DEADLINE_DIAMOND,
            color = glyphColor,
            modifier = Modifier.size(6.dp),
        )
        Text(
            text = "${deadline.title} · ${deadline.timeLabel}",
            style = CalendarWorkspaceStyle.SmallPillTextStyle,
            color = if (deadline.isOverdue) CalendarWorkspaceStyle.HighlightOngoing else CalendarWorkspaceStyle.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StreamBlockRowCard(
    slice: CalendarBlockCardModel,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val accent = when {
        slice.isOngoing -> CalendarWorkspaceStyle.HighlightOngoing
        slice.kind == CalendarBlockKindUi.FIXED_EVENT -> CalendarWorkspaceStyle.FixedEventAccent
        slice.kind == CalendarBlockKindUi.SHARED_EVENT -> CalendarWorkspaceStyle.SharedEventAccent
        else -> CalendarWorkspaceStyle.WorkSessionAccent
    }
    val kindLabel = when (slice.kind) {
        CalendarBlockKindUi.FIXED_EVENT -> "固定事件"
        CalendarBlockKindUi.SHARED_EVENT -> "共享事件"
        CalendarBlockKindUi.WORK_SESSION -> "个人时段 · 仅我"
    }
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (selected) 5.dp else 2.dp,
                shape = shape,
                clip = false,
                ambientColor = CalendarWorkspaceStyle.CardShadow.copy(alpha = .06f),
                spotColor = CalendarWorkspaceStyle.CardShadow.copy(alpha = .10f),
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .testTag("schedule-entry-${slice.recordId}"),
        shape = shape,
        color = CalendarWorkspaceStyle.CardSurface,
        border = BorderStroke(
            width = if (selected) 1.3.dp else 1.dp,
            color = if (selected) accent else CalendarWorkspaceStyle.CardBorderTop,
        ),
    ) {
        val cornerPx = with(LocalDensity.current) { 18.dp.toPx() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind { drawFrostedCardSurface(cornerRadiusPx = cornerPx) }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.width(92.dp)) {
                Text(
                    text = millisToClock(slice.sliceStartMillis),
                    style = CalendarWorkspaceStyle.CardTitleStyle.copy(fontSize = 14.sp),
                    color = accent,
                )
                Text(
                    text = "至 ${millisToClock(slice.sliceEndMillis)}",
                    style = CalendarWorkspaceStyle.CardMetaStyle,
                )
            }
            Box(Modifier.width(1.dp).height(26.dp).background(CalendarWorkspaceStyle.SubtleDivider))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = slice.title,
                    style = CalendarWorkspaceStyle.CardTitleStyle.copy(fontSize = 14.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(
                    kindLabel,
                    slice.workspaceName,
                    if (slice.isRecurring) "重复" else null,
                ).joinToString(" · ")
                Text(
                    text = meta,
                    style = CalendarWorkspaceStyle.CardMetaStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
