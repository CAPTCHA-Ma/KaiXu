package com.kaixu.desktop.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kaixu.desktop.presentation.theme.DesktopChromeColors
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.window.LocalWindowsTitleBar

/** 桌面端通用的中性雾面、边框与动效参数，供首页、日历工作台与事项详情卡片共用。 */
object DesktopSurfaceTokens {
    val SubCardBg = Color(0xFFF8F9FC)
    val SubCardHoverBg = Color(0xFFF3F6FB)
    val SubCardBorder = Color(0xFFE9ECF3)
    val HairlineDivider = Color(0xFFEAEFF5)
    val PillTrackBg = Color(0xFFF1F3F8)
    val NeutralBorder = Color(0xFFE5E8F0)
    val StrongNeutralBorder = Color(0xFFD5DAE5)
    val PanelGap = 10.dp
    val SubCardRadius = 12.dp
    val EmphasizedDecelerate = CubicBezierEasing(.05f, .7f, .1f, 1f)
    fun <T> colorTween(durationMillis: Int = 160) = tween<T>(durationMillis, easing = EmphasizedDecelerate)
}

/** 桌面端统一的按压微缩放 + 手型光标交互修饰符，确保所有可点击控件均有明确触感反馈。 */
fun Modifier.desktopInteractive(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    role: Role = Role.Button,
    pressScale: Float = .97f,
    onClick: () -> Unit,
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) pressScale else 1f,
        animationSpec = spring(dampingRatio = .68f, stiffness = 780f),
        label = "desktop-press-scale",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
        .hoverable(interactionSource, enabled = enabled)
        .clickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            role = role,
            onClick = onClick,
        )
}

/**
 * 桌面端统一的浮动纯白圆角面板：
 * 供首页分栏、日历工作台画布与事项详情三块面板共用，支持编辑态柔和高亮描边。
 */
@Composable
fun DesktopPanelSurface(
    modifier: Modifier = Modifier,
    elevation: Dp = DesktopChromeColors.ContentElevation,
    borderColor: Color = DesktopChromeColors.ContentBorder,
    fillMaxSize: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val animatedBorder by animateColorAsState(
        targetValue = borderColor,
        animationSpec = DesktopSurfaceTokens.colorTween(180),
        label = "panel-border",
    )
    val shape = RoundedCornerShape(DesktopChromeColors.ContentCornerRadius)
    Surface(
        modifier = modifier.shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = DesktopChromeColors.ContentAmbientShadow,
            spotColor = DesktopChromeColors.ContentSpotShadow,
        ),
        shape = shape,
        color = DesktopChromeColors.ContentBackground,
        border = BorderStroke(1.dp, animatedBorder),
    ) {
        Box(if (fillMaxSize) Modifier.fillMaxSize() else Modifier, content = content)
    }
}

/** 面板内部的浅雾色子卡片容器（如关联任务卡、汇总条、时间进展卡、专注面板等）。 */
@Composable
fun DesktopSubSurface(
    modifier: Modifier = Modifier,
    backgroundColor: Color = DesktopSurfaceTokens.SubCardBg,
    borderColor: Color = DesktopSurfaceTokens.SubCardBorder,
    cornerRadius: Dp = DesktopSurfaceTokens.SubCardRadius,
    content: @Composable BoxScope.() -> Unit,
) {
    val animatedBg by animateColorAsState(
        targetValue = backgroundColor,
        animationSpec = DesktopSurfaceTokens.colorTween(160),
        label = "subsurface-bg",
    )
    val animatedBorder by animateColorAsState(
        targetValue = borderColor,
        animationSpec = DesktopSurfaceTokens.colorTween(160),
        label = "subsurface-border",
    )
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier
            .clip(shape)
            .background(animatedBg)
            .border(1.dp, animatedBorder, shape),
        content = content,
    )
}

/** 克制的 1dp 水平细分割线。 */
@Composable
fun DesktopHairlineDivider(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(DesktopSurfaceTokens.HairlineDivider),
    )
}

/** 三类核心事项的几何图腾：菱形=任务、圆点=固定事件、胶囊=个人工作时段。 */
enum class DesktopRecordGlyphKind { TASK_DIAMOND, EVENT_DOT, SESSION_PILL }

