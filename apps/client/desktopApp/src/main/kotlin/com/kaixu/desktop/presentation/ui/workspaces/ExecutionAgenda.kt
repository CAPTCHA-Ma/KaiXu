package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.records.RecordMenuIconKind
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.desktop.presentation.ui.scheduling.SessionOperation
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.usecase.workspaces.ExecutionDay
import com.kaixu.domain.usecase.workspaces.WorkspaceOverview

internal class SessionActions(
    val editable: Boolean,
    private val manage: (SessionRequest) -> Unit,
    private val open: (LocalRecordTarget) -> Unit,
) {
    fun details(item: WorkSession) = open(LocalRecordTarget(RecordKind.SESSION, item.id))
    fun request(item: WorkSession, operation: SessionOperation) = manage(SessionRequest(item, operation))
}

@Composable
internal fun ManageSessionPill(item: WorkSession, actions: SessionActions) {
    if (!actions.editable) return
    DesktopPillButton(
        text = "管理",
        onClick = { actions.request(item, SessionOperation.MANAGE) },
        modifier = Modifier
            .testTag("execution-manage-${item.id}")
            .semantics { contentDescription = "管理工作时段" },
        tone = DesktopPillTone.GHOST,
        padding = PaddingValues(horizontal = 9.5.dp, vertical = 4.5.dp),
    )
}

@Composable
internal fun WeekAgenda(overview: WorkspaceOverview, actions: SessionActions) {
    val palette = currentKaiXuPalette
    val stats = overview.execution
    val days = stats.days
    var date by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = days.firstOrNull { it.date == date } ?: days.firstOrNull { it.sessions.isNotEmpty() } ?: days.first()

    DetailPanes(
        side = {
            DetailTotal("七天共 ${stats.weekSessionCount} 段", duration(stats.weekMillis))
            days.forEachIndexed { index, day ->
                val label = when (index) {
                    0 -> "今天"
                    1 -> "明天"
                    else -> RecordTimeFormatter.weekdayLabel(day.date)
                }
                SideChoice(
                    label = "$label  ${day.date.takeLast(5).replace('-', '/')}",
                    detail = if (day.busyMillis == 0L) "—" else duration(day.busyMillis).replace(" ", ""),
                    active = day == selected,
                    tag = "execution-day-${day.date}",
                    compact = true,
                ) { date = day.date }
            }
        },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 2.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = RecordTimeFormatter.formatDateWithWeekday(selected.date, days.first().date),
                modifier = Modifier.weight(1f),
                color = palette.ink,
                style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 17.sp),
            )
            if (selected.sessions.isNotEmpty()) {
                Text(
                    text = "${selected.sessions.size} 段",
                    color = palette.muted,
                    style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                )
            }
        }
        key(selected.date) {
            DetailList(selected.sessions, { it.id }, "当天无待执行时段") { item ->
                AgendaItem(item, selected, overview, actions)
            }
        }
    }
}

