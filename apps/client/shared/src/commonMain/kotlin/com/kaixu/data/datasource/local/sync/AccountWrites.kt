package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.TaskDataSource
import com.kaixu.data.datasource.WorkspaceDataSource
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.TaskEntity
import com.kaixu.data.datasource.local.entity.SyncOutboxEntity
import com.kaixu.data.datasource.local.entity.WorkspaceEntity
import com.kaixu.data.datasource.local.entity.newLocalId
import com.kaixu.data.datasource.local.toDomain
import com.kaixu.data.mapper.toDomain
import com.kaixu.data.mapper.toEntity
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.*
import kotlinx.serialization.json.*
import kotlin.time.Instant

internal fun workspaceKey(id: String) = "workspace:$id"
internal val SyncOutboxEntity.dependencies get() =
    Json.parseToJsonElement(dependsOnJson).jsonArray.map { it.jsonPrimitive.content }

internal fun WorkspaceEntity.fields() = buildJsonObject {
    put("kind", kind.name)
    if (details != WorkspaceDetails()) put("details", details.changesFrom(WorkspaceDetails()))
    put("name", name)
    description?.let { put("description", it) }
    linkedCourseId?.let { put("linkedCourseId", it) }
}

private fun WorkspaceEntity.patch(before: WorkspaceEntity, action: RelationAction) = buildJsonObject {
    if (details != before.details) put("details", details.changesFrom(before.details))
    if (name != before.name) put("name", name)
    if (description != before.description) put("description", JsonPrimitive(description))
    putJsonObject("courseRelation") {
        put("action", action.name)
        if (action == RelationAction.SET) put("courseId", requireNotNull(linkedCourseId))
    }
}

