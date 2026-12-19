package com.kaixu.android.presentation.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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

/** Android 端统一纯白圆角浮动面板（与桌面端 DesktopPanelSurface 保持同源视觉规范）。 */
@Composable
fun AndroidPanelCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = modifier
            .then(if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier),
        shape = shape,
        color = AndroidKaiXuColors.PanelBg,
        border = BorderStroke(1.dp, AndroidKaiXuColors.PanelBorder),
        shadowElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

/** 面板内部浅雾色分区卡片。 */
@Composable
fun AndroidSubSurface(
    modifier: Modifier = Modifier,
    backgroundColor: Color = AndroidKaiXuColors.SubCardBg,
    borderColor: Color = AndroidKaiXuColors.SubCardBorder,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(backgroundColor)
            .border(1.dp, borderColor, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
fun AndroidHairlineDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(AndroidKaiXuColors.Hairline))
}

enum class AndroidPillTone { PRIMARY, SOFT, SECONDARY, GHOST, DANGER }

/** 与桌面端统一的胶囊按钮，触控高度适配移动交互。 */
@Composable
fun AndroidPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: AndroidPillTone = AndroidPillTone.SECONDARY,
    enabled: Boolean = true,
    minHeight: Dp = 40.dp,
) {
    val (bg, border, fg) = when (tone) {
        AndroidPillTone.PRIMARY -> Triple(
            if (enabled) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Primary.copy(alpha = .45f),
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
    Box(
        modifier = modifier
            .heightIn(min = minHeight)
            .clip(shape)
            .background(bg)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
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

/** 与桌面端日程抽屉一致的柔和雾面圆角输入框。 */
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
                .heightIn(min = if (singleLine) 46.dp else 80.dp)
                .clip(shape)
                .background(bgColor)
                .border(if (focused || isError) 1.3.dp else 1.dp, borderColor, shape)
                .padding(horizontal = 13.dp, vertical = 11.dp),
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
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        AndroidPanelCard(modifier = Modifier.fillMaxWidth(.90f).widthIn(max = 400.dp)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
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
