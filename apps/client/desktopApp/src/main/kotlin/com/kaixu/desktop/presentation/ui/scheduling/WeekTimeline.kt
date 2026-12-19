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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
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

// One shared clock keeps columns aligned. Expand a short interval only as far as needed
// to fit its label, and use the inverse of the very same mapping for drag gestures.
internal class WeekAxis(val from: Int, val until: Int, ranges: List<IntRange>) {
    private val positions = FloatArray(until - from + 1)

    init {
        val lengths = FloatArray(until - from) { .76f }
        for (range in ranges.distinct().sortedBy { it.last - it.first }) {
            val start = range.first.coerceIn(from, until) - from
            val end = range.last.coerceIn(from, until) - from
            if (start >= end) continue
            var extra = 57f
            for (i in start until end) extra -= lengths[i]
            if (extra > 0f) for (i in start until end) lengths[i] += extra / (end - start)
        }
        for (i in lengths.indices) positions[i + 1] = positions[i] + lengths[i]
    }

    val height get() = positions.last()
    fun position(minute: Int) = positions[minute.coerceIn(from, until) - from]
    fun minute(y: Float): Int {
        val i = positions.binarySearch(y)
        if (i >= 0) return i + from
        val right = -i - 1
        if (right == 0) return from
        if (right == positions.size) return until
        return from + if (y - positions[right - 1] < positions[right] - y) right - 1 else right
    }
}

