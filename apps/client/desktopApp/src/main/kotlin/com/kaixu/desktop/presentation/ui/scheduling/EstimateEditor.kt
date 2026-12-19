package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordModalShell
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.domain.usecase.scheduling.WorkSessionSuggestions

@Composable
internal fun EstimateButton(
    data: WorkSessionSuggestions,
    changed: Boolean,
    enabled: Boolean,
    onEdit: () -> Unit,
    compactValueButton: Boolean = false,
) {
    val palette = currentKaiXuPalette
    val value = data.task.estimatedMinutes?.takeIf { it > 0 }?.let { "$it 分钟" } ?: "未设置"
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (changed) "总预估 · 未保存" else "任务总预估", color = palette.muted, fontSize = 12.sp)
        if (compactValueButton) {
            if (data.canEditEstimate) {
                DesktopPillButton(
                    text = value,
                    onClick = onEdit,
                    modifier = Modifier.testTag("estimate-open"),
                    tone = DesktopPillTone.SOFT,
                    enabled = enabled,
                    padding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                )
            } else {
                DesktopStatusBadge(
                    text = value,
                    backgroundColor = palette.primarySoft,
                    contentColor = palette.primary,
                    borderColor = palette.primaryBorder,
                    modifier = Modifier.testTag("estimate-value"),
                )
            }
        } else {
            Text(value, Modifier.testTag("estimate-value"), color = palette.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (data.canEditEstimate) DesktopPillButton("修改", onEdit, Modifier.testTag("estimate-open"),
                DesktopPillTone.SOFT, enabled = enabled, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
        }
    }
}

