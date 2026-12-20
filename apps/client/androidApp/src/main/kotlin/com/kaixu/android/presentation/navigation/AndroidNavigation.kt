package com.kaixu.android.presentation.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.kaixu.android.presentation.components.AndroidBottomNavBar
import com.kaixu.android.presentation.components.AndroidGlyphKind
import com.kaixu.android.presentation.components.AndroidNavTabItem
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.android.presentation.ui.scheduling.ScheduleDayRoute
import com.kaixu.android.presentation.ui.settings.SettingsScreen
import com.kaixu.android.presentation.ui.tasks.TaskEditorRoute
import com.kaixu.android.presentation.ui.workspaces.WorkspaceRoute
import com.kaixu.android.presentation.viewmodel.WorkspaceViewModel
import com.kaixu.app.di.AppGraph
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.presentation.viewmodel.tasks.TaskEditorViewModel

/** 导航层统一承载底部导航栏与页面切换动画，与 Windows 端侧栏壳层保持一致。 */
@Composable
internal fun AndroidNavigation(
    graph: AppGraph,
    online: WorkspaceViewModel,
    modifier: Modifier = Modifier,
    sources: LocalDataSources? = null,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    val tabs = remember(sources != null) {
        buildList {
            add(AndroidNavTabItem(AndroidDestination.TASK_EDITOR, "任务", AndroidGlyphKind.TASKS))
            if (sources != null) {
                add(AndroidNavTabItem(AndroidDestination.SCHEDULE, "日程", AndroidGlyphKind.CALENDAR))
            }
            add(AndroidNavTabItem(AndroidDestination.ONLINE, "工作区", AndroidGlyphKind.WORKSPACES))
            add(AndroidNavTabItem(AndroidDestination.SETTINGS, "设置", AndroidGlyphKind.SETTINGS))
        }
    }

    fun navigateToTab(route: String) {
        if (currentRoute == route) {
            if (route == AndroidDestination.ONLINE && online.state.value.nested) {
                online.back()
            }
            return
        }
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AndroidKaiXuColors.CanvasBg),
    ) {
        NavHost(
            navController = navController,
            startDestination = AndroidDestination.TASK_EDITOR,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            enterTransition = { fadeIn(tween(170)) },
            exitTransition = { fadeOut(tween(130)) },
            popEnterTransition = { fadeIn(tween(170)) },
            popExitTransition = { fadeOut(tween(130)) },
        ) {
            composable(AndroidDestination.TASK_EDITOR) { entry ->
                val editor = viewModel<TaskEditorViewModel>(viewModelStoreOwner = entry) {
                    TaskEditorViewModel(graph.taskUseCases)
                }
                TaskEditorRoute(
                    viewModel = editor,
                    onOpenWorkspaces = { navigateToTab(AndroidDestination.ONLINE) },
                    onOpenSchedule = if (sources == null) null else ({ navigateToTab(AndroidDestination.SCHEDULE) }),
                    onOpenSettings = { navigateToTab(AndroidDestination.SETTINGS) },
                )
            }
            composable(AndroidDestination.ONLINE) {
                WorkspaceRoute(
                    model = online,
                    onClose = { navigateToTab(AndroidDestination.TASK_EDITOR) },
                )
            }
            if (sources != null) {
                composable(AndroidDestination.SCHEDULE) {
                    ScheduleDayRoute(
                        sources = sources,
                        onBack = { navigateToTab(AndroidDestination.TASK_EDITOR) },
                        fixedEventUseCases = graph.fixedEventUseCases,
                    )
                }
            }
            composable(AndroidDestination.SETTINGS) {
                SettingsScreen(
                    onBack = { navigateToTab(AndroidDestination.TASK_EDITOR) },
                    online = online,
                    onOpenWorkspaces = { navigateToTab(AndroidDestination.ONLINE) },
                )
            }
        }

        AnimatedVisibility(visible = !keyboardVisible) {
            AndroidBottomNavBar(
                items = tabs,
                currentRoute = currentRoute,
                onSelect = ::navigateToTab,
            )
        }
    }
}
