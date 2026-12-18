package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette

@Composable
internal fun EstimateMinutesPicker(
    value: String,
    label: String,
    tag: String,
    bounds: IntRange,
    presets: List<Int>,
    enabled: Boolean = true,
    onInput: (String) -> Unit,
) {
    val palette = currentKaiXuPalette
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf(TextFieldValue(value)) }
    val field = if (editor.text == value) editor else TextFieldValue(value, TextRange(value.length))
    val minutes = value.toIntOrNull()
    val style = TextStyle(fontSize = if (value.length > 4) 32.sp else 40.sp,
        fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum", textAlign = TextAlign.Center,
        color = if (focused) palette.primary else palette.ink)
    val textWidth = rememberTextMeasurer().measure(value.ifEmpty { "0" }, style).size.width
    val fieldWidth = with(LocalDensity.current) { textWidth.toDp() + 6.dp }
    fun step(delta: Int) {
        val next = ((minutes ?: 0) + delta).coerceIn(bounds)
        if (next != minutes) onInput(next.toString())
    }
    @Composable fun adjust(delta: Int) {
        val plus = delta > 0
        val active = enabled && minutes != (if (plus) bounds.last else bounds.first)
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()
        Box(Modifier.size(36.dp).testTag("$tag-input-" + if (plus) "up" else "down")
            .semantics { contentDescription = label + if (plus) "增加五分钟" else "减少五分钟" }
            .background(if (hovered && active) palette.primarySoft else DesktopSurfaceTokens.PillTrackBg, CircleShape)
            .desktopInteractive(interaction, enabled = active) { step(delta) },
            contentAlignment = Alignment.Center) {
            Text(if (plus) "+" else "−", fontSize = 21.sp, color = when {
                !active -> palette.subtle
                hovered -> palette.primary
                else -> palette.ink
            })
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically) {
        adjust(-5)
        Row(Modifier.widthIn(min = 164.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            BasicTextField(
                value = field,
                onValueChange = { next ->
                    if (next.text.length <= 6 && next.text.all(Char::isDigit)) {
                        editor = next
                        if (value != next.text) onInput(next.text)
                    }
                },
                singleLine = true, enabled = enabled,
                modifier = Modifier.testTag("$tag-input").semantics { contentDescription = label + "（分钟）" }
                    .onFocusChanged {
                        if (it.isFocused && !focused) editor = field.copy(selection = TextRange(0, value.length))
                        focused = it.isFocused
                    }.onPreviewKeyEvent {
                        if (!enabled || it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val delta = if (it.isShiftPressed) 5 else 1
                        when (it.key) {
                            Key.DirectionUp -> step(delta)
                            Key.DirectionDown -> step(-delta)
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    }.width(fieldWidth),
                textStyle = style,
                cursorBrush = SolidColor(palette.primary),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.Center) {
                        if (value.isEmpty() && !focused) Text("–", color = palette.subtle, fontSize = 32.sp)
                        inner()
                    }
                },
            )
            Text("分钟", Modifier.padding(start = 6.dp, top = 12.dp), fontSize = 14.sp, color = palette.muted)
        }
        adjust(5)
    }
    Row(Modifier.fillMaxWidth().background(DesktopSurfaceTokens.PillTrackBg, RoundedCornerShape(11.dp))
        .padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        presets.forEach { amount ->
            val active = minutes == amount
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            Box(Modifier.weight(1f).heightIn(min = 32.dp).testTag("$tag-$amount")
                .semantics { selected = active; contentDescription = "$amount 分钟" }
                .background(when {
                    active -> Color.White
                    hovered && enabled -> Color.White.copy(alpha = .6f)
                    else -> Color.Transparent
                }, RoundedCornerShape(8.dp))
                .desktopInteractive(interaction, enabled = enabled) {
                    if (focused) focus.clearFocus()
                    onInput(amount.toString())
                },
                contentAlignment = Alignment.Center) {
                Text(amount.toString(), color = if (active) palette.primary else palette.muted,
                    fontSize = 14.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}
