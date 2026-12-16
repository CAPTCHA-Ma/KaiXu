package com.kaixu.desktop.presentation.ui.records

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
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

/** 按日期、起止时间、时长对齐，跨日时明确标出结束日期。 */
@Composable
internal fun SessionPreviewRow(start: Long, end: Long, modifier: Modifier = Modifier, note: String? = null) {
    val palette = currentKaiXuPalette
    val day = RecordZone.localDateOf(start)
    val endDay = RecordZone.localDateOf(end)
    Row(modifier.fillMaxWidth().padding(vertical = 11.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(RecordTimeFormatter.formatMonthDay(day), Modifier.width(70.dp), fontSize = 12.sp, color = palette.muted)
        Box(Modifier.width(3.dp).height(if (note.isNullOrBlank()) 16.dp else 32.dp)
            .background(palette.sessionAccent, RoundedCornerShape(2.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val until = if (day == endDay) RecordTimeFormatter.formatClock(end) else RecordTimeFormatter.formatDateTimeCompact(end)
            Text(RecordTimeFormatter.formatClock(start) + " – " + until,
                color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            if (!note.isNullOrBlank()) Text(note, color = palette.muted, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(RecordTimeFormatter.formatDurationMillis(end - start, compact = false), fontSize = 12.sp, color = palette.muted)
    }
}

/** 工作区、日历和详情展示同一份事务快照，选择只对这份快照有效。 */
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
    val total = sessions.sumOf { it.plannedDurationMillis }
    val duration = RecordTimeFormatter.formatDurationMillis(total, compact = false)
    RecordModalShell("完成任务", decision.task.title, onDismiss, dismissEnabled = !busy, fullScreen = fullScreen) {
        if (decision.refreshed) {
            Text("任务或时段有变化，请按最新安排重新确认。", color = palette.liveAccent,
                fontSize = 13.sp, modifier = Modifier.testTag("task-decision-refreshed"))
        }
        if (sessions.isEmpty()) {
            Text("已没有需要处理的未来时段。", color = palette.ink, fontSize = 14.sp)
        } else {
            Column(Modifier.fillMaxWidth().testTag("task-future-summary")) {
                Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("我的未来时段", Modifier.weight(1f), color = palette.ink,
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("${sessions.size} 段  ·  $duration",
                        color = palette.sessionAccent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                DesktopHairlineDivider()
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 216.dp)) {
                    itemsIndexed(sessions, key = { _, session -> session.id }) { i, session ->
                        if (i > 0) DesktopHairlineDivider()
                        SessionPreviewRow(session.startsAt, session.endsAt,
                            Modifier.testTag("task-future-${session.id}"), session.note)
                    }
                }
                DesktopHairlineDivider()
            }
            Text("取消时段会释放日历时间并中断相关专注计时。重新打开任务时，这些时段不会自动恢复。",
                fontSize = 12.sp, lineHeight = 19.sp, color = palette.muted)
        }
        Row(Modifier.fillMaxWidth().testTag("task-future-actions"),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
            DesktopPillButton("暂不完成", onDismiss, Modifier.testTag("task-complete-dismiss"),
                DesktopPillTone.GHOST, enabled = !busy)
            if (sessions.isNotEmpty()) {
                DesktopPillButton("取消时段并完成", { onChoose(FutureSessionPolicy.CANCEL_FUTURE) },
                    Modifier.testTag("task-complete-cancel-future"), enabled = !busy)
            }
            DesktopPillButton(if (sessions.isEmpty()) "完成任务" else "保留时段并完成",
                { onChoose(FutureSessionPolicy.KEEP_FUTURE) }, Modifier.testTag("task-complete-keep-future"),
                DesktopPillTone.PRIMARY, enabled = !busy)
        }
    }
}
