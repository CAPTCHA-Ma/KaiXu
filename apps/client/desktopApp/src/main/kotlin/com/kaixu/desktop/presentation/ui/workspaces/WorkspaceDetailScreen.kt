package com.kaixu.desktop.presentation.ui.workspaces

import com.kaixu.desktop.presentation.ui.scheduling.dayOf
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.WorkspaceInvitationItem
import com.kaixu.desktop.app.WorkspaceMemberItem
import com.kaixu.desktop.app.WorkspaceSharingPreview
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPanelSurface
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopRecordGlyph
import com.kaixu.desktop.presentation.components.DesktopRecordGlyphKind
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.DesktopChromeColors
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.ScheduleOccurrence
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.CourseRelationState
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.tasks.TaskUseCases
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineFilter
import com.kaixu.domain.usecase.workspaces.WorkspaceOverview
import com.kaixu.presentation.state.workspaces.WorkspaceOverviewUiState
import com.kaixu.presentation.state.workspaces.WorkspaceUiState
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceOverviewViewModel
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceViewModel
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val DetailSplitThreshold = 860.dp
private val DetailZone = ZoneId.of("Asia/Shanghai")
private val RangeStartFmt = DateTimeFormatter.ofPattern("MM/dd HH:mm")
private val RangeClockFmt = DateTimeFormatter.ofPattern("HH:mm")

internal enum class WorkspaceTaskViewMode { LIST, KANBAN }

internal enum class WorkspaceRightSubView { OVERVIEW, RESOURCES, MEMBERS }

