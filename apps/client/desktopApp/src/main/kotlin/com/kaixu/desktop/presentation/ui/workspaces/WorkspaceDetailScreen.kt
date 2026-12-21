package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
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
import com.kaixu.desktop.presentation.ui.records.FutureSessionsDialog
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.scheduling.SessionManagementDialog
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import com.kaixu.desktop.presentation.ui.scheduling.WorkSessionPlannerDialog
import com.kaixu.desktop.presentation.ui.scheduling.dayOf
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
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private val DetailSplitThreshold = 860.dp
private val DetailZone = ZoneId.of("Asia/Shanghai")
private val RangeStartFmt = DateTimeFormatter.ofPattern("MM/dd HH:mm")
private val RangeClockFmt = DateTimeFormatter.ofPattern("HH:mm")

internal enum class WorkspaceTaskViewMode { LIST, KANBAN }

internal enum class WorkspaceRightSubView {
    OVERVIEW,
    RESOURCES,
    MEMBERS,
    SHARE_PREVIEW,
    CREATE_EVENT,
    COURSE_MEETING,
}

private enum class WorkspaceFullScreenLayer {
    DETAIL,
    EXECUTION,
    TIMETABLE_IMPORT,
    PLANNER,
    SESSION_MANAGE,
    FUTURE_SESSIONS,
}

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
    onPlanWorkspaceTasks: ((String, String?) -> Unit)? = null,
    onOpenSettings: (() -> Unit)?,
    openFeed: Boolean = false,
    onFeedOpened: () -> Unit = {},
    onOpenSources: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val stateHolder = rememberSaveableStateHolder()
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
    var executionPage by rememberSaveable(space.id, state.detailNavigationRevision) {
        mutableStateOf<ExecutionPage?>(null)
    }
    var importingTimetable by rememberSaveable(space.id) { mutableStateOf(false) }
    var courseSavedNotice by remember(space.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(courseSavedNotice) {
        if (courseSavedNotice != null) {
            delay(5000)
            courseSavedNotice = null
        }
    }

    var savedTaskId by remember(space.id) { mutableStateOf<String?>(null) }
    var showInlineTaskComposer by remember(space.id) { mutableStateOf(false) }

    // 共享项目成员与邀请状态
    var members by remember(space.id) { mutableStateOf<List<WorkspaceMemberItem>>(emptyList()) }
    var invitations by remember(space.id) { mutableStateOf<List<WorkspaceInvitationItem>>(emptyList()) }
    var latestIssuedInvite by remember(space.id) { mutableStateOf<WorkspaceInvitationItem?>(null) }
    var collabLoading by remember(space.id) { mutableStateOf(false) }
    var collabError by remember(space.id) { mutableStateOf<String?>(null) }
    var confirmLeaveProject by remember(space.id) { mutableStateOf(false) }
    var collabActionBusy by remember(space.id) { mutableStateOf(false) }

    // 个人项目转共享预览状态（右栏子视图，无浮层弹窗）
    var sharingPreview by remember(space.id) { mutableStateOf<WorkspaceSharingPreview?>(null) }
    var sharePreviewLoading by remember(space.id) { mutableStateOf(false) }
    var shareConfirmBusy by remember(space.id) { mutableStateOf(false) }
    var shareError by remember(space.id) { mutableStateOf<String?>(null) }

    val overviewState by (overviewViewModel?.uiState?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(WorkspaceOverviewUiState()) })
    val activeOverview = overviewState.overview?.takeIf { it.workspaceId == space.id }

    val actions = if (overviewViewModel != null && sources != null && workSessionUseCases != null && taskUseCases != null) {
        rememberWorkspaceActions(space, overviewViewModel, sources.actorId, workSessionUseCases, taskUseCases)
    } else null
    val tools = if (sources != null && fixedEventUseCases != null) {
        remember(sources, fixedEventUseCases, overviewViewModel) {
            WorkspaceTools(sources.actorId, fixedEventUseCases, allowImport = true) {
                overviewViewModel?.refresh(it)
            }
        }
    } else null

    LaunchedEffect(space.id, overviewViewModel, sources, workSessionUseCases, fixedEventUseCases, taskUseCases) {
        val model = overviewViewModel ?: return@LaunchedEffect
        model.refresh(space.id)
        val revisions = listOfNotNull(workSessionUseCases?.revision, taskUseCases?.revision, fixedEventUseCases?.revision)
        revisions.distinct().forEach { signal ->
            launch { signal.drop(1).collect { model.refresh(space.id, background = true) } }
        }
        val source = sources?.workspaces
        if (source?.account == true) {
            launch {
                source.changes.collect { model.refresh(space.id, background = true) }
            }
        }
        while (true) {
            delay(60_000L - System.currentTimeMillis().mod(60_000L))
            model.advanceClock()
        }
    }

    val online = accountHost?.hasOnlineSession == true
    LaunchedEffect(space.id, isSharedProject, isOwner, accountHost, online, refreshSeq) {
        if (!isSharedProject || accountHost == null || !online) return@LaunchedEffect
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

    val leftScroll = rememberSaveable(space.id, saver = ScrollState.Saver) { ScrollState(0) }
    val rightScroll = rememberSaveable(space.id, saver = ScrollState.Saver) { ScrollState(0) }
    val singleScroll = rememberSaveable(space.id, saver = ScrollState.Saver) { ScrollState(0) }

    val kindAccent = if (archived) Color(0xFF94A3B8) else workspaceKindAccent(space.kind, shared = isSharedProject)

    val feeds = LocalWorkspaceFeeds.current
    val feedState = key(feeds) { feeds?.state?.collectAsStateWithLifecycle()?.value }
    val feed = feedState?.workspaces?.get(space.id)
    var viewingFeed by remember(feeds, space.id, feed != null) { mutableStateOf(false) }
    LaunchedEffect(openFeed) {
        if (openFeed) {
            viewingFeed = feed != null
            onFeedOpened()
        }
    }
    // Do not animate private content out after access is withdrawn.
    if (viewingFeed && feeds != null && feedState != null && feed != null && state.selectedId == space.id) {
        val repository = remember(feeds, accountHost, sources) { accountHost?.sourceRepository(sources) }
        key(feeds, space.id) {
            WorkspaceFeedScreen(
                space, feeds, feedState, feed, repository,
                taskUseCases.takeIf { canCreateTask && actorId != null },
                fixedEventUseCases.takeIf { !archived && actorId == space.ownerUserId },
                onOpenSources, onBack = { viewingFeed = false },
            )
        }
        return
    }

    val activeLayer = when {
        actions?.decision != null -> WorkspaceFullScreenLayer.FUTURE_SESSIONS
        actions?.sessionRequest != null && workSessionUseCases != null -> WorkspaceFullScreenLayer.SESSION_MANAGE
        actions?.planningTaskId != null && workSessionUseCases != null -> WorkspaceFullScreenLayer.PLANNER
        importingTimetable && tools != null -> WorkspaceFullScreenLayer.TIMETABLE_IMPORT
        executionPage != null && activeOverview != null -> WorkspaceFullScreenLayer.EXECUTION
        else -> WorkspaceFullScreenLayer.DETAIL
    }

    AnimatedContent(
        targetState = activeLayer,
        transitionSpec = {
            val forward = targetState.ordinal > initialState.ordinal
            if (forward) {
                (fadeIn(tween(170)) + slideInHorizontally(tween(190)) { it / 22 })
                    .togetherWith(fadeOut(tween(120)) + slideOutHorizontally(tween(150)) { -it / 28 })
            } else {
                (fadeIn(tween(165)) + slideInHorizontally(tween(185)) { -it / 24 })
                    .togetherWith(fadeOut(tween(115)) + slideOutHorizontally(tween(145)) { it / 24 })
            }
        },
        modifier = modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0),
        label = "workspace-detail-fullscreen-layer",
    ) { layer ->
        when (layer) {
            WorkspaceFullScreenLayer.FUTURE_SESSIONS -> {
                val pending = actions?.decision
                if (pending != null) {
                    FutureSessionsDialog(
                        decision = pending,
                        busy = actions.changing,
                        onDismiss = actions.dismissDecision,
                        onChoose = actions.chooseDecision,
                        fullScreen = true,
                    )
                }
            }
            WorkspaceFullScreenLayer.SESSION_MANAGE -> {
                val request = actions?.sessionRequest
                if (request != null && workSessionUseCases != null) {
                    SessionManagementDialog(
                        request = request,
                        cases = workSessionUseCases,
                        onDismiss = actions.dismissManage,
                        onApplied = actions.onManageApplied,
                        fullScreen = true,
                    )
                }
            }
            WorkspaceFullScreenLayer.PLANNER -> {
                val taskId = actions?.planningTaskId
                if (taskId != null && workSessionUseCases != null) {
                    WorkSessionPlannerDialog(
                        taskId = taskId,
                        useCases = workSessionUseCases,
                        onDismiss = actions.dismissPlan,
                        onEstimateSaved = actions.onEstimateSaved,
                        onSaved = actions.onPlanSaved,
                        fullScreen = true,
                    )
                }
            }
            WorkspaceFullScreenLayer.TIMETABLE_IMPORT -> {
                var schoolImport by remember(space.id) { mutableStateOf(false) }
                if (schoolImport && sources != null && tools != null) {
                    CourseImportPanel(sources, close = { importingTimetable = false },
                        refresh = { vm.refresh(); tools.onSaved(space.id); refreshSeq += 1 },
                        open = { vm.openWorkspace(it) }, calendar = null, startWithSchool = true)
                } else if (tools != null) {
                    WorkspaceTimetableImportScreen(
                        space = space,
                        tools = tools,
                        onSchoolImport = { schoolImport = true },
                        onClose = { notice ->
                            importingTimetable = false
                            if (notice != null) {
                                courseSavedNotice = notice
                                tools.onSaved(space.id)
                                refreshSeq += 1
                            }
                        },
                    )
                }
            }
            WorkspaceFullScreenLayer.EXECUTION -> {
                val page = executionPage
                if (page != null && activeOverview != null) {
                    stateHolder.SaveableStateProvider("execution-${space.id}") {
                        ExecutionDetails(
                            workspaceName = space.name,
                            overview = activeOverview,
                            page = page,
                            editable = actions?.canPlan == true,
                            onPage = { executionPage = it },
                            onPlan = { taskId ->
                                if (onPlanWorkspaceTasks != null) {
                                    executionPage = null
                                    onPlanWorkspaceTasks(space.id, taskId)
                                } else {
                                    actions?.plan?.invoke(taskId)
                                }
                            },
                            onManage = { actions?.manage?.invoke(it) },
                            onOpen = { target ->
                                executionPage = null
                                onOpenRecord?.invoke(target)
                            },
                            onClose = { executionPage = null },
                        )
                    }
                }
            }
            WorkspaceFullScreenLayer.DETAIL -> {
                stateHolder.SaveableStateProvider("detail-${space.id}") {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(DesktopChromeColors.Color0)
                            .testTag("workspace-detail-scaffold"),
                    ) {
                        val isSplit = maxWidth >= DetailSplitThreshold
                        val rightPanelExpanded = rightSubView != WorkspaceRightSubView.OVERVIEW ||
                            taskViewMode == WorkspaceTaskViewMode.LIST
                        val rightProgress by animateFloatAsState(
                            targetValue = if (rightPanelExpanded) 1f else 0f,
                            animationSpec = WorkspaceMotion.DrawerCollapseSpring,
                            label = "workspace-right-panel-collapse",
                        )

                        @Composable
                        fun HeaderPanel() {
                            WorkspaceDetailHeroBanner(
                                space = space,
                                scrollEditor = isSplit,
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
                                confirmLeaveProject = confirmLeaveProject,
                                collabActionBusy = collabActionBusy,
                                collabError = collabError,
                                onRefresh = triggerUnifiedRefresh,
                                unread = feed?.unreadCount ?: 0,
                                onOpenFeed = if (feed != null) ({ viewingFeed = true }) else null,
                                onOpenMembers = { rightSubView = WorkspaceRightSubView.MEMBERS },
                                onRequestShareProject = {
                                    rightSubView = WorkspaceRightSubView.SHARE_PREVIEW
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
                                onRequestLeaveProject = {
                                    collabError = null
                                    confirmLeaveProject = true
                                },
                                onCancelLeaveProject = {
                                    if (!collabActionBusy) confirmLeaveProject = false
                                },
                                onConfirmLeaveProject = {
                                    val host = accountHost
                                    val selfMembership = members.firstOrNull { it.userId == actorId }?.membershipId
                                    if (host == null || selfMembership == null) {
                                        collabError = "需要在线连接并核对成员身份后才能退出项目。"
                                    } else {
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
                                    }
                                },
                                onOpenSettings = onOpenSettings,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .workspaceStaggeredEntrance(space.id, delayMillis = 0, slideDp = 5.dp),
                            )
                        }

                        @Composable
                        fun TasksMainContent(scrollable: Boolean) {
                            val edits = sources?.sync?.resourceScopes?.collectAsStateWithLifecycle()
                                ?.value?.get(space.id)?.taskEdits.orEmpty()
                            val labels = edits.mapValues { (_, edit) ->
                                val actor = members.firstOrNull { it.userId == edit.actor }?.displayName ?: edit.actor
                                val time = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(edit.at))
                                "$actor · $time" + if (edit.deadlineChanged) " · 截止已更改，请检查个人排期" else ""
                            }
                            androidx.compose.runtime.CompositionLocalProvider(LocalEditLabels provides labels) {
                                WorkspaceTasksPanelBody(
                                    space = space,
                                    isSharedProject = isSharedProject,
                                    accountSpace = accountSpace,
                                    canCreateTask = canCreateTask && taskUseCases != null && sources != null,
                                    taskUseCases = taskUseCases,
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
                                    showInlineComposer = showInlineTaskComposer,
                                    onToggleInlineComposer = { showInlineTaskComposer = !showInlineTaskComposer },
                                    onTaskCreated = { created ->
                                        showInlineTaskComposer = false
                                        savedTaskId = created.id
                                        overviewViewModel?.refresh(space.id)
                                        refreshSeq += 1
                                    },
                                    savedTaskId = savedTaskId,
                                    onDismissSavedTask = { savedTaskId = null },
                                    onOpenExecutionPage = { targetPage -> executionPage = targetPage },
                                    onPlanWorkspaceTasks = onPlanWorkspaceTasks,
                                    onOpenRecord = onOpenRecord,
                                    scrollState = if (scrollable) leftScroll else null,
                                )
                            }
                        }

                        @Composable
                        fun RightContextContent(scrollable: Boolean) {
                            AnimatedContent(
                                targetState = rightSubView,
                                transitionSpec = {
                                    val forward = targetState != WorkspaceRightSubView.OVERVIEW
                                    if (forward) {
                                        (slideInHorizontally(tween(185)) { it / 5 } + fadeIn(tween(165)))
                                            .togetherWith(slideOutHorizontally(tween(145)) { -it / 6 } + fadeOut(tween(115)))
                                    } else {
                                        (slideInHorizontally(tween(185)) { -it / 5 } + fadeIn(tween(165)))
                                            .togetherWith(slideOutHorizontally(tween(145)) { it / 6 } + fadeOut(tween(115)))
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
                                            overview = activeOverview,
                                            tools = tools,
                                            courseSavedNotice = courseSavedNotice,
                                            actions = actions,
                                            canCreateEvent = !archived && fixedEventUseCases != null &&
                                                (isOwner || isSharedProject && "UPDATE" in space.allowedActions.orEmpty()),
                                            onCreateEventClick = { rightSubView = WorkspaceRightSubView.CREATE_EVENT },
                                            onOpenAddCourseMeeting = { rightSubView = WorkspaceRightSubView.COURSE_MEETING },
                                            onOpenImportTimetable = { importingTimetable = true },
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
                                            WorkspaceBackPill(
                                                label = "← 返回概览",
                                                onClick = { rightSubView = WorkspaceRightSubView.OVERVIEW },
                                                modifier = Modifier.testTag("workspace-resources-back"),
                                            )
                                            Box(
                                                Modifier
                                                    .weight(1f, fill = scrollable)
                                                    .fillMaxWidth()
                                                    .then(if (scrollable) Modifier else Modifier.heightIn(max = 560.dp)),
                                            ) {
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
                                            onlineAvailable = online,
                                            onBack = { rightSubView = WorkspaceRightSubView.OVERVIEW },
                                            onIssueInvite = {
                                                val host = accountHost ?: return@WorkspaceMembersDrillDownPanel
                                                collabActionBusy = true
                                                collabError = null
                                                scope.launch {
                                                    try {
                                                        val issued = host.issueProjectInvitation(space.id)
                                                        latestIssuedInvite = issued
                                                        if (issued.issuedToken.isNullOrBlank()) {
                                                            collabError = "邀请已创建，但未收到一次性邀请码。请先撤销该邀请，再重新生成。"
                                                        }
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
                                            onConfirmRemoveMember = { targetMember ->
                                                val host = accountHost ?: return@WorkspaceMembersDrillDownPanel
                                                collabActionBusy = true
                                                collabError = null
                                                scope.launch {
                                                    try {
                                                        host.removeProjectMember(space.id, targetMember.userId, targetMember.membershipId)
                                                        members = members.filterNot { it.membershipId == targetMember.membershipId }
                                                        onMembersLoaded(space.id, members)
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
                                    WorkspaceRightSubView.SHARE_PREVIEW -> {
                                        WorkspaceSharePreviewSubPanel(
                                            preview = sharingPreview,
                                            loading = sharePreviewLoading,
                                            busy = shareConfirmBusy,
                                            errorMessage = shareError,
                                            onBack = { rightSubView = WorkspaceRightSubView.OVERVIEW },
                                            onConfirm = {
                                                val host = accountHost ?: return@WorkspaceSharePreviewSubPanel
                                                val preview = sharingPreview ?: return@WorkspaceSharePreviewSubPanel
                                                shareConfirmBusy = true
                                                shareError = null
                                                scope.launch {
                                                    try {
                                                        host.confirmProjectSharing(preview)
                                                        rightSubView = WorkspaceRightSubView.OVERVIEW
                                                        triggerUnifiedRefresh()
                                                    } catch (cancelled: CancellationException) {
                                                        throw cancelled
                                                    } catch (failure: Throwable) {
                                                        sharingPreview = null
                                                        shareError = (failure.message ?: "开启共享失败。") + " 请返回并重新预览。"
                                                    } finally {
                                                        shareConfirmBusy = false
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    WorkspaceRightSubView.CREATE_EVENT -> {
                                        if (fixedEventUseCases != null) {
                                            WorkspaceInlineEventPanel(
                                                workspace = space,
                                                fixedEventUseCases = fixedEventUseCases,
                                                onCreated = {
                                                    rightSubView = WorkspaceRightSubView.OVERVIEW
                                                    overviewViewModel?.refresh(space.id)
                                                    refreshSeq += 1
                                                },
                                                onBack = { rightSubView = WorkspaceRightSubView.OVERVIEW },
                                            )
                                        }
                                    }
                                    WorkspaceRightSubView.COURSE_MEETING -> {
                                        if (tools != null) {
                                            WorkspaceCourseMeetingSubPanel(
                                                space = space,
                                                tools = tools,
                                                onClose = { notice ->
                                                    rightSubView = WorkspaceRightSubView.OVERVIEW
                                                    if (notice != null) {
                                                        courseSavedNotice = notice
                                                        tools.onSaved(space.id)
                                                        refreshSeq += 1
                                                    }
                                                },
                                            )
                                        }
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
                }
            }
        }
    }
}

// ==================== 面板 1：顶部通栏概览英雄卡（支持原地编辑与页内确认，零浮层菜单） ====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkspaceDetailHeroBanner(
    space: Workspace,
    scrollEditor: Boolean,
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
    confirmLeaveProject: Boolean,
    collabActionBusy: Boolean,
    collabError: String?,
    onRefresh: () -> Unit,
    unread: Int,
    onOpenFeed: (() -> Unit)?,
    onOpenMembers: () -> Unit,
    onRequestShareProject: () -> Unit,
    onRequestLeaveProject: () -> Unit,
    onCancelLeaveProject: () -> Unit,
    onConfirmLeaveProject: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    var descriptionExpanded by rememberSaveable(space.id) { mutableStateOf(false) }
    val isEditing = state.draft != null && state.draft?.workspaceId == space.id
    val confirmingArchive = state.archiveConfirmationId == space.id
    val canSharePersonalProject = accountSpace &&
        space.kind == WorkspaceKind.PROJECT &&
        space.visibility == "PERSONAL" &&
        isOwner &&
        !archived

    DesktopPanelSurface(
        modifier = modifier.testTag("workspace-banner-panel"),
        borderColor = if (isEditing) palette.primaryBorder else DesktopChromeColors.ContentBorder,
        fillMaxSize = false,
    ) {
        val gradient = Brush.verticalGradient(
            0f to kindAccent.copy(alpha = if (isEditing) .065f else .042f),
            .58f to kindAccent.copy(alpha = .010f),
            1f to Color.Transparent,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind { drawRect(brush = gradient) }
                .animateContentSize(spring(dampingRatio = .86f, stiffness = 500f))
                .padding(horizontal = 24.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WorkspaceSlimLoadingBar(visible = isRefreshing || state.isSaving)

            // 第一行：返回与状态胶囊  |  原地动作栏（彻底移除 ··· 浮层菜单）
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
                    if (isEditing) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(palette.primarySoft)
                                .border(1.dp, palette.primaryBorder, RoundedCornerShape(999.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(Modifier.size(5.5.dp).background(palette.primary, CircleShape))
                            Text(
                                text = if (state.draft?.correct == true) "比较并修正" else "编辑中",
                                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.primary,
                            )
                        }
                    } else {
                        WorkspaceBackPill(
                            label = "← 返回工作区",
                            enabled = !state.isSaving,
                            onClick = vm::backToDirectory,
                            modifier = Modifier.testTag("workspace-back"),
                        )
                    }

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

                    if (!isEditing && space.kind == WorkspaceKind.PROJECT && space.courseRelationState != CourseRelationState.PRIVATE) {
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
                                WorkspaceVectorIcon(
                                    kind = WorkspaceIconKind.ARROW_UP_RIGHT,
                                    color = if (courseHovered) palette.primary else palette.subtle,
                                    modifier = Modifier.size(11.dp),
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

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (isEditing) {
                        DesktopPillButton(
                            text = "取消",
                            tone = DesktopPillTone.GHOST,
                            enabled = !state.isSaving,
                            padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            onClick = vm::cancelDraft,
                        )
                        DesktopPillButton(
                            text = if (state.isSaving) "保存中…" else "保存",
                            tone = DesktopPillTone.PRIMARY,
                            enabled = !state.isSaving,
                            padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            onClick = vm::saveDraft,
                            modifier = Modifier.testTag("workspace-editor-save"),
                        )
                    } else {
                        if (accountSpace && accountHost != null) {
                            AccountSyncStatusPill(host = accountHost, onOpenSettings = onOpenSettings)
                        }

                        DesktopPillButton(
                            text = "刷新",
                            tone = DesktopPillTone.GHOST,
                            enabled = !isRefreshing && !state.isSaving,
                            onClick = onRefresh,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 5.5.dp),
                            modifier = Modifier.testTag("workspace-refresh"),
                            leading = {
                                WorkspaceVectorIcon(
                                    kind = WorkspaceIconKind.REFRESH,
                                    color = palette.muted,
                                    modifier = Modifier.size(12.dp),
                                )
                            },
                        )

                        if (canSharePersonalProject) {
                            DesktopPillButton(
                                text = "转为共享",
                                tone = DesktopPillTone.SOFT,
                                enabled = !state.isSaving,
                                padding = PaddingValues(horizontal = 11.dp, vertical = 5.5.dp),
                                onClick = onRequestShareProject,
                                modifier = Modifier.testTag("workspace-action-share"),
                                leading = {
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.SHARE,
                                        color = palette.primary,
                                        modifier = Modifier.size(12.dp),
                                    )
                                },
                            )
                        }

                        if (onOpenFeed != null) {
                            DesktopPillButton(
                                text = "来源动态",
                                tone = DesktopPillTone.SECONDARY,
                                enabled = !state.isSaving,
                                padding = PaddingValues(horizontal = 12.dp, vertical = 5.5.dp),
                                onClick = onOpenFeed,
                                modifier = Modifier.testTag("workspace-open-feed"),
                                leading = {
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.FEED,
                                        color = if (unread > 0) palette.primary else palette.ink,
                                        modifier = Modifier.size(12.dp),
                                    )
                                },
                                trailing = if (unread > 0) {
                                    { FeedUnreadBadge(space.id, unread) }
                                } else null,
                            )
                        }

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
                                padding = PaddingValues(horizontal = 12.dp, vertical = 5.5.dp),
                                onClick = { vm.beginEdit(space.id) },
                                modifier = Modifier.testTag("workspace-edit-btn"),
                                leading = {
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.EDIT,
                                        color = palette.ink,
                                        modifier = Modifier.size(12.dp),
                                    )
                                },
                            )
                        }

                        if (canArchive) {
                            DesktopPillButton(
                                text = "归档",
                                tone = if (confirmingArchive) DesktopPillTone.SOFT else DesktopPillTone.GHOST,
                                enabled = !state.isSaving,
                                padding = PaddingValues(horizontal = 10.dp, vertical = 5.5.dp),
                                onClick = {
                                    if (confirmingArchive) vm.cancelArchive() else vm.requestArchive(space.id)
                                },
                                modifier = Modifier.testTag("workspace-action-archive"),
                                leading = {
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.ARCHIVE,
                                        color = if (confirmingArchive) palette.liveAccent else palette.muted,
                                        modifier = Modifier.size(12.dp),
                                    )
                                },
                            )
                        }

                        if (accountSpace && isSharedProject && !isOwner) {
                            DesktopPillButton(
                                text = "退出项目",
                                tone = DesktopPillTone.GHOST,
                                accentOverride = palette.liveAccent,
                                enabled = !collabActionBusy,
                                padding = PaddingValues(horizontal = 10.dp, vertical = 5.5.dp),
                                onClick = onRequestLeaveProject,
                                modifier = Modifier.testTag("workspace-action-leave"),
                                leading = {
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.LOGOUT,
                                        color = palette.liveAccent,
                                        modifier = Modifier.size(12.dp),
                                    )
                                },
                            )
                        }
                    }
                }
            }

            // 页内展开式二次确认栏（归档 / 退出共享项目，彻底取代模态确认弹窗）
            AnimatedVisibility(
                visible = confirmingArchive && !isEditing,
                enter = fadeIn(tween(140)) + expandVertically(tween(150)),
                exit = fadeOut(tween(110)) + shrinkVertically(tween(120)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(palette.liveTint)
                        .border(1.dp, palette.liveAccent.copy(alpha = .28f), RoundedCornerShape(11.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "归档此工作区？任务、日程与资料均会完整保留，可随时恢复。",
                        style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                        color = palette.ink,
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DesktopPillButton(
                            text = "取消",
                            tone = DesktopPillTone.GHOST,
                            enabled = !state.isSaving,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp),
                            onClick = vm::cancelArchive,
                        )
                        DesktopPillButton(
                            text = if (state.isSaving) "正在归档…" else "确认归档",
                            tone = DesktopPillTone.DANGER,
                            enabled = !state.isSaving,
                            padding = PaddingValues(horizontal = 12.dp, vertical = 4.5.dp),
                            onClick = vm::confirmArchive,
                            modifier = Modifier.testTag("workspace-confirm-archive"),
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = confirmLeaveProject && !isEditing,
                enter = fadeIn(tween(140)) + expandVertically(tween(150)),
                exit = fadeOut(tween(110)) + shrinkVertically(tween(120)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(palette.liveTint)
                        .border(1.dp, palette.liveAccent.copy(alpha = .28f), RoundedCornerShape(11.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "退出共享项目？退出后本人已安排的个人工作时段仍会保留。",
                            style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                            color = palette.ink,
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DesktopPillButton(
                                text = "取消",
                                tone = DesktopPillTone.GHOST,
                                enabled = !collabActionBusy,
                                padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp),
                                onClick = onCancelLeaveProject,
                            )
                            DesktopPillButton(
                                text = if (collabActionBusy) "处理中…" else "确认退出",
                                tone = DesktopPillTone.DANGER,
                                enabled = !collabActionBusy,
                                padding = PaddingValues(horizontal = 12.dp, vertical = 4.5.dp),
                                onClick = onConfirmLeaveProject,
                            )
                        }
                    }
                    if (!collabError.isNullOrBlank()) {
                        Text(
                            text = collabError,
                            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                            color = palette.liveAccent,
                        )
                    }
                }
            }

            // 主体：只读浏览态 vs 页内直接编辑态
            AnimatedContent(
                targetState = isEditing,
                // 单栏由整个详情页滚动，双栏仅滚动编辑字段，保留顶栏保存和取消按钮。
                modifier = if (isEditing && scrollEditor) Modifier.verticalScroll(rememberScrollState()) else Modifier,
                transitionSpec = { fadeIn(tween(150)).togetherWith(fadeOut(tween(110))) },
                label = "workspace-hero-edit-switch",
            ) { editingMode ->
                if (editingMode) {
                    WorkspaceInlineEditFields(
                        space = space,
                        state = state,
                        vm = vm,
                        accountSpace = accountSpace,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                    }
                }
            }

            if (!isEditing) {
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

// ==================== 面板 2：左下进度汇总与统一白瓷任务卡片面板 ====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkspaceTasksPanelBody(
    space: Workspace,
    isSharedProject: Boolean,
    accountSpace: Boolean,
    canCreateTask: Boolean,
    taskUseCases: TaskUseCases?,
    overviewState: WorkspaceOverviewUiState,
    overviewViewModel: WorkspaceOverviewViewModel?,
    actions: WorkspaceActions?,
    viewMode: WorkspaceTaskViewMode,
    onViewModeChange: (WorkspaceTaskViewMode) -> Unit,
    showInlineComposer: Boolean,
    onToggleInlineComposer: () -> Unit,
    onTaskCreated: (Task) -> Unit,
    savedTaskId: String?,
    onDismissSavedTask: () -> Unit,
    onOpenExecutionPage: (ExecutionPage) -> Unit,
    onPlanWorkspaceTasks: ((String, String?) -> Unit)? = null,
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
                .then(
                    if (scrollState != null) {
                        Modifier.fillMaxHeight().verticalScroll(scrollState).testTag("workspace-tasks-scroll")
                    } else {
                        Modifier
                    },
                )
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

            if (data != null && data.allTaskCount > 0 && actions != null && onOpenRecord != null) {
                WorkspaceExecutionPanel(
                    data = data,
                    shared = isSharedProject,
                    editable = actions.canPlan,
                    onOpenPage = onOpenExecutionPage,
                    onPlanPendingTasks = onPlanWorkspaceTasks?.let { jump -> { jump(space.id, null) } },
                )
            } else if (data != null && data.allTaskCount > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    WorkspaceInlineMetric("未完成", data.incompleteTaskCount, palette.primary)
                    WorkspaceInlineMetric("已完成", data.completedTaskCount, palette.muted)
                    WorkspaceInlineMetric("近期截止", data.upcomingTasks.size, palette.muted)
                }
            }

            // 任务标题栏：[列表 | 看板] + 展开切换 + 页内新建任务触发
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
                            tone = if (showInlineComposer) DesktopPillTone.PRIMARY else DesktopPillTone.SOFT,
                            padding = PaddingValues(horizontal = 12.dp, vertical = 5.5.dp),
                            onClick = onToggleInlineComposer,
                            modifier = Modifier.testTag("overview-create-task"),
                            leading = {
                                WorkspaceVectorIcon(
                                    kind = WorkspaceIconKind.PLUS,
                                    color = if (showInlineComposer) Color.White else palette.primary,
                                    modifier = Modifier.size(11.5.dp),
                                )
                            },
                        )
                    }
                }
            }

            // 页内白瓷新建任务展开卡（彻底移除模态浮层）
            if (canCreateTask && taskUseCases != null) {
                AnimatedVisibility(
                    visible = showInlineComposer,
                    enter = fadeIn(tween(150)) + expandVertically(tween(170)),
                    exit = fadeOut(tween(115)) + shrinkVertically(tween(135)),
                ) {
                    WorkspaceInlineTaskComposer(
                        workspace = space,
                        accountSpace = accountSpace,
                        taskUseCases = taskUseCases,
                        onCreated = onTaskCreated,
                        onDismiss = { onToggleInlineComposer() },
                    )
                }
            }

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

            if (data != null) {
                AnimatedContent(
                    targetState = viewMode,
                    transitionSpec = { fadeIn(tween(160)).togetherWith(fadeOut(tween(120))) },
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
                                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                    shown.forEach { task ->
                                        WorkspaceTaskRowCard(
                                            task = task,
                                            data = data,
                                            sessions = sessionsByTask[task.id].orEmpty(),
                                            actions = actions,
                                            isSharedProject = isSharedProject,
                                            onPlanTask = onPlanWorkspaceTasks?.let { jump -> { taskId -> jump(space.id, taskId) } },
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
                                onPlanTask = onPlanWorkspaceTasks?.let { jump -> { taskId -> jump(space.id, taskId) } },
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
) {
    val palette = currentKaiXuPalette
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
            color = palette.muted,
        )
        Text(
            text = count.toString(),
            style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            color = valueColor,
        )
    }
}

/**
 * 与工作区卡片及事件详情关联资料同源的白瓷追光任务卡片：
 * 左侧灵动弹簧勾选徽章 + 双行克制信息流 + 右侧单颗排期胶囊。
 */
@Composable
private fun WorkspaceTaskRowCard(
    task: Task,
    data: WorkspaceOverview,
    sessions: List<WorkSession>,
    actions: WorkspaceActions?,
    isSharedProject: Boolean,
    onPlanTask: ((String) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val completed = task.status == TaskStatus.COMPLETED
    val (deadlineLabel, isOverdue) = remember(task.deadlineDate, task.deadlineAt, completed, data.execution.nowMillis) {
        formatWorkspaceTaskDeadline(task, completed, data.execution.nowMillis)
    }
    val cardAccent = when {
        completed -> palette.subtle
        isOverdue -> palette.liveAccent
        task.priority == TaskPriority.HIGH || task.priority == TaskPriority.URGENT -> palette.liveAccent
        else -> palette.primary
    }

    val accentSignals = buildList {
        when (task.priority) {
            TaskPriority.HIGH, TaskPriority.URGENT -> add("高优" to palette.liveAccent)
            TaskPriority.LOW -> add("低优" to palette.subtle)
            TaskPriority.NORMAL -> Unit
        }
        task.estimatedMinutes?.takeIf { it > 0 }?.let { est ->
            add("预估 ${formatMinutesShort(est)}" to palette.muted)
        }
        if (isSharedProject && !task.assigneeUserId.isNullOrBlank()) {
            add("负责人 ${task.assigneeUserId!!.take(8)}" to palette.sharedAccent)
        }
        if (deadlineLabel != null) {
            add(deadlineLabel to if (isOverdue) palette.liveAccent else palette.muted)
        }
    }
    val scheduleSignals = remember(task, data, sessions) {
        buildTaskScheduleSignals(task, data, sessions)
    }

    WorkspacePorcelainCard(
        accent = cardAccent,
        onClick = onClick,
        cornerRadius = 12.dp,
        restTopTint = if (completed) Color(0xFFFAFBFD) else Color.White,
        restBottomTint = if (completed) Color(0xFFF5F7FB) else Color(0xFFF9FAFD),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (completed) .86f else 1f)
            .testTag("overview-task-${task.id}"),
    ) {
        WorkspaceTaskCheckBadge(
            status = task.status,
            accent = if (completed) palette.sessionAccent else palette.primary,
            enabled = actions?.changing != true,
            onToggle = if (actions?.editable == true) ({ actions.toggle(task) }) else null,
            modifier = if (actions?.editable == true) Modifier.testTag("overview-toggle-task-${task.id}") else Modifier,
        )

        WorkspaceTaskSummary(task, accentSignals, scheduleSignals)

        if (actions?.canPlan == true && !completed) {
            DesktopPillButton(
                text = if (sessions.isNotEmpty()) "再安排" else "安排",
                onClick = {
                    if (onPlanTask != null) onPlanTask(task.id)
                    else actions.plan(task.id)
                },
                modifier = Modifier.testTag("overview-plan-${task.id}"),
                tone = DesktopPillTone.SOFT,
                enabled = !actions.changing,
                padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

@Composable
internal fun RowScope.WorkspaceTaskSummary(
    task: Task,
    accentSignals: List<Pair<String, Color>>,
    scheduleSignals: List<Pair<String, Boolean>> = emptyList(),
    editLabel: String? = LocalEditLabels.current[task.id],
) {
    val palette = currentKaiXuPalette
    val completed = task.status == TaskStatus.COMPLETED
    Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(3.5.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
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
                modifier = Modifier.weight(1f, fill = false),
            )
            if (task.status == TaskStatus.IN_PROGRESS) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(palette.primarySoft)
                        .padding(horizontal = 7.dp, vertical = 1.5.dp),
                ) {
                    Text(
                        text = "进行中",
                        style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                        color = palette.primary,
                    )
                }
            }
        }

        editLabel?.let { Text(it, fontSize = 11.sp, color = palette.muted) }
        TaskMetaSignalsRow(
            signals = scheduleSignals,
            accentSignals = accentSignals,
        )
    }
}

@Composable
private fun WorkspaceKanbanBoard(
    tasks: List<Task>,
    data: WorkspaceOverview,
    sessionsByTask: Map<String?, List<WorkSession>>,
    actions: WorkspaceActions?,
    isSharedProject: Boolean,
    onPlanTask: ((String) -> Unit)? = null,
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
                backgroundColor = DesktopSurfaceTokens.SubCardBg.copy(alpha = .76f),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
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
                                onPlanTask = onPlanTask,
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
    onPlanTask: ((String) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val completed = task.status == TaskStatus.COMPLETED
    val (deadlineLabel, isOverdue) = remember(task.deadlineDate, task.deadlineAt, completed, data.execution.nowMillis) {
        formatWorkspaceTaskDeadline(task, completed, data.execution.nowMillis)
    }
    val accent = if (isOverdue) palette.liveAccent else palette.primary

    val accentSignals = buildList {
        if (task.priority == TaskPriority.HIGH || task.priority == TaskPriority.URGENT) {
            add("高优" to palette.liveAccent)
        } else if (task.priority == TaskPriority.LOW) {
            add("低优" to palette.subtle)
        }
        task.estimatedMinutes?.takeIf { it > 0 }?.let { add(formatMinutesShort(it) to palette.muted) }
        if (isSharedProject && !task.assigneeUserId.isNullOrBlank()) {
            add(task.assigneeUserId!!.take(6) to palette.sharedAccent)
        }
        if (deadlineLabel != null) {
            add(deadlineLabel to if (isOverdue) palette.liveAccent else palette.muted)
        }
    }
    val scheduleSignals = remember(task, data, sessions) {
        buildTaskScheduleSignals(task, data, sessions)
    }

    WorkspacePorcelainCard(
        accent = accent,
        onClick = onClick,
        cornerRadius = 11.dp,
        contentPadding = PaddingValues(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("overview-task-${task.id}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WorkspaceTaskCheckBadge(
                    status = task.status,
                    accent = if (completed) palette.sessionAccent else palette.primary,
                    enabled = actions?.changing != true,
                    onToggle = if (actions?.editable == true) ({ actions.toggle(task) }) else null,
                    size = 23.dp,
                    modifier = if (actions?.editable == true) Modifier.testTag("overview-toggle-task-${task.id}") else Modifier,
                )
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
                    modifier = Modifier.weight(1f),
                )
            }

            LocalEditLabels.current[task.id]?.let { Text(it, fontSize = 11.sp, color = palette.muted) }
            TaskMetaSignalsRow(
                signals = scheduleSignals,
                accentSignals = accentSignals,
            )

            if (actions?.canPlan == true && !completed) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    DesktopPillButton(
                        text = if (sessions.isNotEmpty()) "再安排" else "安排",
                        onClick = {
                            if (onPlanTask != null) onPlanTask(task.id)
                            else actions.plan(task.id)
                        },
                        modifier = Modifier.testTag("overview-plan-${task.id}"),
                        tone = DesktopPillTone.SOFT,
                        enabled = !actions.changing,
                        padding = PaddingValues(horizontal = 9.5.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

// ==================== 面板 3 默认态：档案 + 关联项目 + 近期日程与时段 + 资料摘要 ====================

private const val TIMELINE_PREVIEW_LIMIT = 4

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
    courseSavedNotice: String?,
    actions: WorkspaceActions?,
    canCreateEvent: Boolean,
    onCreateEventClick: () -> Unit,
    onOpenAddCourseMeeting: () -> Unit,
    onOpenImportTimetable: () -> Unit,
    onOpenSchedule: (() -> Unit)?,
    onOpenRecord: ((LocalRecordTarget) -> Unit)?,
    resourcesContent: (@Composable (Workspace, Boolean, Int, () -> Unit) -> Unit)?,
    refreshSeq: Int,
    onOpenAllResources: () -> Unit,
    scrollState: ScrollState?,
) {
    val palette = currentKaiXuPalette

    var includeCancelled by rememberSaveable(space.id) { mutableStateOf(false) }
    var showAllSchedule by rememberSaveable(space.id, includeCancelled) { mutableStateOf(false) }
    val upcomingSessions = remember(overview) {
        overview?.workSessions?.filter { it.startsAt > overview.execution.nowMillis }.orEmpty()
    }
    val cancelled = upcomingSessions.count { it.status == WorkSessionStatus.CANCELLED }
    val timelineItems = remember(overview, includeCancelled) {
        if (overview == null) {
            emptyList()
        } else {
            val occMap = overview.recurringOccurrences.associateBy { it.eventId to it.startsAt }
            val events = overview.fixedEvents
                .filter { it.startsAt > overview.execution.nowMillis }
                .map { ev -> WorkspaceTimelineItem.EventItem(ev, occMap[ev.id to ev.startsAt]) }
            val sessions = upcomingSessions
                .filter { includeCancelled || it.status != WorkSessionStatus.CANCELLED }
                .map { ws ->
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            WorkspaceProfile(
                space = space,
                tools = tools,
                savedNotice = courseSavedNotice,
                onOpenAddCourseMeeting = onOpenAddCourseMeeting,
                onOpenImportTimetable = onOpenImportTimetable,
            )

            // 关联项目区块（统一白瓷追光卡片 + 柔光图标徽章）
            if (space.kind == WorkspaceKind.COURSE) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    WorkspaceSectionHeader(
                        title = "关联项目",
                        badge = state.relatedProjects.size.takeIf { it > 0 }?.toString(),
                    ) {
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
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.relatedProjects.forEach { project ->
                                val projArchived = project.status == WorkspaceStatus.ARCHIVED
                                val projShared = project.visibility == "SHARED"
                                val accent = when {
                                    projArchived -> palette.subtle
                                    projShared -> palette.sharedAccent
                                    else -> palette.primary
                                }
                                WorkspacePorcelainCard(
                                    accent = accent,
                                    onClick = { vm.openWorkspace(project.id) },
                                    cornerRadius = 11.dp,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.5.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    WorkspaceTintedIconBadge(accent = accent, size = 28.dp) {
                                        WorkspaceVectorIcon(
                                            kind = WorkspaceIconKind.PROJECT,
                                            color = if (projArchived) palette.muted else accent,
                                            modifier = Modifier.size(13.5.dp),
                                        )
                                    }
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
                                    } else if (projShared) {
                                        Text(
                                            text = "共享",
                                            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                            color = palette.sharedAccent,
                                        )
                                    }
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.ARROW_UP_RIGHT,
                                        color = palette.subtle,
                                        modifier = Modifier.size(12.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                DesktopHairlineDivider()
            }

            // 近期日程与工作时段（统一白瓷追光卡片 + 柔光图标徽章）
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                WorkspaceSectionHeader(
                    title = if (space.visibility == "SHARED") "我的近期日程" else "近期日程",
                    badge = timelineItems.size.takeIf { it > 0 }?.toString(),
                ) {
                    if (cancelled > 0) {
                        DesktopPillButton(
                            text = if (includeCancelled) "收起已取消" else "已取消 $cancelled",
                            onClick = { includeCancelled = !includeCancelled },
                            modifier = Modifier.testTag("overview-toggle-cancelled"),
                            tone = DesktopPillTone.GHOST,
                            padding = PaddingValues(horizontal = 8.5.dp, vertical = 4.dp),
                        )
                    }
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

                if (overview != null && timelineItems.isEmpty()) {
                    WorkspaceSectionEmptyHint("暂无相关日程")
                } else {
                    val visible = if (showAllSchedule) timelineItems else timelineItems.take(TIMELINE_PREVIEW_LIMIT)
                    Column(
                        modifier = Modifier.animateContentSize(spring(dampingRatio = .86f, stiffness = 500f)),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        visible.forEach { item ->
                            when (item) {
                                is WorkspaceTimelineItem.EventItem -> {
                                    val ev = item.event
                                    val occ = item.occurrence
                                    val tag = if (occ == null) "overview-event-${ev.id}" else "overview-event-${occ.key}"
                                    WorkspacePorcelainCard(
                                        accent = palette.fixedAccent,
                                        onClick = {
                                            if (occ != null && occ.seriesId != null && occ.originalDate != null) {
                                                onOpenRecord?.invoke(
                                                    LocalRecordTarget(RecordKind.EVENT, occ.seriesId!!, occ.originalDate),
                                                )
                                            } else {
                                                onOpenRecord?.invoke(LocalRecordTarget(RecordKind.EVENT, ev.id))
                                            }
                                        },
                                        cornerRadius = 11.dp,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                        modifier = Modifier.fillMaxWidth().testTag(tag),
                                    ) {
                                        WorkspaceTintedIconBadge(accent = palette.fixedAccent, size = 28.dp) {
                                            WorkspaceVectorIcon(
                                                kind = WorkspaceIconKind.CALENDAR,
                                                color = palette.fixedAccent,
                                                modifier = Modifier.size(13.5.dp),
                                            )
                                        }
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
                                        WorkspaceVectorIcon(
                                            kind = WorkspaceIconKind.ARROW_UP_RIGHT,
                                            color = palette.subtle,
                                            modifier = Modifier.size(12.dp),
                                        )
                                    }
                                }
                                is WorkspaceTimelineItem.SessionItem -> {
                                    val ws = item.session
                                    val highlight = overview?.execution?.needsReview(ws) == true
                                    val cancelledSession = ws.status == WorkSessionStatus.CANCELLED
                                    val accent = when {
                                        highlight -> palette.liveAccent
                                        cancelledSession -> palette.subtle
                                        else -> palette.sessionAccent
                                    }
                                    WorkspacePorcelainCard(
                                        accent = accent,
                                        restBorder = if (highlight) palette.liveAccent.copy(alpha = .42f) else DesktopSurfaceTokens.HairlineDivider,
                                        onClick = { onOpenRecord?.invoke(LocalRecordTarget(RecordKind.SESSION, ws.id)) },
                                        cornerRadius = 11.dp,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .alpha(if (cancelledSession) .78f else 1f)
                                            .testTag("overview-session-${ws.id}"),
                                    ) {
                                        WorkspaceTintedIconBadge(accent = accent, size = 28.dp) {
                                            DesktopRecordGlyph(
                                                kind = DesktopRecordGlyphKind.SESSION_PILL,
                                                color = accent,
                                                modifier = Modifier.size(width = 12.dp, height = 8.5.dp),
                                            )
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Text(
                                                text = item.resolvedTitle,
                                                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                                color = if (cancelledSession) palette.muted else palette.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(
                                                    text = formatTimeInterval(ws.startsAt, ws.endsAt),
                                                    style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                                                    color = palette.muted,
                                                    maxLines = 1,
                                                )
                                                val days = dayOf(ws.endsAt).toEpochDay() - dayOf(ws.startsAt).toEpochDay()
                                                if (days > 0) {
                                                    Text(
                                                        text = if (days == 1L) "次日" else "+$days 天",
                                                        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                                        color = palette.primary,
                                                    )
                                                }
                                                if (highlight) {
                                                    Text(
                                                        text = overview?.execution?.reason(ws).orEmpty(),
                                                        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                                        color = palette.liveAccent,
                                                        maxLines = 1,
                                                    )
                                                } else if (ws.status == WorkSessionStatus.COMPLETED || cancelledSession) {
                                                    Text(
                                                        text = if (cancelledSession) "已取消" else "已完成",
                                                        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                                        color = palette.subtle,
                                                    )
                                                }
                                            }
                                            ws.note?.takeIf { it.isNotBlank() }?.let { noteText ->
                                                Text(
                                                    text = noteText,
                                                    style = TextStyle(fontSize = 11.5.sp),
                                                    color = palette.muted,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        if (!archived && actions?.canPlan == true) {
                                            DesktopPillButton(
                                                text = if (highlight) "处理" else "管理",
                                                onClick = { actions.manage(SessionRequest(ws)) },
                                                modifier = Modifier.testTag("overview-manage-${ws.id}"),
                                                tone = if (highlight) DesktopPillTone.SOFT else DesktopPillTone.GHOST,
                                                padding = PaddingValues(horizontal = 8.5.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (timelineItems.size > TIMELINE_PREVIEW_LIMIT) {
                        DesktopPillButton(
                            text = if (showAllSchedule) "收起日程" else "展开剩余 ${timelineItems.size - visible.size} 条日程",
                            onClick = { showAllSchedule = !showAllSchedule },
                            modifier = Modifier.align(Alignment.CenterHorizontally).testTag("overview-toggle-schedule"),
                            tone = DesktopPillTone.GHOST,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }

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

// ==================== 面板 3 子视图：成员与邀请管理（页内确认移除，零浮层弹窗） ====================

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
    onConfirmRemoveMember: (WorkspaceMemberItem) -> Unit,
) {
    val palette = currentKaiXuPalette
    var copiedToken by remember(latestIssuedInvite?.issuedToken) { mutableStateOf(false) }
    var pendingRemoveId by remember(space.id) { mutableStateOf<String?>(null) }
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
            WorkspaceBackPill(
                label = "← 返回概览",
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

        WorkspaceSectionHeader(
            title = "成员与邀请",
            badge = effectiveMembers.size.toString(),
        )

        WorkspaceSlimLoadingBar(visible = loading)

        if (!errorMessage.isNullOrBlank()) {
            WorkspaceAlertBanner(message = errorMessage, isError = true)
        }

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

        if (isOwner && invitations.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                FormCaption("待接受邀请 (${invitations.size})")
                invitations.forEach { inv ->
                    WorkspacePorcelainCard(
                        accent = palette.primary,
                        cornerRadius = 11.dp,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.5.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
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
            DesktopHairlineDivider()
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            effectiveMembers.forEach { member ->
                val isMemberLeader = member.role == "OWNER"
                val confirmingRemove = pendingRemoveId == member.membershipId
                WorkspacePorcelainCard(
                    accent = if (confirmingRemove) palette.liveAccent else palette.sharedAccent,
                    restBorder = if (confirmingRemove) palette.liveAccent.copy(alpha = .4f) else DesktopSurfaceTokens.HairlineDivider,
                    cornerRadius = 11.dp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.5.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        WorkspaceMemberAvatarChip(name = member.displayName, isLeader = isMemberLeader)
                        if (!member.joinedAt.isNullOrBlank() && !confirmingRemove) {
                            Text(
                                text = member.joinedAt.take(10),
                                style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum"),
                                color = palette.subtle,
                                maxLines = 1,
                            )
                        }
                    }

                    if (isOwner && !isMemberLeader && onlineAvailable) {
                        AnimatedContent(
                            targetState = confirmingRemove,
                            transitionSpec = { fadeIn(tween(130)).togetherWith(fadeOut(tween(100))) },
                            label = "member-remove-confirm",
                        ) { confirming ->
                            if (confirming) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    DesktopPillButton(
                                        text = "取消",
                                        tone = DesktopPillTone.GHOST,
                                        enabled = !busy,
                                        padding = PaddingValues(horizontal = 8.dp, vertical = 3.5.dp),
                                        onClick = { pendingRemoveId = null },
                                    )
                                    DesktopPillButton(
                                        text = if (busy) "移除中…" else "确认移除",
                                        tone = DesktopPillTone.DANGER,
                                        enabled = !busy,
                                        padding = PaddingValues(horizontal = 10.dp, vertical = 3.5.dp),
                                        onClick = {
                                            onConfirmRemoveMember(member)
                                            pendingRemoveId = null
                                        },
                                    )
                                }
                            } else {
                                DesktopPillButton(
                                    text = "移除",
                                    tone = DesktopPillTone.GHOST,
                                    enabled = !busy,
                                    padding = PaddingValues(horizontal = 9.dp, vertical = 3.5.dp),
                                    onClick = { pendingRemoveId = member.membershipId },
                                )
                            }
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
            .padding(horizontal = 14.dp, vertical = 12.dp),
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


private val LocalEditLabels = androidx.compose.runtime.compositionLocalOf<Map<String, String>> { emptyMap() }
