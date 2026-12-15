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
import androidx.compose.ui.geometry.Offset
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.records.RecordMenuIconKind
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.desktop.presentation.ui.scheduling.SessionOperation
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import com.kaixu.domain.usecase.workspaces.ExecutionDay

internal class SessionActions(
    val editable: Boolean,
    private val manage: (SessionRequest) -> Unit,
    private val open: (LocalRecordTarget) -> Unit,
) {
    fun details(item: WorkSession) = open(LocalRecordTarget(RecordKind.SESSION, item.id))
    fun request(item: WorkSession, operation: SessionOperation) = manage(SessionRequest(item, operation))
}

@Composable
internal fun MoreActions(item: WorkSession, actions: SessionActions) {
    if (!actions.editable) return
    val palette = currentKaiXuPalette
    val source = remember { MutableInteractionSource() }
    val hover by source.collectIsHoveredAsState()
    Row(Modifier.size(32.dp).testTag("execution-manage-${item.id}").semantics { contentDescription = "管理工作时段" }
        .desktopInteractive(source) { actions.request(item, SessionOperation.MANAGE) }
        .background(if (hover) palette.primarySoft else Color.Transparent, CircleShape),
        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { Box(Modifier.size(3.dp).background(if (hover) palette.primary else palette.muted, CircleShape)) }
    }
}

@Composable
internal fun WeekAgenda(overview: WorkspaceOverview, actions: SessionActions) {
    val palette = currentKaiXuPalette
    val stats = overview.execution
    val days = stats.days
    var date by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = days.firstOrNull { it.date == date } ?: days.firstOrNull { it.sessions.isNotEmpty() } ?: days.first()
    DetailPanes(side = {
        DetailTotal("七天共 ${stats.weekSessionCount} 段", duration(stats.weekMillis))
        days.forEachIndexed { index, day ->
            val label = when (index) {
                0 -> "今天"
                1 -> "明天"
                else -> RecordTimeFormatter.weekdayLabel(day.date)
            }
            SideChoice("$label   ${day.date.takeLast(5).replace('-', '/')}",
                if (day.busyMillis == 0L) "—" else duration(day.busyMillis).replace(" ", ""),
                day == selected, "execution-day-${day.date}", compact = true) { date = day.date }
        }
    }) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 14.dp, top = 7.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(RecordTimeFormatter.formatDateWithWeekday(selected.date, days.first().date), Modifier.weight(1f),
                color = palette.ink, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            if (selected.sessions.isNotEmpty()) Text("${selected.sessions.size} 个时段",
                color = palette.muted, fontSize = 13.sp)
        }
        key(selected.date) {
            DetailList(selected.sessions, { it.id }, "这一天没有待执行的时段", divider = false) { item ->
                AgendaItem(item, selected, overview, actions)
            }
        }
        val overlap = selected.sessions.any { it.id in stats.overlapIds }
        val clipped = selected.sessions.any { item ->
            val slot = selected.portionOf(item)
            slot.startsAt != item.startsAt || slot.endsAt != item.endsAt
        }
        if (overlap || clipped) {
            val notes = listOfNotNull(if (overlap) "重叠时间只计算一次" else null,
                if (clipped && actions.editable) "管理操作会应用到完整时段" else null)
            Text(notes.joinToString("   ·   "), Modifier.padding(start = 8.dp), fontSize = 12.sp, color = palette.muted)
        }
    }
}

@Composable
private fun AgendaItem(item: WorkSession, day: ExecutionDay, overview: WorkspaceOverview, actions: SessionActions) {
    val palette = currentKaiXuPalette
    val slot = day.portionOf(item)
    val from = RecordTimeFormatter.formatClock(slot.startsAt)
    val until = if (RecordZone.localDateOf(slot.endsAt) == day.date) RecordTimeFormatter.formatClock(slot.endsAt) else "24:00"
    val stats = overview.execution
    val alert = stats.needsReview(item)
    val color = if (alert) palette.liveAccent else palette.sessionAccent
    val cropped = item.startsAt != slot.startsAt || item.endsAt != slot.endsAt
    val note = listOfNotNull(
        if (cropped) "完整时段 ${duration(item.endsAt - item.startsAt)}" else null,
        item.note?.takeIf { it.isNotBlank() },
    ).joinToString("   ·   ")
    val source = remember { MutableInteractionSource() }
    val hover by source.collectIsHoveredAsState()
    Row(Modifier.fillMaxWidth().background(if (hover) DesktopSurfaceTokens.SubCardBg else Color.Transparent,
        RoundedCornerShape(10.dp)), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).testTag("execution-session-${item.id}").desktopInteractive(source, pressScale = .99f) {
            actions.details(item)
        }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$from – $until", Modifier.width(115.dp), color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Canvas(Modifier.width(22.dp).height(86.dp)) {
                val x = 7.dp.toPx()
                val radius = 4.dp.toPx()
                if (item != day.sessions.first()) drawLine(DesktopSurfaceTokens.NeutralBorder, Offset(x, 0f),
                    Offset(x, center.y - radius * 2), 1.5.dp.toPx())
                if (item != day.sessions.last()) drawLine(DesktopSurfaceTokens.NeutralBorder,
                    Offset(x, center.y + radius * 2), Offset(x, size.height), 1.5.dp.toPx())
                drawCircle(color, radius, Offset(x, center.y))
            }
            Column(Modifier.weight(1f).padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(overview.titleOf(item), color = palette.ink, fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (note.isNotEmpty()) Text(note, color = palette.muted, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(duration(slot.endsAt - slot.startsAt), color = palette.muted, fontSize = 13.sp)
                if (alert || item.startsAt <= stats.nowMillis) Text(stats.reason(item), color = color, fontSize = 12.sp)
            }
        }
        MoreActions(item, actions)
    }
}

