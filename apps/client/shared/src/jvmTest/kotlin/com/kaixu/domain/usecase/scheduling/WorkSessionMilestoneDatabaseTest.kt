package com.kaixu.domain.usecase.scheduling

import com.kaixu.app.di.AppGraph
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.sync.SessionProjection
import com.kaixu.data.datasource.local.sync.mergeSession
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.tasks.*
import com.kaixu.domain.validation.tasks.TaskInput
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class WorkSessionMilestoneDatabaseTest {
    private val a = TaskStep("a", "收集资料", false)
    private val b = TaskStep("b", "整理资料", false)
    private val stage = TaskStage("s", "调研", 60, TaskStatus.TODO, listOf(a, b), "列出三条结论")
    private val task = Task(id = "t", title = "报告", stages = listOf(stage))
    private val first = WorkSessionDraft(task.id, 10, 20, milestones = listOf(a.ref, b.ref))

    private fun database(test: suspend (KaiXuDatabase, LocalDataSources, WorkSessionUseCases) -> Unit) = runTest {
        val root = Files.createTempDirectory("milestones").toFile()
        val db = openDesktopDatabase(root.resolve("test.db"))
        try {
            val sources = LocalDataSources(db)
            test(db, sources, AppGraph(sources).workSessionUseCases)
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun progressAndRolloverPreserveHistoryAndRejectStaleSelections() = database { db, sources, cases ->
        sources.tasks.createTask(task)
        val one = assertIs<WorkSessionSaveResult.Saved>(cases.create(first)).session
        val two = assertIs<WorkSessionSaveResult.Saved>(cases.create(WorkSessionDraft(task.id, 30, 40,
            milestones = listOf(stage.ref, b.ref)))).session
        assertEquals(2, cases.queryByTask(task.id).milestoneAnchors[b.ref]?.size)
        val revision = cases.revision.value
        assertNull(cases.toggleMilestone(one, a.id, true))
        assertTrue(cases.revision.value > revision)
        assertTrue(cases.getDetail(one.id)!!.resolvedMilestones.first().done)
        assertFailsWith<IllegalArgumentException> { cases.rollover(one, two.copy(startsAt = 31)) }
        assertEquals(one, cases.findById(one.id))
        val moved = cases.rollover(one, two)
        assertEquals(listOf(stage.ref, b.ref), moved.milestones)
        val history = assertNotNull(cases.findById(one.id))
        assertEquals(WorkSessionStatus.COMPLETED, history.status)
        assertEquals(listOf(a.ref), history.milestones)
        assertEquals(stage.id, cases.toggleMilestone(moved, b.id, true)?.stageId)
        cases.toggleMilestone.completeStage(moved, stage.id)
        cases.toggleMilestone.block(moved, "等待反馈")
        val updated = assertNotNull(sources.tasks.findTaskById(task.id))
        assertEquals(TaskStatus.COMPLETED, updated.stages.single().status)
        assertEquals("等待反馈", updated.blockedNote)
        sources.tasks.updateTask(updated.copy(stages = listOf(stage.copy(steps = listOf(a)))))
        assertEquals(listOf(stage.ref), cases.findById(two.id)?.milestones)
        sources.tasks.updateTask(updated.copy(stages = emptyList()))
        assertNull(cases.findById(two.id)?.stageId)
        assertTrue(db.workSessionMilestoneDao().milestonesByTask(task.id).isEmpty())
    }

    @Test
    fun agendaAndCalendarResolveTheFirstRemainingGoalAndDetachCleanly() = database { db, sources, cases ->
        val graph = AppGraph(sources)
        val zone = com.kaixu.core.platform.LocalZone.of("Asia/Shanghai")
        val date = "2026-12-28"
        val start = zone.startOfDayMillis(date)
        sources.tasks.createTask(task)
        val session = assertIs<WorkSessionSaveResult.Saved>(cases.create(
            first.copy(startsAt = start, endsAt = start + 30 * MINUTE)
        )).session
        cases.toggleMilestone(session, a.id, true)
        val summary = graph.queryHomeAgenda.loadFeed(date, zone).agenda.entries.single().milestoneSummary
        assertTrue("整理资料" in summary.orEmpty())
        val calendar = graph.fixedEventUseCases.queryCalendar(CalendarQuery(CalendarViewMode.DAY, date), start, zone)
        assertEquals(summary, calendar.blocks.single().milestoneSummary)
        val old = db.workSessionDao().findById(session.id)!!
        sources.writeTransaction {
            mergeSession(db, SessionProjection(old.copy(taskId = null, detachedAt = start, detachReason = "TASK_DELETED"), null), old)
        }
        assertTrue(db.workSessionMilestoneDao().listBySession(session.id).isEmpty())
        assertTrue(cases.findById(session.id)!!.isDetached)
    }

    @Test
    fun conflictDuringSupplementLeavesBothTargetsAndSessionUntouched() = database { _, sources, cases ->
        sources.tasks.createTask(task)
        val original = assertIs<WorkSessionSaveResult.Saved>(cases.create(first)).session
        cases.create(WorkSessionDraft(task.id, 25, 35))
        assertFailsWith<IllegalArgumentException> {
            cases.rollover(original, draft = WorkSessionDraft(task.id, 30, 40))
        }
        assertEquals(original, cases.findById(original.id))
        assertEquals(2, cases.listByTask(task.id).size)
    }

    @Test
    fun remoteRescheduleAndBothDeletionPaths() = database { db, sources, cases ->
        sources.tasks.createTask(task)
        val session = assertIs<WorkSessionSaveResult.Saved>(cases.create(first)).session
        val dao = db.workSessionMilestoneDao()
        val before = db.workSessionDao().findById(session.id)!!
        sources.writeTransaction { mergeSession(db, SessionProjection(before.copy(startsAt = 11), null), before) }
        assertEquals(session.copy(startsAt = 11), cases.findById(session.id))
        val more = WorkSessionDraft(task.id, 30, 40, milestones = listOf(stage.ref))
        val second = assertIs<WorkSessionSaveResult.Saved>(cases.create(more)).session
        sources.workSessions.deleteWorkSessionById(second.id)
        assertTrue(dao.listBySession(second.id).isEmpty())
        assertEquals(task, sources.tasks.findTaskById(task.id))
        sources.tasks.deleteTaskById(task.id)
        assertTrue(dao.milestonesByTask(task.id).isEmpty())
        assertTrue(cases.findById(session.id)!!.isDetached)
    }

    @Test
    fun personalAnchorsDoNotGrantTaskWriteAccess() = database { _, sources, cases ->
        val other = task.copy(createdBy = "other", assigneeUserId = sources.actorId)
        sources.tasks.createTask(other)
        val one = assertIs<WorkSessionSaveResult.Saved>(cases.create(first)).session
        assertFalse(cases.getDetail(one.id)!!.canEditTask)
        assertFailsWith<IllegalArgumentException> { cases.toggleMilestone(one, a.id, true) }
        assertFailsWith<IllegalArgumentException> { cases.toggleMilestone.block(one, "卡点") }
        val only = cases.updateMilestones(one, listOf(a.ref))
        assertFailsWith<IllegalArgumentException> { cases.updateMilestones(only, stageRefs("missing")) }
        assertEquals(other, sources.tasks.findTaskById(task.id))
        val extra = WorkSessionDraft(task.id, 30, 40)
        val moved = cases.rollover(only, draft = extra)
        assertEquals(listOf(a.ref), cases.findById(moved.id)?.milestones)
    }

    @Test
    fun rejectCycleAndDuplicateStepIds() {
        val next = stage.copy(id = "last", dependsOn = listOf(stage.id))
        assertFailsWith<IllegalArgumentException> { TaskInput.normalized(task.copy(stages = listOf(stage, next))) }
        val cycle = listOf(stage.copy(dependsOn = listOf("last")), next.copy(steps = emptyList()))
        assertFailsWith<IllegalArgumentException> { TaskInput.normalized(task.copy(stages = cycle)) }
        val ordered = listOf(next.copy(steps = emptyList()), stage)
        assertEquals(listOf(stage.id, next.id), ordered.prerequisites().keys.toList())
        assertEquals(emptySet<String>(), listOf(next, stage.copy(status = TaskStatus.COMPLETED))
            .prerequisites(skipCompleted = true).getValue(next.id))
    }
}
