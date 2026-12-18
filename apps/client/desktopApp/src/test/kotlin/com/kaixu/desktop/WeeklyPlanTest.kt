package com.kaixu.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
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
            Task(title = "准备课程答辩", estimatedMinutes = 90),
        ).map { graph.taskUseCases.create(it) }
    }

    @Test fun weeklySelectionReplanUndoAndExplicitSave() {
        runBlocking { seed() }
        val narrow = mutableStateOf(false)
        compose.setContent {
            if (open.value) Box(if (narrow.value) Modifier.width(760.dp) else Modifier.fillMaxSize()) { WeeklyPanel(local, graph.workSessionUseCases, { now }) {} }
        }
        fun tag(s: String) = compose.onNodeWithTag(s)
        fun wait(s: String) = compose.waitUntil(10000) { compose.onAllNodesWithTag(s).fetchSemanticsNodes().isNotEmpty() }
        fun capture(name: String) {
            compose.waitForIdle()
            val png = File("build/reports/workspaces/$name.png")
            png.parentFile.mkdirs()
            Image.makeFromBitmap(tag("weekly-panel").captureToImage().asSkiaBitmap()).use {
                png.writeBytes(requireNotNull(it.encodeToData()).bytes)
            }
        }
        wait("bar-draft-1")
        tag("bar-draft-1").performClick()
        tag("week-lock").performClick()
        tag("week-undo").performClick()
        tag("week-settings").performClick()
        tag("pace-EVEN").performClick()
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

    @Test fun focusedTaskSeparatesSavedAndDraftTime() = runBlocking {
        val task = seed().first()
        local.workSessions.createWorkSession(WorkSession(id(), task.id, monday.atMinute(750), monday.atMinute(780), local.actorId))
        compose.setContent {
            if (open.value) Box(Modifier.width(760.dp)) { WeeklyPanel(local, graph.workSessionUseCases, { now }) {} }
        }
        compose.waitUntil(10000) { compose.onAllNodesWithTag("bar-draft-1").fetchSemanticsNodes().isNotEmpty() }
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
