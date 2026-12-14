package com.kaixu.desktop

import com.kaixu.app.di.AppGraph
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.sync.SyncRemote
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.desktop.sync.DesktopApi
import com.kaixu.desktop.sync.DesktopSession
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.workspaces.CourseRelationState
import com.kaixu.domain.model.workspaces.RelationAction
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import kotlinx.serialization.json.*

/** 仅供 verifyWorkspaceSync 回环验证。协作操作在线执行，不进 outbox。 */
internal suspend fun verifyCollaboration(port: Int, root: File) {
    val base = "http://127.0.0.1:$port/api/v1"
    val api = DesktopApi(base) { UUID.randomUUID().toString() }
    val client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
    suspend fun signup(name: String) = api.send("/auth/register", buildJsonObject {
        put("email", UUID.randomUUID().toString() + "@example.test")
        put("password", UUID.randomUUID().toString())
        put("displayName", name)
        put("deviceId", UUID.randomUUID().toString())
    })
    val first = signup("协作甲")
    val second = signup("协作乙")
    val owner = DesktopSession(api, first)
    val member = DesktopSession(api, second)

    fun call(auth: JsonObject, path: String, body: JsonObject? = null, method: String = "POST",
             expected: Int = 200): JsonObject {
        val builder = HttpRequest.newBuilder(URI(base + path)).timeout(Duration.ofSeconds(15))
            .header("Authorization", "Bearer " + auth.getValue("accessToken").jsonPrimitive.content)
            .header("Idempotency-Key", UUID.randomUUID().toString())
        if (body != null) builder.header("Content-Type", "application/json")
        val request = builder.method(method, body?.let { HttpRequest.BodyPublishers.ofString(it.toString()) }
            ?: HttpRequest.BodyPublishers.noBody()).build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString(Charsets.UTF_8))
        check(response.statusCode() == expected) { "UC14 HTTP " + response.statusCode() }
        return if (expected == 204) buildJsonObject {} else Json.parseToJsonElement(response.body()).jsonObject
    }

    val a = LocalDataSources(openDesktopDatabase(root.resolve("owner.db")), SpaceContext.account(owner.account, 1))
    val memberFile = root.resolve("member.db")
    var db = openDesktopDatabase(memberFile)
    var b = LocalDataSources(db, SpaceContext.account(member.account, 2))
    try {
        val graph = AppGraph(a)
        val workspaces = checkNotNull(graph.workspaceUseCases)
        val course = workspaces.create(WorkspaceKind.COURSE, "仅甲的课程")
        val project = workspaces.create(WorkspaceKind.PROJECT, "共享项目", "公开说明", course.id)
        val task = graph.taskUseCases.create(Task(title = "项目任务", workspaceId = project.id))
        check(a.sync!!.synchronize(owner, 1) == SyncResult.COMPLETE)
        val own = b.workspaces.createWorkspace(WorkspaceKind.PROJECT, "共享项目")
        check(b.sync!!.synchronize(member) == SyncResult.COMPLETE)
        val p = "/workspaces/" + project.id
        val scope = "workspace:" + project.id
        suspend fun revision() = owner.scopes(listOf(scope)).getValue("scopes").jsonArray
            .single { it.jsonObject["scopeKey"] == JsonPrimitive(scope) }.jsonObject.getValue("revision")
        val before = revision()
        val catalog = owner.workspace(project.id)
        val tasks = api.send("/tasks?workspaceId=" + project.id, bearer = first.getValue("accessToken").jsonPrimitive.content)
        check(tasks.getValue("items").jsonArray.single().jsonObject["id"] == JsonPrimitive(task.id))
        check(tasks["nextCursor"] == JsonNull && before == revision())
        call(first, p + ":confirm-sharing", buildJsonObject {
            put("baseVersion", catalog.getValue("version"))
            put("revision", before)
        })
        fun join(): String {
            val invitation = call(first, p + "/invitations", buildJsonObject {}, expected = 201)
            val joined = call(second, "/invitations:accept", buildJsonObject {
                put("token", invitation.getValue("token"))
            })
            check(joined.getValue("courseRelation").jsonObject.keys == setOf("state", "label"))
            val members = call(second, p + "/members", method = "GET").getValue("items").jsonArray
            return members.single { it.jsonObject["userId"] == JsonPrimitive(member.account) }
                .jsonObject.getValue("membershipId").jsonPrimitive.content
        }
        val oldId = join()
        check(b.sync!!.synchronize(member, 1) == SyncResult.COMPLETE)
        val row = checkNotNull(b.workspaces.findWorkspaceById(project.id))
        check(row.courseRelationState == CourseRelationState.PRIVATE && row.linkedCourseId == null)
        check(b.workspaces.findWorkspaceById(course.id) == null && b.tasks.listTasks().single().id == task.id)
        check(b.workspaces.listWorkspaces().count { it.name == project.name } == 2)
        val forbidden = call(second, p, buildJsonObject {
            put("baseVersion", 2)
            putJsonObject("courseRelation") { put("action", "CLEAR") }
        }, "PATCH", 403)
        check(forbidden["code"] == JsonPrimitive("FORBIDDEN") && "scopeKey" !in forbidden)
        check(b.workspaces.editWorkspace(row, row.name, "乙的说明", RelationAction.KEEP, null))
        check(b.sync!!.synchronize(member, 1) == SyncResult.COMPLETE)
        check(a.sync!!.synchronize(owner, 1) == SyncResult.COMPLETE)
        val saved = checkNotNull(a.workspaces.findWorkspaceById(project.id))
        check(saved.description == "乙的说明" && saved.linkedCourseId == course.id && saved.serverVersion == 3L)
        println("PASS shared membership, same name with two owners, PRIVATE, forbidden CLEAR, KEEP and owner projection")

        check(b.workspaces.updateWorkspace(project.id, "未上传修改", null, null))
        val offline = db.syncDao().outstanding().single().operationId
        b.close()
        call(first, p + "/members/" + member.account + "?membershipId=" + oldId, method = "DELETE", expected = 204)
        db = openDesktopDatabase(memberFile)
        b = LocalDataSources(db, SpaceContext.account(member.account, 3))
        check(db.syncDao().operation(offline) != null)
        val noUpload = object : SyncRemote by member {
            override suspend fun push(operations: List<JsonObject>): JsonObject = error("unexpected push")
        }
        check(b.sync!!.synchronize(noUpload, 1) == SyncResult.REVOKED)
        check(b.workspaces.findWorkspaceById(project.id) == null && b.tasks.listTasks().isEmpty())
        check(db.syncDao().operation(offline) == null && db.syncDao().states().none { it.scopeKey == scope })
        check(b.workspaces.findWorkspaceById(own.id) != null)
        val newId = join()
        check(oldId != newId && b.sync!!.synchronize(member, 1) == SyncResult.COMPLETE)
        val fresh = checkNotNull(b.workspaces.findWorkspaceById(project.id))
        check(fresh.name == project.name && fresh.description == "乙的说明" && fresh.linkedCourseId == null)
        call(second, p + ":leave?membershipId=" + newId, expected = 204)
        check(b.sync!!.synchronize(noUpload, 1) == SyncResult.REVOKED)
        check(b.workspaces.findWorkspaceById(project.id) == null && b.workspaces.findWorkspaceById(own.id) != null)
        println("PASS offline restart, no upload after revocation, Room task/outbox purge, new membership and leave")
    } finally {
        a.close()
        b.close()
        owner.logout()
        member.logout()
    }
}
