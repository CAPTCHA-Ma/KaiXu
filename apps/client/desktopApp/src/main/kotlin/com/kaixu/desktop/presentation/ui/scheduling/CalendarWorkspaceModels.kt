package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.ui.graphics.Color
import com.kaixu.core.platform.CalendarDate
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.records.RepeatUntilInput
import com.kaixu.domain.model.scheduling.CalendarBlockKind
import com.kaixu.domain.model.scheduling.CalendarDaySlice
import com.kaixu.domain.model.scheduling.CalendarDeadlineItem
import com.kaixu.domain.model.scheduling.CalendarViewMode
import com.kaixu.domain.model.scheduling.CalendarWindowSnapshot
import com.kaixu.domain.model.scheduling.FixedEventDetail
import com.kaixu.domain.model.scheduling.MilestoneRef
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionDetail
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.model.tasks.TaskDeadlineFilter
import com.kaixu.domain.model.tasks.TaskListItem
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.TaskWorkspaceFilter
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.validation.scheduling.ShanghaiTime

/** 范围分类维度：与日历网格、平铺视图共用。 */
internal enum class CalendarScopeMode {
    DAY,
    WEEK,
    ;

    fun toDomainMode(): CalendarViewMode = when (this) {
        DAY -> CalendarViewMode.DAY
        WEEK -> CalendarViewMode.WEEK
    }
}

/** 视图呈现维度：日历网格 vs 自上而下按日平铺。 */
internal enum class CalendarPresentationMode {
    CALENDAR,
    STREAM,
}

/** 右侧工作抽屉状态：常态展示任务清单，交互态原地切换为新建/编辑、周智能排程或单任务排期面板。 */
internal enum class CalendarDrawerMode {
    TASK_LIST,
    EDITOR,
    WEEKLY_PLANNER,
    TASK_PLANNER,
}

internal enum class CalendarEditorKind {
    TASK,
    FIXED_EVENT,
    WORK_SESSION,
}

/** 任务清单主分类：未完成 / 已完成。 */
internal enum class CalendarTaskBucket {
    INCOMPLETE,
    COMPLETED,
    ;

    fun toDomainStatuses(): Set<TaskStatus> = when (this) {
        INCOMPLETE -> setOf(TaskStatus.TODO, TaskStatus.IN_PROGRESS)
        COMPLETED -> setOf(TaskStatus.COMPLETED)
    }
}

/** 任务清单下拉筛选：截止日期维度。 */
internal enum class CalendarTaskDeadlineOption(val label: String) {
    ALL("全部截止"),
    TODAY("今天截止"),
    UPCOMING_SEVEN_DAYS("近 7 天"),
    OVERDUE("已逾期"),
    NO_DEADLINE("无截止"),
    ;

    fun toDomainFilter(): TaskDeadlineFilter = when (this) {
        ALL -> TaskDeadlineFilter.All
        TODAY -> TaskDeadlineFilter.Today
        UPCOMING_SEVEN_DAYS -> TaskDeadlineFilter.UpcomingSevenDays
        OVERDUE -> TaskDeadlineFilter.Overdue
        NO_DEADLINE -> TaskDeadlineFilter.NoDeadline
    }
}

/** 任务清单下拉筛选：排期状态维度。 */
internal enum class CalendarTaskScheduleOption(val label: String) {
    ALL("全部排期"),
    NEEDS_ARRANGEMENT("待安排"),
    UNSCHEDULED("仅未排期"),
    SCHEDULED("已排时段"),
}

/** 任务清单下拉筛选组合条件（叠加在 未完成 / 已完成 主分类之上，独立于左侧日历工作区筛选）。 */
internal data class CalendarTaskFilterCriteria(
    val workspaceFilter: TaskWorkspaceFilter = TaskWorkspaceFilter.All,
    val deadlineOption: CalendarTaskDeadlineOption = CalendarTaskDeadlineOption.ALL,
    val scheduleOption: CalendarTaskScheduleOption = CalendarTaskScheduleOption.ALL,
) {
    val activeCount: Int
        get() = (if (workspaceFilter != TaskWorkspaceFilter.All) 1 else 0) +
            (if (deadlineOption != CalendarTaskDeadlineOption.ALL) 1 else 0) +
            (if (scheduleOption != CalendarTaskScheduleOption.ALL) 1 else 0)

    val isDefault: Boolean get() = activeCount == 0
}

internal enum class CalendarBlockKindUi {
    FIXED_EVENT,
    SHARED_EVENT,
    WORK_SESSION,
}

internal data class CalendarWorkspaceChipModel(
    val id: String,
    val name: String,
    val isArchived: Boolean = false,
    val isCourse: Boolean = false,
)

