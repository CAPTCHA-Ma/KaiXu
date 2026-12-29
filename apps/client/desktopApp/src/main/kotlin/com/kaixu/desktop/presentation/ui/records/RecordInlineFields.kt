package com.kaixu.desktop.presentation.ui.records

import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.input.key.*
import com.kaixu.domain.model.scheduling.MilestoneRef
import com.kaixu.domain.model.scheduling.ref
import com.kaixu.domain.model.tasks.TaskStep
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.desktop.presentation.ui.home.SharedDateField
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopRecordGlyph
import com.kaixu.desktop.presentation.components.DesktopRecordGlyphKind
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.viewmodel.records.RecordDetailViewModel
import com.kaixu.desktop.presentation.viewmodel.records.SameDayScheduleNeighbor
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.isResourceHttpUrl
import com.kaixu.domain.model.workspaces.Workspace
import java.util.UUID

@Composable
internal fun RecordTextBlock(
    title: String,
    text: String?,
    accentColor: Color? = null,
    editPlaceholder: String = "",
    onDraftChange: ((String) -> Unit)? = null,
    enabled: Boolean = true,
    inputTag: String? = null,
) {
    if (onDraftChange == null && text.isNullOrBlank()) return
    val palette = currentKaiXuPalette
    val barColor = accentColor ?: palette.primary
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RecordSectionTitle(title = title)

        if (onDraftChange != null) {
            val draft = text.orEmpty()
            var focused by remember { mutableStateOf(false) }
            val bg by animateColorAsState(
                if (focused) Color.White else DesktopSurfaceTokens.SubCardBg,
                DesktopSurfaceTokens.colorTween(150),
                label = "textblock-bg",
            )
            val border by animateColorAsState(
                if (focused) palette.primary else palette.primaryBorder,
                DesktopSurfaceTokens.colorTween(150),
                label = "textblock-bd",
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 104.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(bg)
                    .border(1.2.dp, border, RoundedCornerShape(12.dp))
                    .padding(13.dp),
            ) {
                if (draft.isEmpty()) {
                    Text(
                        text = editPlaceholder,
                        style = TextStyle(fontSize = 13.5.sp, lineHeight = 22.sp),
                        color = palette.subtle,
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { if (enabled) onDraftChange(it) },
                    enabled = enabled,
                    cursorBrush = SolidColor(palette.primary),
                    textStyle = TextStyle(
                        fontSize = 13.5.sp,
                        lineHeight = 22.sp,
                        color = palette.ink,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused }
                        .then(if (inputTag != null) Modifier.testTag(inputTag) else Modifier),
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .width(2.5.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(barColor.copy(alpha = .38f)),
                )
                Text(
                    text = text.orEmpty(),
                    style = TextStyle(fontSize = 13.5.sp, lineHeight = 23.sp),
                    color = palette.ink.copy(alpha = .92f),
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
        }
    }
}

internal data class RecordMetricItem(
    val label: String,
    val value: String,
    val icon: RecordMenuIconKind,
    val valueColor: Color? = null,
    val tag: String? = null,
)

@Composable
internal fun RecordEditorialMetricsGrid(items: List<RecordMetricItem>) {
    val palette = currentKaiXuPalette
    val rows = remember(items) { items.chunked(2) }
    Column(modifier = Modifier.fillMaxWidth()) {
        DesktopHairlineDivider()
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            ) {
                rowItems.forEachIndexed { colIndex, item ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(horizontal = 10.dp, vertical = 11.dp)
                            .then(if (item.tag != null) Modifier.testTag(item.tag) else Modifier),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            RecordVectorIcon(item.icon, color = palette.subtle, modifier = Modifier.size(12.dp))
                            Text(
                                text = item.label,
                                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                                color = palette.muted,
                                maxLines = 1,
                            )
                        }
                        Text(
                            text = item.value,
                            style = TextStyle(
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum",
                            ),
                            color = item.valueColor ?: palette.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (colIndex < rowItems.lastIndex) {
                        Box(
                            Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .padding(vertical = 8.dp)
                                .background(DesktopSurfaceTokens.HairlineDivider),
                        )
                    }
                }
                if (rowItems.size == 1) Spacer(Modifier.weight(1f))
            }
            DesktopHairlineDivider()
        }
    }
}

/** 聚焦高亮的紧凑单行输入框。 */
@Composable
internal fun RecordCompactInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    inputTag: String? = null,
    lines: Int = 1,
    onEnter: (() -> Unit)? = null,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
) {
    val palette = currentKaiXuPalette
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        if (focused) Color.White else DesktopSurfaceTokens.SubCardBg,
        DesktopSurfaceTokens.colorTween(150),
        label = "input-bg",
    )
    val border by animateColorAsState(
        if (focused) palette.primary else DesktopSurfaceTokens.NeutralBorder,
        DesktopSurfaceTokens.colorTween(150),
        label = "input-bd",
    )
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (label.isNotEmpty()) {
            Text(
                text = label,
                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                color = palette.muted,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(bg)
                .border(1.2.dp, border, RoundedCornerShape(10.dp))
                .padding(horizontal = 11.dp, vertical = 8.dp),
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(
                    text = placeholder,
                    style = TextStyle(fontSize = 12.5.sp, fontFeatureSettings = "tnum"),
                    color = palette.subtle,
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = { if (enabled) onValueChange(it) },
                visualTransformation = visualTransformation,
                singleLine = lines == 1,
                maxLines = lines,
                minLines = minOf(lines, 4),
                enabled = enabled,
                cursorBrush = SolidColor(palette.primary),
                textStyle = TextStyle(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum",
                    color = palette.ink,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .then(if (onEnter == null) Modifier else Modifier.onPreviewKeyEvent {
                        if (it.key != Key.Enter || !enabled) false else {
                            if (it.type == KeyEventType.KeyDown) onEnter()
                            true
                        }
                    })
                    .then(if (inputTag != null) Modifier.testTag(inputTag) else Modifier),
            )
        }
    }
}

