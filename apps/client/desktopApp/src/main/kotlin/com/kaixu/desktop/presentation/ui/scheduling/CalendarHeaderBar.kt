package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.core.platform.CalendarDate
import com.kaixu.domain.model.scheduling.CalendarWorkspaceFilter
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * 统一日历工作台顶栏：
 * - 第一行左侧三段固定锚位（主日期 / 副日期或星期 / 条件显现的「回到今天」），切换日期与日周时不产生横向抖动；
 * - 第一行右侧为双轴胶囊（[按日|按周] × [日历|平铺]）、新建胶囊与任务抽屉开关；
 * - 第二行左侧为支持鼠标滚轮横向滚动及边缘渐隐遮罩的工作区胶囊栏，右侧为克制几何微图例。
 */
@Composable
internal fun CalendarHeaderBar(
    scopeMode: CalendarScopeMode,
    presentationMode: CalendarPresentationMode,
    anchorDate: String,
    today: String,
    workspaceFilter: CalendarWorkspaceFilter,
    workspaces: List<CalendarWorkspaceChipModel>,
    drawerOpen: Boolean,
    pendingTaskCount: Int,
    onScopeModeChange: (CalendarScopeMode) -> Unit,
    onPresentationModeChange: (CalendarPresentationMode) -> Unit,
    onJumpToToday: () -> Unit,
    onWorkspaceFilterChange: (CalendarWorkspaceFilter) -> Unit,
    onCreateClick: () -> Unit,
    onToggleDrawer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isCurrentAnchor = when (scopeMode) {
        CalendarScopeMode.DAY -> anchorDate == today
        CalendarScopeMode.WEEK -> CalendarDate.weekStartMonday(anchorDate) == CalendarDate.weekStartMonday(today)
    }

    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compactHeader = maxWidth < 800.dp
            val ultraCompactHeader = maxWidth < 680.dp
            val (primaryDateLabel, subDateLabel) = remember(scopeMode, anchorDate) {
                formatHeaderDateLabels(scopeMode, anchorDate)
            }
            val primarySlotWidth = if (compactHeader) 104.dp else 118.dp
            val subSlotWidth = if (compactHeader) 78.dp else 88.dp
            val slotGap = if (compactHeader) 8.dp else 12.dp

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // 左侧三段固定左边界锚位：主日期 -> 副信息 -> 非今日时浮现的「回到今天」
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(primarySlotWidth)
                            .testTag("schedule-header-primary-date"),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = primaryDateLabel,
                            style = if (compactHeader) {
                                CalendarWorkspaceStyle.HeaderTitleStyle.copy(fontSize = 18.sp)
                            } else {
                                CalendarWorkspaceStyle.HeaderTitleStyle
                            },
                            maxLines = 1,
                        )
                    }

                    Spacer(Modifier.width(slotGap))

                    Box(
                        modifier = Modifier
                            .width(subSlotWidth)
                            .testTag("schedule-header-sub-date"),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (subDateLabel.isNotEmpty()) {
                            Text(
                                text = subDateLabel,
                                style = if (compactHeader) {
                                    CalendarWorkspaceStyle.HeaderSubStyle.copy(fontSize = 12.sp)
                                } else {
                                    CalendarWorkspaceStyle.HeaderSubStyle
                                },
                                maxLines = 1,
                            )
                        }
                    }

                    Spacer(Modifier.width(slotGap))

                    // 效仿首页「回到此刻」：仅当切换至非今日（或非本周）时柔滑浮现
                    AnimatedVisibility(
                        visible = !isCurrentAnchor,
                        enter = fadeIn(tween(180)) + expandHorizontally(tween(200), expandFrom = Alignment.Start),
                        exit = fadeOut(tween(150)) + shrinkHorizontally(tween(180), shrinkTowards = Alignment.Start),
                    ) {
                        ReturnTodayCapsule(
                            compact = ultraCompactHeader,
                            onClick = onJumpToToday,
                        )
                    }
                }

                // 右侧：双轴胶囊 + 新建 + 抽屉开关
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SegmentedPillSwitch(
                        options = listOf(
                            Triple(CalendarScopeMode.DAY, "按日", "schedule-mode-day"),
                            Triple(CalendarScopeMode.WEEK, "按周", "schedule-mode-week"),
                        ),
                        selected = scopeMode,
                        onSelect = onScopeModeChange,
                    )

                    SegmentedPillSwitch(
                        options = listOf(
                            Triple(CalendarPresentationMode.CALENDAR, "日历", "schedule-view-calendar"),
                            Triple(CalendarPresentationMode.STREAM, "平铺", "schedule-view-stream"),
                        ),
                        selected = presentationMode,
                        onSelect = onPresentationModeChange,
                    )

                    CreateActionPill(
                        compact = compactHeader,
                        onClick = onCreateClick,
                    )

                    AnimatedVisibility(
                        visible = presentationMode == CalendarPresentationMode.CALENDAR,
                        enter = fadeIn(tween(180)) + expandHorizontally(tween(200), expandFrom = Alignment.End),
                        exit = fadeOut(tween(140)) + shrinkHorizontally(tween(180), shrinkTowards = Alignment.End),
                    ) {
                        DrawerTogglePill(
                            open = drawerOpen,
                            compact = compactHeader,
                            count = pendingTaskCount,
                            onClick = onToggleDrawer,
                        )
                    }
                }
            }
        }

        // 第二行：支持滚轮横向滚动 + 渐隐遮罩的工作区筛选条 + 克制微图例
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WorkspaceWheelFilterStrip(
                workspaces = workspaces,
                selected = workspaceFilter,
                onSelect = onWorkspaceFilterChange,
                modifier = Modifier.weight(1f),
            )

            CalendarLegendStrip()
        }
    }
}