internal data class CalendarBlockCardModel(
    val key: String,
    val recordId: String,
    val target: LocalRecordTarget,
    val kind: CalendarBlockKindUi,
    val title: String,
    val sliceStartMillis: Long,
    val sliceEndMillis: Long,
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int,
    val columnIndex: Int = 0,
    val columnCount: Int = 1,
    val continuesFromPreviousDay: Boolean = false,
    val continuesToNextDay: Boolean = false,
    val workspaceName: String? = null,
    val isRecurring: Boolean = false,
    val isOngoing: Boolean = false,
    val isCompleted: Boolean = false,
    val isPreview: Boolean = false,
    val isLocked: Boolean = false,
    val isDimmed: Boolean = false,
    val previewAccent: Color? = null,
    val previewWarning: String? = null,
    val previewSessionId: String? = null,
    val previewIsDraft: Boolean = false,
    val milestoneSummary: String? = null,
    val taskId: String? = null,
)

/** 叠加在现有日历画布上的智能排程预览时段条目。 */
internal data class CalendarPreviewSessionItem(
    val sessionId: String,
    val taskId: String?,
    val title: String,
    val startsAt: Long,
    val endsAt: Long,
    val accent: Color? = null,
    val isDraft: Boolean = true,
    val milestoneSummary: String? = null,
    val isLocked: Boolean = false,
    val warning: String? = null,
)

/** 将智能排程预览时段无损叠加至当前日历窗口快照，并按列重新分配不重叠泳道。 */
internal fun CalendarSnapshotUiModel.withPreviewOverlay(
    previews: List<CalendarPreviewSessionItem>,
    supersededSessionIds: Set<String>,
    focusedTask: String? = null,
): CalendarSnapshotUiModel {
    if (focusedTask == null && previews.isEmpty() && supersededSessionIds.isEmpty()) return this
    val updatedColumns = columns.map { day ->
        val kept = day.slices.filterNot {
            it.kind == CalendarBlockKindUi.WORK_SESSION && it.recordId in supersededSessionIds
        }
        val overlaid = previews.mapNotNull { item ->
            val sliceStart = maxOf(item.startsAt, day.dayStartMillis)
            val sliceEnd = minOf(item.endsAt, day.dayEndMillis)
            if (sliceStart >= sliceEnd) return@mapNotNull null
            val startMinute = ((sliceStart - day.dayStartMillis) / 60_000L).toInt().coerceIn(0, 24 * 60 - 1)
            val endMinute = ((sliceEnd - day.dayStartMillis + 59_999L) / 60_000L).toInt().coerceIn(startMinute + 1, 24 * 60)
            CalendarBlockCardModel(
                key = "preview-${item.sessionId}-${day.date}",
                recordId = item.sessionId,
                target = LocalRecordTarget(RecordKind.SESSION, item.sessionId),
                kind = CalendarBlockKindUi.WORK_SESSION,
                title = item.title,
                milestoneSummary = item.milestoneSummary,
                sliceStartMillis = sliceStart,
                sliceEndMillis = sliceEnd,
                startMinuteOfDay = startMinute,
                endMinuteOfDay = endMinute,
                continuesFromPreviousDay = item.startsAt < day.dayStartMillis,
                continuesToNextDay = item.endsAt > day.dayEndMillis,
                isPreview = true,
                isLocked = item.isLocked,
                taskId = item.taskId,
                previewAccent = item.accent,
                previewWarning = item.warning,
                previewSessionId = item.sessionId,
                previewIsDraft = item.isDraft,
            )
        }
        val combined = (kept + overlaid).sortedWith(
            compareBy<CalendarBlockCardModel>({ it.startMinuteOfDay }, { it.endMinuteOfDay }, { !it.isPreview }, { it.key }),
        )
        val slices = combined.assignOverlayLanes()
        if (focusedTask == null) day.copy(slices = slices) else day.copy(
            slices = slices.map { it.copy(isDimmed = it.taskId != focusedTask) },
            deadlines = day.deadlines.map { it.copy(isDimmed = it.taskId != focusedTask) },
        )
    }
    return copy(columns = updatedColumns)
}

