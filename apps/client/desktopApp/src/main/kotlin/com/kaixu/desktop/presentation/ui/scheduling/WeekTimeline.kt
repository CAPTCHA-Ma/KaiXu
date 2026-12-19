package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.usecase.scheduling.*
import java.time.LocalDate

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
