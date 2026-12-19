package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.WorkspaceMemberItem
import com.kaixu.desktop.presentation.theme.DesktopChromeColors
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import com.kaixu.domain.usecase.tasks.TaskUseCases
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceOverviewViewModel
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceViewModel

private sealed interface WorkspaceRootPage {
    data object Directory : WorkspaceRootPage
    data object Create : WorkspaceRootPage
    data class Detail(val workspaceId: String) : WorkspaceRootPage
}

/**
 * 桌面端工作区根路由：
 * - 统一挂载在 DesktopShell 冷灰分离画布（#F3F3F3）上，全模块零浮层二级菜单与模态遮罩；
 * - 目录页、新建工作区全画布页与三面板工作区详情页通过方向性滑动淡入平滑切换。
 */
@Composable
fun WorkspaceRoute(
    viewModel: WorkspaceViewModel,
    overviewViewModel: WorkspaceOverviewViewModel? = null,
    sources: LocalDataSources? = null,
    workSessionUseCases: WorkSessionUseCases? = null,
    taskUseCases: TaskUseCases? = null,
    fixedEventUseCases: FixedEventUseCases? = null,
    resourcesContent: (@Composable (Workspace, Boolean, Int, () -> Unit) -> Unit)? = null,
    accountSpace: Boolean = false,
    accountHost: DesktopAppContainer? = null,
    onOpenRecord: ((LocalRecordTarget) -> Unit)? = null,
    onOpenScheduleForWorkspace: ((String) -> Unit)? = null,
    onOpenWeeklySchedule: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    openFeedId: String? = null,
    onFeedOpened: () -> Unit = {},
    onOpenSources: (() -> Unit)? = null,
    onImportedCalendar: ((String, String) -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var weekOpen by remember(sources) { mutableStateOf(false) }
    if (weekOpen && sources != null && workSessionUseCases != null) {
        com.kaixu.desktop.presentation.ui.scheduling.WeeklyPanel(sources, workSessionUseCases) {
            weekOpen = false
            viewModel.refresh()
        }
        return
    }
    val feeds = LocalWorkspaceFeeds.current
    val visibleFeeds = key(feeds) { feeds?.state?.collectAsStateWithLifecycle()?.value?.workspaces.orEmpty() }
    LaunchedEffect(openFeedId, state.allWorkspaces, state.isLoading, openFeedId in visibleFeeds) {
        val target = openFeedId ?: return@LaunchedEffect
        if (feeds?.state?.value?.workspaces?.containsKey(target) != true) {
            onFeedOpened()
        } else if (state.allWorkspaces.any { it.id == target }) {
            if (state.draft == null && !state.isSaving) viewModel.openWorkspace(target)
            else onFeedOpened()
        } else if (!state.isLoading) onFeedOpened()
    }
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    var directoryViewMode by rememberSaveable { mutableStateOf(WorkspaceDirectoryViewMode.GRID) }
    var sortOption by rememberSaveable { mutableStateOf(WorkspaceSortOption.UPDATED_DESC) }
    var pendingJoinedWorkspaceId by remember { mutableStateOf<String?>(null) }
    val cachedMembers = remember { mutableStateMapOf<String, List<WorkspaceMemberItem>>() }

    val joinedTarget = pendingJoinedWorkspaceId
    if (joinedTarget != null && state.allWorkspaces.any { it.id == joinedTarget }) {
        LaunchedEffect(joinedTarget, state.allWorkspaces) {
            viewModel.openWorkspace(joinedTarget)
            pendingJoinedWorkspaceId = null
        }
    }

    val isCreatingWorkspace = state.draft != null && state.draft?.workspaceId == null
    val activePage: WorkspaceRootPage = when {
        isCreatingWorkspace -> WorkspaceRootPage.Create
        state.selectedWorkspace != null -> WorkspaceRootPage.Detail(requireNotNull(state.selectedWorkspace).id)
        else -> WorkspaceRootPage.Directory
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0),
    ) {
        AnimatedContent(
            targetState = activePage,
            transitionSpec = {
                val forward = targetState !is WorkspaceRootPage.Directory && initialState is WorkspaceRootPage.Directory ||
                    targetState is WorkspaceRootPage.Create
                val backward = targetState is WorkspaceRootPage.Directory && initialState !is WorkspaceRootPage.Directory ||
                    initialState is WorkspaceRootPage.Create && targetState is WorkspaceRootPage.Detail
                when {
                    forward -> {
                        (fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 20 })
                            .togetherWith(fadeOut(tween(130)) + slideOutHorizontally(tween(160)) { -it / 26 })
                    }
                    backward -> {
                        (fadeIn(tween(170)) + slideInHorizontally(tween(190)) { -it / 22 })
                            .togetherWith(fadeOut(tween(120)) + slideOutHorizontally(tween(150)) { it / 22 })
                    }
                    else -> fadeIn(tween(160)).togetherWith(fadeOut(tween(120)))
                }
            },
            label = "workspace-root-page-transition",
        ) { page ->
            when (page) {
                WorkspaceRootPage.Create -> {
                    WorkspaceCreateScreen(
                        state = state,
                        vm = viewModel,
                        accountSpace = accountSpace,
                    )
                }
                is WorkspaceRootPage.Detail -> {
                    val selected = state.allWorkspaces.find { it.id == page.workspaceId }
                    if (selected != null) {
                        WorkspaceDetailScaffold(
                            space = selected,
                            openFeed = openFeedId == selected.id && state.selectedId == selected.id,
                            onFeedOpened = onFeedOpened,
                            onOpenSources = onOpenSources,
                            state = state,
                            vm = viewModel,
                            overviewViewModel = overviewViewModel,
                            sources = sources,
                            taskUseCases = taskUseCases,
                            workSessionUseCases = workSessionUseCases,
                            fixedEventUseCases = fixedEventUseCases,
                            resourcesContent = resourcesContent,
                            accountSpace = accountSpace,
                            accountHost = accountHost,
                            onMembersLoaded = { wsId, members -> cachedMembers[wsId] = members },
                            onOpenRecord = onOpenRecord,
                            onOpenScheduleForWorkspace = onOpenScheduleForWorkspace,
                            onOpenSettings = onOpenSettings,
                        )
                    }
                }
                WorkspaceRootPage.Directory -> {
                    WorkspaceDirectoryPanel(
                        onWeekly = when {
                            onOpenWeeklySchedule != null -> onOpenWeeklySchedule
                            workSessionUseCases == null || sources == null -> null
                            else -> ({ weekOpen = true })
                        },
                        sources = sources,
                        onCalendar = onImportedCalendar,
                        state = state,
                        vm = viewModel,
                        gridState = gridState,
                        listState = listState,
                        viewMode = directoryViewMode,
                        onViewModeChange = { directoryViewMode = it },
                        sortOption = sortOption,
                        onSortOptionChange = { sortOption = it },
                        accountSpace = accountSpace,
                        accountHost = accountHost,
                        actorId = sources?.actorId,
                        feeds = visibleFeeds,
                        cachedMembersByWorkspace = cachedMembers,
                        onJoinedWorkspace = { joinedId ->
                            pendingJoinedWorkspaceId = joinedId
                            viewModel.refresh()
                        },
                        onOpenSettings = onOpenSettings,
                    )
                }
            }
        }
    }
}
