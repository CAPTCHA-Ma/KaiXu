package com.kaixu.android.presentation.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kaixu.android.presentation.theme.AndroidKaiXuColors

/** Android 端统一纯白圆角浮动面板（与 Windows 端 DesktopPanelSurface 保持同源 14.dp 圆角与轻边框规范）。 */
@Composable
fun AndroidPanelCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    verticalSpacing: Dp = 10.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = modifier
            .then(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier),
        shape = shape,
        color = AndroidKaiXuColors.PanelBg,
        border = BorderStroke(1.dp, AndroidKaiXuColors.PanelBorder),
        shadowElevation = 1.5.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(verticalSpacing),
            content = content,
        )
    }
}

/** 面板内部浅雾色分区卡片（与 Windows 端 DesktopSubSurface 一致）。 */
@Composable
fun AndroidSubSurface(
    modifier: Modifier = Modifier,
    backgroundColor: Color = AndroidKaiXuColors.SubCardBg,
    borderColor: Color = AndroidKaiXuColors.SubCardBorder,
    contentPadding: PaddingValues = PaddingValues(12.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(backgroundColor)
            .border(1.dp, borderColor, shape)
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
fun AndroidHairlineDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(AndroidKaiXuColors.Hairline))
}

enum class AndroidPillTone { PRIMARY, SOFT, SECONDARY, GHOST, DANGER }

