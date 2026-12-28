package com.kaixu.desktop.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kaixu.desktop.presentation.navigation.DesktopNavigation
import com.kaixu.desktop.presentation.theme.KaiXuTheme
import com.kaixu.app.di.AppGraph
import com.kaixu.data.datasource.WorkspaceDataSource
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.window.LocalWindowsTitleBar
import com.kaixu.desktop.window.WindowsTitleBarState
import androidx.compose.runtime.remember

/** 本端根界面：取得宿主依赖、应用主题，并进入本端导航。 */
@Composable
fun DesktopApp(
    graph: AppGraph? = null,
    workspaces: WorkspaceDataSource? = null,
    localDataSources: LocalDataSources? = null,
    titleBar: WindowsTitleBarState = remember { WindowsTitleBarState() },
    container: DesktopAppContainer? = null,
) {
    KaiXuTheme {
        CompositionLocalProvider(LocalWindowsTitleBar provides titleBar) {
        Surface(Modifier.fillMaxSize()) {
            if (graph != null) {
                DesktopNavigation(
                    graph = graph, workspaces = workspaces ?: localDataSources?.workspaces,
                    sources = localDataSources, titleBar = titleBar,
                )
            } else {
                val host = container ?: viewModel { DesktopAppContainer() }
                when (val space = host.state.collectAsState().value) {
                    is DesktopSpace -> key(space.context) {
                        val online = space.online
                        CompositionLocalProvider(
                            LocalViewModelStoreOwner provides space,
                            LocalResourceDirectory provides host.localResourceDirectory,
                            com.kaixu.desktop.presentation.ui.workspaces.LocalWorkspaceFeeds provides online?.feeds,
                            com.kaixu.desktop.presentation.ui.resources.LocalResourceClient provides online?.resources,
                        ) {
                            DesktopNavigation(
                                graph = space.graph, workspaces = space.sources.workspaces,
                                sources = space.sources, titleBar = titleBar, accountHost = host,
                            )
                        }
                    }
                    DesktopSpaceState.Failed -> Box(
                        Modifier.fillMaxSize().background(com.kaixu.desktop.presentation.theme.DesktopChromeColors.Color0),
                        contentAlignment = Alignment.Center,
                    ) {
                        com.kaixu.desktop.presentation.components.DesktopPanelSurface(
                            Modifier.widthIn(max = 380.dp).fillMaxWidth(.9f),
                            fillMaxSize = false,
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Text("空间打开失败，请重试", color = com.kaixu.desktop.presentation.theme.currentKaiXuPalette.ink)
                                com.kaixu.desktop.presentation.components.DesktopPillButton(
                                    "空间打开失败，点击重试",
                                    host::retry,
                                    tone = com.kaixu.desktop.presentation.components.DesktopPillTone.PRIMARY,
                                )
                            }
                        }
                    }
                    DesktopSpaceState.Switching, DesktopSpaceState.Closed -> Unit
                }
            }
        }
        }
    }
}