@Composable
internal fun WorkspaceDetailScaffold(
    space: Workspace,
    state: WorkspaceUiState,
    vm: WorkspaceViewModel,
    overviewViewModel: WorkspaceOverviewViewModel?,
    sources: LocalDataSources?,
    taskUseCases: TaskUseCases?,
    fixedEventUseCases: FixedEventUseCases?,
    workSessionUseCases: WorkSessionUseCases?,
    resourcesContent: (@Composable (Workspace, Boolean, Int, () -> Unit) -> Unit)?,
    accountSpace: Boolean,
    accountHost: DesktopAppContainer?,
    onMembersLoaded: (String, List<WorkspaceMemberItem>) -> Unit,
    onOpenRecord: ((LocalRecordTarget) -> Unit)?,
    onOpenScheduleForWorkspace: ((String) -> Unit)?,
    onOpenSettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    val archived = space.status == WorkspaceStatus.ARCHIVED
    val isSharedProject = space.kind == WorkspaceKind.PROJECT && space.visibility == "SHARED"
    val actorId = sources?.actorId
    val isOwner = actorId == null || space.ownerUserId == actorId
    val canUpdate = !archived && space.allowedActions?.contains("UPDATE") != false
    val canArchive = !archived && space.allowedActions?.contains("ARCHIVE") != false
    val canRestore = archived && space.allowedActions?.contains("RESTORE") != false
    val canCreateTask = !archived && (space.allowedActions?.contains("CREATE_TASK")
        ?: (actorId != null && space.ownerUserId == actorId))

    var refreshSeq by rememberSaveable(space.id) { mutableIntStateOf(0) }
    var taskViewMode by rememberSaveable(space.id, state.detailNavigationRevision) {
        mutableStateOf(WorkspaceTaskViewMode.LIST)
    }
    var rightSubView by rememberSaveable(space.id, state.detailNavigationRevision) {
        mutableStateOf(WorkspaceRightSubView.OVERVIEW)
    }
    var savedTaskId by remember(space.id) { mutableStateOf<String?>(null) }
    var showQuickTaskModal by remember(space.id) { mutableStateOf(false) }
    var showQuickEventModal by remember(space.id) { mutableStateOf(false) }

    // 共享项目成员与邀请状态
    var members by remember(space.id) { mutableStateOf<List<WorkspaceMemberItem>>(emptyList()) }
    var invitations by remember(space.id) { mutableStateOf<List<WorkspaceInvitationItem>>(emptyList()) }
    var latestIssuedInvite by remember(space.id) { mutableStateOf<WorkspaceInvitationItem?>(null) }
    var collabLoading by remember(space.id) { mutableStateOf(false) }
    var collabError by remember(space.id) { mutableStateOf<String?>(null) }
    var memberPendingRemoval by remember(space.id) { mutableStateOf<WorkspaceMemberItem?>(null) }
    var confirmLeaveProject by remember(space.id) { mutableStateOf(false) }
    var collabActionBusy by remember(space.id) { mutableStateOf(false) }

    // 个人项目转共享预览状态
    var showSharePreview by remember(space.id) { mutableStateOf(false) }
    var sharingPreview by remember(space.id) { mutableStateOf<WorkspaceSharingPreview?>(null) }
    var sharePreviewLoading by remember(space.id) { mutableStateOf(false) }
    var shareConfirmBusy by remember(space.id) { mutableStateOf(false) }
    var shareError by remember(space.id) { mutableStateOf<String?>(null) }

    // 概览数据订阅与刷新
    val overviewState by (overviewViewModel?.uiState?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(WorkspaceOverviewUiState()) })

    val actions = if (overviewViewModel != null && sources != null && workSessionUseCases != null && taskUseCases != null) {
        workspaceActions(space, overviewViewModel, sources.actorId, workSessionUseCases, taskUseCases)
    } else null
    val tools = if (!accountSpace && sources != null && fixedEventUseCases != null && onOpenRecord != null) {
        WorkspaceTools(sources.actorId, fixedEventUseCases, onOpenRecord) { overviewViewModel?.refresh(it) }
    } else null
    LaunchedEffect(space.id, overviewViewModel, sources, workSessionUseCases, fixedEventUseCases, taskUseCases) {
        val model = overviewViewModel ?: return@LaunchedEffect
        model.refresh(space.id)
        val revisions = listOfNotNull(workSessionUseCases?.revision, taskUseCases?.revision, fixedEventUseCases?.revision)
        revisions.distinct().forEach { signal ->
            launch { signal.drop(1).collect { model.refresh(space.id, background = true) } }
        }
        val source = sources?.workspaces
        if (source?.account == true) launch {
            source.changes.collect { model.refresh(space.id, background = true) }
        }
        while (true) {
            delay(60_000L - System.currentTimeMillis().mod(60_000L))
            model.advanceClock()
        }
    }

    // 共享项目在线成员同步
    LaunchedEffect(space.id, isSharedProject, isOwner, accountHost, refreshSeq) {
        if (!isSharedProject || accountHost == null || !accountHost.hasOnlineSession) return@LaunchedEffect
        collabLoading = true
        collabError = null
        try {
            val (loadedMembers, loadedInvites) = accountHost.loadProjectCollaboration(space.id, includeInvitations = isOwner)
            members = loadedMembers
            invitations = loadedInvites
            onMembersLoaded(space.id, loadedMembers)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            collabError = failure.message
        } finally {
            collabLoading = false
        }
    }

    val triggerUnifiedRefresh: () -> Unit = {
        vm.refresh()
        overviewViewModel?.refresh(space.id)
        refreshSeq += 1
    }

    // 保留滚动位置（跳转任务/事件/时段/资料详情后返回精确还原）
    val leftScroll = rememberSaveable(space.id, saver = ScrollState.Saver) { ScrollState(0) }
    val rightScroll = rememberSaveable(space.id, saver = ScrollState.Saver) { ScrollState(0) }
    val singleScroll = rememberSaveable(space.id, saver = ScrollState.Saver) { ScrollState(0) }

    val kindAccent = if (archived) Color(0xFF94A3B8) else workspaceKindAccent(space.kind, shared = isSharedProject)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0)
            .testTag("workspace-detail-scaffold"),
    ) {
        val isSplit = maxWidth >= DetailSplitThreshold
        // 看板态且未打开右栏二级视图时，自动平滑折叠右栏以释放 100% 三列看板宽度
        val rightPanelExpanded = rightSubView != WorkspaceRightSubView.OVERVIEW || taskViewMode == WorkspaceTaskViewMode.LIST
        val rightProgress by animateFloatAsState(
            targetValue = if (rightPanelExpanded) 1f else 0f,
            animationSpec = WorkspaceMotion.DrawerCollapseSpring,
            label = "workspace-right-panel-collapse",
        )

        @Composable
        fun HeaderPanel() {
            WorkspaceDetailHeroBanner(
                space = space,
                state = state,
                vm = vm,
                kindAccent = kindAccent,
                archived = archived,
                isSharedProject = isSharedProject,
                isOwner = isOwner,
                canUpdate = canUpdate,
                canArchive = canArchive,
                canRestore = canRestore,
                accountSpace = accountSpace,
                accountHost = accountHost,
                actorId = actorId,
                members = members,
                isRefreshing = state.isLoading || overviewState.isLoading,
                onRefresh = triggerUnifiedRefresh,
                onOpenMembers = { rightSubView = WorkspaceRightSubView.MEMBERS },
                onRequestShareProject = {
                    showSharePreview = true
                    sharingPreview = null
                    shareError = null
                    if (accountHost != null) {
                        sharePreviewLoading = true
                        scope.launch {
                            try {
                                sharingPreview = accountHost.prepareProjectSharing(space.id)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                shareError = failure.message ?: "无法加载共享预览。"
                            } finally {
                                sharePreviewLoading = false
                            }
                        }
                    } else {
                        shareError = "当前未连接在线会话，请先登录账号。"
                    }
                },
                onRequestLeaveProject = { confirmLeaveProject = true },
                onOpenSettings = onOpenSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .workspaceStaggeredEntrance(space.id, delayMillis = 0, slideDp = 5.dp),
            )
        }

        @Composable
        fun TasksMainContent(scrollable: Boolean) {
            WorkspaceTasksPanelBody(
                space = space,
                archived = archived,
                isSharedProject = isSharedProject,
                canCreateTask = canCreateTask && taskUseCases != null && sources != null,
                overviewState = overviewState,
                overviewViewModel = overviewViewModel,
                actions = actions,
                viewMode = taskViewMode,
                onViewModeChange = { next ->
                    taskViewMode = next
                    if (next == WorkspaceTaskViewMode.KANBAN) {
                        rightSubView = WorkspaceRightSubView.OVERVIEW
                        if (overviewState.statusFilter != null) {
                            overviewViewModel?.onStatusFilterChanged(null)
                        }
                    }
                },
                savedTaskId = savedTaskId,
                onDismissSavedTask = { savedTaskId = null },
                onCreateTaskClick = { showQuickTaskModal = true },
                onOpenRecord = onOpenRecord,
                scrollState = if (scrollable) leftScroll else null,
            )
        }

        @Composable
        fun RightContextContent(scrollable: Boolean) {
            AnimatedContent(
                targetState = rightSubView,
                transitionSpec = {
                    val forward = targetState != WorkspaceRightSubView.OVERVIEW
                    if (forward) {
                        (slideInHorizontally(tween(190)) { it / 5 } + fadeIn(tween(170)))
                            .togetherWith(slideOutHorizontally(tween(150)) { -it / 6 } + fadeOut(tween(120)))
                    } else {
                        (slideInHorizontally(tween(190)) { -it / 5 } + fadeIn(tween(170)))
                            .togetherWith(slideOutHorizontally(tween(150)) { it / 6 } + fadeOut(tween(120)))
                    }
                },
                label = "workspace-right-subview",
            ) { subView ->
                when (subView) {
                    WorkspaceRightSubView.OVERVIEW -> {
                        WorkspaceRightOverviewColumn(
                            space = space,
                            state = state,
                            vm = vm,
                            archived = archived,
                            overview = overviewState.overview?.takeIf { it.workspaceId == space.id },
                            tools = tools,
                            actions = actions,
                            canCreateEvent = !archived && fixedEventUseCases != null && isOwner,
                            onCreateEventClick = { showQuickEventModal = true },
                            onOpenSchedule = onOpenScheduleForWorkspace?.let { cb -> { cb(space.id) } },
                            onOpenRecord = onOpenRecord,
                            resourcesContent = resourcesContent,
                            refreshSeq = refreshSeq,
                            onOpenAllResources = { rightSubView = WorkspaceRightSubView.RESOURCES },
                            scrollState = if (scrollable) rightScroll else null,
                        )
                    }
                    WorkspaceRightSubView.RESOURCES -> {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            DesktopPillButton(
                                text = "← 返回概览",
                                tone = DesktopPillTone.GHOST,
                                padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp),
                                onClick = { rightSubView = WorkspaceRightSubView.OVERVIEW },
                                modifier = Modifier.testTag("workspace-resources-back"),
                            )
                            Box(Modifier.weight(1f, fill = scrollable).fillMaxWidth().then(
                                if (scrollable) Modifier else Modifier.heightIn(max = 560.dp)
                            )) {
                                resourcesContent?.invoke(space, false, refreshSeq) {}
                            }
                        }
                    }
                    WorkspaceRightSubView.MEMBERS -> {
                        WorkspaceMembersDrillDownPanel(
                            space = space,
                            archived = archived,
                            isOwner = isOwner,
                            actorId = actorId,
                            members = members,
                            invitations = invitations,
                            latestIssuedInvite = latestIssuedInvite,
                            loading = collabLoading,
                            busy = collabActionBusy,
                            errorMessage = collabError,
                            onlineAvailable = accountHost?.hasOnlineSession == true,
                            onBack = { rightSubView = WorkspaceRightSubView.OVERVIEW },
                            onIssueInvite = {
                                val host = accountHost ?: return@WorkspaceMembersDrillDownPanel
                                collabActionBusy = true
                                collabError = null
                                scope.launch {
                                    try {
                                        val issued = host.issueProjectInvitation(space.id)
                                        latestIssuedInvite = issued
                                        val (m, inv) = host.loadProjectCollaboration(space.id, includeInvitations = true)
                                        members = m
                                        invitations = inv
                                        onMembersLoaded(space.id, m)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Throwable) {
                                        collabError = failure.message ?: "生成邀请码失败。"
                                    } finally {
                                        collabActionBusy = false
                                    }
                                }
                            },
                            onRevokeInvite = { invId ->
                                val host = accountHost ?: return@WorkspaceMembersDrillDownPanel
                                collabActionBusy = true
                                collabError = null
                                scope.launch {
                                    try {
                                        host.revokeProjectInvitation(space.id, invId)
                                        invitations = invitations.filterNot { it.invitationId == invId }
                                        if (latestIssuedInvite?.invitationId == invId) latestIssuedInvite = null
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Throwable) {
                                        collabError = failure.message ?: "撤销邀请失败。"
                                    } finally {
                                        collabActionBusy = false
                                    }
                                }
                            },
                            onRequestRemoveMember = { memberPendingRemoval = it },
                        )
                    }
                }
            }
        }

        val gap = DesktopSurfaceTokens.PanelGap
        if (isSplit) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                HeaderPanel()

                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val targetRightWidth = (maxWidth * .38f).coerceIn(310.dp, 430.dp)
                    val clamped = rightProgress.coerceIn(0f, 1f)
                    val occupiedRight = (targetRightWidth + gap) * clamped
                    val leftWidth = (maxWidth - occupiedRight).coerceAtLeast(0.dp)
                    val renderedRightWidth = (targetRightWidth * clamped).coerceAtLeast(0.dp)

                    DesktopPanelSurface(
                        modifier = Modifier
                            .width(leftWidth)
                            .fillMaxHeight()
                            .align(Alignment.CenterStart)
                            .workspaceStaggeredEntrance(space.id, delayMillis = 25, slideDp = 7.dp)
                            .testTag("workspace-tasks-panel"),
                    ) {
                        TasksMainContent(scrollable = true)
                    }

                    if (clamped > .005f) {
                        DesktopPanelSurface(
                            modifier = Modifier
                                .width(renderedRightWidth)
                                .fillMaxHeight()
                                .align(Alignment.CenterEnd)
                                .graphicsLayer {
                                    alpha = (1f - (1f - clamped) * (1f - clamped)).coerceIn(0f, 1f)
                                    translationX = (1f - clamped) * 16.dp.toPx()
                                    transformOrigin = TransformOrigin(1f, .5f)
                                }
                                .workspaceStaggeredEntrance(space.id, delayMillis = 48, slideDp = 8.dp)
                                .testTag("workspace-context-panel"),
                        ) {
                            RightContextContent(scrollable = true)
                        }
                    }
                }
            }
        } else {
            Box(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("workspace-detail-scroll")
                        .verticalScroll(singleScroll),
                    verticalArrangement = Arrangement.spacedBy(gap),
                ) {
                    HeaderPanel()
                    DesktopPanelSurface(
                        modifier = Modifier.fillMaxWidth().testTag("workspace-tasks-panel"),
                        fillMaxSize = false,
                    ) {
                        TasksMainContent(scrollable = false)
                    }
                    if (rightPanelExpanded) {
                        DesktopPanelSurface(
                            modifier = Modifier.fillMaxWidth().testTag("workspace-context-panel"),
                            fillMaxSize = false,
                        ) {
                            RightContextContent(scrollable = false)
                        }
                    }
                }
                WorkspaceVerticalScrollbar(singleScroll, Modifier.align(Alignment.CenterEnd))
            }
        }
    }

    // ==================== 详情页关联模态弹窗 ====================

    if (showQuickTaskModal && taskUseCases != null && sources != null) {
        WorkspaceQuickTaskModal(
            workspace = space,
            allowEstimate = !accountSpace,
            taskUseCases = taskUseCases,
            onCreated = {
                showQuickTaskModal = false
                savedTaskId = it.id
                overviewViewModel?.refresh(space.id)
                refreshSeq += 1
            },
            onDismiss = { showQuickTaskModal = false },
        )
    }

    if (showQuickEventModal && fixedEventUseCases != null) {
        WorkspaceQuickEventModal(
            workspace = space,
            fixedEventUseCases = fixedEventUseCases,
            onCreated = {
                showQuickEventModal = false
                overviewViewModel?.refresh(space.id)
                refreshSeq += 1
            },
            onDismiss = { showQuickEventModal = false },
        )
    }

    if (showSharePreview) {
        WorkspaceSharePreviewModal(
            workspaceName = space.name,
            preview = sharingPreview,
            loading = sharePreviewLoading,
            busy = shareConfirmBusy,
            errorMessage = shareError,
            onDismiss = { showSharePreview = false },
            onConfirm = {
                val host = accountHost ?: return@WorkspaceSharePreviewModal
                val preview = sharingPreview ?: return@WorkspaceSharePreviewModal
                shareConfirmBusy = true
                shareError = null
                scope.launch {
                    try {
                        host.confirmProjectSharing(preview)
                        showSharePreview = false
                        triggerUnifiedRefresh()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Throwable) {
                        shareError = failure.message ?: "开启共享失败，请重试。"
                    } finally {
                        shareConfirmBusy = false
                    }
                }
            },
        )
    }

    memberPendingRemoval?.let { targetMember ->
        WorkspaceConfirmModal(
            title = "移除成员？",
            message = "移除「${targetMember.displayName}」后，对方将无法继续访问该共享项目的任务与日程，项目既有历史将保留。",
            confirmLabel = "确认移除",
            danger = true,
            busy = collabActionBusy,
            errorMessage = collabError,
            onDismiss = { if (!collabActionBusy) memberPendingRemoval = null },
            onConfirm = {
                val host = accountHost ?: return@WorkspaceConfirmModal
                collabActionBusy = true
                collabError = null
                scope.launch {
                    try {
                        host.removeProjectMember(space.id, targetMember.userId, targetMember.membershipId)
                        members = members.filterNot { it.membershipId == targetMember.membershipId }
                        onMembersLoaded(space.id, members)
                        memberPendingRemoval = null
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Throwable) {
                        collabError = failure.message ?: "移除成员失败。"
                    } finally {
                        collabActionBusy = false
                    }
                }
            },
        )
    }

    if (confirmLeaveProject) {
        WorkspaceConfirmModal(
            title = "退出共享项目？",
            message = "退出后你将无法继续访问「${space.name}」的共享任务与日程，你已安排的个人工作时段将脱链保留在本人日程中。",
            confirmLabel = "确认退出",
            danger = true,
            busy = collabActionBusy,
            errorMessage = collabError,
            onDismiss = { if (!collabActionBusy) confirmLeaveProject = false },
            onConfirm = {
                val host = accountHost
                val selfMembership = members.firstOrNull { it.userId == actorId }?.membershipId
                if (host == null || selfMembership == null) {
                    collabError = "需要在线连接并核对成员身份后才能退出项目。"
                    return@WorkspaceConfirmModal
                }
                collabActionBusy = true
                collabError = null
                scope.launch {
                    try {
                        host.leaveSharedProject(space.id, selfMembership)
                        confirmLeaveProject = false
                        vm.backToDirectory()
                        vm.refresh()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Throwable) {
                        collabError = failure.message ?: "退出项目失败。"
                    } finally {
                        collabActionBusy = false
                    }
                }
            },
        )
    }
}

