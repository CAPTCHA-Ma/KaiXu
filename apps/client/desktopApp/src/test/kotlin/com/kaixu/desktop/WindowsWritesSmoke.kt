package com.kaixu.desktop

import com.kaixu.app.di.AppGraph
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.desktop.app.saveCandidateLocation
import com.kaixu.desktop.sync.DesktopApi
import com.kaixu.desktop.sync.DesktopSession
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionNotes
import com.kaixu.domain.model.tasks.TaskStep
import com.kaixu.domain.model.scheduling.WorkSessionDraft
import com.kaixu.domain.model.scheduling.WorkSessionSaveResult
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.FutureSessionPolicy
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceDetails
import com.kaixu.domain.model.workspaces.ProjectPhase
import com.kaixu.desktop.presentation.ui.workspaces.CourseTimetableCsv
import com.kaixu.desktop.presentation.ui.workspaces.importCourses
import com.kaixu.desktop.presentation.ui.workspaces.reviewCourses
import com.kaixu.domain.repository.SessionField
import com.kaixu.domain.usecase.scheduling.TimeWindow
import com.kaixu.domain.usecase.scheduling.WeeklyRoutine
import com.kaixu.domain.usecase.scheduling.WeekRules
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*

/** Two devices on one account and a separate project member. No credentials or user data in logs. */
fun main(args: Array<String>) = runBlocking {
    fun id() = UUID.randomUUID().toString()
    val url = "http://127.0.0.1:${args.single().toInt()}/api/v1"
    val device = id()
    val api = DesktopApi(url) { device }
    val email = "sync-${id()}@example.test"
    val password = "Ab9!" + id()
    val first = DesktopSession(api, api.send("/auth/register", buildJsonObject {
        put("deviceId", device)
        put("email", email)
        put("password", password)
        put("displayName", "Windows test")
    }))
    val secondDevice = id()
    val second = DesktopApi(url) { secondDevice }.login(email, password)
    val root = Files.createTempDirectory("windows-writes").toFile()
    fun open(name: String) = LocalDataSources(openDesktopDatabase(root.resolve(name)),
        SpaceContext.account(first.account, 1))
    var a = open("primary.db")
    val b = open("peer.db")
    try {
        val graph = AppGraph(a)
        val course = graph.workspaceUseCases!!.create(WorkspaceKind.COURSE, "Systems",
            details = WorkspaceDetails(code = "CS01", teacher = "Lin", credits = "3.5"))
        val space = graph.workspaceUseCases!!.create(WorkspaceKind.PROJECT, "Project", courseId = course.id,
            details = WorkspaceDetails(phase = ProjectPhase.REVIEW, start = "2026-09-01"))
        val rows = CourseTimetableCsv.parse("""
            recordId,courseName,title,startsAt,endsAt,courseCode,term
            one,Systems,Model,2026-09-01T08:00:00+08:00,2026-09-01T09:00:00+08:00,CS01,
            two,Design,Sketch,2026-09-01T10:00:00+08:00,2026-09-01T11:00:00+08:00,,Fall
            three,Design,Sketch,2026-09-01T10:00:00+08:00,2026-09-01T11:00:00+08:00,,Fall
            four,Design,Lab,2027-03-01T10:00:00+08:00,2027-03-01T11:00:00+08:00,,Spring
            five,Design,Optional,2027-03-08T10:00:00+08:00,2027-03-08T11:00:00+08:00,,Spring
        """.trimIndent())
        val clash = rows.first().draft
        a.fixedEvents.createEvent(FixedEvent(id(), "Existing", clash.startsAt, clash.endsAt, workspaceId = course.id))
        val plan = a.reviewCourses(rows)
        val groups = plan.group(rows)
        val preview = plan.check(groups, emptySet())
        check(preview.first().clash != null && preview[2].blocked == "重复")
        check(runCatching { a.importCourses(plan, groups, emptySet(), false) }.exceptionOrNull() is IllegalArgumentException)
        check(plan == a.reviewCourses(rows))
        val importedCourses = a.importCourses(plan, groups, setOf("five"), true)
        check(importedCourses.size == 3 && importedCourses.first().id == course.id)
        val targets = importedCourses.associate { it.details.term to it.id }
        val personal = a.tasks.createTask("Private")
        val task = graph.taskUseCases.create(Task(title = "Original", workspaceId = space.id, estimatedMinutes = 30))
        val start = 1_900_000_000_000L
        val event = a.fixedEvents.createEvent(FixedEvent(id(), "Event", start, start + 600000, workspaceId = space.id))
        val (slot, extra, concurrent) = a.workSessions.createWorkSessions(listOf(
            WorkSession(id(), task.id, start + 3600000, start + 5400000, first.account, isLocked = true),
            WorkSession(id(), task.id, start + 7200000, start + 9000000, first.account),
            WorkSession(id(), task.id, start + 9600000, start + 9900000, first.account),
        ))
        val resource = a.resources.createResource(space.id, "Text", null, ResourceKind.TEXT, textContent = "Before")
        a.close()
        a = open("primary.db")
        sync(a, first)
        sync(b, second)
        val spaces = AppGraph(b).workspaceUseCases!!
        val replay = b.reviewCourses(rows)
        for (snapshot in listOf(a.reviewCourses(rows), replay)) {
            val mapped = snapshot.group(rows.reversed())
            check(mapped.size == 3 && mapped.all { it.target == targets.getValue(it.header.details.term) })
            val again = snapshot.check(mapped, emptySet())
            check(again.count { it.blocked == "重复" } == 4 && again.single { it.selected }.row.recordId == "five")
            check(snapshot.events.none { it.title == "Optional" })
            check(snapshot.events.single { it.title == "Sketch" }.workspaceId == targets["Fall"])
            check(snapshot.events.single { it.title == "Lab" }.workspaceId == targets["Spring"])
        }
        check(runCatching { b.importCourses(replay, replay.group(rows), setOf("five"), false) }
            .exceptionOrNull() is IllegalArgumentException)
        check(replay == b.reviewCourses(rows))
        println("PASS mixed timetable, conflict refusal, selection, offline reopen, two terms and duplicate replay")
        val received = spaces.directory().single { it.id == course.id }
        check(received.details == course.details)
        check(spaces.directory().single { it.id == space.id }.details == space.details)
        spaces.edit(received, received.name, null, details = received.details.copy(teacher = null, term = "Fall"))
        spaces.archive(course.id)
        spaces.restore(course.id)
        sync(b, second)
        sync(a, first)
        check(a.workspaces.findWorkspaceById(course.id)?.details == course.details.copy(teacher = null, term = "Fall"))
        check(a.workspaces.findWorkspaceById(space.id)?.linkedCourseId == course.id)
        verifyProfiles(a, b, first, second, course)
        val peer = AppGraph(b).taskUseCases
        val copy = requireNotNull(peer.findById(task.id))
        check(copy.estimatedMinutes == 30 && b.tasks.listTasks().size == 2)
        check(b.workSessions.findWorkSessionById(slot.id) == slot)
        val localNotes = WorkSessionNotes(steps = listOf(TaskStep("private", "本机步骤", true)))
        check(a.workSessions.updateWorkSession(slot.copy(localNotes = localNotes)))
        check(b.workSessions.updateWorkSession(extra.copy(status = WorkSessionStatus.COMPLETED)))
        prepareEventLocation(b, event.id)
        check(b.resources.findResourceById(resource.id)?.textContent == "Before")
        println("PASS offline reopen, paged task, event, private session and resource snapshots")

        check(peer.update(copy.copy(title = "Edited", deadlineDate = "2030-04-20")))
        check(b.fixedEvents.updateEvent(b.fixedEvents.findEventById(event.id)!!.copy(title = "Updated")))
        val adjusted = slot.copy(note = "Private note", isLocked = false, startsAt = slot.startsAt + 60000)
        check(b.workSessions.updateWorkSession(adjusted))
        peer.complete(task.id, nowMillis = start + 6000000, policy = FutureSessionPolicy.KEEP_FUTURE)
        val text = b.resources.findResourceById(resource.id)!!
        b.resources.updateResource(text.id, "Text", null, ResourceKind.TEXT, null, "After", text.localRevision)
        sync(b, second)
        sync(a, first)
        val saved = requireNotNull(a.tasks.findTaskById(task.id))
        check(saved.title == "Edited" && saved.status == TaskStatus.COMPLETED && saved.deadlineDate == "2030-04-20")
        verifyEventLocation(a, b, event.id)
        check(a.workSessions.findWorkSessionById(slot.id) == adjusted.copy(localNotes = localNotes))
        check(b.workSessions.findWorkSessionById(slot.id)?.localNotes == WorkSessionNotes())
        check(a.workSessions.findWorkSessionById(extra.id)?.status == WorkSessionStatus.COMPLETED)
        check(a.resources.findResourceById(text.id)?.textContent == "After")
        println("PASS peer edits, deadline, completion and private schedule")

        peer.reopen(task.id)
        b.resources.deleteResource(text.id, b.resources.findResourceById(text.id)!!.localRevision)
        check(peer.delete(personal.id))
        check(b.fixedEvents.deleteEventById(event.id))
        check(b.workSessions.updateWorkSession(adjusted.copy(status = WorkSessionStatus.CANCELLED)))
        sync(b, second)
        repeat(2) { sync(a, first) }
        check(a.tasks.listTasks().single().status == TaskStatus.TODO)
        check(a.resources.findResourceById(text.id) == null)
        check(a.fixedEvents.findEventById(event.id) == null)
        check(a.workSessions.findWorkSessionById(slot.id)?.status?.name == "CANCELLED")
        println("PASS reopen, delete, cancel and repeated sync")

        check(a.workSessions.deleteWorkSessionById(slot.id))
        check(a.workSessions.deleteWorkSessionById(extra.id))
        sync(a, first)
        repeat(2) { sync(b, second) }
        check(b.workSessions.listWorkSessionsByTask(task.id).single().id == concurrent.id)
        println("PASS cancellation and completion stay distinct, deletion propagates without resurrection")

        verifyCompletion(a, b, first, second)
        verifyMemberPlanning(a, first, root, args.single().toInt())
        verifyPersonalEstimate(a, b, first, second, task.id)
        verifySessionResolution(a, b, first, second)
        verifyWeeklyDraft(a, b, first, second)

        check(a.workSessions.updateWorkSession(concurrent.copy(note = "My draft")))
        check(b.workSessions.updateWorkSession(concurrent.copy(note = "Their edit")))
        val primary = AppGraph(a).taskUseCases
        check(primary.update(primary.findById(task.id)!!.copy(title = "Offline draft")))
        check(peer.update(peer.findById(task.id)!!.copy(title = "Concurrent edit")))
        sync(b, second)
        repeat(2) {
            check(a.sync!!.synchronize(first, 1) == SyncResult.REVIEW)
            check(primary.findById(task.id)?.title == "Offline draft")
            check(a.workSessions.findWorkSessionById(concurrent.id)?.note == "My draft")
        }
        sync(b, second)
        check(peer.findById(task.id)?.title == "Concurrent edit")
        check(b.workSessions.findWorkSessionById(concurrent.id)?.note == "Their edit")
        val sessionSync = requireNotNull(AppGraph(a).workSessionUseCases.sync)
        val conflict = sessionSync.observe(concurrent.id).first()
        val accepted = requireNotNull(conflict.remote)
        check(conflict.blocked && accepted.session.note == "Their edit")
        sessionSync.acceptServer(requireNotNull(a.workSessions.findWorkSessionById(concurrent.id)), accepted)
        check(a.workSessions.findWorkSessionById(concurrent.id) == accepted.session)
        check(!sessionSync.observe(concurrent.id).first().blocked)
        check(primary.findById(task.id)?.title == "Offline draft")
        println("PASS concurrent task and session edits preserve the local draft and the accepted server version")
    } finally {
        a.close()
        b.close()
        root.deleteRecursively()
        first.logout()
        second.logout()
    }
}

