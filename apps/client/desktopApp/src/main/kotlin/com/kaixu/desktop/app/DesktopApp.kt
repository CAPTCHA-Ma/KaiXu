package com.kaixu.desktop.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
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
                        CompositionLocalProvider(
                            LocalViewModelStoreOwner provides space,
                            LocalResourceDirectory provides host.localResourceDirectory,
                            com.kaixu.desktop.presentation.ui.workspaces.LocalWorkspaceFeeds provides space.feeds,
                            com.kaixu.desktop.presentation.ui.resources.LocalResourceClient provides
                                remember(space) { host.resourceClient(space.sources) },
                        ) {
                            DesktopNavigation(
                                graph = space.graph, workspaces = space.sources.workspaces,
                                sources = space.sources, titleBar = titleBar, accountHost = host,
                            )
                        }
                    }
                    DesktopSpaceState.Failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        TextButton(onClick = host::retry) { Text("空间打开失败，点击重试") }
                    }
                    DesktopSpaceState.Switching, DesktopSpaceState.Closed -> Unit
                }
            }
        }
    }
}
