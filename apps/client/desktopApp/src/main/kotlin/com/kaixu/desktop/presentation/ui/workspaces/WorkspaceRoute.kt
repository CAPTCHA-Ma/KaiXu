package com.kaixu.desktop.presentation.ui.workspaces

import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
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
import androidx.compose.runtime.getValue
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
import com.kaixu.domain.usecase.tasks.TaskUseCases
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceOverviewViewModel
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceViewModel

/**
 * 桌面端工作区根路由（Issue #59 重构）：
 * - 统一挂载在 DesktopShell 冷灰分离画布（#F3F3F3）上；
 * - 未选中工作区时展示单块纯白圆角目录面板（支持网格/列表切换、排序与按需同步胶囊）；
 * - 选中工作区后平滑切入三块分离式浮动白板详情架构（顶部通栏概览 + 左下列表/看板任务主面板 + 右下上下文及原地二级钻取面板）。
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
    onOpenSettings: (() -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    var directoryViewMode by rememberSaveable { mutableStateOf(WorkspaceDirectoryViewMode.GRID) }
    var sortOption by rememberSaveable { mutableStateOf(WorkspaceSortOption.UPDATED_DESC) }
    var showJoinModal by remember { mutableStateOf(false) }
    var pendingJoinedWorkspaceId by remember { mutableStateOf<String?>(null) }
    val cachedMembers = remember { mutableStateMapOf<String, List<WorkspaceMemberItem>>() }

    val joinedTarget = pendingJoinedWorkspaceId
    if (joinedTarget != null && state.allWorkspaces.any { it.id == joinedTarget }) {
        androidx.compose.runtime.LaunchedEffect(joinedTarget, state.allWorkspaces) {
            viewModel.openWorkspace(joinedTarget)
            pendingJoinedWorkspaceId = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0),
    ) {
        AnimatedContent(
            targetState = state.selectedWorkspace?.id,
            transitionSpec = {
                val enteringDetail = targetState != null && initialState == null
                val returningDirectory = targetState == null && initialState != null
                when {
                    enteringDetail -> {
                        (fadeIn(tween(180)) + slideInHorizontally(tween(200)) { it / 18 })
                            .togetherWith(fadeOut(tween(130)) + slideOutHorizontally(tween(160)) { -it / 24 })
                    }
                    returningDirectory -> {
                        (fadeIn(tween(170)) + slideInHorizontally(tween(190)) { -it / 22 })
                            .togetherWith(fadeOut(tween(120)) + slideOutHorizontally(tween(150)) { it / 22 })
                    }
                    else -> fadeIn(tween(160)).togetherWith(fadeOut(tween(120)))
                }
            },
            label = "workspace-root-page-transition",
        ) { selectedId ->
            val selected = selectedId?.let { id -> state.allWorkspaces.find { it.id == id } }
            if (selected != null) {
                WorkspaceDetailScaffold(
                    space = selected,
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
            } else {
                WorkspaceDirectoryPanel(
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
                    cachedMembersByWorkspace = cachedMembers,
                    onRequestJoinProject = { showJoinModal = true },
                    onOpenSettings = onOpenSettings,
                )
            }
        }
    }

    if (state.draft != null) {
        WorkspaceEditorModal(state = state, vm = viewModel, accountSpace = accountSpace)
    }

    state.archiveConfirmationId?.let {
        WorkspaceConfirmModal(
            title = "归档工作区？",
            message = "归档后保留任务、日程、资料及课程关联。仍可在日历调整或取消本人的工作时段，也可在「已归档」中恢复工作区。",
            confirmLabel = if (state.isSaving) "正在归档…" else "确认归档",
            danger = true,
            busy = state.isSaving,
            errorMessage = state.actionError,
            confirmTag = "workspace-confirm-archive",
            onConfirm = viewModel::confirmArchive,
            onDismiss = viewModel::cancelArchive,
        )
    }

    if (showJoinModal && accountHost != null) {
        WorkspaceJoinProjectModal(
            onAcceptToken = accountHost::acceptProjectInvitation,
            onJoined = { joinedId ->
                showJoinModal = false
                pendingJoinedWorkspaceId = joinedId
                viewModel.refresh()
            },
            onDismiss = { showJoinModal = false },
        )
    }
}
