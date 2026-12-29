package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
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
import com.kaixu.core.platform.CalendarDate
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.*
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.syncedStageIds
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.repository.SessionField
import com.kaixu.domain.repository.SessionVersion

private val WorkSession.day get() = RecordZone.localDateOf(startsAt)

private fun WorkSession.stageSummary(stagesById: Map<String, TaskStage>): String {
    val ids = syncedStageIds()
    if (ids.isEmpty()) return "未关联阶段"
    return "阶段：" + ids.joinToString("、") { id -> stagesById[id]?.name ?: "已移除阶段" }
}

private fun WorkSession.hours(): String {
    val end = RecordZone.localDateOf(endsAt)
    val prefix = when (end) {
        day -> ""
        CalendarDate.plusDays(day, 1) -> "次日 "
        else -> RecordTimeFormatter.formatMonthDay(end) + " "
    }
    return RecordTimeFormatter.formatClock(startsAt) + " – " + prefix + RecordTimeFormatter.formatClock(endsAt)
}

@Composable
private fun Choice(
    field: SessionField, local: Boolean, active: Boolean, enabled: Boolean,
    modifier: Modifier, choose: () -> Unit, content: @Composable RowScope.(String) -> Unit,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(9.dp)
    val time = field == SessionField.TIME
    val fill = when {
        time && active -> Color.White
        hovered && enabled -> if (time) Color.White.copy(alpha = .6f) else DesktopSurfaceTokens.SubCardBg
        else -> Color.Transparent
    }
    Row(modifier.testTag("session-${if (local) "local" else "remote"}-$field")
        .semantics { selected = active }
        .background(fill, shape)
        .then(if (focused) Modifier.border(1.dp, palette.primary, shape) else Modifier)
        .desktopInteractive(interaction, enabled, Role.RadioButton, pressScale = .99f, onClick = choose)
        .padding(horizontal = 9.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        content(if (local) "本机" else "账号")
    }
}

@Composable
private fun SessionChoices(
    local: WorkSession, peer: SessionVersion, fields: Set<SessionField>, selected: Set<SessionField>,
    stagesById: Map<String, TaskStage>, enabled: Boolean, choose: (SessionField, Boolean) -> Unit,
) {
    val palette = currentKaiXuPalette
    val versions = listOf(local, peer.session)
    if (SessionField.TIME in fields) {
        val separateDays = local.day != peer.session.day
        val showYear = local.day.take(4) != peer.session.day.take(4)
        Row(Modifier.fillMaxWidth().selectableGroup().height(IntrinsicSize.Min)
            .background(DesktopSurfaceTokens.PillTrackBg, RoundedCornerShape(12.dp)).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            versions.forEachIndexed { index, session ->
                val mine = index == 0
                val chosen = mine == (SessionField.TIME in selected)
                Choice(SessionField.TIME, mine, chosen, enabled, Modifier.weight(1f).fillMaxHeight(),
                    { choose(SessionField.TIME, mine) }) { source ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        val date = when {
                            !separateDays -> ""
                            showYear -> "  " + session.day
                            else -> "  " + RecordTimeFormatter.formatMonthDay(session.day)
                        }
                        Text(source + date, color = if (chosen) palette.primary else palette.muted, fontSize = 12.sp)
                        Text(session.hours(), color = if (chosen) palette.ink else palette.muted,
                            fontSize = 16.sp, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }
    } else {
        Text(local.hours(), color = palette.ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
    }
    if (SessionField.NOTE in fields) {
        SessionRadioChoiceGroup(
            field = SessionField.NOTE,
            versions = versions,
            selected = selected,
            enabled = enabled,
            choose = choose,
            labelOf = { it.note?.takeIf(String::isNotBlank) ?: "不保留备注" },
        )
    }
    if (SessionField.STAGES in fields) {
        SessionRadioChoiceGroup(
            field = SessionField.STAGES,
            versions = versions,
            selected = selected,
            enabled = enabled,
            choose = choose,
            labelOf = { it.stageSummary(stagesById) },
        )
    }
}

@Composable
private fun SessionRadioChoiceGroup(
    field: SessionField,
    versions: List<WorkSession>,
    selected: Set<SessionField>,
    enabled: Boolean,
    choose: (SessionField, Boolean) -> Unit,
    labelOf: (WorkSession) -> String,
) {
    val palette = currentKaiXuPalette
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        versions.forEachIndexed { index, session ->
            val mine = index == 0
            val chosen = mine == (field in selected)
            Choice(field, mine, chosen, enabled, Modifier.fillMaxWidth(), { choose(field, mine) }) { source ->
                Box(Modifier.size(16.dp).border(if (chosen) 5.dp else 1.dp,
                    if (chosen) palette.primary else palette.subtle, CircleShape))
                Text(labelOf(session), Modifier.weight(1f),
                    fontSize = 14.sp, lineHeight = 21.sp, color = if (chosen) palette.ink else palette.muted)
                Text(source, color = palette.muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ScheduleWarnings(review: WorkSessionConfirmation, day: String) {
    val palette = currentKaiXuPalette
    val initial = remember { review }
    fun stamp(time: Long) = if (RecordZone.localDateOf(time) == day) RecordTimeFormatter.formatClock(time)
        else RecordTimeFormatter.formatDateTimeCompact(time)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (review != initial) Text("日程已变化，请重新核对", fontSize = 13.sp, color = palette.liveAccent)
        for (warning in review.deadlineWarnings) {
            val message = when (val deadline = warning.deadline) {
                TaskDeadline.None -> continue
                is TaskDeadline.DateOnly -> "晚于 " + RecordTimeFormatter.formatMonthDay(deadline.date) + " 的截止日期"
                is TaskDeadline.ExactTime -> {
                    val late = RecordTimeFormatter.formatDurationMillis(warning.sessionEndsAt - deadline.epochMillis, false)
                    "${stamp(deadline.epochMillis)} 截止，超出 $late"
                }
            }
            Text(message, Modifier.testTag("session-deadline-risk"), color = palette.liveAccent, fontSize = 14.sp)
        }
        for (conflict in review.conflicts) {
            Text("与「${conflict.title}」重叠  ${stamp(conflict.startsAt)} – ${stamp(conflict.endsAt)}",
                fontSize = 13.sp, lineHeight = 20.sp, color = palette.liveAccent)
        }
    }
}

/** 选择本身就是保存结果。只有丢弃整份草稿或出现日程风险时才需要二次确认。 */
@Composable
internal fun SessionConflictDialog(
    local: WorkSession, peer: SessionVersion, task: String?, busy: Boolean, error: String?,
    fullScreen: Boolean, close: () -> Unit,
    stages: List<TaskStage> = emptyList(),
    submit: (Set<SessionField>, WorkSessionConfirmation?, (WorkSessionConfirmation) -> Unit) -> Unit,
) {
    val palette = currentKaiXuPalette
    val stagesById = remember(stages) { stages.associateBy { it.id } }
    var seen by remember(local) { mutableStateOf(peer) }
    var fromLocal by remember(local, peer) { mutableStateOf(emptySet<SessionField>()) }
    var discard by remember(local, peer) { mutableStateOf(false) }
    var review by remember(local, peer) { mutableStateOf<WorkSessionConfirmation?>(null) }
    val fields = peer.differences(local)
    val result = peer.combine(local, fromLocal)
    val warning = review
    val confirming = discard || warning != null
    fun choose(field: SessionField, mine: Boolean) {
        seen = peer
        fromLocal = if (mine) fromLocal + field else fromLocal - field
    }
    fun back() {
        if (busy) return
        if (confirming) { discard = false; review = null } else close()
    }
    val date = if (confirming || local.day == peer.session.day) result.day else null
    RecordModalShell(task ?: "核对工作时段", onDismiss = ::back, dismissEnabled = !busy,
        modifier = Modifier.testTag(if (warning == null) "session-manager" else "session-review"),
        fullScreen = fullScreen, headerAction = {
            if (date != null) Text(RecordTimeFormatter.formatMonthDay(date) + " " + RecordTimeFormatter.weekdayLabel(date),
                Modifier.padding(start = 10.dp), fontSize = 12.sp, color = palette.muted)
        }) {
        if (seen != peer) Text("账号已更新，请重新选择", color = palette.liveAccent, fontSize = 13.sp)
        if (confirming) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(result.hours(), color = palette.ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    if (result.isLocked) RecordVectorIcon(RecordMenuIconKind.LOCK, palette.muted,
                        Modifier.size(15.dp).semantics { contentDescription = "已锁定" })
                }
                if (SessionField.NOTE in fields) Text(result.note ?: "不保留备注", color = palette.muted,
                    fontSize = 14.sp, lineHeight = 21.sp)
                if (SessionField.STAGES in fields) Text(result.stageSummary(stagesById), color = palette.muted,
                    fontSize = 14.sp, lineHeight = 21.sp)
            }
            if (discard) Text("采用账号版本将放弃本机草稿。", color = palette.liveAccent, fontSize = 13.sp)
            if (warning != null) ScheduleWarnings(warning, result.day)
        } else {
            SessionChoices(local, peer, fields, fromLocal, stagesById, !busy, ::choose)
        }
        if (error != null) Text(error, fontSize = 13.sp, color = palette.liveAccent)
        DesktopHairlineDivider()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!confirming && SessionField.LOCK in fields) {
                ScheduleSwitch("锁定时间", result.isLocked, !busy, Modifier.testTag("session-lock-choice")) {
                    choose(SessionField.LOCK, it == local.isLocked)
                }
            }
            Spacer(Modifier.weight(1f))
            DesktopPillButton(when {
                warning != null -> "返回选择"
                discard -> "返回"
                else -> "稍后处理"
            }, ::back, tone = DesktopPillTone.GHOST, enabled = !busy)
            val label = when {
                busy -> "保存中…"
                discard -> "确认采用"
                warning != null -> "仍然保存"
                fromLocal.isEmpty() -> "采用账号版本"
                fromLocal == fields -> "同步本机版本"
                else -> "保存合并"
            }
            DesktopPillButton(label, {
                seen = peer
                if (fromLocal.isEmpty() && !discard) discard = true
                else submit(fromLocal, warning) { review = it }
            }, Modifier.testTag(if (warning != null) "record-conflict-confirm" else "session-sync-adopt"),
                if (discard) DesktopPillTone.DANGER else DesktopPillTone.PRIMARY, enabled = !busy)
        }
    }
}
