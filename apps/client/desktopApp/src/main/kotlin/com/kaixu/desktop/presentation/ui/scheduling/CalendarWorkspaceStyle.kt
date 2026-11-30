package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.theme.DesktopChromeColors
import com.kaixu.desktop.presentation.theme.KaiXuThemeStore
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette

/** 统一日历工作台视觉规范：联动全局动态高对比配色方案，保持纯净冷白画廊质感与克制谐波色系。 */
internal object CalendarWorkspaceStyle {
    val WindowBg = DesktopChromeColors.Color0
    val PanelBg = DesktopChromeColors.ContentBackground
    val PanelBorder = DesktopChromeColors.ContentBorder
    val PanelRadius = DesktopChromeColors.ContentCornerRadius
    val PanelGap = 10.dp

    val DrawerWidth = 340.dp
    val OverlayThreshold = 900.dp

    val HourHeight = 64.dp
    val TimeAxisWidth = 54.dp

    val Text: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.ink
    val Muted: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.muted
    val AxisText: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.subtle

    val CardSurface = Color(0xFFF8F9FC)
    val CardGlassTop = Color(0xFFFAFBFD)
    val CardGlassBottom = Color(0xFFF5F7FB)
    val CardBorderTop = Color(0xFFE6E9F0)
    val CardBorderBottom = Color(0xFFD8DCE6)
    val CardInnerRefraction = Color(0xFFDCE0EA).copy(alpha = .22f)
    val CardShadow = Color(0xFF0F172A)

    val PillTrackBg = Color(0xFFF1F3F8)
    val GridLine = Color(0xFFEDF0F5)
    val SubtleDivider = Color(0xFFEAEFF5)

    val PrimaryAccent: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.primary
    val PrimaryDeep: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.primaryDeep
    val PrimarySoft: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.primarySoft
    val PrimaryBorder: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.primaryBorder

    val HoverSlotBg: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.primarySoft

    /** 固定事件：跟随当前配色固定事件谐波色 */
    val FixedEventAccent: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.fixedAccent
    val FixedEventTint: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.fixedTint

    /** 共享事件：跟随当前配色共享谐波色 */
    val SharedEventAccent: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.sharedAccent
    val SharedEventTint: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.sharedTint

    /** 个人工作时段（仅我）：跟随当前配色个人时段谐波色 */
    val WorkSessionAccent: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.sessionAccent
    val WorkSessionTint: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.sessionTint

    /** 进行中 / 此刻线 / 逾期截止：高对比实时信号色 */
    val HighlightOngoing: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.liveAccent
    val HighlightOngoingTint: Color
        @Composable @ReadOnlyComposable get() = currentKaiXuPalette.liveTint

    /** 待办任务截止常规色 */
    val DeadlineTint = Color(0xFFF4F6FA)

    val HeaderTitleStyle: TextStyle
        get() = TextStyle(
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum",
            color = KaiXuThemeStore.currentPalette.ink,
        )
    val HeaderSubStyle: TextStyle
        get() = TextStyle(
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = "tnum",
            color = KaiXuThemeStore.currentPalette.muted,
        )
    val PillTextStyle = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
    )
    val SmallPillTextStyle = TextStyle(
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
    )
    val TimeAxisStyle: TextStyle
        get() = TextStyle(
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = "tnum",
            color = KaiXuThemeStore.currentPalette.subtle,
        )
    val CardTitleStyle: TextStyle
        get() = TextStyle(
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = KaiXuThemeStore.currentPalette.ink,
        )
    val CardMetaStyle: TextStyle
        get() = TextStyle(
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = "tnum",
            color = KaiXuThemeStore.currentPalette.muted,
        )
}

/**
 * 实体白滑块弹簧分段胶囊开关：
 * 选中切换时白色高光胶囊在轨道内平滑弹性滑行，兼具清晰对比与物理阻尼手感。
 */
