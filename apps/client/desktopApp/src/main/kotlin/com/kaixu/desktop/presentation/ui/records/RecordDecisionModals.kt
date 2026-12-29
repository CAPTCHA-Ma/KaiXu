package com.kaixu.desktop.presentation.ui.records

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kaixu.desktop.presentation.components.DesktopPanelSurface
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.window.LocalWindowsTitleBar
import com.kaixu.domain.model.scheduling.EditScope
import com.kaixu.domain.usecase.scheduling.FixedEventConfirmation
import com.kaixu.domain.usecase.scheduling.ScheduleConflictKind

internal data class RecordChoiceOption(
    val title: String,
    val subtitle: String,
    val highlighted: Boolean = false,
    val danger: Boolean = false,
    val tag: String? = null,
    val onClick: () -> Unit,
)

/** 关键事务决策外壳：支持全画布独立界面（工作区无浮层模式）与弹窗模式。 */
@Composable
internal fun RecordModalShell(
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    dismissEnabled: Boolean = true,
    modifier: Modifier = Modifier,
    fullScreen: Boolean = false,
    maxWidth: Dp = 460.dp,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val enterAnim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        enterAnim.animateTo(1f, RecordMotion.PopoverSpring)
    }
    if (fullScreen) {
        DesktopPanelSurface(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
            androidx.compose.foundation.layout.Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = modifier
                        .widthIn(min = 420.dp, max = maxOf(540.dp, maxWidth))
                        .fillMaxWidth()
                        .graphicsLayer {
                            val p = enterAnim.value
                            alpha = p.coerceIn(0f, 1f)
                            translationY = (1f - p) * 6.dp.toPx()
                        },
                    shape = RoundedCornerShape(16.dp),
                    color = Color.White,
                    shadowElevation = 0.dp,
                ) {
                    RecordModalCardBody(title, subtitle, headerAction, content)
                }
            }
        }
    } else {
        val titleBar = LocalWindowsTitleBar.current
        DisposableEffect(titleBar) {
            val release = titleBar?.acquireDim()
            onDispose { release?.invoke() }
        }
        Dialog(
            onDismissRequest = { if (dismissEnabled) onDismiss() },
            properties = DialogProperties(usePlatformDefaultWidth = maxWidth <= 460.dp),
        ) {
            Surface(
                modifier = modifier
                    .widthIn(min = 380.dp, max = maxWidth)
                    .graphicsLayer {
                        val p = enterAnim.value
                        alpha = p.coerceIn(0f, 1f)
                        val s = .93f + .07f * p
                        scaleX = s
                        scaleY = s
                        translationY = (1f - p) * 8.dp.toPx()
                    },
                shape = RoundedCornerShape(16.dp),
                color = Color.White,
                shadowElevation = 18.dp,
            ) {
                RecordModalCardBody(title, subtitle, headerAction, content)
            }
        }
    }
}

@Composable
private fun RecordModalCardBody(
    title: String,
    subtitle: String?,
    headerAction: (@Composable () -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = currentKaiXuPalette
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, DesktopSurfaceTokens.NeutralBorder, RoundedCornerShape(16.dp))
            .padding(22.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                    color = palette.ink,
                )
                headerAction?.invoke()
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = TextStyle(fontSize = 12.5.sp, lineHeight = 19.sp),
                    color = palette.muted,
                )
            }
        }
        content()
    }
}

/** 通用单步二次确认界面/弹窗（用于删除任务 BR15 说明、删除固定事件、删除个人时段）。 */
@Composable
internal fun RecordConfirmModal(
    title: String,
    message: String,
    confirmLabel: String,
    danger: Boolean = true,
    busy: Boolean = false,
    confirmTag: String? = null,
    fullScreen: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    RecordModalShell(
        title = title,
        subtitle = message,
        onDismiss = onDismiss,
        dismissEnabled = !busy,
        fullScreen = fullScreen,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            DesktopPillButton(
                text = "取消",
                tone = DesktopPillTone.GHOST,
                enabled = !busy,
                onClick = onDismiss,
            )
            DesktopPillButton(
                text = if (busy) "处理中…" else confirmLabel,
                tone = if (danger) DesktopPillTone.DANGER else DesktopPillTone.PRIMARY,
                enabled = !busy,
                onClick = onConfirm,
                modifier = if (confirmTag != null) Modifier.testTag(confirmTag) else Modifier,
            )
        }
    }
}

/**
 * 通用多选项决策弹窗：
 * 复用于 UC11 完成任务处理未来时段（保留 / 取消）及重复事件作用域选择（仅本次 / 本次及后续）。
 */
