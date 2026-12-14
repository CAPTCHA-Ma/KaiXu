package com.kaixu.desktop.presentation.ui.records

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 事项详情卡片专属的物理弹簧动效、指针追光修饰符与精细线性矢量图标集。
 * 所有动画均为有界收敛动画（不使用 InfiniteTransition），兼顾灵动手感与 Compose 测试时钟确定性。
 */
internal object RecordMotion {
    val HoverSpring: AnimationSpec<Float> = spring(dampingRatio = .90f, stiffness = 430f)
    val PressSpring: AnimationSpec<Float> = spring(dampingRatio = .60f, stiffness = 860f)
    val EntranceEasing = CubicBezierEasing(.08f, .82f, .16f, 1f)
    val PopoverSpring: AnimationSpec<Float> = spring(dampingRatio = .80f, stiffness = 560f)
}

@Stable
internal class RecordPointerFx(val interaction: MutableInteractionSource) {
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
internal fun rememberRecordPointerFx(
    interaction: MutableInteractionSource = remember { MutableInteractionSource() },
): RecordPointerFx {
    val fx = remember(interaction) { RecordPointerFx(interaction) }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    fx.isHovered = hovered
    fx.isPressed = pressed
    LaunchedEffect(hovered) {
        fx.hoverAnim.animateTo(if (hovered) 1f else 0f, RecordMotion.HoverSpring)
    }
    LaunchedEffect(pressed) {
        if (pressed) {
            fx.pressAnim.animateTo(1f, RecordMotion.PressSpring)
        } else {
            launch {
                if (fx.pressAnim.value < .55f) fx.pressAnim.animateTo(.55f, tween(55))
                fx.pressAnim.animateTo(0f, RecordMotion.PressSpring)
            }
        }
    }
    return fx
}

internal fun Modifier.recordTrackPointer(fx: RecordPointerFx): Modifier = pointerInput(fx) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Enter || event.type == PointerEventType.Move) {
                event.changes.firstOrNull()?.let { fx.pointer = it.position }
            }
        }
    }
}

