package com.kaixu.desktop

import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.TaskEntity
import com.kaixu.data.datasource.local.entity.WorkspaceEntity
import com.kaixu.data.datasource.local.sync.SyncRemote
import com.kaixu.domain.model.workspaces.CourseRelationState
import kotlinx.serialization.json.*
import org.junit.Assert.assertNull

internal suspend fun KaiXuDatabase.authorizeSharedProject(
    account: LocalDataSources,
    project: WorkspaceEntity,
    task: TaskEntity? = null,
) {
    syncDao().merge(project)
    assertNull(account.workspaces.findWorkspaceById(project.id))
    val scope = "workspace:" + project.id
    val remote = object : SyncRemote {
        override suspend fun verify() = account.actorId
        override suspend fun receipt(operationId: String): JsonObject = error("unexpected receipt")
        override suspend fun push(operations: List<JsonObject>): JsonObject = error("unexpected write")
        override suspend fun scopes(known: List<String>) = buildJsonObject {
            putJsonArray("scopes") { addJsonObject { put("scopeKey", scope); put("revision", "1") } }
            putJsonArray("revokedScopeKeys") {}
        }
        override suspend fun workspace(id: String) = buildJsonObject {
            put("id", id)
            put("ownerUserId", project.ownerUserId)
            put("name", project.name)
            put("version", project.serverVersion)
            put("visibility", "SHARED")
            put("kind", "PROJECT")
            put("status", "ACTIVE")
            put("description", JsonNull)
            put("archivedAt", JsonNull)
            put("createdAt", "2026-12-12T00:00:00Z")
            put("updatedAt", "2026-12-12T00:00:00Z")
            putJsonObject("courseRelation") {
                put("state", project.courseRelationState.name)
                if (project.courseRelationState == CourseRelationState.PRIVATE) put("label", "私人课程")
            }
            putJsonArray("allowedActions") { add("UPDATE"); add("CREATE_TASK") }
        }
        override suspend fun pull(key: String, revision: String, limit: Int, cursor: String?): JsonObject {
            val record = workspace(project.id)
            return buildJsonObject {
                put("scopeKey", key)
                put("revision", revision)
                put("nextCursor", JsonNull)
                put("complete", true)
                putJsonArray("items") {
                    addJsonObject { put("entityType", "WORKSPACE"); put("record", record) }
                    if (task != null) addJsonObject {
                        put("entityType", "TASK")
                        putJsonObject("record") {
                            put("id", task.id)
                            put("workspaceId", project.id)
                            put("title", task.title)
                            put("description", task.description)
                            put("version", task.serverVersion)
                            put("estimatedMinutes", task.estimatedMinutes)
                            put("status", "TODO")
                            put("priority", "MEDIUM")
                            put("deadlineDate", JsonNull)
                            put("deadlineAt", JsonNull)
                            put("createdAt", "2026-12-12T00:00:00Z")
                            put("updatedAt", "2026-12-12T00:00:00Z")
                        }
                    }
                }
            }
        }
    }
    requireNotNull(account.sync).refreshResources(remote)
}