private fun List<CalendarBlockCardModel>.assignOverlayLanes(): List<CalendarBlockCardModel> {
    if (isEmpty()) return this
    val result = ArrayList<CalendarBlockCardModel>(size)
    val laneEnds = mutableListOf<Int>()
    val cluster = mutableListOf<Pair<CalendarBlockCardModel, Int>>()
    fun flush() {
        val total = laneEnds.size.coerceAtLeast(1)
        cluster.forEach { (block, lane) ->
            result.add(block.copy(columnIndex = lane, columnCount = total))
        }
        cluster.clear()
        laneEnds.clear()
    }
    for (block in this) {
        val visualEnd = maxOf(block.endMinuteOfDay, block.startMinuteOfDay + 26)
        if (laneEnds.all { it <= block.startMinuteOfDay }) flush()
        val lane = laneEnds.indexOfFirst { it <= block.startMinuteOfDay }.let { if (it < 0) laneEnds.size else it }
        if (lane == laneEnds.size) laneEnds.add(visualEnd) else laneEnds[lane] = visualEnd
        cluster.add(block to lane)
    }
    flush()
    return result
}

internal data class CalendarDeadlineChipModel(
    val key: String,
    val taskId: String,
    val title: String,
    val timeLabel: String,
    val isOverdue: Boolean = false,
    val isDimmed: Boolean = false,
)

internal data class CalendarDayUiColumn(
    val date: String,
    val dayStartMillis: Long,
    val dayEndMillis: Long,
    val slices: List<CalendarBlockCardModel>,
    val deadlines: List<CalendarDeadlineChipModel>,
)

internal data class CalendarTaskCardModel(
    val id: String,
    val title: String,
    val workspaceId: String? = null,
    val workspaceName: String? = null,
    val canEdit: Boolean,
    val priority: TaskPriority = TaskPriority.NORMAL,
    val status: TaskStatus = TaskStatus.TODO,
    val deadlineDate: String? = null,
    val deadlineLabel: String = "无截止",
    val isOverdue: Boolean = false,
    val estimatedMinutes: Int? = null,
    val activeSessionCount: Int = 0,
    val isScheduled: Boolean = false,
    val canPlan: Boolean = canEdit,
    val unplannedMinutes: Int? = null,
) {
    val isCompleted: Boolean get() = status == TaskStatus.COMPLETED
}

internal data class CalendarSlotSelection(
    val date: String,
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int,
)

internal data class CalendarEditorDraft(
    val target: LocalRecordTarget? = null,
    val event: FixedEventDetail? = null,
    val task: Task? = null,
    val session: WorkSession? = null,
    val sessionDetail: WorkSessionDetail? = null,
    val kind: CalendarEditorKind = CalendarEditorKind.TASK,
    val title: String = "",
    val description: String = "",
    val date: String = "",
    val endDate: String? = null,
    val startTimeText: String = "14:00",
    val endTimeText: String = "15:00",
    val deadlineDateText: String = "",
    val deadlineTimeText: String = "",
    val estimatedMinutes: Int? = 60,
    val workspaceId: String? = null,
    val priority: TaskPriority = TaskPriority.NORMAL,
    val repeatEnabled: Boolean = false,
    val repeatWeekdays: Set<Int> = emptySet(),
    val repeatUntil: RepeatUntilInput = RepeatUntilInput(),
    val reminderMinutes: Int? = null,
    val workspaceName: String? = null,
    val linkedTaskId: String? = null,
    val linkedTaskTitle: String? = null,
    val milestones: List<MilestoneRef> = emptyList(),
    val readOnlyHint: String? = null,
    val draftId: String = java.util.UUID.randomUUID().toString(),
) {
    val isCreating get() = target == null
    val isOccurrence get() = event?.supportsScopeSelection == true
    val ruleChanged get() = isOccurrence &&
        (repeatWeekdays != event?.initialDraft?.repeatWeekdays || repeatUntil.changedByUser(event?.initialDraft?.repeatUntil))
    val repeatError get() = if (kind == CalendarEditorKind.FIXED_EVENT && repeatEnabled)
        repeatUntil.rangeError(date, event) else null
}

internal data class CalendarSnapshotUiModel(
    val dates: List<String>,
    val columns: List<CalendarDayUiColumn>,
)

internal fun CalendarWindowSnapshot.toUiModel(nowMillis: Long): CalendarSnapshotUiModel {
    val mappedColumns = days.map { day ->
        CalendarDayUiColumn(
            date = day.date,
            dayStartMillis = day.dayStartMillis,
            dayEndMillis = day.dayEndMillis,
            slices = day.slices.map { it.toUiModel(nowMillis) },
            deadlines = day.deadlines.map { it.toUiModel() },
        )
    }
    return CalendarSnapshotUiModel(
        dates = spec.dates,
        columns = mappedColumns,
    )
}