internal class AccountWorkspaces(
    private val local: LocalDataSources,
    db: KaiXuDatabase,
    private val sync: AccountSync,
    private val source: WorkspaceDataSource,
) : WorkspaceDataSource by source {
    private val dao = db.workspaceDao()
    private val queue = db.syncDao()
    override val account = true
    override val changes get() = sync.changes

    override suspend fun listWorkspaces(status: WorkspaceStatus?): List<Workspace> = local.writeTransaction {
        val pending = queue.outstanding().filter { it.entityType == "WORKSPACE" }.groupBy { it.entityId }
        source.listWorkspaces(status).filter(sync::visible).map { sync.present(it, pending[it.id].orEmpty()) }
    }

    override suspend fun listProjectsForCourse(courseId: String, status: WorkspaceStatus?): List<Workspace> =
        local.writeTransaction {
            val pending = queue.outstanding().filter { it.entityType == "WORKSPACE" }.groupBy { it.entityId }
            source.listProjectsForCourse(courseId, status).filter(sync::visible).map { sync.present(it, pending[it.id].orEmpty()) }
        }

    override suspend fun findWorkspaceById(id: String): Workspace? = local.writeTransaction {
        source.findWorkspaceById(id)?.takeIf(sync::visible)?.let { value ->
            sync.present(value, queue.outstanding().filter { it.entityId == id && it.entityType == "WORKSPACE" })
        }
    }

    private suspend fun <T> write(block: suspend () -> T): T =
        local.writeTransaction(block).also { sync.request() }

    override suspend fun createWorkspace(
        kind: WorkspaceKind, name: String, description: String?, linkedCourseId: String?, details: WorkspaceDetails,
    ): Workspace = write {
        val row = dao.create(kind, name, description, linkedCourseId, actorId, details)
        val created = enqueue(null, row.copy(localRevision = 1), "WORKSPACE_CREATE", row.fields(), linkedCourseId)
        sync.present(created.toDomain(), emptyList())
    }

    override suspend fun updateWorkspace(id: String, name: String, description: String?, linkedCourseId: String?) =
        write {
            val old = dao.findById(id) ?: return@write false
            val action = when {
                old.linkedCourseId == linkedCourseId -> RelationAction.KEEP
                linkedCourseId == null -> RelationAction.CLEAR
                else -> RelationAction.SET
            }
            edit(old, name, description, action, linkedCourseId, false)
        }

    override suspend fun editWorkspace(
        original: Workspace, name: String, description: String?, relation: RelationAction, courseId: String?, correct: Boolean,
        details: WorkspaceDetails,
    ) = write {
        val old = dao.findById(original.id) ?: return@write false
        // 表单打开后出现另一版本，不把旧表单当作对新版本的覆盖授权。
        check(old.localRevision == original.localRevision && old.ownerUserId == original.ownerUserId &&
            old.details == original.details && old.name == original.name && old.description == original.description &&
            old.courseRelationState == original.courseRelationState && old.linkedCourseId == original.linkedCourseId)
        if (correct) check(original.issue == findWorkspaceById(old.id)?.issue)
        edit(old, name, description, relation, courseId, correct, details)
    }

    private suspend fun edit(
        old: WorkspaceEntity, name: String, description: String?, action: RelationAction, courseId: String?, correct: Boolean,
        details: WorkspaceDetails = old.details,
    ): Boolean {
        if (old.status != WorkspaceStatus.ACTIVE) return false
        require(sync.allowed(old.toDomain(), "UPDATE"))
        if (action != RelationAction.KEEP) require(old.kind == WorkspaceKind.PROJECT && old.ownerUserId == actorId)
        val link = when (action) {
            RelationAction.KEEP -> old.linkedCourseId
            RelationAction.CLEAR -> null
            RelationAction.SET -> requireNotNull(courseId).also {
                require(dao.findById(it)?.let { course ->
                    course.kind == WorkspaceKind.COURSE && course.status == WorkspaceStatus.ACTIVE
                } == true)
            }
        }
        val pending = queue.outstanding().filter { it.entityId == old.id && it.entityType == "WORKSPACE" }
        val terminal = pending.firstOrNull { it.status in terminalErrors }
        check((terminal != null) == correct)
        val base = if (terminal == null) old else {
            // 修正是用户明确提交的新操作。保留失败命令，不改写原 ID、正文或依赖。
            require(terminal.operationType == "WORKSPACE_UPDATE" || terminal.operationType == "WORKSPACE_CREATE")
            require(terminal.lastErrorCode != "MEMBERSHIP_REVOKED")
            pending.forEach {
                check(it.status != "UNKNOWN")
                queue.update(it.copy(status = "SUPERSEDED"))
            }
            if (terminal.operationType == "WORKSPACE_CREATE") null
            else requireNotNull(terminal.serverRecord()).also {
                require(it.status == WorkspaceStatus.ACTIVE)
                require(it.ownerUserId == actorId || action == RelationAction.KEEP)
            }
        }
        val target = if (action == RelationAction.KEEP && base != null) base.linkedCourseId else link
        check(dao.edit(old.id, name, description, target, actorId, action == RelationAction.CLEAR, preserveName = true, details = details))
        var row = requireNotNull(dao.findById(old.id))
        if (row.localRevision == old.localRevision && !correct) return true
        if (correct) {
            row = row.copy(localRevision = old.localRevision + 1, serverVersion = base?.serverVersion)
            if (action == RelationAction.KEEP && base != null) row = row.copy(courseRelationState = base.courseRelationState)
        }
        if (base == null) enqueue(null, row, "WORKSPACE_CREATE", row.fields(), target)
        else enqueue(base, row, "WORKSPACE_UPDATE", row.patch(base, action), target.takeIf { action == RelationAction.SET })
        if (correct) {
            val replacement = queue.outstanding().single { it.entityId == old.id && it.entityType == "WORKSPACE" }
            queue.replaceDependencies(pending.associate { it.operationId to replacement.operationId }.toMutableMap())
        }
        return true
    }

    override suspend fun archiveWorkspace(id: String) = changeStatus(id, true)
    override suspend fun restoreWorkspace(id: String) = changeStatus(id, false)

    private suspend fun changeStatus(id: String, archive: Boolean) = write {
        val old = dao.findById(id) ?: return@write false
        val action = if (archive) "ARCHIVE" else "RESTORE"
        if (old.ownerUserId != actorId || !sync.allowed(old.toDomain(), action)) return@write false
        val changed = if (archive) dao.archive(id, actorId) else dao.restore(id, actorId)
        if (changed) enqueue(old, requireNotNull(dao.findById(id)), "WORKSPACE_$action", buildJsonObject {}, null)
        changed
    }

    private suspend fun enqueue(
        old: WorkspaceEntity?, value: WorkspaceEntity, type: String, payload: JsonObject, target: String?,
    ): WorkspaceEntity {
        val row = value.copy(syncState = SyncState.PENDING)
        queue.merge(row)
        val pending = queue.outstanding().filter { it.entityType == "WORKSPACE" }
        val previous = pending.lastOrNull { it.entityId == row.id }
        val course = pending.lastOrNull { it.entityId == target }
        require(pending.none { it.entityId == row.id && it.status in terminalErrors })
        // #41 每次成功写入版本恰好 +1。前序不成功时 dependsOn 阻止使用预测版本。
        val base = if (old == null) null else previous?.let { (it.baseVersion ?: 0L) + 1 }
            ?: requireNotNull(old.serverVersion)
        val dependencies = listOfNotNull(previous?.operationId, course?.operationId).distinct()
        queue.enqueue(SyncOutboxEntity(
            newLocalId(), workspaceKey(row.id), "WORKSPACE", row.id, type, base, row.localRevision,
            payload.toString(), JsonArray(dependencies.map(::JsonPrimitive)).toString(),
            basePayloadJson = old?.fields()?.toString(),
        ))
        return row
    }
}

