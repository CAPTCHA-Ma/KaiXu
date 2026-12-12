package com.kaixu.desktop.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.app.DesktopAppContainer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/** Windows 宿主。保留原生装饰，由 JBR 扩展客户区，不使用 undecorated。 */
@Composable
fun KaiXuWindow(onCloseRequest: () -> Unit, sessionEvents: Flow<String?> = emptyFlow()) {
    val scope = rememberCoroutineScope()
    val host = remember { WindowHost() }
    Window(
        onCloseRequest = {
            scope.launch {
                host.container?.shutdown()
                onCloseRequest()
            }
        },
        title = "KaiXu",
        state = rememberWindowState(width = 1180.dp, height = 800.dp),
    ) {
        val titleBar = remember(window) { WindowsTitleBarState() }
        DisposableEffect(window, titleBar) {
            // 非 Windows 仅供编译与业务测试；不实现其他平台的窗口适配。
            val detach = if (System.getProperty("os.name").startsWith("Windows")) {
                titleBar.attach(window)
            } else null
            onDispose { detach?.invoke() }
        }
        val container = viewModel { DesktopAppContainer(sessionEvents) }
        DisposableEffect(container) {
            host.container = container
            onDispose { host.container = null }
        }
        DesktopApp(titleBar = titleBar, container = container)
    }
}

private class WindowHost {
    var container: DesktopAppContainer? = null
}
