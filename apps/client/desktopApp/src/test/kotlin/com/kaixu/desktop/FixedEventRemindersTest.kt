package com.kaixu.desktop

import com.kaixu.app.di.AppGraph
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.desktop.presentation.ui.records.recordTimeInput
import com.kaixu.desktop.presentation.viewmodel.scheduling.FixedEventReminders
import com.kaixu.domain.model.scheduling.CalendarQuery
import com.kaixu.domain.model.scheduling.CalendarViewMode
import com.kaixu.domain.model.scheduling.CalendarWorkspaceFilter
import com.kaixu.domain.model.scheduling.EditScope
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.scheduling.FixedEventTarget
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.usecase.scheduling.FixedEventSaveResult
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineWindow
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

internal class EventTestClock(var time: Long) : Clock() {
    override fun getZone(): ZoneId = ZoneId.of("Asia/Shanghai")
    override fun withZone(zone: ZoneId): Clock = fixed(instant(), zone)
    override fun instant(): Instant = Instant.ofEpochMilli(time)
}

internal fun eventTime(value: String) =
    LocalDateTime.parse(value).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()

class FixedEventRemindersTest {
    private val zone = LocalZone.of("Asia/Shanghai")

    private fun inRoom(test: suspend (LocalDataSources) -> Unit) = runBlocking {
        val directory = Files.createTempDirectory("kaixu-event-time").toFile()
        val sources = LocalDataSources(openDesktopDatabase(directory.resolve("test.db")))
        try {
            test(sources)
        } finally {
            sources.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun weeklyFixtureUsesFinalTimesInAllViewsAndRejectedSplitChangesNothing() = inRoom { sources ->
        val data = requireNotNull(javaClass.getResource("/fixed-events/weekly.json")).readText()
        val sample = Json.parseToJsonElement(data).jsonObject
        fun JsonObject.text(field: String) = getValue(field).jsonPrimitive.content
        val series = sample.getValue("series").jsonObject
        val move = sample.getValue("move").jsonObject
        val cancel = sample.getValue("cancel").jsonObject
        val split = sample.getValue("rejectedSplit").jsonObject
        val graph = AppGraph(sources)
        val events = graph.fixedEventUseCases
        val workspace = graph.workspaceUseCases!!.create(WorkspaceKind.COURSE, series.text("title"))
        val start = eventTime(series.text("first"))
        val duration = series.text("durationMinutes").toLong() * 60_000L
        val draft = FixedEventDraft(
            workspace.name, start, start + duration, workspaceId = workspace.id,
            repeatWeekdays = series.getValue("repeatWeekdays").jsonArray.map { it.jsonPrimitive.int }.toSet(),
            repeatUntil = series.text("repeatUntil"), reminderOffsetMinutes = series.text("reminderOffsetMinutes").toInt(),
        )
        val id = (events.create(draft, zone = zone) as FixedEventSaveResult.Saved).event.id
        fun target(row: JsonObject) = FixedEventTarget.Occurrence(id, row.text("originalDate"))
        fun change(row: JsonObject): FixedEventDraft {
            val time = eventTime(row.text("start"))
            return draft.copy(startsAt = time, endsAt = time + duration,
                reminderOffsetMinutes = row.text("reminderOffsetMinutes").toInt())
        }
        val clock = EventTestClock(start - 3_600_000)
        val reminders = FixedEventReminders(events, clock)
        reminders.poll()
        val moved = (events.update(target(move), change(move), zone = zone) as FixedEventSaveResult.Saved).event
        assertTrue(events.delete(target(cancel), zone = zone))
        val before = sources.fixedEvents.listOverridesIncludingDeleted()
        val revision = events.revision.value
        val failed = runCatching {
            events.update(target(split), change(split), EditScope.THIS_AND_FUTURE, zone = zone)
        }.exceptionOrNull()
        assertTrue(failed is IllegalArgumentException && failed.message.orEmpty().contains("仅本次"))
        assertEquals(revision, events.revision.value)
        assertEquals(before, sources.fixedEvents.listOverridesIncludingDeleted())
        assertEquals(workspace.id, before.single { it.isCancelled }.workspaceId)
        assertNull(events.getDetail(target(cancel), zone))
        assertEquals(moved.startsAt, events.getDetail(target(move), zone)!!.occurrenceStart)
        val filter = CalendarWorkspaceFilter.Workspace(workspace.id)
        for (mode in CalendarViewMode.entries) {
            val snapshot = events.queryCalendar(CalendarQuery(mode, "2027-01-12", filter), zone = zone)
            assertEquals(moved.startsAt, snapshot.blocks.single().startsAt)
            assertEquals("$id@2027-01-11", snapshot.blocks.single().key)
        }
        val window = WorkspaceDeadlineWindow("2027-01-11", eventTime("2027-01-11T00:00"),
            "2027-01-18", eventTime("2027-01-18T00:00"))
        val overview = graph.workspaceOverview!!(workspace.id, sources.actorId, window)
        assertEquals(moved.startsAt, overview.fixedEvents.single().startsAt)
        assertEquals("$id@2027-01-11", overview.recurringOccurrences.single().key)

        val expected = sample.getValue("expected").jsonArray.map { row ->
            row.jsonArray.map { it.jsonPrimitive.content }
        }.associateBy { eventTime(it[2]) }
        val suppressed = listOf("2027-01-11T08:45", "2027-01-13T08:45").map(::eventTime)
        for (due in (expected.keys + suppressed).sorted()) {
            clock.time = due - 1
            reminders.poll()
            assertNull(reminders.current)
            clock.time = due
            reminders.poll()
            val row = expected[due]
            if (row == null) {
                assertNull(reminders.current)
                continue
            }
            val item = requireNotNull(reminders.current)
            assertEquals(row[0], item.originalDate)
            assertEquals(eventTime(row[1]), item.startsAt)
            events.refresh()
            reminders.poll()
            assertEquals(item, reminders.current)
            reminders.dismiss(item)
            repeat(2) { reminders.poll() }
            assertNull(reminders.current)
        }
    }

    @Test
    fun movedOvernightClassRetainsEndDateAndNotifiesOnceAtMidnightBoundary() = inRoom { sources ->
        val events = AppGraph(sources).fixedEventUseCases
        val start = eventTime("2027-03-01T00:30")
        val draft = FixedEventDraft("示例课程", start, start + 3_600_000, reminderOffsetMinutes = 15,
            repeatWeekdays = setOf(1), repeatUntil = "2027-03-29")
        val id = (events.create(draft, zone = zone) as FixedEventSaveResult.Saved).event.id
        val target = FixedEventTarget.Occurrence(id, "2027-03-08")
        val late = eventTime("2027-03-09T23:30")
        val end = eventTime("2027-03-10T01:00")
        val move = FixedEventDraft("示例改期", late, end, reminderOffsetMinutes = 0)
        assertTrue(events.update(target, move, zone = zone) is FixedEventSaveResult.Saved)
        val form = requireNotNull(events.getDetail(target, zone)).initialDraft.recordTimeInput()
        assertEquals(late to end, form.parse())
        val clock = EventTestClock(late - 1)
        val reminders = FixedEventReminders(events, clock)
        assertEquals(1L, reminders.poll())
        clock.time = late
        reminders.poll()
        assertEquals("2027-03-08", reminders.current?.originalDate)
        reminders.dismiss(requireNotNull(reminders.current))
        clock.time = eventTime("2027-03-10T00:00")
        reminders.poll()
        assertNull(reminders.current)
    }

    @Test
    fun standaloneRescheduleDisableAndRestartDoNotReplayOldReminders() = inRoom { sources ->
        val events = AppGraph(sources).fixedEventUseCases
        val start = eventTime("2027-01-01T08:00")
        val draft = FixedEventDraft("例会", start, start + 3_600_000L, reminderOffsetMinutes = 15)
        val saved = (events.create(draft, zone = zone) as FixedEventSaveResult.Saved).event
        val target = FixedEventTarget.SingleOrSeries(saved.id)
        val clock = EventTestClock(start - 900_001)
        val scheduler = FixedEventReminders(events, clock)
        assertEquals(1L, scheduler.poll())
        events.update(target, draft.copy(reminderOffsetMinutes = null), zone = zone)
        clock.time++
        scheduler.poll()
        assertNull(scheduler.current)
        events.update(target, draft.copy(reminderOffsetMinutes = 0), zone = zone)
        clock.time = start
        scheduler.poll()
        assertEquals(saved.id, scheduler.current?.eventId)
        clock.time++
        val restarted = FixedEventReminders(events, clock)
        restarted.poll()
        assertNull(restarted.current)
        val moved = draft.copy(startsAt = start + 7_200_000, endsAt = start + 10_800_000)
        events.update(target, moved, zone = zone)
        scheduler.poll()
        assertNull(scheduler.current)
        clock.time = moved.startsAt - 900_000
        scheduler.poll()
        assertEquals(moved.startsAt, scheduler.current?.startsAt)
        events.delete(target, zone = zone)
        scheduler.poll()
        assertNull(scheduler.current)
    }

    @Test
    fun sevenDayBoundaryAndSimultaneousAlertsAreIndependent() = inRoom { sources ->
        val events = AppGraph(sources).fixedEventUseCases
        val now = eventTime("2027-01-04T00:00")
        val start = now + 7 * 86_400_000L
        val far = FixedEventDraft("下周答辩", start, start + 60_000L, reminderOffsetMinutes = 10080)
        assertTrue(runCatching { events.create(far.copy(reminderOffsetMinutes = 10081), zone = zone) }
            .exceptionOrNull() is IllegalArgumentException)
        events.create(far, zone = zone)
        events.create(FixedEventDraft("到点", now, now + 60_000, reminderOffsetMinutes = 0), zone = zone)
        val clock = EventTestClock(now)
        val scheduler = FixedEventReminders(events, clock)
        scheduler.poll()
        assertEquals("到点", scheduler.current?.title)
        scheduler.dismiss(requireNotNull(scheduler.current))
        assertEquals("下周答辩", scheduler.current?.title)
        scheduler.dismiss(requireNotNull(scheduler.current))
        clock.time--
        scheduler.poll()
        clock.time++
        scheduler.poll()
        assertNull(scheduler.current)
    }
}