private suspend fun prepareEventLocation(local: LocalDataSources, id: String) {
    check(local.fixedEvents.findEventById(id)?.title == "Event")
    local.saveCandidateLocation(id, "博楼 B111")
}

private suspend fun verifyEventLocation(a: LocalDataSources, b: LocalDataSources, id: String) {
    val synced = requireNotNull(a.fixedEvents.findEventById(id))
    check(synced.title == "Updated" && synced.localNotes.location.isEmpty())
    check(b.fixedEvents.findEventById(id)?.localNotes?.location == "博楼 B111")
}

private suspend fun sync(local: LocalDataSources, remote: DesktopSession) {
    val result = local.sync!!.synchronize(remote, 1)
    check(result == SyncResult.COMPLETE) { "Sync result: $result" }
}

private suspend fun verifyCompletion(
    a: LocalDataSources, b: LocalDataSources, first: DesktopSession, second: DesktopSession,
) {
    val tasks = AppGraph(a).taskUseCases
    val task = tasks.create(Task(title = "Completion review"))
    val start = 1_900_100_000_000L
    val slot = WorkSession(UUID.randomUUID().toString(), task.id, start, start + 900_000, a.actorId)
    a.workSessions.createWorkSession(slot)
    sync(a, first)
    sync(b, second)
    val changed = slot.copy(isLocked = true, note = "Peer locked")
    check(b.workSessions.updateWorkSession(changed))
    sync(b, second)
    tasks.complete(task.id, start - 1, FutureSessionPolicy.CANCEL_FUTURE)
    check(a.sync!!.synchronize(first) == SyncResult.COMPLETION_CONFLICT)
    check(tasks.findById(task.id)?.status == TaskStatus.TODO)
    check(a.workSessions.findWorkSessionById(slot.id) == changed)
    val review = tasks.complete(task.id, start - 1) as
        com.kaixu.domain.model.tasks.CompleteTaskResult.NeedsFutureSessionDecision
    tasks.complete(task.id, start - 1, FutureSessionPolicy.CANCEL_FUTURE, review)
    sync(a, first)
    sync(b, second)
    check(b.tasks.findTaskById(task.id)?.status == TaskStatus.COMPLETED)
    check(b.workSessions.findWorkSessionById(slot.id)?.status == WorkSessionStatus.CANCELLED)
    tasks.reopen(task.id)
    sync(a, first)
    sync(b, second)
    check(b.tasks.findTaskById(task.id)?.status == TaskStatus.TODO)
    check(b.workSessions.findWorkSessionById(slot.id)?.status == WorkSessionStatus.CANCELLED)
    println("PASS stale completion refused, reviewed cancellation and reopen on two replicas")
}