@Composable
private fun ReturnTodayCapsule(
    compact: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White)
            .border(1.dp, CalendarWorkspaceStyle.FixedEventAccent.copy(alpha = .28f), RoundedCornerShape(999.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = if (compact) 8.dp else 9.dp)
            .semantics { contentDescription = "回到今天" }
            .testTag("schedule-today"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CalendarReturnTodayGlyph(
            color = CalendarWorkspaceStyle.FixedEventAccent,
            modifier = Modifier.size(12.dp),
        )
        Text(
            text = if (compact) "今天" else "回到今天",
            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
            color = CalendarWorkspaceStyle.FixedEventAccent,
            maxLines = 1,
        )
    }
}

/**
 * 工作区横向胶囊筛选栏：
 * - 超出可用宽度时在左右边缘施加与白板融合的柔光渐隐遮罩；
 * - 鼠标悬停其上滚动纵/横滚轮时平滑横向移动，无需按 Shift 键。
 */
@Composable
private fun WorkspaceWheelFilterStrip(
    workspaces: List<CalendarWorkspaceChipModel>,
    selected: CalendarWorkspaceFilter,
    onSelect: (CalendarWorkspaceFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    val fadeBg = CalendarWorkspaceStyle.PanelBg

    Box(
        modifier = modifier
            .pointerInput(scrollState) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Scroll) {
                            val change = event.changes.firstOrNull() ?: continue
                            val delta = if (abs(change.scrollDelta.x) > abs(change.scrollDelta.y)) {
                                change.scrollDelta.x
                            } else {
                                change.scrollDelta.y
                            }
                            if (delta != 0f) {
                                change.consume()
                                val stepPx = delta * 56.dp.toPx()
                                scope.launch { scrollState.scrollBy(stepPx) }
                            }
                        }
                    }
                }
            }
            .drawWithContent {
                drawContent()
                val leftFadePx = 22.dp.toPx().coerceAtMost(size.width / 3f)
                val rightFadePx = 30.dp.toPx().coerceAtMost(size.width / 3f)
                if (scrollState.canScrollBackward && leftFadePx > 0f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to fadeBg,
                            1f to fadeBg.copy(alpha = 0f),
                            startX = 0f,
                            endX = leftFadePx,
                        ),
                        topLeft = Offset.Zero,
                        size = Size(leftFadePx, size.height),
                    )
                }
                if (scrollState.canScrollForward && rightFadePx > 0f) {
                    val startX = size.width - rightFadePx
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to fadeBg.copy(alpha = 0f),
                            1f to fadeBg,
                            startX = startX,
                            endX = size.width,
                        ),
                        topLeft = Offset(startX, 0f),
                        size = Size(rightFadePx, size.height),
                    )
                }
            }
            .testTag("schedule-workspace-filter-strip"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState)
                .padding(end = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            WorkspaceFilterPill(
                label = "全部",
                selected = selected == CalendarWorkspaceFilter.All,
                tag = "schedule-filter-all",
                onClick = { onSelect(CalendarWorkspaceFilter.All) },
            )
            WorkspaceFilterPill(
                label = "独立事项",
                selected = selected == CalendarWorkspaceFilter.Standalone,
                tag = "schedule-filter-standalone",
                onClick = { onSelect(CalendarWorkspaceFilter.Standalone) },
            )
            for (ws in workspaces) {
                val targetFilter = CalendarWorkspaceFilter.Workspace(ws.id)
                WorkspaceFilterPill(
                    label = ws.name + if (ws.isArchived) "（归档）" else "",
                    selected = selected == targetFilter,
                    tag = "schedule-filter-${ws.id}",
                    onClick = { onSelect(targetFilter) },
                )
            }
        }
    }
}

