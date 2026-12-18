package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.TaskEntity
import com.kaixu.data.mapper.toDomain
import com.kaixu.domain.model.workspaces.*
import kotlinx.serialization.json.*

@ConsistentCopyVisibility
data class Comparison internal constructor(
    val type: String, val id: String, val localText: String, val serverText: String,
    val version: Long?, val canRetry: Boolean,
    internal val operation: String, internal val revision: Long,
)

private fun TaskEntity.summary() = listOfNotNull(
    if (deletedAt != null) "请求删除" else null, title, description, status.name, priority.name,
    "估时 " + (estimatedMinutes?.let { "$it 分钟" } ?: "未设置"),
    "截止 " + (deadlineAt?.let(::timestamp) ?: deadlineDate ?: "无"),
    assigneeUserId?.let { "负责人 $it" }, blockedNote,
).joinToString(" · ")

private fun com.kaixu.data.datasource.local.entity.FixedEventEntity.summary() = listOfNotNull(
    if (deletedAt != null) "请求删除" else null, title, description,
    timestamp(startsAt) + " – " + timestamp(endsAt), repeatWeekdays, repeatUntil,
    reminderOffsetMinutes?.let { "提前 $it 分钟" },
).joinToString(" · ")

internal class Reviews(private val local: LocalDataSources, private val db: KaiXuDatabase) {
    private val queue = db.syncDao()

    suspend fun list(): List<Comparison> = buildList {
        for (op in queue.outstanding()) {
            if (op.status !in terminalErrors) continue
            val data = op.serverPayloadJson?.let { Json.parseToJsonElement(it).jsonObject } ?: continue
            val id = op.entityId
            if (op.scopeKey != "me" && local.workspaces.findWorkspaceById(op.scopeKey.removePrefix("workspace:")) == null) continue
            when (op.entityType) {
                "TASK" -> {
                    val row = queue.task(id) ?: continue
                    val server = if ("id" in data) data.taskProjection(local.actorId) else null
                    if (server == null && "missing" !in data) continue
                    add(Comparison("TASK", id, row.summary(), server?.summary() ?: "服务器已无此任务",
                        server?.serverVersion, server != null && op.operationType != "TASK_CREATE", op.operationId, row.localRevision))
                }
                "FIXED_EVENT" -> {
                    val row = queue.event(id) ?: continue
                    val server = if ("id" in data) data.eventProjection(local.actorId, op.scopeKey).row else null
                    if (server == null && "missing" !in data) continue
                    add(Comparison("FIXED_EVENT", id, row.summary(), server?.summary() ?: "服务器已无此事件",
                        server?.serverVersion, server != null && op.operationType != "FIXED_EVENT_CREATE",
                        op.operationId, row.localRevision))
                }
                "WORKSPACE" -> {
                    val row = local.workspaces.findWorkspaceById(id) ?: continue
                    val server = op.serverRecord() ?: continue
                    add(Comparison("WORKSPACE", id, listOfNotNull(row.name, row.description, row.status.name, row.linkedCourseId).joinToString(" · "),
                        listOfNotNull(server.name, server.description, server.status.name, server.linkedCourseId).joinToString(" · "),
                        server.serverVersion, op.operationType == "WORKSPACE_UPDATE" && row.issue?.canCorrect == true,
                        op.operationId, row.localRevision))
                }
            }
        }
    }

    suspend fun resolve(review: Comparison, retry: Boolean) {
        require(review in list() && (!retry || review.canRetry)) { "版本已变化，请重新比较。" }
        val id = review.id
        val op = requireNotNull(queue.operation(review.operation))
        val chain = queue.outstanding().filter { it.entityType == review.type && it.entityId == id }
        check(chain.none { it.status == "UNKNOWN" })
        if (review.type == "WORKSPACE" && retry) {
            val row = requireNotNull(local.workspaces.findWorkspaceById(id))
            val action = chain.mapNotNull {
                Json.parseToJsonElement(it.payloadJson).jsonObject["courseRelation"]?.jsonObject?.string("action")
            }.lastOrNull { it != "KEEP" } ?: "KEEP"
            check(local.workspaces.editWorkspace(row, row.name, row.description, RelationAction.valueOf(action),
                row.linkedCourseId, correct = true))
            return
        }
        chain.forEach { queue.update(it.copy(status = "SUPERSEDED")) }
        when (review.type) {
            "FIXED_EVENT" -> {
                val draft = requireNotNull(queue.event(id))
                if (review.version == null) queue.removeEvent(id)
                else {
                    val server = Json.parseToJsonElement(requireNotNull(op.serverPayloadJson)).jsonObject
                        .eventProjection(local.actorId, op.scopeKey).row
                    queue.merge(server.copy(localRevision = draft.localRevision + 1))
                    if (retry) {
                        if (draft.deletedAt != null) check(local.fixedEvents.deleteEventById(id))
                        else check(local.fixedEvents.updateEvent(draft.toDomain()))
                    }
                }
            }
            "WORKSPACE" -> queue.merge(requireNotNull(op.serverRecord()).copy(localRevision = review.revision + 1))
            "TASK" -> {
                val draft = requireNotNull(queue.task(id))
                if (review.version == null) {
                    if (draft.deletedAt == null) db.taskDao().deleteById(id)
                    queue.removeTask(id)
                } else {
                    val server = Json.parseToJsonElement(requireNotNull(op.serverPayloadJson)).jsonObject.taskProjection(local.actorId)
                    queue.merge(server.copy(localRevision = draft.localRevision + 1, createdBy = draft.createdBy,
                        sourceExcerpt = draft.sourceExcerpt, sourceUrl = draft.sourceUrl))
                    if (retry) {
                        if (draft.deletedAt != null) check(local.tasks.deleteTaskById(id))
                        else check(local.tasks.updateTask(draft.toDomain()))
                    }
                }
            }
        }
        val next = queue.outstanding().lastOrNull { it.entityType == review.type && it.entityId == id }
        queue.replaceDependencies(chain.associate { it.operationId to next?.operationId }.toMutableMap())
    }
}
