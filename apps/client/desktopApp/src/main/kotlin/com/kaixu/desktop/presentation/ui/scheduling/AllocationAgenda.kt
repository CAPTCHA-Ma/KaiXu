package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.domain.usecase.scheduling.*
import java.time.LocalDate

@Composable
internal fun AllocationAgenda(
    data: WorkSessionSuggestions,
    request: AllocationRequest,
    reserved: List<WorkSessionSlot>,
    settings: AllocationSettings?,
    preview: AllocationPreview?,
    error: String?,
    comparison: AllocationAlternative?,
    onTry: (AllocationAlternative) -> Unit,
    onRestore: () -> Unit,
    modifier: Modifier,
) {
    val palette = currentKaiXuPalette
    val plan = preview?.plan
    val slots = plan?.slots.orEmpty()
    val due = data.deadlineMillis
    val past = due != null && due <= data.nowMillis
    val inWeek = due != null && due <= data.pageEndMillis
    val warning = when {
        error != null -> error
        past -> "任务已过截止时间"
        plan == null -> null
        plan.truncated -> "一次最多预览 $MAX_PREVIEW_PARTS 段，剩余 ${plan.missingMinutes} 分钟"
        plan.missingMinutes > 0 -> (if (inWeek) "截止前" else "当前 7 天") + "还差 ${plan.missingMinutes} 分钟"
        else -> null
    }
    val kept = data.workload(reserved)
    val projected = data.workload(reserved + slots)
    val days = remember(slots) { slots.groupBy { dayOf(it.startsAt) } }
    var filter by remember(plan) { mutableStateOf<LocalDate?>(null) }
    Column(modifier.background(DesktopSurfaceTokens.SubCardBg).padding(horizontal = 22.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            @Composable fun RowScope.metric(title: String, value: String, tag: String, color: Color = palette.ink) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, fontSize = 12.sp, color = palette.muted)
                    Text(value, Modifier.testTag(tag), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = color)
                }
            }
            if (request.append) {
                metric("已覆盖", "${kept.coveredMinutes} 分钟", "plan-kept")
                metric("本次新增", "${plan?.allocatedMinutes ?: 0} 分钟", "plan-allocated", palette.sessionAccent)
                metric(if (kept.personalMinutes == null) "补齐后 / 总预估" else "补齐后 / 本人剩余",
                    "${projected.coveredMinutes} / ${kept.planningTarget}", "plan-projection")
            } else {
                if (warning == null) {
                    metric("工作时长", "${plan?.allocatedMinutes} 分钟", "plan-allocated")
                    metric("安排节奏", "${days.size} 天 · ${slots.size} 段", "plan-count")
                    val rest = days.values.sumOf { it.size - 1 } * (settings?.breakMinutes ?: 0)
                    metric("日内预留休息", "$rest 分钟", "plan-breaks")
                } else {
                    metric("拆分目标", "${request.minutes} 分钟", "plan-requested")
                    metric("可安排", "${plan?.allocatedMinutes ?: 0} 分钟", "plan-allocated", palette.sessionAccent)
                    metric("分配到", "${days.size} 天 · ${slots.size} 段", "plan-count")
                }
            }
        }
        if (warning != null) {
            Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(warning, Modifier.testTag("plan-shortage"), color = palette.liveAccent,
                    fontWeight = FontWeight.Bold, fontSize = 15.sp)
                if (settings != null && plan != null && !plan.truncated && !past) {
                    val free = remember(data, settings, reserved) {
                        data.freeTime(settings.window, reserved, settings.start).sumOf { it.minutes }
                    }
                    val loss = free - plan.allocatedMinutes
                    val detail = if (loss > 0) "扣除休息和零散空档 $loss 分钟" else "已用尽可用时间"
                    Text("可用空档 $free 分钟，$detail", fontSize = 12.sp, color = palette.muted)
                    preview.alternatives.forEachIndexed { i, option ->
                        DesktopHairlineDivider()
                        Remedy(settings, plan, option, i, onTry)
                    }
                    if (preview.alternatives.isEmpty()) Text(
                        if (inWeek) "可先安排可用部分，或返回调整截止时间" else "可先安排本周，再翻页补齐",
                        fontSize = 12.sp, color = palette.muted)
                }
            }
        }
        if (comparison != null && plan != null) {
            Row(Modifier.fillMaxWidth().background(palette.sessionTint, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                val gain = plan.allocatedMinutes - comparison.plan.allocatedMinutes
                Text("试排多出 $gain 分钟   ·   缺口 ${comparison.plan.missingMinutes} → ${plan.missingMinutes} 分钟",
                    Modifier.weight(1f).testTag("plan-improvement"), fontSize = 13.sp,
                    color = palette.sessionAccent, fontWeight = FontWeight.SemiBold)
                DesktopPillButton("还原方案", onRestore, Modifier.testTag("plan-recover-undo"),
                    padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp))
            }
        }
        if (slots.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(when {
                    error != null -> "修正时间后，方案会自动更新"
                    past -> "可以返回手动安排，保存时需确认超期"
                    else -> "当前范围没有可安排的空档"
                }, Modifier.testTag("plan-split-empty"), color = palette.muted, fontSize = 13.sp)
            }
        } else {
            val last = RecordTimeFormatter.formatDateTimeCompact(slots.last().endsAt)
            val outcome = when {
                warning != null -> "可安排的时段"
                projected.lateMinutes > 0 -> "另有 ${projected.lateMinutes} 分钟超期"
                (projected.remainingMinutes ?: 0) > 0 -> "全任务仍需 ${projected.remainingMinutes} 分钟"
                projected.excessMinutes > 0 -> "超出总预估 ${projected.excessMinutes} 分钟"
                plan?.balancedFallback == true -> "空档受限，已集中安排"
                request.append -> "已补齐预估"
                inWeek -> "可在截止前排完"
                else -> "本次可排完"
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(outcome, Modifier.testTag(if (warning == null) "plan-feasible" else "plan-partial"),
                    fontWeight = FontWeight.SemiBold, color = palette.ink, fontSize = 13.sp)
                Text("$last 结束", Modifier.weight(1f), fontSize = 12.sp, color = palette.muted)
                if (filter != null) DesktopPillButton("显示全部", { filter = null }, Modifier.testTag("plan-show-all"),
                    DesktopPillTone.GHOST, padding = PaddingValues(0.dp))
                else if (days.size > 1) Text("点日期筛选", fontSize = 12.sp, color = palette.muted)
            }
            val rows = remember(data, slots, reserved, request, filter) {
                val keptRows = if (request.append) reserved.map { AgendaSlot(it, true) } else emptyList()
                val bookings = if (request.append) data.sameTaskSlots.filter { it.endsAt > data.nowMillis && dayOf(it.startsAt) in days }
                    .map { AgendaSlot(it, true, booked = true) } else emptyList()
                (slots.map { AgendaSlot(it, false) } + keptRows + bookings).sortedBy { it.slot.startsAt }
                    .filter { filter == null || filter == it.day }
            }
            key(plan, filter) {
                val scroll = rememberLazyListState()
                Box(Modifier.fillMaxWidth().weight(1f, fill = false).background(Color.White, RoundedCornerShape(14.dp))) {
                    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 14.dp), state = scroll,
                        contentPadding = PaddingValues(vertical = 6.dp)) {
                        itemsIndexed(rows) { index, row ->
                            val previous = rows.getOrNull(index - 1)
                            val newDay = previous?.day != row.day
                            if (index != 0 && newDay) DesktopHairlineDivider()
                            val daySlots = days[row.day].orEmpty()
                            val number = if (row.kept) null else slots.indexOf(row.slot)
                            AgendaRow(row, number, newDay, daySlots.sumOf { it.minutes }, days.size > 1,
                                filter == row.day, previous?.slot, settings?.breakMinutes ?: 0, request.append,
                                expanded = rows.size <= 5 && warning == null && comparison == null) {
                                filter = if (filter == row.day) null else row.day
                            }
                        }
                    }
                    Box(Modifier.matchParentSize().padding(vertical = 12.dp, horizontal = 4.dp)) {
                        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
                    }
                }
            }
            if (filter == null && warning == null && comparison == null && settings != null) {
                val insight = remember(data, settings, slots, reserved) {
                    allocationInsight(data, settings, slots, reserved, request.append)
                }
                if (insight != null) Text(insight, Modifier.testTag("plan-insight").padding(horizontal = 4.dp),
                    fontSize = 12.sp, lineHeight = 18.sp, color = palette.muted)
            }
        }
    }
}

