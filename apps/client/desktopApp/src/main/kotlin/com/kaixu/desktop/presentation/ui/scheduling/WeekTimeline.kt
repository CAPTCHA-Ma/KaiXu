package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.usecase.scheduling.*
import java.time.LocalDate
import kotlin.math.roundToInt

private val colors = listOf(Color(0xFF284BDE), Color(0xFF008266), Color(0xFF7844BD), Color(0xFFB85417))
internal fun weekColor(index: Int) = colors[index.coerceAtLeast(0) % colors.size]
private fun stamp(ms: Long) = "${dayOf(ms)}  ${millisToClock(ms)}"
private fun period(s: WorkSession) = stamp(s.startsAt) + " – " +
    if (dayOf(s.startsAt) == dayOf(s.endsAt)) millisToClock(s.endsAt) else stamp(s.endsAt)

@Composable
internal fun WeekTimeline(
    plan: WeeklyPlan, tasks: List<Task>, focused: String?, active: String?, problems: Map<String, String>,
    modifier: Modifier, select: (WorkSession) -> Unit, edit: (WorkSession, WorkSession?) -> Unit,
) {
    val p = currentKaiXuPalette
    val days = plan.rules.dates
    val visible = remember(plan) { plan.visible }
    var expanded by remember { mutableStateOf<String?>(null) }
    val from = plan.rules.from
    val until = plan.rules.until
    val span = until - from
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 80.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            (0..4).forEach { Text(endClock(from + span * it / 4), color = p.muted, fontSize = 11.sp) }
        }
        LazyColumn(Modifier.fillMaxSize().testTag("week-timeline")) {
            items(days) { date ->
                val day = LocalDate.parse(date)
                val window = plan.rules.window(date, plan.zone)
                val start = day.atMinute(0)
                val end = day.atMinute(1440)
                val slots = visible.filter { it.startsAt < end && it.endsAt > start }
                val events = plan.input.events.filter { it.startsAt < end && it.endsAt > start }
                val toggle = { expanded = if (expanded == date) null else date }
                Row(Modifier.fillMaxWidth().height(62.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(80.dp).clickable(onClick = toggle)) {
                        val total = slots.filter { it in plan.proposed }.sumOf { (it.endsAt - it.startsAt) / MINUTE_MS }
                        Text("${day.monthValue}/${day.dayOfMonth}  周${"一二三四五六日"[day.dayOfWeek.value - 1]}",
                            color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (total == 0L) "—" else "$total 分", color = p.muted, fontSize = 11.sp)
                    }
                    BoxWithConstraints(Modifier.weight(1f).height(36.dp)
                        .background(p.muted.copy(alpha = .07f), RoundedCornerShape(8.dp)).clickable(onClick = toggle)) {
                        val width = maxWidth
                        val pixels = constraints.maxWidth
                        fun fraction(t: Long) = ((t - window.start).toFloat() / (window.end - window.start)).coerceIn(0f, 1f)
                        fun range(a: Long, b: Long): Modifier = Modifier.offset(x = width * fraction(a))
                            .width((width * (fraction(b) - fraction(a))).coerceAtLeast(3.dp)).fillMaxHeight()
                        for (n in 1..3) Box(Modifier.offset(x = width * (n / 4f)).width(1.dp).fillMaxHeight()
                            .background(p.muted.copy(alpha = .12f)))
                        events.filter { it.startsAt < window.end && it.endsAt > window.start }.forEach { event ->
                            Box(range(event.startsAt, event.endsAt).background(p.muted.copy(alpha = .19f),
                                RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                                Text(event.title, color = p.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        slots.filter { it.startsAt < window.end && it.endsAt > window.start }.forEach { slot ->
                            key(slot.id) {
                                val isNew = slot in plan.proposed
                                val tint = when {
                                    slot.id in problems -> p.liveAccent
                                    !isNew -> p.muted
                                    else -> weekColor(tasks.indexOfFirst { it.id == slot.taskId })
                                }
                                val dim = focused != null && slot.taskId != focused
                                val alpha = if (dim) .17f else 1f
                                var drag by remember { mutableFloatStateOf(0f) }
                                val shape = RoundedCornerShape(6.dp)
                                val gesture = if (!isNew || slot.isLocked) Modifier else
                                    Modifier.pointerInput(slot, plan, pixels) {
                                        detectDragGestures(onDragStart = { select(slot) },
                                            onDragCancel = { drag = 0f }, onDragEnd = {
                                                val shift = (drag * span / pixels / 5).roundToInt() * 5 * MINUTE_MS
                                                drag = 0f
                                                edit(slot, slot.copy(startsAt = slot.startsAt + shift, endsAt = slot.endsAt + shift))
                                            }) { change, amount -> change.consume(); drag += amount.x }
                                    }
                                Box(range(slot.startsAt, slot.endsAt).offset { IntOffset(drag.roundToInt(), 0) }
                                    .testTag("bar-${slot.id}").then(gesture).clickable { select(slot) }
                                    .background(tint.copy(alpha = alpha), shape)
                                    .then(if (active == slot.id) Modifier.border(2.dp, p.ink, shape) else Modifier),
                                    contentAlignment = Alignment.Center) {
                                    val length = (slot.endsAt - slot.startsAt) / MINUTE_MS
                                    val label = when {
                                        slot.isLocked -> "锁"
                                        width.value * length / span >= 35 -> millisToClock(slot.startsAt)
                                        else -> ""
                                    }
                                    Text(label, color = if (dim) p.ink else Color.White, fontSize = 11.sp,
                                        maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
                if (expanded == date) {
                    events.forEach {
                        Text("${millisToClock(it.startsAt)} – ${millisToClock(it.endsAt)}   ${it.title}",
                            Modifier.padding(start = 80.dp, bottom = 6.dp), color = p.muted, fontSize = 13.sp)
                    }
                    slots.forEach { slot ->
                        val title = tasks.find { it.id == slot.taskId }?.title ?: "已有安排"
                        Text("${millisToClock(slot.startsAt)} – ${millisToClock(slot.endsAt)}   $title",
                            Modifier.fillMaxWidth().clickable { select(slot) }.padding(start = 80.dp, bottom = 8.dp),
                            color = p.primary, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun WeekInspector(
    plan: WeeklyPlan, slot: WorkSession, tasks: List<Task>, problem: String?, busy: Boolean,
    edit: (WorkSession, WorkSession?) -> Unit,
) {
    val p = currentKaiXuPalette
    val task = tasks.find { it.id == slot.taskId }
    val stage = task?.stages?.find { it.id == slot.stageId }
    val original = plan.input.sessions.find { it.id == slot.id }
    val editable = slot.taskId in plan.input.tasks.map { it.id } && slot.startsAt >= plan.input.now &&
        slot.status == WorkSessionStatus.PLANNED && slot.detachedAt == null
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(listOfNotNull(task?.title ?: "已有安排", stage?.name, period(slot)).joinToString("   ·   "),
            color = p.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        if (problem != null) Text(problem, color = p.liveAccent, fontSize = 12.sp)
        if (editable) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DesktopPillButton(if (slot.isLocked) "解锁" else "锁定", { edit(slot, slot.copy(isLocked = !slot.isLocked)) },
                Modifier.testTag("week-lock"), enabled = !busy)
            if (!slot.isLocked) {
                fun shift(minutes: Int) {
                    val delta = minutes * MINUTE_MS
                    edit(slot, slot.copy(startsAt = slot.startsAt + delta, endsAt = slot.endsAt + delta))
                }
                listOf(-1440 to "前一天", -5 to "提前 5 分", 5 to "推后 5 分", 1440 to "后一天").forEach { (n, text) ->
                    DesktopPillButton(text, { shift(n) }, enabled = !busy)
                }
                for (delta in listOf(-5, 5)) DesktopPillButton(if (delta < 0) "缩短" else "延长", {
                    edit(slot, slot.copy(endsAt = slot.endsAt + delta * MINUTE_MS))
                }, enabled = !busy && slot.endsAt + delta * MINUTE_MS > slot.startsAt)
                DesktopPillButton(if (original != null) "移除原计划" else "移除", { edit(slot, null) }, enabled = !busy)
            }
        }
    }
}

@Composable
internal fun WeekDiff(changes: List<WeekChange>, tasks: List<Task>, modifier: Modifier) {
    val p = currentKaiXuPalette
    var filter by remember(changes) { mutableStateOf<String?>(null) }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopPillButton("全部 ${changes.size}", { filter = null })
            tasks.forEach { task ->
                if (changes.any { it.session.taskId == task.id }) DesktopPillButton(task.title, { filter = task.id },
                    tone = if (filter == task.id) DesktopPillTone.PRIMARY else DesktopPillTone.SECONDARY)
            }
        }
        LazyColumn {
            changes.filter { filter == null || it.session.taskId == filter }.groupBy { dayOf(it.session.startsAt) }
                .forEach { (date, rows) ->
                    item { Text(date.toString(), Modifier.padding(top = 16.dp, bottom = 6.dp), color = p.muted, fontSize = 13.sp) }
                    items(rows) { item ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(item.label, Modifier.width(62.dp), color = if (item.after == null) p.liveAccent else p.primary,
                                fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text(tasks.find { it.id == item.session.taskId }?.title ?: "已有安排", Modifier.weight(1f), color = p.ink)
                            val old = item.before
                            val next = item.after
                            if (old != null && old != next) {
                                Text(period(old).removeRange(0, 5), color = p.muted, fontSize = 13.sp)
                                if (next != null) Text("   →   ", color = p.muted)
                            }
                            if (next != null) Text(period(next).removeRange(0, 5) + if (next.isLocked) "   已锁定" else "",
                                color = p.ink, fontSize = 14.sp)
                        }
                    }
                }
        }
    }
}
