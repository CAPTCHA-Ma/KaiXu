package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.core.platform.CalendarDate
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.home.MiniMonthCalendar
import com.kaixu.desktop.presentation.ui.records.*
import com.kaixu.domain.usecase.scheduling.WorkSessionSlot
import com.kaixu.domain.usecase.scheduling.WorkSessionSuggestions
import java.time.LocalDate
import kotlin.math.roundToInt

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
        RecordCompactInput("", active.note, { planner.edit(active.copy(note = it)) },
            "第 ${planner.index + 1} 段的个人备注（选填）", enabled, Modifier.fillMaxWidth(), "plan-note")
    }
}

@Composable
private fun WeekStrip(planner: SessionPlanner, today: LocalDate, gaps: List<WorkSessionSlot>, enabled: Boolean) {
    val palette = currentKaiXuPalette
    val current = planner.active.date
    var monthOpen by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("第 ${planner.index + 1} 段", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = palette.ink)
        DesktopPillButton("${current.year} 年 ${current.monthValue} 月  ▾", { monthOpen = true },
            Modifier.testTag("plan-month"), enabled = enabled)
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
            val drafts = planner.parts.count { it.date == day && it.slot != null }
            DesktopSubSurface(
                Modifier.weight(1f).testTag("plan-day-$day")
                    .semantics { selected = active; contentDescription = "$day，$drafts 段草稿" }
                    .desktopInteractive(interaction, enabled, Role.RadioButton) { planner.move(day) },
                backgroundColor = when {
                    active -> palette.primary
                    hovered -> palette.primarySoft
                    else -> DesktopSurfaceTokens.SubCardBg
                },
                borderColor = if (active) palette.primary else DesktopSurfaceTokens.SubCardBorder,
            ) {
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(label, fontSize = 11.sp, color = if (active) Color.White else palette.muted)
                    Text(day.dayOfMonth.toString(), fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        color = if (active) Color.White else if (free) palette.ink else palette.subtle)
                    Row(Modifier.height(4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        repeat(drafts.coerceAtMost(4)) {
                            Box(Modifier.size(4.dp).background(if (active) Color.White else palette.sessionAccent, CircleShape))
                        }
                    }
                }
            }
        }
    }
    if (monthOpen) {
        var month by remember { mutableStateOf(current.withDayOfMonth(1)) }
        RecordModalShell(title = "选择开始日期", onDismiss = { monthOpen = false }) {
            MiniMonthCalendar(month.year, month.monthValue, current.toString(), today.toString(),
                onPrevMonth = { if (month.year > 1 || month.monthValue > 1) month = month.minusMonths(1) },
                onNextMonth = { if (month.year < 9999 || month.monthValue < 12) month = month.plusMonths(1) },
                tagPrefix = "plan", onSelectDate = { planner.move(LocalDate.parse(it)); monthOpen = false })
            DesktopPillButton("返回", { monthOpen = false })
        }
    }
}

