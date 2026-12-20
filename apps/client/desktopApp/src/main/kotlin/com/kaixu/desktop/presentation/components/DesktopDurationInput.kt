package com.kaixu.desktop.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import kotlin.math.abs
import kotlin.math.roundToInt

/** 全局统一的时长单位枚举（分钟 / 小时 / 天）。 */
enum class DesktopDurationUnit(val label: String, val minutesPerUnit: Int) {
    MINUTES("分钟", 1),
    HOURS("小时", 60),
    DAYS("天", 1440),
}

/** 将分钟数按指定单位格式化为清爽数字文本（整除不带小数，否则最多保留两位小数且去尾零）。 */
fun formatDurationInUnit(minutes: Int, unit: DesktopDurationUnit): String {
    if (unit == DesktopDurationUnit.MINUTES) return minutes.toString()
    val value = minutes.toDouble() / unit.minutesPerUnit
    val roundedInt = value.roundToInt()
    if (abs(value - roundedInt) < 1e-6) return roundedInt.toString()
    val scaled = (value * 100.0).roundToInt() / 100.0
    val formatted = "%.2f".format(java.util.Locale.ROOT, scaled)
    return formatted.trimEnd('0').trimEnd('.')
}

/**
 * 桌面端统一的时长输入 + 单位切换控件：
 * 一体化瓷感输入框，左侧支持手动输入整数/小数，右侧内嵌精致悬浮下拉切换「分钟 / 小时 / 天」。
 * 初始单位固定为 MINUTES，确保直接键入纯数字时的默认语义为分钟；用户主动切换单位时自动按比例换算当前值。
 */