private suspend fun verifyMemberPlanning(
    primary: LocalDataSources, account: DesktopSession, root: java.io.File, port: Int,
) {
    fun id() = UUID.randomUUID().toString()
    val start = 1_900_000_000_000L
    val owner = AppGraph(primary)
    val project = owner.workspaceUseCases!!.create(WorkspaceKind.PROJECT, "Research")
    val shared = owner.taskUseCases.create(Task(title = "Interview", workspaceId = project.id, estimatedMinutes = 90))
    val meeting = start + 86_400_000
    primary.fixedEvents.createEvent(FixedEvent(id(), "Meeting", meeting, meeting + 600_000, workspaceId = project.id))
    sync(primary, account)
    val member = testSession("Member", port)
    val joined = LocalDataSources(openDesktopDatabase(root.resolve("member.db")), SpaceContext.account(member.account, 1))
    try {
        share(account, member, primary.sync!!.resourceScopes.value.getValue(project.id))
        sync(primary, account)
        sync(joined, member)
        val memberGraph = AppGraph(joined)
        // 项目成员可编辑共享任务，以下仍须验证各自的估时和排期相互隔离。
        check(memberGraph.taskUseCases.getDetail(shared.id)!!.canEdit)
        val plans = memberGraph.workSessionUseCases
        plans.savePersonalEstimate(requireNotNull(memberGraph.taskUseCases.findById(shared.id)), 75)
        sync(joined, member)
        sync(primary, account)
        check(owner.taskUseCases.findById(shared.id)!!.personalEstimate.minutes == null)
        check(plans.suggestSlots(shared.id, start).durationMinutes == 75)
        val overlap = WorkSessionDraft(shared.id, meeting, meeting + 1_800_000)
        check(plans.create(listOf(overlap)) !is WorkSessionSaveResult.Saved)
        val draft = WorkSessionDraft(shared.id, meeting + 600_000, meeting + 2_400_000, note = "Member only")
        val mine = (plans.create(listOf(draft, WorkSessionDraft(shared.id, draft.endsAt,
            draft.endsAt + 1_800_000))) as WorkSessionSaveResult.Saved).sessions
        val theirs = (owner.workSessionUseCases.create(listOf(draft.copy(id = id(), note = "Owner only")))
            as WorkSessionSaveResult.Saved).session
        sync(joined, member)
        sync(primary, account)
        sync(joined, member)
        check(joined.workSessions.listWorkSessionsByTask(shared.id).toSet() == mine.toSet())
        check(primary.workSessions.listWorkSessionsByTask(shared.id) == listOf(theirs))
        check(primary.tasks.findTaskById(shared.id)?.estimatedMinutes == 90)
        plans.setLocked(mine.first(), true)
        sync(joined, member)
        owner.taskUseCases.complete(shared.id, nowMillis = start, policy = FutureSessionPolicy.KEEP_FUTURE)
        sync(primary, account)
        sync(joined, member)
        check(!plans.queryByTask(shared.id).canScheduleMore)
        check(plans.findById(mine.last().id) == mine.last())
        owner.taskUseCases.reopen(shared.id)
        sync(primary, account)
        sync(joined, member)
        check(plans.queryByTask(shared.id).canScheduleMore)
        check(plans.suggestSlots(shared.id, start).workload().remainingMinutes == 15)
        owner.taskUseCases.complete(shared.id, start, FutureSessionPolicy.CANCEL_FUTURE)
        sync(primary, account)
        sync(joined, member)
        check(primary.workSessions.findWorkSessionById(theirs.id)?.status == WorkSessionStatus.CANCELLED)
        check(joined.workSessions.findWorkSessionById(mine.first().id)?.isLocked == true)
        check(joined.workSessions.listWorkSessionsByTask(shared.id).all { it.status == WorkSessionStatus.PLANNED })
        owner.taskUseCases.reopen(shared.id)
        sync(primary, account)
        sync(joined, member)
        owner.workspaceUseCases!!.archive(project.id)
        sync(primary, account)
        sync(joined, member)
        check(!plans.queryByTask(shared.id).canScheduleMore)
        val last = mine.last()
        val moved = (plans.reschedule(last.id, last.startsAt + 600_000, last.endsAt + 600_000, last)
            as WorkSessionSaveResult.Saved).session
        sync(joined, member)
        owner.workspaceUseCases!!.restore(project.id)
        sync(primary, account)
        sync(joined, member)
        check(plans.findById(last.id) == moved)
        check(joined.workSessions.updateWorkSession(moved.copy(note = "Offline draft")))
        removeMember(account, member, project.id)
        check(joined.sync!!.synchronize(member, 1) == SyncResult.REVOKED)
        check(!plans.queryByTask(shared.id).canScheduleMore)
        check(plans.findById(mine.first().id)?.isLocked == true)
        val history = requireNotNull(plans.findById(mine.last().id))
        check(history.taskId == null && history.note == "Offline draft")
        check(plans.delete(history.id))
        sync(joined, member)
        check(plans.findById(history.id) == null)
        sync(primary, account)
        check(primary.workSessions.listWorkSessionsByTask(shared.id) == listOf(theirs.copy(status = WorkSessionStatus.CANCELLED)))
        println("PASS private member scheduling, shared conflict, owner isolation and detached offline history")
    } finally {
        joined.close()
        member.logout()
    }
}

