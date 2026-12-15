package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.home.MiniMonthCalendar
import com.kaixu.desktop.presentation.ui.records.*
import com.kaixu.domain.usecase.scheduling.WorkSessionSlot
import com.kaixu.domain.usecase.scheduling.WorkSessionSuggestions
import java.time.LocalDate

@Composable
internal fun SlotPicker(planner: SessionPlanner, data: WorkSessionSuggestions, enabled: Boolean) {
    val today = dayOf(data.nowMillis)
    val active = planner.active
    val gaps = remember(data, planner.window, planner.remainingDrafts) { planner.gaps(data) }
    WeekStrip(planner, today, gaps, enabled)
    DayTimeline(planner, data, enabled)
    key(active.id) { TimeControls(planner, enabled) }
    GapChoices(planner, today, gaps, enabled)
    key(active.id) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("个人备注", fontSize = 12.sp, color = currentKaiXuPalette.muted)
            RecordCompactInput("", active.note, { planner.edit(active.copy(note = it)) },
                "为这段时间添加备注（选填）", enabled, Modifier.weight(1f), "plan-note")
        }
    }
}

@Composable
private fun WeekStrip(planner: SessionPlanner, today: LocalDate, gaps: List<WorkSessionSlot>, enabled: Boolean) {
    val palette = currentKaiXuPalette
    val current = planner.active.date
    var monthOpen by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("${current.year} 年 ${current.monthValue} 月  ▾", Modifier.testTag("plan-month")
            .desktopInteractive(remember { MutableInteractionSource() }, enabled) { monthOpen = !monthOpen }
            .padding(vertical = 4.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = palette.ink)
        Spacer(Modifier.weight(1f))
        DesktopPillButton("今天", { planner.move(today) }, Modifier.testTag("plan-today"),
            DesktopPillTone.GHOST, enabled = enabled)
        StepArrow(false, "plan-prev-week", "前移一周", enabled) { planner.move(current.minusWeeks(1)) }
        StepArrow(true, "plan-next-week", "后移一周", enabled) { planner.move(current.plusWeeks(1)) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(7) { i ->
            val day = planner.page.plusDays(i.toLong())
            val active = day == current
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            val free = gaps.any { dayOf(it.startsAt) == day && it.minutes >= (planner.active.minutes ?: 1) }
            val label = when (day) {
                today -> "今天"
                today.plusDays(1) -> "明天"
                else -> RecordTimeFormatter.weekdayLabel(day.toString())
            }
            val drafts = planner.parts.count { it.date == day && it.slot != null && it.id != planner.active.id }
            Column(Modifier.weight(1f).testTag("plan-day-$day")
                .semantics { selected = active; contentDescription = "$day，另有 $drafts 段草稿" }
                .desktopInteractive(interaction, enabled, Role.RadioButton) { planner.move(day) }
                .background(if (hovered) DesktopSurfaceTokens.SubCardBg else Color.Transparent, RoundedCornerShape(12.dp)),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(label, fontSize = 12.sp, color = if (active) palette.primary else palette.muted)
                Box(Modifier.size(32.dp).background(if (active) palette.primary else Color.Transparent, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Text(day.dayOfMonth.toString(), fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                        color = if (active) palette.onPrimary else if (free) palette.ink else palette.subtle)
                }
                Row(Modifier.height(4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    repeat(drafts.coerceAtMost(4)) { Box(Modifier.size(4.dp).background(palette.sessionAccent, CircleShape)) }
                }
            }
        }
    }
    AnimatedVisibility(
        visible = monthOpen,
        enter = fadeIn(tween(140)) + expandVertically(tween(150)),
        exit = fadeOut(tween(110)) + shrinkVertically(tween(120)),
    ) {
        var month by remember(current) { mutableStateOf(current.withDayOfMonth(1)) }
        DesktopSubSurface(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MiniMonthCalendar(
                    year = month.year,
                    month = month.monthValue,
                    selectedDate = current.toString(),
                    today = today.toString(),
                    onPrevMonth = { if (month.year > 1 || month.monthValue > 1) month = month.minusMonths(1) },
                    onNextMonth = { if (month.year < 9999 || month.monthValue < 12) month = month.plusMonths(1) },
                    tagPrefix = "plan",
                    onSelectDate = {
                        planner.move(LocalDate.parse(it))
                        monthOpen = false
                    },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    DesktopPillButton("返回", { monthOpen = false }, tone = DesktopPillTone.GHOST,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun StepArrow(forward: Boolean, tag: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    val palette = currentKaiXuPalette
    val action = remember { MutableInteractionSource() }
    val hovered by action.collectIsHoveredAsState()
    Box(
        Modifier.size(26.dp).background(if (hovered) palette.primarySoft else Color.Transparent, CircleShape)
            .testTag(tag)
            .semantics { contentDescription = label }
            .desktopInteractive(action, enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        CalendarChevronGlyph(forward, if (enabled) palette.muted else palette.subtle.copy(alpha = .5f), Modifier.size(12.dp))
    }
}

@Composable
private fun GapChoices(planner: SessionPlanner, today: LocalDate, gaps: List<WorkSessionSlot>, enabled: Boolean) {
    val palette = currentKaiXuPalette
    val part = planner.displayed
    val minutes = part.minutes
    var editingWindow by remember { mutableStateOf(false) }
    val options = remember(gaps, minutes, part.date) {
        gaps.filter { minutes != null && it.minutes >= minutes }
            .sortedBy { dayOf(it.startsAt) != part.date }
    }
    var page by remember(options, part.id) { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("可用空档  ${options.size}", Modifier.weight(1f), fontSize = 14.sp, color = palette.ink, fontWeight = FontWeight.SemiBold)
            PlanPeriod.entries.forEach { period ->
                val active = planner.period == period
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                Column(Modifier.testTag("plan-period-$period").semantics { selected = active }
                    .desktopInteractive(interaction, enabled, Role.RadioButton) {
                        if (period == PlanPeriod.CUSTOM) {
                            editingWindow = !editingWindow
                        } else {
                            editingWindow = false
                            planner.filter(period)
                        }
                    }.padding(horizontal = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(period.label, Modifier.padding(vertical = 5.dp), fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active || hovered) palette.primary else palette.muted)
                    Box(Modifier.size(18.dp, 2.dp).background(if (active) palette.primary else Color.Transparent, CircleShape))
                }
            }
            StepArrow(false, "plan-earlier", "上一组空档", enabled && page > 0) { page-- }
            StepArrow(true, "plan-more", "下一组空档", enabled && (page + 1) * 3 < options.size) { page++ }
        }
        AnimatedVisibility(
            visible = editingWindow,
            enter = fadeIn(tween(140)) + expandVertically(tween(150)),
            exit = fadeOut(tween(110)) + shrinkVertically(tween(120)),
        ) {
            InlineCustomWindowPanel(planner) { editingWindow = false }
        }
        if (options.isEmpty() || minutes == null) {
            val longest = gaps.maxOfOrNull { it.minutes } ?: 0
            val hint = when {
                minutes == null -> "输入时长后即可匹配空档。"
                longest > 0 -> "最长空档为 $longest 分钟，可缩短时长或按空档拆分。"
                else -> "这 7 天没有符合条件的空档，可切换时段偏好、日期或手动安排。"
            }
            Text(hint, color = palette.muted, fontSize = 13.sp, modifier = Modifier.testTag("plan-empty").padding(vertical = 12.dp))
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                options.drop(page * 3).take(3).forEachIndexed { i, gap ->
                    val current = part.slot?.takeIf { it.startsAt >= gap.startsAt && it.endsAt <= gap.endsAt }
                    val selectedGap = current != null
                    val interaction = remember { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    val day = dayOf(gap.startsAt)
                    val label = when (day) {
                        today -> "今天"
                        today.plusDays(1) -> "明天"
                        else -> "${day.monthValue} 月 ${day.dayOfMonth} 日"
                    }
                    val range = current ?: WorkSessionSlot(gap.startsAt, gap.startsAt + minutes * MINUTE_MS)
                    val background = when {
                        selectedGap -> palette.primarySoft
                        hovered -> DesktopSurfaceTokens.SubCardHoverBg
                        else -> DesktopSurfaceTokens.SubCardBg
                    }
                    Column(Modifier.weight(1f).testTag("plan-choice-$i").semantics { selected = selectedGap }
                        .desktopInteractive(interaction, enabled, Role.RadioButton) { planner.choose(range) }
                        .background(background, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(RecordTimeFormatter.formatClockRange(range.startsAt, range.endsAt),
                            fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                            color = if (selectedGap) palette.primaryDeep else palette.ink)
                        val until = if (dayOf(gap.endsAt) != day) "24:00" else RecordTimeFormatter.formatClock(gap.endsAt)
                        Text("$label  ·  空至 $until", fontSize = 11.sp, color = palette.muted)
                    }
                }
            }
        }
    }
}
