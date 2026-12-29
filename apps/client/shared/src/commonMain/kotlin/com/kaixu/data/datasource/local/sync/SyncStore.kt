package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.*
import com.kaixu.domain.model.workspaces.WorkspaceKind
import kotlinx.serialization.json.*

internal val terminalErrors = setOf("CONFLICT", "REJECTED")

/** 所有写入绑定原挂载。这里的事务仅执行本地操作，网络在 AccountSync 中调度。 */
internal class SyncStore(private val local: LocalDataSources, private val db: KaiXuDatabase) {
    private var completionNeedsReview = false

    fun takeCompletionReview(): Boolean = completionNeedsReview.also { completionNeedsReview = false }

    private val queue = db.syncDao()
    private val spaces = db.workspaceDao()

    suspend fun known() = local.writeTransaction {
        buildSet {
            add("me")
            spaces.list(null).forEach { add(workspaceKey(it.id)) }
            queue.states().forEach { add(it.scopeKey) }
            queue.outstanding().forEach { add(it.scopeKey) }
        }
    }

    suspend fun outstanding() = local.writeTransaction { queue.outstanding() }

    suspend fun revisions() = local.writeTransaction { queue.states().associate { it.scopeKey to it.revision } }

    suspend fun revoke(keys: Set<String>) = local.writeTransaction {
        for (key in keys) {
            require(key != "me")
            val id = key.validKey().removePrefix("workspace:")
            // 未上传的完成决定不能把撤权后的私人历史永久留在待同步状态。
            queue.outstanding().filter { it.scopeKey == key && it.reviewedSessions().isNotEmpty() }
                .forEach { db.settleCompletion(it, applied = false) }
            queue.forgetCommands(key)
            queue.forgetRevision(key)
            queue.removeResources(id)
            queue.removeEvents(id)
            removeTasks(queue.scopedTasks(id), "MEMBERSHIP_REVOKED")
            queue.hideCourse(id)
            queue.removeWorkspace(id)
        }
    }

    private suspend fun removeTasks(tasks: List<TaskEntity>, reason: String) {
        if (tasks.isEmpty()) return
        val ids = tasks.mapTo(mutableSetOf()) { it.id }
        queue.outstanding().filter { it.entityType == "TASK_USER_STATE" && it.entityId in ids }
            .forEach { queue.update(it.copy(status = "SUPERSEDED", lastErrorCode = reason)) }
        // 先停止引用失效任务的私人命令（包括本地已隐藏的记录），再脱链和中断计时。
        val changes = queue.outstanding().filter { it.entityType == "WORK_SESSION" }.groupBy { it.entityId }
        for ((id, commands) in changes) {
            val row = queue.session(id) ?: continue
            if (row.taskId !in ids) continue
            commands.forEach { queue.update(it.copy(status = "SUPERSEDED", lastErrorCode = reason)) }
            queue.merge(row.copy(syncState = SyncState.LOCAL_ONLY))
        }
        for (row in tasks) {
            queue.forgetEstimate(row.id)
            if (row.deletedAt == null) db.taskDao().deleteById(row.id)
            queue.removeTask(row.id)
        }
    }

    /** 队列按写入顺序排列。只撤回依赖已被明确拒绝的决定，断网和未知回执仍按原键重试。 */
    suspend fun releaseBlockedCompletions() = local.writeTransaction {
        val pending = queue.outstanding()
        if (pending.none { it.operationType == "TASK_COMPLETE" }) return@writeTransaction
        val blocked = mutableSetOf<String>()
        for (op in pending) {
            if (op.status in terminalErrors || op.dependencies.any { it in blocked }) {
                blocked += op.operationId
                if (op.status != "UNKNOWN" && op.reviewedSessions().isNotEmpty()) {
                    db.settleCompletion(op, applied = false)
                    completionNeedsReview = true
                }
            }
        }
    }

    suspend fun retry(op: SyncOutboxEntity) = local.writeTransaction {
        if (queue.operation(op.operationId) == op) queue.update(op.copy(status = "PENDING", lastErrorCode = null))
    }

    suspend fun deny(op: SyncOutboxEntity, code: String = "FORBIDDEN") = local.writeTransaction {
        if (queue.operation(op.operationId) == op) {
            queue.update(op.copy(status = "REJECTED", lastErrorCode = code))
            mark(op, SyncState.FAILED)
        }
    }

