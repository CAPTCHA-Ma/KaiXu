package com.kaixu.desktop

import com.kaixu.app.di.AppGraph
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.sync.*
import com.kaixu.desktop.sync.DesktopApi
import com.kaixu.desktop.sync.DesktopSession
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.model.workspaces.WorkspaceKind.*
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*

/** 只由 verifyWorkspaceSync 显式执行。临时本地库及随机账号，不输出邮箱、ID、口令和响应体。 */
fun main(args: Array<String>) = runBlocking {
    val port = args.single().toInt().also { require(it in 1..65535) }
    val device = UUID.randomUUID().toString()
    val api = DesktopApi("http://127.0.0.1:$port/api/v1") { device }
    val root = Files.createTempDirectory("kaixu-live").toFile()
    val email = "test-${UUID.randomUUID()}@example.test"
    val password = UUID.randomUUID().toString()
    val registration = DesktopSession(api, api.send("/auth/register", buildJsonObject {
        put("email", email)
        put("password", password)
        put("displayName", "合成测试")
        put("deviceId", device)
    }))
    registration.logout()
    val session = api.login(email, password)
    check(session.account == registration.account)
    session.refresh()
    check(session.verify() == session.account)
    println("PASS login, refresh and me")
    fun open(name: String, generation: Long) = LocalDataSources(
        openDesktopDatabase(root.resolve(name)), SpaceContext.account(session.account, generation))
    var local = open("primary.db", 1)
    val peer = open("peer.db", 2)
    try {
        val graph = AppGraph(local)
        val workspaces = checkNotNull(graph.workspaceUseCases)
        val course = workspaces.create(COURSE, "离线课程")
        val project = workspaces.create(PROJECT, "离线项目", "说明", course.id)
        val task = graph.taskUseCases.create(Task(title = "任务", workspaceId = project.id))
        val drop = object : SyncRemote by session {
            override suspend fun push(operations: List<JsonObject>): JsonObject {
                val results = session.push(operations).getValue("results").jsonArray
                check(results.size == 3 && results.all { it.jsonObject["status"] == JsonPrimitive("APPLIED") })
                check(session.push(operations).getValue("results") == results)
                throw IOException()
            }
        }
        check(local.sync!!.synchronize(drop) == SyncResult.UNAVAILABLE)
        local.close()
        local = open("primary.db", 3)
        val reopened = checkNotNull(AppGraph(local).workspaceUseCases)
        reopened.edit(project, "重开修改", null)
        check(local.sync!!.synchronize(session, 1) == SyncResult.COMPLETE)
        check(local.workspaces.findWorkspaceById(project.id)?.serverVersion == 2L)
        check(peer.sync!!.synchronize(session, 1) == SyncResult.COMPLETE)
        check(peer.tasks.listTasks().single().id == task.id)
        check(peer.workspaces.findWorkspaceById(project.id)?.linkedCourseId == course.id)
        check(peer.workspaces.findWorkspaceById(project.id)?.description == null)
        println("PASS dependent batch, replay, lost response, reopen, receipts, update and paginated replica")
        val stranger = DesktopSession(api, api.send("/auth/register", buildJsonObject {
            put("email", "second-" + UUID.randomUUID() + "@example.test")
            put("password", UUID.randomUUID().toString())
            put("displayName", "第二账号")
            put("deviceId", UUID.randomUUID().toString())
        }))
        try {
            check(local.sync!!.synchronize(stranger) == SyncResult.NEED_LOGIN)
            for (id in listOf(project.id, course.id)) {
                val error = runCatching { stranger.workspace(id) }.exceptionOrNull()
                check(error is SyncProblem && error.status == 404 && error.code == "NOT_FOUND")
            }
            check(local.workspaces.findWorkspaceById(project.id) != null)
            println("PASS other account refused and private records retained")
        } finally {
            stranger.logout()
        }
        check(peer.workspaces.updateWorkspace(project.id, "远端修改", null, course.id))
        check(peer.sync!!.synchronize(session) == SyncResult.COMPLETE)
        check(local.workspaces.updateWorkspace(project.id, "本地修改", null, course.id))
        check(local.sync!!.synchronize(session) == SyncResult.REVIEW)
        val conflict = requireNotNull(local.workspaces.findWorkspaceById(project.id))
        check(conflict.syncState == SyncState.CONFLICT && conflict.name == "本地修改")
        check(conflict.issue?.version == 3L && conflict.issue?.serverName == "远端修改")
        check(local.workspaces.editWorkspace(conflict, "合并结果", null,
            com.kaixu.domain.model.workspaces.RelationAction.CLEAR, null, correct = true))
        check(local.sync!!.synchronize(session) == SyncResult.COMPLETE)
        reopened.archive(project.id)
        reopened.restore(project.id)
        check(local.sync!!.synchronize(session) == SyncResult.COMPLETE)
        check(peer.sync!!.synchronize(session) == SyncResult.COMPLETE)
        val restored = requireNotNull(peer.workspaces.findWorkspaceById(project.id))
        check(restored.name == "合并结果" && restored.serverVersion == 6L && restored.linkedCourseId == null)
        println("PASS conflict, explicit correction, CLEAR, archive and restore")
        session.logout()
        check(local.sync!!.synchronize(session) == SyncResult.NEED_LOGIN)
        check(local.workspaces.findWorkspaceById(project.id) != null)
        println("PASS logout, expired session and local retention")
        verifyCollaboration(port, root)
    } finally {
        peer.close()
        local.close()
        root.deleteRecursively()
    }
}