/** 调用方在同一 Room 事务内写入正文、版本和命令。未确认的前序决定预测基线。 */
internal suspend fun KaiXuDatabase.enqueueChange(
    type: String, id: String, operation: String, scope: String, version: Long?,
    revision: Long, fields: JsonObject, task: String? = null,
    prerequisites: List<SyncOutboxEntity> = emptyList(),
    basePayload: String? = null,
) {
    val queue = syncDao()
    val pending = queue.outstanding()
    val chain = pending.filter { it.entityType == type && it.entityId == id }
    if (chain.any { it.status in terminalErrors }) {
        if (type == "WORK_SESSION") throw IllegalArgumentException("请先在时段详情核对账号版本，本机草稿已保留。")
        error("该记录存在同步冲突，请先核对服务器版本")
    }
    val previous = chain.lastOrNull()
    val base = if (operation == "CREATE") null else previous?.let { (it.baseVersion ?: 0L) + 1 }
        ?: requireNotNull(version) { "旧版本本机记录没有服务器基线，请先核对后再编辑" }
    val parent = pending.lastOrNull { it.entityType == "WORKSPACE" && it.scopeKey == scope }
    val related = pending.lastOrNull { it.entityType == "TASK" && it.entityId == task }
    val dependencies = (listOfNotNull(previous, parent, related) + prerequisites).map { it.operationId }.distinct()
    queue.enqueue(SyncOutboxEntity(
        newLocalId(), scope, type, id, "${type}_$operation", base, revision, fields.toString(),
        JsonArray(dependencies.map(::JsonPrimitive)).toString(), basePayloadJson = basePayload,
    ))
}

internal fun scopeOf(id: String?) = id?.let(::workspaceKey) ?: "me"

@OptIn(kotlin.time.ExperimentalTime::class)
internal fun timestamp(ms: Long) = Instant.fromEpochMilliseconds(ms).toString()

internal fun TaskEntity.payload(old: TaskEntity? = null) = buildJsonObject {
    if (old == null) workspaceId?.let { put("workspaceId", it) }
    if (old?.title != title) put("title", title)
    if (old?.description != description) put("description", description)
    if (old?.priority != priority) put("priority", if (priority == TaskPriority.NORMAL) "MEDIUM" else priority.name)
    if (old?.deadlineDate != deadlineDate) put("deadlineDate", deadlineDate)
    if (old?.deadlineAt != deadlineAt) put("deadlineAt", deadlineAt?.let(::timestamp))
    if (old?.estimatedMinutes != estimatedMinutes) put("estimatedMinutes", estimatedMinutes)
    if (old?.assigneeUserId != assigneeUserId) put("assigneeUserId", assigneeUserId)
    if (old?.stagesJson != stagesJson) {
        val previous = com.kaixu.data.mapper.decodeTaskStages(old?.stagesJson).associateBy { it.id }
        putJsonArray("stages") {
            for (element in Json.parseToJsonElement(stagesJson ?: "[]").jsonArray) {
                val stage = element.jsonObject
                val before = previous[stage.getValue("id").jsonPrimitive.content]
                addJsonObject {
                    stage.forEach { (key, value) -> put(key, value) }
                    if (before?.goal != null && "goal" !in stage) put("goal", JsonNull)
                    if (!before?.dependsOn.isNullOrEmpty() && "dependsOn" !in stage) put("dependsOn", JsonArray(emptyList()))
                }
            }
        }
    }
    if (old?.blockedNote != blockedNote) put("blockedNote", blockedNote)
    if (old != null && old.status != status && status != TaskStatus.COMPLETED &&
        (old.status != TaskStatus.COMPLETED || status != TaskStatus.TODO)) put("status", status.name)
}

