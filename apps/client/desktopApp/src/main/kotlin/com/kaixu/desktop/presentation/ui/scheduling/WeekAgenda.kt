package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.usecase.scheduling.WeeklyPlan
import java.time.LocalDate

internal data class DisplayBlock(
    val start: Long, val end: Long, val title: String, val slot: WorkSession?, val draft: Boolean, val color: Color,
) {
    val minutes get() = (end - start) / MINUTE_MS
    fun startMinute(midnight: Long) = Math.floorDiv(start - midnight, MINUTE_MS).toInt()
    fun endMinute(midnight: Long) = -Math.floorDiv(midnight - end, MINUTE_MS).toInt()
    fun time(day: LocalDate): String {
        val from = if (start < day.atMinute(0)) "前日" else millisToClock(start)
        val until = when {
            end > day.atMinute(1440) -> "次日"
            end == day.atMinute(1440) -> "24:00"
            else -> millisToClock(end)
        }
        return "$from – $until"
    }
}

@Composable
internal fun WeekTimeline(
    plan: WeeklyPlan, tasks: List<Task>, focused: String?, active: String?, problems: Map<String, String>,
    modifier: Modifier, select: (WorkSession?) -> Unit, editTime: (WorkSession) -> Unit, edit: (WorkSession, WorkSession?) -> Unit,
) {
    val p = currentKaiXuPalette
    val dates = remember(plan.rules) { plan.rules.dates.map(LocalDate::parse) }
    val blocks = remember(plan, tasks, problems, p) {
        val draft = plan.proposed.mapTo(hashSetOf()) { it.id }
        val byTask = tasks.withIndex().associateBy { it.value.id }
        val all = plan.input.events.map { DisplayBlock(it.startsAt, it.endsAt, it.title, null, false, p.muted) } +
            plan.visible.map { slot ->
                val task = byTask[slot.taskId]
                val color = when {
                    slot.id in problems -> p.liveAccent
                    slot.id !in draft -> p.muted
                    else -> weekColor(task?.index ?: 0)
                }
                DisplayBlock(slot.startsAt, slot.endsAt, task?.value?.title ?: "已有安排", slot, slot.id in draft, color)
            }
        dates.associateWith { day ->
            val start = day.atMinute(0)
            val end = day.atMinute(1440)
            all.filter { it.start < end && it.end > start }.sortedBy { it.start }
        }
    }
    var grid by remember { mutableStateOf(false) }
    var day by remember(dates) {
        mutableStateOf(dates.firstOrNull { d -> blocks.getValue(d).any { it.draft } }
            ?: dayOf(plan.input.now).takeIf { it in dates } ?: dates.first())
    }
    val target = if (active != null) plan.visible.find { it.id == active } else null
    LaunchedEffect(target?.startsAt, active, focused) {
        if (target != null) {
            dayOf(target.startsAt).takeIf { it in dates }?.let { day = it }
        } else if (focused != null && blocks.getValue(day).none { it.slot?.taskId == focused }) {
            dates.firstOrNull { date -> blocks.getValue(date).any { it.slot?.taskId == focused } }?.let { day = it }
        }
    }
    Column(modifier.fillMaxWidth().testTag("week-timeline")) {
        if (grid) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("短时段已展开，拖动以 5 分钟为单位", color = p.muted, fontSize = 13.sp)
                Spacer(Modifier.weight(1f))
                DesktopPillButton("返回日程", { grid = false }, Modifier.testTag("week-agenda"), DesktopPillTone.SOFT)
            }
            WeekGrid(plan, dates, blocks, focused, active, Modifier.weight(1f), select, edit)
        } else {
            DayStrip(dates, blocks, day, plan, focused) {
                if (day != it && active != null) select(null)
                day = it
            }
            Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${day.monthValue} 月 ${day.dayOfMonth} 日  ${day.weekday()}", fontSize = 18.sp, color = p.ink, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                DesktopPillButton("周课表 · 拖动调整", { grid = true }, Modifier.testTag("week-drag"))
            }
            HorizontalDivider(color = p.muted.copy(alpha = .14f))
            key(day) {
                DayAgenda(day, blocks.getValue(day), focused, active, plan.rules.windows(day.toString()).isEmpty(), select, editTime)
            }
        }
    }
}

