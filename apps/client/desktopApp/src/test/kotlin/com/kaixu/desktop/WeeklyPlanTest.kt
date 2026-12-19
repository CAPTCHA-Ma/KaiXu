package com.kaixu.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.kaixu.app.di.AppGraph
import com.kaixu.data.datasource.WorkSessionDataSource
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.repository.DefaultWorkSessionRepository
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.desktop.presentation.ui.scheduling.*
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.tasks.*
import com.kaixu.domain.usecase.scheduling.*
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.*
import org.junit.Assert.*

class WeeklyPlanTest {
    @get:Rule val compose = createComposeRule()
    private val dir = Files.createTempDirectory("week").toFile()
    private val local = LocalDataSources(openDesktopDatabase(dir.resolve("test.db")))
    private val graph = AppGraph(local)
    private val planner = graph.workSessionUseCases.weekly
    private val monday = LocalDate.parse("2031-05-05")
    private val now = monday.atMinute(480)
    private val rules = WeekRules(monday.toString())
    private fun id() = UUID.randomUUID().toString()
    private val open = mutableStateOf(true)

    @After fun close() {
        open.value = false
        compose.waitForIdle()
        runBlocking { local.close() }
        dir.deleteRecursively()
    }

    private suspend fun seed(): List<Task> {
        local.fixedEvents.createEvent(FixedEvent(id(), "交互设计", monday.atMinute(540), monday.atMinute(640),
            repeatWeekdays = setOf(1, 3), repeatUntil = "2031-06-25"))
        local.fixedEvents.createEvent(FixedEvent(id(), "实验室例会", monday.plusDays(1).atMinute(810),
            monday.plusDays(1).atMinute(900)))
        return listOf(
            Task(title = "整理用户访谈记录", estimatedMinutes = 120, priority = TaskPriority.HIGH, deadlineDate = "2031-05-06"),
            Task(title = "绘制核心流程原型", estimatedMinutes = 225, deadlineDate = "2031-05-08"),
            Task(title = "撰写可用性测试报告", estimatedMinutes = 180, deadlineDate = "2031-05-09"),
            Task(title = "准备课程答辩", estimatedMinutes = 90, deadlineDate = "2031-05-11"),
        ).map { graph.taskUseCases.create(it) }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val directory = File(System.getenv("KAIXU_SCREENSHOT_DIR") ?: "build/reports/workspaces")
        val png = directory.resolve("$name.png")
        png.parentFile.mkdirs()
        val panel = compose.onNodeWithTag("weekly-panel").captureToImage()
        Image.makeFromBitmap(panel.asSkiaBitmap()).use { png.writeBytes(requireNotNull(it.encodeToData()).bytes) }
    }