private suspend fun verifyPersonalEstimate(
    a: LocalDataSources, b: LocalDataSources, first: DesktopSession, second: DesktopSession, id: String,
) {
    val left = AppGraph(a).workSessionUseCases
    val right = AppGraph(b).workSessionUseCases
    suspend fun read(local: LocalDataSources) = requireNotNull(local.tasks.findTaskById(id))
    left.savePersonalEstimate(read(a), 75)
    sync(a, first)
    sync(b, second)
    check(read(b).personalEstimate.minutes == 75)
    left.savePersonalEstimate(read(a), 30)
    right.savePersonalEstimate(read(b), 45)
    sync(b, second)
    check(a.sync!!.synchronize(first, 1) == SyncResult.REVIEW)
    val conflict = read(a)
    check(conflict.personalEstimate.minutes == 30 && conflict.personalEstimate.remoteMinutes == 45)
    left.savePersonalEstimate(conflict, null, acceptRemote = true)
    check(read(a).personalEstimate.minutes == 45)
    left.savePersonalEstimate(read(a), 0)
    sync(a, first)
    sync(b, second)
    check(read(b).personalEstimate.minutes == 0)
    right.savePersonalEstimate(read(b), null)
    sync(b, second)
    sync(a, first)
    check(read(a).personalEstimate.minutes == null)
    println("PASS private estimate conflict, explicit resolution, zero and automatic reset")
}

