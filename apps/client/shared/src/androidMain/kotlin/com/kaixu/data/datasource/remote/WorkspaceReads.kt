package com.kaixu.data.datasource.remote

import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.sync.*
import com.kaixu.data.datasource.local.toDomain
import com.kaixu.data.mapper.toDomain
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import java.net.URLEncoder
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

data class DirectoryFilter(
    val kind: WorkspaceKind? = null,
    val archived: Boolean = false,
    val query: String = "",
)

data class ReadPage<T>(val items: List<T>, val next: String?)
data class ReadWorkspace(val space: Workspace, val courseName: String?)

data class ReadTask(
    val id: String,
    val title: String,
    val description: String?,
    val status: TaskStatus,
    val priority: TaskPriority,
    val deadlineDate: String?,
    val deadlineAt: OffsetDateTime?,
    val version: Long,
    val stages: List<TaskStage> = emptyList(),
)

/** 单次认证的读取入口。复用冻结投影校验，不打开数据库，不保留响应原文。 */
class WorkspaceReads(context: SpaceContext, private val get: suspend (String) -> JsonObject) {
    private val account = requireNotNull(context.accountId)

    suspend fun directory(filter: DirectoryFilter, cursor: String?): ReadPage<ReadWorkspace> {
        val path = "/workspaces" + query(
            "kind" to filter.kind?.name,
            "status" to "ARCHIVED".takeIf { filter.archived },
            "q" to filter.query.takeIf { it.isNotBlank() },
            "cursor" to cursor,
        )
        return get(path).page(cursor) {
            val result = it.readWorkspace()
            require((result.space.status == WorkspaceStatus.ARCHIVED) == filter.archived)
            require(filter.kind == null || result.space.kind == filter.kind)
            result
        }
    }

    suspend fun workspace(id: String): ReadWorkspace =
        get("/workspaces/" + validId(id)).readWorkspace().also { require(it.space.id == id) }

    suspend fun tasks(workspaceId: String, cursor: String?): ReadPage<ReadTask> =
        get("/tasks" + query("workspaceId" to validId(workspaceId), "cursor" to cursor))
            .page(cursor) { it.readTask(workspaceId) }

    suspend fun task(workspaceId: String, id: String): ReadTask =
        get("/tasks/" + validId(id)).readTask(workspaceId).also { require(it.id == id) }

    private fun JsonObject.readWorkspace(): ReadWorkspace {
        val projection = workspaceProjection()
        val space = projection.row.toDomain().copy(allowedActions = projection.actions)
        require(space.ownerUserId == account ||
            space.kind == WorkspaceKind.PROJECT && space.visibility == "SHARED")
        val name = space.linkedCourseId?.let { getValue("courseRelation").jsonObject.string("name") }
        return ReadWorkspace(space, name)
    }

    private fun JsonObject.readTask(workspaceId: String): ReadTask {
        val row = taskProjection(account)
        require(row.workspaceId == workspaceId)
        val domain = row.toDomain()
        return ReadTask(
            id = row.id,
            title = row.title,
            description = row.description,
            status = row.status,
            priority = row.priority,
            deadlineDate = row.deadlineDate,
            deadlineAt = optional("deadlineAt")?.let(OffsetDateTime::parse),
            version = version("version"),
            stages = domain.stages,
        )
    }

    private fun <T> JsonObject.page(cursor: String?, read: (JsonObject) -> T): ReadPage<T> {
        val next = optional("nextCursor")
        require(next == null || next.isNotEmpty() && next != cursor)
        return ReadPage(array("items").map { read(it.jsonObject) }, next)
    }

    private fun validId(id: String) = UUID.fromString(id).toString().also { require(it == id) }

    private fun query(vararg pairs: Pair<String, String?>): String {
        val args = pairs.mapNotNull { (key, value) ->
            value?.let { key + "=" + URLEncoder.encode(it, "UTF-8") }
        }
        return if (args.isEmpty()) "" else args.joinToString("&", prefix = "?")
    }
}