private enum class SessionGroup(val label: String) {
    REVIEW("待跟进"), UPCOMING("待执行"), DONE("已完成"), CANCELLED("已取消")
}

@Composable
internal fun ExecutionQueue(overview: WorkspaceOverview, actions: SessionActions) {
    val stats = overview.execution
    val groups = mapOf(SessionGroup.REVIEW to stats.review, SessionGroup.UPCOMING to stats.ready,
        SessionGroup.DONE to stats.completed, SessionGroup.CANCELLED to stats.cancelled)
    var selected by rememberSaveable { mutableStateOf<SessionGroup?>(null) }
    val group = selected ?: groups.entries.firstOrNull { it.value.isNotEmpty() }?.key ?: SessionGroup.REVIEW
    val palette = currentKaiXuPalette
    DetailPanes(side = {
        DetailTotal("已完成时段", stats.valueFor(ExecutionPage.SESSIONS))
        groups.forEach { (option, items) ->
            SideChoice(option.label, items.size.toString(), group == option, "execution-sessions-$option") { selected = option }
        }
    }) {
        val review = group == SessionGroup.REVIEW
        key(group) {
            DetailList(groups.getValue(group), { it.id }, if (review) "所有时段都已核对" else "暂无${group.label}时段") { item ->
                val elapsed = item.endsAt <= stats.nowMillis
                val color = when {
                    review && elapsed -> palette.primary
                    review -> palette.liveAccent
                    group == SessionGroup.CANCELLED -> palette.muted
                    else -> palette.sessionAccent
                }
                val icon = when {
                    review && !elapsed -> RecordMenuIconKind.ALERT_FLAG
                    group == SessionGroup.DONE -> RecordMenuIconKind.CHECK
                    group == SessionGroup.CANCELLED -> RecordMenuIconKind.CLOSE_CIRCLE
                    else -> RecordMenuIconKind.CLOCK
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val source = remember { MutableInteractionSource() }
                    val hover by source.collectIsHoveredAsState()
                    Row(Modifier.weight(1f).testTag("execution-session-${item.id}")
                        .desktopInteractive(source, pressScale = .99f) { actions.details(item) }
                        .padding(vertical = 18.dp, horizontal = 6.dp), verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.size(36.dp).background(color.copy(alpha = .08f), CircleShape), contentAlignment = Alignment.Center) {
                            RecordVectorIcon(icon, color, Modifier.size(18.dp))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (review) Text(stats.reason(item), fontSize = 12.sp, color = color, fontWeight = FontWeight.SemiBold)
                            Text(overview.titleOf(item), color = if (hover) palette.primary else palette.ink, fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(item.planTime(), item.note).joinToString("   ·   "),
                                color = palette.muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (actions.editable && review && (elapsed || item.taskId in stats.byTaskId)) {
                        val operation = if (elapsed) SessionOperation.COMPLETE else SessionOperation.EDIT
                        DesktopPillButton(if (elapsed) "确认完成" else "调整时间", { actions.request(item, operation) },
                            Modifier.testTag("execution-resolve-${item.id}"), DesktopPillTone.SOFT)
                    } else Text(duration(item.endsAt - item.startsAt), color = palette.muted, fontSize = 13.sp)
                    MoreActions(item, actions)
                }
            }
        }
    }
}

internal fun WorkspaceOverview.titleOf(item: WorkSession) = sessionTaskTitles[item.taskId].orEmpty()

internal fun WorkSession.planTime(): String {
    val start = RecordTimeFormatter.formatDateTimeCompact(startsAt)
    val end = if (RecordZone.localDateOf(endsAt) == RecordZone.localDateOf(startsAt))
        RecordTimeFormatter.formatClock(endsAt) else RecordTimeFormatter.formatDateTimeCompact(endsAt)
    return "$start – $end"
}