@Composable
fun DesktopRecordGlyph(
    kind: DesktopRecordGlyphKind,
    color: Color,
    filled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val strokeWidth = 1.5.dp.toPx()
        val inset = if (filled) 0f else strokeWidth / 2f
        val style = if (filled) Fill else Stroke(width = strokeWidth, join = StrokeJoin.Round)
        when (kind) {
            DesktopRecordGlyphKind.EVENT_DOT -> {
                val r = (size.minDimension / 2f - inset).coerceAtLeast(1f)
                drawCircle(color, r, center, style = style)
            }
            DesktopRecordGlyphKind.SESSION_PILL -> {
                val halfW = (size.width / 2f - inset).coerceAtLeast(1f)
                val halfH = (size.height * .32f - inset).coerceAtLeast(1f)
                drawRoundRect(
                    color = color,
                    topLeft = Offset(center.x - halfW, center.y - halfH),
                    size = Size(halfW * 2f, halfH * 2f),
                    cornerRadius = CornerRadius(halfH, halfH),
                    style = style,
                )
            }
            DesktopRecordGlyphKind.TASK_DIAMOND -> {
                val r = (size.minDimension / 2f - inset).coerceAtLeast(1f)
                val diamond = Path().apply {
                    moveTo(center.x, center.y - r)
                    lineTo(center.x + r, center.y)
                    lineTo(center.x, center.y + r)
                    lineTo(center.x - r, center.y)
                    close()
                }
                drawPath(diamond, color, style = style)
            }
        }
    }
}

enum class DesktopPillTone { PRIMARY, SOFT, SECONDARY, GHOST, DANGER, ACCENT_FILLED }

/** 桌面端克制胶囊按钮：内置悬停色变、按压回弹与手型指针，与全局动态主题色板联动。 */
@Composable
fun DesktopPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: DesktopPillTone = DesktopPillTone.SECONDARY,
    accentOverride: Color? = null,
    enabled: Boolean = true,
    padding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 7.dp),
    leading: (@Composable RowScope.() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val primary = accentOverride ?: palette.primary
    val primaryHover = if (accentOverride != null) lerp(accentOverride, Color.Black, .14f) else palette.primaryDeep

    val targetBg: Color
    val targetBorder: Color
    val targetFg: Color
    when (tone) {
        DesktopPillTone.PRIMARY, DesktopPillTone.ACCENT_FILLED -> {
            targetBg = when {
                !enabled -> primary.copy(alpha = .45f)
                hovered -> primaryHover
                else -> primary
            }
            targetBorder = Color.Transparent
            targetFg = Color.White
        }
        DesktopPillTone.SOFT -> {
            targetBg = if (hovered && enabled) lerp(palette.primarySoft, primary, .12f) else palette.primarySoft
            targetBorder = if (hovered && enabled) primary.copy(alpha = .42f) else palette.primaryBorder
            targetFg = if (enabled) primary else primary.copy(alpha = .45f)
        }
        DesktopPillTone.SECONDARY -> {
            targetBg = if (hovered && enabled) DesktopSurfaceTokens.SubCardBg else Color.White
            targetBorder = if (hovered && enabled) DesktopSurfaceTokens.StrongNeutralBorder else DesktopSurfaceTokens.NeutralBorder
            targetFg = if (enabled) palette.ink else palette.subtle
        }
        DesktopPillTone.GHOST -> {
            // 与同色零透明插值，避免从 Color.Transparent(黑) 插值产生深灰闪烁。
            targetBg = if (hovered && enabled) DesktopSurfaceTokens.PillTrackBg.copy(alpha = .85f)
            else DesktopSurfaceTokens.PillTrackBg.copy(alpha = 0f)
            targetBorder = Color.Transparent
            targetFg = when {
                !enabled -> palette.subtle
                hovered -> palette.ink
                else -> palette.muted
            }
        }
        DesktopPillTone.DANGER -> {
            targetBg = when {
                !enabled -> palette.liveAccent.copy(alpha = .45f)
                hovered -> lerp(palette.liveAccent, Color.Black, .12f)
                else -> palette.liveAccent
            }
            targetBorder = Color.Transparent
            targetFg = Color.White
        }
    }

    val bg by animateColorAsState(targetBg, DesktopSurfaceTokens.colorTween(150), label = "pill-bg")
    val border by animateColorAsState(targetBorder, DesktopSurfaceTokens.colorTween(150), label = "pill-bd")
    val fg by animateColorAsState(targetFg, DesktopSurfaceTokens.colorTween(150), label = "pill-fg")

    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, shape) else Modifier)
            .desktopInteractive(
                interactionSource = interaction,
                enabled = enabled,
                role = Role.Button,
                pressScale = .96f,
                onClick = onClick,
            )
            .padding(padding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
    ) {
        if (leading != null) leading()
        Text(
            text = text,
            style = TextStyle(
                fontSize = 12.sp,
                fontWeight = if (tone == DesktopPillTone.GHOST) FontWeight.Medium else FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = fg,
            maxLines = 1,
        )
        if (trailing != null) trailing()
    }
}

