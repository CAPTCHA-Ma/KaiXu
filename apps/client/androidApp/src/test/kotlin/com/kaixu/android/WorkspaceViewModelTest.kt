@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.kaixu.android

import com.kaixu.android.data.OnlineSession
import com.kaixu.android.data.SignIn
import com.kaixu.android.presentation.viewmodel.Content
import com.kaixu.android.presentation.viewmodel.WorkspaceViewModel
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.data.datasource.remote.*
import com.kaixu.domain.model.workspaces.CourseRelationState
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

class WorkspaceViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val a = "11000000-0000-4000-8000-000000000001"
    private val b = "11000000-0000-4000-8000-000000000002"
    private val project = "11000000-0000-4000-8000-000000000003"
    private val course = "11000000-0000-4000-8000-000000000004"
    private val task = "11000000-0000-4000-8000-000000000005"
    private val detail = "/workspaces/$project"
    private val tasks = "/tasks?workspaceId=$project"
    private val confirmed = responses("confirmed-read")
    private val access = responses("access-change")
    private val empty = access.last()
    private val calls = mutableListOf<String>()
    private var serve: suspend (String) -> JsonObject = { path ->
        when (path) {
            detail -> confirmed[1]
            tasks -> confirmed[5]
            "/tasks/$task" -> confirmed[6]
            else -> confirmed.first()
        }
    }
    private val model = WorkspaceViewModel(SignIn { email, _, generation ->
        val context = SpaceContext.account(email, generation)
        OnlineSession(context, 60_000, WorkspaceReads(context) {
            calls.add(it)
            serve(it)
        })
    }, { dispatcher.scheduler.currentTime })
    private val state get() = model.state.value
    private val directory get() = assertIs<Content.Directory>(state.content).page
    private val details get() = assertIs<Content.Details>(state.content)

    private fun responses(file: String): List<JsonObject> {
        val raw = File("../../../contracts/examples/stage-b/$file.json").readText()
        return Json.parseToJsonElement(raw).jsonObject.getValue("exchanges").jsonArray
            .map { it.jsonObject }.filter { it["actor"]?.jsonPrimitive?.content?.endsWith("-android") == true }
            .mapNotNull { it["response"]?.jsonObject?.get("json")?.jsonObject }
    }

    @BeforeTest fun start() {
        Dispatchers.setMain(dispatcher)
        model.availability(true)
        model.login(b, "")
    }

    @AfterTest fun stop() {
        model.signOut()
        Dispatchers.resetMain()
    }

    @Test fun confirmedOnlyThenOfflineAndReauthenticationReadSameId() {
        assertEquals(2L, directory.items.single().space.serverVersion)
        model.openWorkspace(project)
        assertEquals("已确认原稿", details.workspace.space.description)
        model.openTask(task)
        val record = assertIs<Content.Task>(state.content).task
        assertEquals("2026-12-15", record.deadlineDate)
        assertNull(record.deadlineAt)
        assertEquals(listOf("/workspaces", detail, tasks, detail, "/tasks/$task"), calls)
        model.availability(false)
        model.refresh()
        assertEquals(Content.Offline, state.content)
        assertEquals(5, calls.size)
        serve = { throw SyncProblem(401, "UNAUTHENTICATED") }
        model.availability(true)
        assertIs<Content.Login>(state.content)
        assertFalse(state.signedIn)
        serve = { when (it) {
            detail -> confirmed[4]
            tasks -> confirmed[5]
            else -> confirmed[3]
        } }
        model.login(b, "")
        assertEquals(project, directory.items.single().space.id)
        model.openWorkspace(project)
        assertEquals(3L, details.workspace.space.serverVersion)
        assertEquals("已确认修订稿", details.workspace.space.description)
    }

    @Test fun sameVersionProjectionReplacesCourseAndItsBackStack() {
        var parent = access[0]
        val linked = JsonObject(confirmed[1] + mapOf("kind" to JsonPrimitive("COURSE"),
            "id" to JsonPrimitive(course), "ownerUserId" to JsonPrimitive(b), "visibility" to JsonPrimitive("PERSONAL")))
        serve = { when (it) {
            detail -> parent
            "/workspaces/$course" -> linked
            "/workspaces" -> confirmed.first()
            else -> empty
        } }
        model.openWorkspace(project)
        val before = details.workspace
        assertEquals("样例课程", before.courseName)
        model.openCourse()
        assertEquals(course, details.workspace.space.id)
        parent = access[1]
        model.refresh()
        val after = details.workspace
        assertEquals(project, after.space.id)
        assertEquals(before.space.updatedAt, after.space.updatedAt)
        assertEquals(before.space.serverVersion, after.space.serverVersion)
        assertEquals(CourseRelationState.PRIVATE, after.space.courseRelationState)
        assertNull(after.courseName)
        assertNull(after.space.linkedCourseId)
        val count = calls.size
        model.openCourse()
        assertEquals(count, calls.size)
        model.back()
        assertIs<Content.Directory>(state.content)
        assertFalse(state.nested)
    }

    @Test fun ordinary404DropsPageAndPathPreservesFilterAndOtherAuthorizedScope() {
        val filter = DirectoryFilter(WorkspaceKind.PROJECT, query = "期末 & +")
        val first = "/workspaces?kind=PROJECT&q=%E6%9C%9F%E6%9C%AB+%26+%2B"
        val next = first + "&cursor=%2B%2F%3D%26%25+%E4%B8%AD"
        val page = JsonObject(access[2] + ("nextCursor" to JsonPrimitive("+/=&% 中")))
        val other = JsonObject(confirmed[1] + ("id" to JsonPrimitive(course)))
        var denied = false
        serve = { when (it) {
            first -> if (denied) JsonObject(empty + ("items" to JsonArray(listOf(other)))) else page
            next, detail -> throw SyncProblem(404, "NOT_FOUND")
            "/workspaces/$course" -> other
            else -> empty
        } }
        model.search("未提交的输入")
        model.applyFilter(filter)
        model.next()
        assertEquals(listOf(first, next, first), calls.takeLast(3))
        denied = true
        model.openWorkspace(project)
        assertEquals(listOf(detail, first), calls.takeLast(2))
        assertFalse(state.nested)
        assertNull(directory.next)
        assertEquals("未提交的输入", state.search)
        assertEquals(filter, state.filter)
        model.openWorkspace(course)
        assertEquals(course, details.workspace.space.id)
        model.signOut()
        model.login(a, "")
        assertEquals("", state.search)
        assertEquals(DirectoryFilter(), state.filter)
        model.signOut()
        model.login(b, "")
        assertEquals("未提交的输入", state.search)
    }

    @Test fun taskPageAndTaskDetailDenialDiscardWorkspaceAndOldCursor() {
        for (status in listOf(403, 404)) {
            serve = { when (it) {
                "/workspaces" -> confirmed[0]
                detail -> confirmed[1]
                tasks -> JsonObject(confirmed[5] + ("nextCursor" to JsonPrimitive("a+/=")))
                else -> throw SyncProblem(status, "NOT_FOUND")
            } }
            model.openWorkspace(project)
            model.next()
            assertEquals(listOf(detail, "$tasks&cursor=a%2B%2F%3D", "/workspaces"), calls.takeLast(3))
            assertFalse(state.nested)
            model.openWorkspace(project)
            model.openTask(task)
            assertEquals(listOf("/tasks/$task", "/workspaces"), calls.takeLast(2))
            assertFalse(state.nested)
        }
    }

    @Test fun pollingKeepsVisiblePageOnTransientFailureAndStillHonorsDenial() {
        val before = state.content
        assertIs<Content.Directory>(before)
        for (error in listOf(SocketTimeoutException(), SyncProblem(503, null))) {
            serve = { throw error }
            model.poll()
            assertSame(before, state.content)
        }
        serve = { empty }
        model.poll()
        assertTrue(directory.items.isEmpty())
        serve = { throw SyncProblem(403, null) }
        model.poll()
        assertEquals(Content.Failed, state.content)
    }

    @Test fun failureIsNotEmptyAndCanRetry() {
        for (error in listOf(SocketTimeoutException(), ConnectException(), SyncProblem(503, null),
            SyncProblem(500, null), SyncProblem(404, null))) {
            serve = { throw error }
            model.refresh()
            assertEquals(Content.Failed, state.content)
            serve = { empty }
            model.refresh()
            assertTrue(directory.items.isEmpty())
            assertNull(directory.next)
        }
    }

    @Test fun cancellationAndLateResultAfterRefreshReconnectAndAccountSwitch() {
        var cancelled = false
        serve = { try { awaitCancellation() } finally { cancelled = true } }
        model.refresh()
        assertEquals(Content.Loading, state.content)
        model.availability(false)
        assertTrue(cancelled)
        val pending = mutableListOf<Continuation<JsonObject>>()
        serve = { suspendCoroutine { pending.add(it) } }
        model.availability(true)
        model.refresh()
        model.availability(false)
        model.availability(true)
        model.signOut()
        serve = { empty }
        model.login(a, "")
        assertEquals(3, pending.size)
        pending.forEach { it.resume(confirmed[0]) }
        assertTrue(directory.items.isEmpty())
        dispatcher.scheduler.advanceTimeBy(60_001)
        assertIs<Content.Login>(state.content)
    }

    @Test fun lateCourseReadCannotRestoreOldLink() {
        lateinit var pending: Continuation<JsonObject>
        serve = { when (it) {
            detail -> access[0]
            "/workspaces/$course" -> suspendCoroutine { pending = it }
            else -> empty
        } }
        model.openWorkspace(project)
        model.openCourse()
        assertEquals(Content.Loading, state.content)
        serve = { if (it == detail) access[1] else empty }
        model.refresh()
        pending.resume(JsonObject(confirmed[1] + mapOf("id" to JsonPrimitive(course),
            "ownerUserId" to JsonPrimitive(b), "kind" to JsonPrimitive("COURSE"),
            "visibility" to JsonPrimitive("PERSONAL"))))
        assertNull(details.workspace.courseName)
        assertEquals(CourseRelationState.PRIVATE, details.workspace.space.courseRelationState)
    }

    @Test fun lateLoginAndLatePageAfter404CannotReplaceTheNewDirectory() {
        lateinit var first: Continuation<OnlineSession>
        val vm = WorkspaceViewModel(SignIn { email, _, generation ->
            val context = SpaceContext.account(email, generation)
            if (email == a) suspendCoroutine { first = it }
            else OnlineSession(context, 60_000, WorkspaceReads(context) { empty })
        }, { 0L })
        vm.availability(true)
        vm.login(a, "")
        vm.availability(false)
        vm.availability(true)
        vm.login(b, "")
        first.resume(OnlineSession(SpaceContext.account(a, 1), 60_000,
            WorkspaceReads(SpaceContext.account(a, 1)) { confirmed.first() }))
        assertTrue(assertIs<Content.Directory>(vm.state.value.content).page.items.isEmpty())
        vm.signOut()

        lateinit var page: Continuation<JsonObject>
        serve = { if (it.contains("cursor=")) suspendCoroutine { page = it } else access[2] }
        model.refresh()
        model.next()
        model.refresh()
        serve = { if (it == detail) throw SyncProblem(404, "NOT_FOUND") else empty }
        model.openWorkspace(project)
        page.resume(confirmed.first())
        assertTrue(directory.items.isEmpty())
        assertNull(directory.next)
    }

    @Test fun onlyRequestedScopeAndFrozenFieldsAndOffsetTime() {
        val precise = JsonObject(confirmed[6] + mapOf("deadlineDate" to JsonNull,
            "deadlineAt" to JsonPrimitive("2026-12-15T15:31:28+08:00"),
            "estimatedMinutes" to JsonPrimitive(42), "blockedNote" to JsonPrimitive("private-data")))
        serve = { when (it) {
            detail -> confirmed[1]
            tasks -> confirmed[5]
            else -> precise
        } }
        model.openWorkspace(project)
        model.openTask(task)
        val result = assertIs<Content.Task>(state.content).task
        assertNull(result.deadlineDate)
        assertEquals("2026-12-15T15:31:28+08:00", result.deadlineAt.toString())
        assertFalse(state.toString().contains("private-data"))
        serve = { if (it == detail) confirmed[1] else JsonObject(precise + ("workspaceId" to JsonPrimitive(course))) }
        model.refresh()
        assertEquals(Content.Failed, state.content)
        serve = { if (it == detail) confirmed[1] else JsonObject(precise + ("id" to JsonPrimitive(course))) }
        model.refresh()
        assertEquals(Content.Failed, state.content)
    }

    @Test fun archivesExplicitOnlyAndForeignPersonalRecordsRejected() {
        val archived = JsonObject(confirmed[1] + mapOf("status" to JsonPrimitive("ARCHIVED"),
            "archivedAt" to JsonPrimitive("2026-12-13T09:00:00+08:00")))
        serve = { JsonObject(empty + ("items" to JsonArray(listOf(archived)))) }
        model.applyFilter(DirectoryFilter(archived = true))
        assertEquals("/workspaces?status=ARCHIVED", calls.last())
        assertEquals(project, directory.items.single().space.id)
        model.applyFilter(DirectoryFilter())
        assertEquals(Content.Failed, state.content)
        val foreign = JsonObject(confirmed[1] + ("visibility" to JsonPrimitive("PERSONAL")))
        serve = { JsonObject(empty + ("items" to JsonArray(listOf(foreign)))) }
        model.refresh()
        assertEquals(Content.Failed, state.content)
    }
}
