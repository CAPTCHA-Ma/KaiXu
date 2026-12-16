package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.*
import com.kaixu.domain.model.workspaces.WorkspaceKind
import kotlinx.serialization.json.*

internal val terminalErrors = setOf("CONFLICT", "REJECTED")

/** 所有写入绑定原挂载。这里的事务仅执行本地操作，网络在 AccountSync 中调度。 */
internal class SyncStore(private val local: LocalDataSources, private val db: KaiXuDatabase) {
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
            // The private scope survives project revocation. Never submit orphaned commands
            // referring to tasks that are no longer visible, including pending creates.
            val removed = queue.scopedTasks(id).mapTo(mutableSetOf()) { it.id }
            val orphaned = db.workSessionDao().list().filter { it.taskId in removed }.mapTo(mutableSetOf()) { it.id }
            queue.outstanding().filter { it.entityType == "WORK_SESSION" && it.entityId in orphaned }.forEach {
                queue.update(it.copy(status = "SUPERSEDED", lastErrorCode = "MEMBERSHIP_REVOKED"))
                queue.session(it.entityId)?.let { row -> queue.merge(row.copy(syncState = SyncState.LOCAL_ONLY)) }
            }
            queue.forgetCommands(key)
            queue.forgetRevision(key)
            queue.removeResources(id)
            queue.removeEvents(id)
            queue.scopedTasks(id).forEach { removeTask(it) }
            queue.hideCourse(id)
            queue.removeWorkspace(id)
        }
    }

    private suspend fun removeTask(row: TaskEntity) {
        // 沿用现有脱链及停止计时流程，个人时段留在本人库。
        if (row.deletedAt == null) db.taskDao().deleteById(row.id)
        queue.removeTask(row.id)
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
        queue.update(current.copy(status = status, lastErrorCode = code, updatedAt = currentTimeMillis(),
            serverPayloadJson = extra))
        if (blocked) {
            // 旧客户端已乐观写入墓碑。即使后续拉取失败，拒删也须恢复原行。
            queue.resource(current.entityId)?.let {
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
            "TASK" -> queue.task(op.entityId)?.let {
                queue.merge(it.copy(serverVersion = version ?: it.serverVersion, syncState = next))
            }
            "FIXED_EVENT" -> queue.event(op.entityId)?.let {
                queue.merge(it.copy(serverVersion = version ?: it.serverVersion, syncState = next))
            }
            "WORK_SESSION" -> queue.session(op.entityId)?.let {
                queue.merge(it.copy(serverVersion = version ?: it.serverVersion, syncState = next))
            }
            "RESOURCE" -> queue.resource(op.entityId)?.let {
                queue.merge(it.copy(serverVersion = version ?: it.serverVersion, syncState = next))
            }
            else -> error("未知命令类型")
        }
    }

    suspend fun merge(snapshots: List<Snapshot>) = local.writeTransaction {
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
            val received = snapshot.tasks.mapTo(mutableSetOf()) { it.id }
            val unconfirmed = ops.filter { it.entityType == "TASK" }.mapTo(mutableSetOf()) { it.entityId }
            queue.scopedTasks(workspaceId).filter {
                it.syncState == SyncState.SYNCED && it.id !in received && it.id !in unconfirmed
            }.forEach { removeTask(it) }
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
                        blockedNote = task.blockedNote))
                }
            }
            val events = snapshot.events.associateBy { it.id }
            db.fixedEventDao().list().filter { it.workspaceId == workspaceId && it.syncState == SyncState.SYNCED &&
                it.id !in events }.forEach { queue.removeEvent(it.id) }
            for (row in snapshot.events) {
                val old = queue.event(row.id)
                if (old != null) {
                    require(old.workspaceId == workspaceId)
                    if (old.syncState != SyncState.SYNCED) continue
                    require(row.serverVersion!! >= old.serverVersion!!)
                }
                queue.merge(row.copy(reminderOffsetMinutes = old?.reminderOffsetMinutes,
                    localRevision = old?.localRevision ?: 0))
            }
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
                        if (old.syncState != SyncState.SYNCED && refused.none { it.entityId == row.id }) {
                            if (old.createdBy != row.createdBy) queue.merge(old.copy(createdBy = row.createdBy))
                            continue
                        }
                        require(row.serverVersion!! >= old.serverVersion!!)
                    }
                    queue.merge(row.copy(
                        localRevision = (old?.localRevision ?: 0) + if (row.serverVersion != old?.serverVersion) 1 else 0))
                }
                // 全量快照已取回。保留回执供追溯，之后解除引用可用新操作重试。
                refused.forEach { queue.update(it.copy(status = "SUPERSEDED")) }
            }
            queue.advance(SyncScopeStateEntity(snapshot.key, snapshot.revision))
        }
        // me may arrive before the project that owns a referenced task.
        for (row in snapshots.flatMap { it.sessions }) {
            val old = queue.session(row.id)
            if (old != null) {
                require(old.ownerUserId == local.actorId)
                if (old.syncState != SyncState.SYNCED) continue
                require(row.serverVersion!! >= old.serverVersion!!)
            }
            val missing = row.taskId != null && db.taskDao().findById(row.taskId) == null
            val detached = if (missing) row.copy(taskId = null, detachedAt = row.updatedAt,
                detachReason = "TASK_UNAVAILABLE") else row
            queue.merge(detached.copy(
                localRevision = old?.localRevision ?: 0, isLocked = old?.isLocked ?: false,
                focusTargetSeconds = old?.focusTargetSeconds, deletedAt = old?.deletedAt,
                stageId = old?.stageId?.takeIf { detached.taskId != null },
                status = if (old?.status == WorkSessionStatus.COMPLETED && row.status == WorkSessionStatus.PLANNED)
                    old.status else row.status,
            ))
        }
    }
}
