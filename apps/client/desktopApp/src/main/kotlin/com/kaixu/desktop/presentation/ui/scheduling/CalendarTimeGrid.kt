package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.graphics.Brush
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
 * - 顶部固定日期区（按日为同周 7 日快捷胶囊条，按周为 7 列星期与日期圆章头），左右对称放置按周切换按钮；
 * - 切周与切日时保持 24h 纵向滚动高度，并辅以单树弹簧浮现过渡（避免多节点语义重复）；
 * - 全面联动全局高对比配色（主强调色 + 固定/共享/个人时段谐波色 + 实时信号色）。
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

    // 切周或切换日/周时施加轻巧的单树弹簧收敛动效，保持纵向滚动位置不跳动。
    val contentAppear = remember { Animatable(1f) }
    var initialSettled by remember { mutableStateOf(false) }
    LaunchedEffect(scopeMode, snapshot.dates) {
        if (!initialSettled) {
            initialSettled = true
        } else {
            contentAppear.snapTo(.88f)
            contentAppear.animateTo(1f, spring(dampingRatio = .86f, stiffness = 420f))
        }
    }

    val nowMinuteOfDay = remember(nowMillis) {
        val clock = ShanghaiTime.format(nowMillis).substring(11)
        val h = clock.substring(0, 2).toIntOrNull() ?: 9
        val m = clock.substring(3, 5).toIntOrNull() ?: 0
        (h * 60 + m).coerceIn(0, 24 * 60 - 1)
    }

    Column(modifier = modifier.fillMaxSize()) {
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
                        .height(totalHeight)
                        .graphicsLayer {
                            val p = contentAppear.value
                            alpha = p
                            translationY = (1f - p) * 14.dp.toPx()
                        },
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
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> .92f
            hovered -> 1.06f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = .74f, stiffness = 420f),
        label = "week-step-scale-$tag",
    )
    val bg by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.PrimarySoft else CalendarWorkspaceStyle.CardSurface,
        animationSpec = tween(130),
        label = "week-step-bg-$tag",
    )
    val border by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.PrimaryBorder else CalendarWorkspaceStyle.CardBorderTop,
        animationSpec = tween(130),
        label = "week-step-bd-$tag",
    )
    val fg by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.PrimaryAccent else CalendarWorkspaceStyle.Muted,
        animationSpec = tween(130),
        label = "week-step-fg-$tag",
    )
    Box(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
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
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val pressed by interaction.collectIsPressedAsState()
                val selected = date == anchorDate
                val isToday = date == today
                val dayNum = date.substring(8, 10).toIntOrNull() ?: 1
                val scale by animateFloatAsState(
                    targetValue = when {
                        pressed -> .97f
                        hovered -> 1.02f
                        else -> 1f
                    },
                    animationSpec = spring(dampingRatio = .78f, stiffness = 400f),
                    label = "day-strip-scale-$date",
                )
                val bg by animateColorAsState(
                    targetValue = when {
                        selected -> CalendarWorkspaceStyle.PrimaryAccent
                        isToday || hovered -> CalendarWorkspaceStyle.PrimarySoft
                        else -> CalendarWorkspaceStyle.CardSurface
                    },
                    animationSpec = tween(150),
                    label = "day-strip-bg-$date",
                )
                val border by animateColorAsState(
                    targetValue = when {
                        selected -> CalendarWorkspaceStyle.PrimaryAccent
                        isToday || hovered -> CalendarWorkspaceStyle.PrimaryBorder
                        else -> CalendarWorkspaceStyle.CardBorderTop
                    },
                    animationSpec = tween(150),
                    label = "day-strip-bd-$date",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        }
                        .height(30.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(bg)
                        .border(1.dp, border, RoundedCornerShape(999.dp))
                        .hoverable(interaction)
                        .clickable(
                            interactionSource = interaction,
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
                            isToday || hovered -> CalendarWorkspaceStyle.PrimaryAccent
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
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val headerBg by animateColorAsState(
                    targetValue = if (hovered && !isToday) CalendarWorkspaceStyle.PrimarySoft else CalendarWorkspaceStyle.PrimarySoft.copy(alpha = 0f),
                    animationSpec = tween(130),
                    label = "col-header-bg-${column.date}",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 3.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(headerBg)
                        .hoverable(interaction)
                        .clickable(
                            interactionSource = interaction,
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
                        color = if (isToday) CalendarWorkspaceStyle.PrimaryAccent else CalendarWorkspaceStyle.Muted,
                        fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Medium,
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .then(
                                if (isToday) {
                                    Modifier.shadow(
                                        elevation = 3.dp,
                                        shape = CircleShape,
                                        clip = false,
                                        ambientColor = CalendarWorkspaceStyle.PrimaryAccent.copy(alpha = .20f),
                                        spotColor = CalendarWorkspaceStyle.PrimaryAccent.copy(alpha = .32f),
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .clip(CircleShape)
                            .background(
                                if (isToday) {
                                    Brush.verticalGradient(
                                        listOf(CalendarWorkspaceStyle.PrimaryAccent, CalendarWorkspaceStyle.PrimaryDeep),
                                    )
                                } else {
                                    Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                                },
                            ),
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
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (hovered) 1.015f else 1f,
        animationSpec = spring(dampingRatio = .80f, stiffness = 360f),
        label = "dl-scale-${deadline.key}",
    )
    val bg = when {
        deadline.isOverdue -> CalendarWorkspaceStyle.HighlightOngoingTint
        hovered -> CalendarWorkspaceStyle.PrimarySoft
        else -> CalendarWorkspaceStyle.DeadlineTint
    }
    val border = when {
        deadline.isOverdue -> CalendarWorkspaceStyle.HighlightOngoing.copy(alpha = .32f)
        hovered -> CalendarWorkspaceStyle.PrimaryBorder
        else -> CalendarWorkspaceStyle.CardBorderTop
    }
    val glyphColor = if (deadline.isOverdue) CalendarWorkspaceStyle.HighlightOngoing else CalendarWorkspaceStyle.PrimaryAccent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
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
                    .background(CalendarWorkspaceStyle.HighlightOngoing)
                    .padding(horizontal = 6.dp, vertical = 1.5.dp),
            ) {
                Text(
                    text = minuteToClock(nowMinuteOfDay),
                    style = TextStyleNow,
                    color = Color.White,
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
                    .background(CalendarWorkspaceStyle.PrimarySoft.copy(alpha = .92f))
                    .border(1.2.dp, CalendarWorkspaceStyle.PrimaryAccent.copy(alpha = .48f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "新建安排 · ${minuteToClock(selectedSlot.startMinuteOfDay)}–${minuteToClock(selectedSlot.endMinuteOfDay)}",
                    style = CalendarWorkspaceStyle.SmallPillTextStyle,
                    fontWeight = FontWeight.SemiBold,
                    color = CalendarWorkspaceStyle.PrimaryAccent,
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
            val liveColor = CalendarWorkspaceStyle.HighlightOngoing
            val nowY = hourHeight * (nowMinuteOfDay / 60f)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .offset(y = nowY - 6.dp)
                    .zIndex(5f),
            ) {
                val cy = size.height / 2f
                drawCircle(liveColor.copy(alpha = .22f), 5.8.dp.toPx(), Offset(4.dp.toPx(), cy))
                drawCircle(liveColor, 3.2.dp.toPx(), Offset(4.dp.toPx(), cy))
                drawLine(
                    color = liveColor,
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
    val hoverTint = CalendarWorkspaceStyle.HoverSlotBg
    val slotBg by animateColorAsState(
        targetValue = if (hovered) hoverTint.copy(alpha = .75f) else hoverTint.copy(alpha = 0f),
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
                color = CalendarWorkspaceStyle.PrimaryAccent.copy(alpha = .78f),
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
    val pressed by interaction.collectIsPressedAsState()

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
        targetValue = when {
            pressed -> .985f
            hovered -> 1.018f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = .76f, stiffness = 320f),
        label = "block-scale-${slice.key}",
    )
    val shadowDp by animateDpAsState(
        targetValue = if (hovered || selected) 6.5.dp else 2.dp,
        animationSpec = spring(dampingRatio = .82f, stiffness = 300f),
        label = "block-shadow-${slice.key}",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            selected -> accent
            hovered -> accent.copy(alpha = .55f)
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
                ambientColor = accent.copy(alpha = if (hovered || selected) .12f else .04f),
                spotColor = accent.copy(alpha = if (hovered || selected) .20f else .08f),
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
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        val cornerPx = with(LocalDensity.current) { cornerRadius.toPx() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    drawFrostedCardSurface(
                        cornerRadiusPx = cornerPx,
                        baseTint = tint,
                        topTint = Color.White.copy(alpha = .76f),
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
                        .width(if (isNarrow) 2.8.dp else 3.2.dp)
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
                                    .background(Color.White.copy(alpha = .88f))
                                    .border(.7.dp, accent.copy(alpha = .28f), RoundedCornerShape(999.dp))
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
                            color = CalendarWorkspaceStyle.Muted,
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
                        .background(CalendarWorkspaceStyle.PrimaryAccent, CircleShape),
                )
            }
            Text(
                text = "${month}月${day}日 · ${fullWeekdayLabel(column.date)}",
                style = CalendarWorkspaceStyle.CardTitleStyle.copy(fontSize = 14.sp),
                color = if (isToday) CalendarWorkspaceStyle.PrimaryAccent else CalendarWorkspaceStyle.Text,
            )
            if (isToday) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(CalendarWorkspaceStyle.PrimarySoft)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "今天",
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        color = CalendarWorkspaceStyle.PrimaryAccent,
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
    val glyphColor = if (deadline.isOverdue) CalendarWorkspaceStyle.HighlightOngoing else CalendarWorkspaceStyle.PrimaryAccent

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
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (hovered) 1.008f else 1f,
        animationSpec = spring(dampingRatio = .80f, stiffness = 320f),
        label = "stream-card-scale-${slice.key}",
    )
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
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = if (selected || hovered) 5.dp else 2.dp,
                shape = shape,
                clip = false,
                ambientColor = accent.copy(alpha = if (hovered) .10f else .04f),
                spotColor = accent.copy(alpha = if (hovered) .16f else .08f),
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
        color = CalendarWorkspaceStyle.CardSurface,
        border = BorderStroke(
            width = if (selected) 1.4.dp else 1.dp,
            color = when {
                selected -> accent
                hovered -> accent.copy(alpha = .40f)
                else -> CalendarWorkspaceStyle.CardBorderTop
            },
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
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(accent),
            )
            Column(Modifier.width(86.dp)) {
                Text(
                    text = millisToClock(slice.sliceStartMillis),
                    style = CalendarWorkspaceStyle.CardTitleStyle.copy(fontSize = 14.sp),
                    color = accent,
                )
                Text(
                    text = "至 ${millisToClock(slice.sliceEndMillis)}",
                    style = CalendarWorkspaceStyle.CardMetaStyle,
                    color = CalendarWorkspaceStyle.Muted,
                )
            }
            Box(Modifier.width(1.dp).height(26.dp).background(CalendarWorkspaceStyle.SubtleDivider))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = slice.title,
                    style = CalendarWorkspaceStyle.CardTitleStyle.copy(fontSize = 14.sp),
                    color = CalendarWorkspaceStyle.Text,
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
                    color = CalendarWorkspaceStyle.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
