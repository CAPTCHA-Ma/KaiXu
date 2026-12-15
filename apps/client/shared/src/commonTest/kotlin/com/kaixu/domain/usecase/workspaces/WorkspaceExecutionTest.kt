package com.kaixu.domain.usecase.workspaces

import com.kaixu.core.platform.CalendarDate
import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.repository.WorkspaceOverviewRepository
import com.kaixu.domain.repository.WorkspaceRecords
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorkspaceExecutionTest {
    private val zone = LocalZone.of("Asia/Shanghai")
    private val today = "2026-12-30"
    private fun at(day: Int, hour: Int, minute: Int = 0) = zone.atLocalDateTimeMillis(
        CalendarDate.plusDays(today, day.toLong()), (hour * 60 + minute) * 60_000L)
    private val window = WorkspaceDeadlineWindow(today, at(0, 9), "2027-01-06", at(7, 0))
    private val a = Task("a", "访谈", workspaceId = "project", estimatedMinutes = 120, deadlineAt = at(0, 11))
    private val b = Task("b", "汇报", workspaceId = "project", estimatedMinutes = 30)
    private val c = Task("c", "联系老师", workspaceId = "project")
    private val done = Task("done", "问卷", workspaceId = "project", estimatedMinutes = 200,
        status = TaskStatus.COMPLETED, completedAt = at(0, 8))

    private suspend fun overview(
        sessions: List<WorkSession>,
        focus: Map<String, Long> = emptyMap(),
        tasks: List<Task> = listOf(a, b, c, done),
        status: TaskStatus? = null,
        now: Long = window.nowMillis,
    ): WorkspaceOverview {
        val repository = object : WorkspaceOverviewRepository {
            override suspend fun load(workspaceId: String, ownerUserId: String) =
                WorkspaceRecords(tasks, emptyList(), emptyList(), emptyList(), sessions, focus)
        }
        return WorkspaceOverviewUseCase(repository)("project", "me", window.copy(nowMillis = now), status)
    }

    @Test
    fun filtersDoNotChangeTotalsOrOffsetOneTasksGapWithAnothersSurplus() = runTest {
        val result = overview(listOf(
            WorkSession("worked", "a", at(0, 7), at(0, 7, 30), "me", status = WorkSessionStatus.COMPLETED),
            WorkSession("missed", "a", at(0, 8), at(0, 9), "me"),
            WorkSession("late", "a", at(0, 10, 30), at(0, 11, 30), "me"),
            WorkSession("extra", "b", at(1, 8), at(1, 10), "me"),
            WorkSession("kept", "done", at(2, 8), at(2, 9), "me"),
        ), status = TaskStatus.COMPLETED)
        assertEquals(listOf(done), result.tasks)
        val stats = result.execution
        assertEquals(60L, stats.remainingMinutes)
        assertEquals(listOf("a"), stats.gaps.map { it.task.id })
        assertEquals(listOf("c"), stats.unestimated.map { it.task.id })
        assertEquals(90L, stats.plans.single { it.task == b }.work.excessMinutes)
        assertEquals(listOf("missed", "late"), stats.review.map { it.id })
        assertEquals(setOf("late"), stats.lateIds)
        assertEquals(5, stats.sessionCount)
        assertEquals(listOf("extra", "kept"), stats.ready.map { it.id })
        assertEquals(stats.sessionCount, stats.review.size + stats.ready.size + stats.completed.size)
        assertEquals(1, stats.completed.size)
        assertEquals("kept", stats.days[2].sessions.single().id)
    }

    @Test
    fun mergesCalendarOccupancyAcrossTasksAndClipsAtMidnightNowAndWeekEnd() = runTest {
        val stats = overview(listOf(
            WorkSession("active", "a", at(0, 8, 30), at(0, 9, 45), "me"),
            WorkSession("overlap", "b", at(0, 9, 15), at(0, 10), "me"),
            WorkSession("touch", "b", at(0, 10), at(0, 10, 15), "me"),
            WorkSession("night", "b", at(1, 23, 40), at(2, 0, 35), "me"),
            WorkSession("end", "b", at(6, 23, 30), at(7, 1), "me"),
            WorkSession("future", "b", at(7, 3), at(7, 4), "me"),
        )).execution
        assertEquals(listOf(75L, 20L, 35L, 0L, 0L, 0L, 30L), stats.days.map { it.busyMillis / 60_000L })
        val morning = stats.days[0]
        assertEquals(45L, morning.portionOf(morning.sessions.first()).minutes)
        val night = stats.days[1].sessions.single()
        assertEquals(at(2, 0), stats.days[1].portionOf(night).endsAt)
        assertEquals(at(2, 0), stats.days[2].portionOf(night).startsAt)
        assertEquals(160 * 60_000L, stats.weekMillis)
        assertEquals(5, stats.weekSessionCount)
        assertEquals(setOf("active", "overlap"), stats.overlapIds)
        assertEquals("2027-01-01", stats.days[2].date)
        assertEquals(6, stats.upcoming.size)
    }

    @Test
    fun separatesConfirmedFocusFromPlanningAndExcludesOtherOwnersAndDetachedRecords() = runTest {
        val result = overview(listOf(
            WorkSession("cancelled", "a", at(1, 10), at(1, 11), "me", status = WorkSessionStatus.CANCELLED),
            WorkSession("foreign", "a", at(1, 10), at(1, 11), "another"),
            WorkSession("detached", "a", at(1, 10), at(1, 11), "me", detachedAt = at(0, 8)),
            WorkSession("outside", "other-task", at(1, 10), at(1, 11), "me"),
        ), listOf("cancelled", "foreign", "detached", "outside").associateWith { 42_000L })
        assertEquals(listOf("cancelled"), result.workSessions.map { it.id })
        val stats = result.execution
        assertEquals(42_000L, stats.focusMillis)
        assertEquals(0, stats.sessionCount)
        assertTrue(stats.review.isEmpty())
        assertEquals(150L, stats.remainingMinutes)
        assertEquals(0L, stats.weekMillis)
    }

    @Test
    fun dateDeadlineIncludesWholeDayAndAnEndedSessionNeedsExplicitConfirmation() = runTest {
        val task = a.copy(deadlineAt = null, deadlineDate = today)
        val session = WorkSession("cross", "a", at(0, 23), at(1, 0), "me")
        val earlier = overview(listOf(session), tasks = listOf(task)).execution
        assertTrue(earlier.lateIds.isEmpty())
        assertEquals(60L, earlier.remainingMinutes)
        val later = overview(listOf(session), tasks = listOf(task), now = at(0, 23, 30)).execution
        assertEquals(90L, later.remainingMinutes)
        val ended = overview(listOf(session.copy(endsAt = at(0, 23, 30))),
            tasks = listOf(task), now = at(0, 23, 30)).execution
        assertEquals(120L, ended.remainingMinutes)
        assertEquals("cross", ended.review.single().id)
        assertTrue(ended.completed.isEmpty())
    }

    @Test
    fun emptyAndUnestimatedWorkspacesDoNotInventCoverageOrExecution() = runTest {
        val empty = overview(emptyList(), tasks = emptyList()).execution
        assertEquals(7, empty.days.size)
        assertTrue(empty.plans.isEmpty())
        assertEquals(0L, empty.focusMillis)
        val noEstimates = overview(emptyList(), tasks = listOf(c, b.copy(estimatedMinutes = 0))).execution
        assertEquals(2, noEstimates.unestimated.size)
        assertTrue(noEstimates.gaps.isEmpty())
        assertEquals(0L, noEstimates.remainingMinutes)
    }
}
