package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.usecase.scheduling.WeeklyPlan
import java.time.LocalDate
import java.time.format.DateTimeParseException

private fun parseDay(text: String): LocalDate? = try {
    LocalDate.parse(text.replace('/', '-')).takeIf { it.year in 1..9999 }
} catch (_: DateTimeParseException) {
    null
}

internal data class WeekDates(val start: LocalDate?, val days: Long?, val error: String?)

internal fun validateWeekDates(first: String, last: String): WeekDates {
    val start = parseDay(first)
    val end = parseDay(last)
    val days = if (start != null && end != null) end.toEpochDay() - start.toEpochDay() + 1 else null
    val message = when {
        days == null -> "日期格式为 2026-12-21"
        days < 1 -> "结束日期不能早于开始日期"
        days > 14 -> "一次最多安排 14 天"
        else -> null
    }
    return WeekDates(start, days, message)
}

@Composable
internal fun WeekRangeEditor(form: WeekForm, cancel: () -> Unit, compact: Boolean = false, apply: (LocalDate, Int) -> Unit) {
    val p = currentKaiXuPalette
    var first by remember { mutableStateOf(form.day.toString()) }
    var last by remember { mutableStateOf(form.dates.last().toString()) }
    val (start, days, message) = validateWeekDates(first, last)
    @Composable fun input(label: String, tag: String, value: String, set: (String) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, color = p.muted, fontSize = 13.sp)
            BasicTextField(value, set, Modifier.width(116.dp).testTag(tag)
                .border(1.dp, p.muted.copy(alpha = .28f), RoundedCornerShape(8.dp)).padding(9.dp),
                textStyle = TextStyle(color = p.ink, fontSize = 14.sp), singleLine = true)
        }
    }
    @Composable fun dates() {
        input("开始", "range-first", first) { first = it }
        input("结束", "range-last", last) { last = it }
    }
    if (compact) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { dates() }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!compact) dates()
        Text(message ?: "共 $days 天", color = if (message != null) p.liveAccent else p.primary, fontSize = 13.sp)
        DesktopPillButton("取消", cancel, tone = DesktopPillTone.GHOST)
        DesktopPillButton("切换范围", { apply(requireNotNull(start), requireNotNull(days).toInt()) },
            Modifier.testTag("range-apply"), DesktopPillTone.PRIMARY, enabled = message == null)
    }
}

/** Keep elapsed minutes and the two clocks in sync in both weekly editors. */
internal class WeekSlotTimes(slot: WorkSession) {
    var start by mutableStateOf(millisToClock(slot.startsAt))
        private set
    var end by mutableStateOf(if (slot.endsAt == dayOf(slot.startsAt).atMinute(1440)) "24:00" else millisToClock(slot.endsAt))
        private set
    private var typedMinutes by mutableStateOf<String?>(null)

    private val range get() = runCatching { WindowInput(start, end).value() }
    val minutes get() = typedMinutes ?: range.getOrNull()?.let { (it.until - it.from).toString() }.orEmpty()
    val error get() = if (typedMinutes != null && end.isEmpty()) "请填写有效分钟数，结束不能超过 24:00"
        else range.exceptionOrNull()?.message

    fun updateStart(value: String) {
        start = value
        typedMinutes = null
    }

    fun updateEnd(value: String) {
        end = value
        typedMinutes = null
    }

    fun updateMinutes(value: String) {
        typedMinutes = value
        val from = clockMillis(start)?.div(MINUTE_MS)?.toInt()
        val length = value.toIntOrNull()
        end = if (from != null && length != null && length in 1..(1440 - from)) endClock(from + length) else ""
    }

    fun adjusted(slot: WorkSession, date: LocalDate) = range.getOrNull()?.let {
        slot.copy(startsAt = date.atMinute(it.from), endsAt = date.atMinute(it.until))
    }
}

@Composable
internal fun WeekTimeEditor(plan: WeeklyPlan, slot: WorkSession, cancel: () -> Unit, apply: (WorkSession) -> Unit) {
    val p = currentKaiXuPalette
    val day = dayOf(slot.startsAt)
    val task = plan.input.tasks.first { it.id == slot.taskId }
    val times = remember(slot) { WeekSlotTimes(slot) }
    val next = times.adjusted(slot, day)
    val candidate = next?.let { plan.change(slot, it) }
    val issue = times.error ?: candidate?.problem(requireNotNull(next))
    val gap = candidate?.workload(task)?.missing
    Column(Modifier.fillMaxWidth().background(p.primary.copy(alpha = .045f), RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("${task.title}    ·    ${period(slot)}", color = p.ink, fontSize = 14.sp, maxLines = 2)
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable fun field(label: String, tag: String, value: String, set: (String) -> Unit) {
                Text(label, fontSize = 12.sp, color = p.muted)
                NumberControl(label, value, tag, true, Modifier.width(68.dp), set, {}, duration = tag == "slot-minutes", compact = true)
            }
            field("开始", "slot-start", times.start, times::updateStart)
            field("结束", "slot-end", times.end, times::updateEnd)
            field("分钟", "slot-minutes", times.minutes, times::updateMinutes)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(issue ?: when (gap) {
                null -> "未设置预计时长"
                0 -> "调整后已覆盖预计工时"
                else -> "调整后还需安排 $gap 分钟"
            }, Modifier.weight(1f).testTag("slot-feedback"), color = if (issue == null) p.primary else p.liveAccent, fontSize = 13.sp)
            DesktopPillButton("取消", cancel, tone = DesktopPillTone.GHOST)
            DesktopPillButton("应用到草案", { apply(requireNotNull(next)) }, Modifier.testTag("slot-apply"),
                DesktopPillTone.PRIMARY, enabled = issue == null && next != null && next != slot)
        }
    }
}
