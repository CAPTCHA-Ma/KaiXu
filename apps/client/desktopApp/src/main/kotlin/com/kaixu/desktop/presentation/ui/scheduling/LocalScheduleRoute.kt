package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.kaixu.core.platform.CalendarDate
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.repository.DefaultFixedEventRepository
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.records.localTaskUseCases
import com.kaixu.desktop.presentation.ui.records.localWorkSessionUseCases
import com.kaixu.domain.model.scheduling.CalendarQuery
import com.kaixu.domain.model.scheduling.CalendarWindowSnapshot
import com.kaixu.domain.model.scheduling.CalendarWorkspaceFilter
import com.kaixu.domain.model.scheduling.matches
import com.kaixu.domain.model.tasks.TaskListSnapshot
import com.kaixu.domain.model.tasks.TaskQuery
import com.kaixu.domain.model.tasks.TaskScheduleState
import com.kaixu.domain.model.tasks.TaskWorkspaceFilter
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import com.kaixu.domain.usecase.tasks.TaskUseCases
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException

private val ScheduleZone = ZoneId.of("Asia/Shanghai")
private val ScheduleLocalZone = LocalZone.of("Asia/Shanghai")

private val taskFiltersSaver = listSaver<CalendarTaskFilterCriteria, String>(
    save = {
        val workspace = when (val filter = it.workspaceFilter) {
            TaskWorkspaceFilter.All -> "all"
            TaskWorkspaceFilter.Standalone -> "standalone"
            is TaskWorkspaceFilter.Workspace -> filter.workspaceId
        }
        listOf(workspace, it.deadlineOption.name, it.scheduleOption.name)
    },
    restore = {
        val workspace = when (val id = it[0]) {
            "all" -> TaskWorkspaceFilter.All
            "standalone" -> TaskWorkspaceFilter.Standalone
            else -> TaskWorkspaceFilter.Workspace(id)
        }
        CalendarTaskFilterCriteria(workspace, CalendarTaskDeadlineOption.valueOf(it[1]), CalendarTaskScheduleOption.valueOf(it[2]))
    },
)

private val workspaceFilterSaver = listSaver<CalendarWorkspaceFilter, String>(
    save = { filter ->
        when (filter) {
            CalendarWorkspaceFilter.All -> listOf("all")
            CalendarWorkspaceFilter.Standalone -> listOf("standalone")
            is CalendarWorkspaceFilter.Workspace -> listOf("workspace", filter.id)
        }
    },
    restore = { saved ->
        when (saved.first()) {
            "workspace" -> CalendarWorkspaceFilter.Workspace(saved[1])
            "standalone" -> CalendarWorkspaceFilter.Standalone
            else -> CalendarWorkspaceFilter.All
        }
    },
)

internal fun localFixedEventUseCases(sources: LocalDataSources): FixedEventUseCases = FixedEventUseCases(
    DefaultFixedEventRepository(
        source = sources.fixedEvents,
        workspaces = sources.workspaces,
        workSessions = sources.workSessions,
        tasks = sources.tasks,
        ownerUserId = sources.actorId,
        transaction = sources.transaction,
    ),
    defaultZone = ScheduleLocalZone,
)

internal data class ScheduleWorkspacePlanRequest(
    val requestId: Long,
    val workspaceId: String,
    val filterNeedsArrangement: Boolean = false,
    val planTaskId: String? = null,
)

/**
 * 桌面统一日历工作台路由：
 * 严格读取本地数据库正式仓储数据（FixedEventUseCases + TaskUseCases + WorkspaceDataSource），
 * 不混杂内存示例数据；左侧日历与右侧任务清单筛选条件各自独立维护。
 */
