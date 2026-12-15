package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.model.workspaces.WorkspaceKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 工作区模块专属弹簧物理动效、指针追光修饰符与定制控件套件：
 * 全部采用有界收敛弹簧与缓动曲线，兼顾高帧率微交互手感与 Compose UI 测试确定性。
 */
internal object WorkspaceMotion {
    val HoverSpring: AnimationSpec<Float> = spring(dampingRatio = .88f, stiffness = 440f)
    val PressSpring: AnimationSpec<Float> = spring(dampingRatio = .62f, stiffness = 840f)
    val PopoverSpring: AnimationSpec<Float> = spring(dampingRatio = .80f, stiffness = 560f)
    val DrawerCollapseSpring: AnimationSpec<Float> = spring(dampingRatio = .84f, stiffness = 300f)
    val EntranceEasing = CubicBezierEasing(.08f, .82f, .16f, 1f)
}

@Stable
internal class WorkspacePointerFx(val interaction: MutableInteractionSource) {
    internal val hoverAnim = Animatable(0f)
    internal val pressAnim = Animatable(0f)

    var pointer by mutableStateOf(Offset.Unspecified)
        internal set
    var isHovered by mutableStateOf(false)
        internal set
    var isPressed by mutableStateOf(false)
        internal set

    val hover: Float get() = hoverAnim.value
    val press: Float get() = pressAnim.value
}

@Composable
internal fun rememberWorkspacePointerFx(
    interaction: MutableInteractionSource = remember { MutableInteractionSource() },
): WorkspacePointerFx {
    val fx = remember(interaction) { WorkspacePointerFx(interaction) }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    fx.isHovered = hovered
    fx.isPressed = pressed
    LaunchedEffect(hovered) {
        fx.hoverAnim.animateTo(if (hovered) 1f else 0f, WorkspaceMotion.HoverSpring)
    }
    LaunchedEffect(pressed) {
        if (pressed) {
            fx.pressAnim.animateTo(1f, WorkspaceMotion.PressSpring)
        } else {
            launch {
                if (fx.pressAnim.value < .5f) fx.pressAnim.animateTo(.5f, tween(50))
                fx.pressAnim.animateTo(0f, WorkspaceMotion.PressSpring)
            }
        }
    }
    return fx
}

internal fun Modifier.workspaceTrackPointer(fx: WorkspacePointerFx): Modifier = pointerInput(fx) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Enter || event.type == PointerEventType.Move) {
                event.changes.firstOrNull()?.let { fx.pointer = it.position }
            }
        }
    }
}

internal fun Modifier.workspaceHoverLift(
    fx: WorkspacePointerFx,
    shape: Shape,
    shadowTint: Color,
    lift: Dp = 1.8.dp,
    restElevation: Dp = 0.dp,
    hoverElevation: Dp = 9.dp,
    pressScale: Float = .984f,
    restShadowAlpha: Float = .04f,
    hoverShadowAlpha: Float = .18f,
): Modifier = graphicsLayer {
    val h = fx.hover
    val p = fx.press
    val settle = 1f - p * .65f
    translationY = -lift.toPx() * h * settle
    val s = 1f - (1f - pressScale) * p
    scaleX = s
    scaleY = s
    shadowElevation = restElevation.toPx() + (hoverElevation - restElevation).toPx() * h * settle
    this.shape = shape
    clip = false
    val a = restShadowAlpha + (hoverShadowAlpha - restShadowAlpha) * h
    ambientShadowColor = shadowTint.copy(alpha = a * .55f)
    spotShadowColor = shadowTint.copy(alpha = a)
}

internal fun Modifier.workspaceSpotlight(
    fx: WorkspacePointerFx,
    glow: Color,
    cornerRadius: Dp,
    radius: Dp = 175.dp,
    glowAlpha: Float = .075f,
    rimAlpha: Float = .32f,
): Modifier = drawBehind {
    val h = fx.hover
    val p = fx.pointer
    if (h <= .005f || !p.isSpecified) return@drawBehind
    val r = radius.toPx()
    drawCircle(
        brush = Brush.radialGradient(
            0f to glow.copy(alpha = glowAlpha * h),
            .55f to glow.copy(alpha = glowAlpha * .30f * h),
            1f to glow.copy(alpha = 0f),
            center = p,
            radius = r,
        ),
        radius = r,
        center = p,
    )
    val stroke = 1.dp.toPx()
    val inset = stroke / 2f
    drawRoundRect(
        brush = Brush.radialGradient(
            0f to glow.copy(alpha = rimAlpha * h),
            1f to glow.copy(alpha = 0f),
            center = p,
            radius = r * .92f,
        ),
        topLeft = Offset(inset, inset),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius((cornerRadius.toPx() - inset).coerceAtLeast(0f)),
        style = Stroke(stroke),
    )
}

