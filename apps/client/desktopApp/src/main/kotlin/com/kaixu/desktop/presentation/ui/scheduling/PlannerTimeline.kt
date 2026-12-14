package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.KaiXuPalette
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.domain.usecase.scheduling.WorkSessionSlot
import com.kaixu.domain.usecase.scheduling.WorkSessionSuggestions
import java.awt.Cursor
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Grip { DRAW, START, MOVE, END }

private data class Ruler(val start: Long, val end: Long, val zoomed: Boolean) {
    val step = if (zoomed) MINUTE_MS else 5 * MINUTE_MS
    fun x(time: Long, width: Float) = (time.coerceIn(start, end) - start).toFloat() / (end - start) * width

    fun time(x: Float, width: Int) =
        start + ((end - start) / step * (x / width).coerceIn(0f, 1f)).roundToInt() * step

    fun grip(slot: WorkSessionSlot?, at: Float, width: Int, reach: Float): Grip {
        if (slot == null) return Grip.DRAW
        val left = x(slot.startsAt, width.toFloat())
        val right = x(slot.endsAt, width.toFloat())
        // 短时段的手柄主要向外延伸，中心始终留给整体平移。
        val inset = minOf(reach, (right - left) / 4)
        return when {
            at in (left - reach)..(left + inset) -> Grip.START
            at in (right - inset)..(right + reach) && slot.endsAt <= end -> Grip.END
            at in left..right -> Grip.MOVE
            else -> Grip.DRAW
        }
    }

    fun drag(grip: Grip, slot: WorkSessionSlot?, anchor: Long, at: Long): WorkSessionSlot? {
        if (grip == Grip.DRAW || slot == null) {
            return if (anchor == at) null else WorkSessionSlot(minOf(anchor, at), maxOf(anchor, at))
        }
        // 按相对位移移动，保留 09:07 这类由键盘精确输入的分钟。
        val delta = at - anchor
        return when (grip) {
            Grip.START -> slot.copy(startsAt = (slot.startsAt + delta).coerceIn(start, slot.endsAt - MINUTE_MS))
            Grip.END -> slot.copy(endsAt = (slot.endsAt + delta).coerceIn(slot.startsAt + MINUTE_MS, end))
            else -> {
                val maxOffset = if (zoomed) end - slot.endsAt else end - MINUTE_MS - slot.startsAt
                val offset = delta.coerceIn(start - slot.startsAt, maxOffset)
                WorkSessionSlot(slot.startsAt + offset, slot.endsAt + offset)
            }
        }
    }
}

