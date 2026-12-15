package com.kaixu.desktop.presentation.ui.records

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionConflictKind
import com.kaixu.domain.model.tasks.TaskDeadline

private data class ReviewReason(val label: String, val name: String, val detail: String)

private fun timeRange(start: Long, end: Long): String {
    val until = if (RecordZone.localDateOf(start) == RecordZone.localDateOf(end)) {
        RecordTimeFormatter.formatClock(end)
    } else RecordTimeFormatter.formatDateTimeCompact(end)
    return "${RecordTimeFormatter.formatDateTimeCompact(start)} – $until"
}

/** 一条日程可能覆盖多段，一个时段也可能同时超期。按原草稿编号汇总，调整入口始终唯一。 */
@Composable
internal fun RecordWorkSessionConflictModal(
    confirmation: WorkSessionConfirmation,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onAdjust: ((String) -> Unit)? = null,
    fullScreen: Boolean = false,
) {
    val palette = currentKaiXuPalette
    val firstReview = remember { confirmation }
    val changed = confirmation != firstReview
    val proposed = confirmation.proposed
    val positions = remember(confirmation) { proposed.mapIndexed { i, part -> part.id to i + 1 }.toMap() }
    val reasons = remember(confirmation) {
        val overlaps = confirmation.conflicts.map { conflict ->
            val kind = when (conflict.kind) {
                WorkSessionConflictKind.FIXED_EVENT -> "固定事件重叠"
                WorkSessionConflictKind.WORK_SESSION -> "工作时段重叠"
                WorkSessionConflictKind.PROPOSED_OVERLAP -> "新排时段重叠"
            }
            val ids = conflict.proposedSessionIds.mapNotNull(positions::get)
            val parts = if (proposed.size > 1) ids.joinToString("、", prefix = "第 ", postfix = " 段") else ""
            val betweenDrafts = conflict.kind == WorkSessionConflictKind.PROPOSED_OVERLAP
            val detail = if (betweenDrafts) {
                timeRange(conflict.startsAt, conflict.endsAt) + "   ·   " +
                    RecordTimeFormatter.formatDurationMillis(conflict.endsAt - conflict.startsAt, false)
            } else timeRange(conflict.startsAt, conflict.endsAt)
            ReviewReason(kind, if (betweenDrafts) parts else conflict.title,
                if (betweenDrafts || parts.isEmpty()) detail else "$parts   ·   $detail")
        }
        overlaps + confirmation.deadlineWarnings.map { warning ->
            val deadline = when (val limit = warning.deadline) {
                TaskDeadline.None -> ""
                is TaskDeadline.DateOnly -> RecordTimeFormatter.formatMonthDay(limit.date) + " 当天结束前"
                is TaskDeadline.ExactTime -> RecordTimeFormatter.formatDateTimeCompact(limit.epochMillis)
            }
            val prefix = if (proposed.size > 1) "第 ${positions[warning.sessionId]} 段   ·   " else ""
            ReviewReason("晚于关联任务截止", warning.taskTitle, "${prefix}截止 $deadline")
        }
    }
    val affected = remember(confirmation) {
        val ids = confirmation.conflicts.flatMapTo(mutableSetOf()) { it.proposedSessionIds }
        ids.addAll(confirmation.pastDeadlineIds)
        proposed.filter { it.id in ids }
    }
    RecordModalShell(
        title = if (changed) "日程有变化，请重新核对" else "保存前核对 ${reasons.size} 处提醒",
        subtitle = if (changed) "上次确认已失效，尚未保存。以下是最新安排。"
            else "确认后将保存全部 ${proposed.size} 段，已有日程保持不变。",
        modifier = Modifier.testTag("session-review"),
        onDismiss = onDismiss,
        dismissEnabled = !busy,
        fullScreen = fullScreen,
    ) {
        key(confirmation) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(affected) { part ->
                    Row(Modifier.fillMaxWidth().background(palette.primarySoft, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val number = positions.getValue(part.id)
                        Text("第 $number 段", color = palette.primary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text(timeRange(part.startsAt, part.endsAt), Modifier.weight(1f), color = palette.ink,
                            fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        if (onAdjust != null) DesktopPillButton("调整", { onAdjust(part.id) },
                            Modifier.testTag("review-edit-${number - 1}"), enabled = !busy,
                            padding = PaddingValues(horizontal = 12.dp, vertical = 5.dp))
                    }
                }
                items(reasons) { reason ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.padding(top = 5.dp).width(3.dp).height(32.dp)
                            .background(palette.liveAccent, RoundedCornerShape(2.dp)))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(reason.name, fontSize = 14.sp, color = palette.ink, fontWeight = FontWeight.SemiBold)
                            Text(reason.detail, fontSize = 12.sp, color = palette.muted)
                        }
                        Text(reason.label, color = palette.liveAccent, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        DesktopHairlineDivider()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            DesktopPillButton("返回微调", onDismiss, tone = DesktopPillTone.GHOST, enabled = !busy)
            val label = if (changed) "重新确认" else "确认保存"
            DesktopPillButton(if (busy) "保存中…" else if (proposed.size == 1) label else "$label ${proposed.size} 段",
                onConfirm, Modifier.testTag("record-conflict-confirm"), DesktopPillTone.PRIMARY, enabled = !busy)
        }
    }
}