private fun allocationInsight(
    data: WorkSessionSuggestions,
    settings: AllocationSettings,
    slots: List<WorkSessionSlot>,
    reserved: List<WorkSessionSlot>,
    append: Boolean,
): String? {
    if (append) {
        val start = RecordTimeFormatter.formatDateTimeCompact(slots.first().startsAt)
        return "保留 ${reserved.size} 段草稿，从 $start 起新增 ${slots.size} 段。"
    }
    val totals = slots.groupBy { dayOf(it.startsAt) }.mapValues { (_, day) -> day.sumOf { it.minutes } }
    if (settings.pace == SessionPace.BALANCED && totals.size > 1) {
        val low = totals.minBy { it.value }
        val rest = totals.values.sum() - low.value
        if (totals.values.max() - low.value > 1) {
            val date = RecordTimeFormatter.formatMonthDay(low.key.toString())
            return "$date 安排 ${low.value} 分钟，剩余 $rest 分钟分到其他 ${totals.size - 1} 天。"
        }
        return "每天安排 ${totals.values.min()} 至 ${totals.values.max()} 分钟。"
    }
    val busy = data.occupied.firstOrNull { it.startsAt >= slots.first().endsAt && it.endsAt <= slots.last().startsAt }
        ?: return null
    return "已避开已有日程   " + RecordTimeFormatter.formatDateTimeCompact(busy.startsAt) + " – " +
        RecordTimeFormatter.formatClock(busy.endsAt)
}