/** 轻量化选项胶囊条。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> RecordOptionChipRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    enabled: Boolean = true,
    tagPrefix: String? = null,
    selectedValues: Collection<T>? = null,
    tagValue: (T) -> String = { it.toString() },
) {
    val palette = currentKaiXuPalette
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEach { (value, label) ->
            val active = selectedValues?.contains(value) ?: (value == selected)
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            val bg by animateColorAsState(
                when {
                    active -> palette.primarySoft
                    hovered && enabled -> DesktopSurfaceTokens.SubCardHoverBg
                    else -> DesktopSurfaceTokens.PillTrackBg
                },
                DesktopSurfaceTokens.colorTween(150),
                label = "chip-bg-$label",
            )
            val border by animateColorAsState(
                when {
                    active -> palette.primaryBorder
                    hovered && enabled -> DesktopSurfaceTokens.StrongNeutralBorder
                    else -> DesktopSurfaceTokens.StrongNeutralBorder.copy(alpha = 0f)
                },
                DesktopSurfaceTokens.colorTween(150),
                label = "chip-bd-$label",
            )
            val shape = RoundedCornerShape(999.dp)
            Box(
                modifier = Modifier
                    .clip(shape)
                    .background(bg)
                    .border(1.dp, border, shape)
                    .desktopInteractive(
                        interactionSource = interaction,
                        enabled = enabled,
                        role = if (selectedValues == null) Role.RadioButton else Role.Checkbox,
                        pressScale = .95f,
                        onClick = { onSelect(value) },
                    )
                    .padding(horizontal = 11.dp, vertical = 5.dp)
                    .semantics { this.selected = active }
                    .then(if (tagPrefix != null) Modifier.testTag("$tagPrefix-${tagValue(value)}") else Modifier),
            ) {
                Text(
                    text = label,
                    style = TextStyle(
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    color = when {
                        active -> palette.primary
                        hovered && enabled -> palette.ink
                        else -> palette.muted
                    },
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 无外框开放式七日节奏轴（供固定事件浏览态使用）：
 * 摒弃生硬的灰底圆角矩形包裹，7 枚圆形星期节点串联在极细水平轴线上，高亮课次星期与当前发生日。
 */