@Composable
internal fun DayTimeline(planner: SessionPlanner, suggestions: WorkSessionSuggestions, enabled: Boolean) {
    val palette = currentKaiXuPalette
    val part = planner.active
    val slot = part.slot
    val day = part.date
    val fullDay = planner.period != PlanPeriod.USUAL ||
        slot != null && (slot.startsAt < day.atMinute(480) || slot.endsAt > day.atMinute(1320))
    // 放大后刻度固定，拖动过程中不跟随选区平移。键盘改到范围外时返回概览。
    var focusHour by remember(part.id, day, planner.period) { mutableStateOf<Int?>(null) }
    val focus = focusHour?.takeIf {
        slot != null && slot.startsAt >= day.atMinute(it * 60) && slot.endsAt <= day.atMinute((it + 4) * 60)
    }
    LaunchedEffect(focus, slot) { if (slot != null && focus == null) focusHour = null }
    val zoomed = focus != null
    val hours = if (focus != null) focus..(focus + 4) else if (fullDay) 0..24 else 8..22
    val ruler = Ruler(day.atMinute(hours.first * 60), day.atMinute(hours.last * 60), zoomed)
    val tick = if (zoomed) 30 else if (fullDay) 180 else 120
    val divisions = (hours.last - hours.first) * 60 / tick
    val span = WorkSessionSlot(ruler.start, ruler.end)
    val busy = remember(span, suggestions) { (suggestions.occupied - suggestions.sameTaskSlots.toSet()).filter(span::overlaps) }
    val related = (suggestions.sameTaskSlots + planner.remainingDrafts).filter(span::overlaps)
    val duration = (part.minutes ?: 60) * MINUTE_MS
    val drag = planner.dragPreview
    var hover by remember(part.id, ruler, enabled, slot) { mutableStateOf<Long?>(null) }
    var grip by remember(part.id, ruler, enabled, slot) { mutableStateOf(Grip.DRAW) }
    val preview = drag ?: hover?.let { if (grip == Grip.DRAW) WorkSessionSlot(it, it + duration) else slot }
    val conflict = preview != null && (planner.remainingDrafts.any(preview::overlaps) || suggestions.occupied.any(preview::overlaps))
    val range = planner.window
    val hint = when {
        preview == null && zoomed -> "局部视图  ·  拖动精确到 1 分钟"
        preview == null && planner.period == PlanPeriod.CUSTOM ->
            "推荐范围  ${minuteToClock(range.startMinute)} – ${endClock(range.endMinute)}"
        preview == null -> "拖动空白处选时，拖两端微调"
        else -> {
            val action = when {
                conflict -> "与日程重叠"
                drag != null -> "${preview.minutes} 分钟"
                grip == Grip.START -> "调整开始"
                grip == Grip.END -> "调整结束"
                grip == Grip.MOVE -> "整体移动"
                else -> "单击定位"
            }
            val days = dayOf(preview.endsAt).toEpochDay() - day.toEpochDay()
            RecordTimeFormatter.formatClockRange(preview.startsAt, preview.endsAt) +
                (if (days > 0) " +${days}天" else "") + "   ·   " + action
        }
    }
    val busyColor = palette.muted.copy(alpha = .46f)
    val relatedColor = palette.primary.copy(alpha = .68f)
    val cursor = when (grip) {
        Grip.DRAW -> PointerIcon.Crosshair
        Grip.MOVE -> PointerIcon(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR))
        else -> PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(hint, Modifier.weight(1f).testTag("plan-timeline-hint"), fontSize = 12.sp,
                fontWeight = if (preview == null) FontWeight.Normal else FontWeight.SemiBold,
                color = if (conflict) palette.liveAccent else if (preview == null) palette.muted else palette.ink)
            @Composable fun legend(color: Color, label: String) {
                Box(Modifier.size(13.dp, 6.dp).background(color, RoundedCornerShape(2.dp)))
                Text(label, color = palette.muted, fontSize = 11.sp)
            }
            if (busy.isNotEmpty()) legend(busyColor, "已有日程")
            if (related.isNotEmpty()) legend(relatedColor, "同任务")
            if (slot != null && (zoomed || slot.minutes <= 180 && part.endDays == 0L)) {
                ZoomButton(zoomed, enabled) {
                    val middle = (slot.startsAt - day.atMinute(0)) / MINUTE_MS + slot.minutes / 2
                    focusHour = if (zoomed) null else ((middle.toInt() + 30) / 60 - 2).coerceIn(0, 20)
                }
            }
        }
        val selected = drag ?: slot
        val measurer = rememberTextMeasurer()
        Canvas(Modifier.fillMaxWidth().height(54.dp).testTag("plan-timeline")
            .semantics {
                contentDescription = "$day，${hours.first} 点到 ${hours.last} 点。$hint。也可以在下方输入时间"
            }
            .pointerHoverIcon(if (enabled) cursor else PointerIcon.Default)
            .timelineGestures(ruler, planner, enabled) { at, handle ->
                hover = at
                grip = handle
            }) {
            fun x(time: Long) = ruler.x(time, size.width)
            val top = 18.dp.toPx()
            val bottom = size.height - 4.dp.toPx()
            val height = bottom - top
            val track = DesktopSurfaceTokens.PillTrackBg
            bar(0f, size.width, 2.dp.toPx(), 9.dp.toPx(), 3.dp.toPx(), track)
            bar(0f, size.width, top, height, 6.dp.toPx(), track)
            if (planner.period != PlanPeriod.USUAL && planner.period != PlanPeriod.ALL) {
                bar(x(day.atMinute(range.startMinute)), x(day.atMinute(range.endMinute)), top, height,
                    4.dp.toPx(), palette.primary.copy(alpha = .08f))
            }
            val subdivisions = if (zoomed || !fullDay) 2 else 3
            val count = divisions * subdivisions
            for (i in 1 until count) {
                val mark = size.width * i / count
                val major = i % subdivisions == 0
                drawLine(Color.White, Offset(mark, top), Offset(mark, bottom), (if (major) 2 else 1).dp.toPx())
                if (major) drawLine(palette.subtle, Offset(mark, bottom), Offset(mark, size.height), 1.dp.toPx())
            }
            fun reservation(it: WorkSessionSlot, color: Color) {
                bar(x(it.startsAt), x(it.endsAt), 2.dp.toPx(), 9.dp.toPx(), 3.dp.toPx(), color)
            }
            busy.forEach { reservation(it, busyColor) }
            related.forEach { reservation(it, relatedColor) }
            if (drag == null && grip == Grip.DRAW && preview != null) {
                bar(x(preview.startsAt), x(preview.endsAt), top, height, 5.dp.toPx(), palette.sessionAccent.copy(alpha = .14f))
                val mark = x(preview.startsAt)
                drawLine(palette.ink, Offset(mark, top), Offset(mark, bottom), 1.dp.toPx())
            }
            if (selected != null) drawSelection(ruler, selected, top, bottom, palette, measurer)
            if (suggestions.nowMillis in ruler.start until ruler.end) {
                val now = x(suggestions.nowMillis)
                drawLine(palette.liveAccent, Offset(now, 0f), Offset(now, bottom), 1.dp.toPx())
                drawCircle(palette.liveAccent, 2.5.dp.toPx(), Offset(now, 3.dp.toPx()))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val interval = maxWidth / divisions
            for (index in 0..divisions) {
                if (interval < 40.dp && index % 2 == 1 && index != divisions) continue
                val width = 36.dp
                val offset = (interval * index - width / 2).coerceIn(0.dp, (maxWidth - width).coerceAtLeast(0.dp))
                Text(endClock(hours.first * 60 + index * tick), Modifier.offset(x = offset).width(width),
                    fontSize = 11.sp, textAlign = TextAlign.Center, color = palette.muted)
            }
        }
    }
}

