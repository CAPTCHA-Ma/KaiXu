package com.kaixu.desktop.presentation.ui.scheduling

import com.kaixu.domain.model.scheduling.milestoneSummary
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.usecase.scheduling.WeekChange
import java.time.LocalDate

private fun List<WorkSession>.totals() = groupBy { dayOf(it.startsAt) }.mapValues { (_, slots) ->
    slots.sumOf { (it.endsAt - it.startsAt) / MINUTE_MS }
}

@Composable
internal fun WeekDiff(
    changes: List<WeekChange>, tasks: List<Task>, modifier: Modifier, compare: Boolean = false,
    warnings: Map<String, String> = emptyMap(),
) {
    val p = currentKaiXuPalette
    val groups = remember(changes) { changes.groupBy { it.session.taskId } }
    var filter by remember(changes) { mutableStateOf<String?>(null) }
    val rows = groups[filter] ?: changes
    val before = remember(rows) { rows.mapNotNull { it.before }.totals() }
    val after = remember(rows) { rows.mapNotNull { it.after }.totals() }
    var date by remember(filter, changes) { mutableStateOf<LocalDate?>(null) }
    var showKept by remember(changes) { mutableStateOf(false) }
    val kept = rows.count { it.before == it.after }
    val visible = rows.filter { (showKept || kept == rows.size || it.before != it.after) &&
        (date == null || it.before?.let { s -> dayOf(s.startsAt) } == date || it.after?.let { s -> dayOf(s.startsAt) } == date) }
    val additionsOnly = !compare && visible.isNotEmpty() && visible.all { it.before == null }
    val state = rememberLazyListState()
    LaunchedEffect(filter, date, showKept) { state.scrollToItem(0) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (compare && rows.isNotEmpty()) {
            DayComparison(before, after, date) { date = if (it == date) null else it }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            var menu by remember { mutableStateOf(false) }
            Box(Modifier.widthIn(max = 220.dp)) {
                val options = remember(tasks, groups) { listOf<Task?>(null) + tasks.filter { it.id in groups } }
                val current = tasks.find { it.id == filter }
                DesktopDropdownTrigger(
                    label = current?.title ?: "全部任务",
                    expanded = menu,
                    onClick = { menu = !menu },
                    modifier = Modifier.testTag("week-filter"),
                )
                DesktopFloatingDropdown(
                    expanded = menu,
                    items = options,
                    selectedItem = current,
                    itemLabel = { it?.title ?: "全部任务" },
                    onSelect = { filter = it?.id },
                    onDismissRequest = { menu = false },
                    alignment = Alignment.TopStart,
                    yOffsetDp = 36.dp,
                    minWidth = 160.dp,
                    maxWidth = 260.dp,
                )
            }
            val caption = if (additionsOnly) "新增 ${visible.size} 段  ·  ${durationLabel(after.values.sum())}"
            else visible.groupingBy { it.label }.eachCount().entries.joinToString("    ") { "${it.key} ${it.value}" }
            Text(caption, Modifier.weight(1f), color = p.muted, fontSize = 13.sp)
            if (date != null) DesktopPillButton("全部日期", { date = null }, tone = DesktopPillTone.SOFT)
            if (kept in 1 until rows.size) DesktopPillButton(if (showKept) "隐藏未变时段" else "另有 $kept 段未变",
                { showKept = !showKept }, Modifier.testTag("week-kept"), DesktopPillTone.GHOST)
        }
        if (visible.isEmpty()) Text("没有需要调整的时段", color = p.muted)
        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize().padding(end = 8.dp), state, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(visible.groupBy { it.session.taskId }.entries.toList(), key = { it.key.orEmpty() }) { (id, items) ->
                    val task = tasks.find { it.id == id }
                    val tint = weekColor(tasks.indexOf(task))
                    if (additionsOnly) {
                        NewTaskSlots(task, items.map { it.session }, tint, warnings)
                        return@items
                    }
                    Column(Modifier.fillMaxWidth().border(1.dp, p.muted.copy(alpha = .14f), RoundedCornerShape(13.dp))) {
                        Row(Modifier.fillMaxWidth().background(tint.copy(alpha = .055f), RoundedCornerShape(topStart = 13.dp, topEnd = 13.dp))
                            .padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(9.dp).background(tint, RoundedCornerShape(3.dp)))
                            Spacer(Modifier.width(9.dp))
                            Text(task?.title ?: "已有安排", Modifier.weight(1f), fontWeight = FontWeight.Bold, color = p.ink,
                                fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val group = groups.getValue(id)
                            val from = group.mapNotNull { it.before }.totals().values.sum()
                            val until = group.mapNotNull { it.after }.totals().values.sum()
                            val caption = when {
                                compare && from != until -> "${durationLabel(from)} → ${durationLabel(until)}"
                                compare -> "共 ${durationLabel(until)}"
                                else -> "${items.size} 段"
                            }
                            Text(caption, color = p.muted, fontSize = 12.sp)
                        }
                        items.forEach { item ->
                            Row(Modifier.fillMaxWidth().testTag("change-${item.session.id}").padding(horizontal = 16.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                val old = item.before
                                val new = item.after
                                val color = when {
                                    new == null -> p.liveAccent
                                    old == null -> p.sessionAccent
                                    old == new -> p.muted
                                    else -> p.primary
                                }
                                Text(item.label, Modifier.width(40.dp), color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                fun format(slot: WorkSession): String {
                                    val day = dayOf(slot.startsAt)
                                    val end = dayOf(slot.endsAt)
                                    val year = if (day.year != end.year || old != null && new != null &&
                                        dayOf(old.startsAt).year != dayOf(new.startsAt).year) "${day.year}/" else ""
                                    val until = if (day == end) millisToClock(slot.endsAt) else
                                        "${end.year}/${end.monthValue}/${end.dayOfMonth}  ${millisToClock(slot.endsAt)}"
                                    return "$year${day.monthValue}/${day.dayOfMonth}  ${day.weekday()}    ${millisToClock(slot.startsAt)} – $until"
                                }
                                if (old != null && new != null && (old.startsAt != new.startsAt || old.endsAt != new.endsAt)) {
                                    Text(format(old), Modifier.weight(1f), color = p.muted, fontSize = 13.sp)
                                    Text("→", color = p.muted)
                                }
                                val warning = warnings[item.session.id]
                                Column(Modifier.weight(1f)) {
                                    Text(format(item.session),
                                        color = if (warning != null) p.liveAccent else if (new == null) p.muted else p.ink,
                                        fontWeight = FontWeight.Medium, fontSize = 14.sp)
                                    if (warning != null) Text(warning, color = p.liveAccent, fontSize = 12.sp)
                                }
                                val stage = item.session.milestoneSummary(task)
                                if (stage != null) Text(stage, Modifier.widthIn(max = 110.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, color = p.muted, fontSize = 12.sp)
                                if (new?.isLocked == true && item.label != "锁定") Text("已锁定", color = p.muted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun NewTaskSlots(task: Task?, slots: List<WorkSession>, tint: Color, warnings: Map<String, String>) {
    val p = currentKaiXuPalette
    val byDay = slots.sortedBy { it.startsAt }.groupBy { dayOf(it.startsAt) }
    val minutes = slots.sumOf { (it.endsAt - it.startsAt) / MINUTE_MS }
    HorizontalDivider(color = p.muted.copy(alpha = .15f))
    val total = "${durationLabel(minutes)}  ·  ${slots.size} 段"
    val title = task?.title ?: "已有安排"
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp, start = 4.dp)) {
        val compact = maxWidth < 560.dp
        @Composable fun times(modifier: Modifier) {
            Column(modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 14.dp)) {
                byDay.forEach { (day, daySlots) ->
                    Row(Modifier.fillMaxWidth()) {
                        Text("${day.monthValue}/${day.dayOfMonth}  ${day.weekday()}", Modifier.width(102.dp), color = p.muted, fontSize = 14.sp)
                        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            daySlots.forEach { slot ->
                                val end = if (slot.endsAt == day.atMinute(1440)) "24:00" else millisToClock(slot.endsAt)
                                val stage = slot.milestoneSummary(task)
                                val detail = listOfNotNull(stage, "已锁定".takeIf { slot.isLocked }).joinToString(" · ")
                                Column(Modifier.testTag("change-${slot.id}")) {
                                    val warning = warnings[slot.id]
                                    Text("${millisToClock(slot.startsAt)} – $end", fontSize = 14.sp,
                                        color = if (warning == null) p.ink else p.liveAccent, fontWeight = FontWeight.Medium)
                                    if (warning != null) Text(warning, color = p.liveAccent, fontSize = 12.sp)
                                    if (detail.isNotEmpty()) Text(detail, color = p.muted, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Spacer(Modifier.size(4.dp, 16.dp).background(tint, RoundedCornerShape(2.dp)))
                    Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = p.ink, fontSize = 14.sp)
                    Text(total, color = p.muted, fontSize = 12.sp)
                }
                times(Modifier.fillMaxWidth().padding(start = 12.dp))
            }
        } else {
            Row {
                Spacer(Modifier.padding(top = 4.dp).size(4.dp, 36.dp).background(tint, RoundedCornerShape(2.dp)))
                Column(Modifier.fillMaxWidth(.29f).padding(start = 12.dp, end = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, fontWeight = FontWeight.SemiBold, color = p.ink, fontSize = 15.sp)
                    Text(total, color = p.muted, fontSize = 13.sp)
                }
                times(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DayComparison(before: Map<LocalDate, Long>, after: Map<LocalDate, Long>, date: LocalDate?, pick: (LocalDate) -> Unit) {
    val p = currentKaiXuPalette
    val days = (before.keys + after.keys).sorted()
    val maximum = (before.values + after.values).maxOrNull()?.coerceAtLeast(1) ?: 1
    val old = p.muted.copy(alpha = .36f)
    Row(Modifier.fillMaxWidth().background(p.muted.copy(alpha = .046f), RoundedCornerShape(14.dp)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(146.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("每日工时 · 分", color = p.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            listOf(old to "原草案", p.primary to "新草案").forEach { (color, name) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(color, RoundedCornerShape(3.dp)))
                    Text(name, Modifier.padding(start = 6.dp), color = p.muted, fontSize = 12.sp)
                }
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val width = (maxWidth / days.size).coerceAtLeast(83.dp)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                days.forEach { day ->
                    val a = before[day] ?: 0L
                    val b = after[day] ?: 0L
                    Column(Modifier.width(width).background(if (day == date) p.primarySoft else Color.Transparent,
                        RoundedCornerShape(9.dp)).clickable { pick(day) }.testTag("compare-$day").padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (a == b) "$b" else "$a → $b", color = if (day == date) p.primary else p.ink,
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Row(Modifier.height(64.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                            listOf(a to old, b to p.primary).forEach { (value, color) ->
                                Box(Modifier.width(18.dp).height(56.dp * (value.toFloat() / maximum))
                                    .background(color, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)))
                            }
                        }
                        Text("${day.monthValue}/${day.dayOfMonth}  ${day.weekday()}", Modifier.padding(top = 6.dp),
                            fontSize = 12.sp, color = p.muted)
                    }
                }
            }
        }
    }
}
