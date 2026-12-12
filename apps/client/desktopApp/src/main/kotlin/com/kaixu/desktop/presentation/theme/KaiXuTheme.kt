package com.kaixu.desktop.presentation.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily

// Windows 默认回退字体可能让中文与拉丁字母的笔画观感不一致。
// 使用系统字体，无需随应用分发字体文件；其他平台保留原有默认字体。
@OptIn(ExperimentalTextApi::class)
private val desktopTypography = Typography().let { base ->
    if (!System.getProperty("os.name").startsWith("Windows")) return@let base
    val family = FontFamily("Microsoft YaHei UI")
    base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = family),
        displayMedium = base.displayMedium.copy(fontFamily = family),
        displaySmall = base.displaySmall.copy(fontFamily = family),
        headlineLarge = base.headlineLarge.copy(fontFamily = family),
        headlineMedium = base.headlineMedium.copy(fontFamily = family),
        headlineSmall = base.headlineSmall.copy(fontFamily = family),
        titleLarge = base.titleLarge.copy(fontFamily = family),
        titleMedium = base.titleMedium.copy(fontFamily = family),
        titleSmall = base.titleSmall.copy(fontFamily = family),
        bodyLarge = base.bodyLarge.copy(fontFamily = family),
        bodyMedium = base.bodyMedium.copy(fontFamily = family),
        bodySmall = base.bodySmall.copy(fontFamily = family),
        labelLarge = base.labelLarge.copy(fontFamily = family),
        labelMedium = base.labelMedium.copy(fontFamily = family),
        labelSmall = base.labelSmall.copy(fontFamily = family),
    )
}

/** 本端主题入口：注入平滑过渡的全局高对比配色方案并同步驱动 Material3 组件语义色。 */
@Composable
fun KaiXuTheme(content: @Composable () -> Unit) {
    val targetPalette = KaiXuPalettes.of(KaiXuThemeStore.selectedId)
    val palette = rememberAnimatedKaiXuPalette(targetPalette)
    CompositionLocalProvider(LocalKaiXuPalette provides palette) {
        MaterialTheme(
            typography = desktopTypography,
            colorScheme = lightColorScheme(
                primary = palette.primary,
                onPrimary = palette.onPrimary,
                primaryContainer = palette.primarySoft,
                onPrimaryContainer = palette.primaryDeep,
                background = Color.White,
                surface = Color.White,
                onSurface = palette.ink,
                onSurfaceVariant = palette.muted,
                surfaceVariant = Color(0xFFF1F3F8),
                secondaryContainer = palette.primarySoft,
                onSecondaryContainer = palette.primary,
                error = palette.liveAccent,
                errorContainer = palette.liveTint,
            ),
            content = content,
        )
    }
}
