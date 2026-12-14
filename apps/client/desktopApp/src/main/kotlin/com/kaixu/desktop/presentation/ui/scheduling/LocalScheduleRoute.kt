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
import com.kaixu.domain.model.scheduling.CalendarQuery
import com.kaixu.domain.model.scheduling.CalendarWindowSnapshot
import com.kaixu.domain.model.scheduling.CalendarWorkspaceFilter
import com.kaixu.domain.model.tasks.TaskListSnapshot
import com.kaixu.domain.model.tasks.TaskQuery
import com.kaixu.domain.model.tasks.TaskScheduleState
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.tasks.TaskUseCases
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException

private val ScheduleZone = ZoneId.of("Asia/Shanghai")
private val ScheduleLocalZone = LocalZone.of("Asia/Shanghai")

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
    initialScopeMode: CalendarScopeMode = CalendarScopeMode.WEEK,
    initialPresentationMode: CalendarPresentationMode = CalendarPresentationMode.CALENDAR,
    initialDrawerOpen: Boolean = true,
    focusDateRequest: Pair<Long, String>? = null,
) {
    val activeFixedEventUseCases = fixedEventUseCases ?: remember(sources) { localFixedEventUseCases(sources) }
    val activeTaskUseCases = taskUseCases ?: remember(sources) { localTaskUseCases(sources) }
    val eventRevision by activeFixedEventUseCases.revision.collectAsState()
    val taskRevision by activeTaskUseCases.revision.collectAsState()

    val today = remember { LocalDate.now(ScheduleZone).toString() }
    val nowMillis = remember(eventRevision, taskRevision) { System.currentTimeMillis() }

    var scopeMode by rememberSaveable { mutableStateOf(initialScopeMode) }
    var presentationMode by rememberSaveable { mutableStateOf(initialPresentationMode) }
    var anchorDate by rememberSaveable { mutableStateOf(today) }
    var dateFocusSeq by remember { mutableIntStateOf(0) }
    LaunchedEffect(focusDateRequest) {
        val targetDate = focusDateRequest?.second ?: return@LaunchedEffect
        anchorDate = targetDate
        dateFocusSeq += 1
    }
    var workspaceFilter by rememberSaveable(stateSaver = workspaceFilterSaver) { mutableStateOf<CalendarWorkspaceFilter>(CalendarWorkspaceFilter.All) }
    var reload by remember { mutableIntStateOf(0) }

    var drawerOpen by rememberSaveable { mutableStateOf(initialDrawerOpen) }
    var drawerMode by remember { mutableStateOf(CalendarDrawerMode.TASK_LIST) }
    var restoreDrawerClosedOnExit by remember { mutableStateOf(false) }

    var taskBucket by rememberSaveable { mutableStateOf(CalendarTaskBucket.INCOMPLETE) }
    var taskFilterCriteria by remember { mutableStateOf(CalendarTaskFilterCriteria()) }
    var searchKeyword by rememberSaveable { mutableStateOf("") }
    var selectedBlockKey by remember { mutableStateOf<String?>(null) }
    var selectedSlot by remember { mutableStateOf<CalendarSlotSelection?>(null) }
    var editorDraft by remember { mutableStateOf(CalendarEditorDraft(date = today)) }

    val realWorkspaces by produceState<List<Workspace>>(emptyList(), sources, reload, eventRevision, taskRevision) {
        value = try {
            sources.workspaces.listWorkspaces(null)
                .filter { it.ownerUserId == sources.actorId }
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
        null, scopeMode, queryAnchorDate, workspaceFilter, reload, eventRevision, taskRevision, activeFixedEventUseCases,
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
        null, taskBucket, taskFilterCriteria, searchKeyword, reload, eventRevision, taskRevision, activeTaskUseCases,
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

    val totalIncompleteCount by produceState(0, reload, eventRevision, taskRevision, activeTaskUseCases) {
        value = try {
            activeTaskUseCases.queryTasks(
                query = TaskQuery(),
                nowMillis = System.currentTimeMillis(),
                zone = ScheduleLocalZone,
            ).counts.incompleteCount
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            0
        }
    }

    val workspaceChips = remember(realWorkspaces) { realWorkspaces.map { it.toChipModel() } }

    val displayedSnapshot = remember(calendarResult, nowMillis) {
        calendarResult?.getOrNull()?.toUiModel(nowMillis)
    }

    val displayedTasks = remember(taskSnapshot, taskFilterCriteria.scheduleOption) {
        val items = taskSnapshot?.items.orEmpty()
        val scheduleFiltered = when (taskFilterCriteria.scheduleOption) {
            CalendarTaskScheduleOption.ALL -> items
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
        editorDraft = draft
        drawerMode = CalendarDrawerMode.EDITOR
    }

    fun closeEditorToList() {
        drawerMode = CalendarDrawerMode.TASK_LIST
        selectedBlockKey = null
        selectedSlot = null
        if (restoreDrawerClosedOnExit) {
            restoreDrawerClosedOnExit = false
            drawerOpen = false
        }
    }

    val errorMessage = calendarResult?.exceptionOrNull()?.let { "读取日程失败，请重试。" }

    CalendarWorkspaceScreen(
        scopeMode = scopeMode,
        presentationMode = presentationMode,
        anchorDate = anchorDate,
        today = today,
        nowMillis = nowMillis,
        workspaceFilter = workspaceFilter,
        workspaces = workspaceChips,
        snapshot = displayedSnapshot,
        isLoading = calendarResult == null,
        errorMessage = errorMessage,
        drawerOpen = drawerOpen,
        drawerMode = drawerMode,
        tasks = displayedTasks,
        pendingTaskCount = totalIncompleteCount,
        taskBucket = taskBucket,
        taskFilterCriteria = taskFilterCriteria,
        searchKeyword = searchKeyword,
        selectedBlockKey = selectedBlockKey,
        selectedSlot = selectedSlot,
        editorDraft = editorDraft,
        canOpenFullRecord = !editorDraft.isCreating && editorDraft.editingRecordId != null,
        onScopeModeChange = { scopeMode = it },
        onPresentationModeChange = { next ->
            presentationMode = next
            if (next == CalendarPresentationMode.STREAM && drawerMode == CalendarDrawerMode.EDITOR) {
                drawerMode = CalendarDrawerMode.TASK_LIST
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
            selectedBlockKey = null
            openEditorWith(
                CalendarEditorDraft(
                    isCreating = true,
                    kind = CalendarEditorKind.FIXED_EVENT,
                    date = anchorDate,
                    startTimeText = "14:00",
                    endTimeText = "15:00",
                    workspaceId = (workspaceFilter as? CalendarWorkspaceFilter.Workspace)?.id,
                ),
            )
        },
        onToggleDrawer = {
            if (drawerOpen) {
                drawerOpen = false
                drawerMode = CalendarDrawerMode.TASK_LIST
                selectedBlockKey = null
                selectedSlot = null
                restoreDrawerClosedOnExit = false
            } else {
                drawerOpen = true
            }
        },
        onRetryLoad = { reload++ },
        onClickBlock = { block ->
            selectedBlockKey = block.key
            val editorKind = when (block.kind) {
                CalendarBlockKindUi.FIXED_EVENT, CalendarBlockKindUi.SHARED_EVENT -> CalendarEditorKind.FIXED_EVENT
                CalendarBlockKindUi.WORK_SESSION -> CalendarEditorKind.WORK_SESSION
            }
            openEditorWith(
                CalendarEditorDraft(
                    isCreating = false,
                    editingRecordId = block.recordId,
                    occurrence = block.occurrence,
                    editingRecordType = if (block.kind == CalendarBlockKindUi.WORK_SESSION) "SESSION" else "EVENT",
                    kind = editorKind,
                    title = block.title,
                    description = block.description.orEmpty(),
                    date = block.date,
                    startTimeText = millisToClock(block.sliceStartMillis),
                    endTimeText = millisToClock(block.sliceEndMillis),
                    workspaceId = block.workspaceId,
                    repeatEnabled = block.isRecurring,
                    linkedTaskId = block.taskId,
                    linkedTaskTitle = if (block.kind == CalendarBlockKindUi.WORK_SESSION) block.title else null,
                    readOnlyHint = when {
                        block.kind == CalendarBlockKindUi.SHARED_EVENT -> "共享事件仅成员可读，不可在此直接修改。"
                        block.workspaceArchived -> "所属工作区已归档，当前只读。"
                        block.occurrence?.canEdit == false -> "该课次只读。"
                        else -> null
                    },
                ),
            )
        },
        onClickDeadline = { deadline ->
            selectedBlockKey = null
            val matchedTask = displayedTasks.firstOrNull { it.id == deadline.taskId }
            openEditorWith(
                CalendarEditorDraft(
                    isCreating = false,
                    editingRecordId = deadline.taskId,
                    editingRecordType = "TASK",
                    kind = CalendarEditorKind.TASK,
                    title = matchedTask?.title ?: deadline.title,
                    description = matchedTask?.description.orEmpty(),
                    deadlineDateText = deadline.date,
                    estimatedMinutes = matchedTask?.estimatedMinutes,
                    workspaceId = deadline.workspaceId,
                    priority = deadline.priority,
                    readOnlyHint = if (deadline.workspaceArchived) "所属工作区已归档，当前只读。" else null,
                ),
            )
        },
        onClickSlot = { date, startMinute ->
            val endMinute = (startMinute + 60).coerceAtMost(24 * 60 - 1)
            selectedBlockKey = null
            selectedSlot = CalendarSlotSelection(date, startMinute, endMinute)
            openEditorWith(
                CalendarEditorDraft(
                    isCreating = true,
                    kind = CalendarEditorKind.FIXED_EVENT,
                    date = date,
                    startTimeText = minuteToClock(startMinute),
                    endTimeText = minuteToClock(endMinute),
                    workspaceId = (workspaceFilter as? CalendarWorkspaceFilter.Workspace)?.id,
                ),
                clearSlot = false,
            )
        },
        onTaskBucketChange = { taskBucket = it },
        onTaskFilterCriteriaChange = { taskFilterCriteria = it },
        onSearchKeywordChange = { searchKeyword = it },
        onToggleTaskComplete = {
            // UI 初版阶段不混入虚假内存状态，后续接入 TaskUseCases.complete / reopen。
        },
        onOpenTaskEditor = { task ->
            selectedBlockKey = null
            openEditorWith(
                CalendarEditorDraft(
                    isCreating = false,
                    editingRecordId = task.id,
                    editingRecordType = "TASK",
                    kind = CalendarEditorKind.TASK,
                    title = task.title,
                    description = task.description.orEmpty(),
                    deadlineDateText = task.deadlineDate.orEmpty(),
                    estimatedMinutes = task.estimatedMinutes,
                    workspaceId = task.workspaceId,
                    priority = task.priority,
                    readOnlyHint = if (task.workspaceArchived) "所属工作区已归档，当前只读。" else null,
                ),
            )
        },
        onScheduleTask = { task ->
            selectedBlockKey = null
            val duration = task.estimatedMinutes ?: 60
            val startMin = 19 * 60
            val endMin = (startMin + duration).coerceAtMost(23 * 60 + 45)
            openEditorWith(
                CalendarEditorDraft(
                    isCreating = true,
                    kind = CalendarEditorKind.WORK_SESSION,
                    title = task.title,
                    description = task.description.orEmpty(),
                    date = anchorDate,
                    startTimeText = minuteToClock(startMin),
                    endTimeText = minuteToClock(endMin),
                    workspaceId = task.workspaceId,
                    linkedTaskId = task.id,
                    linkedTaskTitle = task.title,
                ),
            )
        },
        onStartCreateTask = {
            selectedBlockKey = null
            openEditorWith(
                CalendarEditorDraft(
                    isCreating = true,
                    kind = CalendarEditorKind.TASK,
                    deadlineDateText = anchorDate,
                    workspaceId = (workspaceFilter as? CalendarWorkspaceFilter.Workspace)?.id,
                ),
            )
        },
        onEditorDraftChange = { editorDraft = it },
        onEditorBackToList = { closeEditorToList() },
        onEditorSave = {
            // UI 初版仅收起编辑态，后续接入正式用例落库。
            closeEditorToList()
        },
        onOpenFullRecord = {
            val id = editorDraft.editingRecordId ?: return@CalendarWorkspaceScreen
            val kind = when (editorDraft.editingRecordType) {
                "TASK" -> RecordKind.TASK
                "SESSION" -> RecordKind.SESSION
                else -> RecordKind.EVENT
            }
            val occurrence = editorDraft.occurrence
            onOpenRecord(
                LocalRecordTarget(
                    kind = kind,
                    id = occurrence?.seriesId ?: id,
                    occurrenceDate = occurrence?.originalDate,
                ),
            )
        },
        modifier = Modifier,
    )
}