// ==================== 面板 1：顶部通栏概览英雄卡 ====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkspaceDetailHeroBanner(
    space: Workspace,
    state: WorkspaceUiState,
    vm: WorkspaceViewModel,
    kindAccent: Color,
    archived: Boolean,
    isSharedProject: Boolean,
    isOwner: Boolean,
    canUpdate: Boolean,
    canArchive: Boolean,
    canRestore: Boolean,
    accountSpace: Boolean,
    accountHost: DesktopAppContainer?,
    actorId: String?,
    members: List<WorkspaceMemberItem>,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenMembers: () -> Unit,
    onRequestShareProject: () -> Unit,
    onRequestLeaveProject: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    var descriptionExpanded by rememberSaveable(space.id) { mutableStateOf(false) }

    val overflowActions = buildList {
        if (accountSpace && space.kind == WorkspaceKind.PROJECT && space.visibility == "PERSONAL" && isOwner && !archived) {
            add(
                WorkspaceMenuAction(
                    label = "转为共享项目",
                    icon = WorkspaceIconKind.SHARE,
                    tag = "workspace-action-share",
                    onClick = onRequestShareProject,
                ),
            )
        }
        if (canArchive) {
            add(
                WorkspaceMenuAction(
                    label = "归档工作区",
                    icon = WorkspaceIconKind.ARCHIVE,
                    danger = true,
                    tag = "workspace-action-archive",
                    onClick = { vm.requestArchive(space.id) },
                ),
            )
        }
        if (accountSpace && isSharedProject && !isOwner) {
            add(
                WorkspaceMenuAction(
                    label = "退出共享项目",
                    icon = WorkspaceIconKind.LOGOUT,
                    danger = true,
                    tag = "workspace-action-leave",
                    onClick = onRequestLeaveProject,
                ),
            )
        }
    }

    DesktopPanelSurface(
        modifier = modifier.testTag("workspace-banner-panel"),
        fillMaxSize = false,
    ) {
        val gradient = Brush.verticalGradient(
            0f to kindAccent.copy(alpha = .045f),
            .58f to kindAccent.copy(alpha = .010f),
            1f to Color.Transparent,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind { drawRect(brush = gradient) }
                .animateContentSize(spring(dampingRatio = .86f, stiffness = 520f))
                .padding(horizontal = 24.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WorkspaceSlimLoadingBar(visible = isRefreshing)

            // 第一行：导航返回 + 类型/归档胶囊 + 项目的关联课程直达胶囊  |  唯一刷新 + 编辑/恢复 + 更多菜单
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 返回目录胶囊
                    val backInteraction = remember { MutableInteractionSource() }
                    val backHovered by backInteraction.collectIsHoveredAsState()
                    val backBg by animateColorAsState(
                        if (backHovered) Color.White else DesktopSurfaceTokens.PillTrackBg.copy(alpha = .7f),
                        DesktopSurfaceTokens.colorTween(140),
                        label = "ws-back-bg",
                    )
                    val backBorder by animateColorAsState(
                        if (backHovered) DesktopSurfaceTokens.StrongNeutralBorder else Color.Transparent,
                        DesktopSurfaceTokens.colorTween(140),
                        label = "ws-back-bd",
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(backBg)
                            .border(1.dp, backBorder, RoundedCornerShape(999.dp))
                            .desktopInteractive(
                                interactionSource = backInteraction,
                                enabled = !state.isSaving,
                                pressScale = .95f,
                                onClick = vm::backToDirectory,
                            )
                            .padding(horizontal = 10.dp, vertical = 4.5.dp)
                            .testTag("workspace-back"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "← 返回工作区",
                            style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                            color = if (backHovered) palette.ink else palette.muted,
                            maxLines = 1,
                        )
                    }

                    // 类型与归档状态胶囊（正常态不标“进行中”，归档态明确标“归档课程 / 归档项目”）
                    val badgeLabel = when {
                        archived && space.kind == WorkspaceKind.COURSE -> "归档课程"
                        archived -> "归档项目"
                        else -> workspaceKindLabel(space.kind)
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(kindAccent.copy(alpha = .10f))
                            .padding(horizontal = 9.5.dp, vertical = 4.dp)
                            .semantics(mergeDescendants = true) {}
                            .then(if (archived) Modifier.testTag("overview-archived") else Modifier),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        WorkspaceVectorIcon(
                            kind = if (space.kind == WorkspaceKind.COURSE) WorkspaceIconKind.COURSE else WorkspaceIconKind.PROJECT,
                            color = kindAccent,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = badgeLabel,
                            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            color = if (archived) palette.muted else kindAccent,
                            maxLines = 1,
                        )
                    }

                    // 项目的所属课程快捷跳转胶囊（W-H05：PRIVATE 私人课程时不显示该胶囊）
                    if (space.kind == WorkspaceKind.PROJECT && space.courseRelationState != CourseRelationState.PRIVATE) {
                        val course = state.linkedCourse
                        if (course != null) {
                            val courseInteraction = remember { MutableInteractionSource() }
                            val courseHovered by courseInteraction.collectIsHoveredAsState()
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (courseHovered) palette.primarySoft else DesktopSurfaceTokens.SubCardBg)
                                    .border(
                                        1.dp,
                                        if (courseHovered) palette.primaryBorder else DesktopSurfaceTokens.NeutralBorder,
                                        RoundedCornerShape(999.dp),
                                    )
                                    .desktopInteractive(
                                        interactionSource = courseInteraction,
                                        pressScale = .96f,
                                        onClick = { vm.openWorkspace(course.id) },
                                    )
                                    .padding(horizontal = 10.dp, vertical = 4.dp)
                                    .testTag("workspace-linked-course-chip"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                WorkspaceVectorIcon(
                                    kind = WorkspaceIconKind.COURSE,
                                    color = if (courseHovered) palette.primary else palette.muted,
                                    modifier = Modifier.size(11.5.dp),
                                )
                                Text(
                                    text = course.name + if (course.status == WorkspaceStatus.ARCHIVED) " · 已归档" else "",
                                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (courseHovered) palette.primary else palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "↗",
                                    style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (courseHovered) palette.primary else palette.subtle,
                                )
                            }
                        } else if (space.linkedCourseId != null) {
                            DesktopPillButton(
                                text = "关联课程暂不可读 · 重试",
                                tone = DesktopPillTone.GHOST,
                                padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                onClick = onRefresh,
                            )
                        }
                    }

                    WorkspaceSyncBadge(workspaceId = space.id, syncState = space.syncState)
                }

                // 右侧动作组（无重复按钮）
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (accountSpace && accountHost != null) {
                        AccountSyncStatusPill(host = accountHost, onOpenSettings = onOpenSettings)
                    }

                    DesktopPillButton(
                        text = "刷新",
                        tone = DesktopPillTone.GHOST,
                        enabled = !isRefreshing && !state.isSaving,
                        onClick = onRefresh,
                        padding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("workspace-refresh"),
                        leading = {
                            WorkspaceVectorIcon(
                                kind = WorkspaceIconKind.REFRESH,
                                color = palette.muted,
                                modifier = Modifier.size(12.5.dp),
                            )
                        },
                    )

                    if (canRestore) {
                        DesktopPillButton(
                            text = if (state.isSaving) "正在恢复…" else "恢复工作区",
                            tone = DesktopPillTone.PRIMARY,
                            enabled = !state.isSaving,
                            onClick = { vm.restoreWorkspace(space.id) },
                            modifier = Modifier.testTag("workspace-restore-btn"),
                            leading = {
                                WorkspaceVectorIcon(
                                    kind = WorkspaceIconKind.RESTORE,
                                    color = Color.White,
                                    modifier = Modifier.size(12.5.dp),
                                )
                            },
                        )
                    } else if (canUpdate) {
                        DesktopPillButton(
                            text = "编辑工作区",
                            tone = DesktopPillTone.SECONDARY,
                            enabled = !state.isSaving,
                            onClick = { vm.beginEdit(space.id) },
                            modifier = Modifier.testTag("workspace-edit-btn"),
                            leading = {
                                WorkspaceVectorIcon(
                                    kind = WorkspaceIconKind.EDIT,
                                    color = palette.ink,
                                    modifier = Modifier.size(12.5.dp),
                                )
                            },
                        )
                    }

                    if (overflowActions.isNotEmpty()) {
                        WorkspaceOverflowMenuAnchor(actions = overflowActions)
                    }
                }
            }

            // 第二行：大标题
            Text(
                text = space.name,
                style = TextStyle(
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-.25).sp,
                ),
                color = if (archived) palette.ink.copy(alpha = .76f) else palette.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("workspace-detail-title"),
            )

            // 第三行（按需）：工作区说明（有才显，超长可折叠并在展开态具备限高滚动，绝不挤出页面核心控件）
            val desc = space.description?.takeIf { it.isNotBlank() }
            if (desc != null) {
                val isMultiLineLong = desc.lines().size > 3 || desc.length > 140
                val descScroll = rememberScrollState()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        modifier = if (descriptionExpanded && isMultiLineLong) {
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 148.dp)
                                .testTag("workspace-description-scroll")
                                .verticalScroll(descScroll)
                        } else {
                            Modifier.fillMaxWidth()
                        },
                    ) {
                        Text(
                            text = desc,
                            style = TextStyle(fontSize = 13.sp, lineHeight = 20.sp),
                            color = palette.muted,
                            maxLines = if (descriptionExpanded || !isMultiLineLong) Int.MAX_VALUE else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (isMultiLineLong) {
                        DesktopPillButton(
                            text = if (descriptionExpanded) "收起说明" else "展开完整说明",
                            tone = DesktopPillTone.GHOST,
                            padding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                            onClick = { descriptionExpanded = !descriptionExpanded },
                            modifier = Modifier.testTag("workspace-description-toggle"),
                        )
                    }
                }
            }

            // 第四行（按需 W-H04）：仅为共享项目时显现的成员栏（标注组长 + 右侧管理入口）
            if (isSharedProject) {
                val displayMembers = remember(space, actorId, members) {
                    resolveSharedCardMembers(space, actorId, members)
                }
                DesktopSubSurface(
                    modifier = Modifier.fillMaxWidth().testTag("workspace-shared-member-bar"),
                    backgroundColor = DesktopSurfaceTokens.SubCardBg.copy(alpha = .85f),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        FlowRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            displayMembers.take(6).forEach { (memberName, isLeader) ->
                                WorkspaceMemberAvatarChip(name = memberName, isLeader = isLeader)
                            }
                            if (displayMembers.size > 6) {
                                Text(
                                    text = "等 ${displayMembers.size} 人",
                                    style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                                    color = palette.muted,
                                    modifier = Modifier.align(Alignment.CenterVertically),
                                )
                            }
                        }

                        DesktopPillButton(
                            text = "成员与邀请 →",
                            tone = DesktopPillTone.SOFT,
                            padding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
                            onClick = onOpenMembers,
                            modifier = Modifier.testTag("workspace-open-members"),
                        )
                    }
                }
            }

            // 第五行（按需 W-H07 / W-G06）：同步冲突/错误横幅
            space.issue?.let { issue ->
                val reason = when (issue.code) {
                    "VERSION_CONFLICT" -> "服务器版本已变化"
                    "FORBIDDEN" -> "当前权限不足"
                    "MEMBERSHIP_REVOKED" -> "正在重新核对权限"
                    "WORKSPACE_NAME_CONFLICT" -> "名称已被占用"
                    "VALIDATION_FAILED" -> "请检查输入或关联课程"
                    "WORKSPACE_ARCHIVED" -> "服务器已归档此工作区"
                    "DEPENDENCY_UNSATISFIED" -> "等待前置操作成功"
                    else -> "尚未收到成功确认"
                }
                WorkspaceAlertBanner(
                    message = "$reason，本地修改已保留。",
                    actionLabel = if (issue.canCorrect) "比较并修正" else null,
                    onAction = if (issue.canCorrect) ({ vm.beginEdit(space.id, correct = true) }) else null,
                    isError = true,
                )
            }
            state.actionError?.let { msg ->
                WorkspaceAlertBanner(
                    message = msg,
                    actionLabel = "知道了",
                    onAction = vm::clearActionError,
                    isError = true,
                )
            }
            state.loadError?.let { msg ->
                WorkspaceAlertBanner(
                    message = msg,
                    actionLabel = "重试",
                    onAction = vm::refresh,
                    isError = true,
                )
            }
        }
    }
}