internal fun Modifier.workspacePorcelainCard(
    fx: WorkspacePointerFx?,
    restBorder: Color,
    hoverBorder: Color,
    cornerRadius: Dp,
    restTopTint: Color = Color.White,
    restBottomTint: Color = Color(0xFFF9FAFD),
): Modifier = drawWithContent {
    val h = fx?.hover ?: 0f
    val bottom = lerp(restBottomTint, Color.White, h)
    val corner = cornerRadius.toPx()
    drawRoundRect(
        brush = Brush.verticalGradient(0f to restTopTint, 1f to bottom),
        cornerRadius = CornerRadius(corner),
    )
    val hairline = 1.dp.toPx()
    drawRoundRect(
        color = lerp(restBorder, hoverBorder, h),
        topLeft = Offset(hairline / 2f, hairline / 2f),
        size = Size(size.width - hairline, size.height - hairline),
        cornerRadius = CornerRadius((corner - hairline / 2f).coerceAtLeast(0f)),
        style = Stroke(hairline),
    )
    drawContent()
}

@Composable
internal fun Modifier.workspaceStaggeredEntrance(
    key: Any?,
    delayMillis: Int = 0,
    slideDp: Dp = 7.dp,
): Modifier {
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(key) {
        if (delayMillis > 0) delay(delayMillis.toLong())
        progress.animateTo(1f, tween(durationMillis = 190, easing = WorkspaceMotion.EntranceEasing))
    }
    return this.graphicsLayer {
        val p = progress.value
        alpha = p
        translationY = (1f - p) * slideDp.toPx()
    }
}

@Composable
internal fun WorkspaceVerticalScrollbar(
    scrollState: androidx.compose.foundation.ScrollState,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(scrollState),
        modifier = modifier.fillMaxHeight().padding(vertical = 8.dp, horizontal = 3.dp),
        style = ScrollbarStyle(
            minimalHeight = 32.dp,
            thickness = 4.dp,
            shape = RoundedCornerShape(999.dp),
            hoverDurationMillis = 250,
            unhoverColor = palette.subtle.copy(alpha = .24f),
            hoverColor = palette.muted.copy(alpha = .48f),
        ),
    )
}

@Composable
internal fun WorkspaceVerticalScrollbar(
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(gridState),
        modifier = modifier.fillMaxHeight().padding(vertical = 6.dp, horizontal = 2.dp),
        style = ScrollbarStyle(
            minimalHeight = 32.dp,
            thickness = 4.dp,
            shape = RoundedCornerShape(999.dp),
            hoverDurationMillis = 250,
            unhoverColor = palette.subtle.copy(alpha = .22f),
            hoverColor = palette.muted.copy(alpha = .46f),
        ),
    )
}

@Composable
internal fun WorkspaceSlimLoadingBar(visible: Boolean, modifier: Modifier = Modifier) {
    val palette = currentKaiXuPalette
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(140)),
        modifier = modifier,
    ) {
        LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth().height(2.dp),
            color = palette.primary,
            trackColor = DesktopSurfaceTokens.PillTrackBg,
        )
    }
}

// ==================== 线性矢量图标集 ====================

internal enum class WorkspaceIconKind {
    SEARCH,
    CLOSE,
    PLUS,
    REFRESH,
    EDIT,
    ARCHIVE,
    RESTORE,
    GRID,
    LIST,
    SORT,
    COURSE,
    PROJECT,
    USERS,
    KEY_INVITE,
    ARROW_UP_RIGHT,
    CHEVRON_DOWN,
    LINK,
    DOC_TEXT,
    PAPERCLIP,
    CHECK,
    SHARE,
    LOGOUT,
    TRASH,
}