@Composable
fun DesktopDurationUnitInput(
    minutes: Int?,
    onMinutesChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "",
    placeholder: String = "未设",
    enabled: Boolean = true,
    allowNull: Boolean = true,
    allowZero: Boolean = false,
    maxMinutes: Int = 100_000,
    units: List<DesktopDurationUnit> = DesktopDurationUnit.entries,
    compact: Boolean = false,
    showClearButton: Boolean = false,
    isError: Boolean = false,
    highlightBorder: Boolean = false,
    inputWidth: Dp? = null,
    height: Dp = if (compact) 30.dp else 36.dp,
    inputTag: String? = null,
    unitTriggerTag: String? = null,
    unitItemTagPrefix: String? = null,
    clearTag: String? = null,
    inputContentDescription: String? = null,
    onPreviewKeyEvent: ((KeyEvent) -> Boolean)? = null,
) {
    val palette = currentKaiXuPalette
    val activeUnits = remember(units) { units.ifEmpty { DesktopDurationUnit.entries } }
    val sanitized = minutes?.takeIf { if (allowZero) it >= 0 else it > 0 }?.coerceAtMost(maxMinutes)

    var unit by remember { mutableStateOf(activeUnits.first()) }
    var inputText by remember { mutableStateOf(sanitized?.let { formatDurationInUnit(it, unit) }.orEmpty()) }
    var lastEmitted by remember { mutableStateOf(sanitized) }
    var focused by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(sanitized) {
        if (sanitized != lastEmitted) {
            lastEmitted = sanitized
            if (sanitized == null) {
                inputText = ""
            } else {
                val formatted = formatDurationInUnit(sanitized, unit)
                val roundTrip = formatted.toDoubleOrNull()?.let { (it * unit.minutesPerUnit).roundToInt() }
                if (roundTrip == sanitized) {
                    inputText = formatted
                } else {
                    unit = DesktopDurationUnit.MINUTES
                    inputText = sanitized.toString()
                }
            }
        }
    }

    val shape = RoundedCornerShape(if (compact) 8.dp else 10.dp)
    val bg by animateColorAsState(
        targetValue = when {
            focused && enabled -> Color.White
            menuOpen && enabled -> Color.White
            else -> DesktopSurfaceTokens.SubCardBg
        },
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "duration-input-bg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isError -> palette.liveAccent
            (focused || menuOpen) && enabled -> palette.primary
            highlightBorder -> palette.primaryBorder
            else -> DesktopSurfaceTokens.NeutralBorder
        },
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "duration-input-bd",
    )
    val unitInteraction = remember { MutableInteractionSource() }
    val unitHovered by unitInteraction.collectIsHoveredAsState()
    val unitBg by animateColorAsState(
        targetValue = when {
            menuOpen -> palette.primarySoft
            unitHovered && enabled -> palette.primarySoft.copy(alpha = .58f)
            else -> Color.Transparent
        },
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "duration-unit-bg",
    )

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (label.isNotEmpty()) {
            Text(
                text = label,
                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                color = if (isError) palette.liveAccent else palette.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            modifier = Modifier
                .then(if (inputWidth != null) Modifier.width(inputWidth) else Modifier.fillMaxWidth())
                .height(height)
                .clip(shape)
                .background(bg)
                .border(if (focused || menuOpen || isError) 1.2.dp else 1.dp, borderColor, shape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = inputText,
                onValueChange = { next ->
                    val valid = next.length <= 7 &&
                        next.count { it == '.' } <= 1 &&
                        next.all { it.isDigit() || it == '.' }
                    if (valid) {
                        inputText = next
                        if (next.isBlank()) {
                            if (allowNull) {
                                lastEmitted = null
                                onMinutesChange(null)
                            }
                        } else {
                            val parsed = next.toDoubleOrNull()
                            if (parsed != null && (if (allowZero) parsed >= 0.0 else parsed > 0.0)) {
                                val converted = (parsed * unit.minutesPerUnit).roundToInt()
                                val minVal = if (allowZero) 0 else 1
                                if (converted in minVal..maxMinutes) {
                                    lastEmitted = converted
                                    onMinutesChange(converted)
                                }
                            }
                        }
                    }
                },
                enabled = enabled,
                singleLine = true,
                textStyle = TextStyle(
                    color = if (enabled) palette.ink else palette.muted,
                    fontSize = if (compact) 12.sp else 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                    textAlign = if (compact) TextAlign.Center else TextAlign.Start,
                ),
                cursorBrush = SolidColor(palette.primary),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = if (compact) 5.dp else 11.dp)
                    .onFocusChanged { state ->
                        focused = state.isFocused
                        if (!state.isFocused && inputText.isNotBlank()) {
                            val mins = lastEmitted
                            if (mins != null) {
                                val roundTrip = inputText.toDoubleOrNull()?.let { (it * unit.minutesPerUnit).roundToInt() }
                                if (roundTrip == mins) {
                                    inputText = formatDurationInUnit(mins, unit)
                                }
                            }
                        }
                    }
                    .then(if (onPreviewKeyEvent != null) Modifier.onPreviewKeyEvent(onPreviewKeyEvent) else Modifier)
                    .then(if (inputContentDescription != null) Modifier.semantics { contentDescription = inputContentDescription } else Modifier)
                    .then(if (inputTag != null) Modifier.testTag(inputTag) else Modifier),
                decorationBox = { inner ->
                    Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = if (compact) Alignment.Center else Alignment.CenterStart,
                    ) {
                        if (inputText.isEmpty() && placeholder.isNotEmpty()) {
                            Text(
                                text = placeholder,
                                style = TextStyle(
                                    fontSize = if (compact) 11.5.sp else 12.5.sp,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = palette.subtle,
                                maxLines = 1,
                            )
                        }
                        inner()
                    }
                },
            )

            if (showClearButton && enabled && inputText.isNotEmpty() && allowNull) {
                val clearInteraction = remember { MutableInteractionSource() }
                val clearHovered by clearInteraction.collectIsHoveredAsState()
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .padding(end = 2.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (clearHovered) DesktopSurfaceTokens.PillTrackBg else Color.Transparent)
                        .desktopInteractive(
                            interactionSource = clearInteraction,
                            role = Role.Button,
                            pressScale = .9f,
                            onClick = {
                                inputText = ""
                                lastEmitted = null
                                onMinutesChange(null)
                            },
                        )
                        .then(if (clearTag != null) Modifier.testTag(clearTag) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "×",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (clearHovered) palette.ink else palette.subtle,
                    )
                }
            }

            Box(
                Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .padding(vertical = if (compact) 6.dp else 7.dp)
                    .background(DesktopSurfaceTokens.HairlineDivider),
            )

            Box(modifier = Modifier.fillMaxHeight()) {
                Row(
                    modifier = Modifier
                        .fillMaxHeight()
                        .background(unitBg)
                        .desktopInteractive(
                            interactionSource = unitInteraction,
                            enabled = enabled,
                            role = Role.DropdownList,
                            pressScale = .97f,
                            onClick = { menuOpen = !menuOpen },
                        )
                        .padding(horizontal = if (compact) 5.dp else 9.dp)
                        .then(if (unitTriggerTag != null) Modifier.testTag(unitTriggerTag) else Modifier)
                        .semantics { contentDescription = "选择时间单位" },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = unit.label,
                        style = TextStyle(
                            fontSize = if (compact) 11.5.sp else 12.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = when {
                            !enabled -> palette.subtle
                            menuOpen -> palette.primary
                            else -> palette.ink
                        },
                        maxLines = 1,
                    )
                    DesktopChevronGlyph(
                        expanded = menuOpen,
                        color = if (menuOpen) palette.primary else palette.muted,
                        modifier = Modifier.size(9.dp),
                    )
                }

                DesktopFloatingDropdown(
                    expanded = menuOpen,
                    items = activeUnits,
                    selectedItem = unit,
                    itemLabel = { it.label },
                    onSelect = { nextUnit ->
                        val previousMinutes = lastEmitted ?: inputText.toDoubleOrNull()?.let {
                            (it * unit.minutesPerUnit).roundToInt()
                        }
                        unit = nextUnit
                        if (previousMinutes != null) {
                            inputText = formatDurationInUnit(previousMinutes, nextUnit)
                        }
                    },
                    onDismissRequest = { menuOpen = false },
                    alignment = Alignment.TopEnd,
                    yOffsetDp = height + 4.dp,
                    minWidth = 96.dp,
                    itemTag = unitItemTagPrefix?.let { prefix -> { opt -> "$prefix-${opt.name}" } },
                )
            }
        }
    }
}

