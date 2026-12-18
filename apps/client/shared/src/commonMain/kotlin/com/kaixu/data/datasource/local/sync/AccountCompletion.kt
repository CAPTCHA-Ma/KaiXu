package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.SyncOutboxEntity
import com.kaixu.data.mapper.toDomain
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.SyncState
import kotlinx.serialization.json.*

internal fun SyncOutboxEntity.reviewedSessions(): Map<String, Long> {
    if (operationType != "TASK_COMPLETE") return emptyMap()
    return Json.parseToJsonElement(payloadJson).jsonObject["reviewedSessions"]?.jsonObject
        ?.mapValues { it.value.jsonPrimitive.long }.orEmpty()
}

// 收到取消回执前，不能让重开、删除或后续编辑建立在尚未确认的版本上。
internal suspend fun KaiXuDatabase.requireCompletionSettled(taskId: String, sessionId: String? = null) {
    require(syncDao().outstanding().none {
        it.entityId == taskId && it.reviewedSessions().let { versions ->
            if (sessionId == null) versions.isNotEmpty() else sessionId in versions
        }
    }) { "完成决定正在同步，请联网核对后再修改。" }
}

internal class AccountCompletion(
    private val local: LocalDataSources,
    private val db: KaiXuDatabase,
    private val sync: AccountSync,
    private val writable: suspend (String?) -> Unit,
) : suspend (Task, List<WorkSession>) -> Unit {
    override suspend fun invoke(task: Task, sessions: List<WorkSession>) {
        local.writeTransaction {
            val previous = requireNotNull(db.taskDao().findById(task.id))
            writable(previous.workspaceId)
            require(previous.status != TaskStatus.COMPLETED && task.status == TaskStatus.COMPLETED)
            require(sessions.isNotEmpty() && previous.workspaceId == task.workspaceId &&
                previous.createdBy == task.createdBy)
            val at = requireNotNull(task.completedAt)
            val queue = db.syncDao()
            val pending = queue.outstanding().filter { it.entityType == "WORK_SESSION" }
            val related = pending.groupBy { it.entityId }.filterKeys { queue.session(it)?.taskId == task.id }
            require(related.values.none { changes -> changes.any { it.status in terminalErrors } }) {
                "请先核对有同步冲突的时段，再完成任务。"
            }
            val versions = mutableMapOf<String, Long>()
            for (session in sessions) {
                val row = requireNotNull(queue.session(session.id))
                require(row.ownerUserId == local.actorId && row.taskId == task.id && row.deletedAt == null &&
                    row.status == WorkSessionStatus.PLANNED && row.startsAt > at && row.toDomain() == session)
                // 先上传离线新建、改期和锁定，核对的是它们全部生效后的版本。
                versions[row.id] = related[row.id]?.last()?.let { (it.baseVersion ?: 0L) + 1 }
                    ?: requireNotNull(row.serverVersion) { "请先同步时段再完成任务。" }
                check(db.workSessionDao().update(row.copy(
                    status = WorkSessionStatus.CANCELLED, syncState = SyncState.PENDING,
                )) == 1)
            }
            check(db.taskDao().update(previous.copy(
                status = task.status, completedAt = at, syncState = SyncState.PENDING,
            )) == 1)
            val fields = buildJsonObject {
                put("sessionPolicy", "CANCEL_FUTURE")
                putJsonObject("reviewedSessions") { versions.forEach { (id, version) -> put(id, version) } }
            }
            db.enqueueChange("TASK", task.id, "COMPLETE", scopeOf(previous.workspaceId), previous.serverVersion,
                previous.localRevision + 1, fields, prerequisites = related.values.map { it.last() },
                basePayload = buildJsonObject { put("status", previous.status.name) }.toString())
        }
        sync.request()
    }
}

/** 原子回执同时推进任务和时段版本。拒绝时恢复可核对的状态，随后下载最新快照。 */
internal suspend fun KaiXuDatabase.settleCompletion(op: SyncOutboxEntity, applied: Boolean) {
    val versions = op.reviewedSessions()
    if (versions.isEmpty()) return
    val queue = syncDao()
    val outstanding = if (applied) emptyList() else queue.outstanding().filter { it.operationId != op.operationId }
    fun state(type: String, id: String): SyncState {
        val chain = outstanding.filter { it.entityType == type && it.entityId == id }
        return when {
            chain.any { it.status == "CONFLICT" } -> SyncState.CONFLICT
            chain.any { it.status == "REJECTED" } -> SyncState.FAILED
            chain.isNotEmpty() -> SyncState.PENDING
            else -> SyncState.SYNCED
        }
    }
    if (!applied) {
        val task = requireNotNull(queue.task(op.entityId))
        val original = Json.parseToJsonElement(requireNotNull(op.basePayloadJson)).jsonObject
        queue.merge(task.copy(status = TaskStatus.valueOf(original.string("status")), completedAt = null,
            syncState = state("TASK", task.id)))
        queue.update(op.copy(status = "SUPERSEDED"))
        queue.forgetRevision(op.scopeKey)
        queue.forgetRevision("me")
    }
    for ((id, version) in versions) {
        val row = requireNotNull(queue.session(id))
        check(row.taskId == op.entityId && row.status == WorkSessionStatus.CANCELLED)
        queue.merge(row.copy(
            serverVersion = if (applied) version + 1 else row.serverVersion,
            status = if (applied) WorkSessionStatus.CANCELLED else WorkSessionStatus.PLANNED,
            syncState = state("WORK_SESSION", id),
        ))
    }
}
