package com.kaixu.android.presentation.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.Text
import com.kaixu.android.data.Action
import com.kaixu.android.presentation.viewmodel.AccountData
import com.kaixu.android.presentation.viewmodel.Content
import com.kaixu.android.presentation.ui.workspaces.FocusControls
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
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
import com.kaixu.android.presentation.ui.tasks.AndroidTaskWorkspaceRoute
import com.kaixu.android.presentation.ui.workspaces.WorkspaceRoute
import com.kaixu.android.presentation.viewmodel.WorkspaceViewModel

/** 导航层统一承载底部导航栏与页面切换动画，与 Windows 端侧栏壳层保持一致。 */
@Composable
internal fun AndroidNavigation(
    online: WorkspaceViewModel,
    modifier: Modifier = Modifier,
) {
    val state by online.state.collectAsState()
    val canStart = state.content !is Content.Offline && state.content !is Content.Loading &&
        state.focus?.status !in setOf("ACTIVE", "PAUSED")
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    val tabs = remember {
        buildList {
            add(AndroidNavTabItem(AndroidDestination.SCHEDULE, "日程", AndroidGlyphKind.CALENDAR))
            add(AndroidNavTabItem(AndroidDestination.TASK_EDITOR, "任务", AndroidGlyphKind.TASKS))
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
            startDestination = AndroidDestination.SCHEDULE,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            enterTransition = { fadeIn(tween(170)) },
            exitTransition = { fadeOut(tween(130)) },
            popEnterTransition = { fadeIn(tween(170)) },
            popExitTransition = { fadeOut(tween(130)) },
        ) {
            composable(AndroidDestination.TASK_EDITOR) {
                AccountTab(online) { overview, actions ->
                    AndroidTaskWorkspaceRoute(
                        sources = overview.sources,
                        graph = overview.graph,
                        startFocus = if (canStart) ({ id -> online.perform(Action.Start(id)) }) else null,
                        headerActions = actions,
                    )
                }
            }
            composable(AndroidDestination.ONLINE) {
                WorkspaceRoute(
                    model = online,
                    onClose = { navigateToTab(AndroidDestination.SCHEDULE) },
                )
            }
            composable(AndroidDestination.SCHEDULE) {
                AccountTab(online) { overview, actions ->
                    ScheduleDayRoute(
                        sources = overview.sources,
                        graph = overview.graph,
                        startFocus = if (canStart) ({ id, slot -> online.perform(Action.Start(id, slot)) }) else null,
                        headerActions = actions,
                    )
                }
            }
            composable(AndroidDestination.SETTINGS) {
                SettingsScreen(
                    onBack = { navigateToTab(AndroidDestination.SCHEDULE) },
                    online = online,
                    onOpenWorkspaces = { navigateToTab(AndroidDestination.ONLINE) },
                )
            }
        }

        if (currentRoute != AndroidDestination.ONLINE && !keyboardVisible) {
            val accountData by online.data.collectAsState()
            val readyOverview = (accountData as? AccountData.Ready)?.overview
            state.focus?.let {
                Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    FocusControls(it, online::perform, overview = readyOverview)
                }
            }
            state.message?.takeIf { it.contains("专注") }?.let { Text(it, color = AndroidKaiXuColors.Muted) }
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