@Composable
private fun Modifier.timelineGestures(
    ruler: Ruler,
    planner: SessionPlanner,
    enabled: Boolean,
    onHover: (Long?, Grip) -> Unit,
): Modifier {
    val focusManager = LocalFocusManager.current
    val part = planner.active
    val slot = part.slot
    val duration = (part.minutes ?: 60) * MINUTE_MS
    val updateHover by rememberUpdatedState(onHover)
    if (!enabled) return this
    return this
        .pointerInput(ruler, slot, part.id) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val point = event.changes.firstOrNull() ?: continue
                    if (event.type == PointerEventType.Exit) {
                        updateHover(null, Grip.DRAW)
                    } else if (!point.pressed && (event.type == PointerEventType.Enter || event.type == PointerEventType.Move)) {
                        val x = point.position.x
                        updateHover(ruler.time(x, size.width).coerceAtMost(ruler.end - ruler.step),
                            ruler.grip(slot, x, size.width, 8.dp.toPx()))
                    }
                }
            }
        }
        .pointerInput(ruler, slot, duration, part.id) {
            awaitEachGesture {
                val down = awaitFirstDown()
                focusManager.clearFocus()
                val origin = down.position.x
                val anchor = ruler.time(origin, size.width)
                val handle = ruler.grip(slot, origin, size.width, 8.dp.toPx())
                updateHover(null, handle)
                var moved = false
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break
                        val x = change.position.x
                        if (abs(x - origin) >= 2.dp.toPx()) moved = true
                        if (moved) planner.dragPreview = ruler.drag(handle, slot, anchor, ruler.time(x, size.width))
                        if (change.changedToUp()) {
                            change.consume()
                            if (moved) planner.dragPreview?.let(planner::choose)
                            else if (handle == Grip.DRAW) {
                                val at = anchor.coerceAtMost(ruler.end - ruler.step)
                                planner.choose(WorkSessionSlot(at, at + duration))
                            }
                            break
                        }
                        if (moved) change.consume()
                    }
                } finally {
                    planner.dragPreview = null
                    updateHover(null, Grip.DRAW)
                }
            }
        }
}

