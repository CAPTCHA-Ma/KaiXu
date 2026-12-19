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
import androidx.compose.ui.graphics.Color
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
import com.kaixu.desktop.presentation.ui.records.RecordModalShell
import com.kaixu.domain.usecase.scheduling.DailyWorkWindow
import com.kaixu.domain.usecase.scheduling.WorkSessionSlot

/**
 * 竖向侧边栏专用的极简起止时间行：
 * 仅提供一种直接紧凑的时间编辑方式，去除加减步进按钮与独立时长框等冗余入口。
 */
@Composable
internal fun CompactInlineTimePair(
    part: PlanPart,
    enabled: Boolean,
    onEdit: (PlanPart) -> Unit,
) {
    val palette = currentKaiXuPalette
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("起止", color = palette.muted, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
        CompactClockField(
            value = part.start,
            tag = "plan-start",
            label = "开始时间",
            enabled = enabled,
            onInput = { onEdit(part.startAt(it)) },
            modifier = Modifier.weight(1f),
        )
        Text("—", color = palette.subtle, fontSize = 12.sp)
        CompactClockField(
            value = part.end,
            tag = "plan-end",
            label = "结束时间",
            enabled = enabled,
            onInput = { onEdit(part.finishAt(it)) },
            modifier = Modifier.weight(1f),
        )
        DesktopPillButton(
            text = if (part.endDays == 0L) "当天" else if (part.endDays == 1L) "次日" else "+${part.endDays}天",
            onClick = { onEdit(part.finishAt(part.end, if (part.endDays > 0) 0 else 1)) },
            modifier = Modifier.testTag("plan-overnight").semantics {
                contentDescription = if (part.endDays == 0L) "切换到次日结束" else "切换到当天结束"
            },
            tone = if (part.endDays > 0L) DesktopPillTone.SOFT else DesktopPillTone.GHOST,
            enabled = enabled,
            padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun CompactClockField(
    value: String,
    tag: String,
    label: String,
    enabled: Boolean,
    onInput: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    var focused by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf(TextFieldValue(value)) }
    val display = if (!focused) {
        clockMillis(value)?.let { minuteToClock((it / MINUTE_MS).toInt()) } ?: value
    } else value
    val text = if (editor.text == display) editor else TextFieldValue(display, TextRange(display.length))
    val shape = RoundedCornerShape(8.dp)

    BasicTextField(
        value = text,
        onValueChange = { next ->
            val input = next.text
            if (input.length <= 5 && input.all { it.isDigit() || it == ':' || it == '：' }) {
                editor = next
                if (input != value) onInput(input)
            }
        },
        enabled = enabled,
        singleLine = true,
        modifier = modifier
            .height(30.dp)
            .background(if (focused) Color.White else DesktopSurfaceTokens.SubCardBg, shape)
            .border(1.dp, if (focused) palette.primary else DesktopSurfaceTokens.SubCardBorder, shape)
            .padding(horizontal = 8.dp)
            .testTag(tag)
            .semantics { contentDescription = label }
            .onFocusChanged {
                if (it.isFocused && !focused) editor = text.copy(selection = TextRange(0, value.length))
                focused = it.isFocused
            },
        textStyle = TextStyle(
            color = palette.ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = "tnum",
            textAlign = TextAlign.Center,
        ),
        cursorBrush = SolidColor(palette.primary),
        decorationBox = { field ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (value.isEmpty()) {
                    Text("00:00", color = palette.subtle, fontSize = 12.5.sp)
                }
                field()
            }
        },
    )
}

@Composable
internal fun TimeControls(planner: SessionPlanner, enabled: Boolean) {
    val part = planner.displayed
    val slot = part.slot
    Row(Modifier.fillMaxWidth().background(DesktopSurfaceTokens.SubCardBg, RoundedCornerShape(12.dp))
        .padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        @Composable fun separator() {
            Box(Modifier.size(1.dp, 34.dp).background(DesktopSurfaceTokens.NeutralBorder))
        }
        NumberControl("开始", part.start, "plan-start", enabled, Modifier.weight(1f),
            onInput = { planner.edit(part.startAt(it)) },
            onStep = { delta ->
                val at = (slot?.startsAt ?: part.date.atMinute(540)) + delta * MINUTE_MS
                planner.choose(WorkSessionSlot(at, at + (part.minutes ?: 60) * MINUTE_MS))
            })
        separator()
        NumberControl("结束", part.end, "plan-end", enabled, Modifier.weight(1f),
            onInput = { planner.edit(part.finishAt(it)) },
            onStep = { delta ->
                val length = ((part.minutes ?: 60) + delta).coerceAtLeast(1)
                planner.edit(part.resize(length.toString()))
            },
            trailing = {
                DesktopPillButton(if (part.endDays == 0L) "当天" else if (part.endDays == 1L) "次日" else "+${part.endDays} 天",
                    { planner.edit(part.finishAt(part.end, if (part.endDays > 0) 0 else 1)) },
                    Modifier.testTag("plan-overnight").semantics {
                        contentDescription = if (part.endDays == 0L) "切换到次日结束" else "切换到当天结束"
                    }, DesktopPillTone.GHOST, enabled = enabled,
                    padding = PaddingValues(horizontal = 8.dp, vertical = 2.dp))
            })
        separator()
        NumberControl("时长 · 分钟", part.duration, "plan-duration", enabled, Modifier.weight(1f), duration = true,
            onInput = { planner.edit(part.resize(it)) },
            onStep = { delta -> planner.edit(part.resize(((part.minutes ?: 0) + delta).coerceAtLeast(1).toString())) })
    }
}

@Composable
internal fun NumberControl(
    label: String,
    value: String,
    tag: String,
    enabled: Boolean,
    modifier: Modifier,
    onInput: (String) -> Unit,
    onStep: (Int) -> Unit,
    duration: Boolean = false,
    compact: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = currentKaiXuPalette
    var focused by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf(TextFieldValue(value)) }
    val display = if (!focused && !duration) {
        clockMillis(value)?.let { minuteToClock((it / MINUTE_MS).toInt()) } ?: value
    } else value
    val text = if (editor.text == display) editor else TextFieldValue(display, TextRange(display.length))
    Column(modifier.padding(horizontal = if (compact) 0.dp else 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!compact) Row(Modifier.height(23.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = palette.muted, fontSize = 12.sp)
            trailing?.invoke()
        }
        val shape = RoundedCornerShape(if (compact) 7.dp else 10.dp)
        Row(Modifier.fillMaxWidth().heightIn(min = 32.dp)
            .background(if (compact) Color.White else Color.White, shape)
            .border(1.dp, if (focused) palette.primary else DesktopSurfaceTokens.SubCardBorder, shape)
            .padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            @Composable fun step(delta: Int) {
                val plus = delta > 0
                DesktopPillButton(if (plus) "＋" else "−", { onStep(delta) },
                    Modifier.size(26.dp).testTag(if (plus) "$tag-up" else "$tag-down")
                        .semantics { contentDescription = label + if (plus) "加五分钟" else "减五分钟" },
                    tone = DesktopPillTone.GHOST, enabled = enabled, padding = PaddingValues(0.dp))
            }
            if (!compact) step(-5)
            BasicTextField(
                value = text,
                onValueChange = { next ->
                    val input = next.text
                    val valid = if (duration) input.length <= 6 && input.all(Char::isDigit)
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
                textStyle = TextStyle(color = palette.ink, fontSize = if (compact) 14.sp else 16.sp, fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum", textAlign = TextAlign.Center),
                cursorBrush = SolidColor(palette.primary),
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.Center) {
                        if (value.isEmpty()) Text(if (duration) "分钟" else "00:00",
                            color = palette.subtle, fontSize = 14.sp)
                        field()
                    }
                },
            )
            if (!compact) step(5)
        }
    }
}

