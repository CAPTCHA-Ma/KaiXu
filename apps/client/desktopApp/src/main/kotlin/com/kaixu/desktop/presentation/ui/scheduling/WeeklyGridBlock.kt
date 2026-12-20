package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.zIndex
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.WorkSession
import java.awt.Cursor
import kotlin.math.roundToInt

internal fun WorkSession.dragged(days: Int, minutes: Float): WorkSession {
    val offset = (days * 1440 + (minutes / 5).roundToInt() * 5) * MINUTE_MS
    return copy(startsAt = startsAt + offset, endsAt = endsAt + offset)
}

@Composable
internal fun WeeklyGridBlock(
    planner: CalendarWeeklyPlannerController, slice: CalendarBlockCardModel, position: Modifier,
    columnWidth: Dp, index: Int, days: Int, scroll: ScrollState,
    moving: (Boolean) -> Unit, card: @Composable (Modifier) -> Unit,
) {
    val plan = planner.plan
    val slot = plan?.proposed?.find { it.id == slice.previewSessionId }
    val allowed = slot != null && !slot.isLocked && planner.current && !planner.reviewing
    val hour = CalendarWorkspaceStyle.HourHeight
    var target by remember(slot, allowed, columnWidth) { mutableStateOf<WorkSession?>(null) }
    DisposableEffect(slot, allowed, columnWidth) {
        onDispose { moving(false) }
    }
    val gesture = if (!allowed) Modifier else Modifier
        .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)))
        .pointerInput(slot, columnWidth, days, index) {
            var delta = Offset.Zero
            detectDragGestures(
                onDragStart = {
                    delta = Offset.Zero
                    planner.active = null
                    planner.notice = null
                    moving(true)
                },
                onDragCancel = { target = null; moving(false) },
                onDragEnd = {
                    val next = target
                    target = null
                    moving(false)
                    if (next != null && next != slot) planner.edit(slot, next)
                },
            ) { change, amount ->
                change.consume()
                delta += amount
                val shift = (delta.x / columnWidth.toPx()).roundToInt().coerceIn(-index, days - index - 1)
                val minutes = delta.y * 60 / hour.toPx()
                target = slot.dragged(shift, minutes.coerceIn(-slice.startMinuteOfDay.toFloat(),
                    (1440 - slice.endMinuteOfDay).toFloat()))
            }
        }
    Box(position.then(gesture)) {
        card(Modifier.fillMaxSize())
        if (planner.active == slice.previewSessionId && !slice.continuesFromPreviousDay) {
            planner.activeSlot?.let { DraftTimePopover(planner, it) }
        }
    }
    val next = target ?: return
    if (slot == null) return
    val day = dayOf(next.startsAt)
    val dayShift = (day.toEpochDay() - dayOf(slot.startsAt).toEpochDay()).toInt()
    val minute = (next.startsAt - day.atMinute(0)) / MINUTE_MS
    val top = hour * (minute / 60f)
    val height = hour * ((next.endsAt - next.startsAt) / MINUTE_MS / 60f)
    val issue = plan.problem(next, compact = true) ?: plan.warning(next, compact = true)
    val palette = currentKaiXuPalette
    val color = if (issue != null) palette.liveAccent else palette.primary
    val shape = RoundedCornerShape(9.dp)
    val crossesDay = dayShift != 0
    val width = (if (crossesDay && issue == null) 122.dp else 108.dp).coerceAtMost(columnWidth * days)
    val hintHeight = if (issue == null) 26.dp else 40.dp
    val y = with(LocalDensity.current) {
        val visibleStart = scroll.value.toDp()
        val visibleEnd = visibleStart + scroll.viewportSize.toDp()
        val desired = if (top < visibleStart + hintHeight + 4.dp) top + height + 4.dp else top - hintHeight - 4.dp
        desired.coerceIn(visibleStart, maxOf(visibleStart, visibleEnd - hintHeight))
    }
    val x = (columnWidth * dayShift + (columnWidth - width) / 2)
        .coerceIn(columnWidth * -index, columnWidth * (days - index) - width)
    Box(Modifier.zIndex(8f).offset(columnWidth * dayShift + 3.dp, top)
        .width((columnWidth - 6.dp).coerceAtLeast(1.dp)).height(height)
        .background(color.copy(alpha = .10f), shape).border(1.5.dp, color, shape))
    val end = if (next.endsAt == day.atMinute(1440)) "24:00" else millisToClock(next.endsAt)
    Column(Modifier.zIndex(9f).wrapContentWidth(Alignment.Start, unbounded = true)
        .offset(x, y).width(width).shadow(3.dp, shape).background(Color.White, shape)
        .border(1.dp, color.copy(alpha = .22f), shape).testTag("week-drag-preview")
        .padding(horizontal = 5.dp, vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (crossesDay && issue == null) Text(day.weekday(), color = color, fontSize = 10.sp, lineHeight = 14.sp)
            Text("${millisToClock(next.startsAt)} – $end", fontSize = 12.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold, color = palette.ink, maxLines = 1)
        }
        if (issue != null) Text(issue, fontSize = 10.5.sp, lineHeight = 14.sp, color = color,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
