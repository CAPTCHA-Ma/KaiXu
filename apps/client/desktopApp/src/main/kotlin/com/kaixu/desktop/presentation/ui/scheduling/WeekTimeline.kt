package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.zIndex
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
internal fun period(s: WorkSession) = stamp(s.startsAt) + " – " +
    if (dayOf(s.startsAt) == dayOf(s.endsAt)) millisToClock(s.endsAt) else stamp(s.endsAt)

internal fun durationLabel(minutes: Long): String = when {
    minutes < 60 -> "${minutes}分"
    minutes % 60 == 0L -> "${minutes / 60}小时"
    else -> "${minutes / 60}小时${minutes % 60}分"
}

internal fun LocalDate.weekday() = "周" + "一二三四五六日"[dayOfWeek.value - 1]

@Composable
internal fun WeekTimeline(
    plan: WeeklyPlan, tasks: List<Task>, focused: String?, active: String?, problems: Map<String, String>,
    modifier: Modifier, select: (WorkSession) -> Unit, edit: (WorkSession, WorkSession?) -> Unit,
) {
    val p = currentKaiXuPalette
    val dates = remember(plan.rules) { plan.rules.dates.map(LocalDate::parse) }
    var zoom by remember(dates) { mutableStateOf<LocalDate?>(null) }
    val days = zoom?.let { listOf(it) } ?: dates
    val slots = remember(plan) { plan.visible }
    val draft = remember(plan) { plan.proposed.mapTo(hashSetOf()) { it.id } }
    val from = if (zoom != null) 0 else plan.rules.from
    val span = if (zoom != null) 1440 else plan.rules.until - from
    val line = p.muted.copy(alpha = .10f)
    val gutter = 48.dp
    val header = 60.dp
    val xScroll = rememberScrollState()
    val yScroll = rememberScrollState()
    val px = LocalDensity.current
    LaunchedEffect(zoom, plan.rules) {
        val minutes = if (zoom != null) plan.rules.from else 0
        yScroll.scrollTo(with(px) { (minutes.dp * 1.02f).roundToPx() })
    }
    BoxWithConstraints(modifier.fillMaxWidth().testTag("week-timeline")) {
        val col = ((maxWidth - gutter) / days.size).coerceAtLeast(87.dp)
        val grid = col * days.size
        val height = (maxHeight - header - 14.dp).coerceIn(span.dp * 1.02f, span.dp * 2.3f)
        val ticks = (from until (from + span) step when {
            span < 30 -> 5
            span < 120 -> 15
            span <= 240 -> 30
            else -> 60
        }).toList()
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(gutter)) {
                Box(Modifier.height(header).fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                    if (zoom != null) Text("全周", Modifier.clickable { zoom = null }.padding(4.dp),
                        color = p.primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Box(Modifier.weight(1f).clipToBounds()) {
                    Column(Modifier.offset { IntOffset(0, -yScroll.value) }.wrapContentHeight(Alignment.Top, unbounded = true)) {
                        Box(Modifier.height(height + 14.dp).width(gutter)) {
                            (ticks + (from + span)).forEach { t ->
                                if (t == from + span || height.value * (from + span - t) / span > 20)
                                    Text(endClock(t), Modifier.offset(y = height * ((t - from).toFloat() / span)),
                                        color = p.muted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).horizontalScroll(xScroll).width(grid)) {
                Row(Modifier.height(header)) {
                    days.forEach { day ->
                        val total = plan.proposed.filter { dayOf(it.startsAt) == day }.sumOf { (it.endsAt - it.startsAt) / MINUTE_MS }
                        val today = day == dayOf(plan.input.now)
                        Column(Modifier.width(col).fillMaxHeight().testTag("week-day-$day").clickable {
                            zoom = if (zoom == null) day else null
                        }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(day.weekday(), fontSize = 12.sp, color = p.muted)
                                Spacer(Modifier.width(5.dp))
                                Text(day.dayOfMonth.toString(), Modifier.background(if (today) p.primary else Color.Transparent,
                                    RoundedCornerShape(8.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                                    color = if (today) Color.White else p.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            }
                            Text(if (total == 0L) "—" else durationLabel(total), color = p.muted, fontSize = 11.sp)
                        }
                    }
                }
                Box(Modifier.weight(1f).verticalScroll(yScroll).padding(vertical = 7.dp).size(grid, height)) {
                    val density = LocalDensity.current
                    val cellPx = with(density) { col.toPx() }
                    val heightPx = with(density) { height.toPx() }
                    days.forEachIndexed { i, day ->
                        val x = col * i
                        val window = if (zoom == null) plan.rules.window(day.toString(), plan.zone) else WeekRange(day.atMinute(0), day.atMinute(1440))
                        fun y(time: Long) = height * ((time - window.start).toFloat() / (span * MINUTE_MS)).coerceIn(0f, 1f)
                        Box(Modifier.offset(x).size(col, height).background(if (day.dayOfWeek.value > 5)
                            p.muted.copy(alpha = .032f) else Color.Transparent))
                        Box(Modifier.offset(x).width(1.dp).height(height).background(line))
                        for (t in ticks + (from + span)) {
                            Box(Modifier.offset(x, height * ((t - from).toFloat() / span)).width(col).height(1.dp).background(line))
                        }
                        val events = plan.input.events.filter { it.startsAt < window.end && it.endsAt > window.start }
                        val sessions = slots.filter { it.startsAt < window.end && it.endsAt > window.start }
                        val blocks = (events.map { DisplayBlock(it.startsAt, it.endsAt, it.title, null) } +
                            sessions.map { slot -> DisplayBlock(slot.startsAt, slot.endsAt,
                                tasks.find { it.id == slot.taskId }?.title ?: "已有安排", slot) }).sortedBy { it.start }
                        blocks.withLanes().forEach { (block, lane, count) ->
                            val track = col / count
                            val top = y(block.start)
                            val h = (y(block.end) - top - 2.dp).coerceAtLeast(3.dp)
                            key(day, block) {
                                val slot = block.slot
                                val color = when {
                                    slot == null -> p.muted
                                    slot.id in problems -> p.liveAccent
                                    slot.id !in draft -> p.muted
                                    else -> weekColor(tasks.indexOfFirst { it.id == slot.taskId })
                                }
                                var dx by remember { mutableFloatStateOf(0f) }
                                var dy by remember { mutableFloatStateOf(0f) }
                                val shift = (dy * span / heightPx / 5).roundToInt() * 5
                                val dateShift = (dx / cellPx).roundToInt().coerceIn(-i, days.lastIndex - i)
                                val drag = if (slot == null || slot.id !in draft || slot.isLocked) Modifier
                                else Modifier.pointerInput(slot, plan, grid, height) {
                                    detectDragGestures(onDragCancel = { dx = 0f; dy = 0f }, onDragEnd = {
                                        val delta = ((dx / cellPx).roundToInt().coerceIn(-i, days.lastIndex - i) * 1440 +
                                            (dy * span / heightPx / 5).roundToInt() * 5) * MINUTE_MS
                                        dx = 0f; dy = 0f
                                        if (delta != 0L) edit(slot, slot.copy(startsAt = slot.startsAt + delta, endsAt = slot.endsAt + delta))
                                        select(slot)
                                    }) { change, amount -> change.consume(); dx += amount.x; dy += amount.y }
                                }
                                val dragging = dx != 0f || dy != 0f
                                val shape = RoundedCornerShape(7.dp)
                                val chosen = slot != null && slot.id == active
                                val dim = focused != null && slot?.taskId != focused
                                val start = block.start + shift * MINUTE_MS
                                val clock = millisToClock(start)
                                val title = if (slot?.isLocked == true) "锁 · ${block.title}" else block.title
                                val compact = track < 120.dp
                                val label = if (compact && h >= 42.dp && title.length in 8..12 &&
                                    title.all { it in '\u4e00'..'\u9fff' }) {
                                    val mid = (title.length + 1) / 2
                                    title.take(mid) + "\n" + title.drop(mid)
                                } else title
                                val interaction = if (slot == null) Modifier else Modifier.testTag("bar-${slot.id}")
                                    .then(drag).clickable { select(slot) }
                                Box(Modifier.zIndex(if (dragging) 2f else 1f)
                                    .offset(x + track * lane + 2.dp + col * dateShift, top + height * (shift.toFloat() / span))
                                    .size((track - 4.dp).coerceAtLeast(3.dp), h)
                                    .semantics { contentDescription = "$title  $clock – ${millisToClock(block.end)}" }
                                    .then(interaction).clip(shape).background(Color.White)
                                    .background(color.copy(alpha = when { dim -> .045f; chosen || dragging -> .21f; else -> .089f }))
                                    .then(if (chosen || dragging) Modifier.border(1.dp, color, shape) else Modifier)) {
                                    Box(Modifier.width(3.dp).fillMaxHeight().background(color.copy(alpha = if (dim) .28f else .92f)))
                                    if (h >= 16.dp) Column(Modifier.padding(start = 7.dp, end = 2.dp).fillMaxSize(),
                                        verticalArrangement = if (h >= 65.dp) Arrangement.Top else Arrangement.Center) {
                                        if (h >= 65.dp) Spacer(Modifier.height(10.dp))
                                        val caption = when {
                                            dragging -> clock
                                            h < 32.dp -> if (track >= 93.dp) "$clock – ${millisToClock(block.end)}" else clock
                                            else -> label
                                        }
                                        Text(caption, color = if (dim) p.muted else p.ink,
                                            fontWeight = FontWeight.SemiBold, fontSize = if (h < 32.dp) 11.sp else 12.sp, lineHeight = 13.sp,
                                            maxLines = if (h >= 42.dp) 2 else 1, overflow = TextOverflow.Ellipsis)
                                        if (h >= 32.dp && !dragging) Text(if (track >= 93.dp) "$clock – ${millisToClock(block.end)}" else clock,
                                            color = if (dim) p.muted else color, fontSize = 11.sp, lineHeight = 12.sp, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (yScroll.maxValue > 0) VerticalScrollbar(rememberScrollbarAdapter(yScroll), Modifier.align(Alignment.BottomEnd).fillMaxHeight())
        if (xScroll.maxValue > 0) HorizontalScrollbar(rememberScrollbarAdapter(xScroll), Modifier.align(Alignment.BottomStart).fillMaxWidth())
    }
}

private data class DisplayBlock(val start: Long, val end: Long, val title: String, val slot: WorkSession?)

// Use the same width throughout an overlapping cluster, even when the first block ends earlier.
private fun List<DisplayBlock>.withLanes(): List<Triple<DisplayBlock, Int, Int>> = buildList {
    val ends = mutableListOf<Long>()
    val cluster = mutableListOf<Pair<DisplayBlock, Int>>()
    fun flush() {
        cluster.forEach { (block, lane) -> add(Triple(block, lane, ends.size)) }
        cluster.clear()
        ends.clear()
    }
    for (block in this@withLanes) {
        if (ends.all { it <= block.start }) flush()
        val lane = ends.indexOfFirst { it <= block.start }.let { if (it < 0) ends.size else it }
        if (lane == ends.size) ends.add(block.end) else ends[lane] = block.end
        cluster.add(block to lane)
    }
    flush()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WeekInspector(
    plan: WeeklyPlan, slot: WorkSession, tasks: List<Task>, problem: String?, busy: Boolean,
    edit: (WorkSession, WorkSession?) -> Unit, close: () -> Unit,
) {
    val p = currentKaiXuPalette
    val task = tasks.find { it.id == slot.taskId }
    val stage = task?.stages?.find { it.id == slot.stageId }
    val original = plan.input.sessions.find { it.id == slot.id }
    val editable = slot.taskId in plan.input.tasks.map { it.id } && slot.startsAt >= plan.input.now &&
        slot.status == WorkSessionStatus.PLANNED && slot.detachedAt == null
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(listOfNotNull(task?.title ?: "已有安排", stage?.name, period(slot)).joinToString(" · "),
                Modifier.weight(1f), color = p.ink, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
            DesktopPillButton("收起", close, tone = DesktopPillTone.GHOST, padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp))
        }
        if (problem != null) Text(problem, color = p.liveAccent, fontSize = 12.sp)
        if (editable) FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val compactPad = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
            DesktopPillButton(
                if (slot.isLocked) "解锁" else "锁定",
                { edit(slot, slot.copy(isLocked = !slot.isLocked)) },
                Modifier.testTag("week-lock"),
                tone = if (slot.isLocked) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY,
                enabled = !busy,
                padding = compactPad,
            )
            if (!slot.isLocked) {
                fun shift(minutes: Int) {
                    val delta = minutes * MINUTE_MS
                    edit(slot, slot.copy(startsAt = slot.startsAt + delta, endsAt = slot.endsAt + delta))
                }
                listOf(-1440 to "前一天", -5 to "提前 5 分", 5 to "推后 5 分", 1440 to "后一天").forEach { (n, text) ->
                    DesktopPillButton(text, { shift(n) }, enabled = !busy, padding = compactPad)
                }
                for (delta in listOf(-5, 5)) DesktopPillButton(
                    if (delta < 0) "缩短" else "延长",
                    { edit(slot, slot.copy(endsAt = slot.endsAt + delta * MINUTE_MS)) },
                    enabled = !busy && slot.endsAt + delta * MINUTE_MS > slot.startsAt,
                    padding = compactPad,
                )
                DesktopPillButton(
                    if (original != null) "移除原计划" else "移除",
                    { edit(slot, null) },
                    tone = DesktopPillTone.GHOST,
                    enabled = !busy,
                    padding = compactPad,
                )
            }
        }
    }
}