@Composable
internal fun <T> CalendarSlidingSegmentedPill(
    options: List<Triple<T, String, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 30.dp,
    fixedTabWidth: Dp? = null,
    textStyle: TextStyle = CalendarWorkspaceStyle.PillTextStyle,
) {
    val selectedIndex = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(dampingRatio = .78f, stiffness = 440f),
        label = "sliding-seg-idx",
    )
    val pad = 3.dp
    val palette = currentKaiXuPalette

    if (fixedTabWidth != null) {
        val totalWidth = fixedTabWidth * options.size + pad * 2
        Box(
            modifier = modifier
                .width(totalWidth)
                .height(height)
                .clip(RoundedCornerShape(999.dp))
                .background(CalendarWorkspaceStyle.PillTrackBg)
                .border(1.dp, CalendarWorkspaceStyle.CardBorderTop, RoundedCornerShape(999.dp))
                .padding(pad),
        ) {
            // 弹簧滑行的实体白色胶囊指示块
            Box(
                modifier = Modifier
                    .offset(x = fixedTabWidth * animatedIndex)
                    .width(fixedTabWidth)
                    .fillMaxHeight()
                    .shadow(
                        elevation = 2.5.dp,
                        shape = RoundedCornerShape(999.dp),
                        clip = false,
                        ambientColor = CalendarWorkspaceStyle.CardShadow.copy(alpha = .06f),
                        spotColor = CalendarWorkspaceStyle.CardShadow.copy(alpha = .12f),
                    )
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White)
                    .border(.8.dp, CalendarWorkspaceStyle.CardBorderBottom, RoundedCornerShape(999.dp)),
            )

            Row(Modifier.fillMaxSize()) {
                for ((value, label, tag) in options) {
                    val isSelected = value == selected
                    val fx = rememberCalendarPointerFx()
                    val fg by animateColorAsState(
                        targetValue = when {
                            isSelected -> palette.ink
                            fx.isHovered -> palette.ink.copy(alpha = .86f)
                            else -> palette.muted
                        },
                        animationSpec = CalendarMotion.colorTween(160),
                        label = "seg-fg-$tag",
                    )
                    val hoverGhostBg by animateColorAsState(
                        targetValue = if (!isSelected && fx.isHovered) Color.White.copy(alpha = .45f) else Color.White.copy(alpha = 0f),
                        animationSpec = CalendarMotion.colorTween(160),
                        label = "seg-ghost-$tag",
                    )
                    Box(
                        modifier = Modifier
                            .width(fixedTabWidth)
                            .fillMaxHeight()
                            .calendarPressBounce(fx, pressScale = .93f)
                            .clip(RoundedCornerShape(999.dp))
                            .background(hoverGhostBg)
                            .hoverable(fx.interaction)
                            .clickable(
                                interactionSource = fx.interaction,
                                indication = null,
                                role = Role.Tab,
                                onClick = { onSelect(value) },
                            )
                            .testTag(tag),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = textStyle,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    } else {
        BoxWithConstraints(
            modifier = modifier
                .height(height)
                .clip(RoundedCornerShape(999.dp))
                .background(CalendarWorkspaceStyle.PillTrackBg)
                .border(1.dp, CalendarWorkspaceStyle.CardBorderTop, RoundedCornerShape(999.dp))
                .padding(pad),
        ) {
            val tabWidth = (maxWidth / options.size.coerceAtLeast(1)).coerceAtLeast(24.dp)
            Box(
                modifier = Modifier
                    .offset(x = tabWidth * animatedIndex)
                    .width(tabWidth)
                    .fillMaxHeight()
                    .shadow(
                        elevation = 2.5.dp,
                        shape = RoundedCornerShape(999.dp),
                        clip = false,
                        ambientColor = CalendarWorkspaceStyle.CardShadow.copy(alpha = .06f),
                        spotColor = CalendarWorkspaceStyle.CardShadow.copy(alpha = .12f),
                    )
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White)
                    .border(.8.dp, CalendarWorkspaceStyle.CardBorderBottom, RoundedCornerShape(999.dp)),
            )

            Row(Modifier.fillMaxSize()) {
                for ((value, label, tag) in options) {
                    val isSelected = value == selected
                    val fx = rememberCalendarPointerFx()
                    val fg by animateColorAsState(
                        targetValue = when {
                            isSelected -> palette.ink
                            fx.isHovered -> palette.ink.copy(alpha = .86f)
                            else -> palette.muted
                        },
                        animationSpec = CalendarMotion.colorTween(160),
                        label = "seg-flex-fg-$tag",
                    )
                    val hoverGhostBg by animateColorAsState(
                        targetValue = if (!isSelected && fx.isHovered) Color.White.copy(alpha = .45f) else Color.White.copy(alpha = 0f),
                        animationSpec = CalendarMotion.colorTween(160),
                        label = "seg-flex-ghost-$tag",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .calendarPressBounce(fx, pressScale = .94f)
                            .clip(RoundedCornerShape(999.dp))
                            .background(hoverGhostBg)
                            .hoverable(fx.interaction)
                            .clickable(
                                interactionSource = fx.interaction,
                                indication = null,
                                role = Role.Tab,
                                onClick = { onSelect(value) },
                            )
                            .testTag(tag),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = textStyle,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CalendarPanelSurface(
    modifier: Modifier = Modifier,
    elevation: Dp = DesktopChromeColors.ContentElevation,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(CalendarWorkspaceStyle.PanelRadius)
    Surface(
        modifier = modifier.shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = DesktopChromeColors.ContentAmbientShadow,
            spotColor = DesktopChromeColors.ContentSpotShadow,
        ),
        shape = shape,
        color = CalendarWorkspaceStyle.PanelBg,
        border = BorderStroke(1.dp, CalendarWorkspaceStyle.PanelBorder),
    ) {
        Box(Modifier.fillMaxSize(), content = content)
    }
}

internal enum class CalendarGlyphType { EVENT_DOT, SESSION_PILL, DEADLINE_DIAMOND }

@Composable
internal fun CalendarKindGlyph(
    type: CalendarGlyphType,
    color: Color,
    filled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val strokeWidth = 1.5.dp.toPx()
        val inset = if (filled) 0f else strokeWidth / 2f
        val style = if (filled) Fill else Stroke(width = strokeWidth, join = StrokeJoin.Round)
        when (type) {
            CalendarGlyphType.EVENT_DOT -> {
                val r = (size.minDimension / 2f - inset).coerceAtLeast(1f)
                drawCircle(color, r, center, style = style)
            }
            CalendarGlyphType.SESSION_PILL -> {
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
            CalendarGlyphType.DEADLINE_DIAMOND -> {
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

@Composable
internal fun CalendarChevronGlyph(
    forward: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.6.dp.toPx()
        val unit = size.minDimension / 14f
        fun pt(x: Float, y: Float) = Offset((if (forward) x else 14f - x) * unit, y * unit)
        val path = Path().apply {
            val a = pt(5f, 3f)
            val b = pt(9.2f, 7f)
            val c = pt(5f, 11f)
            moveTo(a.x, a.y)
            lineTo(b.x, b.y)
            lineTo(c.x, c.y)
        }
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun CalendarArrowGlyph(
    forward: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val stroke = 1.6.dp.toPx()
        val unit = size.minDimension / 16f
        fun pt(x: Float, y: Float) = Offset((if (forward) x else 16f - x) * unit, y * unit)
        drawLine(color, pt(3f, 8f), pt(13f, 8f), stroke, StrokeCap.Round)
        val head = Path().apply {
            val a = pt(8.5f, 3.8f)
            val b = pt(13f, 8f)
            val c = pt(8.5f, 12.2f)
            moveTo(a.x, a.y)
            lineTo(b.x, b.y)
            lineTo(c.x, c.y)
        }
        drawPath(head, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun CalendarPlusGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.6.dp.toPx()
        val pad = size.minDimension * .16f
        val midX = size.width / 2f
        val midY = size.height / 2f
        drawLine(color, Offset(midX, pad), Offset(midX, size.height - pad), stroke, StrokeCap.Round)
        drawLine(color, Offset(pad, midY), Offset(size.width - pad, midY), stroke, StrokeCap.Round)
    }
}

@Composable
internal fun CalendarCloseGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.5.dp.toPx()
        val pad = size.minDimension * .20f
        drawLine(color, Offset(pad, pad), Offset(size.width - pad, size.height - pad), stroke, StrokeCap.Round)
        drawLine(color, Offset(size.width - pad, pad), Offset(pad, size.height - pad), stroke, StrokeCap.Round)
    }
}

@Composable
internal fun CalendarCheckGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.8.dp.toPx()
        val unit = size.minDimension / 16f
        val path = Path().apply {
            moveTo(3.2f * unit, 8.4f * unit)
            lineTo(6.6f * unit, 11.8f * unit)
            lineTo(13f * unit, 4.6f * unit)
        }
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun CalendarSearchGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.4.dp.toPx()
        val r = size.minDimension * .30f
        val c = Offset(size.width * .42f, size.height * .42f)
        drawCircle(color, r, c, style = Stroke(stroke))
        drawLine(
            color,
            Offset(c.x + r * .72f, c.y + r * .72f),
            Offset(size.width * .84f, size.height * .84f),
            stroke,
            StrokeCap.Round,
        )
    }
}

@Composable
internal fun CalendarDrawerGlyph(open: Boolean, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.4.dp.toPx()
        val u = size.minDimension / 16f
        drawRoundRect(
            color = color,
            topLeft = Offset(1.8f * u, 2.5f * u),
            size = Size(12.4f * u, 11f * u),
            cornerRadius = CornerRadius(2.2f * u),
            style = Stroke(stroke, join = StrokeJoin.Round),
        )
        drawLine(color, Offset(10f * u, 2.5f * u), Offset(10f * u, 13.5f * u), stroke, StrokeCap.Round)
        if (open) {
            drawRoundRect(
                color = color.copy(alpha = .28f),
                topLeft = Offset(10.5f * u, 3.2f * u),
                size = Size(3f * u, 9.6f * u),
                cornerRadius = CornerRadius(1f * u),
                style = Fill,
            )
        }
    }
}

@Composable
internal fun CalendarExternalArrowGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.4.dp.toPx()
        val u = size.minDimension / 16f
        drawLine(color, Offset(4.5f * u, 11.5f * u), Offset(11.8f * u, 4.2f * u), stroke, StrokeCap.Round)
        val head = Path().apply {
            moveTo(6.5f * u, 4.2f * u)
            lineTo(11.8f * u, 4.2f * u)
            lineTo(11.8f * u, 9.5f * u)
        }
        drawPath(head, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun CalendarReturnTodayGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.5.dp.toPx()
        val inset = stroke
        drawArc(
            color = color,
            startAngle = -55f,
            sweepAngle = 285f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2f, size.height - inset * 2f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        val tip = Offset(size.width * .78f, size.height * .26f)
        val arrow = Path().apply {
            moveTo(tip.x - 3.2.dp.toPx(), tip.y - .4.dp.toPx())
            lineTo(tip.x, tip.y)
            lineTo(tip.x - .6.dp.toPx(), tip.y - 3.2.dp.toPx())
        }
        drawPath(arrow, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun CalendarFilterGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.5.dp.toPx()
        val u = size.minDimension / 16f
        drawLine(color, Offset(2.2f * u, 4f * u), Offset(13.8f * u, 4f * u), stroke, StrokeCap.Round)
        drawLine(color, Offset(4.4f * u, 8f * u), Offset(11.6f * u, 8f * u), stroke, StrokeCap.Round)
        drawLine(color, Offset(6.8f * u, 12f * u), Offset(9.2f * u, 12f * u), stroke, StrokeCap.Round)
    }
}

@Composable
internal fun CalendarDownChevronGlyph(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = 1.5.dp.toPx()
        val u = size.minDimension / 12f
        val path = Path().apply {
            moveTo(2.4f * u, 4.4f * u)
            lineTo(6f * u, 8.0f * u)
            lineTo(9.6f * u, 4.4f * u)
        }
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
