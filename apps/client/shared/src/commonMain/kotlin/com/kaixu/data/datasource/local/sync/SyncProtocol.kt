@file:OptIn(kotlin.time.ExperimentalTime::class, kotlin.uuid.ExperimentalUuidApi::class)

package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.local.entity.SyncOutboxEntity
import com.kaixu.data.datasource.local.entity.TaskEntity
import com.kaixu.data.datasource.local.entity.WorkspaceEntity
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.*
import kotlinx.serialization.json.*
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** 每个实例只服务一次已确认的登录。实现不得将认证头、响应正文或 URL 用作异常文本。 */
interface SyncRemote {
    suspend fun verify(): String
    suspend fun scopes(known: List<String>): JsonObject
    suspend fun receipt(operationId: String): JsonObject
    suspend fun push(operations: List<JsonObject>): JsonObject
    suspend fun pull(key: String, revision: String, limit: Int, cursor: String?): JsonObject
    suspend fun workspace(id: String): JsonObject
}

class SyncProblem(val status: Int, val code: String?, val scope: String? = null) : Exception()

internal fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.also { require(it.isString) }.content
internal fun JsonObject.optional(key: String) = if (getValue(key) == JsonNull) null else string(key)
internal fun JsonObject.uuid(key: String) = Uuid.parseHexDash(string(key)).toString()
internal fun JsonObject.array(key: String) = getValue(key).jsonArray
internal fun JsonObject.version(key: String): Long = getValue(key).jsonPrimitive.let {
    require(!it.isString && it.long in 1..9007199254740991L)
    it.long
}
internal fun String.validKey(): String = also {
    require(it == "me" || it == workspaceKey(Uuid.parseHexDash(it.removePrefix("workspace:")).toString()))
}

internal fun SyncOutboxEntity.envelope() = buildJsonObject {
    put("operationId", operationId)
    put("type", operationType)
    put("entityId", entityId)
    baseVersion?.let { put("baseVersion", it) }
    put("dependsOn", Json.parseToJsonElement(dependsOnJson))
    put("payload", Json.parseToJsonElement(payloadJson))
}

internal data class Projection(val row: WorkspaceEntity, val actions: Set<String>, val record: JsonObject)

internal fun JsonObject.workspaceProjection(): Projection {
    val relation = getValue("courseRelation").jsonObject
    val state = CourseRelationState.valueOf(relation.string("state"))
    val link = when (state) {
        CourseRelationState.PRIVATE -> {
            require(relation.keys == setOf("state", "label") && relation.string("label") == "私人课程")
            null
        }
        CourseRelationState.ACCESSIBLE -> {
            relation.string("name")
            WorkspaceStatus.valueOf(relation.string("status"))
            relation.uuid("courseId")
        }
        CourseRelationState.NONE -> null
    }
    val name = string("name")
    val pairs = (1 until name.length).count { name[it - 1].isHighSurrogate() && name[it].isLowSurrogate() }
    require(name.isNotBlank() && name.length - pairs <= 120)
    val row = WorkspaceEntity(
        id = uuid("id"), ownerUserId = uuid("ownerUserId"), kind = WorkspaceKind.valueOf(string("kind")),
        visibility = string("visibility").also { require(it in setOf("PERSONAL", "SHARED")) },
        name = name, description = optional("description"), linkedCourseId = link,
        status = WorkspaceStatus.valueOf(string("status")), courseRelationState = state,
        createdAt = Instant.parse(string("createdAt")).toEpochMilliseconds(),
        updatedAt = Instant.parse(string("updatedAt")).toEpochMilliseconds(),
        archivedAt = optional("archivedAt")?.let { Instant.parse(it).toEpochMilliseconds() },
        serverVersion = version("version"), syncState = SyncState.SYNCED,
    )
    require(row.kind == WorkspaceKind.PROJECT || state == CourseRelationState.NONE)
    require((row.archivedAt != null) == (row.status == WorkspaceStatus.ARCHIVED))
    return Projection(row, array("allowedActions").map { it.jsonPrimitive.content }.toSet(), this)
}

internal fun SyncOutboxEntity.serverRecord(): WorkspaceEntity? = serverPayloadJson?.let {
    val record = Json.parseToJsonElement(it).jsonObject
    if ("id" in record) record.workspaceProjection().row else null
}

internal fun JsonObject.taskProjection(account: String): TaskEntity {
    val status = TaskStatus.valueOf(string("status"))
    val updated = Instant.parse(string("updatedAt")).toEpochMilliseconds()
    return TaskEntity(
        id = uuid("id"), workspaceId = optional("workspaceId")?.let { uuid("workspaceId") },
        title = string("title"), description = optional("description"), status = status,
        // v0.1 不提供创建人或个人执行信息。共享任务不能冒充本人的私人任务。
        createdBy = if (optional("workspaceId") == null) account else "00000000-0000-0000-0000-000000000000",
        priority = when (val priority = string("priority")) {
            "MEDIUM" -> TaskPriority.NORMAL
            "LOW", "HIGH", "URGENT" -> TaskPriority.valueOf(priority)
            else -> error("未知优先级")
        },
        deadlineDate = optional("deadlineDate"),
        deadlineAt = optional("deadlineAt")?.let { Instant.parse(it).toEpochMilliseconds() },
        serverVersion = version("version"), syncState = SyncState.SYNCED,
        createdAt = Instant.parse(string("createdAt")).toEpochMilliseconds(), updatedAt = updated,
        completedAt = updated.takeIf { status == TaskStatus.COMPLETED },
    )
}

internal data class Snapshot(
    val key: String, val revision: String, val space: Projection?, val tasks: List<TaskEntity>,
    val events: List<EventProjection> = emptyList(),
)

internal suspend fun SyncRemote.snapshot(account: String, key: String, revision: String, limit: Int): Snapshot {
    val seen = mutableSetOf<String>()
    val tasks = mutableMapOf<String, TaskEntity>()
    val events = mutableMapOf<String, EventProjection>()
    var workspace: Projection? = null
    var cursor: String? = null
    do {
        val page = pull(key, revision, limit, cursor)
        require(page.string("scopeKey") == key && page.string("revision") == revision)
        val items = page.array("items")
        require(items.size <= limit)
        for (item in items) {
            val record = item.jsonObject.getValue("record").jsonObject
            when (item.jsonObject.string("entityType")) {
                "WORKSPACE" -> {
                    require(workspace == null && workspaceKey(record.uuid("id")) == key)
                    workspace = record.workspaceProjection()
                    require(workspace.row.ownerUserId == account ||
                        workspace.row.visibility == "SHARED" && workspace.row.kind == WorkspaceKind.PROJECT)
                }
                "TASK" -> {
                    val task = record.taskProjection(account)
                    require((task.workspaceId?.let(::workspaceKey) ?: "me") == key)
                    require(tasks.put(task.id, task) == null)
                }
                "FIXED_EVENT" -> {
                    val event = record.eventProjection(account, key)
                    require(events.put(event.row.id, event) == null)
                }
                else -> error("未知快照类型")
            }
        }
        cursor = page.optional("nextCursor")
        val complete = page.getValue("complete").jsonPrimitive
        require(!complete.isString && complete.boolean == (cursor == null))
        if (cursor != null) require(cursor.isNotEmpty() && seen.add(cursor))
    } while (cursor != null)
    require((key == "me") == (workspace == null))
    validateEventSeries(events)
    return Snapshot(key, revision, workspace, tasks.values.toList(), events.values.toList())
}