@Composable
internal fun WorkspaceVectorIcon(
    kind: WorkspaceIconKind,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val s = size.minDimension
        val u = s / 16f
        val stroke = (s * .108f).coerceAtLeast(1.3.dp.toPx())
        val lineStyle = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (kind) {
            WorkspaceIconKind.SEARCH -> {
                drawCircle(color, radius = 4.5f * u, center = Offset(7.1f * u, 7.1f * u), style = lineStyle)
                drawLine(color, Offset(10.5f * u, 10.5f * u), Offset(13.8f * u, 13.8f * u), stroke, StrokeCap.Round)
            }
            WorkspaceIconKind.CLOSE -> {
                drawLine(color, Offset(4.2f * u, 4.2f * u), Offset(11.8f * u, 11.8f * u), stroke, StrokeCap.Round)
                drawLine(color, Offset(11.8f * u, 4.2f * u), Offset(4.2f * u, 11.8f * u), stroke, StrokeCap.Round)
            }
            WorkspaceIconKind.PLUS -> {
                drawLine(color, Offset(8f * u, 3.2f * u), Offset(8f * u, 12.8f * u), stroke, StrokeCap.Round)
                drawLine(color, Offset(3.2f * u, 8f * u), Offset(12.8f * u, 8f * u), stroke, StrokeCap.Round)
            }
            WorkspaceIconKind.REFRESH -> {
                drawArc(
                    color = color,
                    startAngle = -35f,
                    sweepAngle = 290f,
                    useCenter = false,
                    topLeft = Offset(2.8f * u, 2.8f * u),
                    size = Size(10.4f * u, 10.4f * u),
                    style = lineStyle,
                )
                val head = Path().apply {
                    moveTo(10.2f * u, 2.2f * u)
                    lineTo(13.2f * u, 4.5f * u)
                    lineTo(10.2f * u, 6.2f * u)
                }
                drawPath(head, color, style = lineStyle)
            }
            WorkspaceIconKind.EDIT -> {
                val pen = Path().apply {
                    moveTo(10.8f * u, 2.6f * u)
                    lineTo(13.4f * u, 5.2f * u)
                    lineTo(5.8f * u, 12.8f * u)
                    lineTo(2.6f * u, 13.4f * u)
                    lineTo(3.2f * u, 10.2f * u)
                    close()
                }
                drawPath(pen, color, style = lineStyle)
            }
            WorkspaceIconKind.ARCHIVE -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(2.0f * u, 2.8f * u),
                    size = Size(12.0f * u, 3.0f * u),
                    cornerRadius = CornerRadius(1.0f * u),
                    style = lineStyle,
                )
                drawRoundRect(
                    color = color,
                    topLeft = Offset(3.2f * u, 5.8f * u),
                    size = Size(9.6f * u, 7.6f * u),
                    cornerRadius = CornerRadius(1.4f * u),
                    style = lineStyle,
                )
                drawLine(color, Offset(6.2f * u, 8.8f * u), Offset(9.8f * u, 8.8f * u), stroke, StrokeCap.Round)
            }
            WorkspaceIconKind.RESTORE -> {
                drawArc(
                    color = color,
                    startAngle = -145f,
                    sweepAngle = 285f,
                    useCenter = false,
                    topLeft = Offset(3.0f * u, 3.0f * u),
                    size = Size(10.0f * u, 10.0f * u),
                    style = lineStyle,
                )
                val arrow = Path().apply {
                    moveTo(2.6f * u, 3.0f * u)
                    lineTo(2.8f * u, 6.6f * u)
                    lineTo(6.4f * u, 6.2f * u)
                }
                drawPath(arrow, color, style = lineStyle)
            }
            WorkspaceIconKind.GRID -> {
                val r = CornerRadius(1.2f * u)
                drawRoundRect(color, Offset(2.4f * u, 2.4f * u), Size(4.6f * u, 4.6f * u), r, lineStyle)
                drawRoundRect(color, Offset(9.0f * u, 2.4f * u), Size(4.6f * u, 4.6f * u), r, lineStyle)
                drawRoundRect(color, Offset(2.4f * u, 9.0f * u), Size(4.6f * u, 4.6f * u), r, lineStyle)
                drawRoundRect(color, Offset(9.0f * u, 9.0f * u), Size(4.6f * u, 4.6f * u), r, lineStyle)
            }
            WorkspaceIconKind.LIST -> {
                drawLine(color, Offset(5.2f * u, 4.2f * u), Offset(13.4f * u, 4.2f * u), stroke, StrokeCap.Round)
                drawLine(color, Offset(5.2f * u, 8.0f * u), Offset(13.4f * u, 8.0f * u), stroke, StrokeCap.Round)
                drawLine(color, Offset(5.2f * u, 11.8f * u), Offset(13.4f * u, 11.8f * u), stroke, StrokeCap.Round)
                drawCircle(color, 1.0f * u, Offset(2.8f * u, 4.2f * u))
                drawCircle(color, 1.0f * u, Offset(2.8f * u, 8.0f * u))
                drawCircle(color, 1.0f * u, Offset(2.8f * u, 11.8f * u))
            }
            WorkspaceIconKind.SORT -> {
                drawLine(color, Offset(5.0f * u, 3.0f * u), Offset(5.0f * u, 13.0f * u), stroke, StrokeCap.Round)
                val up = Path().apply {
                    moveTo(2.8f * u, 5.4f * u)
                    lineTo(5.0f * u, 3.0f * u)
                    lineTo(7.2f * u, 5.4f * u)
                }
                drawPath(up, color, style = lineStyle)
                drawLine(color, Offset(11.0f * u, 3.0f * u), Offset(11.0f * u, 13.0f * u), stroke, StrokeCap.Round)
                val down = Path().apply {
                    moveTo(8.8f * u, 10.6f * u)
                    lineTo(11.0f * u, 13.0f * u)
                    lineTo(13.2f * u, 10.6f * u)
                }
                drawPath(down, color, style = lineStyle)
            }
            WorkspaceIconKind.COURSE -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(3.0f * u, 2.4f * u),
                    size = Size(10.0f * u, 11.2f * u),
                    cornerRadius = CornerRadius(1.8f * u),
                    style = lineStyle,
                )
                drawLine(color, Offset(5.6f * u, 2.6f * u), Offset(5.6f * u, 13.4f * u), stroke * .88f, StrokeCap.Round)
                drawLine(color, Offset(7.8f * u, 6.0f * u), Offset(10.6f * u, 6.0f * u), stroke * .88f, StrokeCap.Round)
            }
            WorkspaceIconKind.PROJECT -> {
                val folder = Path().apply {
                    moveTo(2.2f * u, 4.4f * u)
                    lineTo(6.4f * u, 4.4f * u)
                    lineTo(7.8f * u, 6.0f * u)
                    lineTo(13.8f * u, 6.0f * u)
                    lineTo(13.8f * u, 12.8f * u)
                    lineTo(2.2f * u, 12.8f * u)
                    close()
                }
                drawPath(folder, color, style = lineStyle)
            }
            WorkspaceIconKind.USERS -> {
                drawCircle(color, radius = 2.3f * u, center = Offset(6.2f * u, 5.4f * u), style = lineStyle)
                drawArc(
                    color = color,
                    startAngle = 195f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(2.0f * u, 8.8f * u),
                    size = Size(8.4f * u, 5.6f * u),
                    style = lineStyle,
                )
                drawCircle(color, radius = 1.9f * u, center = Offset(11.2f * u, 5.8f * u), style = lineStyle)
                drawArc(
                    color = color,
                    startAngle = 250f,
                    sweepAngle = 95f,
                    useCenter = false,
                    topLeft = Offset(8.2f * u, 9.2f * u),
                    size = Size(6.2f * u, 5.2f * u),
                    style = lineStyle,
                )
            }
            WorkspaceIconKind.KEY_INVITE -> {
                drawCircle(color, radius = 3.0f * u, center = Offset(5.6f * u, 8.0f * u), style = lineStyle)
                drawLine(color, Offset(8.6f * u, 8.0f * u), Offset(13.8f * u, 8.0f * u), stroke, StrokeCap.Round)
                drawLine(color, Offset(11.6f * u, 8.0f * u), Offset(11.6f * u, 10.4f * u), stroke, StrokeCap.Round)
                drawLine(color, Offset(13.6f * u, 8.0f * u), Offset(13.6f * u, 10.0f * u), stroke, StrokeCap.Round)
            }
            WorkspaceIconKind.ARROW_UP_RIGHT -> {
                drawLine(color, Offset(4.4f * u, 11.6f * u), Offset(11.6f * u, 4.4f * u), stroke, StrokeCap.Round)
                val head = Path().apply {
                    moveTo(6.4f * u, 4.4f * u)
                    lineTo(11.6f * u, 4.4f * u)
                    lineTo(11.6f * u, 9.6f * u)
                }
                drawPath(head, color, style = lineStyle)
            }
            WorkspaceIconKind.CHEVRON_DOWN -> {
                val chevron = Path().apply {
                    moveTo(4.0f * u, 6.2f * u)
                    lineTo(8.0f * u, 10.2f * u)
                    lineTo(12.0f * u, 6.2f * u)
                }
                drawPath(chevron, color, style = lineStyle)
            }
            WorkspaceIconKind.LINK -> {
                drawArc(color, 135f, 180f, false, Offset(2.2f * u, 5.0f * u), Size(6.0f * u, 6.0f * u), style = lineStyle)
                drawArc(color, -45f, 180f, false, Offset(7.8f * u, 5.0f * u), Size(6.0f * u, 6.0f * u), style = lineStyle)
                drawLine(color, Offset(5.8f * u, 8f * u), Offset(10.2f * u, 8f * u), stroke, StrokeCap.Round)
            }
            WorkspaceIconKind.DOC_TEXT -> {
                val doc = Path().apply {
                    moveTo(3.6f * u, 2.2f * u)
                    lineTo(9.8f * u, 2.2f * u)
                    lineTo(12.6f * u, 5.0f * u)
                    lineTo(12.6f * u, 13.8f * u)
                    lineTo(3.6f * u, 13.8f * u)
                    close()
                }
                drawPath(doc, color, style = lineStyle)
                drawLine(color, Offset(6.0f * u, 8.2f * u), Offset(10.2f * u, 8.2f * u), stroke * .88f, StrokeCap.Round)
                drawLine(color, Offset(6.0f * u, 10.8f * u), Offset(9.0f * u, 10.8f * u), stroke * .88f, StrokeCap.Round)
            }
            WorkspaceIconKind.PAPERCLIP -> {
                val clip = Path().apply {
                    moveTo(11.4f * u, 7.6f * u)
                    lineTo(7.2f * u, 11.8f * u)
                    cubicTo(5.6f * u, 13.4f * u, 3.2f * u, 11.0f * u, 4.8f * u, 9.4f * u)
                    lineTo(9.6f * u, 4.6f * u)
                    cubicTo(10.6f * u, 3.6f * u, 12.2f * u, 5.2f * u, 11.2f * u, 6.2f * u)
                    lineTo(6.8f * u, 10.6f * u)
                }
                drawPath(clip, color, style = lineStyle)
            }
            WorkspaceIconKind.CHECK -> {
                val check = Path().apply {
                    moveTo(3.0f * u, 8.4f * u)
                    lineTo(6.5f * u, 11.8f * u)
                    lineTo(13.2f * u, 4.5f * u)
                }
                drawPath(check, color, style = Stroke(width = stroke * 1.15f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            WorkspaceIconKind.SHARE -> {
                drawCircle(color, 1.8f * u, Offset(4.0f * u, 8.0f * u), style = lineStyle)
                drawCircle(color, 1.8f * u, Offset(11.6f * u, 4.0f * u), style = lineStyle)
                drawCircle(color, 1.8f * u, Offset(11.6f * u, 12.0f * u), style = lineStyle)
                drawLine(color, Offset(5.7f * u, 7.1f * u), Offset(9.9f * u, 4.9f * u), stroke, StrokeCap.Round)
                drawLine(color, Offset(5.7f * u, 8.9f * u), Offset(9.9f * u, 11.1f * u), stroke, StrokeCap.Round)
            }
            WorkspaceIconKind.LOGOUT -> {
                val door = Path().apply {
                    moveTo(6.6f * u, 2.8f * u)
                    lineTo(3.2f * u, 2.8f * u)
                    lineTo(3.2f * u, 13.2f * u)
                    lineTo(6.6f * u, 13.2f * u)
                }
                drawPath(door, color, style = lineStyle)
                drawLine(color, Offset(6.8f * u, 8.0f * u), Offset(13.4f * u, 8.0f * u), stroke, StrokeCap.Round)
                val arrow = Path().apply {
                    moveTo(10.8f * u, 5.4f * u)
                    lineTo(13.4f * u, 8.0f * u)
                    lineTo(10.8f * u, 10.6f * u)
                }
                drawPath(arrow, color, style = lineStyle)
            }
            WorkspaceIconKind.TRASH -> {
                drawLine(color, Offset(2.8f * u, 4.4f * u), Offset(13.2f * u, 4.4f * u), stroke, StrokeCap.Round)
                val body = Path().apply {
                    moveTo(4.2f * u, 4.4f * u)
                    lineTo(4.8f * u, 13.2f * u)
                    lineTo(11.2f * u, 13.2f * u)
                    lineTo(11.8f * u, 4.4f * u)
                }
                drawPath(body, color, style = lineStyle)
            }
        }
    }
}

