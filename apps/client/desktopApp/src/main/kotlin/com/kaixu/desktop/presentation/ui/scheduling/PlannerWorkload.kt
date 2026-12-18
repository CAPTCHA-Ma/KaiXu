package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.domain.usecase.scheduling.SessionPace
import com.kaixu.domain.usecase.scheduling.WorkSessionSlot
import com.kaixu.domain.usecase.scheduling.WorkSessionSuggestions

@Composable
internal fun PlannerWorkload(
    planner: SessionPlanner,
    data: WorkSessionSuggestions,
    slots: List<WorkSessionSlot>,
    enabled: Boolean,
    onFill: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val total = slots.sumOf { it.minutes }
    val work = remember(data, slots) { data.workload(slots) }
    val estimate = work.planningTarget
    val left = work.remainingMinutes
    val deadline = data.deadlineMillis
    val expired = deadline != null && deadline <= data.nowMillis
    val canFill = left != null && left > 0 && !expired && slots.size == planner.parts.size
    val window = planner.window
    val anchor = planner.displayed.slot?.endsAt ?: planner.displayed.date.atMinute(0)
    val dragging = planner.dragPreview != null
    val suggested = remember(data, window, slots, left, anchor, canFill, dragging) {
        if (left == null || !canFill || dragging) null
        else data.allocate(left, minOf(45, left), 10, SessionPace.COMPACT, window, slots, anchor)
    }
    val shortage = suggested?.missingMinutes ?: 0
    val risk = when {
        expired -> "截止时间已过，手动安排需再次确认"
        work.lateMinutes > 0 -> "${work.lateMinutes} 分钟超期，未计入预估"
        suggested?.truncated == true -> "本次最多预览 ${suggested.slots.size} 段"
        shortage > 0 && deadline != null && deadline <= data.pageEndMillis -> "按当前起点，截止前还差 $shortage 分钟"
        shortage > 0 -> "当前 7 天还差 $shortage 分钟"
        else -> null
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$total 分钟", Modifier.weight(1f).testTag("plan-total"), color = palette.ink,
                fontSize = 22.sp, fontWeight = FontWeight.Bold)
            if (estimate != null) Text((if (work.personalMinutes == null) "已覆盖" else "个人计划") +
                " ${work.coveredMinutes} / $estimate", fontSize = 12.sp, color = palette.muted)
        }
        val detail = listOfNotNull(
            work.completedMinutes.takeIf { it > 0 && work.personalMinutes == null }?.let { "已完成 $it" },
            work.scheduledMinutes.takeIf { it > 0 }?.let { "已排 $it" },
            work.draftMinutes.takeIf { work.savedMinutes > 0 || it != total }?.let { "本次计入 $it" },
        )
        if (detail.isNotEmpty()) Text(detail.joinToString("  ·  ") + " 分钟", Modifier.testTag("plan-coverage"),
            color = palette.muted, fontSize = 12.sp)
        if (estimate != null) {
            val label = when {
                work.coveredMinutes < estimate -> "还可安排 $left 分钟"
                work.excessMinutes > 0 -> "超出预估 ${work.excessMinutes} 分钟"
                else -> "已排满预计时长"
            }
            if (canFill) {
                Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp))
                    .padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(label, Modifier.testTag("plan-budget"), fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold, color = palette.ink)
                    if (suggested != null && suggested.slots.isNotEmpty()) {
                        val end = RecordTimeFormatter.formatDateTimeCompact(suggested.slots.last().endsAt)
                        Text("可加 ${suggested.slots.size} 段  ·  $end 结束", Modifier.testTag("plan-fill-summary"),
                            fontSize = 12.sp, color = palette.muted)
                    }
                    if (risk != null) Text(risk, Modifier.testTag("plan-risk"), fontSize = 12.sp, color = palette.liveAccent)
                    DesktopPillButton(if (shortage > 0) "查看补救方案" else "预览智能补齐", onFill,
                        Modifier.fillMaxWidth().testTag("plan-fill"), DesktopPillTone.SOFT, enabled = enabled)
                }
            } else Text(label, Modifier.testTag("plan-budget"), fontSize = 13.sp,
                color = if (work.excessMinutes > 0) palette.liveAccent else palette.sessionAccent)
        }
        if (risk != null && !canFill) Text(risk, Modifier.testTag("plan-risk"), fontSize = 12.sp,
            lineHeight = 17.sp, color = palette.liveAccent)
        else if (work.elapsedMinutes > 0) Text("已过未完成的 ${work.elapsedMinutes} 分钟不计入",
            fontSize = 12.sp, lineHeight = 17.sp, color = palette.muted)
    }
}
