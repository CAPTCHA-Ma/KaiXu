package com.kaixu.desktop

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
import java.nio.file.Files
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*

class WeeklyPlanTest {
    private val dir = Files.createTempDirectory("week").toFile()
    private val local = LocalDataSources(openDesktopDatabase(dir.resolve("test.db")))
    private val graph = AppGraph(local)
    private val planner = graph.workSessionUseCases.weekly
    private val monday = LocalDate.parse("2031-05-05")
    private val now = monday.atMinute(480)
    private val rules = WeekRules(monday.toString())
    private fun id() = UUID.randomUUID().toString()

    @After fun close() {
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

    @Test fun dailyExclusionsConstrainAutomaticSlotsButOnlyWarnOnManualEdits() = runBlocking {
        val form = WeekForm(monday, days = 3, exclusions = listOf(
            TimeWindow(480, 600), TimeWindow(645, 720), TimeWindow(765, 840), TimeWindow(945, 1200)))
        val limits = form.rules(allowOutsideHours = true)
        limits.dates.forEach {
            assertEquals(listOf(TimeWindow(600, 645), TimeWindow(720, 765), TimeWindow(840, 945)), limits.windows(it))
        }
        val task = graph.taskUseCases.create(Task(title = "按天安排", estimatedMinutes = 180))
        val plan = planner.preview(setOf(task.id), limits, now, RecordZone)
        assertEquals(4, plan.proposed.size)
        assertTrue(plan.proposed.all { plan.hoursWarning(it) == null })
        val slot = plan.proposed.first()
        val pause = slot.copy(startsAt = monday.atMinute(660), endsAt = monday.atMinute(705))
        val early = slot.copy(startsAt = monday.atMinute(490), endsAt = monday.atMinute(535))
        val late = slot.copy(startsAt = monday.atMinute(1090), endsAt = monday.atMinute(1135))
        listOf(early, late, pause).forEach {
            assertNotNull(plan.hoursWarning(it))
            assertNull(plan.problem(it))
        }
        assertEquals("时间已过或无效", plan.problem(early.copy(startsAt = now - MINUTE_MS)))
        assertEquals("超出排期日期", plan.problem(late.dragged(3, 0f)))
        val overlapping = plan.proposed.last().copy(id = slot.id)
        assertNull(plan.problem(overlapping))
        assertEquals("时段重叠", plan.warning(overlapping))
        val adjusted = plan.change(slot, pause)
        assertEquals(4, planner.apply(adjusted, now))
        assertTrue(local.workSessions.listWorkSessions().any { it.startsAt == pause.startsAt })
    }

    @Test fun focusIncludesSavedBlocksEventsAndDeadlinesEvenOutsidePreview() {
        val target = com.kaixu.desktop.presentation.ui.records.LocalRecordTarget(
            com.kaixu.desktop.presentation.ui.records.RecordKind.SESSION, "saved")
        val saved = CalendarBlockCardModel("s", "saved", target, CalendarBlockKindUi.WORK_SESSION,
            "原计划", now, now + 30 * MINUTE_MS, 480, 510, taskId = "a")
        val event = saved.copy(key = "e", kind = CalendarBlockKindUi.FIXED_EVENT, taskId = null)
        val date = monday.toString()
        val column = CalendarDayUiColumn(date, monday.atMinute(0), monday.atMinute(1440),
            listOf(saved, event), listOf(CalendarDeadlineChipModel("d", "b", "截止", "今天")))
        val snapshot = CalendarSnapshotUiModel(listOf(date), listOf(column))
        val focused = snapshot.withPreviewOverlay(emptyList(), emptySet(), "a").columns.single()
        assertFalse(focused.slices.single { it.key == "s" }.isDimmed)
        assertTrue(focused.slices.single { it.key == "e" }.isDimmed)
        assertTrue(focused.deadlines.single().isDimmed)
        assertFalse(snapshot.columns.single().deadlines.single().isDimmed)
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

    @Test fun deletingDraftRecordsSuppressedMinutesAcrossIncrementalPreview() = runBlocking {
        val main = graph.taskUseCases.create(Task(title = "主任务", estimatedMinutes = 90))
        val other = graph.taskUseCases.create(Task(title = "新任务", estimatedMinutes = 45))
        val initial = planner.preview(setOf(main.id), rules.copy(days = 1), now, RecordZone)
        assertEquals(2, initial.proposed.size)
        val removed = initial.proposed.last()
        val removedMinutes = ((removed.endsAt - removed.startsAt) / MINUTE_MS).toInt()
        val afterDelete = initial.change(removed, null)
        assertEquals(1, afterDelete.proposed.size)
        assertEquals(removedMinutes, afterDelete.suppressedMinutes[main.id])
        // 真实缺口仍保留在 workload 中，便于抽屉展示“还差 X 分钟”
        assertEquals(removedMinutes, afterDelete.workload(main).missing)
        // 增量勾选其他任务重算时，被删除的草稿不会“复活”
        val updated = planner.preview(setOf(main.id, other.id), rules.copy(days = 1), now, RecordZone, afterDelete)
        assertEquals(1, updated.proposed.count { it.taskId == main.id })
        assertEquals(1, updated.proposed.count { it.taskId == other.id })
        assertEquals(removedMinutes, updated.suppressedMinutes[main.id])
    }

    @Test fun manualOverlapProducesWarningAndPersistsOverlapConfirmed() = runBlocking {
        val task = graph.taskUseCases.create(Task(title = "可重叠任务", estimatedMinutes = 90))
        val event = local.fixedEvents.createEvent(FixedEvent(id(), "固定例会", monday.atMinute(780), monday.atMinute(840)))
        val plan = planner.preview(setOf(task.id), rules.copy(days = 1), now, RecordZone)
        assertEquals(2, plan.proposed.size)
        val first = plan.proposed.first()
        val second = plan.proposed.last()

        // 1. 手动调整为与其他草案时段重叠：不阻止应用，仅警告并保存 overlapConfirmed = true
        val overlappedPlan = plan.change(first, second.copy(id = first.id))
        assertTrue(overlappedPlan.violations().isEmpty())
        assertEquals("时段重叠", overlappedPlan.warning(overlappedPlan.proposed.first()))
        assertEquals("时段重叠", overlappedPlan.warning(overlappedPlan.proposed.last()))
        assertEquals(2, planner.apply(overlappedPlan, now))
        val savedOverlap = local.workSessions.listWorkSessions()
        assertEquals(2, savedOverlap.size)
        assertTrue(savedOverlap.all { it.overlapConfirmed })

        // 2. 与固定事件重叠：不阻止应用，提示固定事件名称并保存 overlapConfirmed = true
        local.workSessions.listWorkSessions().forEach { graph.workSessionUseCases.delete(it.id) }
        val fresh = planner.preview(setOf(task.id), rules.copy(days = 1), now, RecordZone)
        val hitEvent = fresh.proposed.first().copy(startsAt = event.startsAt, endsAt = event.startsAt + 45 * MINUTE_MS)
        val eventPlan = fresh.change(fresh.proposed.first(), hitEvent)
        assertTrue(eventPlan.violations().isEmpty())
        assertEquals("与「固定例会」冲突", eventPlan.warning(hitEvent))
        assertEquals(2, planner.apply(eventPlan, now))
        val savedEvent = local.workSessions.listWorkSessions()
        assertTrue(savedEvent.single { it.startsAt == event.startsAt }.overlapConfirmed)
        assertFalse(savedEvent.single { it.startsAt != event.startsAt }.overlapConfirmed)

        // 3. 间隔不足 rest（5 分钟 < 10 分钟）：仅提示需间隔，实际不重叠则 overlapConfirmed = false
        local.workSessions.listWorkSessions().forEach { graph.workSessionUseCases.delete(it.id) }
        val gapPlanBase = planner.preview(setOf(task.id), rules.copy(days = 1), now, RecordZone)
        val gapFirst = gapPlanBase.proposed.first()
        val gapSecond = gapPlanBase.proposed.last()
        val tightSecond = gapSecond.copy(startsAt = gapFirst.endsAt + 5 * MINUTE_MS, endsAt = gapFirst.endsAt + 50 * MINUTE_MS)
        val tightPlan = gapPlanBase.change(gapSecond, tightSecond)
        assertTrue(tightPlan.violations().isEmpty())
        assertEquals("需间隔 10 分钟", tightPlan.warning(tightSecond))
        assertEquals(2, planner.apply(tightPlan, now))
        val savedTight = local.workSessions.listWorkSessions()
        assertEquals(2, savedTight.size)
        assertTrue(savedTight.none { it.overlapConfirmed })
    }

    @Test fun multiStageSessionsAllocateBudgetByWeightAndUniformSplit() {
        val sA = TaskStage(id(), "阶段A", 30, TaskStatus.TODO)
        val sB = TaskStage(id(), "阶段B", 60, TaskStatus.TODO)
        val weightedTask = Task(title = "按权重分摊", estimatedMinutes = 90, stages = listOf(sA, sB))
        val multi45 = WorkSession(id(), weightedTask.id, monday.atMinute(540), monday.atMinute(585), local.actorId)
            .withMilestones(listOf(sA.ref, sB.ref))
        assertNull(multi45.stageId)
        assertEquals(mapOf(sA.id to 15, sB.id to 30), weightedTask.bookedStageMinutes(listOf(multi45), now))

        // 最大余数法：50m 按 30:60 权重 -> 16.666 & 33.333 -> 17m & 33m
        val multi50 = WorkSession(id(), weightedTask.id, monday.atMinute(540), monday.atMinute(590), local.actorId)
            .withMilestones(listOf(sA.ref, sB.ref))
        assertEquals(mapOf(sA.id to 17, sB.id to 33), weightedTask.bookedStageMinutes(listOf(multi50), now))

        // 周排程扣减已排 45m（A=15m, B=30m），只补排剩余 A=15m 与 B=30m，且草案自动写入 milestones
        val input = WeekInput(local.actorId, listOf(weightedTask), emptyMap(), listOf(multi45), emptyList(), now)
        val plan = WeeklyPlan(input, rules.copy(days = 2), RecordZone).recalculate()
        assertEquals(listOf(15L, 30L), plan.proposed.map { (it.endsAt - it.startsAt) / MINUTE_MS })
        assertEquals(listOf(listOf(sA.ref), listOf(sB.ref)), plan.proposed.map { it.milestones })
        assertEquals(listOf(sA.id, sB.id), plan.proposed.map { it.stageId })
        assertTrue(plan.violations().isEmpty())

        // 存在未设估时的阶段：45m 在 2 个有效阶段间均匀平摊为 23m + 22m
        val unestimatedB = TaskStage(id(), "无估时阶段", null, TaskStatus.TODO)
        val mixedTask = Task(title = "均分分摊", estimatedMinutes = 90, stages = listOf(sA, unestimatedB))
        val mixedMulti = WorkSession(id(), mixedTask.id, monday.atMinute(540), monday.atMinute(585), local.actorId)
            .withMilestones(listOf(sA.ref, unestimatedB.ref, MilestoneRef(MilestoneTargetKind.STAGE, "deleted-stage")))
        assertEquals(mapOf(sA.id to 23, unestimatedB.id to 22), mixedTask.bookedStageMinutes(listOf(mixedMulti), now))
    }

    @Test fun multiStageSessionsRespectDagSequentialConstraintsAndAvoidCoBoundSelfLock() {
        val a = TaskStage(id(), "需求调研", 30, TaskStatus.TODO)
        val b = TaskStage(id(), "架构设计", 60, TaskStatus.TODO, dependsOn = listOf(a.id))
        val c = TaskStage(id(), "编码联调", 30, TaskStatus.TODO, dependsOn = listOf(b.id))
        val dagTask = Task(title = "DAG任务", estimatedMinutes = 120, stages = listOf(a, b, c))

        // 场景 1：已有双阶段 [A, B] 共 90m（刚好覆盖 A 30m + B 60m），周排程应直接从其后排 C 30m
        val fullAB = WorkSession(id(), dagTask.id, monday.atMinute(540), monday.atMinute(630), local.actorId)
            .withMilestones(listOf(a.ref, b.ref))
        val dagPlan = WeeklyPlan(
            WeekInput(local.actorId, listOf(dagTask), emptyMap(), listOf(fullAB), emptyList(), now),
            rules.copy(days = 2),
            RecordZone,
        ).recalculate()
        assertEquals(1, dagPlan.proposed.size)
        assertEquals(c.id, dagPlan.proposed.single().stageId)
        assertEquals(listOf(c.ref), dagPlan.proposed.single().milestones)
        assertTrue(dagPlan.proposed.single().startsAt >= fullAB.endsAt + 10 * MINUTE_MS)
        assertTrue(dagPlan.violations().isEmpty())

        // 同一时段从 A+B 改绑为 B 后，A 的 30 分钟已不再有安排。
        assertNull(dagPlan.problem(fullAB))
        assertEquals("请先安排前置阶段", dagPlan.problem(fullAB.withMilestones(listOf(b.ref))))

        // 拖动 C 到 fullAB 结束之前 -> 检出前置违例；把 fullAB 拖到 C 之后 -> 检出后续违例
        val earlyC = dagPlan.proposed.single().copy(startsAt = monday.atMinute(540), endsAt = monday.atMinute(570))
        assertEquals("请先安排前置阶段", dagPlan.problem(earlyC))
        val lateAB = fullAB.copy(startsAt = monday.plusDays(1).atMinute(540), endsAt = monday.plusDays(1).atMinute(630))
        assertEquals("晚于后续阶段", dagPlan.problem(lateAB))

        // 关联阶段之一已完成 -> 检出阶段已变化
        val completedStageTask = dagTask.copy(stages = listOf(a.copy(status = TaskStatus.COMPLETED), b, c))
        val completedPlan = WeeklyPlan(
            WeekInput(local.actorId, listOf(completedStageTask), emptyMap(), listOf(fullAB), emptyList(), now),
            rules.copy(days = 2),
            RecordZone,
        )
        assertEquals("阶段已变化", completedPlan.problem(fullAB))

        // 场景 2：同段共绑 [A, B] 60m（A=20m, B=40m），剩余 A=10m、B=20m -> 不因同段共绑导致 A 自锁
        val partialAB = WorkSession(id(), dagTask.id, monday.atMinute(540), monday.atMinute(600), local.actorId)
            .withMilestones(listOf(a.ref, b.ref))
        val coBoundPlan = WeeklyPlan(
            WeekInput(local.actorId, listOf(dagTask), emptyMap(), listOf(partialAB), emptyList(), now),
            rules.copy(days = 2),
            RecordZone,
        ).recalculate()
        assertEquals(listOf(a.id, b.id, c.id), coBoundPlan.proposed.map { it.stageId })
        assertEquals(listOf(10L, 20L, 30L), coBoundPlan.proposed.map { (it.endsAt - it.startsAt) / MINUTE_MS })
        assertTrue(coBoundPlan.violations().isEmpty())

        // 场景 3：顺序兜底模式（无 dependsOn）下多阶段时段的前后序违例校验
        val seqA = TaskStage(id(), "序1", 30, TaskStatus.TODO)
        val seqB = TaskStage(id(), "序2", 30, TaskStatus.TODO)
        val seqC = TaskStage(id(), "序3", 30, TaskStatus.TODO)
        val seqTask = Task(title = "顺序任务", estimatedMinutes = 90, stages = listOf(seqA, seqB, seqC))
        val seqAB = WorkSession(id(), seqTask.id, monday.atMinute(600), monday.atMinute(660), local.actorId)
            .withMilestones(listOf(seqA.ref, seqB.ref))
        val seqSlotC = WorkSession(id(), seqTask.id, monday.atMinute(690), monday.atMinute(720), local.actorId)
            .withMilestones(listOf(seqC.ref))
        val seqPlan = WeeklyPlan(
            WeekInput(local.actorId, listOf(seqTask), emptyMap(), listOf(seqAB, seqSlotC), emptyList(), now),
            rules.copy(days = 2),
            RecordZone,
        )
        assertTrue(seqPlan.violations().isEmpty())
        val movedABLate = seqAB.copy(startsAt = monday.atMinute(730), endsAt = monday.atMinute(790))
        assertTrue(seqPlan.problem(movedABLate).orEmpty().contains("后续阶段"))
        val movedCEarly = seqSlotC.copy(startsAt = monday.atMinute(540), endsAt = monday.atMinute(570))
        assertEquals("请先安排前置阶段", seqPlan.problem(movedCEarly))
    }

    @Test fun sessionPlannerPrefillsStageDurationRespectsDependsOnAndInheritsMilestonesOnSplit() = runBlocking {
        val stageA = TaskStage(id(), "前置调研", 30, TaskStatus.TODO)
        val stageB = TaskStage(id(), "核心开发", 90, TaskStatus.TODO, dependsOn = listOf(stageA.id))
        val task = graph.taskUseCases.create(
            Task(title = "单阶段排期测试", estimatedMinutes = 180, stages = listOf(stageA, stageB)),
        )
        // stageA 在 09:00-09:30，stageB 已排 30m（09:40-10:10），故 stageB 剩余 60m 且推荐不早于 09:30
        local.workSessions.createWorkSession(
            WorkSession(id(), task.id, monday.atMinute(540), monday.atMinute(570), local.actorId)
                .withMilestones(listOf(stageA.ref)),
        )
        local.workSessions.createWorkSession(
            WorkSession(id(), task.id, monday.atMinute(580), monday.atMinute(610), local.actorId)
                .withMilestones(listOf(stageB.ref)),
        )
        val suggestions = graph.workSessionUseCases.suggestSlots(task.id, now, monday.toString(), zone = RecordZone)
        val sessionPlanner = SessionPlanner(monday, initialDraft = null, initialStageId = stageB.id)
        sessionPlanner.loaded(suggestions)

        assertEquals(1, sessionPlanner.parts.size)
        assertEquals(60, sessionPlanner.active.minutes)
        assertEquals(listOf(stageB.ref), sessionPlanner.active.milestones)
        assertTrue(requireNotNull(sessionPlanner.active.slot).startsAt >= monday.atMinute(570))

        // splitInto(2) 拆分为 2 段 30m + 30m，均继承 stageB 关联
        sessionPlanner.splitInto(2, suggestions)
        assertEquals(listOf(30, 30), sessionPlanner.parts.map { it.minutes })
        assertTrue(sessionPlanner.parts.all { it.milestones == listOf(stageB.ref) })

        // add() 追加第 3 段也继承 stageB 关联
        sessionPlanner.add(suggestions)
        assertEquals(3, sessionPlanner.parts.size)
        assertTrue(sessionPlanner.parts.all { it.milestones == listOf(stageB.ref) })

        // applyAllocation(append = false) 拆分当前段 -> 全部子段继承 active.milestones
        val activeSlot = requireNotNull(sessionPlanner.active.slot)
        val splitAlloc = SessionAllocation(
            slots = listOf(
                WorkSessionSlot(activeSlot.startsAt, activeSlot.startsAt + 15 * MINUTE_MS),
                WorkSessionSlot(activeSlot.startsAt + 25 * MINUTE_MS, activeSlot.startsAt + 40 * MINUTE_MS),
            ),
            requestedMinutes = 30,
            truncated = false,
            balancedFallback = false,
        )
        sessionPlanner.applyAllocation(splitAlloc, append = false)
        assertEquals(4, sessionPlanner.parts.size)
        assertTrue(sessionPlanner.parts.all { it.milestones == listOf(stageB.ref) })

        // applyAllocation(append = true) 补齐追加 -> 继承 defaultMilestones
        val appendAlloc = SessionAllocation(
            slots = listOf(WorkSessionSlot(monday.plusDays(1).atMinute(540), monday.plusDays(1).atMinute(570))),
            requestedMinutes = 30,
            truncated = false,
            balancedFallback = false,
        )
        sessionPlanner.applyAllocation(appendAlloc, append = true)
        assertEquals(5, sessionPlanner.parts.size)
        assertTrue(sessionPlanner.parts.all { it.milestones == listOf(stageB.ref) })
    }
}