// Count time for selected tasks, keeping earlier bookings muted and excluding fixed events.
@Composable
private fun DayStrip(
    dates: List<LocalDate>, blocks: Map<LocalDate, List<DisplayBlock>>, day: LocalDate, plan: WeeklyPlan,
    focused: String?, choose: (LocalDate) -> Unit,
) {
    val p = currentKaiXuPalette
    val daily = remember(blocks, plan.input.tasks) {
        val included = plan.input.tasks.mapTo(hashSetOf()) { it.id }
        blocks.mapValues { (date, items) -> items.filter { it.slot?.taskId in included }.groupBy { it.slot?.taskId to it.draft }
            .mapValues { (_, parts) ->
                parts.first().color to parts.sumOf {
                    (minOf(it.end, date.atMinute(1440)) - maxOf(it.start, date.atMinute(0))) / MINUTE_MS
                }
            }
        }
    }
    val max = daily.values.maxOf { parts -> parts.values.sumOf { it.second } }.coerceAtLeast(1)
    val scroll = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val width = with(density) { (constraints.maxWidth / dates.size).toDp().coerceIn(67.dp, 138.dp) }
        LaunchedEffect(day, width) {
            val left = with(density) { (width * dates.indexOf(day)).roundToPx() }
            val right = with(density) { left + width.roundToPx() - maxWidth.roundToPx() }
            scroll.scrollTo(scroll.value.coerceIn(right, left))
        }
        Row(Modifier.horizontalScroll(scroll).padding(bottom = 6.dp)) {
            dates.forEach { date ->
                val chosen = day == date
                val parts = daily.getValue(date)
                val minutes = parts.values.sumOf { it.second }
                val rest = plan.rules.windows(date.toString()).isEmpty()
                val ink = if (chosen) p.primary else if (rest) p.muted else p.ink
                val compact = width < 86.dp
                Column(Modifier.width(width).padding(horizontal = 2.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (chosen) p.primary.copy(alpha = .085f) else Color.Transparent)
                    .testTag("week-day-$date").semantics { selected = chosen }
                    .pointerHoverIcon(PointerIcon.Hand).clickable { choose(date) }
                    .padding(horizontal = if (compact) 5.dp else 10.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (date == dayOf(plan.input.now)) "今天" else date.weekday(), color = if (chosen) ink else p.muted, fontSize = 12.sp)
                    Text(date.dayOfMonth.toString(), color = ink, fontWeight = FontWeight.Bold, fontSize = 21.sp)
                    Row(Modifier.padding(vertical = 9.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                        .background(p.muted.copy(alpha = .11f))) {
                        parts.forEach { (task, part) ->
                            val (color, length) = part
                            if (length > 0) Spacer(Modifier.weight(length.toFloat()).fillMaxHeight()
                                .background(if (focused == null || focused == task.first) color else color.copy(alpha = .24f)))
                        }
                        if (max > minutes) Spacer(Modifier.weight((max - minutes).toFloat()))
                    }
                    val caption = when {
                        minutes == 0L -> if (rest) "休息" else "—"
                        compact -> "${minutes}分"
                        else -> durationLabel(minutes)
                    }
                    Text(caption, color = if (chosen) ink else p.muted, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
        if (scroll.maxValue > 0) HorizontalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.BottomStart))
    }
}

@Composable
private fun DayAgenda(
    day: LocalDate, items: List<DisplayBlock>, focused: String?, active: String?, rest: Boolean,
    select: (WorkSession) -> Unit, editTime: (WorkSession) -> Unit,
) {
    val p = currentKaiXuPalette
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize().testTag("week-agenda-$day")) {
        if (items.isEmpty()) Text(if (rest) "当天休息" else "当天没有安排", Modifier.align(Alignment.Center), color = p.muted)
        Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 8.dp, top = 4.dp)) {
            items.forEach { block ->
                val slot = block.slot
                val selected = slot != null && slot.id == active
                val muted = !block.draft || focused != null && focused != slot?.taskId
                val color = block.color
                val action = if (slot == null) Modifier else Modifier.testTag("bar-${slot.id}")
                    .pointerHoverIcon(PointerIcon.Hand).clickable { select(slot) }
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (selected) color.copy(alpha = .08f) else Color.Transparent)
                    .then(action).heightIn(min = 56.dp).padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(block.time(day), Modifier.width(118.dp), color = if (muted) p.muted else p.ink, fontSize = 14.sp)
                    Spacer(Modifier.size(4.dp, 25.dp).background(color, RoundedCornerShape(3.dp)))
                    Text(block.title, Modifier.weight(1f).padding(horizontal = 13.dp), fontSize = 15.sp, lineHeight = 21.sp,
                        color = if (muted) p.muted else p.ink, fontWeight = FontWeight.SemiBold)
                    if (slot != null && block.draft && !slot.isLocked) {
                        DesktopPillButton("改时间", { editTime(slot) }, Modifier.testTag("time-${slot.id}"),
                            tone = DesktopPillTone.GHOST, padding = PaddingValues(horizontal = 8.dp, vertical = 5.dp))
                    } else {
                        val status = when {
                            slot == null -> "固定日程"
                            slot.isLocked -> "已锁定"
                            else -> "已安排"
                        }
                        Text(status, color = p.muted, fontSize = 12.sp)
                    }
                    Box(Modifier.width(84.dp), contentAlignment = Alignment.CenterEnd) {
                        Text(durationLabel(block.minutes), color = p.muted, fontSize = 13.sp)
                    }
                }
            }
        }
        if (scroll.maxValue > 0) VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd))
    }
}