private suspend fun verifySessionResolution(
    a: LocalDataSources, b: LocalDataSources, first: DesktopSession, second: DesktopSession,
) {
    val graph = AppGraph(a)
    val task = graph.taskUseCases.create(Task(title = "Resolve two offline edits"))
    val start = 1_910_100_000_000L
    val slot = WorkSession(UUID.randomUUID().toString(), task.id, start, start + 900_000, a.actorId)
    a.workSessions.createWorkSession(slot)
    sync(a, first)
    sync(b, second)
    val draft = slot.copy(note = "Local note")
    val peer = slot.copy(startsAt = start + 3600000, endsAt = slot.endsAt + 3600000, isLocked = true)
    check(a.workSessions.updateWorkSession(draft))
    check(b.workSessions.updateWorkSession(peer))
    sync(b, second)
    check(a.sync!!.synchronize(first) == SyncResult.REVIEW)
    val sessions = requireNotNull(graph.workSessionUseCases.sync)
    val reviewed = requireNotNull(sessions.observe(slot.id).first().remote)
    check(reviewed.session == peer)
    val result = sessions.resolve(draft, reviewed, setOf(SessionField.NOTE))
    val expected = peer.copy(note = draft.note)
    check(result is WorkSessionSaveResult.Saved && result.session == expected)
    repeat(2) { sync(a, first); sync(b, second) }
    for (device in listOf(a, b)) check(device.workSessions.listWorkSessionsByTask(task.id) == listOf(expected))
    println("PASS private note merged onto peer time and lock without duplicate sessions")
}

