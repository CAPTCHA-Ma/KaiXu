package com.kaixu.android.presentation.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 与桌面日程页基准保持一致的视觉色板 Token（浅灰底 + 纯白圆角面板 + 克莱因蓝主色调）。 */
object AndroidKaiXuColors {
    val CanvasBg = Color(0xFFF3F3F3)
    val PanelBg = Color.White
    val PanelBorder = Color(0xFFE8E8E8)
    val SubCardBg = Color(0xFFF8F9FC)
    val SubCardBorder = Color(0xFFE9ECF3)
    val Hairline = Color(0xFFEAEFF5)
    val PillTrack = Color(0xFFF1F3F8)
    val Primary = Color(0xFF234AE8)
    val PrimaryDeep = Color(0xFF1836BD)
    val PrimarySoft = Color(0xFFEEF2FF)
    val PrimaryBorder = Color(0xFFC7D4FE)
    val FixedAccent = Color(0xFF234AE8)
    val FixedTint = Color(0xFFF1F5FF)
    val SharedAccent = Color(0xFFD97706)
    val SharedTint = Color(0xFFFFF8EB)
    val SessionAccent = Color(0xFF059669)
    val SessionTint = Color(0xFFECFDF5)
    val LiveAccent = Color(0xFFE11D48)
    val LiveTint = Color(0xFFFFF1F3)
    val Ink = Color(0xFF0F172A)
    val Muted = Color(0xFF5B6475)
    val Subtle = Color(0xFF94A3B8)
}

private val AndroidKaiXuColorScheme = lightColorScheme(
    primary = AndroidKaiXuColors.Primary,
    onPrimary = Color.White,
    primaryContainer = AndroidKaiXuColors.PrimarySoft,
    onPrimaryContainer = AndroidKaiXuColors.PrimaryDeep,
    secondary = AndroidKaiXuColors.SessionAccent,
    onSecondary = Color.White,
    secondaryContainer = AndroidKaiXuColors.PrimarySoft,
    onSecondaryContainer = AndroidKaiXuColors.Primary,
    background = AndroidKaiXuColors.CanvasBg,
    onBackground = AndroidKaiXuColors.Ink,
    surface = AndroidKaiXuColors.PanelBg,
    onSurface = AndroidKaiXuColors.Ink,
    surfaceVariant = AndroidKaiXuColors.SubCardBg,
    onSurfaceVariant = AndroidKaiXuColors.Muted,
    outline = AndroidKaiXuColors.PanelBorder,
    outlineVariant = AndroidKaiXuColors.Hairline,
    error = AndroidKaiXuColors.LiveAccent,
    errorContainer = AndroidKaiXuColors.LiveTint,
)

/** 本端主题入口：复用与桌面端日程基准一致的克莱因蓝 + 纯白画廊语义色板。 */
@Composable
fun KaiXuTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AndroidKaiXuColorScheme,
        content = content,
    )
}