@Composable
internal fun RecordMinimalWeekdayTrack(
    activeDays: Set<Int>,
    occurrenceWeekday: Int,
    accent: Color,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    Box(
        modifier = modifier.fillMaxWidth().padding(vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        // 贯穿背后的极细基线轨道
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .height(1.dp)
                .background(DesktopSurfaceTokens.HairlineDivider),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            (1..7).forEach { day ->
                val isRepeatDay = day in activeDays
                val isCurrentOcc = day == occurrenceWeekday
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(31.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isRepeatDay && isCurrentOcc -> accent
                                    isRepeatDay -> tint
                                    isCurrentOcc -> palette.primarySoft
                                    else -> Color.White
                                },
                            )
                            .border(
                                width = if (isCurrentOcc || isRepeatDay) 1.2.dp else 1.dp,
                                color = when {
                                    isRepeatDay && isCurrentOcc -> accent
                                    isRepeatDay -> accent.copy(alpha = .42f)
                                    isCurrentOcc -> accent.copy(alpha = .55f)
                                    else -> DesktopSurfaceTokens.HairlineDivider
                                },
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = RecordTimeFormatter.weekdayShortChar(day),
                            style = TextStyle(
                                fontSize = 11.5.sp,
                                fontWeight = if (isRepeatDay || isCurrentOcc) FontWeight.Bold else FontWeight.Medium,
                            ),
                            color = when {
                                isRepeatDay && isCurrentOcc -> Color.White
                                isRepeatDay -> accent
                                isCurrentOcc -> accent
                                else -> palette.subtle
                            },
                        )
                    }
                    Box(
                        Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isCurrentOcc -> accent
                                    isRepeatDay -> accent.copy(alpha = .45f)
                                    else -> Color.Transparent
                                },
                            ),
                    )
                }
            }
        }
    }
}

/** 编辑态七日重复多选矩阵。 */
@Composable
internal fun RecordWeekdayGrid(
    selectedDays: Set<Int>,
    accent: Color,
    tint: Color,
    enabled: Boolean = true,
    onToggleDay: (Int) -> Unit,
    tagPrefix: String? = null,
) {
    val palette = currentKaiXuPalette
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        (1..7).forEach { day ->
            val active = day in selectedDays
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            val bg by animateColorAsState(
                when {
                    active && hovered && enabled -> lerp(tint, accent, .14f)
                    active -> tint
                    hovered && enabled -> DesktopSurfaceTokens.SubCardHoverBg
                    else -> Color.White
                },
                DesktopSurfaceTokens.colorTween(150),
                label = "weekday-bg-$day",
            )
            val border by animateColorAsState(
                when {
                    active -> accent.copy(alpha = if (hovered && enabled) .55f else .32f)
                    hovered && enabled -> DesktopSurfaceTokens.StrongNeutralBorder
                    else -> DesktopSurfaceTokens.HairlineDivider
                },
                DesktopSurfaceTokens.colorTween(150),
                label = "weekday-bd-$day",
            )
            val shape = RoundedCornerShape(999.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(shape)
                    .background(bg)
                    .border(1.dp, border, shape)
                    .desktopInteractive(
                        interactionSource = interaction,
                        enabled = enabled,
                        role = Role.Checkbox,
                        pressScale = .92f,
                        onClick = { onToggleDay(day) },
                    )
                    .then(if (tagPrefix != null) Modifier.testTag("$tagPrefix-$day") else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = RecordTimeFormatter.weekdayShortChar(day),
                    style = TextStyle(fontSize = 12.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium),
                    color = when {
                        active -> accent
                        hovered && enabled -> palette.ink
                        else -> palette.subtle
                    },
                )
            }
        }
    }
}

