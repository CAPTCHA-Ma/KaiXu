package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionDraft
import com.kaixu.domain.model.scheduling.WorkSessionSaveResult
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.validation.scheduling.ShanghaiTime
import com.kaixu.testing.TestWorkSessionRepository
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SuggestWorkSessionSlotsTest {
    private val repository = TestWorkSessionRepository()
    private val store = repository.store
    private val zone = LocalZone.of("Asia/Shanghai")
    private val plans = WorkSessionUseCases(repository, zone)
    private val task = Task(id = "target", title = "实验报告", estimatedMinutes = 45)
    private fun at(time: String, day: String = "2026-12-14") =
        requireNotNull(ShanghaiTime.parseOrNull("$day $time"))

    @Test
    fun skipsOverlappingBusyPeriodsAcrossTasksAndAllowsExactDeadlineWithoutWriting() = runTest {
        store.putTask(task.copy(deadlineAt = at("11:15")))
        store.putEvent(FixedEvent("lecture", "周一课程", at("08:00", "2026-12-07"), at("10:00", "2026-12-07"),
            repeatWeekdays = setOf(1), repeatUntil = "2026-12-28"))
        store.putWorkSession(WorkSession("busy", "other", at("09:30"), at("10:30")))
        store.putWorkSession(WorkSession("cancelled", task.id, at("10:30"), at("12:00"), status = WorkSessionStatus.CANCELLED))
        store.putWorkSession(WorkSession("private", "other", at("10:30"), at("11:30"), ownerUserId = "other"))
        val before = store.sessions.toMap()
        val result = plans.suggestSlots(task.id, at("07:30"))
        assertEquals(listOf(WorkSessionSlot(at("10:30"), at("11:15"))), result.slots)
        assertEquals(listOf(
            WorkSessionSlot(at("08:00"), at("10:00")),
            WorkSessionSlot(at("09:30"), at("10:30")),
        ), result.occupied)
        assertEquals(before, store.sessions)
        assertEquals(0L, plans.revision.value)
    }

    @Test
    fun cancelledOccurrenceFreesTimeAndLateChangeStillRequiresConfirmation() = runTest {
        store.putTask(task.copy(deadlineDate = "2026-12-14"))
        val event = FixedEvent("series", "讨论", at("19:00"), at("22:00"),
            repeatWeekdays = setOf(1), repeatUntil = "2026-12-28")
        store.putEvent(event)
        store.putEvent(event.copy(id = "skip", seriesId = event.id, originalDate = "2026-12-14",
            isOverride = true, isCancelled = true, repeatWeekdays = null, repeatUntil = null))
        val slot = plans.suggestSlots(task.id, at("21:00") + 1, durationMinutes = 45).slots.first()
        assertEquals(at("21:01"), slot.startsAt)
        assertEquals(at("21:46"), slot.endsAt)
        store.putEvent(FixedEvent("late", "临时会议", at("21:35"), at("22:30")))
        val draft = WorkSessionDraft(task.id, slot.startsAt, slot.endsAt)
        assertIs<WorkSessionSaveResult.NeedsConfirmation>(plans.create(draft))
        assertTrue(store.sessions.isEmpty())
    }

    @Test
    fun respectsCalendarStartDateAndLimitsSuggestionsToSevenDays() = runTest {
        store.putTask(task.copy(estimatedMinutes = null))
        val result = plans.suggestSlots(task.id, at("09:00"), fromDate = "2026-12-16")
        assertEquals(60, result.durationMinutes)
        assertEquals(at("08:00", "2026-12-16"), result.slots.first().startsAt)
        assertEquals(7, result.slots.size)
        assertTrue(result.slots.zipWithNext().all { (a, b) -> a.endsAt <= b.startsAt })
        store.putEvent(FixedEvent("trip", "外出", at("07:00", "2026-12-16"), at("23:00", "2026-12-22")))
        assertTrue(plans.suggestSlots(task.id, at("09:00"), fromDate = "2026-12-16").slots.isEmpty())
    }

    @Test
    fun neverSuggestsPastTimeOrTimeAfterDeadlineAndSupportsShorterBlocks() = runTest {
        store.putTask(task.copy(deadlineAt = at("14:30")))
        assertTrue(plans.suggestSlots(task.id, at("14:00"), fromDate = "2026-12-11").slots.isEmpty())
        assertEquals(at("14:00"), plans.suggestSlots(task.id, at("14:00"), durationMinutes = 30).slots.single().startsAt)
        assertTrue(plans.suggestSlots(task.id, at("15:00")).slots.isEmpty())
    }

    @Test
    fun rejectsInaccessibleOrCompletedTasksAndInvalidDurations() = runTest {
        store.putTask(task.copy(createdBy = "elsewhere"))
        assertFailsWith<IllegalArgumentException> { plans.suggestSlots(task.id, at("08:00")) }
        store.putTask(task.copy(status = TaskStatus.COMPLETED))
        assertFailsWith<IllegalArgumentException> { plans.suggestSlots(task.id, at("08:00")) }
        store.putTask(task)
        assertFailsWith<IllegalArgumentException> { plans.suggestSlots(task.id, at("08:00"), durationMinutes = 0) }
    }

    @Test
    fun customHoursAndPendingDraftsLeaveEveryUsableGapIncludingOddMinutes() = runTest {
        store.putTask(task.copy(estimatedMinutes = 0, deadlineAt = at("08:13")))
        store.putEvent(FixedEvent("morning", "晨会", at("06:30"), at("07:05")))
        val result = plans.suggestSlots(task.id, at("05:33"))
        assertEquals(60, result.durationMinutes)
        val gaps = result.freeTime(
            window = DailyWorkWindow(6 * 60, 10 * 60),
            reserved = listOf(WorkSessionSlot(at("07:42"), at("07:50"))),
        )
        assertEquals(listOf(
            WorkSessionSlot(at("06:00"), at("06:30")),
            WorkSessionSlot(at("07:05"), at("07:42")),
            WorkSessionSlot(at("07:50"), at("08:13")),
        ), gaps)
        assertEquals(listOf(WorkSessionSlot(at("07:05"), at("07:42"))), gaps.fitSessions(37))
        assertTrue(gaps.fitSessions(38).isEmpty())
    }

    @Test
    fun splitsOnlyWhenTheWholeDurationFitsAndRespectsBreaksAndExistingPlans() = runTest {
        store.putTask(task.copy(estimatedMinutes = 150, deadlineAt = at("11:00")))
        store.putWorkSession(WorkSession("first", task.id, at("08:00"), at("08:30")))
        store.putWorkSession(WorkSession("skip", task.id, at("08:30"), at("09:00"), status = WorkSessionStatus.CANCELLED))
        store.putEvent(FixedEvent("meeting", "例会", at("09:10"), at("09:30")))
        val result = plans.suggestSlots(task.id, at("08:00"))
        assertEquals(30L, result.alreadyPlannedMinutes)
        assertEquals(120, result.durationMinutes)
        val gaps = result.freeTime()
        val split = gaps.splitSession(120, maxMinutes = 40, breakMinutes = 10)
        assertEquals(listOf(
            WorkSessionSlot(at("08:30"), at("09:10")),
            WorkSessionSlot(at("09:30"), at("10:10")),
            WorkSessionSlot(at("10:20"), at("11:00")),
        ), split)
        assertTrue(gaps.splitSession(121, maxMinutes = 40, breakMinutes = 10).isEmpty())
        assertEquals(2, store.sessions.size)
    }

    @Test
    fun breaksContinueAcrossGapsAndShortFinalPiecesAreBalanced() = runTest {
        val windows = listOf(WorkSessionSlot(at("08:00"), at("08:40")), WorkSessionSlot(at("08:43"), at("10:00")))
        val segments = windows.splitSession(80, 40, 10)
        assertEquals(at("08:50"), segments.last().startsAt)
        assertEquals(listOf(31L, 30L), windows.splitSession(61, 60, 5).map { it.minutes })
        assertFailsWith<IllegalArgumentException> { windows.splitSession(60, 0, 10) }
        assertFailsWith<IllegalArgumentException> { DailyWorkWindow(900, 800) }
    }

    @Test
    fun skipsTinyOpeningsWhenTheyWouldDisplaceFullFocusBlocks() {
        val gaps = listOf(
            WorkSessionSlot(at("08:00"), at("08:02")),
            WorkSessionSlot(at("08:04"), at("08:44")),
            WorkSessionSlot(at("09:00"), at("09:40")),
        )
        assertEquals(gaps.drop(1), gaps.splitSession(80, 40, 10))
        assertEquals(listOf(35L, 35L), gaps.splitSession(70, 40, 10).map { it.minutes })
        // 无法均分时，短空档也可以是唯一可行方案的一部分。
        assertEquals(listOf(2L, 40L), listOf(gaps.first(), gaps.last()).splitSession(42, 40, 10).map { it.minutes })
    }

    @Test
    fun findsEveryFeasibleSplitForSmallFragmentedCalendars() {
        val unit = 60_000L
        // 用穷举核对 8 分钟内所有忙闲组合，覆盖休息时间延伸到下一空档的情况。
        for (mask in 1..255) {
            fun free(i: Int) = i < 8 && mask and (1 shl i) != 0
            val gaps = buildList {
                var i = 0
                while (i < 8) {
                    val start = i
                    while (free(i)) i++
                    if (i > start) add(WorkSessionSlot(start * unit, i * unit))
                    i++
                }
            }
            for (pause in 0..3) {
                fun capacity(i: Int): Int {
                    if (i >= 8) return 0
                    var best = capacity(i + 1)
                    for (length in 1..3) {
                        if (!free(i + length - 1)) break
                        best = maxOf(best, length + capacity(i + length + pause))
                    }
                    return best
                }
                val possible = capacity(0)
                for (minutes in 1..possible + 1) {
                    val result = gaps.splitSession(minutes, 3, pause)
                    assertEquals(if (minutes <= possible) minutes.toLong() else 0L, result.sumOf { it.minutes },
                        "mask=$mask, break=$pause, minutes=$minutes")
                    assertTrue(result.all { part -> part.minutes in 1L..3L &&
                        gaps.any { it.startsAt <= part.startsAt && part.endsAt <= it.endsAt } })
                    assertTrue(result.zipWithNext().all { (a, b) -> a.endsAt + pause * unit <= b.startsAt })
                }
            }
        }
    }

    @Test
    fun editingExcludesOnlyTheReviewedSessionAndDoesNotDoubleCountItsTime() = runTest {
        store.putTask(task.copy(estimatedMinutes = 90))
        val original = WorkSession("edit", task.id, at("09:00"), at("10:00"), note = "草稿")
        val sibling = WorkSession("keep", task.id, at("10:00"), at("10:30"))
        store.putWorkSession(original)
        store.putWorkSession(sibling)
        val result = plans.suggestSlots(task.id, at("09:00"), editing = original)
        assertEquals(30L, result.alreadyPlannedMinutes)
        assertEquals(60, result.durationMinutes)
        assertEquals(WorkSessionSlot(at("09:00"), at("10:00")), result.slots.first())
        assertEquals(listOf(WorkSessionSlot(at("10:00"), at("10:30"))), result.occupied)
        assertEquals(result.occupied, result.sameTaskSlots)
        assertFailsWith<IllegalArgumentException> { plans.suggestSlots(task.id, at("09:00"), editing = original.copy(note = "旧版")) }
        assertFailsWith<IllegalArgumentException> { plans.suggestSlots(task.id, at("09:00"), editing = sibling.copy(taskId = "other")) }
    }
}