@Composable
internal fun RecordChoiceModal(
    title: String,
    subtitle: String,
    summaryLines: List<Pair<String, String>> = emptyList(),
    options: List<RecordChoiceOption>,
    cancelLabel: String = "取消",
    busy: Boolean = false,
    onDismiss: () -> Unit,
) {
    val palette = currentKaiXuPalette
    RecordModalShell(
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
        dismissEnabled = !busy,
    ) {
        if (summaryLines.isNotEmpty()) {
            DesktopSubSurface(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    summaryLines.forEach { (left, right) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = left,
                                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                                color = palette.ink,
                            )
                            if (right.isNotBlank()) {
                                Text(
                                    text = right,
                                    style = TextStyle(fontSize = 12.sp),
                                    color = palette.muted,
                                )
                            }
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val bg by animateColorAsState(
                    when {
                        option.highlighted -> palette.primarySoft
                        hovered && !busy -> DesktopSurfaceTokens.SubCardBg
                        else -> Color.White
                    },
                    DesktopSurfaceTokens.colorTween(150),
                    label = "choice-bg",
                )
                val border by animateColorAsState(
                    when {
                        option.danger -> palette.liveAccent.copy(alpha = if (hovered) .7f else .4f)
                        option.highlighted -> if (hovered) palette.primary else palette.primaryBorder
                        hovered && !busy -> DesktopSurfaceTokens.StrongNeutralBorder
                        else -> DesktopSurfaceTokens.NeutralBorder
                    },
                    DesktopSurfaceTokens.colorTween(150),
                    label = "choice-bd",
                )
                val titleColor = when {
                    option.danger -> palette.liveAccent
                    option.highlighted -> palette.primary
                    else -> palette.ink
                }
                val shape = RoundedCornerShape(12.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(bg)
                        .border(1.dp, border, shape)
                        .desktopInteractive(
                            interactionSource = interaction,
                            enabled = !busy,
                            role = Role.Button,
                            pressScale = .98f,
                            onClick = option.onClick,
                        )
                        .padding(12.dp)
                        .then(if (option.tag != null) Modifier.testTag(option.tag) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = option.title,
                        style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        color = titleColor,
                    )
                    Text(
                        text = option.subtitle,
                        style = TextStyle(fontSize = 12.sp),
                        color = palette.muted,
                    )
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            DesktopPillButton(
                text = cancelLabel,
                tone = DesktopPillTone.GHOST,
                enabled = !busy,
                onClick = onDismiss,
            )
        }
    }
}

@Composable
internal fun RecordFixedEventConflictModal(
    confirmation: FixedEventConfirmation,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val items = confirmation.conflicts.map { c ->
        val kind = when (c.kind) {
            ScheduleConflictKind.EVENT -> "固定事件重叠"
            ScheduleConflictKind.WORK_SESSION -> "工作时段重叠"
        }
        Triple(
            kind,
            c.title,
            "${RecordTimeFormatter.formatDateTimeCompact(c.startsAt)} – ${RecordTimeFormatter.formatClock(c.endsAt)}",
        )
    }
    RecordConflictDialogBody(
        title = "检测到时间重叠",
        items = items,
        confirmLabel = "确认保留重叠",
        busy = busy,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Composable
private fun RecordConflictDialogBody(
    title: String,
    items: List<Triple<String, String, String>>,
    confirmLabel: String,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = currentKaiXuPalette
    RecordModalShell(
        title = title,
        subtitle = "确认保存不会自动移动已有安排，你也可以返回微调时间。",
        onDismiss = onDismiss,
        dismissEnabled = !busy,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items.forEach { (kind, name, time) ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(palette.liveTint)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = kind,
                        style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                        color = palette.liveAccent,
                    )
                    Text(
                        text = name,
                        style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        color = palette.ink,
                    )
                    if (time.isNotBlank()) {
                        Text(
                            text = time,
                            style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                            color = palette.muted,
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            DesktopPillButton(
                text = "返回微调",
                tone = DesktopPillTone.GHOST,
                enabled = !busy,
                onClick = onDismiss,
            )
            DesktopPillButton(
                text = if (busy) "保存中…" else confirmLabel,
                tone = DesktopPillTone.PRIMARY,
                enabled = !busy,
                onClick = onConfirm,
                modifier = Modifier.testTag("record-conflict-confirm"),
            )
        }
    }
}

/** 侧栏和完整详情统一按原定课次选择影响范围。 */
@Composable
internal fun RecordEventScopeModal(
    date: String,
    ruleChanged: Boolean,
    busy: Boolean,
    isDelete: Boolean = false,
    onDismiss: () -> Unit,
    onSelect: (EditScope) -> Unit,
) {
    RecordChoiceModal(
        title = if (isDelete) "删除重复事件" else "应用修改范围",
        subtitle = if (ruleChanged) "重复时间的修改将应用于本次及后续安排。" else "请选择范围",
        options = listOfNotNull(
            if (ruleChanged) null else RecordChoiceOption(
                title = "仅本次（$date）",
                subtitle = "其余重复安排保持原计划不变",
                tag = "event-scope-this",
                onClick = { onSelect(EditScope.THIS_OCCURRENCE) },
            ),
            RecordChoiceOption(
                title = "本次及后续所有安排",
                subtitle = if (isDelete) "历史安排不受影响" else "若本次或后续已有改期或取消，整段修改将被阻止",
                highlighted = !isDelete,
                danger = isDelete,
                tag = "event-scope-future",
                onClick = { onSelect(EditScope.THIS_AND_FUTURE) },
            ),
        ),
        busy = busy,
        onDismiss = onDismiss,
    )
}