@Composable
internal fun EstimateEditor(
    planner: SessionPlanner,
    data: WorkSessionSuggestions,
    fullScreen: Boolean = false,
    onClose: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val current = planner.estimate?.takeIf { it > 0 }
    var input by remember { mutableStateOf(current?.toString().orEmpty()) }
    var resize by remember(input) { mutableStateOf(false) }
    val minutes = input.toIntOrNull()?.takeIf { it > 0 }
    val invalid = input.isNotEmpty() && minutes == null
    val reserved = planner.remainingDrafts
    val other = data.workload(reserved)
    val personal = data.task.personalEstimate.minutes
    val available = minutes?.takeIf { personal == null }?.let { it - other.coveredMinutes }
    val adjusted = available?.takeIf { it > 0 && it != planner.active.minutes?.toLong() }
        ?.let { planner.active.resize(it.toString()) }
    val trimmed = remember(data, planner.parts, minutes) {
        minutes?.takeIf { personal == null }?.let { planner.trimPreview(data, it) }
    }
    val next = when {
        !resize -> planner.parts
        trimmed != null -> trimmed
        adjusted != null -> planner.parts.toMutableList().also { it[planner.index] = adjusted }
        else -> planner.parts
    }
    val trimming = resize && trimmed != null
    val part = if (trimming) next.last() else next[planner.index]
    val projection = data.workload(next.mapNotNull { it.slot })
    val delta = minutes?.let { it - projection.coveredMinutes }
    val label = when {
        invalid -> "请输入正整数，或清空预估"
        personal != null -> "个人剩余仍为 $personal 分钟"
        delta == null -> "清除后将暂停工时补齐"
        delta > 0 -> "还需安排 $delta 分钟"
        delta < 0 -> "超出预估 ${-delta} 分钟"
        else -> "已覆盖全部预估"
    }
    RecordModalShell(
        title = "任务总预估", onDismiss = onClose, fullScreen = fullScreen,
        modifier = Modifier.widthIn(max = 424.dp),
        headerAction = {
            DesktopPillButton("清空", { input = "" }, Modifier.testTag("estimate-clear"),
                DesktopPillTone.GHOST, enabled = input.isNotEmpty())
        },
    ) {
        Column(Modifier.fillMaxWidth().testTag("estimate-editor"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            EstimateMinutesPicker(input, "任务总预估", "estimate", 1..999_999, listOf(30, 60, 90, 120, 180)) {
                input = it
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                if (!invalid && minutes != null && personal == null) {
                    Text("已计入 ${projection.coveredMinutes} 分钟  ·  ", color = palette.muted, fontSize = 13.sp)
                }
                Text(label, Modifier.testTag("estimate-impact"),
                    color = if (invalid || (personal == null && delta != null && delta < 0)) palette.liveAccent else palette.primary,
                    fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
            if (adjusted != null || trimmed != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopPillButton("保留当前安排", { resize = false }, Modifier.weight(1f).testTag("estimate-keep"),
                        if (!resize) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY)
                    val action = if (trimmed != null) "按时间保留前 ${trimmed.size} 段" else "第 ${planner.index + 1} 段改为 $available 分钟"
                    DesktopPillButton(action, { resize = true },
                        Modifier.weight(1.4f).testTag("estimate-resize"),
                        if (resize) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY)
                }
            }
            val preview = part.slot?.let {
                RecordTimeFormatter.formatDateTimeCompact(it.startsAt) + " – " + RecordTimeFormatter.formatClock(it.endsAt) +
                    if (part.endDays > 0) " +${part.endDays} 天" else ""
            } ?: "待选时间"
            val warning = planner.warning(part, data)
            if (trimming) {
                val removed = planner.parts.filter { before -> next.none { it.id == before.id } }
                val notes = removed.count { it.note.isNotBlank() }
                val noteText = if (notes > 0) "，含 $notes 条备注" else ""
                val change = if (removed.isEmpty()) "缩短最后一段" else "移除 ${removed.size} 段未保存草稿$noteText"
                Text(change + "，可撤销。", Modifier.testTag("estimate-trim"), fontSize = 13.sp, color = palette.muted)
            }
            val prefix = if (trimming) "保留至第 ${next.size} 段" else "第 ${planner.index + 1} 段"
            if (resize || warning != null) Text("$prefix   $preview" + (warning?.let { "  ·  $it" } ?: ""),
                fontSize = 13.sp, color = if (warning != null) palette.liveAccent else palette.muted)
            DesktopHairlineDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(current?.let { "原预估 $it 分钟" } ?: "原预估未设置", Modifier.weight(1f),
                    fontSize = 12.sp, color = palette.muted)
                DesktopPillButton("返回", onClose, Modifier.testTag("estimate-close"), DesktopPillTone.GHOST)
                DesktopPillButton("应用到草稿", {
                    planner.reviseEstimate(minutes, next)
                    onClose()
                }, Modifier.testTag("estimate-apply"), DesktopPillTone.PRIMARY,
                    enabled = !invalid && (minutes != current || next != planner.parts))
            }
        }
    }
}

@Composable
internal fun EstimateReview(
    planner: SessionPlanner,
    data: WorkSessionSuggestions,
    fullScreen: Boolean = false,
    onClose: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val latest = data.task.estimatedMinutes
    val canKeep = data.canEditEstimate && planner.estimateChanged && planner.estimate != latest
    fun formatted(minutes: Int?) = minutes?.takeIf { it > 0 }?.let { "$it 分钟" } ?: "未设置"
    RecordModalShell(
        title = "任务总预估已更新",
        subtitle = "重新计算剩余工时，保留 ${planner.parts.size} 段草稿的时间和备注。",
        modifier = Modifier.testTag("estimate-review"),
        onDismiss = onClose,
        fullScreen = fullScreen,
    ) {
        Row(Modifier.fillMaxWidth().background(palette.primarySoft, RoundedCornerShape(12.dp)).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(if (canKeep) "我的草稿" else "打开时的预估", color = palette.muted, fontSize = 12.sp)
                Text(formatted(if (canKeep) planner.estimate else planner.originalEstimate),
                    color = palette.ink, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("最新预估", color = palette.primary, fontSize = 12.sp)
                Text(formatted(latest), color = palette.primary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            if (canKeep) DesktopPillButton("保留草稿预估", { planner.reconcileEstimate(latest, true) },
                Modifier.testTag("estimate-keep-draft"))
            DesktopPillButton("采用最新预估", { planner.reconcileEstimate(latest, false) },
                Modifier.testTag("estimate-use-latest"), DesktopPillTone.PRIMARY)
        }
    }
}