@Composable
internal fun RecordWorkspaceSelector(
    workspaces: List<Workspace>,
    selectedWorkspaceId: String?,
    onSelect: (String?) -> Unit,
    enabled: Boolean = true,
) {
    val options: List<Pair<String?, String>> = buildList {
        add(null to "不归属工作区")
        workspaces.forEach { add(it.id to it.name) }
    }
    RecordOptionChipRow(
        options = options,
        selected = selectedWorkspaceId,
        onSelect = onSelect,
        enabled = enabled,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecordTimeRangeEditor(
    value: RecordTimeInput,
    tagPrefix: String,
    enabled: Boolean,
    overnight: Boolean = false,
    onChange: (RecordTimeInput) -> Unit,
) {
    val palette = currentKaiXuPalette
    val duration = remember(value) { value.parse()?.let { (start, end) -> end - start } }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SharedDateField(value.date, "$tagPrefix-date", enabled, label = "日期") {
            onChange(value.copy(date = it))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RecordCompactInput(
                label = "开始时间",
                value = value.startClock,
                onValueChange = { onChange(value.copy(startClock = it)) },
                placeholder = "14:00",
                enabled = enabled,
                modifier = Modifier.weight(1f),
                inputTag = "$tagPrefix-start",
            )
            RecordCompactInput(
                label = "结束时间",
                value = value.endClock,
                onValueChange = { onChange(value.copy(endClock = it)) },
                placeholder = "15:00",
                enabled = enabled,
                modifier = Modifier.weight(1f),
                inputTag = "$tagPrefix-end",
            )
        }
        if (overnight) {
            val options = listOf(0L to "当天结束", 1L to "次日结束") +
                if (value.endDays > 1L) listOf(value.endDays to "${value.endDays} 天后结束") else emptyList()
            RecordOptionChipRow(options, value.endDays, { onChange(value.copy(endDays = it)) }, enabled, "$tagPrefix-days")
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            FlowRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(30 to "30m", 60 to "1h", 90 to "1.5h", 120 to "2h").forEach { (mins, label) ->
                    DesktopPillButton(
                        text = label,
                        tone = DesktopPillTone.SECONDARY,
                        enabled = enabled,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        onClick = {
                            onChange(if (overnight) value.withDuration(mins)
                                else value.copy(endClock = RecordTimeFormatter.shiftClock(value.startClock, mins)))
                        },
                    )
                }
            }
            if (duration != null) {
                val durationInvalid = duration <= 0
                Text(
                    text = if (durationInvalid) "结束需晚于开始" else RecordTimeFormatter.formatDurationMillis(duration),
                    style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = if (durationInvalid) palette.liveAccent else palette.muted,
                )
            }
        }
    }
}