internal fun Modifier.recordHoverLift(
    fx: RecordPointerFx,
    shape: Shape,
    shadowTint: Color,
    lift: Dp = 1.5.dp,
    restElevation: Dp = 0.dp,
    hoverElevation: Dp = 8.dp,
    pressScale: Float = .982f,
    restShadowAlpha: Float = .05f,
    hoverShadowAlpha: Float = .20f,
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

internal fun Modifier.recordSpotlight(
    fx: RecordPointerFx,
    glow: Color,
    cornerRadius: Dp,
    radius: Dp = 160.dp,
    glowAlpha: Float = .09f,
    rimAlpha: Float = .38f,
): Modifier = drawBehind {
    val h = fx.hover
    val p = fx.pointer
    if (h <= .005f || !p.isSpecified) return@drawBehind
    val r = radius.toPx()
    drawCircle(
        brush = Brush.radialGradient(
            0f to glow.copy(alpha = glowAlpha * h),
            .55f to glow.copy(alpha = glowAlpha * .32f * h),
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

internal fun Modifier.recordPorcelainCard(
    fx: RecordPointerFx?,
    restBorder: Color,
    hoverBorder: Color,
    cornerRadius: Dp,
    restBottomTint: Color = Color(0xFFF9FAFD),
): Modifier = drawWithContent {
    val h = fx?.hover ?: 0f
    val bottom = lerp(restBottomTint, Color.White, h)
    val corner = cornerRadius.toPx()
    drawRoundRect(
        brush = Brush.verticalGradient(0f to Color.White, 1f to bottom),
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

/** 分步级联入场修饰符：面板初挂载时做轻盈微上浮淡入，180ms 内快速落定。 */
@Composable
internal fun Modifier.recordStaggeredEntrance(
    key: Any?,
    delayMillis: Int = 0,
    slideDp: Dp = 8.dp,
): Modifier {
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(key) {
        if (delayMillis > 0) delay(delayMillis.toLong())
        progress.animateTo(1f, tween(durationMillis = 200, easing = RecordMotion.EntranceEasing))
    }
    return this.graphicsLayer {
        val p = progress.value
        alpha = p
        translationY = (1f - p) * slideDp.toPx()
    }
}

// ==================== 事项详情页通用矢量图标集 ====================

internal enum class RecordMenuIconKind {
    CALENDAR_LOCATE,
    ALERT_FLAG,
    DUPLICATE,
    CLOSE_CIRCLE,
    TRASH,
    LINK,
    FILE_DOC,
    CLOCK,
    PLAY,
    PAUSE,
    STOP_CHECK,
    CHECK,
    LOCK,
    UNLOCK,
    USER,
    MAP_PIN,
    BELL,
}

@Composable
internal fun RecordVectorIcon(
    kind: RecordMenuIconKind,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val s = size.minDimension
        val u = s / 16f
        val stroke = (s * .105f).coerceAtLeast(1.3.dp.toPx())
        val lineStyle = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (kind) {
            RecordMenuIconKind.CALENDAR_LOCATE -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(2.2f * u, 3.4f * u),
                    size = Size(11.6f * u, 10.4f * u),
                    cornerRadius = CornerRadius(2.2f * u),
                    style = lineStyle,
                )
                drawLine(color, Offset(5.2f * u, 1.8f * u), Offset(5.2f * u, 4.6f * u), stroke, StrokeCap.Round)
                drawLine(color, Offset(10.8f * u, 1.8f * u), Offset(10.8f * u, 4.6f * u), stroke, StrokeCap.Round)
                drawLine(color, Offset(2.4f * u, 6.8f * u), Offset(13.6f * u, 6.8f * u), stroke, StrokeCap.Round)
                drawCircle(color, radius = 1.4f * u, center = Offset(8f * u, 10.3f * u))
            }
            RecordMenuIconKind.ALERT_FLAG -> {
                drawLine(color, Offset(3.5f * u, 2.4f * u), Offset(3.5f * u, 14f * u), stroke, StrokeCap.Round)
                val flag = Path().apply {
                    moveTo(3.5f * u, 3f * u)
                    lineTo(12.6f * u, 3f * u)
                    lineTo(10.6f * u, 6.2f * u)
                    lineTo(12.6f * u, 9.4f * u)
                    lineTo(3.5f * u, 9.4f * u)
                }
                drawPath(flag, color, style = lineStyle)
            }
            RecordMenuIconKind.DUPLICATE -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(5.2f * u, 5.2f * u),
                    size = Size(8.4f * u, 8.4f * u),
                    cornerRadius = CornerRadius(1.8f * u),
                    style = lineStyle,
                )
                val back = Path().apply {
                    moveTo(3.4f * u, 10.6f * u)
                    lineTo(2.6f * u, 10.6f * u)
                    lineTo(2.6f * u, 2.6f * u)
                    lineTo(10.6f * u, 2.6f * u)
                    lineTo(10.6f * u, 3.4f * u)
                }
                drawPath(back, color, style = lineStyle)
            }
            RecordMenuIconKind.CLOSE_CIRCLE -> {
                drawCircle(color, radius = 5.8f * u, center = Offset(8f * u, 8f * u), style = lineStyle)
                drawLine(color, Offset(5.8f * u, 5.8f * u), Offset(10.2f * u, 10.2f * u), stroke, StrokeCap.Round)
                drawLine(color, Offset(10.2f * u, 5.8f * u), Offset(5.8f * u, 10.2f * u), stroke, StrokeCap.Round)
            }
            RecordMenuIconKind.TRASH -> {
                drawLine(color, Offset(2.6f * u, 4.4f * u), Offset(13.4f * u, 4.4f * u), stroke, StrokeCap.Round)
                val cap = Path().apply {
                    moveTo(5.8f * u, 4.4f * u)
                    lineTo(5.8f * u, 2.5f * u)
                    lineTo(10.2f * u, 2.5f * u)
                    lineTo(10.2f * u, 4.4f * u)
                }
                drawPath(cap, color, style = lineStyle)
                val body = Path().apply {
                    moveTo(4.0f * u, 4.4f * u)
                    lineTo(4.7f * u, 13.4f * u)
                    lineTo(11.3f * u, 13.4f * u)
                    lineTo(12.0f * u, 4.4f * u)
                }
                drawPath(body, color, style = lineStyle)
                drawLine(color, Offset(6.8f * u, 7.0f * u), Offset(6.8f * u, 10.8f * u), stroke * .88f, StrokeCap.Round)
                drawLine(color, Offset(9.2f * u, 7.0f * u), Offset(9.2f * u, 10.8f * u), stroke * .88f, StrokeCap.Round)
            }
            RecordMenuIconKind.LINK -> {
                drawArc(
                    color = color,
                    startAngle = 135f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(2.2f * u, 5.0f * u),
                    size = Size(6.0f * u, 6.0f * u),
                    style = lineStyle,
                )
                drawArc(
                    color = color,
                    startAngle = -45f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(7.8f * u, 5.0f * u),
                    size = Size(6.0f * u, 6.0f * u),
                    style = lineStyle,
                )
                drawLine(color, Offset(5.8f * u, 8f * u), Offset(10.2f * u, 8f * u), stroke, StrokeCap.Round)
            }
            RecordMenuIconKind.FILE_DOC -> {
                val doc = Path().apply {
                    moveTo(3.6f * u, 2.0f * u)
                    lineTo(9.8f * u, 2.0f * u)
                    lineTo(12.6f * u, 4.8f * u)
                    lineTo(12.6f * u, 14.0f * u)
                    lineTo(3.6f * u, 14.0f * u)
                    close()
                }
                drawPath(doc, color, style = lineStyle)
                drawLine(color, Offset(6.0f * u, 8.2f * u), Offset(10.2f * u, 8.2f * u), stroke * .88f, StrokeCap.Round)
                drawLine(color, Offset(6.0f * u, 10.8f * u), Offset(9.0f * u, 10.8f * u), stroke * .88f, StrokeCap.Round)
            }
            RecordMenuIconKind.CLOCK -> {
                drawCircle(color, radius = 5.8f * u, center = Offset(8f * u, 8f * u), style = lineStyle)
                val hands = Path().apply {
                    moveTo(8f * u, 4.6f * u)
                    lineTo(8f * u, 8.2f * u)
                    lineTo(10.6f * u, 9.8f * u)
                }
                drawPath(hands, color, style = lineStyle)
            }
            RecordMenuIconKind.PLAY -> {
                val tri = Path().apply {
                    moveTo(4.6f * u, 3.0f * u)
                    lineTo(13.0f * u, 8.0f * u)
                    lineTo(4.6f * u, 13.0f * u)
                    close()
                }
                drawPath(tri, color, style = Fill)
            }
            RecordMenuIconKind.PAUSE -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(4.0f * u, 3.2f * u),
                    size = Size(2.6f * u, 9.6f * u),
                    cornerRadius = CornerRadius(1.0f * u),
                )
                drawRoundRect(
                    color = color,
                    topLeft = Offset(9.4f * u, 3.2f * u),
                    size = Size(2.6f * u, 9.6f * u),
                    cornerRadius = CornerRadius(1.0f * u),
                )
            }
            RecordMenuIconKind.STOP_CHECK -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(2.6f * u, 2.6f * u),
                    size = Size(10.8f * u, 10.8f * u),
                    cornerRadius = CornerRadius(2.8f * u),
                    style = lineStyle,
                )
                val check = Path().apply {
                    moveTo(5.2f * u, 8.2f * u)
                    lineTo(7.2f * u, 10.2f * u)
                    lineTo(10.8f * u, 6.0f * u)
                }
                drawPath(check, color, style = lineStyle)
            }
            RecordMenuIconKind.CHECK -> {
                val check = Path().apply {
                    moveTo(3.0f * u, 8.4f * u)
                    lineTo(6.5f * u, 11.8f * u)
                    lineTo(13.2f * u, 4.5f * u)
                }
                drawPath(check, color, style = Stroke(width = stroke * 1.15f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            RecordMenuIconKind.LOCK -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(3.4f * u, 7.2f * u),
                    size = Size(9.2f * u, 6.6f * u),
                    cornerRadius = CornerRadius(1.8f * u),
                    style = lineStyle,
                )
                drawArc(
                    color = color,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(5.2f * u, 2.6f * u),
                    size = Size(5.6f * u, 6.8f * u),
                    style = lineStyle,
                )
            }
            RecordMenuIconKind.UNLOCK -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(3.4f * u, 7.4f * u),
                    size = Size(9.2f * u, 6.4f * u),
                    cornerRadius = CornerRadius(1.8f * u),
                    style = lineStyle,
                )
                drawArc(
                    color = color,
                    startAngle = 195f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(5.2f * u, 2.4f * u),
                    size = Size(5.6f * u, 6.8f * u),
                    style = lineStyle,
                )
            }
            RecordMenuIconKind.USER -> {
                drawCircle(color, radius = 2.7f * u, center = Offset(8f * u, 5.2f * u), style = lineStyle)
                drawArc(
                    color = color,
                    startAngle = 195f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(3.0f * u, 9.2f * u),
                    size = Size(10.0f * u, 6.4f * u),
                    style = lineStyle,
                )
            }
            RecordMenuIconKind.MAP_PIN -> {
                drawCircle(color, radius = 4.4f * u, center = Offset(8f * u, 6.4f * u), style = lineStyle)
                drawCircle(color, radius = 1.4f * u, center = Offset(8f * u, 6.4f * u))
                val tail = Path().apply {
                    moveTo(4.6f * u, 9.2f * u)
                    lineTo(8f * u, 14.0f * u)
                    lineTo(11.4f * u, 9.2f * u)
                }
                drawPath(tail, color, style = lineStyle)
            }
            RecordMenuIconKind.BELL -> {
                val bell = Path().apply {
                    moveTo(4.2f * u, 10.8f * u)
                    lineTo(11.8f * u, 10.8f * u)
                    lineTo(11.0f * u, 6.4f * u)
                    cubicTo(11.0f * u, 4.0f * u, 5.0f * u, 4.0f * u, 5.0f * u, 6.4f * u)
                    close()
                }
                drawPath(bell, color, style = lineStyle)
                drawLine(color, Offset(6.8f * u, 13.0f * u), Offset(9.2f * u, 13.0f * u), stroke, StrokeCap.Round)
            }
        }
    }
}

