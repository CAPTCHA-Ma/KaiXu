package com.kaixu.desktop.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.savedstate.read
import com.kaixu.app.di.AppGraph
import com.kaixu.core.platform.LocalZone
import com.kaixu.core.session.SpaceMode
import com.kaixu.desktop.presentation.ui.settings.SettingsScreen
import com.kaixu.desktop.presentation.ui.sources.SourceRoute
import com.kaixu.desktop.presentation.ui.home.HomeScreen
import com.kaixu.desktop.presentation.ui.home.HomeRoute
import com.kaixu.desktop.presentation.viewmodel.home.HomeViewModel
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceViewModel
import com.kaixu.data.datasource.WorkspaceDataSource
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceRoute
import com.kaixu.desktop.presentation.ui.workspaces.LocalWorkspaceFeeds
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceFeedNotice
import com.kaixu.desktop.presentation.ui.workspaces.currentWorkspaceWindow
import com.kaixu.desktop.presentation.ui.records.LocalRecordRoute
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.resources.ResourceRecordRoute
import com.kaixu.desktop.presentation.ui.resources.WorkspaceResourcesSection
import com.kaixu.desktop.presentation.ui.scheduling.FixedEventReminderHost
import com.kaixu.desktop.presentation.ui.scheduling.LocalScheduleRoute
import com.kaixu.desktop.presentation.ui.scheduling.ScheduleWorkspacePlanRequest
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceOverviewViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.kaixu.desktop.presentation.components.DesktopShell
import com.kaixu.desktop.presentation.components.DesktopSidebar
import com.kaixu.desktop.window.WindowsTitleBarState

