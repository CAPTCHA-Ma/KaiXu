package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 日历工作台统一的指针动效语言：
 * - 悬停：不再整体放大，而是「微微上浮 + 阴影由近及远地铺开 + 跟随指针的柔光」，像卡片被光照亮；
 * - 按压：快速下沉回弹（高刚度、轻微欠阻尼），给出干脆的物理确认；
 * - 所有进度值都在绘制/图层阶段读取，指针移动只触发重绘而不触发重组。
 */
internal object CalendarMotion {
    /** 接近临界阻尼的悬停弹簧：进入顺滑无抖动，离开时同样柔和。 */
    val HoverSpring: AnimationSpec<Float> = spring(dampingRatio = .92f, stiffness = 420f)
    /** 按压弹簧：按下迅速，抬起带一点回弹余韵。 */
    val PressSpring: AnimationSpec<Float> = spring(dampingRatio = .58f, stiffness = 900f)
    /** 颜色过渡统一使用「强调减速」曲线。 */
    val EmphasizedDecelerate = CubicBezierEasing(.05f, .7f, .1f, 1f)
    fun <T> colorTween(durationMillis: Int = 200) = tween<T>(durationMillis, easing = EmphasizedDecelerate)
}

@Stable
internal class CalendarPointerFx(val interaction: MutableInteractionSource) {
    internal val hoverAnim = Animatable(0f)
    internal val pressAnim = Animatable(0f)

    /** 指针在组件内的本地坐标（离开后保留最后位置，以便柔光原地淡出）。 */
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
internal fun rememberCalendarPointerFx(
    interaction: MutableInteractionSource = remember { MutableInteractionSource() },
): CalendarPointerFx {
    val fx = remember(interaction) { CalendarPointerFx(interaction) }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    fx.isHovered = hovered
    fx.isPressed = pressed
    LaunchedEffect(hovered) {
        fx.hoverAnim.animateTo(if (hovered) 1f else 0f, CalendarMotion.HoverSpring)
    }
    LaunchedEffect(pressed) {
        if (pressed) {
            fx.pressAnim.animateTo(1f, CalendarMotion.PressSpring)
        } else {
            // 即便是极短的单击，也保证完成一次「下沉 → 回弹」的完整反馈
            launch {
                if (fx.pressAnim.value < .6f) fx.pressAnim.animateTo(.6f, tween(60))
                fx.pressAnim.animateTo(0f, CalendarMotion.PressSpring)
            }
        }
    }
    return fx
}

/** 记录指针位置（不消费事件，不影响点击、滚轮与悬停）。 */
internal fun Modifier.trackPointer(fx: CalendarPointerFx): Modifier = pointerInput(fx) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Enter || event.type == PointerEventType.Move) {
                event.changes.firstOrNull()?.let { fx.pointer = it.position }
            }
        }
    }
}

/**
 * 悬停上浮 + 柔和投影 + 按压下沉。
 * 投影颜色取强调色，悬停时阴影「变远变软」而不是变黑变重。
 */
internal fun Modifier.calendarLift(
    fx: CalendarPointerFx,
    shape: Shape,
    shadowTint: Color,
    lift: Dp = 2.dp,
    restElevation: Dp = 0.dp,
    hoverElevation: Dp = 10.dp,
    pressScale: Float = .972f,
    restShadowAlpha: Float = .10f,
    hoverShadowAlpha: Float = .30f,
): Modifier = graphicsLayer {
    val h = fx.hover
    val p = fx.press
    val settle = 1f - p * .65f
    translationY = -lift.toPx() * h * settle
    val s = 1f - (1f - pressScale) * p
    scaleX = s
    scaleY = s
    val elevation = restElevation.toPx() + (hoverElevation - restElevation).toPx() * h * settle
    shadowElevation = elevation
    this.shape = shape
    clip = false
    val a = restShadowAlpha + (hoverShadowAlpha - restShadowAlpha) * h
    ambientShadowColor = shadowTint.copy(alpha = a * .55f)
    spotShadowColor = shadowTint.copy(alpha = a)
}

/** 仅按压回弹（用于小尺寸胶囊、圆按钮等不需要上浮的元素）。 */
internal fun Modifier.calendarPressBounce(fx: CalendarPointerFx, pressScale: Float = .94f): Modifier = graphicsLayer {
    val s = 1f - (1f - pressScale) * fx.press
    scaleX = s
    scaleY = s
}

/**
 * 跟随指针的柔光 + 指针附近的描边高光（绘制在内容之下）。
 * 需放在已按形状裁剪的容器内部。
 */
internal fun Modifier.pointerSpotlight(
    fx: CalendarPointerFx,
    glow: Color,
    cornerRadius: Dp,
    radius: Dp = 150.dp,
    glowAlpha: Float = .16f,
    rimAlpha: Float = .55f,
): Modifier = drawBehind {
    val h = fx.hover
    val p = fx.pointer
    if (h <= .005f || !p.isSpecified) return@drawBehind
    val r = radius.toPx()
    drawCircle(
        brush = Brush.radialGradient(
            0f to glow.copy(alpha = glowAlpha * h),
            .55f to glow.copy(alpha = glowAlpha * .35f * h),
            1f to glow.copy(alpha = 0f),
            center = p,
            radius = r,
        ),
        radius = r,
        center = p,
    )
    drawPointerRim(p, glow.copy(alpha = rimAlpha * h), cornerRadius.toPx(), r * .9f)
}

