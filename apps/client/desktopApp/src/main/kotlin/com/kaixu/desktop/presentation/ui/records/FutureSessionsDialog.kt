package com.kaixu.desktop.presentation.ui.records

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.core.platform.CalendarDate
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.FocusSessionStatus
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.plannedDurationMillis
import com.kaixu.domain.model.tasks.CompleteTaskResult
import com.kaixu.domain.model.tasks.FutureSessionPolicy

internal fun WorkSession.displayRange(): String {
    val start = RecordTimeFormatter.formatDateTimeCompact(startsAt)
    val end = if (RecordZone.localDateOf(startsAt) == RecordZone.localDateOf(endsAt)) {
        RecordTimeFormatter.formatClock(endsAt)
    } else RecordTimeFormatter.formatDateTimeCompact(endsAt)
    return "$start – $end"
}

@Composable
private fun FutureRow(
    session: WorkSession, showDay: Boolean, cancelling: Boolean, focus: FocusSessionStatus?,
) {
    val palette = currentKaiXuPalette
    val day = RecordZone.localDateOf(session.startsAt)
    val end = RecordZone.localDateOf(session.endsAt)
    val until = RecordTimeFormatter.formatClock(session.endsAt)
    val next = if (day == end) "" else if (CalendarDate.plusDays(day, 1) == end)
        "次日 " else "${RecordTimeFormatter.formatMonthDay(end)} "
    Row(Modifier.fillMaxWidth().testTag("task-future-${session.id}").padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (showDay) RecordTimeFormatter.formatMonthDay(day) else "", Modifier.width(66.dp),
            color = palette.muted, fontSize = 13.sp)
        val hasDetail = focus != null || !session.note.isNullOrBlank()
        Box(Modifier.width(3.dp).height(if (hasDetail) 32.dp else 16.dp)
            .background(if (cancelling) palette.liveAccent else palette.sessionAccent, RoundedCornerShape(2.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(RecordTimeFormatter.formatClock(session.startsAt) + " – " + next + until,
                    color = palette.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                if (session.isLocked) RecordVectorIcon(RecordMenuIconKind.LOCK, palette.muted,
                    Modifier.size(14.dp).semantics { contentDescription = "已锁定" })
            }
            if (hasDetail) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (focus != null) {
                        Text(if (focus == FocusSessionStatus.PAUSED) "专注已暂停" else "正在专注",
                            fontSize = 12.sp, color = palette.sessionAccent, fontWeight = FontWeight.SemiBold)
                    }
                    session.note?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = palette.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Text(RecordTimeFormatter.formatDurationMillis(session.plannedDurationMillis, compact = false),
            fontSize = 12.sp, color = palette.muted)
    }
}

@Composable
private fun FutureChoice(cancelling: Boolean, enabled: Boolean, choose: (Boolean) -> Unit) {
    val palette = currentKaiXuPalette
    Row(Modifier.fillMaxWidth().background(DesktopSurfaceTokens.PillTrackBg, RoundedCornerShape(12.dp))
        .padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (cancel in listOf(false, true)) {
            val active = cancelling == cancel
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            Box(Modifier.weight(1f).testTag(if (cancel) "future-release" else "future-retain")
                .semantics { selected = active }
                .background(when {
                    active -> Color.White
                    hovered -> Color.White.copy(alpha = .55f)
                    else -> Color.Transparent
                }, RoundedCornerShape(9.dp))
                .desktopInteractive(interaction, enabled = enabled) { choose(cancel) }
                .padding(vertical = 9.dp), contentAlignment = Alignment.Center) {
                Text(if (cancel) "取消未来时段" else "保留未来时段", fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = when {
                        !active -> palette.muted
                        cancel -> palette.liveAccent
                        else -> palette.primary
                    })
            }
        }
    }
}

/** 刷新快照后回到保留策略，避免把旧的取消选择套用到新时段。 */
@Composable
internal fun FutureSessionsDialog(
    decision: CompleteTaskResult.NeedsFutureSessionDecision,
    busy: Boolean,
    onDismiss: () -> Unit,
    fullScreen: Boolean = false,
    onChoose: (FutureSessionPolicy) -> Unit,
) {
    val palette = currentKaiXuPalette
    val sessions = decision.futureSessions
    var cancel by remember(decision) { mutableStateOf(false) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(decision) {
        val active = sessions.indexOfFirst { it.id == decision.focus?.workSessionId }
        if (sessions.isNotEmpty()) listState.scrollToItem(active.coerceAtLeast(0))
    }
    val locked = sessions.count { it.isLocked }
    val duration = RecordTimeFormatter.formatDurationMillis(sessions.sumOf { it.plannedDurationMillis }, false)
    RecordModalShell("完成任务", onDismiss = onDismiss, dismissEnabled = !busy, fullScreen = fullScreen,
        modifier = Modifier.testTag("completion-dialog"), headerAction = {
            if (sessions.isNotEmpty()) Text("${sessions.size} 段  ·  $duration",
                color = palette.muted, fontSize = 13.sp)
        }) {
        Text(decision.task.title, Modifier.testTag("task-future-summary"), fontSize = 19.sp,
            fontWeight = FontWeight.SemiBold, color = palette.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (decision.refreshed) {
            Text("任务或时段有变化，请按最新安排重新确认。", color = palette.liveAccent,
                fontSize = 13.sp, modifier = Modifier.testTag("task-decision-refreshed"))
        }
        if (sessions.isNotEmpty()) {
            Column {
                DesktopHairlineDivider()
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp), state = listState) {
                    itemsIndexed(sessions, key = { _, session -> session.id }) { i, session ->
                        val newDay = i == 0 || RecordZone.localDateOf(sessions[i - 1].startsAt) !=
                            RecordZone.localDateOf(session.startsAt)
                        if (i > 0 && newDay) DesktopHairlineDivider()
                        FutureRow(session, newDay, cancel, decision.focus?.takeIf { it.workSessionId == session.id }?.status)
                    }
                }
                DesktopHairlineDivider()
            }
            FutureChoice(cancel, !busy) { cancel = it }
        }
        val impact = buildList {
            if (cancel) {
                if (locked > 0) add("含 $locked 段已锁定安排")
                add("重开任务不会恢复这些时段")
            } else if (sessions.isNotEmpty()) add("时段将保留在我的日历中")
            decision.focus?.let { timer ->
                val affected = cancel && sessions.any { it.id == timer.workSessionId }
                add(when {
                    affected -> "当前专注将中断"
                    timer.status == FocusSessionStatus.PAUSED -> "专注仍为暂停状态"
                    else -> "当前专注将继续计时"
                })
            }
        }
        if (impact.isNotEmpty()) Text(impact.joinToString("，") + "。", Modifier.testTag("future-impact"),
            color = if (cancel) palette.liveAccent else palette.muted, fontSize = 12.sp, lineHeight = 18.sp)
        Row(Modifier.fillMaxWidth().testTag("task-future-actions"),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            DesktopPillButton("暂不完成", onDismiss, Modifier.testTag("task-complete-dismiss"),
                DesktopPillTone.GHOST, enabled = !busy)
            val policy = if (cancel) FutureSessionPolicy.CANCEL_FUTURE else FutureSessionPolicy.KEEP_FUTURE
            DesktopPillButton(if (cancel) "完成并取消 ${sessions.size} 段" else "完成任务", { onChoose(policy) },
                Modifier.testTag(if (cancel) "task-complete-cancel-future" else "task-complete-keep-future"),
                DesktopPillTone.PRIMARY, accentOverride = if (cancel) palette.liveAccent else null, enabled = !busy,
                padding = PaddingValues(horizontal = 18.dp, vertical = 9.dp))
        }
    }
}