/**
 * 延续首页 AgendaCard 视觉基因的时间轴引线连接器：
 * 连接「开始时刻」与「结束时刻」，直观映射未开始（点线）、进行中（实线进度 + 光晕游标）与已结束（柔和实线）。
 */
@Composable
internal fun RecordTimelineBridge(
    progress: Float,
    isOngoing: Boolean,
    isPast: Boolean,
    accent: Color,
    mutedTrack: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val y = size.height / 2f
        val pad = 4.dp.toPx()
        val xStart = pad
        val xEnd = (size.width - pad).coerceAtLeast(xStart + 1f)
        val span = xEnd - xStart
        val dotted = PathEffect.dashPathEffect(floatArrayOf(.01f, 5.dp.toPx()))

        // 起点与终点锚点
        drawCircle(
            color = if (isPast) mutedTrack else accent,
            radius = 2.6.dp.toPx(),
            center = Offset(xStart, y),
        )

        when {
            isOngoing -> {
                val headX = xStart + span * progress.coerceIn(0.05f, 0.96f)
                drawLine(
                    color = accent.copy(alpha = .32f),
                    start = Offset(headX, y),
                    end = Offset(xEnd, y),
                    strokeWidth = 1.6.dp.toPx(),
                    cap = StrokeCap.Round,
                    pathEffect = dotted,
                )
                drawLine(
                    color = accent,
                    start = Offset(xStart, y),
                    end = Offset(headX, y),
                    strokeWidth = 2.0.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawCircle(color = accent.copy(alpha = .18f), radius = 6.5.dp.toPx(), center = Offset(headX, y))
                drawCircle(color = accent, radius = 3.0.dp.toPx(), center = Offset(headX, y))
            }
            isPast -> {
                drawLine(
                    color = mutedTrack,
                    start = Offset(xStart, y),
                    end = Offset(xEnd, y),
                    strokeWidth = 1.5.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            else -> {
                drawLine(
                    color = accent.copy(alpha = .48f),
                    start = Offset(xStart, y),
                    end = Offset(xEnd, y),
                    strokeWidth = 1.7.dp.toPx(),
                    cap = StrokeCap.Round,
                    pathEffect = dotted,
                )
            }
        }

        drawCircle(
            color = if (isPast) mutedTrack else accent,
            radius = 2.6.dp.toPx(),
            center = Offset(xEnd, y),
            style = if (isPast || progress >= 1f) Fill else Stroke(1.5.dp.toPx()),
        )
    }
}
