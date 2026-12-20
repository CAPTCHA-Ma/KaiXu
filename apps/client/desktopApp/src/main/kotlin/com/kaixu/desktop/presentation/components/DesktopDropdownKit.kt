package com.kaixu.desktop.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette

private val FloatingDropdownSpring = spring<Float>(dampingRatio = .78f, stiffness = 460f)

/** 带平滑旋转动效的精致向下箭头，供下拉触发器与可折叠卡片共用。 */
@Composable
fun DesktopChevronGlyph(
    expanded: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = .8f, stiffness = 420f),
        label = "desktop-chevron-rotation",
    )
    Canvas(
        modifier
            .size(10.dp)
            .graphicsLayer { rotationZ = rotation },
    ) {
        val stroke = 1.6.dp.toPx()
        val path = Path().apply {
            moveTo(size.width * .18f, size.height * .32f)
            lineTo(size.width * .50f, size.height * .68f)
            lineTo(size.width * .82f, size.height * .32f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/** 精致圆角对勾矢量，供悬浮下拉菜单选中态与瓷感复选框共用。 */
@Composable
fun DesktopCheckGlyph(
    color: Color,
    modifier: Modifier = Modifier,
    strokeWidth: Dp = 1.7.dp,
) {
    Canvas(modifier.size(12.dp)) {
        val path = Path().apply {
            moveTo(size.width * .18f, size.height * .52f)
            lineTo(size.width * .42f, size.height * .76f)
            lineTo(size.width * .84f, size.height * .24f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

/**
 * 桌面端统一的可复用悬浮下拉菜单：
 * 替代原生 Material3 DropdownMenu，采用纯白瓷感浮层、弹簧缩放渐显、柔和悬停高亮与选中对勾。
 */
@Composable
fun <T> DesktopFloatingDropdown(
    expanded: Boolean,
    items: List<T>,
    selectedItem: T?,
    itemLabel: (T) -> String,
    onSelect: (T) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.TopEnd,
    yOffsetDp: Dp = 34.dp,
    minWidth: Dp = 112.dp,
    maxWidth: Dp = 240.dp,
    menuTag: String? = null,
    itemTag: ((T) -> String)? = null,
    itemSubLabel: ((T) -> String?)? = null,
    itemLeading: (@Composable RowScope.(T, Boolean) -> Unit)? = null,
) {
    if (!expanded) return
    val density = LocalDensity.current
    val yOffsetPx = with(density) { yOffsetDp.roundToPx() }
    val originX = when (alignment) {
        Alignment.TopStart, Alignment.CenterStart, Alignment.BottomStart -> .15f
        Alignment.TopCenter, Alignment.Center, Alignment.BottomCenter -> .5f
        else -> .88f
    }

    Popup(
        alignment = alignment,
        offset = IntOffset(0, yOffsetPx),
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        val palette = currentKaiXuPalette
        val openProgress = remember { Animatable(0f) }
        LaunchedEffect(Unit) {
            openProgress.animateTo(1f, FloatingDropdownSpring)
        }
        val cardShape = RoundedCornerShape(13.dp)
        Surface(
            modifier = modifier
                .widthIn(min = minWidth, max = maxWidth)
                .graphicsLayer {
                    val p = openProgress.value
                    alpha = p.coerceIn(0f, 1f)
                    val scale = .92f + .08f * p
                    scaleX = scale
                    scaleY = scale
                    translationY = -(1f - p) * 5.dp.toPx()
                    transformOrigin = TransformOrigin(originX, 0f)
                }
                .shadow(
                    elevation = 14.dp,
                    shape = cardShape,
                    clip = false,
                    ambientColor = palette.ink.copy(alpha = .08f),
                    spotColor = palette.ink.copy(alpha = .16f),
                )
                .then(if (menuTag != null) Modifier.testTag(menuTag) else Modifier),
            shape = cardShape,
            color = Color.White,
            border = BorderStroke(1.dp, DesktopSurfaceTokens.NeutralBorder),
        ) {
            Column(
                modifier = Modifier
                    .drawBehind {
                        drawRect(
                            brush = Brush.verticalGradient(
                                0f to DesktopSurfaceTokens.SubCardBg.copy(alpha = .6f),
                                .28f to Color.White,
                                1f to Color.White,
                            ),
                        )
                    }
                    .padding(5.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items.forEach { item ->
                    val isSelected = item == selectedItem
                    DesktopFloatingDropdownRow(
                        label = itemLabel(item),
                        subLabel = itemSubLabel?.invoke(item),
                        isSelected = isSelected,
                        leading = itemLeading?.let { slot -> { slot(item, isSelected) } },
                        tag = itemTag?.invoke(item),
                        onClick = {
                            onDismissRequest()
                            onSelect(item)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopFloatingDropdownRow(
    label: String,
    subLabel: String?,
    isSelected: Boolean,
    leading: (@Composable RowScope.() -> Unit)?,
    tag: String?,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val rowBg by animateColorAsState(
        targetValue = when {
            hovered -> palette.primarySoft.copy(alpha = .85f)
            isSelected -> palette.primarySoft.copy(alpha = .56f)
            else -> Color.Transparent
        },
        animationSpec = DesktopSurfaceTokens.colorTween(120),
        label = "dropdown-row-bg",
    )
    val rowShape = RoundedCornerShape(9.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(rowBg)
            .desktopInteractive(
                interactionSource = interaction,
                enabled = true,
                role = Role.Button,
                pressScale = .97f,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 7.dp)
            .semantics { this.selected = isSelected }
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (leading != null) leading()
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = label,
                style = TextStyle(
                    fontSize = 12.5.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    fontFeatureSettings = "tnum",
                ),
                color = if (isSelected || hovered) palette.primary else palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subLabel.isNullOrBlank()) {
                Text(
                    text = subLabel,
                    style = TextStyle(fontSize = 11.sp),
                    color = palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isSelected) {
            DesktopCheckGlyph(
                color = palette.primary,
                modifier = Modifier.size(12.dp),
            )
        }
    }
}

/** 配套瓷感下拉触发器，支持常规独立选择器样式。 */
@Composable
fun DesktopDropdownTrigger(
    label: String,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    cornerRadius: Dp = 10.dp,
    padding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
    leading: (@Composable RowScope.() -> Unit)? = null,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = when {
            expanded -> palette.primarySoft.copy(alpha = .72f)
            hovered && enabled -> DesktopSurfaceTokens.SubCardBg
            else -> Color.White
        },
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "dropdown-trigger-bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            expanded -> palette.primaryBorder
            hovered && enabled -> DesktopSurfaceTokens.StrongNeutralBorder
            else -> DesktopSurfaceTokens.NeutralBorder
        },
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "dropdown-trigger-bd",
    )
    val shape = RoundedCornerShape(cornerRadius)
    Row(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .desktopInteractive(
                interactionSource = interaction,
                enabled = enabled,
                role = Role.DropdownList,
                pressScale = .97f,
                onClick = onClick,
            )
            .padding(padding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (leading != null) leading()
        Text(
            text = label,
            style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
            color = when {
                !enabled -> palette.subtle
                expanded -> palette.primary
                else -> palette.ink
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        DesktopChevronGlyph(
            expanded = expanded,
            color = when {
                !enabled -> palette.subtle
                expanded -> palette.primary
                else -> palette.muted
            },
            modifier = Modifier.size(10.dp),
        )
    }
}

/** 桌面端统一瓷感胶囊开关：保留 Role.Switch 无障碍与测试语义，替代原生 Material3 Switch。 */
@Composable
fun DesktopCapsuleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 18.dp else 0.dp,
        animationSpec = spring(dampingRatio = .76f, stiffness = 560f),
        label = "capsule-switch-thumb",
    )
    val trackColor by animateColorAsState(
        targetValue = when {
            checked && !enabled -> palette.primary.copy(alpha = .45f)
            checked && hovered -> palette.primaryDeep
            checked -> palette.primary
            hovered && enabled -> DesktopSurfaceTokens.StrongNeutralBorder
            else -> palette.subtle.copy(alpha = .42f)
        },
        animationSpec = DesktopSurfaceTokens.colorTween(160),
        label = "capsule-switch-track",
    )
    Box(
        modifier = modifier
            .size(width = 42.dp, height = 24.dp)
            .clip(CircleShape)
            .background(trackColor)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .hoverable(interaction, enabled = enabled)
            .toggleable(
                value = checked,
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(3.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(18.dp)
                .shadow(2.dp, CircleShape, ambientColor = palette.ink.copy(alpha = .18f))
                .background(Color.White, CircleShape),
        )
    }
}

/** 桌面端统一瓷感圆角复选框：保留 Role.Checkbox 与 toggleable 语义，替代原生 Material3 Checkbox。 */
@Composable
fun DesktopCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 18.dp,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = when {
            checked && !enabled -> palette.primary.copy(alpha = .45f)
            checked && hovered -> palette.primaryDeep
            checked -> palette.primary
            hovered && enabled -> palette.primarySoft.copy(alpha = .6f)
            else -> Color.White
        },
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "desktop-checkbox-bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            checked -> Color.Transparent
            hovered && enabled -> palette.primary
            !enabled -> DesktopSurfaceTokens.SubCardBorder
            else -> DesktopSurfaceTokens.StrongNeutralBorder
        },
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "desktop-checkbox-bd",
    )
    val shape = RoundedCornerShape(6.dp)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(bg)
            .then(if (border != Color.Transparent) Modifier.border(1.3.dp, border, shape) else Modifier)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .hoverable(interaction, enabled = enabled)
            .toggleable(
                value = checked,
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            DesktopCheckGlyph(
                color = Color.White,
                modifier = Modifier.size(size * .64f),
                strokeWidth = 2.dp,
            )
        }
    }
}