// ==================== 分段胶囊、筛选胶囊、搜索框与悬浮菜单 ====================

internal data class WorkspaceSegmentOption<T>(
    val value: T,
    val label: String,
    val count: Int? = null,
    val icon: WorkspaceIconKind? = null,
    val tag: String? = null,
    val contentDescription: String? = null,
)

/**
 * 与日历工作台同源的实体滑块分段胶囊：
 * 灰色雾面圆轨内嵌纯白浮起选中块，支持文字、等宽计数徽标或纯图标切换。
 */
@Composable
internal fun <T> WorkspaceSegmentedTrack(
    options: List<WorkspaceSegmentOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val palette = currentKaiXuPalette
    val trackShape = RoundedCornerShape(999.dp)
    Row(
        modifier = modifier
            .clip(trackShape)
            .background(DesktopSurfaceTokens.PillTrackBg)
            .border(1.dp, DesktopSurfaceTokens.SubCardBorder, trackShape)
            .padding(2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { option ->
            val isSelected = option.value == selected
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            val bg by animateColorAsState(
                when {
                    isSelected -> Color.White
                    hovered && enabled -> Color.White.copy(alpha = .55f)
                    else -> Color.Transparent
                },
                DesktopSurfaceTokens.colorTween(150),
                label = "seg-bg-${option.label}",
            )
            val fg by animateColorAsState(
                when {
                    !enabled -> palette.subtle
                    isSelected -> palette.ink
                    hovered -> palette.ink.copy(alpha = .85f)
                    else -> palette.muted
                },
                DesktopSurfaceTokens.colorTween(150),
                label = "seg-fg-${option.label}",
            )
            val pillShape = RoundedCornerShape(999.dp)
            Row(
                modifier = Modifier
                    .then(
                        if (isSelected) {
                            Modifier.shadow(
                                elevation = 2.dp,
                                shape = pillShape,
                                clip = false,
                                ambientColor = palette.ink.copy(alpha = .06f),
                                spotColor = palette.ink.copy(alpha = .12f),
                            )
                        } else {
                            Modifier
                        },
                    )
                    .clip(pillShape)
                    .background(bg)
                    .semantics {
                        this.selected = isSelected
                        if (option.contentDescription != null) {
                            this.contentDescription = option.contentDescription
                        }
                    }
                    .desktopInteractive(
                        interactionSource = interaction,
                        enabled = enabled,
                        role = Role.Tab,
                        pressScale = .95f,
                        onClick = { onSelect(option.value) },
                    )
                    .padding(
                        horizontal = if (option.label.isEmpty()) 8.dp else if (compact) 9.dp else 11.dp,
                        vertical = if (compact) 4.dp else 5.dp,
                    )
                    .then(if (option.tag != null) Modifier.testTag(option.tag) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (option.icon != null) {
                    WorkspaceVectorIcon(
                        kind = option.icon,
                        color = if (isSelected) palette.primary else fg,
                        modifier = Modifier.size(13.dp),
                    )
                }
                if (option.label.isNotEmpty()) {
                    Text(
                        text = option.label,
                        style = TextStyle(
                            fontSize = if (compact) 11.5.sp else 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                        color = fg,
                        maxLines = 1,
                    )
                }
                if (option.count != null) {
                    Text(
                        text = option.count.toString(),
                        style = TextStyle(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = if (isSelected) palette.primary else palette.subtle,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 轻量单选筛选胶囊（用于任务状态与截止条件筛选，完整保留 selected 语义与 testTag）。 */
@Composable
internal fun WorkspaceFilterChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val bg by animateColorAsState(
        when {
            selected -> palette.primarySoft
            hovered && enabled -> DesktopSurfaceTokens.SubCardBg
            else -> Color.White
        },
        DesktopSurfaceTokens.colorTween(140),
        label = "chip-bg-$label",
    )
    val border by animateColorAsState(
        when {
            selected -> palette.primaryBorder
            hovered && enabled -> DesktopSurfaceTokens.StrongNeutralBorder
            else -> DesktopSurfaceTokens.NeutralBorder
        },
        DesktopSurfaceTokens.colorTween(140),
        label = "chip-bd-$label",
    )
    val fg by animateColorAsState(
        when {
            !enabled -> palette.subtle
            selected -> palette.primary
            hovered -> palette.ink
            else -> palette.muted
        },
        DesktopSurfaceTokens.colorTween(140),
        label = "chip-fg-$label",
    )
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .semantics { this.selected = selected }
            .desktopInteractive(
                interactionSource = interaction,
                enabled = enabled,
                role = Role.Tab,
                pressScale = .95f,
                onClick = onClick,
            )
            .padding(horizontal = 10.5.dp, vertical = 4.5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = TextStyle(
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
            color = fg,
            maxLines = 1,
        )
    }
}

/** 无重框克制搜索栏：聚焦平滑变白并点亮主题细边，非空时浮现一键清空按钮。 */
@Composable
internal fun WorkspaceSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    testTag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = currentKaiXuPalette
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        if (focused) Color.White else DesktopSurfaceTokens.SubCardBg,
        DesktopSurfaceTokens.colorTween(150),
        label = "search-bg",
    )
    val border by animateColorAsState(
        if (focused) palette.primary else DesktopSurfaceTokens.NeutralBorder,
        DesktopSurfaceTokens.colorTween(150),
        label = "search-bd",
    )
    val iconTint by animateColorAsState(
        if (focused) palette.primary else palette.subtle,
        DesktopSurfaceTokens.colorTween(150),
        label = "search-ic",
    )
    val shape = RoundedCornerShape(999.dp)

    Row(
        modifier = modifier
            .height(31.dp)
            .clip(shape)
            .background(bg)
            .border(if (focused) 1.2.dp else 1.dp, border, shape)
            .padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        WorkspaceVectorIcon(
            kind = WorkspaceIconKind.SEARCH,
            color = iconTint,
            modifier = Modifier.size(13.5.dp),
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal),
                    color = palette.subtle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                cursorBrush = SolidColor(palette.primary),
                textStyle = TextStyle(
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.ink,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .testTag(testTag),
            )
        }
        AnimatedVisibility(
            visible = value.isNotEmpty() && enabled,
            enter = fadeIn(tween(120)) + scaleIn(tween(120), initialScale = .8f),
            exit = fadeOut(tween(100)) + scaleOut(tween(100), targetScale = .8f),
        ) {
            Box(
                modifier = Modifier
                    .size(17.dp)
                    .clip(CircleShape)
                    .background(DesktopSurfaceTokens.PillTrackBg)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onValueChange("") },
                    )
                    .semantics { contentDescription = "清空搜索" },
                contentAlignment = Alignment.Center,
            ) {
                WorkspaceVectorIcon(
                    kind = WorkspaceIconKind.CLOSE,
                    color = palette.muted,
                    modifier = Modifier.size(9.dp),
                )
            }
        }
    }
}

// ==================== 定制悬浮菜单（排序菜单 & 更多菜单） ====================

internal data class WorkspaceMenuAction(
    val label: String,
    val icon: WorkspaceIconKind,
    val selected: Boolean = false,
    val danger: Boolean = false,
    val tag: String? = null,
    val onClick: () -> Unit,
)

@Composable
internal fun WorkspaceOverflowMenuAnchor(
    actions: List<WorkspaceMenuAction>,
    modifier: Modifier = Modifier,
    tag: String = "workspace-overflow-menu",
) {
    if (actions.isEmpty()) return
    val palette = currentKaiXuPalette
    val density = LocalDensity.current
    var expanded by remember { mutableStateOf(false) }
    val fx = rememberWorkspacePointerFx()
    val hovered = fx.isHovered

    val triggerBg by animateColorAsState(
        when {
            expanded -> palette.primarySoft
            hovered -> DesktopSurfaceTokens.SubCardBg
            else -> Color.White
        },
        DesktopSurfaceTokens.colorTween(150),
        label = "ws-overflow-bg",
    )
    val triggerBorder by animateColorAsState(
        when {
            expanded -> palette.primaryBorder
            hovered -> DesktopSurfaceTokens.StrongNeutralBorder
            else -> DesktopSurfaceTokens.NeutralBorder
        },
        DesktopSurfaceTokens.colorTween(150),
        label = "ws-overflow-bd",
    )
    val dotColor by animateColorAsState(
        when {
            expanded -> palette.primary
            hovered -> palette.ink
            else -> palette.muted
        },
        DesktopSurfaceTokens.colorTween(150),
        label = "ws-overflow-dot",
    )
    val spread by animateFloatAsState(
        targetValue = if (expanded || hovered) 1f else 0f,
        animationSpec = spring(dampingRatio = .72f, stiffness = 520f),
        label = "ws-overflow-spread",
    )
    val triggerShape = RoundedCornerShape(999.dp)

    Box(modifier) {
        Box(
            modifier = Modifier
                .workspaceHoverLift(fx, triggerShape, palette.primary, lift = 1.dp, hoverElevation = 5.dp, pressScale = .93f)
                .size(width = 34.dp, height = 30.dp)
                .clip(triggerShape)
                .background(triggerBg)
                .border(1.dp, triggerBorder, triggerShape)
                .desktopInteractive(fx.interaction, pressScale = .93f) { expanded = !expanded }
                .semantics { contentDescription = "更多操作" }
                .testTag(tag),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(16.dp)) {
                val cy = size.height / 2f
                val cx = size.width / 2f
                val gap = (3.8.dp + 0.85.dp * spread).toPx()
                val r = 1.35.dp.toPx()
                drawCircle(dotColor, r, Offset(cx - gap, cy))
                drawCircle(dotColor, r, Offset(cx, cy))
                drawCircle(dotColor, r, Offset(cx + gap, cy))
            }
        }

        if (expanded) {
            val yOffset = with(density) { 36.dp.roundToPx() }
            Popup(
                alignment = Alignment.TopEnd,
                offset = IntOffset(0, yOffset),
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                WorkspacePopoverCard(
                    actions = actions,
                    onDismiss = { expanded = false },
                )
            }
        }
    }
}

@Composable
internal fun WorkspacePopoverCard(
    actions: List<WorkspaceMenuAction>,
    onDismiss: () -> Unit,
    minWidth: Dp = 176.dp,
) {
    val palette = currentKaiXuPalette
    val openProgress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        openProgress.animateTo(1f, WorkspaceMotion.PopoverSpring)
    }

    val (normalActions, dangerActions) = remember(actions) { actions.partition { !it.danger } }
    val cardShape = RoundedCornerShape(14.dp)

    Surface(
        modifier = Modifier
            .widthIn(min = minWidth, max = 230.dp)
            .graphicsLayer {
                val p = openProgress.value
                alpha = p.coerceIn(0f, 1f)
                val scale = .92f + .08f * p
                scaleX = scale
                scaleY = scale
                translationY = -(1f - p) * 6.dp.toPx()
                transformOrigin = TransformOrigin(.92f, 0f)
            }
            .shadow(
                elevation = 16.dp,
                shape = cardShape,
                clip = false,
                ambientColor = palette.ink.copy(alpha = .08f),
                spotColor = palette.ink.copy(alpha = .16f),
            ),
        shape = cardShape,
        color = Color.White,
        border = BorderStroke(1.dp, DesktopSurfaceTokens.NeutralBorder),
    ) {
        Column(
            modifier = Modifier.padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            normalActions.forEach { WorkspacePopoverRow(it, onDismiss) }
            if (normalActions.isNotEmpty() && dangerActions.isNotEmpty()) {
                DesktopHairlineDivider(Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
            }
            dangerActions.forEach { WorkspacePopoverRow(it, onDismiss) }
        }
    }
}

@Composable
private fun WorkspacePopoverRow(
    item: WorkspaceMenuAction,
    onDismiss: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    val rowBg by animateColorAsState(
        when {
            hovered && item.danger -> palette.liveTint
            hovered || item.selected -> palette.primarySoft.copy(alpha = if (hovered) .8f else .5f)
            else -> Color.Transparent
        },
        DesktopSurfaceTokens.colorTween(130),
        label = "ws-pop-bg-${item.label}",
    )
    val fgColor by animateColorAsState(
        when {
            item.danger -> palette.liveAccent
            hovered || item.selected -> palette.primary
            else -> palette.ink
        },
        DesktopSurfaceTokens.colorTween(130),
        label = "ws-pop-fg-${item.label}",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(rowBg)
            .desktopInteractive(
                interactionSource = interaction,
                role = Role.Button,
                pressScale = .97f,
                onClick = {
                    onDismiss()
                    item.onClick()
                },
            )
            .padding(horizontal = 9.dp, vertical = 7.dp)
            .then(if (item.tag != null) Modifier.testTag(item.tag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        WorkspaceVectorIcon(
            kind = item.icon,
            color = fgColor,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = item.label,
            style = TextStyle(
                fontSize = 12.5.sp,
                fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = fgColor,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (item.selected) {
            WorkspaceVectorIcon(
                kind = WorkspaceIconKind.CHECK,
                color = palette.primary,
                modifier = Modifier.size(12.5.dp),
            )
        }
    }
}

// ==================== 零噪音状态徽标与内联警示条 ====================

internal fun workspaceKindLabel(kind: WorkspaceKind): String =
    if (kind == WorkspaceKind.COURSE) "课程" else "项目"

@Composable
internal fun workspaceKindAccent(kind: WorkspaceKind, shared: Boolean = false): Color {
    val palette = currentKaiXuPalette
    return when {
        shared -> palette.sharedAccent
        kind == WorkspaceKind.COURSE -> palette.fixedAccent
        else -> palette.primary
    }
}

/**
 * 零噪音单记录同步标签：
 * 本地空间（LOCAL_ONLY）与正常已同步（SYNCED）完全静默不渲染；
 * 仅在待同步、同步中、冲突或同步失败时显现克制徽标。
 */
@Composable
internal fun WorkspaceSyncBadge(
    workspaceId: String,
    syncState: SyncState,
    modifier: Modifier = Modifier,
) {
    if (syncState == SyncState.LOCAL_ONLY || syncState == SyncState.SYNCED) return
    val palette = currentKaiXuPalette
    val label = when (syncState) {
        SyncState.PENDING -> "待同步"
        SyncState.SYNCING -> "同步中"
        SyncState.CONFLICT -> "版本冲突"
        SyncState.FAILED -> "同步失败"
        SyncState.LOCAL_ONLY, SyncState.SYNCED -> return
    }
    val isError = syncState == SyncState.CONFLICT || syncState == SyncState.FAILED
    val bg = if (isError) palette.liveTint else palette.primarySoft
    val fg = if (isError) palette.liveAccent else palette.primary

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 2.5.dp)
            .semantics(mergeDescendants = true) {}
            .testTag("sync-$workspaceId"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(5.dp).background(fg, CircleShape))
        Text(
            text = label,
            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
internal fun WorkspaceAlertBanner(
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    isError: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    val bg = if (isError) palette.liveTint else palette.primarySoft
    val fg = if (isError) palette.liveAccent else palette.primary
    val border = if (isError) palette.liveAccent.copy(alpha = .24f) else palette.primaryBorder

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(6.dp).background(fg, CircleShape))
        Text(
            text = message,
            style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
            color = palette.ink,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onAction != null) {
            DesktopPillButton(
                text = actionLabel,
                onClick = onAction,
                tone = if (isError) DesktopPillTone.SECONDARY else DesktopPillTone.SOFT,
                padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
internal fun WorkspaceMemberAvatarChip(
    name: String,
    isLeader: Boolean,
    compact: Boolean = false,
) {
    val palette = currentKaiXuPalette
    val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "M"
    val accent = if (isLeader) palette.sharedAccent else palette.primary
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (isLeader) palette.sharedTint else DesktopSurfaceTokens.SubCardBg)
            .border(
                1.dp,
                if (isLeader) palette.sharedAccent.copy(alpha = .32f) else DesktopSurfaceTokens.SubCardBorder,
                RoundedCornerShape(999.dp),
            )
            .padding(
                start = 4.dp,
                end = if (compact) 7.dp else 9.dp,
                top = 2.5.dp,
                bottom = 2.5.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(if (compact) 16.dp else 18.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = .16f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = initial,
                style = TextStyle(fontSize = if (compact) 9.5.sp else 10.sp, fontWeight = FontWeight.Bold),
                color = accent,
            )
        }
        Text(
            text = name,
            style = TextStyle(fontSize = if (compact) 11.sp else 11.5.sp, fontWeight = FontWeight.Medium),
            color = palette.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (isLeader) {
            Text(
                text = "组长",
                style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                color = palette.sharedAccent,
                maxLines = 1,
            )
        }
    }
}
