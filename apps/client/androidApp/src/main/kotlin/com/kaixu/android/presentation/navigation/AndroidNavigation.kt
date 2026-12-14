package com.kaixu.android.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.kaixu.app.di.AppGraph
import com.kaixu.android.presentation.ui.settings.SettingsScreen
import com.kaixu.android.presentation.ui.tasks.TaskEditorRoute
import com.kaixu.presentation.viewmodel.tasks.TaskEditorViewModel
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.android.presentation.ui.scheduling.ScheduleDayRoute
import com.kaixu.android.presentation.ui.workspaces.WorkspaceRoute
import com.kaixu.android.presentation.viewmodel.WorkspaceViewModel
import com.kaixu.android.data.SignIn

/** 导航层决定显示哪个页面，并为各导航条目取得页面 ViewModel。 */
@Composable
internal fun AndroidNavigation(
    graph: AppGraph,
    auth: SignIn,
    modifier: Modifier = Modifier,
    sources: LocalDataSources? = null,
) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = AndroidDestination.TASK_EDITOR,
        modifier = modifier,
    ) {
        composable(AndroidDestination.TASK_EDITOR) { entry ->
            // entry 是 NavBackStackEntry：同一条目重组时复用 VM，出栈时清理。
            val editor = viewModel<TaskEditorViewModel>(viewModelStoreOwner = entry) {
                TaskEditorViewModel(graph.taskUseCases)
            }
            TaskEditorRoute(
                viewModel = editor,
                onOpenWorkspaces = {
                    navController.navigate(AndroidDestination.ONLINE) { launchSingleTop = true }
                },
                onOpenSchedule = if (sources == null) null else {
                    {
                        navController.navigate(AndroidDestination.SCHEDULE) { launchSingleTop = true }
                    }
                },
                onOpenSettings = {
                    navController.navigate(AndroidDestination.SETTINGS) {
                        launchSingleTop = true
                    }
                },
            )
        }
        composable(AndroidDestination.ONLINE) { entry ->
            val online = viewModel<WorkspaceViewModel>(viewModelStoreOwner = entry) {
                WorkspaceViewModel(auth)
            }
            WorkspaceRoute(online, onClose = { navController.popBackStack() })
        }
        if (sources != null) {
            composable(AndroidDestination.SCHEDULE) {
                ScheduleDayRoute(
                    sources = sources,
                    onBack = { navController.popBackStack() },
                    fixedEventUseCases = graph.fixedEventUseCases,
                )
            }
        }
        composable(AndroidDestination.SETTINGS) {
            // 纯说明页没有业务状态，不需要空壳 ViewModel。
            SettingsScreen(onBack = { navController.popBackStack() })
        }
    }
}
