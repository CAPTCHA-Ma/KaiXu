package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.theme.DesktopChromeColors

/** 统一日历工作台的浅色视觉规范，保持与首页同源的毛玻璃、圆角与克制配色。 */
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

    val Text = Color(0xFF1A202C)
    val Muted = Color(0xFF666F7C)
    val AxisText = Color(0xFF9CA3AF)

    val CardSurface = Color(0xFFF8F9FB)
    val CardGlassTop = Color(0xFFFAFBFD)
    val CardGlassBottom = Color(0xFFF6F7F9)
    val CardBorderTop = Color(0xFFE7E9EF)
    val CardBorderBottom = Color(0xFFD9DDE6)
    val CardInnerRefraction = Color(0xFFDCE0E8).copy(alpha = .22f)
    val CardShadow = Color(0xFF1E293B)

    val PillTrackBg = Color(0xFFF1F3F6)
    val GridLine = Color(0xFFEEF0F4)
    val SubtleDivider = Color(0xFFEBEFF4)
    val HoverSlotBg = Color(0xFFEFF4F4)

    /** 固定事件：松石墨青 */
    val FixedEventAccent = Color(0xFF28555C)
    val FixedEventTint = Color(0xFFF2F6F6)

    /** 共享事件：冷靛灰蓝 */
    val SharedEventAccent = Color(0xFF3B5B8C)
    val SharedEventTint = Color(0xFFF2F5FA)

    /** 个人工作时段（仅我）：青苔绿 */
    val WorkSessionAccent = Color(0xFF3D6B58)
    val WorkSessionTint = Color(0xFFF2F7F4)

    /** 进行中 / 此刻线 / 逾期截止：朱砂 */
    val HighlightOngoing = Color(0xFFC44B32)
    val HighlightOngoingTint = Color(0xFFFCF3F1)

    /** 待办任务截止常规色 */
    val DeadlineTint = Color(0xFFF5F6F8)

    val HeaderTitleStyle = TextStyle(
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
        fontFeatureSettings = "tnum",
        color = Text,
    )
    val HeaderSubStyle = TextStyle(
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
        color = Muted,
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
    val TimeAxisStyle = TextStyle(
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
        color = AxisText,
    )
    val CardTitleStyle = TextStyle(
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = Text,
    )
    val CardMetaStyle = TextStyle(
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
        color = Muted,
    )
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

internal fun DrawScope.drawFrostedCardSurface(
    cornerRadiusPx: Float,
    baseTint: Color = CalendarWorkspaceStyle.CardSurface,
    topTint: Color = CalendarWorkspaceStyle.CardGlassTop,
    bottomTint: Color = CalendarWorkspaceStyle.CardGlassBottom,
) {
    drawRect(
        brush = Brush.verticalGradient(
            0f to topTint,
            .50f to baseTint,
            1f to bottomTint,
        ),
    )
    drawRect(
        brush = Brush.linearGradient(
            colorStops = arrayOf(
                0f to Color.White.copy(alpha = .32f),
                .36f to Color.White.copy(alpha = .08f),
                .75f to Color.White.copy(alpha = 0f),
            ),
            start = Offset.Zero,
            end = Offset(size.width * .62f, size.height * .85f),
        ),
    )
    val bevelInset = 1.2.dp.toPx()
    val innerRadius = (cornerRadiusPx - bevelInset).coerceAtLeast(0f)
    drawRoundRect(
        brush = Brush.verticalGradient(
            0f to Color.White.copy(alpha = .94f),
            .45f to Color.White.copy(alpha = .38f),
            1f to CalendarWorkspaceStyle.CardInnerRefraction,
        ),
        topLeft = Offset(bevelInset, bevelInset),
        size = Size(
            (size.width - bevelInset * 2f).coerceAtLeast(0f),
            (size.height - bevelInset * 2f).coerceAtLeast(0f),
        ),
        cornerRadius = CornerRadius(innerRadius, innerRadius),
        style = Stroke(width = 1.dp.toPx()),
    )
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

/** 效仿首页「回到此刻」的回环箭头微标，用于顶栏条件显现的「回到今天」。 */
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

@Composable
internal fun CalendarIconPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    background: Color = Color.White,
    borderColor: Color = CalendarWorkspaceStyle.CardBorderTop,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(background)
            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .let { base ->
                if (size > 0.dp) base else base
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