@Composable
internal fun RecordSteps(
    items: List<TaskStep>,
    accentColor: Color,
    tagPrefix: String,
    enabled: Boolean,
    editing: Boolean,
    title: String = "步骤",
    reorder: Boolean = false,
    showHeader: Boolean = true,
    onChange: (List<TaskStep>) -> Unit,
) {
    if (!editing && items.isEmpty()) return
    val palette = currentKaiXuPalette
    Column(verticalArrangement = Arrangement.spacedBy(if (showHeader) 8.dp else 4.dp)) {
        if (showHeader) {
            RecordSectionTitle(
                title = title,
                badge = if (items.isEmpty()) null else "${items.count { it.done }} / ${items.size}",
            )
        }
        if (editing) {
            items.forEachIndexed { index, item ->
                key(item.id) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RecordCompactInput(
                            label = "",
                            value = item.text,
                            onValueChange = { value ->
                                onChange(items.map { if (it.id == item.id) it.copy(text = value) else it })
                            },
                            placeholder = "步骤名称",
                            enabled = enabled,
                            modifier = Modifier.weight(1f),
                            inputTag = "$tagPrefix-text-$index",
                        )
                        if (enabled && reorder) MoveButtons(items, index, tagPrefix, onChange)
                        RecordEditButton("移除", "$tagPrefix-remove-$index", enabled) { onChange(items - item) }
                    }
                }
            }
            RecordEditButton("添加步骤", "$tagPrefix-add", enabled) {
                onChange(items + TaskStep(UUID.randomUUID().toString(), "", false))
            }
            return@Column
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items.forEach { item ->
                val rowInteraction = remember { MutableInteractionSource() }
                val hovered by rowInteraction.collectIsHoveredAsState()
                // 只改变透明度，避免与透明黑插值时闪过深灰色。
                val hoverAlpha by animateFloatAsState(
                    if (hovered && enabled) 1f else 0f,
                    DesktopSurfaceTokens.colorTween(130),
                    label = "step-hover-alpha-${item.id}",
                )
                val checkScale by animateFloatAsState(
                    targetValue = if (item.done) 1f else .86f,
                    animationSpec = spring(dampingRatio = .62f, stiffness = 620f),
                    label = "chk-scale-${item.id}",
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .drawBehind { drawRect(DesktopSurfaceTokens.SubCardBg, alpha = hoverAlpha) }
                        .then(
                            if (enabled) {
                                Modifier.desktopInteractive(rowInteraction, role = Role.Checkbox, pressScale = .99f) {
                                    onChange(items.map { if (it.id == item.id) it.copy(done = !it.done) else it })
                                }
                            } else {
                                Modifier
                            },
                        )
                        .padding(horizontal = 8.dp, vertical = 7.dp)
                        .testTag("$tagPrefix-item-${item.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(17.dp)
                            .graphicsLayer {
                                scaleX = checkScale
                                scaleY = checkScale
                            }
                            .clip(CircleShape)
                            .background(if (item.done) accentColor else Color.White)
                            .border(
                                width = 1.3.dp,
                                color = if (item.done) accentColor else if (hovered) accentColor.copy(alpha = .6f) else DesktopSurfaceTokens.StrongNeutralBorder,
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (item.done) {
                            RecordVectorIcon(
                                kind = RecordMenuIconKind.CHECK,
                                color = Color.White,
                                modifier = Modifier.size(10.dp),
                            )
                        }
                    }
                    Text(
                        text = item.text,
                        style = TextStyle(
                            fontSize = 12.8.sp,
                            fontWeight = if (item.done) FontWeight.Normal else FontWeight.Medium,
                            textDecoration = if (item.done) TextDecoration.LineThrough else TextDecoration.None,
                        ),
                        color = if (item.done) palette.subtle else palette.ink,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun RecordEditButton(label: String, tag: String, enabled: Boolean, onClick: () -> Unit) {
    DesktopPillButton(
        text = label,
        tone = DesktopPillTone.SECONDARY,
        enabled = enabled,
        padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecordLinksEditor(
    links: RecordLinks,
    available: List<Resource>,
    tagPrefix: String,
    enabled: Boolean,
    extraAction: (@Composable () -> Unit)? = null,
    onChange: (RecordLinks) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RecordSectionTitle("关联资料")
        if (available.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                available.forEach { resource ->
                    val selected = resource.id in links.workspaceIds
                    DesktopPillButton(
                        text = if (selected) "✓ ${resource.name}" else resource.name,
                        tone = if (selected) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY,
                        enabled = enabled,
                        onClick = {
                            val ids = if (selected) links.workspaceIds - resource.id else links.workspaceIds + resource.id
                            onChange(links.copy(workspaceIds = ids))
                        },
                        modifier = Modifier.testTag("$tagPrefix-workspace-${resource.id}"),
                    )
                }
            }
        }
        links.custom.forEachIndexed { index, item ->
            key(item.id) {
                fun update(next: LinkedResourceCard) {
                    onChange(links.copy(custom = links.custom.map { if (it.id == item.id) next else it }))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RecordCompactInput(
                        label = "",
                        value = item.name,
                        onValueChange = { update(item.copy(name = it)) },
                        placeholder = "资料名称",
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                        inputTag = "$tagPrefix-name-$index",
                    )
                    RecordEditButton("移除", "$tagPrefix-remove-$index", enabled) {
                        onChange(links.copy(custom = links.custom - item))
                    }
                }
                RecordCompactInput(
                    label = "",
                    value = item.urlOrPreview,
                    onValueChange = { update(item.copy(urlOrPreview = it)) },
                    placeholder = if (item.isLink) "https://" else "笔记内容（选填）",
                    enabled = enabled,
                    inputTag = "$tagPrefix-content-$index",
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            fun add(isLink: Boolean) {
                val item = LinkedResourceCard(
                    id = UUID.randomUUID().toString(), name = "", urlOrPreview = "", isLink = isLink,
                )
                onChange(links.copy(custom = links.custom + item))
            }
            RecordEditButton("添加笔记", "$tagPrefix-add-note", enabled) { add(false) }
            RecordEditButton("添加链接", "$tagPrefix-add-link", enabled) { add(true) }
            extraAction?.invoke()
        }
    }
}

@Composable
internal fun RecordLinkedResourcesSection(
    resources: List<LinkedResourceCard>,
    accentColor: Color,
    onOpenRealResource: (String) -> Unit,
    tagPrefix: String,
    title: String = "关联资料",
    emptyHint: String? = null,
    controls: (@Composable () -> Unit)? = null,
    itemAction: (@Composable (String) -> Unit)? = null,
) {
    if (resources.isEmpty() && emptyHint == null && controls == null) return
    val palette = currentKaiXuPalette
    val uriHandler = LocalUriHandler.current
    var previewModalItem by remember { mutableStateOf<LinkedResourceCard?>(null) }
    var openError by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RecordSectionTitle(title = title, badge = "${resources.size}", trailing = controls)
        if (resources.isEmpty() && emptyHint != null) Text(emptyHint, color = palette.muted, fontSize = 12.sp)
        if (resources.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cardWidth = if (itemAction == null) 166.dp else 246.dp
            val columns = if (maxWidth >= cardWidth * 2 + 8.dp) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                resources.chunked(columns).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pair.forEach { res ->
                            val fx = rememberRecordPointerFx()
                            val corner = 11.dp
                            val shape = RoundedCornerShape(corner)
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .recordHoverLift(
                                        fx = fx,
                                        shape = shape,
                                        shadowTint = accentColor,
                                        lift = 1.2.dp,
                                        hoverElevation = 6.dp,
                                        pressScale = .985f,
                                    )
                                    .clip(shape)
                                    .recordPorcelainCard(
                                        fx = fx,
                                        restBorder = DesktopSurfaceTokens.HairlineDivider,
                                        hoverBorder = accentColor.copy(alpha = .36f),
                                        cornerRadius = corner,
                                    )
                                    .recordSpotlight(fx, glow = accentColor, cornerRadius = corner, radius = 130.dp)
                                    .recordTrackPointer(fx)
                                    .desktopInteractive(fx.interaction, pressScale = .985f) {
                                        if (res.realResourceId != null) {
                                            onOpenRealResource(res.realResourceId)
                                        } else {
                                            openError = false
                                            previewModalItem = res
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("$tagPrefix-card-${res.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(accentColor.copy(alpha = .09f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    RecordVectorIcon(
                                        kind = if (res.isLink) RecordMenuIconKind.LINK else RecordMenuIconKind.FILE_DOC,
                                        color = accentColor,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                                Text(
                                    text = res.name,
                                    modifier = Modifier.weight(1f),
                                    style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (res.realResourceId != null) itemAction?.invoke(res.realResourceId)
                            }
                        }
                        if (columns == 2 && pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    previewModalItem?.let { item ->
        RecordModalShell(
            title = item.name,
            onDismiss = { previewModalItem = null },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(DesktopSurfaceTokens.SubCardBg)
                    .border(1.dp, DesktopSurfaceTokens.HairlineDivider, RoundedCornerShape(11.dp))
                    .padding(13.dp),
            ) {
                Text(
                    text = item.urlOrPreview.ifBlank { "暂无内容" },
                    style = TextStyle(fontSize = 12.5.sp, lineHeight = 20.sp),
                    color = palette.ink,
                )
            }
            if (openError) Text("无法打开链接", color = palette.liveAccent)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                if (item.isLink && isResourceHttpUrl(item.urlOrPreview)) {
                    DesktopPillButton(
                        text = "打开链接",
                        tone = DesktopPillTone.SECONDARY,
                        onClick = { openError = runCatching { uriHandler.openUri(item.urlOrPreview) }.isFailure },
                    )
                }
                DesktopPillButton(
                    text = "关闭预览",
                    tone = DesktopPillTone.PRIMARY,
                    onClick = { previewModalItem = null },
                )
            }
        }
    }
}

@Composable
internal fun RecordScheduleNeighborsSection(
    neighbors: List<SameDayScheduleNeighbor>,
    onOpenNeighbor: (LocalRecordTarget) -> Unit,
) {
    if (neighbors.isEmpty()) return
    val palette = currentKaiXuPalette
    val overlapCount = neighbors.count { it.overlapsCurrent }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RecordSectionTitle(title = "当日相邻安排", badge = if (overlapCount > 0) "$overlapCount 处重叠" else null)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    val x = 7.dp.toPx()
                    drawLine(
                        color = DesktopSurfaceTokens.HairlineDivider,
                        start = Offset(x, 10.dp.toPx()),
                        end = Offset(x, (size.height - 10.dp.toPx()).coerceAtLeast(10.dp.toPx())),
                        strokeWidth = 1.2.dp.toPx(),
                    )
                },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            neighbors.forEach { item ->
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val itemAccent = when {
                    item.overlapsCurrent -> palette.liveAccent
                    item.kind == RecordKind.EVENT -> palette.fixedAccent
                    else -> palette.sessionAccent
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (hovered) DesktopSurfaceTokens.SubCardBg else Color.Transparent)
                        .desktopInteractive(interaction, pressScale = .985f) {
                            onOpenNeighbor(LocalRecordTarget(item.kind, item.recordId, item.occurrenceDate))
                        }
                        .padding(vertical = 5.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier.width(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        DesktopRecordGlyph(
                            kind = if (item.kind == RecordKind.EVENT) DesktopRecordGlyphKind.EVENT_DOT else DesktopRecordGlyphKind.SESSION_PILL,
                            color = itemAccent,
                            modifier = Modifier.size(
                                width = if (item.kind == RecordKind.SESSION) 10.dp else 7.dp,
                                height = 7.dp,
                            ),
                        )
                    }
                    Text(
                        text = RecordTimeFormatter.formatClockRange(item.startsAt, item.endsAt),
                        style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        color = if (item.overlapsCurrent) palette.liveAccent else palette.muted,
                    )
                    Text(
                        text = item.title,
                        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = palette.ink,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.overlapsCurrent) {
                        Text(
                            text = "重叠",
                            style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                            color = palette.liveAccent,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun RecordFormError(message: String?) {
    if (message == null) return
    Text(
        text = message,
        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
        color = currentKaiXuPalette.liveAccent,
    )
}

@Composable
internal fun RecordEditActions(
    tag: String,
    editor: RecordEditState<*>,
    canEdit: Boolean,
    busy: Boolean,
    onEdit: () -> Unit,
    onSave: () -> Unit,
    editLabel: String = "编辑",
    editTone: DesktopPillTone = DesktopPillTone.SECONDARY,
    primaryAction: @Composable () -> Unit = {},
) {
    if (editor.editing && canEdit) {
        DesktopPillButton(
            text = "取消", tone = DesktopPillTone.GHOST, enabled = !busy, onClick = editor::close,
            modifier = Modifier.testTag("$tag-edit-cancel"),
        )
        DesktopPillButton(
            text = if (busy) "保存中…" else "保存修改", tone = DesktopPillTone.PRIMARY,
            enabled = !busy, onClick = onSave, modifier = Modifier.testTag("$tag-edit-save"),
        )
    } else {
        primaryAction()
        if (canEdit) {
            DesktopPillButton(
                text = editLabel, tone = editTone, enabled = !busy, onClick = onEdit,
                modifier = Modifier.testTag("edit-record"),
            )
        }
    }
}

@Composable
internal fun RecordLocateButton(tag: String, accent: Color, onClick: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        DesktopPillButton(
            text = "在日程中定位 ↗",
            tone = DesktopPillTone.SECONDARY,
            padding = PaddingValues(horizontal = 13.dp, vertical = 6.5.dp),
            leading = { RecordVectorIcon(RecordMenuIconKind.CALENDAR_LOCATE, color = accent, modifier = Modifier.size(12.dp)) },
            onClick = onClick,
            modifier = Modifier.testTag("$tag-locate-schedule"),
        )
    }
}

@Composable
internal fun RecordWorkspaceLinksEditor(
    viewModel: RecordDetailViewModel,
    workspaceId: String?,
    links: RecordLinks,
    tagPrefix: String,
    enabled: Boolean,
    extraAction: (@Composable () -> Unit)? = null,
    onChange: (RecordLinks) -> Unit,
) {
    key(workspaceId) {
        val available by produceState(emptyList<Resource>(), viewModel) {
            value = viewModel.loadWorkspaceResources(workspaceId)
        }
        RecordLinksEditor(links, available, tagPrefix, enabled, extraAction, onChange)
    }
}

@Composable
internal fun RecordSummaryCell(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    Column(
        modifier = modifier.padding(horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = value,
            style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            color = color,
            maxLines = 1,
        )
        Text(
            text = label,
            style = TextStyle(fontSize = 11.sp),
            color = palette.subtle,
            maxLines = 1,
        )
    }
}

@Composable
internal fun MilestonePickerSection(
    stages: List<TaskStage>,
    selected: List<MilestoneRef>,
    enabled: Boolean,
    tag: String,
    title: String = "关联阶段（可多选）",
    onSelect: (List<MilestoneRef>) -> Unit,
) {
    if (stages.isEmpty()) return
    val stageSelected = selected.filter { it.kind == com.kaixu.domain.model.scheduling.MilestoneTargetKind.STAGE }
    Column(Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title.isNotEmpty()) {
            Text(
                text = title,
                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                color = currentKaiXuPalette.muted,
            )
        }
        RecordOptionChipRow(
            options = stages.map { it.ref to it.name },
            selected = stages.first().ref,
            onSelect = { ref ->
                val next = if (ref in stageSelected) stageSelected - ref else stageSelected + ref
                onSelect(next)
            },
            enabled = enabled,
            tagPrefix = tag,
            selectedValues = stageSelected,
            tagValue = { it.targetId },
        )
    }
}