// ==================== 面板 2：左下进度汇总与任务列表/看板面板 ====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkspaceTasksPanelBody(
    space: Workspace,
    archived: Boolean,
    isSharedProject: Boolean,
    canCreateTask: Boolean,
    overviewState: WorkspaceOverviewUiState,
    overviewViewModel: WorkspaceOverviewViewModel?,
    actions: WorkspaceActions?,
    viewMode: WorkspaceTaskViewMode,
    onViewModeChange: (WorkspaceTaskViewMode) -> Unit,
    savedTaskId: String?,
    onDismissSavedTask: () -> Unit,
    onCreateTaskClick: () -> Unit,
    onOpenRecord: ((LocalRecordTarget) -> Unit)?,
    scrollState: ScrollState?,
) {
    val palette = currentKaiXuPalette
    var showAllTasks by rememberSaveable(space.id) { mutableStateOf(false) }
    val data = overviewState.overview?.takeIf { it.workspaceId == space.id }

    val sessionsByTask = remember(data?.workSessions) {
        data?.workSessions.orEmpty().filter { it.status != WorkSessionStatus.CANCELLED }.groupBy { it.taskId }
    }

    Box(Modifier.fillMaxSize().testTag("workspace-overview")) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (scrollState != null) Modifier.fillMaxHeight().verticalScroll(scrollState).testTag("workspace-tasks-scroll") else Modifier)
                .padding(horizontal = 22.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (overviewState.loadError != null) {
                WorkspaceAlertBanner(
                    message = overviewState.loadError.orEmpty(),
                    actionLabel = "重试概览",
                    onAction = { overviewViewModel?.refresh(space.id) },
                )
            }

            if (savedTaskId != null && onOpenRecord != null) {
                SavedTaskLink(savedTaskId, { onOpenRecord(LocalRecordTarget(RecordKind.TASK, it)) }, onDismissSavedTask)
            }
            actions?.error?.let { WorkspaceAlertBanner(message = it, isError = true) }
            if (archived) Text("工作区已归档，可在日历中调整或取消本人的工作时段。", color = palette.muted, fontSize = 12.sp)
            if (data != null && data.allTaskCount > 0 && actions != null && onOpenRecord != null) {
                WorkspaceExecutionPanel(space.name, data, actions.editable, actions.plan, actions.manage, onOpenRecord)
            } else if (data != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    WorkspaceInlineMetric("未完成", data.incompleteTaskCount, palette.primary)
                    WorkspaceInlineMetric("已完成", data.completedTaskCount, palette.muted)
                    WorkspaceInlineMetric("近期截止", data.upcomingTasks.size, palette.muted)
                }
            }
            // 4.2 任务标题栏：[列表 | 看板] + 展开切换 + 唯一 [+ 新建任务]
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "任务",
                        style = TextStyle(fontSize = 15.5.sp, fontWeight = FontWeight.Bold),
                        color = palette.ink,
                    )
                    WorkspaceSegmentedTrack(
                        options = listOf(
                            WorkspaceSegmentOption(
                                value = WorkspaceTaskViewMode.LIST,
                                label = "列表",
                                tag = "overview-task-mode-LIST",
                            ),
                            WorkspaceSegmentOption(
                                value = WorkspaceTaskViewMode.KANBAN,
                                label = "看板",
                                tag = "overview-task-mode-KANBAN",
                            ),
                        ),
                        selected = viewMode,
                        onSelect = onViewModeChange,
                        compact = true,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (viewMode == WorkspaceTaskViewMode.LIST && (data?.tasks?.size ?: 0) > 4) {
                        DesktopPillButton(
                            text = if (showAllTasks) "收起任务" else "全部任务 (${data?.tasks?.size ?: 0})",
                            tone = DesktopPillTone.GHOST,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                            onClick = { showAllTasks = !showAllTasks },
                        )
                    }
                    if (canCreateTask) {
                        DesktopPillButton(
                            text = "新建任务",
                            tone = DesktopPillTone.SOFT,
                            padding = PaddingValues(horizontal = 12.dp, vertical = 5.5.dp),
                            onClick = onCreateTaskClick,
                            modifier = Modifier.testTag("overview-create-task"),
                            leading = {
                                WorkspaceVectorIcon(
                                    kind = WorkspaceIconKind.PLUS,
                                    color = palette.primary,
                                    modifier = Modifier.size(11.5.dp),
                                )
                            },
                        )
                    }
                }
            }

            // 筛选栏（看板态自动收起状态筛选行，仅保留截止筛选）
            if (overviewViewModel != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AnimatedVisibility(
                        visible = viewMode == WorkspaceTaskViewMode.LIST,
                        enter = fadeIn(tween(140)) + expandVertically(tween(140)),
                        exit = fadeOut(tween(110)) + shrinkVertically(tween(110)),
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                null to "全部状态",
                                TaskStatus.TODO to "待办",
                                TaskStatus.IN_PROGRESS to "进行中",
                                TaskStatus.COMPLETED to "已完成",
                            ).forEach { (status, label) ->
                                WorkspaceFilterChipPill(
                                    label = label,
                                    selected = overviewState.statusFilter == status,
                                    onClick = { overviewViewModel.onStatusFilterChanged(status) },
                                    modifier = Modifier.testTag("overview-status-${status?.name ?: "ALL"}"),
                                )
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            WorkspaceDeadlineFilter.ALL to "全部截止",
                            WorkspaceDeadlineFilter.OVERDUE to "已过截止",
                            WorkspaceDeadlineFilter.NEXT_SEVEN_DAYS to "近七天",
                            WorkspaceDeadlineFilter.NO_DEADLINE to "无截止",
                        ).forEach { (filter, label) ->
                            WorkspaceFilterChipPill(
                                label = label,
                                selected = overviewState.deadlineFilter == filter,
                                onClick = { overviewViewModel.onDeadlineFilterChanged(filter) },
                                modifier = Modifier.testTag("overview-deadline-${filter.name}"),
                            )
                        }
                    }
                }
            }

            // 任务内容体：列表模式 vs 三列看板模式
            if (data != null) {
                AnimatedContent(
                    targetState = viewMode,
                    transitionSpec = {
                        fadeIn(tween(160)).togetherWith(fadeOut(tween(120)))
                    },
                    label = "workspace-tasks-view-switch",
                ) { activeMode ->
                    when (activeMode) {
                        WorkspaceTaskViewMode.LIST -> {
                            val ordered = remember(data.tasks) {
                                data.tasks.sortedBy { it.status == TaskStatus.COMPLETED }
                            }
                            val shown = if (showAllTasks) ordered else ordered.take(4)
                            if (shown.isEmpty()) {
                                WorkspaceSectionEmptyHint("没有符合条件的任务")
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    shown.forEach { task ->
                                        WorkspaceTaskRowCard(
                                            task = task,
                                            data = data,
                                            sessions = sessionsByTask[task.id].orEmpty(),
                                            actions = actions,
                                            isSharedProject = isSharedProject,
                                            onClick = {
                                                onOpenRecord?.invoke(LocalRecordTarget(RecordKind.TASK, task.id))
                                            },
                                        )
                                    }
                                    if (!showAllTasks && ordered.size > 4) {
                                        Text(
                                            text = "显示 ${shown.size} / ${ordered.size} 项",
                                            style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                                            color = palette.subtle,
                                            modifier = Modifier.padding(top = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                        WorkspaceTaskViewMode.KANBAN -> {
                            WorkspaceKanbanBoard(
                                tasks = data.tasks,
                                data = data,
                                sessionsByTask = sessionsByTask,
                                actions = actions,
                                isSharedProject = isSharedProject,
                                onOpenTask = { task ->
                                    onOpenRecord?.invoke(LocalRecordTarget(RecordKind.TASK, task.id))
                                },
                            )
                        }
                    }
                }
            } else if (!overviewState.isLoading && overviewState.loadError == null) {
                WorkspaceSectionEmptyHint("暂无任务")
            }
        }

        if (scrollState != null) {
            WorkspaceVerticalScrollbar(scrollState, Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
private fun WorkspaceInlineMetric(
    label: String,
    count: Int,
    valueColor: Color,
    highlight: Boolean = false,
) {
    val palette = currentKaiXuPalette
    Row(
        modifier = if (highlight) {
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(palette.liveTint)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        } else {
            Modifier
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
            color = if (highlight) palette.liveAccent else palette.muted,
        )
        Text(
            text = count.toString(),
            style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            color = valueColor,
        )
    }
}

@Composable
private fun WorkspaceTaskRowCard(
    task: Task,
    data: WorkspaceOverview,
    sessions: List<WorkSession>,
    actions: WorkspaceActions?,
    isSharedProject: Boolean,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val completed = task.status == TaskStatus.COMPLETED
    val fx = rememberWorkspacePointerFx()
    val shape = RoundedCornerShape(11.dp)
    val hovered = fx.isHovered

    val bg by animateColorAsState(
        if (hovered) DesktopSurfaceTokens.SubCardHoverBg else DesktopSurfaceTokens.SubCardBg.copy(alpha = .72f),
        DesktopSurfaceTokens.colorTween(140),
        label = "ws-task-bg-${task.id}",
    )
    val border by animateColorAsState(
        if (hovered) palette.primaryBorder else DesktopSurfaceTokens.SubCardBorder,
        DesktopSurfaceTokens.colorTween(140),
        label = "ws-task-bd-${task.id}",
    )

    val (deadlineLabel, isOverdue) = remember(task.deadlineDate, task.deadlineAt, completed, data.execution.nowMillis) {
        formatWorkspaceTaskDeadline(task, completed, data.execution.nowMillis)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .desktopInteractive(fx.interaction, role = Role.Button, pressScale = .992f, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 10.5.dp)
            .testTag("overview-task-${task.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DesktopRecordGlyph(
            kind = DesktopRecordGlyphKind.TASK_DIAMOND,
            color = when (task.status) {
                TaskStatus.COMPLETED -> palette.subtle
                TaskStatus.IN_PROGRESS -> palette.primary
                TaskStatus.TODO -> palette.muted
            },
            filled = task.status != TaskStatus.TODO,
            modifier = Modifier.size(9.5.dp),
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = task.title,
                style = TextStyle(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    textDecoration = if (completed) TextDecoration.LineThrough else TextDecoration.None,
                ),
                color = if (completed) palette.muted else palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            // 次要元数据信号行（仅渲染有值项，零噪音）
            val metaParts = buildList {
                when (task.priority) {
                    TaskPriority.HIGH, TaskPriority.URGENT -> add("高优先级" to palette.liveAccent)
                    TaskPriority.LOW -> add("低优先级" to palette.subtle)
                    TaskPriority.NORMAL -> Unit
                }
                val est = task.estimatedMinutes?.takeIf { it > 0 }
                if (est != null) {
                    add("预计 ${formatMinutesShort(est)}" to palette.muted)
                }
                if (isSharedProject && !task.assigneeUserId.isNullOrBlank()) {
                    add("负责人 ${task.assigneeUserId!!.take(8)}" to palette.sharedAccent)
                }
                if (deadlineLabel != null) {
                    add(deadlineLabel to if (isOverdue) palette.liveAccent else palette.muted)
                }
            }
            if (metaParts.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    metaParts.forEachIndexed { idx, (label, color) ->
                        if (idx > 0) {
                            Text("·", style = TextStyle(fontSize = 11.sp), color = palette.subtle)
                        }
                        Text(
                            text = label,
                            style = TextStyle(
                                fontSize = 11.5.sp,
                                fontWeight = if (color == palette.liveAccent) FontWeight.SemiBold else FontWeight.Normal,
                                fontFeatureSettings = "tnum",
                            ),
                            color = color,
                            maxLines = 1,
                        )
                    }
                }
            }
            TaskScheduleActions(task, data, sessions, actions)
        }

        val statusText = when (task.status) {
            TaskStatus.TODO -> "待办"
            TaskStatus.IN_PROGRESS -> "进行中"
            TaskStatus.COMPLETED -> "已完成"
        }
        val statusColor = when (task.status) {
            TaskStatus.IN_PROGRESS -> palette.primary
            TaskStatus.COMPLETED -> palette.subtle
            TaskStatus.TODO -> palette.muted
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (task.status == TaskStatus.IN_PROGRESS) palette.primarySoft else Color.White)
                .border(
                    1.dp,
                    if (task.status == TaskStatus.IN_PROGRESS) palette.primaryBorder else DesktopSurfaceTokens.NeutralBorder,
                    RoundedCornerShape(999.dp),
                )
                .padding(horizontal = 8.5.dp, vertical = 3.dp),
        ) {
            Text(
                text = statusText,
                style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                color = statusColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun WorkspaceKanbanBoard(
    tasks: List<Task>,
    data: WorkspaceOverview,
    sessionsByTask: Map<String?, List<WorkSession>>,
    actions: WorkspaceActions?,
    isSharedProject: Boolean,
    onOpenTask: (Task) -> Unit,
) {
    val palette = currentKaiXuPalette
    val columns = remember(tasks) {
        listOf(
            Triple(TaskStatus.TODO, "待办", tasks.filter { it.status == TaskStatus.TODO }),
            Triple(TaskStatus.IN_PROGRESS, "进行中", tasks.filter { it.status == TaskStatus.IN_PROGRESS }),
            Triple(TaskStatus.COMPLETED, "已完成", tasks.filter { it.status == TaskStatus.COMPLETED }),
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth().testTag("workspace-kanban-board"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        columns.forEach { (status, title, colTasks) ->
            val accent = when (status) {
                TaskStatus.IN_PROGRESS -> palette.primary
                TaskStatus.COMPLETED -> palette.subtle
                TaskStatus.TODO -> palette.muted
            }
            DesktopSubSurface(
                modifier = Modifier.weight(1f).heightIn(min = 220.dp),
                backgroundColor = DesktopSurfaceTokens.SubCardBg.copy(alpha = .78f),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(Modifier.size(6.dp).background(accent, CircleShape))
                            Text(
                                text = title,
                                style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
                                color = palette.ink,
                            )
                        }
                        Text(
                            text = colTasks.size.toString(),
                            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                            color = accent,
                        )
                    }

                    if (colTasks.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "无",
                                style = TextStyle(fontSize = 11.5.sp),
                                color = palette.subtle,
                            )
                        }
                    } else {
                        colTasks.forEach { task ->
                            WorkspaceKanbanCard(
                                task = task,
                                data = data,
                                sessions = sessionsByTask[task.id].orEmpty(),
                                actions = actions,
                                isSharedProject = isSharedProject,
                                onClick = { onOpenTask(task) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceKanbanCard(
    task: Task,
    data: WorkspaceOverview,
    sessions: List<WorkSession>,
    actions: WorkspaceActions?,
    isSharedProject: Boolean,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val completed = task.status == TaskStatus.COMPLETED
    val fx = rememberWorkspacePointerFx()
    val shape = RoundedCornerShape(10.dp)
    val (deadlineLabel, isOverdue) = remember(task.deadlineDate, task.deadlineAt, completed, data.execution.nowMillis) {
        formatWorkspaceTaskDeadline(task, completed, data.execution.nowMillis)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .workspaceHoverLift(fx, shape, palette.primary, lift = 1.5.dp, hoverElevation = 6.dp, pressScale = .985f)
            .clip(shape)
            .background(Color.White)
            .border(
                1.dp,
                if (fx.isHovered) palette.primaryBorder else DesktopSurfaceTokens.NeutralBorder,
                shape,
            )
            .desktopInteractive(fx.interaction, role = Role.Button, pressScale = 1f, onClick = onClick)
            .padding(11.dp)
            .testTag("overview-task-${task.id}"),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(
            text = task.title,
            style = TextStyle(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 18.sp,
                textDecoration = if (completed) TextDecoration.LineThrough else TextDecoration.None,
            ),
            color = if (completed) palette.muted else palette.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        val tags = buildList {
            if (task.priority == TaskPriority.HIGH || task.priority == TaskPriority.URGENT) {
                add("高" to palette.liveAccent)
            } else if (task.priority == TaskPriority.LOW) {
                add("低" to palette.subtle)
            }
            task.estimatedMinutes?.takeIf { it > 0 }?.let { add(formatMinutesShort(it) to palette.muted) }
            if (isSharedProject && !task.assigneeUserId.isNullOrBlank()) {
                add(task.assigneeUserId!!.take(6) to palette.sharedAccent)
            }
            if (deadlineLabel != null) {
                add(deadlineLabel to if (isOverdue) palette.liveAccent else palette.muted)
            }
        }
        if (tags.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                tags.forEach { (txt, color) ->
                    Text(
                        text = txt,
                        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                        color = color,
                        maxLines = 1,
                    )
                }
            }
        }
        TaskScheduleActions(task, data, sessions, actions)
    }
}

// ==================== 面板 3 默认态：关联项目 + 近期日程与时段 + 资料摘要 ====================

private sealed interface WorkspaceTimelineItem {
    val startsAt: Long
    val sortKey: String

    data class EventItem(
        val event: FixedEvent,
        val occurrence: ScheduleOccurrence?,
    ) : WorkspaceTimelineItem {
        override val startsAt: Long get() = event.startsAt
        override val sortKey: String get() = occurrence?.key ?: event.id
    }

    data class SessionItem(
        val session: WorkSession,
        val resolvedTitle: String,
    ) : WorkspaceTimelineItem {
        override val startsAt: Long get() = session.startsAt
        override val sortKey: String get() = session.id
    }
}

@Composable
private fun WorkspaceRightOverviewColumn(
    space: Workspace,
    state: WorkspaceUiState,
    vm: WorkspaceViewModel,
    archived: Boolean,
    overview: WorkspaceOverview?,
    tools: WorkspaceTools?,
    actions: WorkspaceActions?,
    canCreateEvent: Boolean,
    onCreateEventClick: () -> Unit,
    onOpenSchedule: (() -> Unit)?,
    onOpenRecord: ((LocalRecordTarget) -> Unit)?,
    resourcesContent: (@Composable (Workspace, Boolean, Int, () -> Unit) -> Unit)?,
    refreshSeq: Int,
    onOpenAllResources: () -> Unit,
    scrollState: ScrollState?,
) {
    val palette = currentKaiXuPalette

    var includeCancelled by rememberSaveable(space.id) { mutableStateOf(false) }
    val cancelled = overview?.workSessions.orEmpty().count { it.status == WorkSessionStatus.CANCELLED }
    val timelineItems = remember(overview, includeCancelled) {
        if (overview == null) emptyList()
        else {
            val occMap = overview.recurringOccurrences.associateBy { it.eventId to it.startsAt }
            val events = overview.fixedEvents.map { ev ->
                WorkspaceTimelineItem.EventItem(ev, occMap[ev.id to ev.startsAt])
            }
            val sessions = overview.workSessions.filter { includeCancelled || it.status != WorkSessionStatus.CANCELLED }.map { ws ->
                val title = ws.taskId?.let { overview.sessionTaskTitles[it] }
                    ?: ws.note?.takeIf { it.isNotBlank() }
                    ?: "工作时段"
                WorkspaceTimelineItem.SessionItem(ws, title)
            }
            (events + sessions).sortedWith(compareBy({ it.startsAt }, { it.sortKey }))
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (scrollState != null) {
                        Modifier
                            .fillMaxHeight()
                            .testTag("workspace-detail-scroll")
                            .verticalScroll(scrollState)
                    } else {
                        Modifier
                    },
                )
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            WorkspaceProfile(space, tools, onEdit = { vm.beginEdit(space.id) })
            // 4.4 关联项目区块（仅课程工作区显示）
            if (space.kind == WorkspaceKind.COURSE) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (state.relatedProjects.isEmpty()) "关联项目" else "关联项目 · ${state.relatedProjects.size}",
                            style = TextStyle(fontSize = 14.5.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                            color = palette.ink,
                        )
                        if (!archived) {
                            DesktopPillButton(
                                text = "创建关联项目",
                                tone = DesktopPillTone.SOFT,
                                enabled = !state.isSaving,
                                padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp),
                                onClick = { vm.beginCreate(space.id) },
                                leading = {
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.PLUS,
                                        color = palette.primary,
                                        modifier = Modifier.size(11.dp),
                                    )
                                },
                            )
                        }
                    }

                    if (state.relatedProjects.isEmpty()) {
                        WorkspaceSectionEmptyHint("暂无关联项目")
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            state.relatedProjects.forEach { project ->
                                val fx = rememberWorkspacePointerFx()
                                val projArchived = project.status == WorkspaceStatus.ARCHIVED
                                val shape = RoundedCornerShape(10.dp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(shape)
                                        .background(if (fx.isHovered) DesktopSurfaceTokens.SubCardHoverBg else DesktopSurfaceTokens.SubCardBg)
                                        .border(
                                            1.dp,
                                            if (fx.isHovered) palette.primaryBorder else DesktopSurfaceTokens.SubCardBorder,
                                            shape,
                                        )
                                        .desktopInteractive(fx.interaction, pressScale = .985f) {
                                            vm.openWorkspace(project.id)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 9.5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.PROJECT,
                                        color = if (projArchived) palette.subtle else palette.primary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = project.name,
                                        style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                        color = if (projArchived) palette.muted else palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (projArchived) {
                                        Text(
                                            text = "已归档",
                                            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                            color = palette.subtle,
                                        )
                                    } else if (project.visibility == "SHARED") {
                                        Text(
                                            text = "共享",
                                            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                            color = palette.sharedAccent,
                                        )
                                    }
                                    Text("↗", style = TextStyle(fontSize = 11.sp), color = palette.subtle)
                                }
                            }
                        }
                    }
                }
                DesktopHairlineDivider()
            }

            // 4.3 执行时间板块：固定事件与本人工作时段（无冗余说明废话）
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "近期日程",
                        style = TextStyle(fontSize = 14.5.sp, fontWeight = FontWeight.Bold),
                        color = palette.ink,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (onOpenSchedule != null) {
                            DesktopPillButton(
                                text = "日程 ↗",
                                tone = DesktopPillTone.GHOST,
                                padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                onClick = onOpenSchedule,
                                modifier = Modifier.testTag("overview-open-schedule"),
                            )
                        }
                        if (canCreateEvent) {
                            DesktopPillButton(
                                text = "新建",
                                tone = DesktopPillTone.SOFT,
                                padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp),
                                onClick = onCreateEventClick,
                                modifier = Modifier.testTag("overview-create-event"),
                                leading = {
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.PLUS,
                                        color = palette.primary,
                                        modifier = Modifier.size(11.dp),
                                    )
                                },
                            )
                        }
                    }
                }

            if (cancelled > 0) DesktopPillButton(
                if (includeCancelled) "收起已取消" else "查看已取消 $cancelled 段",
                { includeCancelled = !includeCancelled }, Modifier.testTag("overview-toggle-cancelled"),
                tone = DesktopPillTone.GHOST)
                if (overview != null && timelineItems.isEmpty()) {
                    WorkspaceSectionEmptyHint("暂无相关日程")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        timelineItems.forEach { item ->
                            when (item) {
                                is WorkspaceTimelineItem.EventItem -> {
                                    val ev = item.event
                                    val occ = item.occurrence
                                    val fx = rememberWorkspacePointerFx()
                                    val tag = if (occ == null) "overview-event-${ev.id}" else "overview-event-${occ.key}"
                                    val shape = RoundedCornerShape(10.dp)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(shape)
                                            .background(if (fx.isHovered) DesktopSurfaceTokens.SubCardHoverBg else DesktopSurfaceTokens.SubCardBg)
                                            .border(
                                                1.dp,
                                                if (fx.isHovered) palette.fixedAccent.copy(alpha = .35f) else DesktopSurfaceTokens.SubCardBorder,
                                                shape,
                                            )
                                            .desktopInteractive(fx.interaction, pressScale = .988f) {
                                                if (occ != null && occ.seriesId != null && occ.originalDate != null) {
                                                    onOpenRecord?.invoke(
                                                        LocalRecordTarget(RecordKind.EVENT, occ.seriesId!!, occ.originalDate),
                                                    )
                                                } else {
                                                    onOpenRecord?.invoke(LocalRecordTarget(RecordKind.EVENT, ev.id))
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 9.5.dp)
                                            .testTag(tag),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                                    ) {
                                        DesktopRecordGlyph(
                                            kind = DesktopRecordGlyphKind.EVENT_DOT,
                                            color = palette.fixedAccent,
                                            modifier = Modifier.size(8.dp),
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = ev.title,
                                                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                                color = palette.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    text = formatTimeInterval(ev.startsAt, ev.endsAt),
                                                    style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                                                    color = palette.muted,
                                                    maxLines = 1,
                                                )
                                                val loc = ev.description?.trim()?.takeIf { it.isNotEmpty() }
                                                if (loc != null) {
                                                    Text("·", style = TextStyle(fontSize = 11.sp), color = palette.subtle)
                                                    Text(
                                                        text = loc,
                                                        style = TextStyle(fontSize = 11.5.sp),
                                                        color = palette.muted,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                is WorkspaceTimelineItem.SessionItem -> {
                                    val ws = item.session
                                val highlight = overview?.execution?.needsReview(ws) == true
                                    val fx = rememberWorkspacePointerFx()
                                    val shape = RoundedCornerShape(10.dp)
                                    val statusLabel = when (ws.status) {
                                        WorkSessionStatus.PLANNED -> "已安排"
                                        WorkSessionStatus.COMPLETED -> "已完成"
                                        WorkSessionStatus.CANCELLED -> "已取消"
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(shape)
                                            .background(if (fx.isHovered) DesktopSurfaceTokens.SubCardHoverBg else DesktopSurfaceTokens.SubCardBg)
                                            .border(
                                                1.dp,
                                        if (highlight) palette.liveAccent else if (fx.isHovered) palette.sessionAccent.copy(alpha = .35f) else DesktopSurfaceTokens.SubCardBorder,
                                                shape,
                                            )
                                            .desktopInteractive(fx.interaction, pressScale = .988f) {
                                                onOpenRecord?.invoke(LocalRecordTarget(RecordKind.SESSION, ws.id))
                                            }
                                            .padding(horizontal = 12.dp, vertical = 9.5.dp)
                                            .testTag("overview-session-${ws.id}"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                                    ) {
                                        DesktopRecordGlyph(
                                            kind = DesktopRecordGlyphKind.SESSION_PILL,
                                            color = if (ws.status == WorkSessionStatus.CANCELLED) palette.subtle else palette.sessionAccent,
                                            modifier = Modifier.size(width = 11.dp, height = 8.dp),
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = item.resolvedTitle,
                                                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                                color = if (ws.status == WorkSessionStatus.CANCELLED) palette.muted else palette.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = formatTimeInterval(ws.startsAt, ws.endsAt),
                                                style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                                                color = palette.muted,
                                                maxLines = 1,
                                            )
                                        val days = dayOf(ws.endsAt).toEpochDay() - dayOf(ws.startsAt).toEpochDay()
                                        if (days > 0) Text(if (days == 1L) "次日" else "+$days 天",
                                            fontSize = 11.sp, color = palette.primary)
                                        ws.note?.let { Text(it, fontSize = 11.sp, color = palette.muted, maxLines = 2) }
                                        if (highlight) Text(overview?.execution?.reason(ws).orEmpty(), color = palette.liveAccent, fontSize = 11.sp)
                                        }
                                        Text(
                                            text = statusLabel,
                                            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                            color = when (ws.status) {
                                                WorkSessionStatus.PLANNED -> palette.sessionAccent
                                                WorkSessionStatus.COMPLETED -> palette.muted
                                                WorkSessionStatus.CANCELLED -> palette.subtle
                                            },
                                            maxLines = 1,
                                        )
                                    if (!archived && actions != null) DesktopPillButton(
                                        if (highlight) "处理" else "管理", { actions.manage(SessionRequest(ws)) },
                                        Modifier.testTag("overview-manage-"+ws.id),
                                        tone = if (highlight) DesktopPillTone.SOFT else DesktopPillTone.GHOST,
                                        padding = PaddingValues(8.dp, 4.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4.5 工作区资料摘要（W-R01）
            if (resourcesContent != null) {
                DesktopHairlineDivider()
                resourcesContent(space, true, refreshSeq, onOpenAllResources)
            }
        }

        if (scrollState != null) {
            WorkspaceVerticalScrollbar(scrollState, Modifier.align(Alignment.CenterEnd))
        }
    }
}

// ==================== 面板 3 二级视图 B：共享项目成员与邀请管理（W-M02~06） ====================

@Composable
private fun WorkspaceMembersDrillDownPanel(
    space: Workspace,
    archived: Boolean,
    isOwner: Boolean,
    actorId: String?,
    members: List<WorkspaceMemberItem>,
    invitations: List<WorkspaceInvitationItem>,
    latestIssuedInvite: WorkspaceInvitationItem?,
    loading: Boolean,
    busy: Boolean,
    errorMessage: String?,
    onlineAvailable: Boolean,
    onBack: () -> Unit,
    onIssueInvite: () -> Unit,
    onRevokeInvite: (String) -> Unit,
    onRequestRemoveMember: (WorkspaceMemberItem) -> Unit,
) {
    val palette = currentKaiXuPalette
    var copiedToken by remember(latestIssuedInvite?.issuedToken) { mutableStateOf(false) }
    val scroll = rememberScrollState()

    val effectiveMembers = remember(space, actorId, members) {
        if (members.isNotEmpty()) {
            members.sortedByDescending { it.role == "OWNER" }
        } else {
            resolveSharedCardMembers(space, actorId, null).mapIndexed { idx, (name, leader) ->
                WorkspaceMemberItem(
                    membershipId = "local-$idx",
                    userId = if (leader) space.ownerUserId else actorId.orEmpty(),
                    displayName = name,
                    role = if (leader) "OWNER" else "MEMBER",
                )
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            DesktopPillButton(
                text = "← 返回概览",
                tone = DesktopPillTone.GHOST,
                padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp),
                onClick = onBack,
                modifier = Modifier.testTag("workspace-members-back"),
            )
            if (isOwner && !archived && onlineAvailable) {
                DesktopPillButton(
                    text = if (busy) "生成中…" else "生成邀请码",
                    tone = DesktopPillTone.SOFT,
                    enabled = !busy,
                    padding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
                    onClick = onIssueInvite,
                    modifier = Modifier.testTag("workspace-issue-invite-btn"),
                    leading = {
                        WorkspaceVectorIcon(
                            kind = WorkspaceIconKind.KEY_INVITE,
                            color = palette.primary,
                            modifier = Modifier.size(12.dp),
                        )
                    },
                )
            }
        }

        Text(
            text = "成员与邀请 · ${effectiveMembers.size}",
            style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            color = palette.ink,
        )

        WorkspaceSlimLoadingBar(visible = loading)

        if (!errorMessage.isNullOrBlank()) {
            WorkspaceAlertBanner(message = errorMessage, isError = true)
        }

        // 新签发的单次邀请码复制区（仅首次返回时可见）
        if (!latestIssuedInvite?.issuedToken.isNullOrBlank()) {
            val tokenValue = latestIssuedInvite?.issuedToken.orEmpty()
            DesktopSubSurface(
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = palette.primarySoft.copy(alpha = .65f),
                borderColor = palette.primaryBorder,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "新生成的单次邀请码（7 天有效）",
                            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            color = palette.primary,
                        )
                        DesktopPillButton(
                            text = if (copiedToken) "已复制" else "复制",
                            tone = DesktopPillTone.PRIMARY,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 3.5.dp),
                            onClick = {
                                runCatching {
                                    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(tokenValue), null)
                                    copiedToken = true
                                }
                            },
                        )
                    }
                    Text(
                        text = tokenValue,
                        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                        color = palette.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 待接受邀请列表（仅组长且有未用邀请时显示）
        if (isOwner && invitations.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(
                    text = "待接受邀请 (${invitations.size})",
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = palette.muted,
                )
                invitations.forEach { inv ->
                    DesktopSubSurface(Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "邀请 #${inv.invitationId.take(8)}",
                                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                                    color = palette.ink,
                                )
                                if (inv.expiresAt.isNotBlank()) {
                                    Text(
                                        text = "到期 ${inv.expiresAt.take(10)}",
                                        style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum"),
                                        color = palette.subtle,
                                    )
                                }
                            }
                            DesktopPillButton(
                                text = "撤销",
                                tone = DesktopPillTone.GHOST,
                                enabled = !busy,
                                padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                onClick = { onRevokeInvite(inv.invitationId) },
                            )
                        }
                    }
                }
            }
            DesktopHairlineDivider()
        }

        // 活跃成员清单
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            effectiveMembers.forEach { member ->
                val isMemberLeader = member.role == "OWNER"
                DesktopSubSurface(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            WorkspaceMemberAvatarChip(name = member.displayName, isLeader = isMemberLeader)
                            if (!member.joinedAt.isNullOrBlank()) {
                                Text(
                                    text = member.joinedAt.take(10),
                                    style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum"),
                                    color = palette.subtle,
                                    maxLines = 1,
                                )
                            }
                        }

                        if (isOwner && !isMemberLeader && onlineAvailable) {
                            DesktopPillButton(
                                text = "移除",
                                tone = DesktopPillTone.GHOST,
                                enabled = !busy,
                                padding = PaddingValues(horizontal = 9.dp, vertical = 3.5.dp),
                                onClick = { onRequestRemoveMember(member) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun WorkspaceSectionEmptyHint(text: String) {
    val palette = currentKaiXuPalette
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(DesktopSurfaceTokens.SubCardBg.copy(alpha = .55f))
            .padding(horizontal = 14.dp, vertical = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = text,
            style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Normal),
            color = palette.subtle,
        )
    }
}

private fun formatMinutesShort(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h > 0 && m > 0 -> "${h}h ${m}m"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}

private fun formatTimeInterval(startsAt: Long, endsAt: Long): String {
    val startZoned = Instant.ofEpochMilli(startsAt).atZone(DetailZone)
    val endZoned = Instant.ofEpochMilli(endsAt).atZone(DetailZone)
    val startStr = RangeStartFmt.format(startZoned)
    val endStr = if (startZoned.toLocalDate() == endZoned.toLocalDate()) {
        RangeClockFmt.format(endZoned)
    } else {
        RangeStartFmt.format(endZoned)
    }
    return "$startStr – $endStr"
}

private fun formatWorkspaceTaskDeadline(task: Task, completed: Boolean, now: Long): Pair<String?, Boolean> {
    val today = Instant.ofEpochMilli(now).atZone(DetailZone).toLocalDate().toString()
    task.deadlineDate?.let { date ->
        val overdue = !completed && date < today
        return (if (overdue) "$date · 已逾期" else date) to overdue
    }
    task.deadlineAt?.let { millis ->
        val formatted = RangeStartFmt.format(Instant.ofEpochMilli(millis).atZone(DetailZone))
        val overdue = !completed && millis < now
        return (if (overdue) "$formatted · 已逾期" else formatted) to overdue
    }
    return null to false
}