/**
 * 与日程页右侧抽屉一致的轻量化雾面输入框：
 * 替代原生 Material3 粗边框 OutlinedTextField，提供统一圆角、浅灰雾面底、聚焦蓝边与错误高亮。
 */
@Composable
fun DesktopSoftInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = true,
    minHeight: Dp = 36.dp,
    isError: Boolean = false,
    inputTag: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val palette = currentKaiXuPalette
    var focused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = when {
            isError -> palette.liveAccent
            focused && enabled && !readOnly -> palette.primary
            else -> DesktopSurfaceTokens.SubCardBorder
        },
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "soft-input-border",
    )
    val bgColor by animateColorAsState(
        targetValue = if (focused && enabled && !readOnly) Color.White else DesktopSurfaceTokens.SubCardBg,
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "soft-input-bg",
    )
    val shape = RoundedCornerShape(10.dp)
    val textStyle = TextStyle(
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = if (enabled) palette.ink else palette.muted,
        lineHeight = 19.sp,
        fontFeatureSettings = "tnum",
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
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .clip(shape)
                .background(bgColor)
                .border(if (focused || isError) 1.2.dp else 1.dp, borderColor, shape)
                .padding(horizontal = 12.dp, vertical = if (singleLine) 8.dp else 9.dp),
            contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(
                    text = placeholder,
                    style = textStyle,
                    color = palette.subtle,
                    maxLines = if (singleLine) 1 else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                readOnly = readOnly,
                singleLine = singleLine,
                textStyle = textStyle,
                cursorBrush = SolidColor(palette.primary),
                visualTransformation = visualTransformation,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .then(if (inputTag != null) Modifier.testTag(inputTag) else Modifier),
            )
        }
    }
}

/** 与日程页筛选和编辑器一致的选中态胶囊选项，供所有页面复选/单选条件复用。 */
@Composable
fun DesktopChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color? = null,
    padding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
) {
    val palette = currentKaiXuPalette
    val activeAccent = accent ?: palette.primary
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = when {
            selected -> activeAccent
            hovered && enabled -> palette.primarySoft
            else -> DesktopSurfaceTokens.SubCardBg
        },
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "choice-pill-bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            selected -> activeAccent
            hovered && enabled -> palette.primaryBorder
            else -> DesktopSurfaceTokens.SubCardBorder
        },
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "choice-pill-bd",
    )
    val fg by animateColorAsState(
        targetValue = when {
            selected -> Color.White
            !enabled -> palette.subtle
            hovered -> activeAccent
            else -> palette.ink
        },
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "choice-pill-fg",
    )
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .semantics { this.selected = selected }
            .desktopInteractive(interaction, enabled = enabled, role = Role.RadioButton, pressScale = .96f, onClick = onClick)
            .padding(padding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = TextStyle(
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 轻量语义胶囊徽标，统一状态、类型、未读与只读提示视觉。 */
@Composable
fun DesktopStatusBadge(
    text: String,
    backgroundColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    borderColor: Color = Color.Transparent,
) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(backgroundColor)
            .then(if (borderColor != Color.Transparent) Modifier.border(.8.dp, borderColor, shape) else Modifier)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 统一的轻量确认/登录弹窗容器：
 * 沿用日程页纯白圆角浮动面板、柔和阴影与胶囊按钮，替代原生 Material3 AlertDialog。
 */
@Composable
fun DesktopModalDialog(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    maxWidth: Dp = 440.dp,
    headerAction: (@Composable RowScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = currentKaiXuPalette
    val titleBar = LocalWindowsTitleBar.current
    DisposableEffect(titleBar) {
        val release = titleBar?.acquireDim()
        onDispose { release?.invoke() }
    }
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        DesktopPanelSurface(
            modifier = modifier.widthIn(min = 320.dp, max = maxWidth).fillMaxWidth(.92f),
            elevation = 16.dp,
            fillMaxSize = false,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = title,
                            style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Bold),
                            color = palette.ink,
                            modifier = Modifier.weight(1f),
                        )
                        if (headerAction != null) headerAction()
                    }
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = TextStyle(fontSize = 12.5.sp, lineHeight = 18.sp),
                            color = palette.muted,
                        )
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content,
                )
                DesktopHairlineDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        }
    }
}