private suspend fun verifyWeeklyDraft(
    a: LocalDataSources, b: LocalDataSources, first: DesktopSession, second: DesktopSession,
) {
    val graph = AppGraph(a)
    val ids = listOf("Research", "Prototype").mapTo(mutableSetOf()) {
        graph.taskUseCases.create(Task(title = it, estimatedMinutes = 45)).id
    }
    val zone = com.kaixu.desktop.presentation.ui.records.RecordZone
    val hours = WeeklyRoutine(List(7) { day ->
        if (day == 0) listOf(TimeWindow(540, 585), TimeWindow(840, 1020)) else emptyList()
    })
    a.saveWeeklyRoutine(hours)
    val initial = WeekRules("2032-09-06")
    val rules = initial.copy(availability = initial.dates.associateWith(hours::on))
    val now = zone.startOfDayMillis(rules.date)
    val weekly = graph.workSessionUseCases.weekly
    val plan = weekly.preview(ids, rules, now, zone)
    check(plan.proposed.size == 2 && a.workSessions.listWorkSessions().none { it.taskId in ids })
    val firstSlot = plan.proposed.first()
    weekly.apply(plan.change(firstSlot, firstSlot.copy(isLocked = true)), now)
    sync(a, first)
    sync(b, second)
    val peer = b.workSessions.listWorkSessions().filter { it.taskId in ids }
    check(peer.size == 2 && peer.count { it.isLocked } == 1)
    check(a.weeklyRoutine() == hours && b.weeklyRoutine() == null)
    check(peer.map { zone.localTimeOfDayMillis(it.startsAt) / 60000L }.sorted() == listOf(540L, 840L))
    val original = peer.single { !it.isLocked }
    val next = weekly.preview(ids, rules, now, zone)
    check(next.proposed.isEmpty())
    val shifted = original.copy(startsAt = original.startsAt + 3600000, endsAt = original.endsAt + 3600000)
    weekly.apply(next.change(original, shifted), now)
    sync(a, first)
    sync(b, second)
    check(b.workSessions.findWorkSessionById(original.id) == shifted)
    val reviewed = weekly.preview(ids, rules, now, zone)
    weekly.apply(reviewed.change(shifted, null), now)
    sync(a, first)
    sync(b, second)
    check(b.workSessions.listWorkSessions().filter { it.taskId in ids }.single() == peer.single { it.isLocked })
    println("PASS weekly split windows, local-only routine, locked session, movement and removal across two replicas")
}