private fun DrawScope.drawPointerRim(center: Offset, color: Color, cornerPx: Float, radiusPx: Float) {
    val stroke = 1.dp.toPx()
    val inset = stroke / 2f
    drawRoundRect(
        brush = Brush.radialGradient(
            0f to color,
            1f to color.copy(alpha = 0f),
            center = center,
            radius = radiusPx,
        ),
        topLeft = Offset(inset, inset),
        size = Size(size.width - stroke, size.height - stroke),
        cornerRadius = CornerRadius((cornerPx - inset).coerceAtLeast(0f)),
        style = Stroke(stroke),
    )
}

/**
 * 日程卡片底面：取代旧的毛玻璃（斜向白光 + 内斜面描边会让底色发灰发脏），
 * 改为「同色相纯净底 + 顶部 1px 柔光边」，悬停时底色向强调色轻微加深。
 */
internal fun Modifier.calendarCardSurface(
    fx: CalendarPointerFx?,
    tint: Color,
    accent: Color,
    cornerRadius: Dp,
    hoverDeepen: Float = .06f,
    borderRestAlpha: Float = .14f,
    borderHoverAlpha: Float = .36f,
    selected: Boolean = false,
): Modifier = drawWithContent {
    val h = fx?.hover ?: 0f
    val base = lerp(tint, accent, hoverDeepen * h)
    val top = lerp(base, Color.White, .42f)
    val corner = cornerRadius.toPx()
    drawRoundRect(
        brush = Brush.verticalGradient(0f to top, .38f to base, 1f to base),
        cornerRadius = CornerRadius(corner),
    )
    val hairline = 1.dp.toPx()
    // 顶部 1px 柔光边：只在上缘出现，带来轻盈的「纸面受光」感
    drawRoundRect(
        brush = Brush.verticalGradient(
            0f to Color.White.copy(alpha = .9f),
            1f to Color.White.copy(alpha = 0f),
            startY = 0f,
            endY = size.height.coerceAtMost(18.dp.toPx()),
        ),
        topLeft = Offset(hairline * 1.5f, hairline * 1.5f),
        size = Size(size.width - hairline * 3f, size.height - hairline * 3f),
        cornerRadius = CornerRadius((corner - hairline * 1.5f).coerceAtLeast(0f)),
        style = Stroke(hairline),
    )
    // 描边：同色相细线，悬停时渐深；选中时转为实色粗描边
    val borderWidth = if (selected) 1.6.dp.toPx() else hairline
    val borderColor = if (selected) accent else accent.copy(alpha = borderRestAlpha + (borderHoverAlpha - borderRestAlpha) * h)
    drawRoundRect(
        color = borderColor,
        topLeft = Offset(borderWidth / 2f, borderWidth / 2f),
        size = Size(size.width - borderWidth, size.height - borderWidth),
        cornerRadius = CornerRadius((corner - borderWidth / 2f).coerceAtLeast(0f)),
        style = Stroke(borderWidth),
    )
    drawContent()
}

/** 左侧强调竖条：悬停时由 3dp 舒展至 4.5dp，并在旁侧晕开一层同色微光。 */
internal fun Modifier.calendarAccentBar(fx: CalendarPointerFx?, accent: Color, restWidth: Dp = 3.dp, hoverWidth: Dp = 4.5.dp): Modifier =
    drawBehind {
        val h = fx?.hover ?: 0f
        val w = restWidth.toPx() + (hoverWidth - restWidth).toPx() * h
        if (h > .01f) {
            drawRoundRect(
                color = accent.copy(alpha = .16f * h),
                size = Size(w + 4.dp.toPx() * h, size.height),
                cornerRadius = CornerRadius(w),
            )
        }
        drawRoundRect(
            color = accent,
            size = Size(w, size.height),
            cornerRadius = CornerRadius(w / 2f),
        )
    }

/**
 * 中性瓷白卡片底面（用于任务抽屉卡片等非色块卡片）：
 * 静息态为通透微暖冷白渐变 + 顶部受光细边，悬停时底色提亮至纯白并平滑加深主题色描边。
 */
internal fun Modifier.calendarPorcelainSurface(
    fx: CalendarPointerFx?,
    restBorder: Color,
    hoverBorder: Color,
    cornerRadius: Dp,
): Modifier = drawWithContent {
    val h = fx?.hover ?: 0f
    val top = Color.White
    val bottom = lerp(Color(0xFFF8FAFE), Color.White, h)
    val corner = cornerRadius.toPx()
    drawRoundRect(
        brush = Brush.verticalGradient(0f to top, 1f to bottom),
        cornerRadius = CornerRadius(corner),
    )
    val hairline = 1.dp.toPx()
    val borderColor = lerp(restBorder, hoverBorder, h)
    drawRoundRect(
        color = borderColor,
        topLeft = Offset(hairline / 2f, hairline / 2f),
        size = Size(size.width - hairline, size.height - hairline),
        cornerRadius = CornerRadius((corner - hairline / 2f).coerceAtLeast(0f)),
        style = Stroke(hairline),
    )
    drawContent()
}
