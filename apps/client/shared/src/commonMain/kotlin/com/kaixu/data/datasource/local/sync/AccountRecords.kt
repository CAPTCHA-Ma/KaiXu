package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.*
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.*
import com.kaixu.domain.model.resources.*
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.syncedStageIds
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.requirePlannableTaskContext
import kotlinx.serialization.json.*

internal class AccountSessions(
    private val local: LocalDataSources,
    private val db: KaiXuDatabase,
    private val sync: AccountSync,
    private val source: WorkSessionDataSource,
) : WorkSessionDataSource {
    override suspend fun listWorkSessions() = source.listWorkSessions().filter { it.ownerUserId == local.actorId }

    override suspend fun findWorkSessionById(id: String) =
        source.findWorkSessionById(id)?.takeIf { it.ownerUserId == local.actorId }

    override suspend fun listWorkSessionsByTask(taskId: String) =
        source.listWorkSessionsByOwnerAndTask(local.actorId, taskId)

    override suspend fun listWorkSessionsByOwnerAndTask(ownerId: String, taskId: String) =
        if (ownerId == local.actorId) listWorkSessionsByTask(taskId) else emptyList()

    override suspend fun listWorkSessionsByOwnerAndTasks(ownerId: String, taskIds: Set<String>) =
        if (ownerId == local.actorId) source.listWorkSessionsByOwnerAndTasks(ownerId, taskIds) else emptyList()

    override suspend fun listWorkSessionsInRange(ownerId: String, start: Long, end: Long) =
        if (ownerId == local.actorId) source.listWorkSessionsInRange(ownerId, start, end) else emptyList()

    private suspend fun save(
        id: String,
        op: String,
        action: String? = null,
        before: WorkSession? = null,
        after: WorkSession? = null,
    ) {
        val row = requireNotNull(db.syncDao().session(id))
        require(row.ownerUserId == local.actorId)
        val stageIds = (after ?: source.findWorkSessionById(id))?.syncedStageIds().orEmpty()
        val payload = buildJsonObject {
            if (action != null) put("action", action)
            else if (op != "DELETE") {
                if (op == "CREATE") {
                    put("taskId", requireNotNull(row.taskId))
                    if (stageIds.isNotEmpty()) put("stageIds", JsonArray(stageIds.map(::JsonPrimitive)))
                }
                // 只提交相对于本次基线的差异。显式 null 清空备注，省略字段则保留账号内容。
                val moved = before == null || row.startsAt != before.startsAt || row.endsAt != before.endsAt
                if (moved) {
                    put("startsAt", timestamp(row.startsAt))
                    put("endsAt", timestamp(row.endsAt))
                }
                if (before == null || before.note != row.note) put("note", row.note)
                if (op == "UPDATE" && (before == null || before.syncedStageIds() != stageIds)) {
                    put("stageIds", JsonArray(stageIds.map(::JsonPrimitive)))
                }
                if (before?.isLocked != row.isLocked) put("isLocked", row.isLocked)
                if (moved || before?.overlapConfirmed != row.overlapConfirmed) put("overlapConfirmed", row.overlapConfirmed)
            }
        }
        db.enqueueChange("WORK_SESSION", id, op, "me", row.serverVersion, row.localRevision, payload, row.taskId)
        db.syncDao().merge(row.copy(syncState = SyncState.PENDING))
    }

    override suspend fun createWorkSession(value: WorkSession) = createWorkSessions(listOf(value)).single()

    override suspend fun createWorkSessions(values: List<WorkSession>) = local.writeTransaction {
        require(values.all { it.ownerUserId == local.actorId && it.status == WorkSessionStatus.PLANNED })
        for (taskId in values.map { requireNotNull(it.taskId) }.distinct()) {
            requirePlannableTaskContext(local.actorId, taskId, local.tasks::findTaskById, local.workspaces::findWorkspaceById)
        }
        source.createWorkSessions(values).also { rows -> rows.forEach { save(it.id, "CREATE", after = it) } }
    }.also { sync.request() }

    override suspend fun updateWorkSession(value: WorkSession) = local.writeTransaction {
        val old = source.findWorkSessionById(value.id) ?: return@writeTransaction false
        require(old.taskId != null && old.taskId == value.taskId) { "脱链时段仅可查看或删除，账号时段不能更换任务" }
        require(old.ownerUserId == local.actorId && value.ownerUserId == local.actorId)
        val changed = old.startsAt != value.startsAt || old.endsAt != value.endsAt ||
            old.note != value.note || old.overlapConfirmed != value.overlapConfirmed ||
            old.isLocked != value.isLocked || old.syncedStageIds() != value.syncedStageIds()
        require(old.status == WorkSessionStatus.PLANNED || (!changed && old.status == value.status))
        source.updateWorkSession(value).also { updated ->
            if (updated && changed) save(value.id, "UPDATE", before = old, after = value)
            if (updated && value.status != old.status) when (value.status) {
                WorkSessionStatus.COMPLETED -> save(value.id, "UPDATE", "COMPLETE")
                WorkSessionStatus.CANCELLED -> save(value.id, "DELETE") // 兼容旧协议的取消命令
                WorkSessionStatus.PLANNED -> error("已结束的时段不能重新开启")
            }
        }
    }.also { if (it) sync.request() }

    override suspend fun deleteWorkSessionById(id: String) = local.writeTransaction {
        val old = source.findWorkSessionById(id) ?: return@writeTransaction false
        require(old.ownerUserId == local.actorId)
        old.taskId?.let { db.requireCompletionSettled(it, id) }
        // 被撤权前尚未上传的草稿没有服务端版本，删除本机历史即可。
        val localHistory = old.taskId == null && db.syncDao().session(id)?.serverVersion == null &&
            db.syncDao().sessionChanges(id).isEmpty()
        source.deleteWorkSessionById(id).also { if (it && !localHistory) save(id, "UPDATE", "REMOVE") }
    }.also { if (it) sync.request() }
}

