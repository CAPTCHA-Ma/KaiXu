package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.local.dao.SyncDao
import com.kaixu.data.datasource.local.entity.*
import com.kaixu.data.mapper.decodeTaskStages
import com.kaixu.domain.model.workspaces.SyncState
import kotlinx.serialization.json.*

internal fun TaskEntity.baseline() = JsonObject(payload() + ("status" to JsonPrimitive(status.name)))
internal fun FixedEventEntity.singleEvent() = seriesId == null && repeatWeekdays == null && deletedAt == null

/** 成组比较互斥或必须一起变化的字段。返回需要从本机取值的字段，null 表示需要人工裁决。 */
internal fun localFields(
    base: JsonObject, draft: JsonObject, remote: JsonObject, vararg groups: Set<String>,
): Set<String>? {
    val local = mutableSetOf<String>()
    val keys = base.keys + draft.keys + remote.keys
    for (group in groups.toList() + (keys - groups.flatMap { it }.toSet()).map { setOf(it) }) {
        fun differs(a: JsonObject, b: JsonObject) = group.any { a[it] != b[it] }
        if (!differs(base, draft) || !differs(draft, remote)) continue
        if (differs(base, remote)) return null
        local += group
    }
    return local
}

internal fun mergeTask(base: JsonObject, draft: TaskEntity, server: TaskEntity): TaskEntity? {
    if (draft.deletedAt != null || draft.workspaceId != server.workspaceId) return null
    val fields = localFields(base, draft.baseline(), server.baseline(),
        setOf("deadlineDate", "deadlineAt"), setOf("status", "blockedNote")) ?: return null
    if (draft.status != server.status && "status" in fields && server.completedAt != null) return null
    return server.copy(
        createdBy = draft.createdBy, sourceExcerpt = draft.sourceExcerpt, sourceUrl = draft.sourceUrl,
        title = if ("title" in fields) draft.title else server.title,
        description = if ("description" in fields) draft.description else server.description,
        priority = if ("priority" in fields) draft.priority else server.priority,
        deadlineDate = if ("deadlineDate" in fields) draft.deadlineDate else server.deadlineDate,
        deadlineAt = if ("deadlineAt" in fields) draft.deadlineAt else server.deadlineAt,
        estimatedMinutes = if ("estimatedMinutes" in fields) draft.estimatedMinutes else server.estimatedMinutes,
        assigneeUserId = if ("assigneeUserId" in fields) draft.assigneeUserId else server.assigneeUserId,
        stagesJson = if ("stages" in fields) draft.stagesJson else server.stagesJson,
        blockedNote = if ("blockedNote" in fields) draft.blockedNote else server.blockedNote,
        status = if ("status" in fields) draft.status else server.status,
        localRevision = draft.localRevision + 1,
    )
}

internal fun mergeEvent(base: JsonObject, draft: FixedEventEntity, server: FixedEventEntity): FixedEventEntity? {
    if (!draft.singleEvent() || !server.singleEvent() || draft.workspaceId != server.workspaceId ||
        draft.createdBy != server.createdBy) return null
    val fields = localFields(base, draft.eventFields(), server.eventFields(), setOf("startsAt", "endsAt")) ?: return null
    return server.copy(
        title = if ("title" in fields) draft.title else server.title,
        description = if ("description" in fields) draft.description else server.description,
        startsAt = if ("startsAt" in fields) draft.startsAt else server.startsAt,
        endsAt = if ("endsAt" in fields) draft.endsAt else server.endsAt,
        reminderOffsetMinutes = if ("reminderOffsetMinutes" in fields) draft.reminderOffsetMinutes else server.reminderOffsetMinutes,
        localRevision = draft.localRevision + 1,
    )
}