private fun DrawScope.bar(left: Float, right: Float, y: Float, height: Float, radius: Float, color: Color) {
    if (right <= left) return
    drawRoundRect(color, Offset(left, y), Size((right - left).coerceAtLeast(1f), height), CornerRadius(radius))
}

private fun DrawScope.drawSelection(
    ruler: Ruler,
    selected: WorkSessionSlot,
    top: Float,
    bottom: Float,
    palette: KaiXuPalette,
    measurer: TextMeasurer,
) {
    val height = bottom - top
    val left = ruler.x(selected.startsAt, size.width)
    val right = ruler.x(selected.endsAt, size.width)
    val accent = palette.sessionAccent
    val radius = 6.dp.toPx()
    bar(left, right, top, height, radius, palette.sessionTint)
    drawRoundRect(accent, Offset(left, top), Size(right - left, height), CornerRadius(radius),
        style = Stroke(1.5.dp.toPx()))
    fun handle(edge: Float) {
        val gripWidth = minOf(size.width, 10.dp.toPx())
        val center = edge.coerceIn(gripWidth / 2, size.width - gripWidth / 2)
        bar(center - gripWidth / 2, center + gripWidth / 2, top - 2.dp.toPx(), height + 4.dp.toPx(), radius, accent)
        drawLine(Color.White, Offset(center, top + height / 3), Offset(center, bottom - height / 3),
            1.5.dp.toPx(), StrokeCap.Round)
    }
    val spread = ((16.dp.toPx() - (right - left)) / 2).coerceAtLeast(0f)
    handle(left - spread)
    if (selected.endsAt <= ruler.end) handle(right + spread)
    if (right - left > 80.dp.toPx() && selected.endsAt <= ruler.end) {
        val label = measurer.measure("${selected.minutes} 分钟",
            TextStyle(color = palette.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium))
        if (label.size.width + 20.dp.toPx() < right - left) {
            drawText(label, topLeft = Offset((left + right - label.size.width) / 2, top + (height - label.size.height) / 2))
        }
    }
}

@Composable
private fun ZoomButton(zoomed: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val palette = currentKaiXuPalette
    val color = if (zoomed) palette.primary else palette.muted
    val focusManager = LocalFocusManager.current
    Row(Modifier.testTag("plan-zoom").semantics {
        contentDescription = if (zoomed) "返回时间轴概览" else "放大到选区附近四小时"
    }.desktopInteractive(remember { MutableInteractionSource() }, enabled) {
        focusManager.clearFocus()
        onClick()
    }
        .padding(start = 9.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.size(14.dp)) {
            val middle = Offset(6.dp.toPx(), 6.dp.toPx())
            val stroke = 1.3.dp.toPx()
            val arm = 2.5.dp.toPx()
            drawCircle(color, 5.dp.toPx(), middle, style = Stroke(stroke))
            drawLine(color, middle + Offset(3.5.dp.toPx(), 3.5.dp.toPx()), Offset(size.width, size.height), stroke, StrokeCap.Round)
            drawLine(color, middle - Offset(arm, 0f), middle + Offset(arm, 0f), stroke)
            if (!zoomed) drawLine(color, middle - Offset(0f, arm), middle + Offset(0f, arm), stroke)
        }
        Text(if (zoomed) "概览" else "放大", fontSize = 12.sp, color = color)
    }
}