@Composable
internal fun WeekGrid(
    plan: WeeklyPlan, dates: List<LocalDate>, blocks: Map<LocalDate, List<DisplayBlock>>,
    focused: String?, active: String?, modifier: Modifier, select: (WorkSession) -> Unit,
    edit: (WorkSession, WorkSession?) -> Unit,
) {
    val p = currentKaiXuPalette
    var zoom by remember(dates) { mutableStateOf<LocalDate?>(null) }
    val days = zoom?.let { listOf(it) } ?: dates
    val lanes = remember(blocks) { blocks.mapValues { it.value.withLanes() } }
    val axis = remember(plan.rules, days, blocks) {
        val ranges = days.flatMap { day ->
            val start = day.atMinute(0)
            blocks.getValue(day).map {
                it.startMinute(start)..it.endMinute(start)
            }
        }
        val first = minOf(plan.rules.displayStart, ranges.minOfOrNull { it.first } ?: 1440).coerceAtLeast(0)
        val last = maxOf(plan.rules.displayEnd, ranges.maxOfOrNull { it.last } ?: 0).coerceAtMost(1440)
        if (zoom == null) WeekAxis(first, last, ranges) else WeekAxis(0, 1440, ranges)
    }
    val from = axis.from
    val span = axis.until - from
    val line = p.muted.copy(alpha = .10f)
    val gutter = 48.dp
    val header = 60.dp
    val xScroll = rememberScrollState()
    val yScroll = rememberScrollState()
    val px = LocalDensity.current
    LaunchedEffect(zoom, plan.rules) {
        val start = if (zoom == null) 0f else axis.position(plan.rules.displayStart)
        yScroll.scrollTo(with(px) { start.dp.roundToPx() })
        xScroll.scrollTo(0)
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val tracks = days.maxOf { day -> lanes.getValue(day).maxOfOrNull { it.third } ?: 1 }
        val available = with(px) { ((constraints.maxWidth - gutter.roundToPx()) / days.size).toDp() }
        val col = available.coerceAtLeast(96.dp * tracks)
        val grid = col * days.size
        val height = axis.height.dp
        val step = when {
            span < 30 -> 5
            span < 120 -> 15
            span <= 240 -> 30
            else -> 60
        }
        val ticks = buildList {
            add(from)
            for (tick in (from / step + 1) * step until axis.until step step) {
                if (axis.position(tick) - axis.position(last()) >= 18f && axis.height - axis.position(tick) >= 18f) add(tick)
            }
        }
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
                                if (t == from + span || axis.height - axis.position(t) >= 18f)
                                    Text(endClock(t), Modifier.offset(y = axis.position(t).dp),
                                        color = p.muted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).horizontalScroll(xScroll).width(grid)) {
                Row(Modifier.height(header)) {
                    days.forEach { day ->
                        val total = blocks.getValue(day).filter { it.draft }.sumOf { it.minutes }
                        val today = day == dayOf(plan.input.now)
                        Column(Modifier.width(col).fillMaxHeight().testTag("week-day-$day").pointerHoverIcon(PointerIcon.Hand).clickable {
                            zoom = if (zoom == null) day else null
                        }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(day.weekday(), fontSize = 12.sp, color = p.muted)
                                Spacer(Modifier.width(5.dp))
                                Text(day.dayOfMonth.toString(), Modifier.background(if (today) p.primary else Color.Transparent,
                                    RoundedCornerShape(8.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                                    color = if (today) Color.White else p.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            }
                            Text(if (total > 0L) durationLabel(total) else if (plan.rules.windows(day.toString()).isEmpty()) "休息" else "—", color = p.muted, fontSize = 11.sp)
                        }
                    }
                }
                Box(Modifier.weight(1f).verticalScroll(yScroll).padding(vertical = 7.dp).size(grid, height)) {
                    val density = LocalDensity.current
                    val cellPx = with(density) { col.toPx() }
                    val pixelsPerDp = density.density
                    days.forEachIndexed { i, day ->
                        val x = col * i
                        val midnight = day.atMinute(0)
                        val availability = plan.rules.windows(day.toString())
                        Canvas(Modifier.offset(x).size(col, height)) {
                            val shade = p.muted.copy(alpha = .075f)
                            var edge = 0f
                            for (range in availability) {
                                val top = axis.position(range.from) * pixelsPerDp
                                drawRect(shade, androidx.compose.ui.geometry.Offset(0f, edge),
                                    androidx.compose.ui.geometry.Size(size.width, top - edge))
                                edge = axis.position(range.until) * pixelsPerDp
                            }
                            drawRect(shade, androidx.compose.ui.geometry.Offset(0f, edge),
                                androidx.compose.ui.geometry.Size(size.width, size.height - edge))
                        }
                        Box(Modifier.offset(x).width(1.dp).height(height).background(line))
                        for (t in ticks + (from + span)) {
                            Box(Modifier.offset(x, axis.position(t).dp).width(col).height(1.dp).background(line))
                        }
                        lanes.getValue(day).forEach { (block, lane, count) ->
                            val track = col / count
                            val startMinute = block.startMinute(midnight)
                            val top = axis.position(startMinute).dp
                            val h = axis.position(block.endMinute(midnight)).dp - top - 4.dp
                            key(day, block) {
                                val slot = block.slot
                                val color = block.color
                                var dx by remember { mutableFloatStateOf(0f) }
                                var dy by remember { mutableFloatStateOf(0f) }
                                fun shiftMinutes(delta: Float): Int {
                                    val at = axis.minute(top.value + delta / pixelsPerDp)
                                    return ((at - startMinute) / 5f).roundToInt() * 5
                                }
                                val shift = shiftMinutes(dy)
                                val dateShift = (dx / cellPx).roundToInt().coerceIn(-i, days.lastIndex - i)
                                val drag = if (slot == null || !block.draft || slot.isLocked) Modifier
                                else Modifier.pointerHoverIcon(PointerIcon.Hand).pointerInput(slot, plan, grid, axis) {
                                    detectDragGestures(onDragCancel = { dx = 0f; dy = 0f }, onDragEnd = {
                                        val delta = ((dx / cellPx).roundToInt().coerceIn(-i, days.lastIndex - i) * 1440 +
                                            shiftMinutes(dy)) * MINUTE_MS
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
                                // Avoid leaving a single Chinese character on a second line in narrow columns.
                                val caption = if (track < 114.dp && title.length in 8..12 &&
                                    title.all { it in '一'..'鿿' }) {
                                    val mid = (title.length + 1) / 2
                                    title.take(mid) + "\n" + title.drop(mid)
                                } else title
                                val range = if (dragging) "$clock – ${millisToClock(block.end + shift * MINUTE_MS)}"
                                    else block.time(day)
                                val interaction = if (slot == null) Modifier else Modifier.testTag("bar-${slot.id}")
                                    .then(drag).clickable { select(slot) }
                                Box(Modifier.zIndex(if (dragging) 2f else 1f)
                                    .offset(x + track * lane + 2.dp + col * dateShift, axis.position(startMinute + shift).dp + 2.dp)
                                    .size(track - 4.dp, h)
                                    .semantics { contentDescription = "$title  $range" }
                                    .then(interaction).clip(shape).background(Color.White)
                                    .background(color.copy(alpha = when { dim -> .045f; chosen || dragging -> .21f; else -> .089f }))
                                    .then(if (chosen || dragging) Modifier.border(1.dp, color, shape) else Modifier)) {
                                    Box(Modifier.width(3.dp).fillMaxHeight().background(color.copy(alpha = if (dim) .28f else .92f)))
                                    Column(Modifier.padding(start = 8.dp, end = 3.dp).fillMaxSize(),
                                        verticalArrangement = Arrangement.Center) {
                                        Text(caption, color = if (dim) p.muted else p.ink, fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(range, color = if (dim) p.muted else color, fontSize = 11.sp, maxLines = 1)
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
    edit: (WorkSession, WorkSession?) -> Unit, editTime: () -> Unit, close: () -> Unit,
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
                DesktopPillButton("编辑时间", editTime, Modifier.testTag("week-time"), DesktopPillTone.SOFT, enabled = !busy)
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