@Composable
private fun AgendaItem(
    item: WorkSession,
    day: ExecutionDay,
    overview: WorkspaceOverview,
    actions: SessionActions,
) {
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
    ).joinToString(" · ")

    WorkspacePorcelainCard(
        accent = color,
        cornerRadius = 11.dp,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .testTag("execution-session-${item.id}")
                .desktopInteractive(remember { MutableInteractionSource() }, pressScale = .992f) {
                    actions.details(item)
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$from – $until",
                modifier = Modifier.width(106.dp),
                color = palette.ink,
                style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            )
            Canvas(Modifier.width(20.dp).height(52.dp)) {
                val x = 6.dp.toPx()
                val radius = 3.8.dp.toPx()
                if (item != day.sessions.first()) {
                    drawLine(
                        DesktopSurfaceTokens.NeutralBorder,
                        Offset(x, 0f),
                        Offset(x, center.y - radius * 2),
                        1.5.dp.toPx(),
                    )
                }
                if (item != day.sessions.last()) {
                    drawLine(
                        DesktopSurfaceTokens.NeutralBorder,
                        Offset(x, center.y + radius * 2),
                        Offset(x, size.height),
                        1.5.dp.toPx(),
                    )
                }
                drawCircle(color, radius, Offset(x, center.y))
            }
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = overview.titleOf(item),
                    color = palette.ink,
                    style = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (note.isNotEmpty()) {
                    Text(
                        text = note,
                        color = palette.muted,
                        style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = duration(slot.endsAt - slot.startsAt),
                    color = palette.muted,
                    style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                )
                if (alert || item.startsAt <= stats.nowMillis) {
                    Text(
                        text = stats.reason(item),
                        color = color,
                        style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
        ManageSessionPill(item, actions)
    }
}

private enum class SessionGroup(val label: String) {
    REVIEW("待跟进"), UPCOMING("待执行"), DONE("已完成"), CANCELLED("已取消")
}

@Composable
internal fun ExecutionQueue(overview: WorkspaceOverview, actions: SessionActions) {
    val stats = overview.execution
    val groups = mapOf(
        SessionGroup.REVIEW to stats.review,
        SessionGroup.UPCOMING to stats.ready,
        SessionGroup.DONE to stats.completed,
        SessionGroup.CANCELLED to stats.cancelled,
    )
    var selected by rememberSaveable { mutableStateOf<SessionGroup?>(null) }
    val group = selected ?: groups.entries.firstOrNull { it.value.isNotEmpty() }?.key ?: SessionGroup.REVIEW
    val palette = currentKaiXuPalette

    DetailPanes(
        side = {
            DetailTotal("已完成时段", stats.valueFor(ExecutionPage.SESSIONS))
            groups.forEach { (option, items) ->
                SideChoice(option.label, items.size.toString(), group == option, "execution-sessions-$option") {
                    selected = option
                }
            }
        },
    ) {
        val review = group == SessionGroup.REVIEW
        key(group) {
            DetailList(
                values = groups.getValue(group),
                id = { it.id },
                empty = if (review) "所有时段均已核对" else "暂无${group.label}时段",
            ) { item ->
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
                WorkspacePorcelainCard(
                    accent = color,
                    cornerRadius = 11.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("execution-session-${item.id}")
                            .desktopInteractive(remember { MutableInteractionSource() }, pressScale = .992f) {
                                actions.details(item)
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        WorkspaceTintedIconBadge(accent = color, size = 32.dp, cornerRadius = 9.dp) {
                            RecordVectorIcon(icon, color, Modifier.size(16.dp))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            if (review) {
                                Text(
                                    text = stats.reason(item),
                                    style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = color,
                                )
                            }
                            Text(
                                text = overview.titleOf(item),
                                color = palette.ink,
                                style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = listOfNotNull(item.planTime(), item.note?.takeIf { it.isNotBlank() }).joinToString(" · "),
                                color = palette.muted,
                                style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (actions.editable && review && (elapsed || item.taskId in stats.byTaskId)) {
                        val operation = if (elapsed) SessionOperation.COMPLETE else SessionOperation.EDIT
                        DesktopPillButton(
                            text = if (elapsed) "确认完成" else "调整时间",
                            onClick = { actions.request(item, operation) },
                            modifier = Modifier.testTag("execution-resolve-${item.id}"),
                            tone = DesktopPillTone.SOFT,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                        )
                    } else {
                        Text(
                            text = duration(item.endsAt - item.startsAt),
                            color = palette.muted,
                            style = TextStyle(fontSize = 12.5.sp, fontFeatureSettings = "tnum"),
                        )
                    }
                    ManageSessionPill(item, actions)
                }
            }
        }
    }
}

internal fun WorkspaceOverview.titleOf(item: WorkSession) = sessionTaskTitles[item.taskId].orEmpty()

internal fun WorkSession.planTime(): String {
    val start = RecordTimeFormatter.formatDateTimeCompact(startsAt)
    val end = if (RecordZone.localDateOf(endsAt) == RecordZone.localDateOf(startsAt)) {
        RecordTimeFormatter.formatClock(endsAt)
    } else {
        RecordTimeFormatter.formatDateTimeCompact(endsAt)
    }
    return "$start – $end"
}
