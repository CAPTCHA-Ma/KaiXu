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
    val fx = rememberCalendarPointerFx()
    val hovered = fx.isHovered
    val bg by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.PrimarySoft else CalendarWorkspaceStyle.CardSurface,
        animationSpec = CalendarMotion.colorTween(180),
        label = "week-step-bg-$tag",
    )
    val border by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.PrimaryBorder else CalendarWorkspaceStyle.CardBorderTop,
        animationSpec = CalendarMotion.colorTween(180),
        label = "week-step-bd-$tag",
    )
    val fg by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.PrimaryAccent else CalendarWorkspaceStyle.Muted,
        animationSpec = CalendarMotion.colorTween(180),
        label = "week-step-fg-$tag",
    )
    Box(
        modifier = Modifier
            .calendarPressBounce(fx, pressScale = .88f)
            .size(26.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape)
            .hoverable(fx.interaction)
            .clickable(
                interactionSource = fx.interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = if (forward) "下一周" else "上一周" }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        // 悬停时箭头朝前进方向轻推 1.5dp，按下时再多推一点，暗示「翻页」的方向感
        CalendarChevronGlyph(
            forward = forward,
            color = fg,
            modifier = Modifier
                .size(12.dp)
                .graphicsLayer {
                    val dir = if (forward) 1f else -1f
                    translationX = dir * (1.5.dp.toPx() * fx.hover + 1.5.dp.toPx() * fx.press)
                },
        )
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
                val fx = rememberCalendarPointerFx()
                val hovered = fx.isHovered
                val selected = date == anchorDate
                val isToday = date == today
                val dayNum = date.substring(8, 10).toIntOrNull() ?: 1
                val bg by animateColorAsState(
                    targetValue = when {
                        selected -> CalendarWorkspaceStyle.PrimaryAccent
                        isToday || hovered -> CalendarWorkspaceStyle.PrimarySoft
                        else -> CalendarWorkspaceStyle.CardSurface
                    },
                    animationSpec = CalendarMotion.colorTween(200),
                    label = "day-strip-bg-$date",
                )
                val border by animateColorAsState(
                    targetValue = when {
                        selected -> CalendarWorkspaceStyle.PrimaryAccent
                        isToday || hovered -> CalendarWorkspaceStyle.PrimaryBorder
                        else -> CalendarWorkspaceStyle.CardBorderTop
                    },
                    animationSpec = CalendarMotion.colorTween(200),
                    label = "day-strip-bd-$date",
                )
                val pillShape = RoundedCornerShape(999.dp)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .calendarLift(
                            fx = fx,
                            shape = pillShape,
                            shadowTint = CalendarWorkspaceStyle.PrimaryAccent,
                            lift = 1.dp,
                            restElevation = if (selected) 3.dp else 0.dp,
                            hoverElevation = 6.dp,
                            pressScale = .95f,
                            restShadowAlpha = if (selected) .22f else 0f,
                            hoverShadowAlpha = .22f,
                        )
                        .height(30.dp)
                        .clip(pillShape)
                        .background(bg)
                        .border(1.dp, border, pillShape)
                        .pointerSpotlight(fx, glow = Color.White, cornerRadius = 15.dp, radius = 60.dp, glowAlpha = if (selected) .28f else .7f, rimAlpha = 0f)
                        .trackPointer(fx)
                        .hoverable(fx.interaction)
                        .clickable(
                            interactionSource = fx.interaction,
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
                val fx = rememberCalendarPointerFx()
                val hovered = fx.isHovered
                val headerBg by animateColorAsState(
                    targetValue = if (hovered && !isToday) CalendarWorkspaceStyle.PrimarySoft else CalendarWorkspaceStyle.PrimarySoft.copy(alpha = 0f),
                    animationSpec = CalendarMotion.colorTween(180),
                    label = "col-header-bg-${column.date}",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .calendarPressBounce(fx, pressScale = .95f)
                        .padding(horizontal = 3.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(headerBg)
                        .hoverable(fx.interaction)
                        .clickable(
                            interactionSource = fx.interaction,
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
                        color = if (isToday || hovered) CalendarWorkspaceStyle.PrimaryAccent else CalendarWorkspaceStyle.Muted,
                        fontWeight = if (isToday) FontWeight.SemiBold else FontWeight.Medium,
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .graphicsLayer { translationY = -1.dp.toPx() * fx.hover }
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
    val fx = rememberCalendarPointerFx()
    val hovered = fx.isHovered
    val accent = if (deadline.isOverdue) CalendarWorkspaceStyle.HighlightOngoing else CalendarWorkspaceStyle.PrimaryAccent
    val bg by animateColorAsState(
        targetValue = when {
            deadline.isOverdue -> CalendarWorkspaceStyle.HighlightOngoingTint
            hovered -> Color.White
            else -> CalendarWorkspaceStyle.DeadlineTint
        },
        animationSpec = CalendarMotion.colorTween(200),
        label = "dl-bg-${deadline.key}",
    )
    val border by animateColorAsState(
        targetValue = when {
            deadline.isOverdue -> accent.copy(alpha = if (hovered) .5f else .30f)
            hovered -> CalendarWorkspaceStyle.PrimaryBorder
            else -> CalendarWorkspaceStyle.CardBorderTop
        },
        animationSpec = CalendarMotion.colorTween(200),
        label = "dl-border-${deadline.key}",
    )
    val glyphColor = accent
    val pillShape = RoundedCornerShape(999.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (hovered) 2f else 0f)
            .calendarLift(
                fx = fx,
                shape = pillShape,
                shadowTint = accent,
                lift = 1.dp,
                hoverElevation = 6.dp,
                pressScale = .96f,
                hoverShadowAlpha = .22f,
            )
            .clip(pillShape)
            .background(bg)
            .border(1.dp, border, pillShape)
            .pointerSpotlight(fx, glow = accent, cornerRadius = 12.dp, radius = 70.dp, glowAlpha = .07f, rimAlpha = .45f)
            .trackPointer(fx)
            .hoverable(fx.interaction)
            .clickable(
                interactionSource = fx.interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("schedule-deadline-${deadline.taskId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // 菱形标记悬停时旋转半圈并放大，作为轻巧的「可点击」暗示
        CalendarKindGlyph(
            type = CalendarGlyphType.DEADLINE_DIAMOND,
            color = glyphColor,
            modifier = Modifier
                .size(6.dp)
                .graphicsLayer {
                    rotationZ = 90f * fx.hover
                    val s = 1f + .3f * fx.hover
                    scaleX = s
                    scaleY = s
                },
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
    val fx = rememberCalendarPointerFx()
    val hoverTint = CalendarWorkspaceStyle.HoverSlotBg
    val accent = CalendarWorkspaceStyle.PrimaryAccent
    Box(
        modifier = modifier
            .padding(horizontal = 3.dp, vertical = 1.dp)
            .calendarPressBounce(fx, pressScale = .985f)
            .clip(RoundedCornerShape(10.dp))
            .drawBehind {
                val h = fx.hover
                if (h > .005f) {
                    drawRoundRect(
                        color = hoverTint.copy(alpha = .72f * h),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx()),
                    )
                }
            }
            .pointerSpotlight(fx, glow = accent, cornerRadius = 10.dp, radius = 90.dp, glowAlpha = .06f, rimAlpha = .28f)
            .trackPointer(fx)
            .hoverable(fx.interaction)
            .clickable(
                interactionSource = fx.interaction,
                indication = null,
                onClick = onClick,
            )
            .testTag("schedule-slot-$date-$hour"),
    ) {
        if (fx.hover > .02f) {
            Text(
                text = "+ ${hour.toString().padStart(2, '0')}:00",
                style = TextStyleNow,
                color = accent.copy(alpha = .78f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = 8.dp, vertical = 5.dp)
                    .graphicsLayer {
                        alpha = fx.hover
                        translationY = (1f - fx.hover) * 3.dp.toPx()
                    },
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
    val fx = rememberCalendarPointerFx()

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
    val cornerRadius = if (cardHeight < 44.dp || isUltraNarrow) 9.dp else 12.dp
    val shape = RoundedCornerShape(cornerRadius)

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

    Box(
        modifier = modifier
            .zIndex(if (fx.isHovered || selected) 4f else 1f)
            .calendarLift(
                fx = fx,
                shape = shape,
                shadowTint = accent,
                lift = 2.dp,
                restElevation = if (selected) 6.dp else 0.dp,
                hoverElevation = 12.dp,
                restShadowAlpha = if (selected) .22f else .0f,
                hoverShadowAlpha = .30f,
            )
            .clip(shape)
            .calendarCardSurface(fx, tint, accent, cornerRadius, selected = selected)
            .pointerSpotlight(fx, glow = Color.White, cornerRadius = cornerRadius, radius = 110.dp, glowAlpha = .55f, rimAlpha = 0f)
            .pointerSpotlight(fx, glow = accent, cornerRadius = cornerRadius, radius = 140.dp, glowAlpha = .07f, rimAlpha = .60f)
            .trackPointer(fx)
            .hoverable(fx.interaction)
            .clickable(
                interactionSource = fx.interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .testTag("schedule-entry-${slice.recordId}"),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = if (isNarrow) 4.dp else 5.dp,
                    end = if (isNarrow) 6.dp else 8.dp,
                    top = if (cardHeight < 42.dp) 4.dp else 6.dp,
                    bottom = if (cardHeight < 42.dp) 4.dp else 6.dp,
                ),
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(if (isNarrow) 5.dp else 7.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(if (isNarrow) 4.dp else 5.dp)
                        .fillMaxHeight()
                        .calendarAccentBar(fx, accent, restWidth = if (isNarrow) 2.6.dp else 3.dp),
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
    val fx = rememberCalendarPointerFx()
    val hovered = fx.isHovered
    val accent = if (deadline.isOverdue) CalendarWorkspaceStyle.HighlightOngoing else CalendarWorkspaceStyle.PrimaryAccent
    val bg by animateColorAsState(
        targetValue = when {
            deadline.isOverdue -> CalendarWorkspaceStyle.HighlightOngoingTint
            hovered -> Color.White
            else -> CalendarWorkspaceStyle.DeadlineTint
        },
        animationSpec = CalendarMotion.colorTween(200),
        label = "stream-dl-bg-${deadline.key}",
    )
    val border by animateColorAsState(
        targetValue = when {
            deadline.isOverdue -> accent.copy(alpha = if (hovered) .50f else .28f)
            hovered -> CalendarWorkspaceStyle.PrimaryBorder
            else -> CalendarWorkspaceStyle.CardBorderTop
        },
        animationSpec = CalendarMotion.colorTween(200),
        label = "stream-dl-bd-${deadline.key}",
    )
    val pillShape = RoundedCornerShape(999.dp)

    Row(
        modifier = Modifier
            .calendarLift(
                fx = fx,
                shape = pillShape,
                shadowTint = accent,
                lift = 1.dp,
                hoverElevation = 6.dp,
                pressScale = .96f,
                hoverShadowAlpha = .20f,
            )
            .clip(pillShape)
            .background(bg)
            .border(1.dp, border, pillShape)
            .pointerSpotlight(fx, glow = accent, cornerRadius = 14.dp, radius = 80.dp, glowAlpha = .07f, rimAlpha = .40f)
            .trackPointer(fx)
            .hoverable(fx.interaction)
            .clickable(
                interactionSource = fx.interaction,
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
            color = accent,
            modifier = Modifier
                .size(6.dp)
                .graphicsLayer {
                    rotationZ = 90f * fx.hover
                    val s = 1f + .28f * fx.hover
                    scaleX = s
                    scaleY = s
                },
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
    val fx = rememberCalendarPointerFx()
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
    val kindLabel = when (slice.kind) {
        CalendarBlockKindUi.FIXED_EVENT -> "固定事件"
        CalendarBlockKindUi.SHARED_EVENT -> "共享事件"
        CalendarBlockKindUi.WORK_SESSION -> "个人时段 · 仅我"
    }
    val cornerRadius = 16.dp
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .calendarLift(
                fx = fx,
                shape = shape,
                shadowTint = accent,
                lift = 2.dp,
                restElevation = if (selected) 5.dp else 0.dp,
                hoverElevation = 10.dp,
                pressScale = .988f,
                restShadowAlpha = if (selected) .20f else 0f,
                hoverShadowAlpha = .24f,
            )
            .clip(shape)
            .calendarCardSurface(fx, tint, accent, cornerRadius, hoverDeepen = .045f, selected = selected)
            .pointerSpotlight(fx, glow = Color.White, cornerRadius = cornerRadius, radius = 160.dp, glowAlpha = .55f, rimAlpha = 0f)
            .pointerSpotlight(fx, glow = accent, cornerRadius = cornerRadius, radius = 200.dp, glowAlpha = .06f, rimAlpha = .50f)
            .trackPointer(fx)
            .hoverable(fx.interaction)
            .clickable(
                interactionSource = fx.interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .testTag("schedule-entry-${slice.recordId}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .height(34.dp)
                    .calendarAccentBar(fx, accent, restWidth = 3.2.dp, hoverWidth = 4.6.dp),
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
            Box(Modifier.width(1.dp).height(26.dp).background(accent.copy(alpha = .16f)))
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