    suspend fun markSending(batch: List<SyncOutboxEntity>) = local.writeTransaction {
        val selected = mutableSetOf<String>()
        for (op in batch) {
            check(queue.operation(op.operationId) == op)
            check(op.dependencies.all { it in selected || queue.operation(it)?.status == "APPLIED" })
            selected += op.operationId
            queue.update(op.copy(status = "UNKNOWN", attempts = op.attempts + 1, lastErrorCode = null,
                updatedAt = currentTimeMillis()))
        }
    }

    suspend fun failed(ops: List<SyncOutboxEntity>, code: String) = local.writeTransaction {
        for (op in ops) {
            val current = queue.operation(op.operationId) ?: continue
            if (current.status != "UNKNOWN") continue
            queue.update(current.copy(lastErrorCode = code, updatedAt = currentTimeMillis()))
            mark(current, SyncState.FAILED)
        }
    }

    suspend fun result(op: SyncOutboxEntity, result: JsonObject, receipt: Boolean = false) = local.writeTransaction {
        val current = queue.operation(op.operationId) ?: return@writeTransaction
        if (current.status != "UNKNOWN") return@writeTransaction
        require(current.envelope() == op.envelope())
        require(result.uuid("operationId") == op.operationId)
        val status = result.string("status")
        if (receipt) require(status in terminalErrors || status == "APPLIED")
        val code = if (status == "APPLIED") null else result.string("code")
        if ("scopeKey" in result) require(result.string("scopeKey") == current.scopeKey)
        val version = if (status == "APPLIED") {
            require(result.uuid("entityId") == op.entityId)
            result.version("entityVersion").also { require(it == (current.baseVersion ?: 0L) + 1L) }
        } else null
        val blocked = current.operationType == "RESOURCE_DELETE" && status == "REJECTED" && code == "RESOURCE_IN_USE"
        val extra = if (blocked) buildJsonObject {
            put("linkedTaskIds", JsonArray(result.linkIds().map(::JsonPrimitive)))
        }.toString() else if ("currentVersion" in result) buildJsonObject {
            put("version", result.version("currentVersion"))
        }.toString() else null
        val state = when (status) {
            "APPLIED" -> SyncState.SYNCED
            "CONFLICT" -> SyncState.CONFLICT
            "REJECTED", "SKIPPED", "RETRYABLE" -> SyncState.FAILED
            else -> error("未知操作结果")
        }
        val resolved = current.copy(status = status, lastErrorCode = code, updatedAt = currentTimeMillis(),
            serverPayloadJson = extra)
        queue.update(resolved)
        if (current.reviewedSessions().isNotEmpty() && (status == "APPLIED" || status in terminalErrors)) {
            db.settleCompletion(resolved, status == "APPLIED")
            if (status != "APPLIED") {
                completionNeedsReview = true
                return@writeTransaction
            }
        }
        if (blocked) {
            // 旧客户端已乐观写入墓碑。即使后续拉取失败，拒删也须恢复原行。
            queue.resource(current.entityId)?.takeIf { it.localRevision == current.localRevision }?.let {
                queue.merge(it.copy(deletedAt = null, syncState = SyncState.SYNCED))
            }
        } else mark(current, state, version)
    }

    private suspend fun mark(op: SyncOutboxEntity, state: SyncState, version: Long? = null) {
        if (op.entityType == "WORKSPACE") {
            val row = spaces.findById(op.entityId) ?: return
            // 旧回执可以记录最后已知服务器版本，但不能把后来的编辑标为已同步。
            val status = when {
                row.localRevision == op.localRevision -> state
                state == SyncState.CONFLICT -> state
                else -> row.syncState
            }
            queue.merge(row.copy(serverVersion = version ?: row.serverVersion, syncState = status))
            return
        }
        // A newer queued operation must remain pending even if an older receipt arrives.
        val latest = queue.outstanding().none {
            it.entityType == op.entityType && it.entityId == op.entityId && it.operationId != op.operationId
        }
        val next = if (latest || state != SyncState.SYNCED) state else SyncState.PENDING
        when (op.entityType) {
            "TASK_USER_STATE" -> queue.estimate(local.actorId, op.entityId)?.let {
                val blocked = queue.outstanding().firstOrNull { item ->
                    item.entityType == op.entityType && item.entityId == op.entityId && item.status in terminalErrors
                }
                val status = when (blocked?.status) {
                    "CONFLICT" -> SyncState.CONFLICT
                    null -> next
                    else -> SyncState.FAILED
                }
                queue.merge(it.copy(version = version ?: it.version, state = status))
            }
            "TASK" -> queue.task(op.entityId)?.let {
                queue.merge(it.copy(serverVersion = version ?: it.serverVersion, syncState = next))
            }
            "FIXED_EVENT" -> queue.markEvent(op, next, version)
            "WORK_SESSION" -> queue.session(op.entityId)?.let {
                // 终态拒绝后恢复本机可见性，避免删除草稿把冲突入口一并隐藏。
                val terminal = if (next == SyncState.SYNCED) null else
                    queue.sessionChanges(op.entityId).firstOrNull { change -> change.status in terminalErrors }
                queue.merge(it.copy(
                    serverVersion = version ?: it.serverVersion,
                    syncState = when {
                        terminal?.status == "CONFLICT" -> SyncState.CONFLICT
                        next == SyncState.SYNCED && queue.outstanding().any { change ->
                            it.id in change.reviewedSessions()
                        } -> SyncState.PENDING
                        else -> next
                    },
                    deletedAt = if (terminal == null) it.deletedAt else null,
                ))
            }
            "RESOURCE" -> queue.resource(op.entityId)?.let {
                queue.merge(it.copy(serverVersion = version ?: it.serverVersion, syncState = next))
            }
            else -> error("未知命令类型")
        }
    }