private suspend fun verifyProfiles(
    a: LocalDataSources, b: LocalDataSources, first: DesktopSession, second: DesktopSession,
    course: com.kaixu.domain.model.workspaces.Workspace,
) {
    val spaces = AppGraph(b).workspaceUseCases!!
    suspend fun profile(local: LocalDataSources) = requireNotNull(local.workspaces.findWorkspaceById(course.id))
    val client = AppGraph(a).workspaceUseCases!!
    client.edit(profile(a), course.name, null, details = profile(a).details.copy(teacher = "Chen"))
    spaces.edit(profile(b), course.name, null, details = profile(b).details.copy(term = "Spring"))
    sync(b, second)
    check(a.sync!!.synchronize(first, 1) == SyncResult.REVIEW)
    val stale = profile(a)
    val suggested = requireNotNull(stale.issue?.profile)
    check(suggested.conflicts.isEmpty() && suggested.merged.term == "Spring" && suggested.merged.teacher == "Chen")
    client.edit(stale, course.name, null, correct = true, details = suggested.merged)
    sync(a, first)
    sync(b, second)
    check(profile(b).details == suggested.merged)
    client.edit(profile(a), course.name, null, details = profile(a).details.copy(teacher = null))
    spaces.edit(profile(b), course.name, null, details = profile(b).details.copy(teacher = "Wu"))
    sync(b, second)
    check(a.sync!!.synchronize(first, 1) == SyncResult.REVIEW)
    val disputed = profile(a)
    val clash = requireNotNull(disputed.issue?.profile)
    check(clash.conflicts.single().name == "TEACHER" && clash.remote.teacher == "Wu")
    check(profile(a) == disputed && profile(b).details.teacher == "Wu")
    check(runCatching { client.edit(disputed, course.name, null, correct = true) }.isFailure)
    spaces.edit(profile(b), course.name, null, details = profile(b).details.copy(teacher = "Wang"))
    sync(b, second)
    check(a.sync!!.synchronize(first, 1) == SyncResult.REVIEW)
    check(runCatching { client.edit(disputed, course.name, null, correct = true, details = clash.merged) }.isFailure)
    val updated = profile(a)
    check(updated.issue?.profile?.remote?.teacher == "Wang")
    client.edit(updated, course.name, null, correct = true, details = clash.merged.copy(teacher = null))
    sync(a, first)
    sync(b, second)
    check(profile(a).details == profile(b).details && profile(b).details.teacher == null)
    println("PASS course profile merge, explicit clear and conflict review")
}
