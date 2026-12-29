package com.kaixu.desktop.window

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.dp
import com.jetbrains.JBR
import com.jetbrains.WindowDecorations
import com.kaixu.desktop.presentation.theme.DesktopChromeColors
import java.awt.Color
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.JFrame

/** 供桌面弹窗感知并同步压暗 Windows 原生标题栏窗口按钮。 */
val LocalWindowsTitleBar = staticCompositionLocalOf<WindowsTitleBarState?> { null }

/** 每个真实窗口单独持有；原生细节不会进入业务页面或导航。 */
@Stable
class WindowsTitleBarState {
    var leftInset by mutableStateOf(0.dp)
        private set
    var rightInset by mutableStateOf(0.dp)
        private set
    private var buttonsBounds = Rect.Zero
    private var nativeTitleBar: WindowDecorations.CustomTitleBar? = null
    private var attachedWindow: JFrame? = null
    private var dimCount = 0

    fun updateButtonsBounds(bounds: Rect) { buttonsBounds = bounds }

    /** 模态弹窗打开期间同步压暗右上角原生窗口按钮，关闭后自动恢复。 */
    fun acquireDim(): () -> Unit {
        dimCount += 1
        if (dimCount == 1) applyControlColors(dimmed = true)
        var released = false
        return {
            if (!released) {
                released = true
                dimCount = (dimCount - 1).coerceAtLeast(0)
                if (dimCount == 0) applyControlColors(dimmed = false)
            }
        }
    }

    private fun applyControlColors(dimmed: Boolean) {
        val bar = nativeTitleBar ?: return
        val scrim = if (dimmed) .60f else 0f
        val normalBg = lerp(DesktopChromeColors.Color0, ComposeColor.Black, scrim)
        val activeBg = lerp(DesktopChromeColors.Color1, ComposeColor.Black, scrim)
        val fg = lerp(DesktopChromeColors.Color2, ComposeColor.Black, scrim)
        val props = buildMap<String, Any> {
            for (state in listOf("normal", "inactive", "disabled", "hovered", "pressed")) {
                val background = if (!dimmed && (state == "hovered" || state == "pressed")) activeBg else normalBg
                put("controls.background.$state", Color(background.toArgb(), true))
                put("controls.foreground.$state", Color(fg.toArgb(), true))
            }
        }
        bar.putProperties(props)
        attachedWindow?.repaint()
    }

    /** 在 Initial 阶段为本次原生事件区分按钮和可拖动背景，不消费 Compose 点击。 */
    fun hitTest(event: PointerEvent) {
        if (event.type == PointerEventType.Exit || event.type == PointerEventType.Scroll) return
        val position = event.changes.firstOrNull()?.position ?: return
        nativeTitleBar?.forceHitTest(buttonsBounds.contains(position))
    }

    internal fun attach(window: JFrame): () -> Unit {
        check(JBR.isWindowDecorationsSupported()) {
            "Windows 自定义标题栏需要支持 WindowDecorations 的 JBRSDK 21，请检查桌面运行配置。"
        }
        val decorations = requireNotNull(JBR.getWindowDecorations())
        val bar = decorations.createCustomTitleBar().apply {
            // JBR/AWT 使用窗口逻辑坐标，Compose 的 dp 同步到相同的逻辑高度。
            height = DesktopChromeColors.Height.value
            putProperty("controls.visible", true)
            putProperty("controls.dark", false)
        }
        nativeTitleBar = bar
        attachedWindow = window
        applyControlColors(dimmed = dimCount > 0)
        decorations.setCustomTitleBar(window, bar)
        fun updateInsets() {
            leftInset = bar.leftInset.dp
            rightInset = bar.rightInset.dp
        }
        val componentListener = object : ComponentAdapter() {
            override fun componentResized(event: ComponentEvent) = updateInsets()
            override fun componentShown(event: ComponentEvent) = updateInsets()
            override fun componentMoved(event: ComponentEvent) = updateInsets()
        }
        val windowListener = object : WindowAdapter() {
            override fun windowStateChanged(event: WindowEvent) = updateInsets()
        }
        window.addComponentListener(componentListener)
        window.addWindowStateListener(windowListener)
        updateInsets()
        return {
            window.removeComponentListener(componentListener)
            window.removeWindowStateListener(windowListener)
            decorations.setCustomTitleBar(window, null)
            nativeTitleBar = null
            attachedWindow = null
            leftInset = 0.dp
            rightInset = 0.dp
        }
    }
}
