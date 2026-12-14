package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordCompactInput
import com.kaixu.desktop.presentation.ui.records.RecordModalShell
import com.kaixu.desktop.presentation.ui.records.RecordOptionChipRow
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.domain.usecase.scheduling.DailyWorkWindow
import com.kaixu.domain.usecase.scheduling.WorkSessionSlot
import com.kaixu.domain.usecase.scheduling.WorkSessionSuggestions
import com.kaixu.domain.usecase.scheduling.splitSession

@Composable
internal fun TimeControls(planner: SessionPlanner, enabled: Boolean) {
    val part = planner.active
    val slot = part.slot
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        NumberControl("开始时间", part.start, "plan-start", enabled, Modifier.weight(1f),
            onInput = { planner.edit(part.startAt(it)) },
            onStep = { delta ->
                val at = (slot?.startsAt ?: part.date.atMinute(540)) + delta * MINUTE_MS
                planner.choose(WorkSessionSlot(at, at + (part.minutes ?: 60) * MINUTE_MS))
            })
        NumberControl("结束时间", part.end, "plan-end", enabled, Modifier.weight(1f),
            onInput = { planner.edit(part.finishAt(it)) },
            onStep = { delta ->
                val length = ((part.minutes ?: 60) + delta).coerceAtLeast(1)
                planner.edit(part.resize(length.toString()))
            },
            trailing = {
                DesktopPillButton(if (part.endDays == 0L) "当天" else if (part.endDays == 1L) "次日" else "+${part.endDays} 天",
                    { planner.edit(part.finishAt(part.end, if (part.endDays > 0) 0 else 1)) },
                    Modifier.testTag("plan-overnight"), DesktopPillTone.SOFT, enabled = enabled,
                    padding = PaddingValues(horizontal = 8.dp, vertical = 2.dp))
            })
        NumberControl("时长（分钟）", part.duration, "plan-duration", enabled, Modifier.weight(1f),
            onInput = { planner.edit(part.resize(it)) },
            onStep = { delta -> planner.edit(part.resize(((part.minutes ?: 0) + delta).coerceAtLeast(1).toString())) })
    }
}

@Composable
private fun NumberControl(
    label: String,
    value: String,
    tag: String,
    enabled: Boolean,
    modifier: Modifier,
    onInput: (String) -> Unit,
    onStep: (Int) -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = currentKaiXuPalette
    var focused by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf(TextFieldValue(value)) }
    val display = if (!focused && tag != "plan-duration") {
        clockMillis(value)?.let { minuteToClock((it / MINUTE_MS).toInt()) } ?: value
    } else value
    val text = if (editor.text == display) editor else TextFieldValue(display, TextRange(display.length))
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.height(23.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), color = palette.muted, fontSize = 12.sp)
            trailing?.invoke()
        }
        Row(Modifier.fillMaxWidth().background(DesktopSurfaceTokens.SubCardBg, RoundedCornerShape(11.dp))
            .border(1.dp, if (focused) palette.primary else DesktopSurfaceTokens.NeutralBorder, RoundedCornerShape(11.dp))
            .padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            @Composable fun step(delta: Int) {
                val plus = delta > 0
                DesktopPillButton(if (plus) "＋" else "−", { onStep(delta) },
                    Modifier.size(30.dp).testTag(if (plus) "$tag-up" else "$tag-down")
                        .semantics { contentDescription = label + if (plus) "加五分钟" else "减五分钟" },
                    enabled = enabled, padding = PaddingValues(0.dp))
            }
            step(-5)
            BasicTextField(
                value = text,
                onValueChange = { next ->
                    val input = next.text
                    val valid = if (tag == "plan-duration") input.length <= 6 && input.all(Char::isDigit)
                        else input.length <= 5 && input.all { it.isDigit() || it == ':' || it == '：' }
                    if (valid) {
                        editor = next
                        if (input != value) onInput(input)
                    }
                },
                enabled = enabled, singleLine = true,
                modifier = Modifier.weight(1f).testTag(tag).semantics { contentDescription = label }
                    .onFocusChanged {
                        if (it.isFocused && !focused) editor = text.copy(selection = TextRange(0, value.length))
                        focused = it.isFocused
                    }
                    .onPreviewKeyEvent {
                        val delta = if (it.isShiftPressed) 5 else 1
                        when {
                            it.type != KeyEventType.KeyDown -> false
                            it.key == Key.DirectionUp -> { onStep(delta); true }
                            it.key == Key.DirectionDown -> { onStep(-delta); true }
                            else -> false
                        }
                    },
                textStyle = TextStyle(color = palette.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum", textAlign = TextAlign.Center),
                cursorBrush = SolidColor(palette.primary),
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.Center) {
                        if (value.isEmpty()) Text(if (tag == "plan-duration") "分钟" else "00:00",
                            color = palette.subtle, fontSize = 14.sp)
                        field()
                    }
                },
            )
            step(5)
        }
    }
}

internal fun endClock(minutes: Int) = if (minutes == 1440) "24:00" else minuteToClock(minutes)

