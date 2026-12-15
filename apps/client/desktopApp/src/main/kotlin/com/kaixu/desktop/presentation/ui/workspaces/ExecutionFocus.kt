package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.usecase.workspaces.WorkspaceOverview
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import com.kaixu.desktop.presentation.ui.scheduling.CalendarChevronGlyph
import kotlin.math.roundToInt

private data class TaskFocus(val id: String, val sessions: List<WorkSession>, val millis: Long)

@Composable
internal fun FocusBreakdown(overview: WorkspaceOverview, actions: SessionActions) {
    val palette = currentKaiXuPalette
    val focus = overview.execution.focusMillisBySession
    val total = overview.execution.focusMillis
    val tasks = remember(overview.workSessions, focus) {
        overview.workSessions.asReversed().filter { it.id in focus }.groupBy { requireNotNull(it.taskId) }
            .map { (id, items) -> TaskFocus(id, items, items.sumOf { focus.getValue(it.id) }) }
            .sortedByDescending { it.millis }
    }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = listOf(palette.primary, palette.sessionAccent, palette.sharedAccent, Color(0xFF8975D6))
    val other = palette.subtle
    val rank = remember(tasks) { tasks.mapIndexed { i, task -> task.id to i }.toMap() }
    DetailPanes(side = {
        Box(Modifier.fillMaxWidth().padding(top = 38.dp, bottom = 22.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.sizeIn(maxWidth = 172.dp, maxHeight = 172.dp).fillMaxWidth().aspectRatio(1f).padding(8.dp)) {
                val stroke = 13.dp.toPx()
                if (total == 0L) drawCircle(DesktopSurfaceTokens.NeutralBorder, style = Stroke(stroke))
                var start = -90f
                // 只给最主要的四项独立配色，长尾合并成一段，明细仍保留全部任务。
                for (index in 0..minOf(colors.size, tasks.lastIndex)) {
                    val sweep = if (index == colors.size) 270f - start else 360f * tasks[index].millis / total
                    val gap = if (tasks.size < 2) 0f else minOf(sweep * .12f, 2f)
                    drawArc(colors.getOrElse(index) { other }, start + gap / 2, sweep - gap, false, style = Stroke(stroke))
                    start += sweep
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(duration(total).replace(" ", ""), Modifier.testTag("execution-headline"),
                    fontSize = if (duration(total).length < 12) 18.sp else 14.sp, color = palette.ink, fontWeight = FontWeight.Bold)
                Text("累计专注", fontSize = 12.sp, color = palette.muted)
            }
        }
        Text("${tasks.size} 项任务   ·   ${focus.size} 个时段", Modifier.align(Alignment.CenterHorizontally),
            fontSize = 13.sp, color = palette.muted)
        if (tasks.size > colors.size) Text("灰色为其余任务", Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp),
            fontSize = 12.sp, color = palette.muted)
    }) {
        if (tasks.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 44.dp, top = 8.dp, bottom = 14.dp)) {
                Text("任务", Modifier.weight(1f), color = palette.muted, fontSize = 12.sp)
                Text("占比", Modifier.width(99.dp), color = palette.muted, fontSize = 12.sp)
                Text("专注时长", color = palette.muted, fontSize = 12.sp)
            }
            DesktopHairlineDivider()
        }
        // 展开记录作为独立列表项，即使同一任务有大量历史时段也按需渲染。
        val entries = remember(tasks, selected) {
            buildList<Pair<TaskFocus, WorkSession?>> {
                for (task in tasks) {
                    add(task to null)
                    if (task.id == selected) task.sessions.forEach { add(task to it) }
                }
            }
        }
        DetailList(entries, { (task, item) -> if (item == null) "task-${task.id}" else "session-${item.id}" },
            "还没有专注记录。可以从工作时段详情开始计时。", divider = false) { (task, item) ->
            val source = remember { MutableInteractionSource() }
            val hover by source.collectIsHoveredAsState()
            if (item == null) {
                val open = selected == task.id
                val share = 100.0 * task.millis / total
                val percentage = if (share < 1) "<1%" else "${share.roundToInt()}%"
                val color = colors.getOrElse(rank.getValue(task.id)) { other }
                Row(Modifier.fillMaxWidth().testTag("execution-focus-${task.id}")
                    .semantics { stateDescription = if (open) "已展开" else "已收起" }
                    .desktopInteractive(source, pressScale = .99f) { selected = if (open) null else task.id }
                    .background(if (hover) DesktopSurfaceTokens.SubCardBg else Color.Transparent, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 19.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(10.dp).background(color, CircleShape))
                    Text(overview.sessionTaskTitles[task.id].orEmpty(), Modifier.weight(1f),
                        color = palette.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    Text(percentage, Modifier.width(45.dp), fontSize = 13.sp, color = palette.muted)
                    Box(Modifier.width(92.dp), contentAlignment = Alignment.CenterEnd) {
                        Text(duration(task.millis), color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    CalendarChevronGlyph(true, palette.muted, Modifier.size(14.dp).rotate(if (open) 90f else 0f))
                }
            } else {
                Row(Modifier.fillMaxWidth().background(DesktopSurfaceTokens.SubCardBg, RoundedCornerShape(10.dp))
                    .padding(start = 30.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).testTag("execution-session-${item.id}")
                        .desktopInteractive(source, pressScale = .99f) { actions.details(item) }
                        .padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("计划 ${item.planTime()}", Modifier.weight(1f), fontSize = 13.sp,
                            color = if (hover) palette.primary else palette.muted)
                        Text("专注 " + duration(focus.getValue(item.id)), fontSize = 13.sp, color = palette.ink)
                    }
                    MoreActions(item, actions)
                }
            }
        }
        if (tasks.isNotEmpty()) Text("按已确认的专注时间统计，保留取消前的记录。", Modifier.padding(start = 8.dp, top = 8.dp),
            fontSize = 12.sp, color = palette.muted)
    }
}
