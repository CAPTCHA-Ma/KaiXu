package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.*
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.*
import com.kaixu.domain.model.resources.*
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import kotlinx.serialization.json.*

internal class AccountEvents(
    private val local: LocalDataSources,
    private val db: KaiXuDatabase,
    private val sync: AccountSync,
    private val source: FixedEventDataSource,
) : FixedEventDataSource by source {
    private suspend fun save(id: String, op: String) {
        val row = requireNotNull(db.syncDao().event(id))
        require(row.createdBy == local.actorId)
        require(row.repeatWeekdays == null && row.seriesId == null) { "账号空间暂不支持重复事件" }
        val payload = buildJsonObject {
            if (op != "DELETE") {
                if (op == "CREATE") put("workspaceId", row.workspaceId)
                put("title", row.title)
                put("description", row.description)
                put("startsAt", timestamp(row.startsAt))
                put("endsAt", timestamp(row.endsAt))
            }
        }
        db.enqueueChange("FIXED_EVENT", id, op, scopeOf(row.workspaceId), row.serverVersion, row.localRevision, payload)
        db.syncDao().merge(row.copy(syncState = SyncState.PENDING))
    }

    override suspend fun createEvent(value: FixedEvent) = local.writeTransaction {
        source.createEvent(value.copy(createdBy = local.actorId)).also { save(it.id, "CREATE") }
    }.also { sync.request() }

    override suspend fun updateEvent(value: FixedEvent) = local.writeTransaction {
        val old = source.findEventById(value.id) ?: return@writeTransaction false
        require(old.workspaceId == value.workspaceId && old.createdBy == value.createdBy)
        source.updateEvent(value).also { if (it) save(value.id, "UPDATE") }
    }.also { if (it) sync.request() }

    override suspend fun deleteEventById(id: String) = local.writeTransaction {
        source.deleteEventById(id).also { if (it) save(id, "DELETE") }
    }.also { if (it) sync.request() }

    override suspend fun truncateSeriesUntil(id: String, until: String?): Boolean =
        error("账号空间暂不支持重复事件")
}

internal class AccountSessions(
    private val local: LocalDataSources,
    private val db: KaiXuDatabase,
    private val sync: AccountSync,
    private val source: WorkSessionDataSource,
) : WorkSessionDataSource by source {
    private suspend fun save(id: String, op: String) {
        val row = requireNotNull(db.syncDao().session(id))
        require(row.ownerUserId == local.actorId)
        val payload = buildJsonObject {
            if (op != "DELETE") {
                if (op == "CREATE") put("taskId", requireNotNull(row.taskId))
                put("startsAt", timestamp(row.startsAt))
                put("endsAt", timestamp(row.endsAt))
                put("note", row.note)
                put("overlapConfirmed", row.overlapConfirmed)
            }
        }
        db.enqueueChange("WORK_SESSION", id, op, "me", row.serverVersion, row.localRevision, payload, row.taskId)
        db.syncDao().merge(row.copy(syncState = SyncState.PENDING))
    }

    override suspend fun createWorkSession(value: WorkSession) = createWorkSessions(listOf(value)).single()

    override suspend fun createWorkSessions(values: List<WorkSession>) = local.writeTransaction {
        source.createWorkSessions(values).also { rows -> rows.forEach { save(it.id, "CREATE") } }
    }.also { sync.request() }

    override suspend fun updateWorkSession(value: WorkSession) = local.writeTransaction {
        val old = source.findWorkSessionById(value.id) ?: return@writeTransaction false
        require(old.taskId == value.taskId) { "账号时段不能更换任务" }
        require(old.status != WorkSessionStatus.CANCELLED || value.status == old.status)
        source.updateWorkSession(value).also {
            if (it && value.status != old.status && value.status == WorkSessionStatus.CANCELLED)
                save(value.id, "DELETE")
            else if (it && (old.startsAt != value.startsAt || old.endsAt != value.endsAt ||
                    old.note != value.note || old.overlapConfirmed != value.overlapConfirmed))
                save(value.id, "UPDATE")
        }
    }.also { if (it) sync.request() }

    override suspend fun deleteWorkSessionById(id: String) = local.writeTransaction {
        val old = source.findWorkSessionById(id) ?: return@writeTransaction false
        source.deleteWorkSessionById(id).also { if (it && old.status != WorkSessionStatus.CANCELLED) save(id, "DELETE") }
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