/** 导航层决定显示哪个页面，并为各导航条目取得页面 ViewModel。 */
@Composable
fun DesktopNavigation(
    graph: AppGraph,
    modifier: Modifier = Modifier,
    workspaces: WorkspaceDataSource? = null,
    sources: LocalDataSources? = null,
    titleBar: WindowsTitleBarState = remember { WindowsTitleBarState() },
    accountHost: com.kaixu.desktop.app.DesktopAppContainer? = null,
) {
    val navController = rememberNavController()
    val navigator = remember(navController) { DesktopNavigator(navController) }
    val history = navigator.history
    val navigationScope = rememberCoroutineScope()
    val activeSection = history.current.section
    LaunchedEffect(accountHost, history.current.destination) { accountHost?.synchronize() }
    var preview by remember { mutableStateOf<Pair<String, DesktopDestination>?>(null) }
    var pendingWorkspaceId by remember { mutableStateOf<String?>(null) }
    val feeds = LocalWorkspaceFeeds.current
    var pendingFeedId by remember(feeds) { mutableStateOf<String?>(null) }
    var scheduleFocusSeq by remember { mutableLongStateOf(0L) }
    var scheduleFocusDate by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var scheduleWorkspaceSeq by remember { mutableLongStateOf(0L) }
    var scheduleFocusWorkspace by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var schedulePlanSeq by remember { mutableLongStateOf(0L) }
    var schedulePlanRequest by remember { mutableStateOf<ScheduleWorkspacePlanRequest?>(null) }
    var openSourcesSeq by remember { mutableLongStateOf(0L) }
    var scheduleWeeklySeq by remember { mutableLongStateOf(0L) }
    var scheduleOpenWeekly by remember { mutableStateOf<Pair<Long, Boolean>?>(null) }
    val onPreview: (String, DesktopDestination?) -> Unit = { source, destination ->
        if (destination != null) preview = source to destination
        else if (preview?.first == source) preview = null
    }
    val openRecord: (LocalRecordTarget) -> Unit = { target ->
        navigator.open(when (target.kind) {
            RecordKind.TASK -> DesktopDestination.TaskRecord(target.id)
            RecordKind.EVENT -> DesktopDestination.EventRecord(target.id, target.occurrenceDate)
            RecordKind.SESSION -> DesktopDestination.SessionRecord(target.id)
        })
    }
    val openWorkspaceById: (String) -> Unit = { workspaceId ->
        if (workspaces != null) {
            pendingFeedId = null
            pendingWorkspaceId = workspaceId
            navigator.open(DesktopDestination.Workspaces)
        }
    }
    val locateDateInSchedule: (String) -> Unit = { date ->
        if (sources != null) {
            scheduleFocusSeq += 1L
            scheduleFocusDate = scheduleFocusSeq to date
            navigator.open(DesktopDestination.Schedule)
        }
    }
    val locateWorkspaceInSchedule: (String) -> Unit = { workspaceId ->
        if (sources != null) {
            scheduleWorkspaceSeq += 1L
            scheduleFocusWorkspace = scheduleWorkspaceSeq to workspaceId
            navigator.open(DesktopDestination.Schedule)
        }
    }
    val openWorkspacePlanInSchedule: (String, String?) -> Unit = { workspaceId, taskId ->
        if (sources != null) {
            schedulePlanSeq += 1L
            schedulePlanRequest = ScheduleWorkspacePlanRequest(
                requestId = schedulePlanSeq,
                workspaceId = workspaceId,
                filterNeedsArrangement = true,
                planTaskId = taskId,
            )
            navigator.open(DesktopDestination.Schedule)
        }
    }
    val openSourcesInSettings: () -> Unit = {
        openSourcesSeq += 1L
        navigator.open(DesktopDestination.Settings)
    }
    val openWeeklyInSchedule: () -> Unit = {
        if (sources != null) {
            navigationScope.launch(Dispatchers.Main.immediate) {
                scheduleWeeklySeq += 1L
                scheduleOpenWeekly = scheduleWeeklySeq to true
                navigator.open(DesktopDestination.Schedule)
            }
        }
    }
    DesktopShell(
        titleBar = titleBar,
        currentDestination = history.current.destination,
        previewDestination = preview?.second,
        backDestination = history.previous?.destination,
        forwardDestination = history.next?.destination,
        onNavigate = navigator::open,
        onBack = navigator::back,
        onForward = navigator::forward,
        onPreview = onPreview,
        modifier = modifier,
        sidebar = {
            DesktopSidebar(
                activeSection = activeSection,
                showSchedule = sources != null,
                showWorkspaces = workspaces != null,
                onNavigate = navigator::open,
                onPreview = onPreview,
            )
        },
    ) {
        NavHost(
            navController = navController,
            startDestination = DesktopDestination.HOME,
            modifier = Modifier.fillMaxSize(),
        ) {
            composable(DesktopDestination.HOME) { entry ->
                if (sources == null) HomeScreen()
                else {
                    val home = viewModel<HomeViewModel>(viewModelStoreOwner = entry) {
                        HomeViewModel(
                            queryHomeAgenda = graph.queryHomeAgenda,
                            taskUseCases = graph.taskUseCases,
                            fixedEventUseCases = graph.fixedEventUseCases,
                            zone = LocalZone.of("Asia/Shanghai"),
                        ).apply { candidateInbox = accountHost?.chatInbox(sources) }
                    }
                    HomeRoute(home, onOpenRecord = openRecord,
                        onOpenSchedule = { navigator.open(DesktopDestination.Schedule) })
                }
            }
            composable(DesktopDestination.SOURCES) {
                val repository = remember(accountHost, sources, accountHost?.hasOnlineSession) {
                    accountHost?.sourceRepository(sources)
                }
                SourceRoute(
                    repository, active = history.current.destination == DesktopDestination.Sources,
                    onBack = navigator::back,
                ) {
                    navigator.open(DesktopDestination.Settings)
                }
            }
            composable(DesktopDestination.SETTINGS) {
                val repository = remember(accountHost, sources) { accountHost?.sourceRepository(sources) }
                SettingsScreen(
                    onOpenSources = openSourcesInSettings,
                    sourceRepository = repository,
                    openSourcesRequest = openSourcesSeq,
                    sourcesActive = history.current.destination == DesktopDestination.Settings,
                    accountHost = accountHost,
                    accountSpace = sources?.context?.mode == SpaceMode.ACCOUNT,
                    onBack = navigator::back,
                    backLabel = history.previous?.destination?.let { "返回${it.title}" } ?: "返回上一页",
                )
            }
            if (workspaces != null) {
                composable(DesktopDestination.WORKSPACES) { entry ->
                    val workspaceViewModel = viewModel<WorkspaceViewModel>(viewModelStoreOwner = entry) {
                        WorkspaceViewModel(checkNotNull(graph.workspaceUseCases))
                    }
                    val workspaceState by workspaceViewModel.uiState.collectAsStateWithLifecycle()
                    LaunchedEffect(pendingWorkspaceId, workspaceState.allWorkspaces) {
                        val targetId = pendingWorkspaceId ?: return@LaunchedEffect
                        if (workspaceState.allWorkspaces.any { it.id == targetId }) {
                            workspaceViewModel.openWorkspace(targetId)
                            pendingWorkspaceId = null
                        }
                    }
                    val overviewViewModel = if (sources != null) {
                        viewModel<WorkspaceOverviewViewModel>(viewModelStoreOwner = entry) {
                            WorkspaceOverviewViewModel(
                                checkNotNull(graph.workspaceOverview),
                                sources.actorId, ::currentWorkspaceWindow,
                            )
                        }
                    } else null
                    WorkspaceRoute(
                        viewModel = workspaceViewModel,
                        openFeedId = pendingFeedId,
                        onFeedOpened = { pendingFeedId = null },
                        onOpenSources = openSourcesInSettings,
                        overviewViewModel = overviewViewModel,
                        sources = sources,
                        taskUseCases = if (sources != null) graph.taskUseCases else null,
                        workSessionUseCases = if (sources != null) graph.workSessionUseCases else null,
                        fixedEventUseCases = if (sources != null) graph.fixedEventUseCases else null,
                        accountHost = accountHost,
                        accountSpace = sources?.context?.mode == SpaceMode.ACCOUNT,
                        onOpenRecord = if (sources != null) openRecord else null,
                        onOpenScheduleForWorkspace = if (sources != null) locateWorkspaceInSchedule else null,
                        onPlanWorkspaceTasks = if (sources != null) openWorkspacePlanInSchedule else null,
                        onOpenWeeklySchedule = if (sources != null) openWeeklyInSchedule else null,
                        onImportedCalendar = { workspaceId, date ->
                            scheduleFocusSeq += 1L
                            scheduleFocusDate = scheduleFocusSeq to date
                            locateWorkspaceInSchedule(workspaceId)
                        },
                        onOpenSettings = { navigator.open(DesktopDestination.Settings) },
                        resourcesContent = sources?.let { localSources ->
                            { space, summary, refreshSignal, openAll ->
                                WorkspaceResourcesSection(
                                    workspace = space,
                                    sources = localSources,
                                    onOpenResource = { id ->
                                        navigationScope.launch(Dispatchers.Main.immediate) {
                                            navigator.open(DesktopDestination.ResourceRecord(id))
                                        }
                                    },
                                    onOpenAll = openAll,
                                    summary = summary,
                                    refreshSignal = refreshSignal,
                                )
                            }
                        },
                    )
                }
            }
            if (sources != null) {
                composable(DesktopDestination.SCHEDULE) {
                    LocalScheduleRoute(
                        sources = sources,
                        onOpenRecord = openRecord,
                        fixedEventUseCases = graph.fixedEventUseCases,
                        taskUseCases = graph.taskUseCases,
                        workSessionUseCases = graph.workSessionUseCases,
                        focusDateRequest = scheduleFocusDate,
                        focusWorkspaceRequest = scheduleFocusWorkspace,
                        workspacePlanRequest = schedulePlanRequest,
                        openWeeklyRequest = scheduleOpenWeekly,
                        onExitWeeklyToCaller = {
                            navigationScope.launch(Dispatchers.Main.immediate) { navigator.back() }
                        },
                    )
                }
                composable(DesktopDestination.RESOURCE) { entry ->
                    val id = requireNotNull(entry.arguments).read { getString("id") }
                    ResourceRecordRoute(
                        id = id,
                        sources = sources,
                        onBack = navigator::back,
                        onOpenWorkspace = openWorkspaceById,
                    )
                }
                composable(
                    route = DesktopDestination.RECORD,
                    arguments = listOf(
                        navArgument("kind") { type = NavType.StringType },
                        navArgument("id") { type = NavType.StringType },
                        navArgument("date") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                ) { entry ->
                    val target = requireNotNull(entry.arguments).read {
                        LocalRecordTarget(
                            kind = RecordKind.valueOf(getString("kind")),
                            id = getString("id"),
                            occurrenceDate = getStringOrNull("date"),
                        )
                    }
                    LocalRecordRoute(
                        accountHost = accountHost,
                        target = target,
                        sources = sources,
                        onBack = navigator::back,
                        taskUseCases = graph.taskUseCases,
                        fixedEventUseCases = graph.fixedEventUseCases,
                        workSessionUseCases = graph.workSessionUseCases,
                        focusUseCases = graph.focusUseCases,
                        onOpenRecord = openRecord,
                        onOpenWorkspace = openWorkspaceById,
                        onOpenResource = { id -> navigator.open(DesktopDestination.ResourceRecord(id)) },
                        onLocateInSchedule = locateDateInSchedule,
                    )
                }
            }
        }
        if (sources != null) FixedEventReminderHost(graph.fixedEventUseCases, openRecord)
        if (feeds != null && workspaces != null) WorkspaceFeedNotice(feeds) { workspaceId ->
            pendingWorkspaceId = null
            pendingFeedId = workspaceId
            navigator.open(DesktopDestination.Workspaces)
        }
    }
}