    @Test fun rangeDefaultsManualOverridesAndExactTimeReview() {
        val tasks = runBlocking {
            local.fixedEvents.createEvent(FixedEvent(id(), "调研会", monday.atMinute(720), monday.atMinute(780)))
            listOf("本周交付" to 2L, "下周交付" to 7L, "自主学习" to null, "已过期" to -1L).map { (name, day) ->
                graph.taskUseCases.create(Task(title = name, estimatedMinutes = 45,
                    deadlineDate = day?.let { monday.plusDays(it).toString() }))
            }
        }
        fun tag(key: String) = compose.onNodeWithTag(key)
        fun choice(i: Int) = tag("week-task-" + tasks[i].id)
        fun waitFor(key: String) = compose.waitUntil(10000) { compose.onAllNodesWithTag(key).fetchSemanticsNodes().isNotEmpty() }
        compose.setContent { if (open.value) WeeklyPanel(local, graph.workSessionUseCases, { now }) {} }
        waitFor("bar-draft-1")
        choice(0).assertIsOn()
        for (i in 1..3) choice(i).assertIsOff()
        capture("scope-this")
        tag("week-next").performClick()
        waitFor("week-day-" + monday.plusWeeks(1))
        choice(0).assertIsOff()
        choice(1).assertIsOn()
        choice(2).performClick()
        tag("week-period").performClick()
        tag("range-first").performTextReplacement("2031-05-05")
        tag("range-last").performTextReplacement("2031-05-20")
        tag("range-apply").assertIsNotEnabled()
        tag("range-last").performTextReplacement("2031-02-29")
        tag("range-apply").assertIsNotEnabled()
        tag("range-last").performTextReplacement("2031-05-07")
        capture("scope-dates")
        tag("range-apply").performClick()
        waitFor("week-adopt")
        tag("week-adopt").performClick()
        choice(0).assertIsOn()
        choice(1).assertIsOff()
        choice(2).assertIsOn()
        tag("bar-draft-1").performClick()
        tag("week-time").performClick()
        tag("slot-start").performTextReplacement("10:15")
        compose.onNodeWithText("取消").performClick()
        tag("time-draft-1").performClick()
        tag("slot-start").assertTextContains("09:00")
        tag("slot-start").performTextReplacement("12:15")
        tag("slot-end").performTextReplacement("12:45")
        tag("slot-apply").assertIsNotEnabled()
        tag("slot-feedback").assertTextContains("调研会", substring = true)
        capture("scope-conflict")
        tag("slot-start").performTextReplacement("14:15")
        tag("slot-end").performTextReplacement("13:45")
        tag("slot-apply").assertIsNotEnabled()
        tag("slot-end").performTextReplacement("15:00")
        tag("slot-minutes").performTextReplacement("35")
        tag("slot-end").assertTextContains("14:50")
        tag("slot-feedback").assertTextContains("10 分钟", substring = true)
        capture("scope-clock")
        tag("slot-apply").performClick()
        assertTrue(runBlocking { local.workSessions.listWorkSessions().isEmpty() })
        tag("week-review").performClick()
        tag("week-save").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("已写入本机日历").fetchSemanticsNodes().isNotEmpty() }
        val saved = runBlocking { local.workSessions.listWorkSessions() }
        assertEquals(setOf(tasks[0].id, tasks[2].id), saved.map { it.taskId }.toSet())
        assertTrue(saved.any { it.startsAt == monday.atMinute(855) && it.endsAt == monday.atMinute(890) })
    }

    @Test fun weeklySelectionReplanUndoAndExplicitSave() {
        runBlocking { seed() }
        val narrow = mutableStateOf(false)
        compose.setContent {
            if (open.value) Box(if (narrow.value) Modifier.width(760.dp) else Modifier.fillMaxSize()) { WeeklyPanel(local, graph.workSessionUseCases, { now }) {} }
        }
        fun tag(s: String) = compose.onNodeWithTag(s)
        fun wait(s: String) = compose.waitUntil(10000) { compose.onAllNodesWithTag(s).fetchSemanticsNodes().isNotEmpty() }
        wait("bar-draft-1")
        tag("bar-draft-1").performClick()
        tag("week-lock").performClick()
        tag("week-undo").performClick()
        tag("week-settings").performClick()
        tag("week-options").performClick()
        tag("pace-EVEN").performClick()
        tag("week-options").performClick()
        tag("week-replan").performClick()
        wait("week-adopt")
        capture("week-diff")
        tag("compare-$monday").performClick()
        tag("week-kept").performClick()
        tag("week-adopt").performClick()
        wait("bar-draft-1")
        capture("week-plan")
        tag("week-task-rail").assertWidthIsAtLeast(220.dp)
        narrow.value = true
        tag("week-task-rail").assertWidthIsAtLeast(220.dp)
        val total = tag("week-total").fetchSemanticsNode().boundsInRoot
        assertTrue(total.height * 2 < total.width)
        capture("week-compact")
        narrow.value = false
        tag("week-day-$monday").performClick()
        tag("week-day-$monday").performClick()
        tag("week-settings").performClick()
        tag("week-common").performClick()
        tag("week-end").performTextReplacement("11:00")
        tag("week-replan").performClick()
        wait("week-adopt")
        tag("week-adopt").performClick()
        wait("week-undo")
        compose.onNodeWithText("还需安排").assertIsDisplayed()
        capture("week-short")
        tag("week-undo").performClick()
        assertTrue(runBlocking { local.workSessions.listWorkSessions().isEmpty() })
        tag("week-review").performClick()
        tag("week-save").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("已写入本机日历").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(615L, runBlocking { local.workSessions.listWorkSessions().sumOf { (it.endsAt - it.startsAt) / MINUTE_MS } })
    }

    @Test fun editWeekdaysSaveRoutineAndApplyWithBreaks() {
        runBlocking { seed() }
        val small = mutableStateOf(false)
        compose.setContent {
            if (open.value) Box(if (small.value) Modifier.width(760.dp) else Modifier.fillMaxSize()) {
                WeeklyPanel(local, graph.workSessionUseCases, { now }) {}
            }
        }
        fun tag(s: String) = compose.onNodeWithTag(s)
        fun click(s: String) {
            compose.waitUntil(10000) { compose.onAllNodesWithTag(s).fetchSemanticsNodes().isNotEmpty() }
            tag(s).assertIsEnabled().performClick()
        }
        click("week-day-$monday")
        click("week-next")
        click("week-day-${monday.plusWeeks(1)}")
        click("week-this")
        click("week-day-$monday")
        click("week-day-$monday")
        click("week-settings")
        click("week-options")
        click("pace-EVEN")
        capture("weekly-hours-options")
        click("week-options")
        capture("weekly-hours-initial")
        click("week-weekend")
        val saturday = monday.plusDays(5)
        compose.onNodeWithTag("track-$saturday", useUnmergedTree = true).performTouchInput {
            swipe(Offset(width * .5f, centerY), Offset(width * .75f, centerY), 350)
        }
        tag("day-0-start").assertTextContains("12:00")
        tag("day-0-end").assertTextContains("18:00")
        compose.onNodeWithTag("track-$saturday", useUnmergedTree = true).performTouchInput {
            swipe(Offset(width * .75f, centerY), Offset(width * .875f, centerY), 350)
        }
        tag("day-0-end").assertTextContains("21:00")
        click("week-weekend")
        click("day-rest")
        tag("day-0-start").assertTextContains("12:00")
        tag("day-0-end").assertTextContains("21:00")
        click("day-rest")
        click("hours-$monday")
        click("day-split")
        click("day-copy")
        click("hours-${monday.plusDays(2)}")
        click("day-rest")
        click("hours-${monday.plusDays(3)}")
        tag("day-0-end").performTextReplacement("15:00")
        tag("week-replan").assertIsNotEnabled()
        tag("routine-save").assertIsNotEnabled()
        tag("day-0-end").performTextReplacement("12:00")
        tag("day-1-end").performTextReplacement("17:00")
        click("day-add")
        tag("day-2-start").performTextReplacement("19:00")
        tag("day-2-end").performTextReplacement("21:00")
        click("routine-save")
        compose.waitUntil(10000) { compose.onAllNodesWithTag("routine-forget").fetchSemanticsNodes().isNotEmpty() }
        capture("weekly-hours")
        small.value = true
        tag("day-1-start").assertIsDisplayed()
        capture("weekly-hours-compact")
        small.value = false
        click("week-replan")
        compose.waitUntil(10000) { compose.onAllNodesWithTag("week-adopt").fetchSemanticsNodes().isNotEmpty() }
        capture("weekly-hours-compare")
        click("week-adopt")
        click("week-day-$monday")
        click("week-day-$monday")
        tag("week-agenda-$monday").assertIsDisplayed()
        compose.onNodeWithText("14:00 – 14:30").assertIsDisplayed()
        capture("weekly-hours-plan")
        small.value = true
        tag("week-agenda-$monday").assertIsDisplayed()
        capture("weekly-hours-agenda-compact")
        click("bar-draft-1")
        tag("week-lock").assertIsDisplayed()
        click("week-day-${monday.plusDays(2)}")
        tag("week-lock").assertDoesNotExist()
        tag("week-agenda-${monday.plusDays(2)}").assertIsDisplayed()
        compose.onNodeWithText("交互设计").assertIsDisplayed()
        small.value = false
        click("week-drag")
        tag("bar-draft-1").assertIsDisplayed()
        capture("weekly-hours-drag")
        click("week-agenda")
        tag("week-agenda-${monday.plusDays(2)}").assertIsDisplayed()
        assertTrue(runBlocking { local.workSessions.listWorkSessions().isEmpty() })
        click("week-review")
        fun allSlotsVisible() {
            val entries = compose.onAllNodes(SemanticsMatcher("调整时段") {
                it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("change-") == true
            })
            entries.assertCountEquals(14)
            repeat(14) { entries[it].assertIsDisplayed() }
        }
        allSlotsVisible()
        compose.onNodeWithText("新增 14 段  ·  10小时15分").assertIsDisplayed()
        capture("weekly-hours-review")
        small.value = true
        compose.onNodeWithTag("change-draft-1").assertIsDisplayed()
        capture("weekly-hours-review-compact")
        small.value = false
        click("week-save")
        compose.waitUntil(10000) { compose.onAllNodesWithText("已写入本机日历").fetchSemanticsNodes().isNotEmpty() }
        allSlotsVisible()
        capture("weekly-hours-saved")
        runBlocking {
            val routine = requireNotNull(local.weeklyRoutine())
            assertTrue(routine.days[2].isEmpty() && routine.days[5].isEmpty() && routine.days[6].isEmpty())
            assertEquals(3, routine.on("2031-05-15").size)
            val sessions = local.workSessions.listWorkSessions()
            assertEquals(615L, sessions.sumOf { (it.endsAt - it.startsAt) / MINUTE_MS })
            assertTrue(sessions.all { slot ->
                val day = dayOf(slot.startsAt)
                routine.on(day.toString()).any {
                    slot.startsAt >= day.atMinute(it.from) && slot.endsAt <= day.atMinute(it.until)
                }
            })
        }
    }

    @Test fun shortBlocksKeepNamesAndTimesInBothViews() {
        val title = "准备课程答辩"
        runBlocking {
            for (name in listOf("整理用户访谈记录", "绘制核心流程原型", "撰写可用性测试报告")) {
                graph.taskUseCases.create(Task(title = name, estimatedMinutes = 45, deadlineDate = "2031-05-07"))
            }
            // Make the short task first and leave only the post-meeting opening on Monday.
            graph.taskUseCases.create(Task(title = title, estimatedMinutes = 10, deadlineDate = "2031-05-06"))
            local.fixedEvents.createEvent(FixedEvent(id(), "上午课程", monday.atMinute(540), monday.atMinute(695)))
            local.fixedEvents.createEvent(FixedEvent(id(), "实验室例会", monday.atMinute(810), monday.atMinute(900)))
            local.saveWeeklyRoutine(WeeklyRoutine(List(7) { listOf(TimeWindow(540, 695), TimeWindow(810, 1080)) }))
        }
        compose.setContent { if (open.value) WeeklyPanel(local, graph.workSessionUseCases, { now }) {} }
        compose.waitUntil(10000) { compose.onAllNodesWithTag("week-timeline").fetchSemanticsNodes().isNotEmpty() }
        for (key in listOf("week-settings", "week-options", "pace-EARLY", "week-options", "week-replan", "week-adopt")) {
            compose.waitUntil(10000) { compose.onAllNodesWithTag(key).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(key).performClick()
        }
        val tag = "bar-draft-1"
        compose.waitUntil(10000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        fun checkBlock() {
            compose.onNodeWithTag(tag).assertTextContains(title)
                .assertTextContains("15:00 – 15:10").assertHeightIsAtLeast(44.dp)
        }
        checkBlock()
        compose.onNodeWithTag("week-drag").performClick()
        checkBlock()
        capture("weekly-short-slot")
        compose.onNodeWithTag("week-day-$monday").performClick()
        checkBlock()
        compose.onNodeWithTag("week-day-$monday").performClick()
        compose.onNodeWithTag(tag).performTouchInput {
            swipe(center, center + Offset(width * 1.05f, 0f), 360)
        }
        compose.onNodeWithText("2031-05-06  15:00 – 15:10", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("week-review").performClick()
        compose.onNodeWithTag("week-save").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("已写入本机日历").fetchSemanticsNodes().isNotEmpty() }
        val saved = runBlocking { local.workSessions.listWorkSessions() }.single { it.startsAt == monday.plusDays(1).atMinute(900) }
        assertEquals(10 * MINUTE_MS, saved.endsAt - saved.startsAt)
    }

    @Test fun gridUsesTheSameScaleForRenderingAndDraggingShortSlots() {
        val axis = WeekAxis(540, 1080, listOf(650..660, 660..665, 659..661, 760..810))
        assertEquals(540, axis.minute(-1f))
        assertEquals(1080, axis.minute(axis.height + 1f))
        assertTrue(axis.position(665) - axis.position(660) >= 56f)
        assertTrue(axis.position(661) - axis.position(659) >= 56f)
        for (t in 540..1080) assertEquals(t, axis.minute(axis.position(t)))
    }

    @Test fun distinctWindowsEnforceGapsRestDaysAndLockedDrafts() = runBlocking {
        val task = graph.taskUseCases.create(Task(title = "读论文", estimatedMinutes = 90))
        val ids = setOf(task.id)
        val custom = rules.copy(days = 2, availability = mapOf(
            monday.toString() to listOf(TimeWindow(660, 705), TimeWindow(1395, 1440)),
            monday.plusDays(1).toString() to emptyList(),
        ))
        val plan = planner.preview(ids, custom, now, RecordZone)
        assertEquals(listOf(monday.atMinute(660), monday.atMinute(1395)), plan.proposed.map { it.startsAt })
        assertEquals(monday.plusDays(1).atMinute(0), plan.proposed.last().endsAt)
        val first = plan.proposed.first()
        val crossing = plan.change(first, first.copy(startsAt = monday.atMinute(690), endsAt = monday.atMinute(735)))
        assertEquals("超出可用时间", crossing.violations()[first.id])
        assertTrue(runCatching { planner.apply(crossing, now) }.isFailure)
        val off = custom.copy(availability = custom.dates.associateWith { emptyList() })
        val none = planner.preview(ids, off, now, RecordZone)
        assertTrue(none.proposed.isEmpty())
        assertTrue(none.workload(task).reason!!.contains("休息日"))
        val locked = plan.change(first, first.copy(isLocked = true))
        assertTrue(runCatching {
            planner.preview(ids, rules.copy(date = monday.plusWeeks(1).toString()), now, RecordZone, locked)
        }.isFailure)
        val retained = planner.preview(ids, off, now, RecordZone, locked)
        assertEquals("当天为休息日", retained.violations()[first.id])
        assertTrue(runCatching { planner.apply(retained, now) }.isFailure)
        assertTrue(local.workSessions.listWorkSessions().isEmpty())
    }

    @Test fun openingNextWeekReusesRoutineAndExplicitDeleteLeavesCalendarAlone() {
        val windows = listOf(TimeWindow(540, 660), TimeWindow(840, 960))
        val routine = WeeklyRoutine(List(7) { if (it == 0) windows else emptyList() })
        runBlocking {
            local.saveWeeklyRoutine(routine)
            graph.taskUseCases.create(Task(title = "准备复习资料", estimatedMinutes = 90))
        }
        compose.setContent { if (open.value) WeeklyPanel(local, graph.workSessionUseCases, { now }) {} }
        fun click(key: String) {
            compose.waitUntil(10000) { compose.onAllNodesWithTag(key).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(key).assertIsEnabled().performClick()
        }
        click("week-day-$monday")
        click("week-next")
        click("week-day-${monday.plusWeeks(1)}")
        click("week-settings")
        compose.onNodeWithTag("day-1-start").assertTextContains("14:00")
        click("day-rest")
        click("routine-load")
        compose.onNodeWithTag("day-1-end").assertTextContains("16:00")
        click("routine-forget")
        click("routine-delete")
        compose.waitUntil(10000) { compose.onAllNodesWithTag("routine-forget").fetchSemanticsNodes().isEmpty() }
        runBlocking {
            assertNull(local.weeklyRoutine())
            assertTrue(local.workSessions.listWorkSessions().isEmpty())
        }
    }

    @Test fun scopeUsesLocalDeadlineAndPreservesManualOptOut() {
        val before = Task(id = id(), title = "已过期", deadlineAt = now)
        val first = Task(id = id(), title = "今天", deadlineAt = now + MINUTE_MS)
        val last = Task(id = id(), title = "周日", deadlineDate = "2031-05-11")
        val next = Task(id = id(), title = "下周", deadlineAt = monday.plusWeeks(1).atMinute(0))
        val all = listOf(before, first, last, next)
        val form = WeekForm(monday)
        assertEquals(setOf(first.id, last.id), form.suggest(all, now, null, emptyMap()))
        assertEquals(setOf(first.id, last.id, next.id), all.weekSelection(now))
        val overrides = mapOf(first.id to false, next.id to true, before.id to true)
        assertEquals(setOf(last.id, next.id), form.suggest(all, now, null, overrides))
        assertEquals(setOf(next.id), form.copy(days = 1).suggest(all, now, null, overrides))
    }

    @Test fun evenPaceCountsExistingWorkButRespectsEarlierCutoff() {
        val task = Task(title = "准备展示", estimatedMinutes = 45)
        val saved = WorkSession(id(), id(), monday.atMinute(720), monday.atMinute(810), local.actorId)
        val input = WeekInput(local.actorId, listOf(task), emptyMap(), listOf(saved), emptyList(), now)
        val form = WeekForm(monday, days = 2)
        val plan = WeeklyPlan(input, form.rules(), RecordZone)
        assertEquals(monday.plusDays(1).atMinute(540), plan.recalculate().proposed.single().startsAt)
        val urgent = task.copy(deadlineDate = monday.toString())
        assertEquals(monday.atMinute(540), plan.copy(input = input.copy(tasks = listOf(urgent))).recalculate().proposed.single().startsAt)
    }

    @Test fun evenPaceUsesIntactBlockWhenEarlierWindowWouldLeaveATinyRemainder() {
        val task = Task(title = "准备展示", estimatedMinutes = 45)
        val input = WeekInput(local.actorId, listOf(task), emptyMap(), emptyList(), emptyList(), now)
        val custom = rules.copy(days = 1, pace = WeekPace.EVEN, availability = mapOf(
            monday.toString() to listOf(TimeWindow(540, 580), TimeWindow(840, 900))))
        val plan = WeeklyPlan(input, custom, RecordZone).recalculate()
        assertEquals(monday.atMinute(840), plan.proposed.single().startsAt)
        assertEquals(0, plan.workload(task).missing)
    }

    @Test fun draggingRespectsNeighboursOnBothSides() {
        val windows = listOf(TimeWindow(540, 720), TimeWindow(840, 1080))
        assertEquals(840, dragWindows(windows, 720, 1200).first().until)
        assertEquals(720, dragWindows(windows, 840, 450).last().from)
        assertEquals(TimeWindow(720, 780), dragWindows(windows, 780, 450)[1])
        assertEquals(windows, dragWindows(windows, 780, 780))
        assertEquals(TimeWindow(0, 1440), dragWindows(emptyList(), 1440, 0).single())
    }

    @Test fun naturalWeekAndDateExceptionsAcrossYearBoundary() {
        val sunday = LocalDate.parse("2027-01-03")
        assertEquals("2026-12-28", sunday.monday().toString())
        val base = WeekForm(sunday.monday()).weekendOff()
        val routine = base.asRoutine()
        val changed = base.edit(base.day, emptyList()).period(base.day, 14, routine)
        assertEquals(emptyList<TimeWindow>(), changed.rules().windows("2026-12-28"))
        assertEquals(listOf(TimeWindow(540, 1080)), changed.rules().windows("2027-01-04"))
        assertEquals(emptyList<TimeWindow>(), changed.rules().windows("2027-01-10"))
        val back = changed.period(sunday.plusDays(1), 7, routine).period(sunday.monday(), 7, routine)
        assertTrue(back.rules().windows("2026-12-28").isEmpty())
    }

    @Test fun focusedTaskSeparatesSavedAndDraftTime() = runBlocking {
        val task = seed().first()
        local.workSessions.createWorkSession(WorkSession(id(), task.id, monday.atMinute(750), monday.atMinute(780), local.actorId))
        compose.setContent {
            if (open.value) Box(Modifier.width(760.dp)) { WeeklyPanel(local, graph.workSessionUseCases, { now }) {} }
        }
        compose.waitUntil(10000) { compose.onAllNodesWithTag("week-focus-${task.id}").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("week-focus-${task.id}").performClick()
        listOf("需 120分", "已排 30分", "草案 90分", "缺口 0分").forEach {
            compose.onNodeWithText(it).assertIsDisplayed()
        }
    }

    @Test fun stagedTaskUsesExactBudgetsAndRespectsFuturePredecessor() {
        val a = TaskStage(id(), "访谈", 15, TaskStatus.TODO)
        val b = TaskStage(id(), "编码", 45, TaskStatus.TODO)
        val task = Task(title = "调研", estimatedMinutes = 60, stages = listOf(a, b))
        val input = WeekInput(local.actorId, listOf(task), emptyMap(), emptyList(), emptyList(), now)
        val plan = WeeklyPlan(input, rules, RecordZone).recalculate()
        assertEquals(listOf(15L, 45L), plan.proposed.map { (it.endsAt - it.startsAt) / MINUTE_MS })
        val first = plan.proposed.first()
        val lock = first.copy(startsAt = monday.plusDays(2).atMinute(600), endsAt = monday.plusDays(2).atMinute(615), isLocked = true)
        val next = plan.change(first, lock).recalculate()
        assertEquals(lock, next.proposed.first())
        assertEquals(b.id, next.proposed.last().stageId)
        assertTrue(next.proposed.last().startsAt >= lock.endsAt + 10 * MINUTE_MS)
        assertTrue(next.violations().isEmpty())
        val prior = first.copy(id = id())
        val later = plan.proposed.last().copy(id = id(), startsAt = monday.plusDays(1).atMinute(540),
            endsAt = monday.plusDays(1).atMinute(585))
        val booked = WeeklyPlan(input.copy(sessions = listOf(prior, later)), rules, RecordZone)
        val reversed = booked.change(prior, lock.copy(id = prior.id, isLocked = false))
        assertTrue(reversed.violations().getValue(prior.id).contains("后续阶段"))
    }

    @Test fun repeatableCapacityAndStaleReview() = runBlocking {
        val tasks = seed()
        val ids = tasks.mapTo(mutableSetOf()) { it.id }
        val short = rules.copy(days = 1, from = 540, until = 690)
        val plan = planner.preview(ids, short, now, RecordZone)
        assertEquals(plan, planner.preview(ids, short, now, RecordZone))
        assertEquals(monday.atMinute(640), plan.proposed.single().startsAt)
        assertEquals(75, plan.workload(tasks.first()).missing)
        val full = planner.preview(ids, rules, now, RecordZone)
        assertTrue(full.proposed.zipWithNext().all { (a, b) -> b.startsAt >= a.endsAt + 10 * MINUTE_MS })
        val saved = full.proposed.first()
        local.fixedEvents.createEvent(FixedEvent(id(), "突发安排", saved.startsAt, saved.endsAt))
        assertTrue(runCatching { planner.apply(full, now) }.isFailure)
        assertTrue(local.workSessions.listWorkSessions().isEmpty())
        val fresh = planner.preview(ids, rules, now, RecordZone)
        planner.apply(fresh, now)
        assertTrue(runCatching { planner.apply(fresh, now) }.isFailure)
        assertEquals(fresh.proposed.size, local.workSessions.listWorkSessions().size)
    }

    @Test fun explicitUnlockMoveAndRemovalKeepOtherSessions() = runBlocking {
        val task = seed().first()
        val existing = local.workSessions.createWorkSession(WorkSession(id(), task.id, monday.atMinute(540), monday.atMinute(570), isLocked = true))
        val plan = planner.preview(setOf(task.id), rules, now, RecordZone)
        assertTrue(plan.lockWarnings().getValue(existing.id).contains("交互设计"))
        assertTrue(plan.violations().isEmpty())
        val unlocked = existing.copy(isLocked = false)
        val next = plan.change(existing, unlocked)
        assertTrue(next.lockWarnings().isEmpty())
        assertTrue(next.violations().isEmpty())
        val moved = unlocked.copy(startsAt = monday.atMinute(950), endsAt = monday.atMinute(980))
        planner.apply(next.change(unlocked, moved), now)
        assertEquals(moved, local.workSessions.findWorkSessionById(existing.id))
        val again = planner.preview(setOf(task.id), rules, now, RecordZone)
        planner.apply(again.change(moved, null), now)
        assertNull(local.workSessions.findWorkSessionById(existing.id))
        assertEquals(plan.proposed.size, local.workSessions.listWorkSessions().size)
    }

    @Test fun failureAfterMovementAndInsertRollsBackBoth() = runBlocking {
        val task = seed().first()
        val session = local.workSessions.createWorkSession(
            WorkSession(id(), task.id, monday.atMinute(900), monday.atMinute(930)))
        val source = object : WorkSessionDataSource by local.workSessions {
            override suspend fun createWorkSessions(values: List<WorkSession>): List<WorkSession> {
                local.workSessions.createWorkSession(values.first())
                error("injected failure")
            }
        }
        val failing = WeeklyPlanning(DefaultWorkSessionRepository(source, local.tasks, local.fixedEvents,
            local.workspaces, local.actorId, local.transaction))
        val draft = failing.preview(setOf(task.id), rules, now, RecordZone)
        val moved = draft.change(session, session.copy(startsAt = monday.atMinute(940), endsAt = monday.atMinute(970)))
        assertEquals("injected failure", runCatching { failing.apply(moved, now) }.exceptionOrNull()?.message)
        assertEquals(listOf(session), local.workSessions.listWorkSessions())
    }

    @Test fun capacityExplainsOnlyRelevantLocksAndStageLimits() {
        val task = Task(title = "周一截止", estimatedMinutes = 45, deadlineAt = monday.atMinute(720))
        val event = ScheduleOccurrence("key", id(), "课程", monday.atMinute(540), monday.atMinute(720), createdBy = local.actorId)
        val friday = monday.plusDays(4)
        val lock = WorkSession(id(), id(), friday.atMinute(540), friday.atMinute(720), local.actorId, isLocked = true)
        val input = WeekInput(local.actorId, listOf(task), emptyMap(), listOf(lock), listOf(event), now)
        fun explain(data: WeekInput, target: Task = task) =
            WeeklyPlan(data, rules, RecordZone).recalculate().workload(target).reason.orEmpty()
        assertTrue(explain(input).contains("截止前容量不足"))
        assertTrue(explain(input.copy(events = listOf(event.copy(endsAt = monday.atMinute(715))))).contains("连续空档不足"))
        val early = lock.copy(startsAt = monday.atMinute(540), endsAt = monday.atMinute(720))
        assertTrue(explain(input.copy(events = emptyList(), sessions = listOf(early))).contains("锁定"))
        val staged = task.copy(stages = listOf(TaskStage(id(), "准备", 15, TaskStatus.TODO),
            TaskStage(id(), "汇报", 30, TaskStatus.TODO)))
        val prior = early.copy(taskId = staged.id, stageId = staged.stages.first().id, startsAt = monday.atMinute(705))
        assertTrue(explain(input.copy(tasks = listOf(staged), events = emptyList(), sessions = listOf(prior)), staged)
            .contains("阶段顺序"))
    }

    @Test fun priorityPersonalEstimateExpiredAndLockedCapacity() {
        val task = Task(title = "紧急", priority = TaskPriority.URGENT, estimatedMinutes = 300,
            personalEstimate = PersonalEstimate(55))
        val late = Task(title = "已过期", estimatedMinutes = 45, deadlineAt = now - MINUTE_MS)
        val other = Task(title = "普通", estimatedMinutes = 60)
        val input = WeekInput(local.actorId, listOf(other, late, task), emptyMap(), emptyList(), emptyList(), now)
        val plan = WeeklyPlan(input, rules.copy(days = 1, until = 605), RecordZone).recalculate()
        assertTrue(plan.proposed.all { it.taskId == task.id })
        assertEquals(0, plan.workload(task).missing)
        assertEquals(60, plan.workload(other).missing)
        assertEquals(45, plan.workload(late).missing)
        val first = plan.proposed.first()
        val keep = first.copy(isLocked = true)
        val reduced = plan.change(first, keep).copy(rules = rules.copy(from = 660)).recalculate()
        assertTrue(keep in reduced.proposed)
        assertTrue(keep.id in reduced.violations())
        assertTrue(weekChanges(plan.proposed, reduced.proposed).any { it.label == "新增" })
    }
}