@Composable
private fun DayTimeline(planner: SessionPlanner, suggestions: WorkSessionSuggestions, enabled: Boolean) {
    val palette = currentKaiXuPalette
    val part = planner.active
    val slot = part.slot
    val date = part.date.toString()
    val opening = RecordZone.atLocalDateTimeMillis(date, 8 * 3_600_000L)
    val closing = RecordZone.atLocalDateTimeMillis(date, 22 * 3_600_000L)
    val fullDay = planner.period != PlanPeriod.USUAL || slot != null && (slot.startsAt < opening || slot.endsAt > closing)
    val hours = if (fullDay) 0..24 else 8..22
    val start = if (fullDay) RecordZone.startOfDayMillis(date) else opening
    val end = if (fullDay) RecordZone.startOfDayMillis(CalendarDate.plusDays(date, 1)) else closing
    val busy = remember(start, end, suggestions) { suggestions.occupied.filter { it.startsAt < end && start < it.endsAt } }
    val duration = (part.minutes ?: 60) * MINUTE_MS
    var drag by remember(part.id, date) { mutableStateOf<WorkSessionSlot?>(null) }
    var hover by remember(part.id, start, end, enabled) { mutableStateOf<Long?>(null) }
    val step = 5 * MINUTE_MS
    fun time(x: Float, width: Int): Long {
        val n = ((end - start) / step * (x / width).coerceIn(0f, 1f)).roundToInt()
        return start + n * step
    }
    val busyColor = palette.muted.copy(alpha = .65f)
    val range = planner.window
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val hint = drag?.let { RecordTimeFormatter.formatClockRange(it.startsAt, it.endsAt) + "   ${it.minutes} 分钟" }
                ?: hover?.let {
                    val preview = WorkSessionSlot(it, it + duration)
                    val suffix = when {
                        planner.remainingDrafts.any(preview::overlaps) -> "与其他段重叠"
                        busy.any(preview::overlaps) -> "与日程重叠"
                        else -> "单击移动，拖动框选"
                    }
                    RecordTimeFormatter.formatClockRange(preview.startsAt, preview.endsAt) + "  ·  " + suffix
                }
            val instruction = if (planner.period == PlanPeriod.CUSTOM)
                "自定 ${minuteToClock(range.startMinute)}–${endClock(range.endMinute)}  ·  拖动框选" else "单击移动开始时间，拖动框选时段"
            Text(hint ?: instruction, Modifier.weight(1f).testTag("plan-timeline-hint"),
                color = if (hint == null) palette.muted else palette.primary, fontSize = 12.sp)
            for ((label, color) in listOf("已有日程" to busyColor, "其他段" to palette.primary, "当前段" to palette.sessionAccent)) {
                DesktopRecordGlyph(DesktopRecordGlyphKind.SESSION_PILL, color, modifier = Modifier.size(12.dp))
                Text(label, color = palette.muted, fontSize = 11.sp)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(34.dp).testTag("plan-timeline")
            .semantics {
                contentDescription = "$date，${hours.first} 点到 ${hours.last} 点，已有 ${busy.size} 项安排，可在下方输入准确时间"
            }
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .pointerInput(start, end, part.id, enabled) {
                if (enabled) awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Exit -> hover = null
                            PointerEventType.Enter, PointerEventType.Move -> event.changes.firstOrNull()?.let {
                                hover = time(it.position.x, size.width).coerceAtMost(end - step)
                            }
                        }
                    }
                }
            }
            .pointerInput(start, end, duration, enabled) {
                if (enabled) detectTapGestures { point ->
                    val at = time(point.x, size.width).coerceAtMost(end - step)
                    planner.choose(WorkSessionSlot(at, at + duration))
                }
            }
            .pointerInput(start, end, part.id, enabled) {
                var anchor = start
                if (enabled) detectDragGestures(
                    onDragStart = { anchor = time(it.x, size.width) },
                    onDragCancel = { drag = null },
                    onDragEnd = { drag?.let(planner::choose); drag = null },
                ) { event, _ ->
                    event.consume()
                    val at = time(event.position.x, size.width)
                    drag = if (at == anchor) null else WorkSessionSlot(minOf(at, anchor), maxOf(at, anchor))
                }
            }) {
            fun x(time: Long) = (time.coerceIn(start, end) - start).toFloat() / (end - start) * size.width
            fun block(from: Long, until: Long, color: Color, height: Float) {
                val width = x(until) - x(from)
                if (width > 0f) drawRoundRect(color, Offset(x(from), center.y - height / 2),
                    Size(width.coerceAtLeast(2.dp.toPx()), height), CornerRadius(4.dp.toPx()))
            }
            block(start, end, DesktopSurfaceTokens.PillTrackBg, 16.dp.toPx())
            if (planner.period != PlanPeriod.USUAL && planner.period != PlanPeriod.ALL) {
                block(part.date.atMinute(range.startMinute), part.date.atMinute(range.endMinute), palette.primaryBorder, 16.dp.toPx())
            }
            val hourCount = hours.last - hours.first
            for (hour in 1 until hourCount) {
                val position = size.width * hour / hourCount
                drawLine(Color.White, Offset(position, center.y - 8.dp.toPx()),
                    Offset(position, center.y + 8.dp.toPx()), 1.dp.toPx())
            }
            busy.forEach { block(it.startsAt, it.endsAt, busyColor, 16.dp.toPx()) }
            planner.remainingDrafts.forEach { block(it.startsAt, it.endsAt, palette.primary, 20.dp.toPx()) }
            (drag ?: slot)?.let { block(it.startsAt, it.endsAt, palette.sessionAccent, 24.dp.toPx()) }
            if (drag == null) hover?.let {
                val target = x(it)
                drawLine(palette.ink, Offset(target, 0f), Offset(target, size.height), 1.dp.toPx())
            }
            if (suggestions.nowMillis in start until end) {
                val now = x(suggestions.nowMillis)
                drawLine(palette.liveAccent, Offset(now, 4.dp.toPx()), Offset(now, size.height - 4.dp.toPx()), 1.dp.toPx())
                drawCircle(palette.liveAccent, 2.5.dp.toPx(), Offset(now, 4.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (hour in hours step (if (fullDay) 3 else 2)) {
                Text(hour.toString().padStart(2, '0') + ":00", fontSize = 11.sp, color = palette.muted)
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
        Modifier.size(26.dp).background(if (hovered) palette.primarySoft else DesktopSurfaceTokens.SubCardBg, CircleShape)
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
    val part = planner.active
    val minutes = part.minutes
    var editingWindow by remember { mutableStateOf(false) }
    if (editingWindow) CustomWindowDialog(planner) { editingWindow = false }
    val options = remember(gaps, minutes, part.date) {
        gaps.filter { minutes != null && it.minutes >= minutes }
            .sortedBy { dayOf(it.startsAt) != part.date }
    }
    var page by remember(options, part.id) { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("可用空档  ${options.size}", Modifier.weight(1f), fontSize = 14.sp, color = palette.ink, fontWeight = FontWeight.SemiBold)
            RecordOptionChipRow(PlanPeriod.entries.map { it to it.label }, planner.period,
                onSelect = { if (it == PlanPeriod.CUSTOM) editingWindow = true else planner.filter(it) },
                enabled = enabled, tagPrefix = "plan-period")
            StepArrow(false, "plan-earlier", "上一组空档", enabled && page > 0) { page-- }
            StepArrow(true, "plan-more", "下一组空档", enabled && (page + 1) * 3 < options.size) { page++ }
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
                    DesktopSubSurface(Modifier.weight(1f).testTag("plan-choice-$i").semantics { selected = selectedGap }
                        .desktopInteractive(interaction, enabled, Role.RadioButton) { planner.choose(range) },
                        backgroundColor = if (selectedGap) palette.primarySoft else if (hovered) DesktopSurfaceTokens.SubCardHoverBg else Color.White,
                        borderColor = if (selectedGap) palette.primary else DesktopSurfaceTokens.NeutralBorder) {
                        Column(Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            val until = if (dayOf(gap.endsAt) != day) "24:00" else RecordTimeFormatter.formatClock(gap.endsAt)
                            Text("$label  ·  空至 $until", fontSize = 11.sp,
                                color = if (selectedGap) palette.primary else palette.muted)
                            Text(RecordTimeFormatter.formatClockRange(range.startsAt, range.endsAt),
                                fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                color = if (selectedGap) palette.primaryDeep else palette.ink)
                        }
                    }
                }
            }
        }
    }
}
