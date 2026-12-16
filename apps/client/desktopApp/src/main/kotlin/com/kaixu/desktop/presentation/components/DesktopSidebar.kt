package com.kaixu.desktop.presentation.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.navigation.DesktopDestination
import com.kaixu.desktop.presentation.theme.DesktopChromeColors as Colors
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette

/** 窄版主导航，背景与标题栏连续，激活态融合当前全局主品牌色。 */
@Composable
fun DesktopSidebar(
    activeSection: DesktopDestination.Section?,
    showSchedule: Boolean,
    onNavigate: (DesktopDestination) -> Unit,
    modifier: Modifier = Modifier,
    onPreview: (source: String, destination: DesktopDestination?) -> Unit = { _, _ -> },
    showWorkspaces: Boolean = true,
    showSources: Boolean = false,
) {
    val palette = currentKaiXuPalette
    val sections = buildList {
        add(DesktopDestination.Home)
        if (showSchedule) add(DesktopDestination.Schedule)
        if (showWorkspaces) add(DesktopDestination.Workspaces)
        if (showSources) add(DesktopDestination.Sources)
    }
    Column(
        modifier.width(Colors.SidebarWidth).fillMaxHeight()
            .background(Colors.Color0)
            .testTag("desktop-sidebar")
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (destination in sections) {
            val isSelected = activeSection == destination
            val indicatorHeight by animateDpAsState(
                targetValue = if (isSelected) 16.dp else 4.dp,
                animationSpec = spring(dampingRatio = .76f, stiffness = 360f),
                label = "sidebar-indicator-h-${destination.route}",
            )
            val indicatorAlpha by animateFloatAsState(
                targetValue = if (isSelected) 1f else 0f,
                animationSpec = spring(dampingRatio = .85f, stiffness = 360f),
                label = "sidebar-indicator-a-${destination.route}",
            )
            Box(contentAlignment = Alignment.CenterStart) {
                DesktopNavigationButton(
                    destination = destination,
                    tag = "nav-${destination.route}",
                    onNavigate = onNavigate,
                    modifier = Modifier.size(Colors.SidebarButtonSize),
                    selected = isSelected,
                    activeBackground = palette.primarySoft,
                    selectedForeground = palette.primary,
                    onPreview = onPreview,
                ) { foreground ->
                    SidebarIcon(destination, foreground)
                }
                if (indicatorAlpha > .01f) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(indicatorHeight)
                            .graphicsLayer { alpha = indicatorAlpha }
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.primary),
                    )
                }
            }
        }
    }
}

/** 与标题栏保持一致的线框图标；按钮语义仍由外层提供中文名称。 */
@Composable
private fun SidebarIcon(destination: DesktopDestination.Section, foreground: Color) {
    Canvas(Modifier.size(20.dp)) {
        val unit = size.minDimension / 24f
        val stroke = Stroke(1.8f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(foreground, Offset(x1 * unit, y1 * unit), Offset(x2 * unit, y2 * unit), stroke.width, StrokeCap.Round)
        }
        when (destination) {
            DesktopDestination.Sources -> {
                line(12f, 3f, 12f, 14f)
                line(7f, 9f, 12f, 14f)
                line(17f, 9f, 12f, 14f)
                line(3f, 14f, 3f, 20f)
                line(3f, 20f, 21f, 20f)
                line(21f, 20f, 21f, 14f)
            }
            DesktopDestination.Home -> {
                val house = Path().apply {
                    moveTo(3f * unit, 10f * unit)
                    lineTo(12f * unit, 3f * unit)
                    lineTo(21f * unit, 10f * unit)
                    moveTo(5f * unit, 9f * unit)
                    lineTo(5f * unit, 21f * unit)
                    lineTo(10f * unit, 21f * unit)
                    lineTo(10f * unit, 14f * unit)
                    lineTo(14f * unit, 14f * unit)
                    lineTo(14f * unit, 21f * unit)
                    lineTo(19f * unit, 21f * unit)
                    lineTo(19f * unit, 9f * unit)
                }
                drawPath(house, foreground, style = stroke)
            }
            DesktopDestination.Schedule -> {
                drawRoundRect(
                    foreground, Offset(3f * unit, 5f * unit), Size(18f * unit, 16f * unit),
                    CornerRadius(2f * unit), style = stroke,
                )
                line(8f, 3f, 8f, 7f)
                line(16f, 3f, 16f, 7f)
                line(3f, 10f, 21f, 10f)
                for (x in listOf(8f, 12f, 16f)) {
                    drawCircle(foreground, .9f * unit, Offset(x * unit, 15f * unit))
                }
            }
            DesktopDestination.Workspaces -> {
                val folder = Path().apply {
                    moveTo(3f * unit, 6f * unit)
                    lineTo(9f * unit, 6f * unit)
                    lineTo(11f * unit, 8f * unit)
                    lineTo(21f * unit, 8f * unit)
                    lineTo(21f * unit, 20f * unit)
                    lineTo(3f * unit, 20f * unit)
                    close()
                }
                drawPath(folder, foreground, style = stroke)
                line(3f, 11f, 21f, 11f)
            }
        }
    }
}
