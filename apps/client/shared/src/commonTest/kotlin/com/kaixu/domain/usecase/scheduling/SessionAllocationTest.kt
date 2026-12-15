package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.WorkSessionDraft
import com.kaixu.domain.model.scheduling.WorkSessionSaveResult
import com.kaixu.domain.model.scheduling.toEditDraft
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.validation.scheduling.ShanghaiTime
import com.kaixu.testing.TestWorkSessionRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionAllocationTest {
    private val repository = TestWorkSessionRepository()
    private val store = repository.store
    private val zone = LocalZone.of("Asia/Shanghai")
    private val plans = WorkSessionUseCases(repository, zone)
    private val task = Task(id = "report", title = "用户研究报告", estimatedMinutes = 180)
    private fun at(time: String, day: Int = 14) =
        requireNotNull(ShanghaiTime.parseOrNull("2026-12-$day $time"))

    @Test
    fun countsOnlyPersonalTimeBeforeDeadlineAndDoesNotDoubleCountOverlaps() = runTest {
        store.putTask(task.copy(deadlineAt = at("13:00")))
        store.putWorkSession(WorkSession("done", task.id, at("07:00"), at("07:30"), status = WorkSessionStatus.COMPLETED))
        store.putWorkSession(WorkSession("past", task.id, at("08:00"), at("09:00")))
        store.putWorkSession(WorkSession("now", task.id, at("09:30"), at("10:30")))
        store.putWorkSession(WorkSession("overlap", task.id, at("10:20"), at("10:50")))
        store.putWorkSession(WorkSession("late", task.id, at("12:45"), at("13:15")))
        store.putWorkSession(WorkSession("cancel", task.id, at("11:00"), at("12:00"), status = WorkSessionStatus.CANCELLED))
        store.putWorkSession(WorkSession("private", task.id, at("11:00"), at("12:00"), ownerUserId = "another"))
        val data = plans.suggestSlots(task.id, at("10:00"))
        assertEquals(85, data.durationMinutes)
        val workload = data.workload(listOf(
            WorkSessionSlot(at("10:40"), at("11:15")),
            WorkSessionSlot(at("11:00"), at("11:35")),
        ))
        assertEquals(30L, workload.completedMinutes)
        assertEquals(65L, workload.scheduledMinutes)
        assertEquals(45L, workload.draftMinutes)
        assertEquals(90L, workload.elapsedMinutes)
        assertEquals(15L, workload.lateMinutes)
        assertEquals(40, workload.remainingMinutes)
        assertEquals(data.workload(), plans.suggestSlots(task.id, at("10:00"), "2026-12-21").workload())
    }

    @Test
    fun redistributesShortDaysAndPreservesTheExactOddMinuteTarget() = runTest {
        store.putTask(task.copy(deadlineDate = "2026-12-16"))
        store.putEvent(FixedEvent("trip", "调研", at("08:20", 15), at("22:00", 15)))
        val data = plans.suggestSlots(task.id, at("08:00"))
        val balanced = data.allocate(151, 75, 10, SessionPace.BALANCED)
        assertEquals(listOf(66L, 20L, 65L), balanced.slots.map { it.minutes })
        assertEquals(0, balanced.missingMinutes)
        assertTrue(data.allocate(151, 75, 10, SessionPace.COMPACT).slots.all { it.endsAt <= at("22:00") })
        assertTrue(store.sessions.isEmpty())
        assertEquals(0L, plans.revision.value)
    }

    @Test
    fun partialPreviewRespectsBreaksAroundExistingSessionsAndDrafts() = runTest {
        store.putTask(task.copy(deadlineAt = at("11:00")))
        store.putWorkSession(WorkSession("reserved", task.id, at("09:00"), at("09:30")))
        val data = plans.suggestSlots(task.id, at("08:00"))
        val draft = WorkSessionSlot(at("10:20"), at("10:30"))
        val result = data.allocate(120, 60, 10, SessionPace.COMPACT, reserved = listOf(draft))
        assertEquals(listOf(
            WorkSessionSlot(at("08:00"), at("08:50")),
            WorkSessionSlot(at("09:40"), at("10:10")),
            WorkSessionSlot(at("10:40"), at("11:00")),
        ), result.slots)
        assertEquals(20, result.missingMinutes)
        assertEquals(1, store.sessions.size)
    }

    @Test
    fun deadlineIncludesMidnightAndOnlyOneBreakIsNeededAcrossDays() = runTest {
        store.putTask(task.copy(deadlineDate = "2026-12-15"))
        val data = plans.suggestSlots(task.id, at("23:20"))
        val split = data.allocate(80, 40, 10, SessionPace.BALANCED, DailyWorkWindow(0, 1440))
        assertEquals(listOf(WorkSessionSlot(at("23:20"), at("00:00", 15)),
            WorkSessionSlot(at("00:10", 15), at("00:50", 15))), split.slots)
        assertEquals(at("00:00", 16), data.deadlineMillis)
        val late = plans.suggestSlots(task.id, at("00:00", 16))
        assertEquals(80, late.allocate(80, 40, 10, SessionPace.COMPACT).missingMinutes)
    }

    @Test
    fun partialPlansAvoidTinyFinalBlocksAndKeepTheWholeMinuteCapacity() = runTest {
        store.putTask(task.copy(deadlineAt = at("10:00")))
        val data = plans.suggestSlots(task.id, at("08:00"))
        val partial = data.allocate(180, 45, 10, SessionPace.COMPACT)
        assertEquals(listOf(34L, 33L, 33L), partial.slots.map { it.minutes })
        assertEquals(80, partial.missingMinutes)
        assertEquals(at("10:00"), partial.slots.last().endsAt)
    }

    @Test
    fun unknownEstimateStaysUnknownAndEachPreviewIsBounded() = runTest {
        store.putTask(task.copy(estimatedMinutes = null))
        val data = plans.suggestSlots(task.id, at("07:30"))
        assertNull(data.workload().remainingMinutes)
        val limited = data.allocate(100, 1, 0, SessionPace.COMPACT)
        assertTrue(limited.truncated)
        assertEquals(MAX_PREVIEW_PARTS, limited.slots.size)
        assertEquals(50, limited.missingMinutes)
    }

    @Test
    fun minuteCapacityAccountsForFragmentationAndDoesNotCrossTheSevenDayWindow() = runTest {
        store.putTask(task.copy(deadlineDate = "2026-12-28"))
        val data = plans.suggestSlots(task.id, at("08:00"))
        val limited = data.allocate(700, 30, 10, SessionPace.BALANCED, DailyWorkWindow(480, 540))
        assertEquals(350, limited.allocatedMinutes)
        assertEquals(350, limited.missingMinutes)
        assertTrue(limited.slots.all { it.endsAt <= at("09:00", 20) })
    }

    @Test
    fun estimateAndScheduleAreConfirmedAndRolledBackTogether() = runTest {
        store.putTask(task.copy(deadlineAt = at("10:15")))
        val drafts = listOf(WorkSessionDraft(task.id, at("10:00"), at("10:30"), id = "draft"))
        val change = TaskEstimateChange(task.id, 180, 210)
        assertFailsWith<TaskEstimateChangedException> {
            plans.create(drafts, estimate = change.copy(expectedMinutes = 150))
        }
        val review = assertIs<WorkSessionSaveResult.NeedsConfirmation>(plans.create(drafts, estimate = change))
        assertIs<WorkSessionSaveResult.NeedsConfirmation>(
            plans.create(drafts, review.confirmation, estimate = change.copy(minutes = 220)))
        assertEquals(180, store.tasks[task.id]?.estimatedMinutes)
        assertEquals(0L, plans.revision.value)
        store.failNextSessionWrite = true
        assertFailsWith<IllegalStateException> { plans.create(drafts, review.confirmation, estimate = change) }
        assertEquals(180, store.tasks[task.id]?.estimatedMinutes)
        assertTrue(store.sessions.isEmpty())
        assertEquals(0L, plans.revision.value)
        val saved = plans.create(drafts, review.confirmation, estimate = change)
        assertIs<WorkSessionSaveResult.Saved>(saved)
        assertEquals(saved, plans.create(drafts, review.confirmation, estimate = change))
        assertEquals(210, store.tasks[task.id]?.estimatedMinutes)
        assertEquals(1L, plans.revision.value)
    }

    @Test
    fun editingEstimatePreservesOtherFieldsAndRejectsStaleOrForeignChanges() = runTest {
        store.putTask(task.copy(title = "已改名"))
        val other = task.copy(id = "assigned", createdBy = "other", assigneeUserId = repository.ownerUserId)
        store.putTask(other)
        val change = TaskEstimateChange(task.id, 180, 90)
        assertFailsWith<IllegalArgumentException> { plans.saveEstimate(change.copy(taskId = other.id)) }
        assertFailsWith<IllegalArgumentException> { plans.saveEstimate(change.copy(minutes = -5)) }
        val draft = WorkSessionDraft(other.id, at("11:00"), at("11:45"), id = "another")
        assertFailsWith<IllegalArgumentException> { plans.create(listOf(draft), estimate = change) }
        plans.saveEstimate(change)
        assertEquals(task.copy(title = "已改名", estimatedMinutes = 90), store.tasks[task.id])
        assertTrue(store.sessions.isEmpty())
        val old = WorkSession("old", task.id, at("09:00"), at("09:30"))
        store.putWorkSession(old)
        val edit = old.toEditDraft().copy(endsAt = at("09:45"))
        assertFailsWith<IllegalArgumentException> { plans.update(old.id, edit, old, estimate = change) }
        assertEquals(old, store.sessions[old.id])
        plans.update(old.id, edit, old, estimate = TaskEstimateChange(task.id, 90, null))
        assertNull(store.tasks[task.id]?.estimatedMinutes)
        assertEquals(edit.endsAt, store.sessions[old.id]?.endsAt)
        assertEquals(2L, plans.revision.value)
    }

    @Test
    fun rescueMovesStartOnlyAsFarAsNeededAndQuantifiesPartialOptions() = runTest {
        store.putTask(task.copy(deadlineAt = at("10:00")))
        val data = plans.suggestSlots(task.id, at("00:00"))
        val request = AllocationSettings(180, 45, 10, SessionPace.COMPACT, DailyWorkWindow(), at("08:00"))
        val result = data.preview(request)
        assertEquals(80, result.plan.missingMinutes)
        val first = result.alternatives.first()
        assertEquals(at("06:30"), first.settings.start)
        assertEquals(at("06:30"), first.plan.slots.first().startsAt)
        assertEquals(at("10:00"), first.plan.slots.last().endsAt)
        assertEquals(0, first.plan.missingMinutes)
        assertTrue(result.alternatives.any { it.settings.breakMinutes == 5 && it.plan.missingMinutes == 70 })
        assertEquals(first.plan, data.preview(first.settings).plan)
        assertTrue(store.sessions.isEmpty())
    }

    @Test
    fun rescuePreservesManualAndBusyIntervalsAndNeverWidensToOvernight() = runTest {
        store.putTask(task.copy(deadlineAt = at("09:00")))
        store.putEvent(FixedEvent("meeting", "早课", at("06:30"), at("07:00")))
        val draft = WorkSessionSlot(at("07:00"), at("07:45"))
        val data = plans.suggestSlots(task.id, at("00:00"))
        val request = AllocationSettings(240, 45, 10, SessionPace.COMPACT, DailyWorkWindow(), at("08:00"))
        val options = data.preview(request, listOf(draft)).alternatives
        assertTrue(options.isNotEmpty())
        for (option in options) {
            assertTrue(option.plan.missingMinutes > 0)
            assertTrue(option.plan.slots.all { it.startsAt >= at("06:00") && it.endsAt <= at("09:00") })
            assertTrue(option.plan.slots.none { it.overlaps(draft) || it.overlaps(data.occupied.single()) })
        }
    }

    @Test
    fun balancedAvoidsScatteringShortWorkAcrossTheWholeWeek() = runTest {
        store.putTask(task)
        val data = plans.suggestSlots(task.id, at("08:00"))
        assertEquals(listOf(15L, 15L), data.allocate(30, 25, 5, SessionPace.BALANCED).slots.map { it.minutes })
        assertEquals(1, data.allocate(8, 10, 5, SessionPace.BALANCED).slots.size)
    }

    @Test
    fun recoveryRebalancesEachContinuousGapWithoutMovingItsEndpoints() = runTest {
        store.putTask(task.copy(deadlineAt = at("10:00", 15)))
        val data = plans.suggestSlots(task.id, at("20:30"))
        val plan = data.allocate(180, 45, 10, SessionPace.COMPACT)
        assertEquals(listOf(40L, 40L, 34L, 33L, 33L), plan.slots.map { it.minutes })
        assertEquals(at("20:30"), plan.slots.first().startsAt)
        assertEquals(at("10:00", 15), plan.slots.last().endsAt)
    }
}