@Composable
internal fun LocalScheduleRoute(
    sources: LocalDataSources,
    onOpenRecord: (LocalRecordTarget) -> Unit,
    fixedEventUseCases: FixedEventUseCases? = null,
    taskUseCases: TaskUseCases? = null,
    workSessionUseCases: WorkSessionUseCases? = null,
    initialScopeMode: CalendarScopeMode = CalendarScopeMode.WEEK,
    initialPresentationMode: CalendarPresentationMode = CalendarPresentationMode.CALENDAR,
    initialDrawerOpen: Boolean = true,
    focusDateRequest: Pair<Long, String>? = null,
    focusWorkspaceRequest: Pair<Long, String>? = null,
    workspacePlanRequest: ScheduleWorkspacePlanRequest? = null,
    openWeeklyRequest: Pair<Long, Boolean>? = null,
    onExitWeeklyToCaller: (() -> Unit)? = null,
) {
    val activeFixedEventUseCases = fixedEventUseCases ?: remember(sources) { localFixedEventUseCases(sources) }
    val activeTaskUseCases = taskUseCases ?: remember(sources) { localTaskUseCases(sources) }
    val activeSessions = workSessionUseCases ?: remember(sources) { localWorkSessionUseCases(sources) }
    val scope = rememberCoroutineScope()
    val editor = remember(activeFixedEventUseCases, activeTaskUseCases, activeSessions) {
        CalendarDrawerEditor(scope, activeFixedEventUseCases, activeTaskUseCases, activeSessions)
    }
    val preferences = LocalCalendarPreferences.current
    val weeklyController = remember(sources, activeSessions, preferences) {
        CalendarWeeklyPlannerController(scope, sources, activeSessions, preferences)
    }
    var taskPlannerPreview by remember { mutableStateOf<Pair<List<CalendarPreviewSessionItem>, Set<String>>>(emptyList<CalendarPreviewSessionItem>() to emptySet()) }
    val sessionRevision by activeSessions.revision.collectAsState()
    val eventRevision by activeFixedEventUseCases.revision.collectAsState()
    val taskRevision by activeTaskUseCases.revision.collectAsState()

    val today = remember { LocalDate.now(ScheduleZone).toString() }
    val nowMillis = remember(eventRevision, taskRevision, sessionRevision) { System.currentTimeMillis() }

    var scopeMode by rememberSaveable { mutableStateOf(initialScopeMode) }
    var presentationMode by rememberSaveable { mutableStateOf(initialPresentationMode) }
    var anchorDate by rememberSaveable { mutableStateOf(today) }
    var dateFocusSeq by remember { mutableIntStateOf(0) }
    var handledFocus by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(focusDateRequest) {
        val (request, targetDate) = focusDateRequest ?: return@LaunchedEffect
        if (handledFocus == request) return@LaunchedEffect
        handledFocus = request
        anchorDate = targetDate
        dateFocusSeq += 1
    }
    var workspaceFilter by rememberSaveable(stateSaver = workspaceFilterSaver) { mutableStateOf<CalendarWorkspaceFilter>(CalendarWorkspaceFilter.All) }
    var reload by remember { mutableIntStateOf(0) }

    var drawerOpen by rememberSaveable { mutableStateOf(initialDrawerOpen) }
    var drawerMode by remember { mutableStateOf(CalendarDrawerMode.TASK_LIST) }
    var restoreDrawerClosedOnExit by remember { mutableStateOf(false) }
    var exitWeeklyReturnsToCaller by remember { mutableStateOf(false) }
    var handledWeeklyRequest by rememberSaveable { mutableLongStateOf(0L) }

    var taskBucket by rememberSaveable { mutableStateOf(CalendarTaskBucket.INCOMPLETE) }
    var taskFilterCriteria by rememberSaveable(stateSaver = taskFiltersSaver) { mutableStateOf(CalendarTaskFilterCriteria()) }
    var handledWorkspaceFocus by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(focusWorkspaceRequest) {
        val (request, targetWorkspaceId) = focusWorkspaceRequest ?: return@LaunchedEffect
        if (handledWorkspaceFocus == request) return@LaunchedEffect
        handledWorkspaceFocus = request
        workspaceFilter = CalendarWorkspaceFilter.Workspace(targetWorkspaceId)
        taskFilterCriteria = taskFilterCriteria.copy(
            workspaceFilter = TaskWorkspaceFilter.Workspace(targetWorkspaceId),
        )
    }
    var searchKeyword by rememberSaveable { mutableStateOf("") }
    var selectedBlockKey by remember { mutableStateOf<String?>(null) }
    var savedSessionId by remember(sources, presentationMode) { mutableStateOf<String?>(null) }
    var selectedSlot by remember { mutableStateOf<CalendarSlotSelection?>(null) }
    var handledWorkspacePlan by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(workspacePlanRequest) {
        val req = workspacePlanRequest ?: return@LaunchedEffect
        if (handledWorkspacePlan == req.requestId) return@LaunchedEffect
        handledWorkspacePlan = req.requestId
        presentationMode = CalendarPresentationMode.CALENDAR
        workspaceFilter = CalendarWorkspaceFilter.Workspace(req.workspaceId)
        drawerOpen = true
        restoreDrawerClosedOnExit = false
        taskBucket = CalendarTaskBucket.INCOMPLETE
        searchKeyword = ""
        taskFilterCriteria = CalendarTaskFilterCriteria(
            workspaceFilter = TaskWorkspaceFilter.Workspace(req.workspaceId),
            deadlineOption = CalendarTaskDeadlineOption.ALL,
            scheduleOption = if (req.filterNeedsArrangement) {
                CalendarTaskScheduleOption.NEEDS_ARRANGEMENT
            } else {
                CalendarTaskScheduleOption.ALL
            },
        )
        selectedBlockKey = null
        selectedSlot = null
        taskPlannerPreview = emptyList<CalendarPreviewSessionItem>() to emptySet()
        weeklyController.reset()
        exitWeeklyReturnsToCaller = false
        editor.cancel()
        drawerMode = CalendarDrawerMode.TASK_LIST
        if (req.planTaskId != null) {
            editor.planTask(CalendarTaskCardModel(id = req.planTaskId, title = "", workspaceId = req.workspaceId, canEdit = true, canPlan = true))
        }
    }

    val realWorkspaces by produceState<List<Workspace>>(emptyList(), sources, reload, eventRevision, taskRevision) {
        value = try {
            sources.workspaces.listWorkspaces(null)
                .filter { it.ownerUserId == sources.actorId || it.visibility == "SHARED" }
                .sortedWith(compareBy({ it.status == WorkspaceStatus.ARCHIVED }, { it.name }))
        } catch (_: Exception) {
            emptyList()
        }
    }

    val queryAnchorDate = remember(scopeMode, anchorDate) {
        when (scopeMode) {
            CalendarScopeMode.DAY -> anchorDate
            CalendarScopeMode.WEEK -> CalendarDate.weekStartMonday(anchorDate)
        }
    }

    val calendarResult by produceState<Result<CalendarWindowSnapshot>?>(
        null, scopeMode, queryAnchorDate, workspaceFilter, reload, eventRevision, taskRevision, sessionRevision, activeFixedEventUseCases,
    ) {
        value = null
        value = try {
            Result.success(
                activeFixedEventUseCases.queryCalendar(
                    query = CalendarQuery(
                        mode = scopeMode.toDomainMode(),
                        anchorDate = queryAnchorDate,
                        workspaceFilter = workspaceFilter,
                    ),
                    nowMillis = System.currentTimeMillis(),
                    zone = ScheduleLocalZone,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    val taskSnapshot by produceState<TaskListSnapshot?>(
        null, taskBucket, taskFilterCriteria, searchKeyword, reload, eventRevision, taskRevision, sessionRevision, activeTaskUseCases,
    ) {
        value = try {
            activeTaskUseCases.queryTasks(
                query = TaskQuery(
                    workspaceFilter = taskFilterCriteria.workspaceFilter,
                    statuses = taskBucket.toDomainStatuses(),
                    deadlineFilter = taskFilterCriteria.deadlineOption.toDomainFilter(),
                    keyword = searchKeyword,
                ),
                nowMillis = System.currentTimeMillis(),
                zone = ScheduleLocalZone,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    val incompleteTasks by produceState<List<CalendarTaskCardModel>>(
        emptyList(), reload, eventRevision, taskRevision, activeTaskUseCases,
    ) {
        value = try {
            activeTaskUseCases.queryTasks(
                query = TaskQuery(),
                nowMillis = System.currentTimeMillis(),
                zone = ScheduleLocalZone,
            ).items.map { it.toUiModel() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }

    val workspaceChips = remember(realWorkspaces) { realWorkspaces.map { it.toChipModel() } }

    val displayedSnapshot = remember(calendarResult, nowMillis) {
        calendarResult?.getOrNull()?.toUiModel(nowMillis)
    }

    // 用重新读取的首日切片定位，避免跨日安排选中第二天，也不在界面拼接领域层的切片键。
    LaunchedEffect(savedSessionId, displayedSnapshot, anchorDate) {
        val id = savedSessionId ?: return@LaunchedEffect
        val column = displayedSnapshot?.columns?.firstOrNull { it.date == anchorDate } ?: return@LaunchedEffect
        val target = column.slices.firstOrNull {
            it.kind == CalendarBlockKindUi.WORK_SESSION && it.recordId == id
        } ?: return@LaunchedEffect
        selectedBlockKey = target.key
        savedSessionId = null
    }

    val displayedTasks = remember(taskSnapshot, taskFilterCriteria.scheduleOption) {
        val items = taskSnapshot?.items.orEmpty()
        val scheduleFiltered = when (taskFilterCriteria.scheduleOption) {
            CalendarTaskScheduleOption.ALL -> items
            CalendarTaskScheduleOption.NEEDS_ARRANGEMENT -> items.filter {
                it.scheduleState == TaskScheduleState.UNSCHEDULED || (it.unplannedMinutes ?: 0) > 0
            }
            CalendarTaskScheduleOption.UNSCHEDULED -> items.filter { it.scheduleState == TaskScheduleState.UNSCHEDULED }
            CalendarTaskScheduleOption.SCHEDULED -> items.filter { it.scheduleState == TaskScheduleState.HAS_SESSIONS }
        }
        scheduleFiltered.map { it.toUiModel() }
    }

    fun openEditorWith(draft: CalendarEditorDraft, clearSlot: Boolean = true) {
        if (!drawerOpen) {
            restoreDrawerClosedOnExit = true
            drawerOpen = true
        }
        if (clearSlot) selectedSlot = null
        editor.reset(draft)
        drawerMode = CalendarDrawerMode.EDITOR
    }

    fun closeEditorToList() {
        drawerMode = CalendarDrawerMode.TASK_LIST
        selectedBlockKey = null
        selectedSlot = null
        taskPlannerPreview = emptyList<CalendarPreviewSessionItem>() to emptySet()
        if (restoreDrawerClosedOnExit) {
            restoreDrawerClosedOnExit = false
            drawerOpen = false
        }
    }

    fun openWeeklyPlanner(returnToCaller: Boolean = false) {
        editor.leave {
            editor.cancel()
            selectedBlockKey = null
            selectedSlot = null
            taskPlannerPreview = emptyList<CalendarPreviewSessionItem>() to emptySet()
            if (!drawerOpen) {
                restoreDrawerClosedOnExit = true
                drawerOpen = true
            }
            exitWeeklyReturnsToCaller = returnToCaller
            weeklyController.open()
            drawerMode = CalendarDrawerMode.WEEKLY_PLANNER
        }
    }

    fun closeWeeklyPlanner() {
        val shouldReturn = exitWeeklyReturnsToCaller
        exitWeeklyReturnsToCaller = false
        weeklyController.reset()
        closeEditorToList()
        if (shouldReturn) onExitWeeklyToCaller?.invoke()
    }

    LaunchedEffect(openWeeklyRequest) {
        val (requestId, returnToCaller) = openWeeklyRequest ?: return@LaunchedEffect
        if (handledWeeklyRequest == requestId) return@LaunchedEffect
        handledWeeklyRequest = requestId
        openWeeklyPlanner(returnToCaller = returnToCaller)
    }

    // 单任务智能排期 / 时段管理统一在右侧抽屉内展开，绝不弹出大型独立窗口。
    val hasInlineTaskPlanner = editor.planning != null || editor.managing != null
    LaunchedEffect(hasInlineTaskPlanner) {
        if (hasInlineTaskPlanner && !drawerOpen) {
            restoreDrawerClosedOnExit = true
            drawerOpen = true
        }
        if (!hasInlineTaskPlanner) {
            taskPlannerPreview = emptyList<CalendarPreviewSessionItem>() to emptySet()
        }
    }
    val effectiveDrawerMode = if (hasInlineTaskPlanner) CalendarDrawerMode.TASK_PLANNER else drawerMode
    val inWeek = effectiveDrawerMode == CalendarDrawerMode.WEEKLY_PLANNER
    LaunchedEffect(weeklyController.reveal, inWeek) {
        val moved = weeklyController.reveal ?: return@LaunchedEffect
        if (inWeek) {
            val date = dayOf(moved.startsAt)
            if (scopeMode == CalendarScopeMode.DAY || date.monday() != LocalDate.parse(anchorDate).monday()) {
                anchorDate = date.toString()
                dateFocusSeq++
            }
        }
    }
    LaunchedEffect(weeklyController.focused, weeklyController.plan, inWeek) {
        if (!inWeek || weeklyController.savedCount != 0) return@LaunchedEffect
        val focusedId = weeklyController.focused ?: return@LaunchedEffect
        val activePlan = weeklyController.plan ?: return@LaunchedEffect
        val slots = activePlan.visible.filter { it.taskId == focusedId }.ifEmpty {
            (activePlan.proposed + activePlan.existing)
                .filter { it.taskId == focusedId && it.status != com.kaixu.domain.model.scheduling.WorkSessionStatus.CANCELLED }
                .sortedBy { it.startsAt }
        }
        if (slots.isEmpty()) return@LaunchedEffect
        val anchor = LocalDate.parse(anchorDate)
        val hasVisibleInCurrentView = slots.any { slot ->
            val slotDay = dayOf(slot.startsAt)
            when (scopeMode) {
                CalendarScopeMode.DAY -> slotDay == anchor
                CalendarScopeMode.WEEK -> slotDay.monday() == anchor.monday()
            }
        }
        if (!hasVisibleInCurrentView) {
            anchorDate = dayOf(slots.first().startsAt).toString()
            dateFocusSeq++
        }
    }

    val palette = com.kaixu.desktop.presentation.theme.currentKaiXuPalette
    val activePreviewOverlay = when (effectiveDrawerMode) {
        CalendarDrawerMode.WEEKLY_PLANNER -> weeklyController.buildPreviewOverlay(palette.liveAccent, palette.subtle, workspaceFilter)
        CalendarDrawerMode.TASK_PLANNER -> taskPlannerPreview
        CalendarDrawerMode.EDITOR -> editor.currentSessionPreview()
        else -> emptyList<CalendarPreviewSessionItem>() to emptySet()
    }
    val focusedTask = weeklyController.focused.takeIf { inWeek && weeklyController.savedCount == 0 }
    val renderedSnapshot = remember(displayedSnapshot, activePreviewOverlay, focusedTask) {
        displayedSnapshot?.withPreviewOverlay(activePreviewOverlay.first, activePreviewOverlay.second, focusedTask)
    }
    val effectiveSelectedBlockKey = if (effectiveDrawerMode == CalendarDrawerMode.WEEKLY_PLANNER) {
        weeklyController.active?.let { activeId ->
            renderedSnapshot?.columns?.firstNotNullOfOrNull { col ->
                col.slices.firstOrNull { it.isPreview && it.previewSessionId == activeId }?.key
            }
        }
    } else {
        selectedBlockKey
    }

    fun openExisting(target: LocalRecordTarget, blockKey: String? = null) {
        editor.leave {
            editor.open(target) { draft ->
                selectedBlockKey = blockKey
                openEditorWith(draft)
            }
        }
    }

    fun cancelEditor() {
        if (editor.busy) return
        editor.cancel()
        closeEditorToList()
    }

    val revoked = sources.sync?.revocations?.collectAsState()?.value
    LaunchedEffect(revoked) {
        if (revoked != null && revoked > 0L) {
            editor.invalidate()
            closeEditorToList()
            reload++
        }
    }

    fun onEditorSaved() {
        val saved = editor.draft
        val sessionId = if (saved.kind == CalendarEditorKind.WORK_SESSION) saved.session?.id else null
        val sessionDate = if (sessionId != null && saved.date.isNotBlank()) saved.date else null
        closeEditorToList()
        if (sessionId != null && sessionDate != null) {
            anchorDate = sessionDate
            savedSessionId = sessionId
            dateFocusSeq++
        }
    }

    editor.Dialogs(onSaved = ::onEditorSaved)
    val errorMessage = calendarResult?.exceptionOrNull()?.let { "读取日程失败，请重试。" }

    CalendarWorkspaceScreen(
        onWeekly = { openWeeklyPlanner() },
        weeklyPlanner = weeklyController.takeIf { inWeek },
        previewModeActive = effectiveDrawerMode == CalendarDrawerMode.WEEKLY_PLANNER || effectiveDrawerMode == CalendarDrawerMode.TASK_PLANNER,
        weeklyDrawerContent = {
            CalendarWeeklyPlannerDrawer(
                controller = weeklyController,
                accountSync = sources.sync != null,
                onExit = ::closeWeeklyPlanner,
                onBreakdown = { onOpenRecord(LocalRecordTarget(RecordKind.TASK, it)) },
                onNavigateToDate = { targetDate ->
                    anchorDate = targetDate
                    dateFocusSeq++
                },
            )
        },
        taskPlannerDrawerContent = {
            val manageRequest = editor.managing
            val planRequest = editor.planning
            when {
                manageRequest != null -> SessionManagementDialog(
                    request = manageRequest,
                    cases = activeSessions,
                    embedInDrawer = true,
                    onPreviewChanged = { items, superseded -> taskPlannerPreview = items to superseded },
                    onDismiss = editor::dismissSession,
                ) { action, session ->
                    editor.reset()
                    closeEditorToList()
                    if (action == SessionOperation.EDIT) {
                        anchorDate = ScheduleLocalZone.localDateOf(session.startsAt)
                        savedSessionId = session.id
                        dateFocusSeq++
                    }
                }
                planRequest != null -> WorkSessionPlannerDialog(
                    taskId = planRequest.taskId,
                    useCases = activeSessions,
                    fromDate = anchorDate,
                    initialDraft = planRequest.draft,
                    embedInDrawer = true,
                    onPreviewChanged = { items, superseded -> taskPlannerPreview = items to superseded },
                    onDismiss = editor::dismissPlanner,
                    onSaved = { sessions ->
                        val first = sessions.minBy { it.startsAt }
                        editor.reset()
                        closeEditorToList()
                        anchorDate = ScheduleLocalZone.localDateOf(first.startsAt)
                        savedSessionId = first.id
                        dateFocusSeq++
                        if (!workspaceFilter.matches(planRequest.workspaceId)) workspaceFilter = CalendarWorkspaceFilter.All
                    },
                )
            }
        },
        scopeMode = scopeMode,
        presentationMode = presentationMode,
        anchorDate = anchorDate,
        today = today,
        nowMillis = nowMillis,
        workspaceFilter = workspaceFilter,
        workspaces = workspaceChips,
        snapshot = renderedSnapshot,
        isLoading = calendarResult == null,
        errorMessage = errorMessage,
        drawerOpen = drawerOpen,
        drawerMode = effectiveDrawerMode,
        tasks = displayedTasks,
        pendingTaskCount = incompleteTasks.size,
        taskBucket = taskBucket,
        taskFilterCriteria = taskFilterCriteria,
        searchKeyword = searchKeyword,
        selectedBlockKey = effectiveSelectedBlockKey,
        selectedSlot = selectedSlot,
        editor = editor,
        availableTasks = remember(incompleteTasks) { incompleteTasks.filter { it.canPlan } },
        onScopeModeChange = { scopeMode = it },
        onPresentationModeChange = { next ->
            editor.leave {
                presentationMode = next
                if (next == CalendarPresentationMode.STREAM && drawerMode == CalendarDrawerMode.EDITOR) cancelEditor()
            }
        },
        onStepWeek = { dir ->
            anchorDate = LocalDate.parse(anchorDate).plusWeeks(dir.toLong()).toString()
        },
        onJumpToToday = {
            anchorDate = today
            dateFocusSeq++
        },
        onSelectDate = { clickedDate ->
            anchorDate = clickedDate
            dateFocusSeq++
        },
        onScrollFocusDate = { scrolledDate ->
            if (anchorDate != scrolledDate) {
                anchorDate = scrolledDate
            }
        },
        dateFocusSeq = dateFocusSeq,
        onWorkspaceFilterChange = { workspaceFilter = it },
        onCreateClick = {
            editor.leave {
                selectedBlockKey = null
                openEditorWith(
                    CalendarEditorDraft(
                        kind = CalendarEditorKind.FIXED_EVENT,
                        date = anchorDate,
                        startTimeText = "14:00",
                        endTimeText = "15:00",
                        workspaceId = (workspaceFilter as? CalendarWorkspaceFilter.Workspace)?.id,
                    ),
                )
            }
        },
        onToggleDrawer = {
            if (effectiveDrawerMode == CalendarDrawerMode.WEEKLY_PLANNER) {
                closeWeeklyPlanner()
            } else {
                editor.leave {
                    if (drawerOpen) {
                        editor.cancel()
                        drawerOpen = false
                        drawerMode = CalendarDrawerMode.TASK_LIST
                        selectedBlockKey = null
                        selectedSlot = null
                        restoreDrawerClosedOnExit = false
                    } else {
                        drawerOpen = true
                    }
                }
            }
        },
        onRetryLoad = { reload++ },
        onClickBlock = { block ->
            if (block.isPreview && effectiveDrawerMode == CalendarDrawerMode.WEEKLY_PLANNER) {
                if (presentationMode == CalendarPresentationMode.STREAM) {
                    anchorDate = dayOf(block.sliceStartMillis).toString()
                    presentationMode = CalendarPresentationMode.CALENDAR
                }
                block.previewSessionId?.let(weeklyController::selectPreviewSession)
            } else if (!block.isPreview) {
                openExisting(block.target, block.key)
            }
        },
        onClickDeadline = { openExisting(LocalRecordTarget(RecordKind.TASK, it.taskId)) },
        onClickSlot = { date, startMinute ->
            editor.leave {
                val endMinute = (startMinute + 60).coerceAtMost(24 * 60 - 1)
                selectedBlockKey = null
                selectedSlot = CalendarSlotSelection(date, startMinute, endMinute)
                openEditorWith(
                    CalendarEditorDraft(
                        kind = CalendarEditorKind.FIXED_EVENT,
                        date = date,
                        startTimeText = minuteToClock(startMinute),
                        endTimeText = minuteToClock(endMinute),
                        workspaceId = (workspaceFilter as? CalendarWorkspaceFilter.Workspace)?.id,
                    ),
                    clearSlot = false,
                )
            }
        },
        onTaskBucketChange = { taskBucket = it },
        onTaskFilterCriteriaChange = { taskFilterCriteria = it },
        onSearchKeywordChange = { searchKeyword = it },
        onToggleTaskComplete = { editor.toggleTask(it) },
        onOpenTaskEditor = { openExisting(LocalRecordTarget(RecordKind.TASK, it.id)) },
        onStartCreateTask = {
            editor.leave {
                selectedBlockKey = null
                openEditorWith(
                    CalendarEditorDraft(
                        kind = CalendarEditorKind.TASK,
                        date = anchorDate,
                        deadlineDateText = anchorDate,
                        workspaceId = (workspaceFilter as? CalendarWorkspaceFilter.Workspace)?.id,
                    ),
                )
            }
        },
        onEditorBackToList = ::cancelEditor,
        onEditorSave = { editor.save(::onEditorSaved) },
        onOpenFullRecord = {
            editor.draft.target?.let { target ->
                editor.leave {
                    if (restoreDrawerClosedOnExit) closeEditorToList()
                    onOpenRecord(target)
                }
            }
        },
        modifier = Modifier,
    )
}