internal class AccountResources(
    private val local: LocalDataSources,
    private val db: KaiXuDatabase,
    private val sync: AccountSync,
    private val source: ResourceDataSource,
) : ResourceDataSource by source {
    private suspend fun visible(row: Resource): Resource? {
        val space = db.workspaceDao().findById(row.workspaceId) ?: return null
        val confirmed = sync.resourceScopes.value[space.id]
        if (confirmed != null) {
            if (row.id in confirmed.records) return row
            return row.takeIf { it.createdBy == local.actorId && db.syncDao().resource(it.id)?.serverVersion == null }
        }
        if (space.visibility != "PERSONAL" || space.ownerUserId != local.actorId || row.kind == ResourceKind.FILE)
            return null
        // 尚未上传的本人草稿仍可编辑。已同步的私人缓存只读名称、说明等元数据。
        return if (space.serverVersion == null) row else row.copy(url = null, textContent = null)
    }

    override suspend fun listResourcesByWorkspace(workspaceId: String) = local.writeTransaction {
        source.listResourcesByWorkspace(workspaceId).mapNotNull { visible(it) }
    }

    override suspend fun findResourceById(id: String) = local.writeTransaction {
        source.findResourceById(id)?.let { visible(it) }
    }

    override suspend fun linkedResourceIds(taskId: String): Set<String> = local.writeTransaction {
        val scope = sync.resourceScopes.value.values.firstOrNull { taskId in it.taskTitles }
        if (scope == null) emptySet() else source.linkedResourceIds(taskId).filterTo(mutableSetOf()) {
            taskId in scope.records[it]?.linkedTaskIds.orEmpty()
        }
    }

    override suspend fun linkedTaskTitles(resourceId: String): List<String> = local.writeTransaction {
        val scope = sync.resourceScopes.value.values.firstOrNull { resourceId in it.records }
        if (scope == null) emptyList() else scope.records.getValue(resourceId).linkedTaskIds
            .mapNotNull(scope.taskTitles::get).sorted()
    }

    override suspend fun replaceTaskLinks(taskId: String, resourceIds: Set<String>): Unit =
        error("账号资料关联需通过服务端更新。")

    private suspend fun requireWritable(id: String) {
        val space = requireNotNull(db.workspaceDao().findById(id))
        require(space.status == WorkspaceStatus.ACTIVE)
        require(sync.resourceScopes.value[id]?.writable == true ||
            space.serverVersion == null && space.visibility == "PERSONAL" && space.ownerUserId == local.actorId) {
            "请联网确认工作区权限。"
        }
    }

    override suspend fun registerFile(workspaceId: String, id: String, file: ResourceFile): Resource =
        error("本地文件不自动上传")

    private suspend fun save(row: ResourceEntity, op: String): Resource {
        requireWritable(row.workspaceId)
        require(row.name.isNotBlank() && row.name.length <= 200)
        require(when (row.kind) {
            ResourceKind.LINK -> row.url?.let(::isResourceHttpUrl) == true && row.textContent == null
            ResourceKind.TEXT -> !row.textContent.isNullOrBlank() && row.url == null
            ResourceKind.FILE -> false
        }) { "请检查资料类型、正文或链接" }
        val payload = buildJsonObject {
            if (op == "CREATE") {
                put("workspaceId", row.workspaceId)
                put("kind", row.kind.name)
            }
            put("name", row.name)
            put("description", row.description)
            row.url?.let { put("url", it) }
            row.textContent?.let { put("textContent", it) }
        }
        db.enqueueChange("RESOURCE", row.id, op, workspaceKey(row.workspaceId), row.serverVersion, row.localRevision, payload)
        db.syncDao().merge(row.copy(syncState = SyncState.PENDING))
        return requireNotNull(source.findResourceById(row.id))
    }

    override suspend fun createResource(workspaceId: String, name: String, description: String?,
        kind: ResourceKind, url: String?, textContent: String?) = local.writeTransaction {
        save(ResourceEntity(workspaceId = workspaceId, createdBy = local.actorId, name = name.trim(),
            description = description, kind = kind, url = url, textContent = textContent, localRevision = 1), "CREATE")
    }.also { sync.request() }

    override suspend fun deleteResource(id: String, expectedRevision: Long) = local.writeTransaction {
        val old = requireNotNull(db.resourceDao().findById(id))
        require(old.localRevision == expectedRevision)
        requireWritable(old.workspaceId)
        val confirmed = sync.resourceScopes.value[old.workspaceId]?.records?.get(id)
        check(confirmed?.hasUnresolvedLinks != true && confirmed?.linkedTaskIds.isNullOrEmpty() &&
            db.resourceDao().linkedTaskTitles(id).isEmpty()) { "仍有任务引用此资料，请先解除关联。" }
        val revision = expectedRevision + 1
        db.enqueueChange("RESOURCE", id, "DELETE", workspaceKey(old.workspaceId), old.serverVersion,
            revision, buildJsonObject {})
        db.syncDao().merge(old.copy(deletedAt = currentTimeMillis(), localRevision = revision, syncState = SyncState.PENDING))
    }.also { sync.request() }

    override suspend fun updateResource(id: String, name: String, description: String?, kind: ResourceKind,
        url: String?, textContent: String?, expectedRevision: Long) = local.writeTransaction {
        val old = requireNotNull(db.resourceDao().findById(id))
        require(old.kind == kind && old.localRevision == expectedRevision) { "资料已变化，请重新打开" }
        save(old.copy(name = name.trim(), description = description, url = url, textContent = textContent,
            updatedAt = currentTimeMillis(), updatedBy = local.actorId, localRevision = expectedRevision + 1), "UPDATE")
    }.also { sync.request() }
}