internal fun endClock(minutes: Int) = if (minutes == 1440) "24:00" else minuteToClock(minutes)

@Composable
internal fun InlineCustomWindowPanel(planner: SessionPlanner, onClose: () -> Unit) {
    val palette = currentKaiXuPalette
    var start by remember { mutableStateOf(minuteToClock(planner.customWindow.startMinute)) }
    var end by remember { mutableStateOf(endClock(planner.customWindow.endMinute)) }
    val a = clockMillis(start)?.let { (it / MINUTE_MS).toInt() }
    val b = if (end == "24:00" || end == "2400") 1440 else clockMillis(end)?.let { (it / MINUTE_MS).toInt() }
    val range = if (a != null && b != null && a < b) DailyWorkWindow(a, b) else null
    DesktopSubSurface(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NumberControl("最早开始", start, "plan-window-start", true, Modifier.weight(1f),
                    onInput = { start = it }, onStep = { start = minuteToClock((a ?: 540) + it) })
                NumberControl("最晚结束", end, "plan-window-end", true, Modifier.weight(1f),
                    onInput = { end = it }, onStep = { end = endClock(((b ?: 1080) + it).coerceIn(1, 1440)) })
            }
            if (range == null) {
                Text("结束时间需晚于开始时间，最晚可选 24:00。", fontSize = 12.sp, color = palette.liveAccent)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                DesktopPillButton("返回", onClose, tone = DesktopPillTone.GHOST, padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp))
                DesktopPillButton("查找空档", { range?.let { planner.filter(PlanPeriod.CUSTOM, it); onClose() } },
                    Modifier.testTag("plan-window-apply"), DesktopPillTone.PRIMARY, enabled = range != null,
                    padding = PaddingValues(horizontal = 12.dp, vertical = 5.dp))
            }
        }
    }
}
