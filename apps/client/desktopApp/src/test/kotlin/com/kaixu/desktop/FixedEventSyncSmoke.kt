package com.kaixu.desktop

import com.kaixu.app.di.AppGraph
import com.kaixu.core.platform.LocalZone
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.entity.SyncScopeStateEntity
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.desktop.presentation.viewmodel.scheduling.FixedEventReminders
import com.kaixu.desktop.sync.DesktopApi
import com.kaixu.desktop.sync.DesktopSession
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.usecase.scheduling.FixedEventSaveResult
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineWindow
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*

/** verifyFixedEventSync 只连接临时回环服务。两套设备、会话和 Room 目录，不打印任何账号或令牌。 */
fun main(args: Array<String>) = runBlocking {
    val url = "http://127.0.0.1:${args.single().toInt()}/api/v1"
    fun id() = UUID.randomUUID().toString()
    val email = "weekly-${id()}@example.test"
    val password = "Aa9!" + id()
    val device = id()
    val api = DesktopApi(url) { device }
    val registered = api.send("/auth/register", buildJsonObject {
        put("deviceId", device)
        put("email", email)
        put("password", password)
        put("displayName", "课程测试")
    })
    val first = DesktopSession(api, registered)
    val peer = id()
    val second = DesktopApi(url) { peer }.login(email, password)
    check(first.account == second.account)
    val root = Files.createTempDirectory("kaixu-event-smoke").toFile()
    val context = SpaceContext.account(first.account, 1)
    val primary = root.resolve("a/kaixu.db")
    val secondary = root.resolve("b/kaixu.db")
    var a = LocalDataSources(openDesktopDatabase(primary), context)
    val dbB = openDesktopDatabase(secondary)
    val b = LocalDataSources(dbB, context)
    val zone = LocalZone.of("Asia/Shanghai")
    suspend fun sync(local: LocalDataSources, session: DesktopSession) {
        val result = local.sync!!.synchronize(session, limit = 1)
        check(result == SyncResult.COMPLETE) { "Sync failed: $result" }
    }
    fun draft(title: String, at: String, space: String?, minutes: Int? = 15): FixedEventDraft {
        val start = eventTime(at)
        return FixedEventDraft(title, start, start + 3_600_000L, workspaceId = space, reminderOffsetMinutes = minutes)
    }
    suspend fun AppGraph.add(draft: FixedEventDraft) =
        (fixedEventUseCases.create(draft, zone = zone) as FixedEventSaveResult.Saved).event

    try {
        val initial = AppGraph(a)
        val course = initial.workspaceUseCases!!.create(WorkspaceKind.COURSE, "示例课程")
        val notes = FixedEventNotes("本机地点", listOf(FixedEventNotes.Step("step", "准备")))
        val one = initial.add(draft("独立", "2027-01-05T11:00", null).copy(localNotes = notes))
        val meeting = initial.add(draft("课程会议", "2027-01-05T13:00", course.id))
        val weekly = draft("每周课程", "2027-01-04T09:00", course.id)
            .copy(repeatWeekdays = setOf(1, 3), repeatUntil = "2027-01-20")
        val series = initial.add(weekly)
        val personal = initial.add(weekly.copy(title = "独立系列", workspaceId = null,
            startsAt = weekly.startsAt + 10_800_000L, endsAt = weekly.endsAt + 10_800_000L))
        val moved = FixedEventTarget.Occurrence(series.id, "2027-01-11")
        val cancelled = FixedEventTarget.Occurrence(series.id, "2027-01-13")
        val events = initial.fixedEventUseCases
        check(events.update(moved, draft("调课", "2027-01-12T14:30", course.id, 10), zone = zone)
            is FixedEventSaveResult.Saved)
        check(events.delete(cancelled, zone = zone))
        a.close()
        a = LocalDataSources(openDesktopDatabase(primary), context)
        sync(a, first)

        val versions = first.scopes(emptyList()).getValue("scopes").jsonArray.associate {
            it.jsonObject.getValue("scopeKey").jsonPrimitive.content to it.jsonObject.getValue("revision").jsonPrimitive.content
        }
        val rev = versions.getValue("me")
        val legacy = api.send("/sync/pull?scopeKey=me&revision=$rev&limit=100",
            bearer = registered.getValue("accessToken").jsonPrimitive.content)
        val oldIds = legacy.getValue("items").jsonArray.map { it.jsonObject.getValue("record").jsonObject["id"] }
        check(JsonPrimitive(one.id) in oldIds && JsonPrimitive(personal.id) !in oldIds)
        // 模拟旧读取器已保存同一 revision。新版首次同步仍应完整拉取。
        dbB.syncDao().advance(SyncScopeStateEntity("me", rev))
        sync(b, second)
        val left = AppGraph(a)
        val right = AppGraph(b)
        val ae = left.fixedEventUseCases
        val be = right.fixedEventUseCases
        check(be.findById(one.id)?.localNotes == FixedEventNotes())
        check(ae.findById(one.id)?.localNotes == notes)
        ae.setStepDone(requireNotNull(ae.findById(one.id)), "2027-01-05", "step", true)
        check(be.findById(personal.id)?.repeatWeekdays == setOf(1, 3))
        check(be.findById(one.id)?.reminderOffsetMinutes == 15 && be.findById(meeting.id)?.workspaceId == course.id)
        println("PASS offline reopen, legacy projection, same-revision upgrade, two directories and page size 1")

        fun target(row: FixedEvent) = FixedEventTarget.SingleOrSeries(row.id)
        check(be.update(target(one), draft("改独立", "2027-01-05T10:00", null, null), zone = zone)
            is FixedEventSaveResult.Saved)
        check(be.update(target(meeting), draft("改会议", "2027-01-05T16:00", course.id, 0), zone = zone)
            is FixedEventSaveResult.Saved)
        sync(b, second)
        sync(a, first)
        check(ae.findById(one.id)!!.let { it.title == "改独立" && it.reminderOffsetMinutes == null })
        check(ae.findById(one.id)!!.localNotes.steps.single().completedOn == setOf(""))
        check(be.findById(one.id)?.localNotes == FixedEventNotes())
        check(ae.findById(meeting.id)!!.let { it.startsAt == eventTime("2027-01-05T16:00") && it.reminderOffsetMinutes == 0 })
        check(ae.delete(target(one), zone = zone) && ae.delete(target(meeting), zone = zone))
        sync(a, first)
        sync(b, second)
        check(be.findById(one.id) == null && be.findById(meeting.id) == null)
        println("PASS bidirectional standalone and workspace CRUD, explicit null and zero reminders")

        val rejected = runCatching {
            ae.update(FixedEventTarget.Occurrence(series.id, "2027-01-06"),
                draft("后续", "2027-01-06T10:00", course.id), EditScope.THIS_AND_FUTURE, zone = zone)
        }.exceptionOrNull()
        check(rejected is IllegalArgumentException && rejected.message.orEmpty().contains("仅本次"))
        sync(a, first)
        repeat(2) { sync(b, second) }
        val filter = CalendarWorkspaceFilter.Workspace(course.id)
        for (graph in listOf(left, right)) {
            val use = graph.fixedEventUseCases
            for (mode in CalendarViewMode.entries) {
                val view = use.queryCalendar(CalendarQuery(mode, "2027-01-12", filter), zone = zone)
                val block = view.blocks.single()
                check(block.key == "${series.id}@2027-01-11" && block.startsAt == eventTime("2027-01-12T14:30"))
            }
            check(use.getDetail(moved, zone)?.initialDraft?.reminderOffsetMinutes == 10)
            check(use.getDetail(cancelled, zone) == null)
            val overview = graph.workspaceOverview!!(course.id, first.account,
                WorkspaceDeadlineWindow("2027-01-11", eventTime("2027-01-11T00:00"),
                    "2027-01-18", eventTime("2027-01-18T00:00")))
            check(overview.fixedEvents.single().startsAt == eventTime("2027-01-12T14:30"))
        }
        println("PASS move, cancellation, blocked future edit, refresh, day/week, filtered overview and detail")

        val clock = EventTestClock(eventTime("2027-01-11T08:44"))
        val reminders = FixedEventReminders(be, clock)
        for (time in listOf("2027-01-11T08:45", "2027-01-12T14:20", "2027-01-13T08:45")) {
            clock.time = eventTime(time)
            reminders.poll()
            val notice = reminders.current
            if (time.endsWith("14:20")) {
                check(notice?.originalDate == "2027-01-11")
                reminders.dismiss(requireNotNull(notice))
            }
            reminders.poll()
            check(reminders.current == null)
        }
        val next = (ae.update(FixedEventTarget.Occurrence(series.id, "2027-01-18"),
            draft("后续", "2027-01-18T10:00", course.id, 5), EditScope.THIS_AND_FUTURE, zone = zone)
            as FixedEventSaveResult.Saved).event
        sync(a, first)
        sync(b, second)
        check(be.findById(series.id)?.repeatUntil == "2027-01-17" && be.findById(next.id)?.reminderOffsetMinutes == 5)
        check(be.getDetail(cancelled, zone) == null)
        clock.time = eventTime("2027-01-18T09:55")
        reminders.poll()
        check(reminders.current?.seriesId == next.id)
        println("PASS controlled old/new reminder times, deduplication and atomic split beyond earlier exceptions")

        // A 未刷新时提交“本次及以后”，B 的单次取消已先抵达服务器。
        val race = FixedEventTarget.Occurrence(personal.id, "2027-01-18")
        val invalid = (ae.update(race, draft("离线后续", "2027-01-18T15:00", null),
            EditScope.THIS_AND_FUTURE, zone = zone) as FixedEventSaveResult.Saved).event
        check(be.delete(race, zone = zone))
        sync(b, second)
        check(a.sync!!.synchronize(first, 1) == SyncResult.EVENT_CONFLICT)
        sync(a, first)
        for (use in listOf(ae, be)) {
            check(use.getDetail(race, zone) == null)
            check(use.findById(invalid.id) == null && use.findById(personal.id)?.repeatUntil == "2027-01-20")
        }
        println("PASS stale split rejected by server, speculative series removed, peer cancellation retained")
    } finally {
        a.close()
        b.close()
        root.deleteRecursively()
        first.logout()
        second.logout()
    }
}