/** 与 Windows 端统一的胶囊按钮，触控高度适配移动交互。 */
@Composable
fun AndroidPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: AndroidPillTone = AndroidPillTone.SECONDARY,
    enabled: Boolean = true,
    minHeight: Dp = 38.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 15.dp, vertical = 7.dp),
    leading: (@Composable () -> Unit)? = null,
) {
    val (bg, border, fg) = when (tone) {
        AndroidPillTone.PRIMARY -> Triple(
            if (enabled) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Primary.copy(alpha = .42f),
            Color.Transparent,
            Color.White,
        )
        AndroidPillTone.SOFT -> Triple(
            AndroidKaiXuColors.PrimarySoft,
            AndroidKaiXuColors.PrimaryBorder,
            if (enabled) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Primary.copy(alpha = .45f),
        )
        AndroidPillTone.SECONDARY -> Triple(
            Color.White,
            AndroidKaiXuColors.PanelBorder,
            if (enabled) AndroidKaiXuColors.Ink else AndroidKaiXuColors.Subtle,
        )
        AndroidPillTone.GHOST -> Triple(
            Color.Transparent,
            Color.Transparent,
            if (enabled) AndroidKaiXuColors.Muted else AndroidKaiXuColors.Subtle,
        )
        AndroidPillTone.DANGER -> Triple(
            if (enabled) AndroidKaiXuColors.LiveAccent else AndroidKaiXuColors.LiveAccent.copy(alpha = .45f),
            Color.Transparent,
            Color.White,
        )
    }
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = modifier
            .heightIn(min = minHeight)
            .clip(shape)
            .background(bg)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        leading?.invoke()
        Text(
            text = text,
            style = TextStyle(
                fontSize = 13.sp,
                fontWeight = if (tone == AndroidPillTone.GHOST) FontWeight.Medium else FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 与 Windows 端 DesktopChoicePill 一致的筛选/单选胶囊。 */
@Composable
fun AndroidChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(999.dp)
    val bg by animateColorAsState(
        targetValue = if (selected) AndroidKaiXuColors.Primary else AndroidKaiXuColors.SubCardBg,
        animationSpec = tween(160),
        label = "choice-pill-bg",
    )
    val border by animateColorAsState(
        targetValue = if (selected) AndroidKaiXuColors.Primary else AndroidKaiXuColors.SubCardBorder,
        animationSpec = tween(160),
        label = "choice-pill-bd",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) Color.White else AndroidKaiXuColors.Muted,
        animationSpec = tween(160),
        label = "choice-pill-fg",
    )
    Box(
        modifier = modifier
            .height(32.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(enabled = enabled, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
        )
    }
}

/** 与 Windows 端 CalendarSlidingSegmentedPill 一致的滑块式分段胶囊切换器。 */
@Composable
fun <T> AndroidSlidingSegmentedPill(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 36.dp,
) {
    val selectedIndex = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val trackShape = RoundedCornerShape(999.dp)
    val thumbShape = RoundedCornerShape(999.dp)
    val inset = 3.dp

    BoxWithConstraints(
        modifier = modifier
            .height(height)
            .clip(trackShape)
            .background(AndroidKaiXuColors.PillTrack)
            .border(1.dp, AndroidKaiXuColors.SubCardBorder, trackShape)
            .padding(inset),
    ) {
        val count = options.size.coerceAtLeast(1)
        val segmentWidth = maxWidth / count
        val thumbOffset by animateDpAsState(
            targetValue = segmentWidth * selectedIndex,
            animationSpec = spring(dampingRatio = .82f, stiffness = 420f),
            label = "seg-thumb-offset",
        )
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .width(segmentWidth)
                .fillMaxHeight()
                .shadow(1.5.dp, thumbShape, clip = false)
                .clip(thumbShape)
                .background(Color.White)
                .border(.8.dp, AndroidKaiXuColors.PanelBorder, thumbShape),
        )
        Row(Modifier.fillMaxSize()) {
            options.forEach { (value, label) ->
                val active = value == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(thumbShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                            onClick = { onSelect(value) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 12.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) AndroidKaiXuColors.Ink else AndroidKaiXuColors.Muted,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 圆形轻量图标按钮（用于周切换箭头等）。 */
@Composable
fun AndroidIconCircleButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    backgroundColor: Color = AndroidKaiXuColors.SubCardBg,
    borderColor: Color = AndroidKaiXuColors.SubCardBorder,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(backgroundColor)
            .border(1.dp, borderColor, CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
fun AndroidStatusBadge(
    text: String,
    backgroundColor: Color = AndroidKaiXuColors.PrimarySoft,
    contentColor: Color = AndroidKaiXuColors.Primary,
    borderColor: Color = Color.Transparent,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(backgroundColor)
            .then(if (borderColor != Color.Transparent) Modifier.border(.8.dp, borderColor, shape) else Modifier)
            .padding(horizontal = 9.dp, vertical = 3.dp),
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

/** 与 Windows 端日程抽屉一致的柔和雾面圆角输入框。 */
@Composable
fun AndroidSoftInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    singleLine: Boolean = true,
    isError: Boolean = false,
    supportingText: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val borderColor = when {
        isError -> AndroidKaiXuColors.LiveAccent
        focused && enabled -> AndroidKaiXuColors.Primary
        else -> AndroidKaiXuColors.SubCardBorder
    }
    val bgColor = if (focused && enabled) Color.White else AndroidKaiXuColors.SubCardBg
    val textStyle = TextStyle(
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        color = if (enabled) AndroidKaiXuColors.Ink else AndroidKaiXuColors.Muted,
        lineHeight = 20.sp,
        fontFeatureSettings = "tnum",
    )
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (label.isNotEmpty()) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isError) AndroidKaiXuColors.LiveAccent else AndroidKaiXuColors.Muted,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (singleLine) 44.dp else 80.dp)
                .clip(shape)
                .background(bgColor)
                .border(if (focused || isError) 1.3.dp else 1.dp, borderColor, shape)
                .padding(horizontal = 13.dp, vertical = 10.dp),
            contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(placeholder, style = textStyle, color = AndroidKaiXuColors.Subtle, maxLines = if (singleLine) 1 else 3)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = singleLine,
                textStyle = textStyle,
                cursorBrush = SolidColor(AndroidKaiXuColors.Primary),
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                visualTransformation = visualTransformation,
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            )
        }
        if (!supportingText.isNullOrBlank()) {
            Text(
                text = supportingText,
                fontSize = 11.5.sp,
                color = if (isError) AndroidKaiXuColors.LiveAccent else AndroidKaiXuColors.Muted,
            )
        }
    }
}

@Composable
fun AndroidModalDialog(
    title: String,
    onDismissRequest: () -> Unit,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        AndroidPanelCard(modifier = Modifier.fillMaxWidth(.90f).widthIn(max = 400.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
                if (!subtitle.isNullOrBlank()) {
                    Text(subtitle, fontSize = 12.5.sp, color = AndroidKaiXuColors.Muted, lineHeight = 18.sp)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
            AndroidHairlineDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}

/** 与 Windows 端侧栏及设置页同源的极简线条矢量图标集。 */
enum class AndroidGlyphKind {
    TASKS,
    CALENDAR,
    WORKSPACES,
    SETTINGS,
    CHEVRON_LEFT,
    CHEVRON_RIGHT,
    CHEVRON_DOWN,
    PLUS,
    SEARCH,
    CLOSE,
    CHECK,
    CLOCK,
    USER,
    PALETTE,
    DEVICES,
    STORAGE,
    FILTER,
    REFRESH,
    TRASH,
}

@Composable
fun AndroidSectionIconBadge(
    kind: AndroidGlyphKind,
    background: Color = AndroidKaiXuColors.PrimarySoft,
    tint: Color = AndroidKaiXuColors.Primary,
    size: Dp = 36.dp,
    glyphSize: Dp = 16.dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        AndroidVectorGlyph(kind = kind, color = tint, modifier = Modifier.size(glyphSize))
    }
}

@Composable
fun AndroidVectorGlyph(
    kind: AndroidGlyphKind,
    color: Color,
    modifier: Modifier = Modifier.size(18.dp),
) {
    Canvas(modifier) {
        val strokeWidth = 1.65.dp.toPx()
        val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height

        when (kind) {
            AndroidGlyphKind.TASKS -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.14f, h * 0.14f),
                    size = Size(w * 0.72f, h * 0.72f),
                    cornerRadius = CornerRadius(w * 0.18f, h * 0.18f),
                    style = stroke,
                )
                val check = Path().apply {
                    moveTo(w * 0.33f, h * 0.52f)
                    lineTo(w * 0.46f, h * 0.65f)
                    lineTo(w * 0.69f, h * 0.38f)
                }
                drawPath(check, color, style = stroke)
            }
            AndroidGlyphKind.CALENDAR -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.13f, h * 0.20f),
                    size = Size(w * 0.74f, h * 0.67f),
                    cornerRadius = CornerRadius(w * 0.16f, h * 0.16f),
                    style = stroke,
                )
                drawLine(color, Offset(w * 0.13f, h * 0.42f), Offset(w * 0.87f, h * 0.42f), strokeWidth, StrokeCap.Round)
                drawLine(color, Offset(w * 0.34f, h * 0.11f), Offset(w * 0.34f, h * 0.27f), strokeWidth, StrokeCap.Round)
                drawLine(color, Offset(w * 0.66f, h * 0.11f), Offset(w * 0.66f, h * 0.27f), strokeWidth, StrokeCap.Round)
            }
            AndroidGlyphKind.WORKSPACES -> {
                val folder = Path().apply {
                    moveTo(w * 0.12f, h * 0.28f)
                    lineTo(w * 0.38f, h * 0.28f)
                    lineTo(w * 0.47f, h * 0.38f)
                    lineTo(w * 0.88f, h * 0.38f)
                    lineTo(w * 0.88f, h * 0.80f)
                    lineTo(w * 0.12f, h * 0.80f)
                    close()
                }
                drawPath(folder, color, style = stroke)
            }
            AndroidGlyphKind.SETTINGS -> {
                val y1 = h * 0.31f
                val y2 = h * 0.69f
                drawLine(color, Offset(w * 0.14f, y1), Offset(w * 0.86f, y1), strokeWidth, StrokeCap.Round)
                drawLine(color, Offset(w * 0.14f, y2), Offset(w * 0.86f, y2), strokeWidth, StrokeCap.Round)
                drawCircle(Color.White, radius = w * 0.13f, center = Offset(w * 0.63f, y1))
                drawCircle(color, radius = w * 0.13f, center = Offset(w * 0.63f, y1), style = stroke)
                drawCircle(Color.White, radius = w * 0.13f, center = Offset(w * 0.37f, y2))
                drawCircle(color, radius = w * 0.13f, center = Offset(w * 0.37f, y2), style = stroke)
            }
            AndroidGlyphKind.CHEVRON_LEFT -> {
                val p = Path().apply {
                    moveTo(w * 0.62f, h * 0.22f)
                    lineTo(w * 0.34f, h * 0.50f)
                    lineTo(w * 0.62f, h * 0.78f)
                }
                drawPath(p, color, style = stroke)
            }
            AndroidGlyphKind.CHEVRON_RIGHT -> {
                val p = Path().apply {
                    moveTo(w * 0.38f, h * 0.22f)
                    lineTo(w * 0.66f, h * 0.50f)
                    lineTo(w * 0.38f, h * 0.78f)
                }
                drawPath(p, color, style = stroke)
            }
            AndroidGlyphKind.CHEVRON_DOWN -> {
                val p = Path().apply {
                    moveTo(w * 0.22f, h * 0.38f)
                    lineTo(w * 0.50f, h * 0.66f)
                    lineTo(w * 0.78f, h * 0.38f)
                }
                drawPath(p, color, style = stroke)
            }
            AndroidGlyphKind.PLUS -> {
                drawLine(color, Offset(w * 0.50f, h * 0.20f), Offset(w * 0.50f, h * 0.80f), strokeWidth, StrokeCap.Round)
                drawLine(color, Offset(w * 0.20f, h * 0.50f), Offset(w * 0.80f, h * 0.50f), strokeWidth, StrokeCap.Round)
            }
            AndroidGlyphKind.SEARCH -> {
                drawCircle(color, radius = w * 0.28f, center = Offset(w * 0.44f, h * 0.44f), style = stroke)
                drawLine(color, Offset(w * 0.65f, h * 0.65f), Offset(w * 0.85f, h * 0.85f), strokeWidth, StrokeCap.Round)
            }
            AndroidGlyphKind.CLOSE -> {
                drawLine(color, Offset(w * 0.25f, h * 0.25f), Offset(w * 0.75f, h * 0.75f), strokeWidth, StrokeCap.Round)
                drawLine(color, Offset(w * 0.75f, h * 0.25f), Offset(w * 0.25f, h * 0.75f), strokeWidth, StrokeCap.Round)
            }
            AndroidGlyphKind.CHECK -> {
                val p = Path().apply {
                    moveTo(w * 0.20f, h * 0.52f)
                    lineTo(w * 0.42f, h * 0.74f)
                    lineTo(w * 0.80f, h * 0.28f)
                }
                drawPath(p, color, style = stroke)
            }
            AndroidGlyphKind.CLOCK -> {
                drawCircle(color, radius = w * 0.38f, center = center, style = stroke)
                drawLine(color, center, Offset(w * 0.50f, h * 0.28f), strokeWidth, StrokeCap.Round)
                drawLine(color, center, Offset(w * 0.66f, h * 0.58f), strokeWidth, StrokeCap.Round)
            }
            AndroidGlyphKind.USER -> {
                drawCircle(color, radius = w * 0.19f, center = Offset(w * 0.50f, h * 0.34f), style = stroke)
                drawArc(
                    color = color,
                    startAngle = 200f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(w * 0.18f, h * 0.56f),
                    size = Size(w * 0.64f, h * 0.44f),
                    style = stroke,
                )
            }
            AndroidGlyphKind.PALETTE -> {
                drawCircle(color, radius = w * 0.25f, center = Offset(w * 0.37f, h * 0.40f), style = stroke)
                drawCircle(color, radius = w * 0.25f, center = Offset(w * 0.63f, h * 0.60f), style = stroke)
            }
            AndroidGlyphKind.DEVICES -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.24f, h * 0.12f),
                    size = Size(w * 0.52f, h * 0.76f),
                    cornerRadius = CornerRadius(w * 0.12f, h * 0.12f),
                    style = stroke,
                )
                drawLine(color, Offset(w * 0.42f, h * 0.74f), Offset(w * 0.58f, h * 0.74f), strokeWidth, StrokeCap.Round)
            }
            AndroidGlyphKind.STORAGE -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.15f, h * 0.18f),
                    size = Size(w * 0.70f, h * 0.26f),
                    cornerRadius = CornerRadius(w * 0.10f, h * 0.10f),
                    style = stroke,
                )
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.15f, h * 0.56f),
                    size = Size(w * 0.70f, h * 0.26f),
                    cornerRadius = CornerRadius(w * 0.10f, h * 0.10f),
                    style = stroke,
                )
            }
            AndroidGlyphKind.FILTER -> {
                val p = Path().apply {
                    moveTo(w * 0.14f, h * 0.22f)
                    lineTo(w * 0.86f, h * 0.22f)
                    lineTo(w * 0.58f, h * 0.54f)
                    lineTo(w * 0.58f, h * 0.82f)
                    lineTo(w * 0.42f, h * 0.74f)
                    lineTo(w * 0.42f, h * 0.54f)
                    close()
                }
                drawPath(p, color, style = stroke)
            }
            AndroidGlyphKind.REFRESH -> {
                drawArc(
                    color = color,
                    startAngle = -55f,
                    sweepAngle = 285f,
                    useCenter = false,
                    topLeft = Offset(w * 0.16f, h * 0.16f),
                    size = Size(w * 0.68f, h * 0.68f),
                    style = stroke,
                )
                val arrow = Path().apply {
                    moveTo(w * 0.62f, h * 0.12f)
                    lineTo(w * 0.82f, h * 0.25f)
                    lineTo(w * 0.64f, h * 0.36f)
                }
                drawPath(arrow, color, style = stroke)
            }
            AndroidGlyphKind.TRASH -> {
                drawLine(color, Offset(w * 0.20f, h * 0.26f), Offset(w * 0.80f, h * 0.26f), strokeWidth, StrokeCap.Round)
                drawLine(color, Offset(w * 0.38f, h * 0.16f), Offset(w * 0.62f, h * 0.16f), strokeWidth, StrokeCap.Round)
                drawRoundRect(
                    color = color,
                    topLeft = Offset(w * 0.26f, h * 0.26f),
                    size = Size(w * 0.48f, h * 0.58f),
                    cornerRadius = CornerRadius(w * 0.08f, h * 0.08f),
                    style = stroke,
                )
            }
        }
    }
}

data class AndroidNavTabItem(
    val route: String,
    val label: String,
    val glyph: AndroidGlyphKind,
)

/** 与 Windows 端左侧导航栏（DesktopSidebar）视觉同源的移动端底部导航栏。 */
@Composable
fun AndroidBottomNavBar(
    items: List<AndroidNavTabItem>,
    currentRoute: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color.White,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.fillMaxWidth()) {
            AndroidHairlineDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceAround,
            ) {
                items.forEach { item ->
                    val selected = currentRoute == item.route
                    val pillBg by animateColorAsState(
                        targetValue = if (selected) AndroidKaiXuColors.PrimarySoft else Color.Transparent,
                        animationSpec = tween(180),
                        label = "nav-pill-bg-${item.route}",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (selected) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Muted,
                        animationSpec = tween(180),
                        label = "nav-pill-fg-${item.route}",
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                                onClick = { onSelect(item.route) },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(pillBg)
                                .padding(horizontal = 14.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            AndroidVectorGlyph(
                                kind = item.glyph,
                                color = fg,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = item.label,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
