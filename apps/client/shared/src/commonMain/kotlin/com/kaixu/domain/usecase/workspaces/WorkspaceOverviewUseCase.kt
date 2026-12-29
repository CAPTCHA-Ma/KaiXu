package com.kaixu.domain.usecase.workspaces

import com.kaixu.domain.model.scheduling.milestoneSummary
import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.repository.WorkspaceOverviewRepository
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.Recurrence
import com.kaixu.domain.model.scheduling.ScheduleOccurrence
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus

enum class WorkspaceDeadlineFilter { ALL, OVERDUE, NEXT_SEVEN_DAYS, NO_DEADLINE }

/**
 * 桌面使用 Asia/Shanghai 构造日期和对应时刻。
 * 近期为包含今天的七个自然日，到 today.plusDays(7) 的上海零点为止。
 * 日期截止保留日期语义，精确截止从 nowMillis 起计算。
 */
data class WorkspaceDeadlineWindow(
    val todayDate: String,
    val nowMillis: Long,
    val upcomingEndDateExclusive: String,
    val upcomingEndMillisExclusive: Long,
)

data class WorkspaceOverview(
    val workspaceId: String,
    val tasks: List<Task>,
    internal val allTasks: List<Task>,
    internal val window: WorkspaceDeadlineWindow,
    val allTaskCount: Int,
    val incompleteTaskCount: Int,
    val completedTaskCount: Int,
    val upcomingTasks: List<Task>,
    val fixedEvents: List<FixedEvent>,
    val workSessions: List<WorkSession>,
    val execution: WorkspaceExecution,
    val recurringOccurrences: List<ScheduleOccurrence> = emptyList(),
    val sessionTaskTitles: Map<String, String> = emptyMap(),
    val milestoneSummaries: Map<String, String> = emptyMap(),
)

/** 按当前本地空间查询原记录，统计和日程不受任务列表筛选影响。读取失败交由页面呈现及重试。 */
class WorkspaceOverviewUseCase(private val repository: WorkspaceOverviewRepository) {
    private val zone = LocalZone.of("Asia/Shanghai")

    suspend operator fun invoke(
        workspaceId: String,
        ownerUserId: String,
        window: WorkspaceDeadlineWindow,
        status: TaskStatus? = null,
        deadline: WorkspaceDeadlineFilter = WorkspaceDeadlineFilter.ALL,
    ): WorkspaceOverview {
        require(workspaceId.isNotBlank()) { "请选择工作区" }
        require(ownerUserId.isNotBlank()) { "缺少当前空间的本人身份" }
        val data = repository.load(workspaceId, ownerUserId)
        val workspaceTasks = data.tasks
        val workspaceEvents = data.events.filter { it.seriesId == null && it.repeatWeekdays == null }
        // 课次可跨空间移动，按最终归属过滤前先保留可访问序列的例外。
        val allEvents = data.visibleEvents
        val overrides = data.overrides
        val recurring = Recurrence.expand(
            events = allEvents.filter { it.isRecurring },
            overridesIncludingCancelled = overrides,
            windowStart = zone.startOfDayMillis(window.todayDate),
            windowEnd = window.upcomingEndMillisExclusive,
            zone = zone,
        ).filter { it.workspaceId == workspaceId }
        val records = (allEvents + overrides).associateBy { it.id }
        val occurrenceEvents = recurring.mapNotNull { occurrence ->
            records[occurrence.eventId]?.copy(
                title = occurrence.title, startsAt = occurrence.startsAt, endsAt = occurrence.endsAt,
                description = occurrence.description, workspaceId = occurrence.workspaceId,
            )
        }
        val taskIds = workspaceTasks.mapTo(mutableSetOf()) { it.id }
        val personalSessions = data.sessions
            .filter { it.ownerUserId == ownerUserId && it.taskId in taskIds && it.detachedAt == null }
            .sortedWith(compareBy(WorkSession::startsAt, WorkSession::id))
        val plannedTaskIds = personalSessions.mapNotNullTo(mutableSetOf()) { it.taskId }
        val completedCount = workspaceTasks.count { it.status == TaskStatus.COMPLETED }

        val byId = workspaceTasks.associateBy { it.id }
        return WorkspaceOverview(
            milestoneSummaries = personalSessions.mapNotNull { s ->
                s.milestoneSummary(byId[s.taskId])?.let { s.id to it }
            }.toMap(),
            workspaceId = workspaceId,
            tasks = workspaceTasks.visible(status, deadline, window),
            allTasks = workspaceTasks,
            window = window,
            allTaskCount = workspaceTasks.size,
            incompleteTaskCount = workspaceTasks.size - completedCount,
            completedTaskCount = completedCount,
            upcomingTasks = workspaceTasks.upcoming(window),
            fixedEvents = (workspaceEvents + occurrenceEvents).sortedWith(compareBy(FixedEvent::startsAt, FixedEvent::id)),
            workSessions = personalSessions,
            execution = workspaceExecution(workspaceTasks, personalSessions, data.focusMillisBySession, ownerUserId, window, zone),
            sessionTaskTitles = workspaceTasks.filter { it.id in plannedTaskIds }.associate { it.id to it.title },
            recurringOccurrences = recurring,
        )
    }

