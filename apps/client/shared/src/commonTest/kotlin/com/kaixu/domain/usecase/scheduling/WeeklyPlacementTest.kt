package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.ScheduleOccurrence
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.Task
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WeeklyPlacementTest {
    private val zone = LocalZone.of("Asia/Shanghai")
    private val monday = "2026-12-14"
    private val base = zone.startOfDayMillis(monday)
    private fun at(minute: Int) = base + minute * MINUTE
    private val task = Task(id = "report", title = "课程报告", estimatedMinutes = 360)
    private val input = WeekInput("me", listOf(task), emptyMap(), emptyList(), emptyList(), at(480))
    private val rules = WeekRules(monday, days = 4)
    private fun plan(data: WeekInput = input, options: WeekRules = rules): WeeklyPlan =
        WeeklyPlan(data, options, zone).recalculate().also { assertTrue(it.violations().isEmpty()) }

    @Test
    fun evenBalancesBothDaysAndHalfDays() {
        val result = plan(options = rules.copy(pace = WeekPace.EVEN))
        val days = result.proposed.groupBy { zone.localDateOf(it.startsAt) }
        assertEquals(4, days.size)
        for (slots in days.values) {
            assertEquals(2, slots.size)
            assertTrue(zone.localTimeOfDayMillis(slots.first().startsAt) < 720 * MINUTE)
            assertTrue(zone.localTimeOfDayMillis(slots.last().startsAt) >= 780 * MINUTE)
        }
        assertEquals(0, result.workload(task).missing)
    }

    @Test
    fun earlyAndFocusKeepARealisticLoadWhenTimeAllows() {
        for (pace in listOf(WeekPace.EARLY, WeekPace.FOCUS)) {
            val result = plan(options = rules.copy(pace = pace))
            assertEquals(0, result.workload(task).missing)
            assertEquals(rules.dates.take(2), result.proposed.map { zone.localDateOf(it.startsAt) }.distinct())
            val periods = result.proposed.groupBy {
                zone.localDateOf(it.startsAt) to (zone.localTimeOfDayMillis(it.startsAt) < 720 * MINUTE)
            }
            assertEquals(listOf(2, 2, 2, 2), periods.values.map { it.size })
            assertTrue(result.proposed.all { it.endsAt - it.startsAt == 45 * MINUTE })
        }
    }

    @Test
    fun focusKeepsEachSubjectTogetherWhileEarlyFinishesSooner() {
        val tasks = (1..4).map { task.copy(id = "task-$it", estimatedMinutes = 135) }
        val data = input.copy(tasks = tasks)
        val focus = plan(data, rules.copy(pace = WeekPace.FOCUS))
        val early = plan(data, rules.copy(pace = WeekPace.EARLY))
        assertEquals(4, focus.proposed.groupBy { zone.localDateOf(it.startsAt) }.size)
        assertTrue(focus.proposed.groupBy { it.taskId }.values.all { slots ->
            slots.size == 3 && slots.map { zone.localDateOf(it.startsAt) }.distinct().size == 1
        })
        assertEquals(3, early.proposed.groupBy { zone.localDateOf(it.startsAt) }.size)
        for (result in listOf(focus, early)) {
            assertTrue(tasks.all { result.workload(it).missing == 0 })
            assertTrue(result.proposed.none { zone.localTimeOfDayMillis(it.startsAt) in 720 * MINUTE until 780 * MINUTE })
        }
    }

    @Test
    fun savedMorningAndPinnedAfternoonBothCount() {
        val saved = WorkSession("saved", "other", at(540), at(630), "me")
        val data = input.copy(tasks = listOf(task.copy(estimatedMinutes = 45)), sessions = listOf(saved))
        for (pace in WeekPace.entries) {
            val options = rules.copy(days = 1, pace = pace)
            val next = plan(data, options).proposed.single()
            assertTrue(next.startsAt >= at(780))
            val pinned = next.copy(isLocked = true)
            val changed = WeeklyPlan(data.copy(tasks = listOf(task.copy(estimatedMinutes = 90))),
                options, zone, listOf(pinned)).recalculate()
            assertTrue(pinned in changed.proposed)
            assertTrue(changed.violations().isEmpty())
        }
    }

    @Test
    fun deadlinesCanUseMoreThanThePreferredHalfDayLoad() {
        val urgent = task.copy(estimatedMinutes = 135, deadlineAt = at(695))
        for (pace in WeekPace.entries) {
            val result = plan(input.copy(tasks = listOf(urgent)), rules.copy(pace = pace))
            assertEquals(0, result.workload(urgent).missing)
            assertEquals(at(695), result.proposed.last().endsAt)
        }
    }

    @Test
    fun focusSkipsFragmentsAndDoesNotTreatNoonAsABarrier() {
        val meeting = ScheduleOccurrence("1", "one", "例会", at(560), at(700), createdBy = "me")
        val target = task.copy(estimatedMinutes = 45, deadlineAt = at(745))
        val result = plan(input.copy(tasks = listOf(target), events = listOf(meeting)), rules.copy(pace = WeekPace.FOCUS))
        assertEquals(at(700), result.proposed.single().startsAt)
        assertEquals(0, result.workload(target).missing)
    }

    @Test
    fun balancingCannotStrandASlotWhenOnlyACompactFitWorks() {
        val target = task.copy(estimatedMinutes = 225, deadlineAt = at(805))
        for (pace in WeekPace.entries) {
            val result = plan(input.copy(tasks = listOf(target)), rules.copy(pace = pace))
            assertEquals(0, result.workload(target).missing)
            assertEquals(5, result.proposed.size)
        }
    }
}
