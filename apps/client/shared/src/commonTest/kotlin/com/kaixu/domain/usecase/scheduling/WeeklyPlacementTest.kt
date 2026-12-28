package com.kaixu.domain.usecase.scheduling

import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStatus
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
    fun explicitDependenciesAllowIndependentWorkBeforeLaterPrerequisite() {
        val root = TaskStage("a", "准备", 45, TaskStatus.TODO)
        val child = TaskStage("b", "实施", 45, TaskStatus.TODO, dependsOn = listOf("a"))
        val parallel = TaskStage("c", "资料", 45, TaskStatus.TODO)
        val report = task.copy(stages = listOf(child, root, parallel), estimatedMinutes = 135)
        val reserved = WorkSession("later", task.id, at(900), at(945), "me", stageId = "a")
        val data = input.copy(tasks = listOf(report), sessions = listOf(reserved))
        val result = plan(data, rules.copy(pace = WeekPace.EARLY))
        assertTrue(result.proposed.single { it.stageId == "b" }.startsAt >= reserved.endsAt)
        assertTrue(result.proposed.single { it.stageId == "c" }.endsAt <= reserved.startsAt)
        val unbooked = plan(data.copy(sessions = emptyList()))
        assertTrue(unbooked.proposed.single { it.stageId == "b" }.startsAt >=
            unbooked.proposed.single { it.stageId == "a" }.endsAt)
    }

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
        assertEquals(2, early.proposed.groupBy { zone.localDateOf(it.startsAt) }.size)
        for (result in listOf(focus, early)) {
            assertTrue(tasks.all { result.workload(it).missing == 0 })
            assertTrue(result.proposed.none { zone.localTimeOfDayMillis(it.startsAt) in 720 * MINUTE until 780 * MINUTE })
        }
    }

    @Test
    fun fixedAppointmentsReduceDailyBudgetAcrossPaces() {
        val meeting = ScheduleOccurrence("1", "a", "课程", at(540), at(720), createdBy = "me")
        for (pace in WeekPace.entries) {
            val result = plan(input.copy(events = listOf(meeting)), rules.copy(pace = pace))
            assertTrue(result.proposed.none { it.startsAt < at(1440) })
            assertEquals(0, result.workload(task).missing)
        }
    }

    @Test
    fun overlappingEventsAndOvernightEventsCountOnlyOccupiedMinutesPerDay() {
        val events = listOf(
            ScheduleOccurrence("1", "a", "跨日", at(1380), at(1530), createdBy = "me"),
            ScheduleOccurrence("2", "b", "重叠", at(1390), at(1435), createdBy = "me"),
        )
        val data = input.copy(tasks = listOf(task.copy(estimatedMinutes = 45)), events = events)
        val result = plan(data, rules.copy(days = 2, pace = WeekPace.EVEN))
        // Monday has 60 occupied minutes, Tuesday has 90.
        assertEquals(monday, zone.localDateOf(result.proposed.single().startsAt))
    }

    @Test
    fun dailyTargetDependsOnPaceForLargeBacklogs() {
        val data = input.copy(tasks = listOf(task.copy(estimatedMinutes = 1080)), now = at(420))
        val options = rules.copy(from = 480, until = 1200, block = 30, rest = 0)
        // With four open days, EVEN distributes the 36 blocks equally.
        for ((pace, firstDayBlocks) in listOf(WeekPace.EARLY to 16, WeekPace.FOCUS to 10, WeekPace.EVEN to 9)) {
            val result = plan(data, options.copy(pace = pace))
            assertEquals(firstDayBlocks, result.proposed.count { it.startsAt < at(1440) }, pace.name)
            assertEquals(36, result.proposed.size)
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

    @Test
    fun defaultMinBlockSkipsShortGapsAndBalancesSixtyMinuteTask() {
        // 60 分钟任务在默认 [25, 45] 下拆分为 35 + 25，避免产生 15 分钟碎片
        val sixty = task.copy(id = "sixty", estimatedMinutes = 60)
        val balanced = plan(input.copy(tasks = listOf(sixty)), rules.copy(days = 1, pace = WeekPace.EARLY))
        assertEquals(listOf(35L, 25L), balanced.proposed.map { (it.endsAt - it.startsAt) / MINUTE })
        assertEquals(0, balanced.workload(sixty).missing)

        // 20 分钟空档小于默认每段下限 25 分钟，应跳过并安排到下一段可用空档
        val meeting = ScheduleOccurrence("gap", "g", "会议", at(560), at(600), createdBy = "me")
        val thirty = task.copy(id = "thirty", estimatedMinutes = 30)
        val data = input.copy(tasks = listOf(thirty), events = listOf(meeting))
        val skipped = plan(data, rules.copy(days = 1, until = 720, pace = WeekPace.EARLY))
        // With the afternoon available, prefer its lighter load over the busy morning.
        assertEquals(at(780), plan(data, rules.copy(days = 1)).proposed.single().startsAt)
        assertEquals(at(600), skipped.proposed.single().startsAt)
        assertEquals(30 * MINUTE, skipped.proposed.single().endsAt - skipped.proposed.single().startsAt)
    }

    @Test
    fun minBlockValidationRejectsValueGreaterThanMaxBlock() {
        val error = kotlin.test.assertFailsWith<IllegalArgumentException> {
            WeekRules(monday, block = 30, minBlock = 35)
        }
        assertTrue(error.message.orEmpty().contains("每段下限"))
    }
}
