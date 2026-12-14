package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.TaskDataSource
import com.kaixu.data.datasource.WorkspaceDataSource
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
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
    put("name", name)
    description?.let { put("description", it) }
    linkedCourseId?.let { put("linkedCourseId", it) }
}

private fun WorkspaceEntity.patch(before: WorkspaceEntity, action: RelationAction) = buildJsonObject {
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
        source.listWorkspaces(status).map { sync.present(it, pending[it.id].orEmpty()) }
    }

    override suspend fun listProjectsForCourse(courseId: String, status: WorkspaceStatus?): List<Workspace> =
        local.writeTransaction {
            val pending = queue.outstanding().filter { it.entityType == "WORKSPACE" }.groupBy { it.entityId }
            source.listProjectsForCourse(courseId, status).map { sync.present(it, pending[it.id].orEmpty()) }
        }

    override suspend fun findWorkspaceById(id: String): Workspace? = local.writeTransaction {
        source.findWorkspaceById(id)?.let { value ->
            sync.present(value, queue.outstanding().filter { it.entityId == id && it.entityType == "WORKSPACE" })
        }
    }

    private suspend fun <T> write(block: suspend () -> T): T =
        local.writeTransaction(block).also { sync.request() }

    override suspend fun createWorkspace(
        kind: WorkspaceKind, name: String, description: String?, linkedCourseId: String?, details: WorkspaceDetails,
    ): Workspace = write {
        require(details == WorkspaceDetails()) { "账号空间尚不支持工作区扩展信息。" }
        val row = dao.create(kind, name, description, linkedCourseId, actorId)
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
        require(details == original.details) { "账号空间尚不支持工作区扩展信息。" }
        val old = dao.findById(original.id) ?: return@write false
        // 表单打开后出现另一版本，不把旧表单当作对新版本的覆盖授权。
        check(old.localRevision == original.localRevision && old.ownerUserId == original.ownerUserId &&
            old.name == original.name && old.description == original.description &&
            old.courseRelationState == original.courseRelationState && old.linkedCourseId == original.linkedCourseId)
        if (correct) check(original.issue == findWorkspaceById(old.id)?.issue)
        edit(old, name, description, relation, courseId, correct)
    }

    private suspend fun edit(
        old: WorkspaceEntity, name: String, description: String?, action: RelationAction, courseId: String?, correct: Boolean,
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
        check(dao.edit(old.id, name, description, target, actorId, action == RelationAction.CLEAR, preserveName = true))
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
            replaceDependencies(pending.associate { it.operationId to replacement.operationId }.toMutableMap())
        }
        return true
    }

    // 显式修正后，沿入队顺序为未执行的后继生成新命令。旧 ID 永不搭配新依赖重放。
    private suspend fun replaceDependencies(replacements: MutableMap<String, String>) {
        for (op in queue.outstanding()) {
            if (op.dependencies.none { it in replacements }) continue
            check(op.status in setOf("PENDING", "SKIPPED", "RETRYABLE")) { "请先确认依赖操作的回执" }
            val id = newLocalId()
            val deps = op.dependencies.map { replacements[it] ?: it }.distinct()
            queue.update(op.copy(status = "SUPERSEDED"))
            queue.enqueue(op.copy(operationId = id, status = "PENDING", attempts = 0, lastErrorCode = null,
                dependsOnJson = JsonArray(deps.map(::JsonPrimitive)).toString()))
            replacements[op.operationId] = id
        }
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

/** 首轮只同步直属工作区的 TODO 创建。估时、来源、私人安排和执行状态不进信封。 */
internal class AccountTasks(
    private val local: LocalDataSources,
    private val db: KaiXuDatabase,
    private val sync: AccountSync,
    private val source: TaskDataSource,
) : TaskDataSource by source {
    // 账号协议不传递预估，不能沿用底层 Room 数据源的编辑能力。
    override val supportsEstimateUpdates = false

    // v0.1 没有任务更新或删除命令。本人的后续本地编辑不能被拉取覆盖或被旧回执确认。
    private suspend fun writable(id: String?): Boolean = id == null || db.workspaceDao().findById(id)?.let {
        it.ownerUserId == local.actorId && it.status == WorkspaceStatus.ACTIVE
    } == true

    override suspend fun updateTask(value: Task): Boolean = local.writeTransaction {
        val before = db.taskDao().findById(value.id) ?: return@writeTransaction false
        require(before.createdBy == local.actorId && value.createdBy == before.createdBy)
        require(writable(before.workspaceId) && writable(value.workspaceId))
        require(before.workspaceId == value.workspaceId) { "账号任务暂不支持跨工作区移动" }
        db.taskDao().update(value.toEntity(before).copy(syncState = SyncState.LOCAL_ONLY)) == 1
    }

    override suspend fun deleteTaskById(id: String): Boolean = local.writeTransaction {
        val before = db.taskDao().findById(id) ?: return@writeTransaction false
        require(before.createdBy == local.actorId && writable(before.workspaceId))
        source.deleteTaskById(id)
    }

    @OptIn(kotlin.time.ExperimentalTime::class)
    override suspend fun createTask(value: Task): Task {
        val id = value.workspaceId ?: return source.createTask(value.copy(createdBy = local.actorId))
        return local.writeTransaction {
            val space = requireNotNull(db.workspaceDao().findById(id))
            require(space.status == WorkspaceStatus.ACTIVE && sync.allowed(space.toDomain(), "CREATE_TASK"))
            require(value.status == TaskStatus.TODO)
            val task = value.copy(createdBy = local.actorId).toEntity().copy(localRevision = 1, syncState = SyncState.PENDING)
            db.taskDao().insert(task)
            val parent = db.syncDao().outstanding().lastOrNull { it.entityType == "WORKSPACE" && it.entityId == id }
            val payload = buildJsonObject {
                put("title", task.title)
                put("workspaceId", id)
                task.description?.let { put("description", it) }
                put("priority", if (task.priority == TaskPriority.NORMAL) "MEDIUM" else task.priority.name)
                task.deadlineDate?.let { put("deadlineDate", it) }
                task.deadlineAt?.let { put("deadlineAt", Instant.fromEpochMilliseconds(it).toString()) }
            }
            db.syncDao().enqueue(SyncOutboxEntity(
                newLocalId(), workspaceKey(id), "TASK", task.id, "TASK_CREATE", null, task.localRevision,
                payload.toString(), buildJsonArray { parent?.let { add(it.operationId) } }.toString(),
            ))
            task.toDomain()
        }.also { sync.request() }
    }
}