/** 独立紧凑单位切换胶囊，供自带加减微调按钮的时长选择器（如 EstimateMinutesPicker）复用。 */
@Composable
fun DesktopUnitDropdownBadge(
    unit: DesktopDurationUnit,
    onUnitChange: (DesktopDurationUnit) -> Unit,
    modifier: Modifier = Modifier,
    units: List<DesktopDurationUnit> = DesktopDurationUnit.entries,
    enabled: Boolean = true,
    triggerTag: String? = null,
    itemTagPrefix: String? = null,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        DesktopDropdownTrigger(
            label = unit.label,
            expanded = open,
            enabled = enabled,
            cornerRadius = 9.dp,
            padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 9.dp, vertical = 5.dp),
            onClick = { open = !open },
            modifier = Modifier
                .then(if (triggerTag != null) Modifier.testTag(triggerTag) else Modifier)
                .semantics { contentDescription = "选择时间单位" },
        )
        DesktopFloatingDropdown(
            expanded = open,
            items = units,
            selectedItem = unit,
            itemLabel = { it.label },
            onSelect = onUnitChange,
            onDismissRequest = { open = false },
            alignment = Alignment.TopEnd,
            yOffsetDp = 34.dp,
            minWidth = 96.dp,
            itemTag = itemTagPrefix?.let { prefix -> { opt -> "$prefix-${opt.name}" } },
        )
    }
}