/** 在完整快照的落库事务中替换已被拒绝的旧版本命令。保留原回执，重试必须使用新 ID。 */
internal suspend fun SyncDao.rebaseChanges(snapshot: Snapshot, operations: List<SyncOutboxEntity>): Boolean {
    var retry = false
    val candidates = operations.filter { it.status == "CONFLICT" &&
        it.lastErrorCode == "VERSION_CONFLICT" && it.operationType in setOf("TASK_UPDATE", "FIXED_EVENT_UPDATE") }
    for (op in candidates) {
        val base = op.basePayloadJson?.let { Json.parseToJsonElement(it).jsonObject } ?: continue
        val pending = outstanding()
        val chain = pending.filter { it.entityType == op.entityType && it.entityId == op.entityId }
        // merge 已补入服务器正文，按不变的操作 ID 识别同一条冲突记录。
        if (chain.firstOrNull()?.operationId != op.operationId || chain.drop(1).any {
                it.operationType != op.operationType || it.status !in setOf("SKIPPED", "PENDING", "RETRYABLE") ||
                    it.basePayloadJson == null
            }) continue
        val ids = chain.mapTo(mutableSetOf()) { it.operationId }
        val deps = chain.flatMap { it.dependencies }.distinct().filterNot { it in ids }
        if (pending.any { it.operationId in deps || it.dependencies.any(ids::contains) && it.operationId !in ids &&
                it.status !in setOf("SKIPPED", "PENDING", "RETRYABLE") }) continue
        val version: Long
        val revision: Long
        val baseline: JsonObject
        val patch: JsonObject
        if (op.entityType == "TASK") {
            val server = snapshot.tasks.find { it.id == op.entityId } ?: continue
            version = server.serverVersion ?: continue
            if (version <= (op.baseVersion ?: continue)) continue
            val row = mergeTask(base, task(op.entityId) ?: continue, server) ?: continue
            patch = row.payload(server)
            baseline = server.baseline()
            revision = row.localRevision
            merge(if (patch.isEmpty()) row else row.copy(syncState = SyncState.PENDING))
        } else {
            val server = snapshot.events.find { it.row.id == op.entityId && it.hasReminder }?.row ?: continue
            version = server.serverVersion ?: continue
            if (version <= (op.baseVersion ?: continue)) continue
            val row = mergeEvent(base, event(op.entityId) ?: continue, server) ?: continue
            baseline = server.eventFields()
            patch = if (row.eventFields() == baseline) buildJsonObject {} else JsonObject(
                row.eventFields() + mapOf("repeatWeekdays" to JsonNull, "repeatUntil" to JsonNull))
            revision = row.localRevision
            merge(if (patch.isEmpty()) row else row.copy(syncState = SyncState.PENDING))
        }
        chain.forEach { update(it.copy(status = "SUPERSEDED")) }
        val next = if (patch.isEmpty()) null else newLocalId()
        if (next != null) {
            enqueue(SyncOutboxEntity(next, op.scopeKey, op.entityType, op.entityId, op.operationType,
                version, revision, patch.toString(), JsonArray(deps.map(::JsonPrimitive)).toString(),
                basePayloadJson = baseline.toString()))
            retry = true
        }
        replaceDependencies(ids.associateWith { next }.toMutableMap())
    }
    return retry
}

/**
 * 共享项目或另一设备删除了任务的某些阶段后，清理待发送/因 stageIds 校验被拒的个人时段命令中的失效阶段 ID，
 * 以全新 operationId 重排队列，避免陷入死冲突。
 */
internal suspend fun SyncDao.rebaseInvalidSessionStageIds(): Boolean {
    var retry = false
    val pending = outstanding()
    val candidates = pending.filter {
        it.entityType == "WORK_SESSION" &&
            it.operationType in setOf("WORK_SESSION_CREATE", "WORK_SESSION_UPDATE") &&
            (it.status in setOf("PENDING", "SKIPPED", "RETRYABLE") ||
                (it.status == "REJECTED" && it.lastErrorCode == "VALIDATION_FAILED"))
    }
    for (op in candidates) {
        val current = operation(op.operationId) ?: continue
        if (current.status != op.status) continue
        val payload = Json.parseToJsonElement(current.payloadJson).jsonObject
        val rawStageIds = payload["stageIds"] as? JsonArray ?: continue
        val taskId = payload["taskId"]?.jsonPrimitive?.contentOrNull
            ?: session(current.entityId)?.taskId
            ?: continue
        val taskRow = task(taskId) ?: continue
        val validStageIds = decodeTaskStages(taskRow.stagesJson).mapTo(mutableSetOf()) { it.id }
        val originalIds = rawStageIds.mapNotNull { it.jsonPrimitive.contentOrNull }
        val cleanedIds = originalIds.filter { it in validStageIds }.distinct()
        if (cleanedIds == originalIds) continue

        val updatedPayload = buildJsonObject {
            payload.forEach { (key, value) ->
                if (key == "stageIds") {
                    if (current.operationType == "WORK_SESSION_UPDATE" || cleanedIds.isNotEmpty()) {
                        put("stageIds", JsonArray(cleanedIds.map(::JsonPrimitive)))
                    }
                } else {
                    put(key, value)
                }
            }
        }
        val nextId = newLocalId()
        update(current.copy(status = "SUPERSEDED"))
        enqueue(
            current.copy(
                operationId = nextId,
                status = "PENDING",
                attempts = 0,
                lastErrorCode = null,
                payloadJson = updatedPayload.toString(),
            ),
        )
        session(current.entityId)?.let { row ->
            if (row.syncState == SyncState.FAILED) merge(row.copy(syncState = SyncState.PENDING))
        }
        replaceDependencies(mutableMapOf(current.operationId to nextId))
        retry = true
    }
    return retry
}