@Composable
internal fun CustomWindowDialog(planner: SessionPlanner, onClose: () -> Unit) {
    val palette = currentKaiXuPalette
    var start by remember { mutableStateOf(minuteToClock(planner.customWindow.startMinute)) }
    var end by remember { mutableStateOf(endClock(planner.customWindow.endMinute)) }
    val a = clockMillis(start)?.let { (it / MINUTE_MS).toInt() }
    val b = if (end == "24:00" || end == "2400") 1440 else clockMillis(end)?.let { (it / MINUTE_MS).toInt() }
    val range = if (a != null && b != null && a < b) DailyWorkWindow(a, b) else null
    RecordModalShell("自定每天的可用时间", "用于这次推荐和拆分，已经选好的时段保持不变。", onDismiss = onClose) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberControl("最早开始", start, "plan-window-start", true, Modifier.weight(1f),
                onInput = { start = it }, onStep = { start = minuteToClock((a ?: 540) + it) })
            NumberControl("最晚结束", end, "plan-window-end", true, Modifier.weight(1f),
                onInput = { end = it }, onStep = { end = endClock(((b ?: 1080) + it).coerceIn(1, 1440)) })
        }
        if (range == null) Text("结束时间需晚于开始时间，最晚可选 24:00。", fontSize = 13.sp, color = palette.liveAccent)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            DesktopPillButton("返回", onClose)
            DesktopPillButton("查找空档", { range?.let { planner.filter(PlanPeriod.CUSTOM, it); onClose() } },
                Modifier.testTag("plan-window-apply"), DesktopPillTone.PRIMARY, enabled = range != null)
        }
    }
}

@Composable
internal fun SplitPreview(planner: SessionPlanner, data: WorkSessionSuggestions, onClose: () -> Unit) {
    val palette = currentKaiXuPalette
    val active = planner.active
    val minutes = active.minutes ?: return
    var limit by remember { mutableStateOf(minOf(45, (minutes + 1) / 2).toString()) }
    var rest by remember { mutableStateOf("10") }
    val cap = limit.toIntOrNull()?.takeIf { it in 1 until minutes }
    val pause = rest.toIntOrNull()?.takeIf { it >= 0 }
    var earliest by remember { mutableStateOf(false) }
    val start = if (earliest) data.nowMillis else active.slot?.startsAt ?: active.date.atMinute(0)
    val proposals = remember(data, limit, rest, start) {
        if (cap == null || pause == null || (minutes - 1) / cap >= 50) emptyList()
        else data.freeTime(planner.window, planner.remainingDrafts, start).splitSession(minutes, cap, pause)
            .takeIf { it.size <= 50 }.orEmpty()
    }
    RecordModalShell(
        "拆分第 ${planner.index + 1} 段  ·  $minutes 分钟",
        "在当前 7 天的「${planner.period.label}」空档里优先均分，首段保留备注。",
        onDismiss = onClose,
    ) {
        RecordOptionChipRow(
            options = listOf(false to "从所选时间开始", true to "从本页最早空档开始"),
            selected = earliest, onSelect = { earliest = it }, tagPrefix = "plan-split-from",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RecordCompactInput("每段最长（分钟）", limit, { limit = it }, modifier = Modifier.weight(1f),
                inputTag = "plan-split-limit")
            RecordCompactInput("至少休息（分钟）", rest, { rest = it }, modifier = Modifier.weight(1f),
                inputTag = "plan-split-break")
        }
        if (proposals.isEmpty()) {
            val reason = when {
                cap == null -> "每段时长需在 1 到 ${minutes - 1} 分钟之间。"
                pause == null -> "休息时间需为非负整数。"
                (minutes - 1) / cap >= 50 -> "本次自动拆分最多预览 50 段，请增大每段时长。"
                else -> "没有可完整安排 $minutes 分钟的方案。可提前开始、减少休息或放宽时段偏好。"
            }
            Text(reason, fontSize = 13.sp, color = palette.liveAccent, modifier = Modifier.testTag("plan-split-empty"))
        }
        proposals.forEachIndexed { i, slot ->
            DesktopSubSurface(Modifier.fillMaxWidth().testTag("plan-preview-$i")) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    DesktopRecordGlyph(DesktopRecordGlyphKind.SESSION_PILL, palette.sessionAccent, modifier = Modifier.size(13.dp))
                    Text(RecordTimeFormatter.formatMonthDay(dayOf(slot.startsAt).toString()), fontSize = 12.sp, color = palette.muted)
                    Text(RecordTimeFormatter.formatClockRange(slot.startsAt, slot.endsAt), Modifier.weight(1f),
                        fontWeight = FontWeight.SemiBold, color = palette.ink, fontSize = 15.sp)
                    Text("${slot.minutes} 分钟", fontSize = 12.sp, color = palette.muted)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            DesktopPillButton("返回", onClose, Modifier.testTag("plan-split-back"))
            DesktopPillButton(if (proposals.isEmpty()) "应用拆分" else "应用 ${proposals.size} 段",
                { planner.split(proposals); onClose() }, Modifier.testTag("plan-split-apply"),
                DesktopPillTone.PRIMARY, enabled = proposals.isNotEmpty())
        }
    }
}