@Composable
private fun Remedy(
    base: AllocationSettings,
    plan: SessionAllocation,
    option: AllocationAlternative,
    index: Int,
    onTry: (AllocationAlternative) -> Unit,
) {
    val palette = currentKaiXuPalette
    val next = option.settings
    val first = option.plan.slots.first().startsAt
    val gain = option.plan.allocatedMinutes - plan.allocatedMinutes
    val label = when {
        next.breakMinutes != base.breakMinutes -> "休息改为 ${next.breakMinutes} 分钟"
        next.start != base.start -> "提前到 ${RecordTimeFormatter.formatDateTimeCompact(first)}"
        else -> "扩至 ${minuteToClock(next.window.startMinute)} – ${endClock(next.window.endMinute)}"
    }
    val result = if (option.plan.missingMinutes > 0) "还差 ${option.plan.missingMinutes} 分钟" else "可排完"
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.weight(1f), color = palette.ink, fontSize = 13.sp)
        Text("+$gain 分钟 · $result", fontSize = 12.sp, color = palette.sessionAccent, fontWeight = FontWeight.SemiBold)
        DesktopPillButton("试排", { onTry(option) },
            Modifier.testTag(if (index == 0) "plan-recover" else "plan-recover-$index")
                .semantics { contentDescription = "试排，$label，可增加 $gain 分钟" },
            DesktopPillTone.SOFT, padding = PaddingValues(horizontal = 13.dp, vertical = 4.dp))
    }
}

private data class AgendaSlot(val slot: WorkSessionSlot, val kept: Boolean, val booked: Boolean = false) {
    val day = dayOf(slot.startsAt)
}

@Composable
private fun AgendaRow(
    row: AgendaSlot,
    number: Int?,
    newDay: Boolean,
    minutes: Long,
    canFilter: Boolean,
    active: Boolean,
    previous: WorkSessionSlot?,
    pause: Int,
    append: Boolean,
    expanded: Boolean,
    onDay: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val day = row.day
    val slot = row.slot
    val tag = if (number != null) "plan-preview-$number" else "plan-preserved-${slot.startsAt}"
    val sameDay = previous != null && dayOf(previous.startsAt) == day
    val gap = if (sameDay) (slot.startsAt - requireNotNull(previous).endsAt) / MINUTE_MS else 0
    val tone = if (row.kept) palette.muted else palette.sessionAccent
    Row(Modifier.fillMaxWidth().testTag(tag).heightIn(min = if (expanded) 60.dp else 36.dp)
        .padding(vertical = if (newDay) 6.dp else 3.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1.05f)) {
            if (newDay) {
                val interaction = remember { MutableInteractionSource() }
                val hover by interaction.collectIsHoveredAsState()
                val selectable = minutes > 0 && canFilter
                Column(Modifier.testTag("plan-load-$day")
                    .semantics { selected = active; contentDescription = "$day，$minutes 分钟" }
                    .desktopInteractive(interaction, enabled = selectable, onClick = onDay)
                    .background(if (active || hover) palette.primarySoft else Color.Transparent, RoundedCornerShape(6.dp))
                    .padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text("${day.monthValue}/${day.dayOfMonth}  ${RecordTimeFormatter.weekdayLabel(day.toString())}",
                        color = if (selectable) palette.primary else palette.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 17.sp)
                    if (minutes > 0) Text(if (append) "新增 $minutes 分钟" else "$minutes 分钟", fontSize = 12.sp, lineHeight = 16.sp, color = palette.muted)
                }
            }
        }
        Box(Modifier.size(7.dp).background(tone, CircleShape))
        Text(RecordTimeFormatter.formatClockRange(slot.startsAt, slot.endsAt) +
            if (dayOf(slot.endsAt) > day) " +1天" else "", Modifier.weight(1.55f),
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (row.kept) palette.muted else palette.ink)
        Text("${slot.minutes} 分钟", Modifier.weight(.8f), color = palette.muted, fontSize = 13.sp)
        Text(when {
            row.booked -> "已保存"
            row.kept -> "保留"
            gap > 0 && gap == pause.toLong() -> "休息 $gap 分后"
            gap > 0 -> "间隔 $gap 分"
            append -> "新增"
            else -> ""
        }, Modifier.weight(.88f), fontSize = 12.sp, color = tone)
    }
}