internal fun CalendarDaySlice.toUiModel(nowMillis: Long): CalendarBlockCardModel {
    val mappedKind = when (block.kind) {
        CalendarBlockKind.FIXED_EVENT -> CalendarBlockKindUi.FIXED_EVENT
        CalendarBlockKind.SHARED_EVENT -> CalendarBlockKindUi.SHARED_EVENT
        CalendarBlockKind.WORK_SESSION -> CalendarBlockKindUi.WORK_SESSION
    }
    val completed = block.workSessionStatus == WorkSessionStatus.COMPLETED
    val ongoing = !completed && nowMillis in block.startsAt until block.endsAt
    return CalendarBlockCardModel(
        key = sliceKey,
        taskId = block.taskId,
        recordId = block.recordId,
        target = LocalRecordTarget(
            kind = if (block.kind == CalendarBlockKind.WORK_SESSION) RecordKind.SESSION else RecordKind.EVENT,
            id = block.seriesId ?: block.recordId,
            occurrenceDate = block.originalDate,
        ),
        kind = mappedKind,
        title = block.title,
        milestoneSummary = block.milestoneSummary,
        sliceStartMillis = sliceStartMillis,
        sliceEndMillis = sliceEndMillis,
        startMinuteOfDay = startMinuteOfDay,
        endMinuteOfDay = endMinuteOfDay,
        columnIndex = columnIndex,
        columnCount = columnCount,
        continuesFromPreviousDay = continuesFromPreviousDay,
        continuesToNextDay = continuesToNextDay,
        workspaceName = block.workspaceName,
        isRecurring = block.isRecurring,
        isOngoing = ongoing,
        isCompleted = completed,
    )
}

internal fun CalendarDeadlineItem.toUiModel(): CalendarDeadlineChipModel {
    val label = when (val dl = deadline) {
        is TaskDeadline.DateOnly -> "当天截止"
        is TaskDeadline.ExactTime -> "${ShanghaiTime.format(dl.epochMillis).substring(11)} 截止"
        TaskDeadline.None -> "无截止"
    }
    return CalendarDeadlineChipModel(
        key = key,
        taskId = taskId,
        title = title,
        timeLabel = label,
        isOverdue = isOverdue,
    )
}

internal fun TaskListItem.toUiModel(): CalendarTaskCardModel {
    val dl = task.deadline
    val dlDate = when (dl) {
        is TaskDeadline.DateOnly -> dl.date
        is TaskDeadline.ExactTime -> ShanghaiTime.localDateOf(dl.epochMillis)
        TaskDeadline.None -> null
    }
    val dlLabel = when (dl) {
        TaskDeadline.None -> "无截止"
        is TaskDeadline.DateOnly -> "${dl.date.substring(5).replace('-', '/')} 截止"
        is TaskDeadline.ExactTime -> {
            val formatted = ShanghaiTime.format(dl.epochMillis)
            "${formatted.substring(5, 10).replace('-', '/')} ${formatted.substring(11)}"
        }
    }
    return CalendarTaskCardModel(
        id = task.id,
        title = task.title,
        workspaceId = task.workspaceId,
        workspaceName = workspaceName,
        canEdit = canEdit,
        canPlan = canPlan,
        unplannedMinutes = unplannedMinutes,
        priority = task.priority,
        status = task.status,
        deadlineDate = dlDate,
        deadlineLabel = dlLabel,
        isOverdue = isOverdue,
        estimatedMinutes = task.estimatedMinutes,
        activeSessionCount = activeSessionCount,
        isScheduled = activeSessionCount > 0,
    )
}

internal fun Workspace.toChipModel(): CalendarWorkspaceChipModel = CalendarWorkspaceChipModel(
    id = id,
    name = name,
    isArchived = status == WorkspaceStatus.ARCHIVED,
    isCourse = kind == WorkspaceKind.COURSE,
)

internal fun minuteToClock(minuteOfDay: Int): String {
    val clamped = minuteOfDay.coerceIn(0, 24 * 60 - 1)
    val h = (clamped / 60).toString().padStart(2, '0')
    val m = (clamped % 60).toString().padStart(2, '0')
    return "$h:$m"
}

internal fun millisToClock(millis: Long): String = ShanghaiTime.format(millis).substring(11)

internal fun shortWeekdayLabel(date: String): String = when (CalendarDate.isoWeekday(date)) {
    1 -> "周一"
    2 -> "周二"
    3 -> "周三"
    4 -> "周四"
    5 -> "周五"
    6 -> "周六"
    7 -> "周日"
    else -> ""
}

internal fun fullWeekdayLabel(date: String): String = when (CalendarDate.isoWeekday(date)) {
    1 -> "星期一"
    2 -> "星期二"
    3 -> "星期三"
    4 -> "星期四"
    5 -> "星期五"
    6 -> "星期六"
    7 -> "星期日"
    else -> ""
}