@Composable
private fun <T> SegmentedPillSwitch(
    options: List<Triple<T, String, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(CalendarWorkspaceStyle.PillTrackBg)
            .border(1.dp, CalendarWorkspaceStyle.CardBorderTop, RoundedCornerShape(999.dp))
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for ((value, label, tag) in options) {
            val isSelected = value == selected
            val bg by animateColorAsState(
                targetValue = if (isSelected) Color.White else Color.Transparent,
                animationSpec = tween(160),
                label = "seg-bg-$tag",
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) CalendarWorkspaceStyle.Text else CalendarWorkspaceStyle.Muted,
                animationSpec = tween(160),
                label = "seg-fg-$tag",
            )
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(bg)
                    .then(
                        if (isSelected) Modifier.border(.8.dp, CalendarWorkspaceStyle.CardBorderBottom, RoundedCornerShape(999.dp))
                        else Modifier,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Tab,
                        onClick = { onSelect(value) },
                    )
                    .padding(horizontal = 8.dp)
                    .testTag(tag),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = CalendarWorkspaceStyle.PillTextStyle,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = fg,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CreateActionPill(
    compact: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(CalendarWorkspaceStyle.FixedEventAccent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = if (compact) 10.dp else 12.dp)
            .testTag("schedule-create"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        CalendarPlusGlyph(color = Color.White, modifier = Modifier.size(11.dp))
        Text(
            text = "新建",
            style = CalendarWorkspaceStyle.PillTextStyle,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
        )
    }
}

@Composable
private fun DrawerTogglePill(
    open: Boolean,
    compact: Boolean,
    count: Int,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (open) Color.White else CalendarWorkspaceStyle.PillTrackBg,
        animationSpec = tween(160),
        label = "drawer-toggle-bg",
    )
    val border by animateColorAsState(
        targetValue = if (open) CalendarWorkspaceStyle.FixedEventAccent.copy(alpha = .34f) else CalendarWorkspaceStyle.CardBorderTop,
        animationSpec = tween(160),
        label = "drawer-toggle-border",
    )
    val fg by animateColorAsState(
        targetValue = if (open) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.Muted,
        animationSpec = tween(160),
        label = "drawer-toggle-fg",
    )
    Row(
        modifier = Modifier
            .height(30.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp)
            .semantics { contentDescription = if (open) "收起任务抽屉" else "展开任务抽屉" }
            .testTag("schedule-drawer-toggle"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        CalendarDrawerGlyph(open = open, color = fg, modifier = Modifier.size(13.dp))
        if (!compact) {
            Text(
                text = "任务",
                style = CalendarWorkspaceStyle.SmallPillTextStyle,
                fontWeight = if (open) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
            )
        }
        if (count > 0) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (open) CalendarWorkspaceStyle.FixedEventTint else Color.White)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = count.toString(),
                    style = TextStyleStub,
                    color = fg,
                    maxLines = 1,
                )
            }
        }
    }
}

private val TextStyleStub = TextStyle(
    fontSize = 10.sp,
    fontWeight = FontWeight.SemiBold,
    fontFeatureSettings = "tnum",
)

@Composable
private fun WorkspaceFilterPill(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.CardSurface,
        animationSpec = tween(160),
        label = "ws-bg-$tag",
    )
    val border by animateColorAsState(
        targetValue = if (selected) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.CardBorderTop,
        animationSpec = tween(160),
        label = "ws-border-$tag",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) Color.White else CalendarWorkspaceStyle.Muted,
        animationSpec = tween(160),
        label = "ws-fg-$tag",
    )
    Box(
        modifier = Modifier
            .height(26.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = CalendarWorkspaceStyle.SmallPillTextStyle,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CalendarLegendStrip() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LegendDot(CalendarGlyphType.EVENT_DOT, CalendarWorkspaceStyle.FixedEventAccent, "固定")
        LegendDot(CalendarGlyphType.EVENT_DOT, CalendarWorkspaceStyle.SharedEventAccent, "共享")
        LegendDot(CalendarGlyphType.SESSION_PILL, CalendarWorkspaceStyle.WorkSessionAccent, "个人时段")
        LegendDot(CalendarGlyphType.DEADLINE_DIAMOND, CalendarWorkspaceStyle.Muted, "截止")
    }
}

@Composable
private fun LegendDot(type: CalendarGlyphType, color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CalendarKindGlyph(
            type = type,
            color = color,
            modifier = if (type == CalendarGlyphType.SESSION_PILL) Modifier.size(10.dp, 6.dp) else Modifier.size(6.dp),
        )
        Text(
            text = label,
            style = CalendarWorkspaceStyle.SmallPillTextStyle,
            color = CalendarWorkspaceStyle.Muted,
            maxLines = 1,
        )
    }
}

private fun formatHeaderDateLabels(scopeMode: CalendarScopeMode, anchorDate: String): Pair<String, String> {
    val year = anchorDate.substring(0, 4).toIntOrNull() ?: 2026
    val month = anchorDate.substring(5, 7).toIntOrNull() ?: 1
    val day = anchorDate.substring(8, 10).toIntOrNull() ?: 1
    return when (scopeMode) {
        CalendarScopeMode.DAY -> "${month}月${day}日" to fullWeekdayLabel(anchorDate)
        CalendarScopeMode.WEEK -> {
            val monday = CalendarDate.weekStartMonday(anchorDate)
            val sunday = CalendarDate.plusDays(monday, 6)
            val m1 = monday.substring(5, 7).toIntOrNull() ?: 1
            val d1 = monday.substring(8, 10).toIntOrNull() ?: 1
            val m2 = sunday.substring(5, 7).toIntOrNull() ?: 1
            val d2 = sunday.substring(8, 10).toIntOrNull() ?: 1
            "${year}年${month}月" to "$m1/$d1–$m2/$d2"
        }
    }
}
