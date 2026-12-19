package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import java.time.LocalDate

private class WeekAnchor(private val beside: Boolean) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val xMax = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val yMax = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
        val x = if (!beside) anchorBounds.left
            else if (anchorBounds.right <= xMax) anchorBounds.right else anchorBounds.left - popupContentSize.width
        val y = if (beside) anchorBounds.top - 8
            else if (anchorBounds.bottom <= yMax) anchorBounds.bottom else anchorBounds.top - popupContentSize.height
        return IntOffset(x.coerceIn(0, xMax), y.coerceIn(0, yMax))
    }
}

@Composable
internal fun WeekPopover(beside: Boolean, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(13.dp)
    Popup(popupPositionProvider = remember(beside) { WeekAnchor(beside) },
        onDismissRequest = dismiss, properties = PopupProperties(focusable = true)) {
        Column(Modifier.width(if (beside) 280.dp else 298.dp).padding(7.dp).shadow(5.dp, shape)
            .background(Color.White, shape).border(1.dp, DesktopSurfaceTokens.SubCardBorder, shape)
            .verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
internal fun WeekDateMenu(form: WeekForm, today: LocalDate, navigate: (LocalDate, Int) -> Unit) {
    val p = currentKaiXuPalette
    var first by remember { mutableStateOf(form.day.toString()) }
    var last by remember { mutableStateOf(form.dates.last().toString()) }
    val (start, count, issue) = validateWeekDates(first, last)
    Column {
        for ((label, date, days) in listOf(Triple("今天", today, 1), Triple("未来 3 天", today, 3),
            Triple("未来 7 天", today, 7), Triple("未来 14 天", today, 14))) {
            val until = date.plusDays(days - 1L)
            Row(Modifier.fillMaxWidth().clickable { navigate(date, days) }.padding(vertical = 6.dp)) {
                Text(label, Modifier.weight(1f), color = p.ink, fontSize = 13.sp)
                Text("${date.monthValue}/${date.dayOfMonth}" +
                    if (days == 1) "" else " – ${until.monthValue}/${until.dayOfMonth}", color = p.muted, fontSize = 12.sp)
            }
        }
    }
    DesktopHairlineDivider()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DesktopSoftInput("开始日期", first, { first = it }, Modifier.weight(1f), inputTag = "range-first")
        DesktopSoftInput("结束日期", last, { last = it }, Modifier.weight(1f), inputTag = "range-last")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(issue ?: "共 $count 天", Modifier.weight(1f), fontSize = 12.sp,
            color = if (issue == null) p.muted else p.liveAccent)
        DesktopPillButton("选择日期", { navigate(requireNotNull(start), requireNotNull(count).toInt()) },
            Modifier.testTag("range-apply"), DesktopPillTone.PRIMARY, enabled = issue == null)
    }
}

@Composable
internal fun DraftTimePopover(controller: CalendarWeeklyPlannerController, slot: WorkSession) {
    val plan = controller.plan ?: return
    val p = currentKaiXuPalette
    val task = plan.input.tasks.find { it.id == slot.taskId }
    val editable = task != null && slot.startsAt >= plan.input.now &&
        slot.status == WorkSessionStatus.PLANNED && slot.detachedAt == null
    val day = dayOf(slot.startsAt)
    var date by remember(slot) { mutableStateOf(day) }
    var start by remember(slot) { mutableStateOf(millisToClock(slot.startsAt)) }
    var end by remember(slot) { mutableStateOf(if (slot.endsAt == day.atMinute(1440)) "24:00" else millisToClock(slot.endsAt)) }
    val range = runCatching { WindowInput(start, end).value() }
    val next = range.getOrNull()?.let { slot.copy(startsAt = date.atMinute(it.from), endsAt = date.atMinute(it.until)) }
    val issue = range.exceptionOrNull()?.message ?: next?.let { plan.problem(it) }
    val close = { controller.active = null }
    WeekPopover(true, close) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(task?.title ?: controller.tasks?.find { it.id == slot.taskId }?.title ?: "已有安排",
                Modifier.weight(1f), color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            DesktopPillButton("关闭", close, tone = DesktopPillTone.GHOST)
        }
        if (!editable || slot.isLocked) {
            Text(period(slot), fontSize = 13.sp, color = p.ink)
            controller.warnings[slot.id]?.let { Text(it, color = p.liveAccent, fontSize = 12.sp) }
            if (editable) DesktopPillButton("解锁", { controller.edit(slot, slot.copy(isLocked = false)) },
                Modifier.testTag("week-lock"), DesktopPillTone.SOFT)
            return@WeekPopover
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            DesktopPillButton("‹", { date = date.minusDays(1) }, enabled = date > controller.form.day)
            Text("${date.monthValue} 月 ${date.dayOfMonth} 日   ${date.weekday()}", fontSize = 13.sp, color = p.ink)
            DesktopPillButton("›", { date = date.plusDays(1) }, enabled = date < controller.form.dates.last())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopSoftInput("开始", start, { start = it }, Modifier.weight(1f), inputTag = "slot-start")
            DesktopSoftInput("结束", end, { end = it }, Modifier.weight(1f), inputTag = "slot-end")
        }
        if (issue != null) Text(issue, color = p.liveAccent, fontSize = 12.sp, modifier = Modifier.testTag("slot-feedback"))
        DesktopPillButton("应用到草案", { controller.edit(slot, requireNotNull(next)) },
            Modifier.fillMaxWidth().testTag("slot-apply"), DesktopPillTone.PRIMARY,
            enabled = issue == null && next != null && next != slot)
    }
}