    /** 同一天的时间推进只重算派生值，不重新读库或展开固定课次。跨日由调用方重读。 */
    internal fun atTime(
        snapshot: WorkspaceOverview,
        ownerUserId: String,
        window: WorkspaceDeadlineWindow,
        status: TaskStatus?,
        deadline: WorkspaceDeadlineFilter,
    ): WorkspaceOverview {
        require(snapshot.execution.days.first().date == window.todayDate)
        return snapshot.copy(
            window = window,
            tasks = snapshot.allTasks.visible(status, deadline, window),
            upcomingTasks = snapshot.allTasks.upcoming(window),
            execution = workspaceExecution(snapshot.allTasks, snapshot.workSessions, snapshot.execution.focusMillisBySession,
                ownerUserId, window, zone),
        )
    }

    internal fun filterTasks(snapshot: WorkspaceOverview, status: TaskStatus?, deadline: WorkspaceDeadlineFilter) =
        snapshot.copy(tasks = snapshot.allTasks.visible(status, deadline, snapshot.window))

    private fun List<Task>.visible(status: TaskStatus?, deadline: WorkspaceDeadlineFilter, window: WorkspaceDeadlineWindow) =
        filter { (status == null || it.status == status) && matchesDeadline(it, deadline, window) }

    private fun List<Task>.upcoming(window: WorkspaceDeadlineWindow) =
        filter { it.status != TaskStatus.COMPLETED && matchesDeadline(it, WorkspaceDeadlineFilter.NEXT_SEVEN_DAYS, window) }

    // 截止条件独立于状态条件，已完成任务也可按原截止日期查询。
    private fun matchesDeadline(task: Task, filter: WorkspaceDeadlineFilter, window: WorkspaceDeadlineWindow): Boolean =
        when (filter) {
            WorkspaceDeadlineFilter.ALL -> true
            WorkspaceDeadlineFilter.NO_DEADLINE -> task.deadlineDate == null && task.deadlineAt == null
            WorkspaceDeadlineFilter.OVERDUE -> {
                val date = task.deadlineDate
                val instant = task.deadlineAt
                (date != null && date < window.todayDate) || (instant != null && instant < window.nowMillis)
            }
            WorkspaceDeadlineFilter.NEXT_SEVEN_DAYS -> {
                val date = task.deadlineDate
                val instant = task.deadlineAt
                (date != null && date >= window.todayDate && date < window.upcomingEndDateExclusive) ||
                    (instant != null && instant >= window.nowMillis && instant < window.upcomingEndMillisExclusive)
            }
        }
}