    data class MergeResult(val eventConflict: Boolean, val retry: Boolean)

    suspend fun merge(snapshots: List<Snapshot>, allowRetry: Boolean = false) = local.writeTransaction {
        var eventConflict = false
        val pending = queue.outstanding().groupBy { it.scopeKey }
        // 所有页已齐。先写课程再写项目，缺失外键或任一行失败时连同 revision 一并回滚。
        for (snapshot in snapshots.sortedBy { it.space?.row?.kind == WorkspaceKind.PROJECT }) {
            val ops = pending[snapshot.key].orEmpty()
            snapshot.space?.let { remote ->
                val row = remote.row
                val old = spaces.findById(row.id)
                val work = ops.filter { it.entityType == "WORKSPACE" }
                val terminal = work.firstOrNull { it.status in terminalErrors }
                require((old?.serverVersion ?: 0L) <= requireNotNull(row.serverVersion))
                if (row.linkedCourseId != null) require(spaces.findById(row.linkedCourseId)?.kind == WorkspaceKind.COURSE)
                if (old == null || work.isEmpty() && old.syncState == SyncState.SYNCED) {
                    queue.merge(row.copy(localRevision = old?.localRevision ?: 0L))
                } else {
                    // 仍获准的本地正文保留。权限和隐私投影必须跟随最新的服务端所有权。
                    val keep = work.none {
                        val payload = Json.parseToJsonElement(it.payloadJson).jsonObject
                        payload["linkedCourseId"] != null ||
                            payload["courseRelation"]?.jsonObject?.string("action") in setOf("CLEAR", "SET")
                    }
                    val applyLink = keep || row.ownerUserId != local.actorId
                    val keepLocalStatus = work.any {
                        it.operationType in setOf("WORKSPACE_ARCHIVE", "WORKSPACE_RESTORE") && it.status !in terminalErrors
                    }
                    queue.merge(old.copy(ownerUserId = row.ownerUserId, visibility = row.visibility,
                        status = if (keepLocalStatus) old.status else row.status,
                        archivedAt = if (keepLocalStatus) old.archivedAt else row.archivedAt,
                        linkedCourseId = if (applyLink) row.linkedCourseId else old.linkedCourseId,
                        courseRelationState = if (applyLink) row.courseRelationState else old.courseRelationState))
                    if (terminal != null) queue.update(terminal.copy(serverPayloadJson = remote.record.toString()))
                }
            }
            val workspaceId = snapshot.space?.row?.id
            // 仅完整快照可以证明记录已删除。保留本机输入，另存用户将确认的服务器版本。
            for (op in ops.filter { it.entityType in setOf("TASK", "FIXED_EVENT") && it.status in terminalErrors }) {
                val record = snapshot.records[op.entityType to op.entityId]
                    ?: buildJsonObject { put("missing", true) }
                queue.update(op.copy(serverPayloadJson = record.toString()))
            }
            val received = snapshot.tasks.mapTo(mutableSetOf()) { it.id }
            val unconfirmed = ops.filter { it.entityType == "TASK" }.mapTo(mutableSetOf()) { it.entityId }
            val removed = queue.scopedTasks(workspaceId).filter {
                it.syncState == SyncState.SYNCED && it.id !in received && it.id !in unconfirmed
            }
            removeTasks(removed, "TASK_DELETED")
            for (task in snapshot.tasks) {
                val old = queue.task(task.id)
                if (old == null) queue.merge(task) else {
                    require(old.workspaceId == workspaceId)
                    if (task.id in unconfirmed || old.syncState != SyncState.SYNCED || old.deletedAt != null) continue
                    require((old.serverVersion ?: 0) <= requireNotNull(task.serverVersion))
                    queue.merge(old.copy(title = task.title, description = task.description, status = task.status,
                        priority = task.priority, deadlineDate = task.deadlineDate, deadlineAt = task.deadlineAt,
                        completedAt = task.completedAt, updatedAt = task.updatedAt, serverVersion = task.serverVersion,
                        estimatedMinutes = task.estimatedMinutes, assigneeUserId = task.assigneeUserId,
                        blockedNote = task.blockedNote, stagesJson = task.stagesJson))
                }
            }
            if (queue.mergeEvents(workspaceId, snapshot.events, ops)) eventConflict = true
            if (workspaceId != null) {
                val refused = ops.filter { it.operationType == "RESOURCE_DELETE" &&
                    it.status == "REJECTED" && it.lastErrorCode == "RESOURCE_IN_USE" }
                val ids = snapshot.resources.mapTo(mutableSetOf()) { it.row.id }
                db.resourceDao().listByWorkspace(workspaceId).filter {
                    it.syncState == SyncState.SYNCED && it.id !in ids
                }.forEach { queue.removeResource(it.id) }
                for ((row) in snapshot.resources) {
                    val old = queue.resource(row.id)
                    if (old != null) {
                        require(old.workspaceId == workspaceId)
                        if (old.syncState != SyncState.SYNCED && refused.none {
                                it.entityId == row.id && it.localRevision == old.localRevision
                            }) {
                            if (old.createdBy != row.createdBy) queue.merge(old.copy(createdBy = row.createdBy))
                            continue
                        }
                        require(row.serverVersion!! >= old.serverVersion!!)
                    }
                    queue.merge(row.copy(
                        localRevision = (old?.localRevision ?: 0) + if (row.serverVersion != old?.serverVersion) 1 else 0))
                }
                db.resourceDao().applySnapshotLinks(workspaceId, snapshot.resources.associate { it.row.id to it.links })
                // 全量快照已取回。保留回执供追溯，之后解除引用可用新操作重试。
                refused.forEach { queue.update(it.copy(status = "SUPERSEDED")) }
            }
            queue.advance(SyncScopeStateEntity(snapshot.key, snapshot.revision))
        }
        // me 可能先于项目快照到达，等任务全部落库后再合并。冲突时同时保留两份供本人选择。
        snapshots.firstOrNull { it.key == "me" }?.let { snapshot ->
            val failed = queue.outstanding().filter {
                it.entityType == "TASK_USER_STATE" && it.status in terminalErrors
            }.map { it.entityId }
            for (id in snapshot.remaining.keys + failed) {
                if (db.taskDao().findById(id) == null) continue
                val remote = snapshot.remaining[id] ?: RemoteEstimate(null, 0)
                val old = queue.estimate(local.actorId, id)
                if (old != null && old.state != SyncState.SYNCED) {
                    if (id in failed) queue.merge(old.copy(remoteMinutes = remote.minutes, remoteVersion = remote.version))
                    continue
                }
                if (remote.version <= (old?.version ?: 0)) continue
                queue.merge(PersonalEstimateEntity(local.actorId, id, remote.minutes,
                    (old?.revision ?: 0) + 1, SyncState.SYNCED, remote.version))
            }
        }
        // me may arrive before the project that owns a referenced task.
        for (projection in snapshots.flatMap { it.sessions }) {
            val row = projection.row
            val old = queue.session(row.id)
            if (old != null) {
                require(old.ownerUserId == local.actorId)
                // 保留脱链前的离线备注，同时跟进服务端脱链版本，以便本人日后删除历史。
                if (old.syncState == SyncState.LOCAL_ONLY && old.taskId == null && row.taskId == null &&
                    row.deletedAt == null && row.serverVersion!! > (old.serverVersion ?: 0)) {
                    queue.merge(old.copy(serverVersion = row.serverVersion))
                }
                if (old.syncState != SyncState.SYNCED) continue
                require(row.serverVersion!! >= old.serverVersion!!)
            }
            mergeSession(db, projection, old)
        }
        var retry = false
        if (allowRetry) {
            for (snapshot in snapshots) {
                val operations = pending[snapshot.key] ?: continue
                if (queue.rebaseChanges(snapshot, operations)) retry = true
            }
            if (queue.rebaseInvalidSessionStageIds()) retry = true
        }
        MergeResult(eventConflict, retry)
    }
}
