package com.kaixu.desktop

import com.kaixu.app.di.AppGraph
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.desktop.sync.DesktopApi
import com.kaixu.desktop.sync.DesktopSession
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*

/** Two independent databases and device sessions. No credentials or user data in logs. */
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
    suspend fun sync(local: LocalDataSources, remote: DesktopSession) {
        val result = local.sync!!.synchronize(remote, 1)
        check(result == SyncResult.COMPLETE) { "Sync result: $result" }
    }
    try {
        val graph = AppGraph(a)
        val space = graph.workspaceUseCases!!.create(WorkspaceKind.PROJECT, "Project")
        val personal = a.tasks.createTask("Private")
        val task = graph.taskUseCases.create(Task(title = "Original", workspaceId = space.id, estimatedMinutes = 30))
        val start = 1_900_000_000_000L
        val event = a.fixedEvents.createEvent(FixedEvent(id(), "Event", start, start + 600000, workspaceId = space.id))
        val slot = a.workSessions.createWorkSession(WorkSession(id(), task.id, start + 3600000, start + 5400000, first.account))
        val resource = a.resources.createResource(space.id, "Text", null, ResourceKind.TEXT, textContent = "Before")
        a.close()
        a = open("primary.db")
        sync(a, first)
        sync(b, second)
        val peer = AppGraph(b).taskUseCases
        val copy = requireNotNull(peer.findById(task.id))
        check(copy.estimatedMinutes == 30 && b.tasks.listTasks().size == 2)
        check(b.workSessions.findWorkSessionById(slot.id)?.taskId == task.id)
        check(b.fixedEvents.findEventById(event.id)?.title == "Event")
        check(b.resources.findResourceById(resource.id)?.textContent == "Before")
        println("PASS offline reopen, paged task, event, private session and resource snapshots")

        check(peer.update(copy.copy(title = "Edited", deadlineDate = "2030-04-20")))
        peer.complete(task.id, nowMillis = start + 6000000)
        check(b.fixedEvents.updateEvent(b.fixedEvents.findEventById(event.id)!!.copy(title = "Updated")))
        check(b.workSessions.updateWorkSession(b.workSessions.findWorkSessionById(slot.id)!!.copy(note = "Private note")))
        val text = b.resources.findResourceById(resource.id)!!
        b.resources.updateResource(text.id, "Text", null, ResourceKind.TEXT, null, "After", text.localRevision)
        sync(b, second)
        sync(a, first)
        val saved = requireNotNull(a.tasks.findTaskById(task.id))
        check(saved.title == "Edited" && saved.status == TaskStatus.COMPLETED && saved.deadlineDate == "2030-04-20")
        check(a.fixedEvents.findEventById(event.id)?.title == "Updated")
        check(a.workSessions.findWorkSessionById(slot.id)?.note == "Private note")
        check(a.resources.findResourceById(text.id)?.textContent == "After")
        println("PASS peer edits, deadline, completion and private schedule")

        peer.reopen(task.id)
        b.resources.deleteResource(text.id, b.resources.findResourceById(text.id)!!.localRevision)
        check(peer.delete(personal.id))
        check(b.fixedEvents.deleteEventById(event.id))
        check(b.workSessions.deleteWorkSessionById(slot.id))
        sync(b, second)
        repeat(2) { sync(a, first) }
        check(a.tasks.listTasks().single().status == TaskStatus.TODO)
        check(a.resources.findResourceById(text.id) == null)
        check(a.fixedEvents.findEventById(event.id) == null)
        check(a.workSessions.findWorkSessionById(slot.id)?.status?.name == "CANCELLED")
        println("PASS reopen, delete, cancel and repeated sync")

        val primary = AppGraph(a).taskUseCases
        check(primary.update(primary.findById(task.id)!!.copy(title = "Offline draft")))
        check(peer.update(peer.findById(task.id)!!.copy(title = "Concurrent edit")))
        sync(b, second)
        repeat(2) {
            check(a.sync!!.synchronize(first, 1) == SyncResult.REVIEW)
            check(primary.findById(task.id)?.title == "Offline draft")
        }
        sync(b, second)
        check(peer.findById(task.id)?.title == "Concurrent edit")
        println("PASS concurrent task edits preserve the local draft and the accepted server version")
    } finally {
        a.close()
        b.close()
        root.deleteRecursively()
        first.logout()
        second.logout()
    }
}