internal class AccountTasks(
    private val local: LocalDataSources,
    private val db: KaiXuDatabase,
    private val sync: AccountSync,
    private val source: TaskDataSource,
) : TaskDataSource by source {
    override suspend fun listTasks() = local.writeTransaction {
        val ids = sync.visibleIds()
        source.listTasks().filter { it.workspaceId == null || it.workspaceId in ids }
    }

    override suspend fun findTaskById(id: String) = local.writeTransaction {
        source.findTaskById(id)?.takeIf { it.workspaceId == null || it.workspaceId in sync.visibleIds() }
    }

    override suspend fun listTasksByWorkspace(workspaceId: String) = local.writeTransaction {
        if (workspaceId in sync.visibleIds()) source.listTasksByWorkspace(workspaceId) else emptyList()
    }

    override val supportsEstimateUpdates = true

    private suspend fun writable(id: String?) {
        if (id == null) return
        val space = requireNotNull(db.workspaceDao().findById(id))
        require(sync.allowed(space.toDomain(), "CREATE_TASK")) { "当前工作区只读" }
    }

    private suspend fun TaskEntity.send(action: String, fields: JsonObject = buildJsonObject {}, before: TaskEntity? = null) =
        db.enqueueChange("TASK", id, action, scopeOf(workspaceId), serverVersion, localRevision, fields,
            basePayload = before?.baseline()?.toString())

    override suspend fun createTask(title: String) = createTask(Task(title = title))

    override suspend fun createTask(value: Task): Task = local.writeTransaction {
        writable(value.workspaceId)
        require(value.status == TaskStatus.TODO)
        require(value.estimatedMinutes == null || value.estimatedMinutes in 1..100000)
        val row = value.copy(createdBy = local.actorId).toEntity()
            .copy(localRevision = 1, syncState = SyncState.PENDING)
        db.taskDao().insert(row)
        row.send("CREATE", row.payload())
        row.toDomain()
    }.also { sync.request() }

    override val atomicCompletion = AccountCompletion(local, db, sync, ::writable)

    override suspend fun updateTask(value: Task): Boolean = local.writeTransaction {
        val before = db.taskDao().findById(value.id) ?: return@writeTransaction false
        db.requireCompletionSettled(value.id)
        require(before.createdBy == value.createdBy)
        require(before.workspaceId == value.workspaceId) { "账号任务不能跨工作区移动，请在目标工作区新建任务。" }
        writable(before.workspaceId)
        require(value.estimatedMinutes == null || value.estimatedMinutes in 1..100000)
        val next = value.toEntity(before)
        val fields = next.payload(before)
        val complete = before.status != value.status && value.status == TaskStatus.COMPLETED
        val reopen = before.status != value.status && before.status == TaskStatus.COMPLETED
        val changed = complete || reopen || fields.isNotEmpty()
        check(db.taskDao().update(next.copy(syncState = if (changed) SyncState.PENDING else before.syncState)) == 1)
        val row = requireNotNull(db.taskDao().findById(value.id))
        if (reopen) row.send("REOPEN")
        if (fields.isNotEmpty()) row.send("UPDATE", fields, before)
        // 取消策略由 atomicCompletion 统一提交；这里仅保留已有安排。
        if (complete) row.send("COMPLETE", buildJsonObject { put("sessionPolicy", "KEEP_FUTURE") })
        true
    }.also { if (it) sync.request() }

    override suspend fun deleteTaskById(id: String): Boolean = local.writeTransaction {
        val before = db.taskDao().findById(id) ?: return@writeTransaction false
        db.requireCompletionSettled(id)
        writable(before.workspaceId)
        check(source.deleteTaskById(id))
        val row = requireNotNull(db.syncDao().task(id)).copy(syncState = SyncState.PENDING)
        db.syncDao().merge(row)
        row.send("DELETE")
        true
    }.also { if (it) sync.request() }
}

// 显式修正后，沿入队顺序为未执行的后继生成新命令。旧 ID 永不搭配新依赖重放。
internal suspend fun com.kaixu.data.datasource.local.dao.SyncDao.replaceDependencies(replacements: MutableMap<String, String?>) {
    for (op in outstanding()) {
        if (op.dependencies.none { it in replacements }) continue
        check(op.status in setOf("PENDING", "SKIPPED", "RETRYABLE")) { "请先确认依赖操作的回执" }
        val id = newLocalId()
        val deps = op.dependencies.mapNotNull { if (it in replacements) replacements[it] else it }.distinct()
        update(op.copy(status = "SUPERSEDED"))
        enqueue(op.copy(operationId = id, status = "PENDING", attempts = 0, lastErrorCode = null,
            dependsOnJson = JsonArray(deps.map(::JsonPrimitive)).toString()))
        replacements[op.operationId] = id
    }
}
