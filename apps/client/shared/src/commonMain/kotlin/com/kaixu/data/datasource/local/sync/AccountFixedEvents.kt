@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.AccountSeriesWriter
import com.kaixu.data.datasource.FixedEventDataSource
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.FixedEventEntity
import com.kaixu.data.datasource.local.entity.SyncOutboxEntity
import com.kaixu.data.mapper.toStorage
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.validation.scheduling.FixedEventForm
import kotlinx.serialization.json.*

internal fun FixedEventEntity.eventFields() = buildJsonObject {
    put("title", title)
    put("description", description)
    put("startsAt", timestamp(startsAt))
    put("endsAt", timestamp(endsAt))
    put("reminderOffsetMinutes", reminderOffsetMinutes)
}

/** 只向现有账号 outbox 提交事件命令。系列、例外与工作区可以在首次联网前连续创建。 */
internal class AccountEvents(
    private val local: LocalDataSources,
    private val db: KaiXuDatabase,
    private val sync: AccountSync,
    private val source: FixedEventDataSource,
) : FixedEventDataSource by source, AccountSeriesWriter {
    private val queue = db.syncDao()

    private suspend fun visible(load: suspend () -> List<FixedEvent>) = local.writeTransaction {
        val ids = sync.visibleIds()
        load().filter { it.workspaceId == null || it.workspaceId in ids }
    }

    override suspend fun listEvents() = visible { source.listEvents() }
    override suspend fun findEventById(id: String) = visible { listOfNotNull(source.findEventById(id)) }.singleOrNull()
    override suspend fun listEventsByWorkspace(workspaceId: String) = visible { source.listEventsByWorkspace(workspaceId) }
    override suspend fun listEventsInRange(ownerId: String, start: Long, end: Long) =
        if (ownerId != local.actorId) emptyList()
        else listEvents().filter { it.startsAt < end && it.endsAt > start }
    override suspend fun listOverridesIncludingDeleted() = visible { source.listOverridesIncludingDeleted() }

    private suspend fun <T> write(block: suspend () -> T) =
        local.writeTransaction(block).also { sync.request() }

    private suspend fun writable(row: FixedEventEntity) {
        if (row.workspaceId == null) require(row.createdBy == local.actorId) { "只能操作本人创建的事件。" }
        row.workspaceId?.let { id ->
            val space = local.workspaces.findWorkspaceById(id)
            require(space != null && space.status == WorkspaceStatus.ACTIVE && sync.allowed(space, "UPDATE") &&
                (space.visibility == "SHARED" || row.createdBy == local.actorId)) {
                "所属工作区已归档或不可用。"
            }
        }
        require(row.reminderOffsetMinutes == null || row.reminderOffsetMinutes in 0..FixedEventForm.MAX_REMINDER_MINUTES)
    }

    private suspend fun enqueue(
        id: String, action: String, split: FixedEventEntity? = null, from: String? = null, before: FixedEventEntity? = null,
    ) {
        val row = requireNotNull(queue.event(id))
        writable(row)
        val creating = action == "CREATE"
        val scope = scopeOf(row.workspaceId)
        val events = queue.outstanding().filter { it.scopeKey == scope && it.entityType == "FIXED_EVENT" }
        // 拆分产生的新系列由父序列的 UPDATE 创建，后续离线编辑要等待该操作。
        val splitCreator = events.lastOrNull { it.nextSeriesId() == id }
        val parent = row.seriesId?.let { requireNotNull(queue.event(it)) }
        if (parent != null) {
            writable(parent)
            require(parent.workspaceId == row.workspaceId && parent.repeatWeekdays != null && parent.deletedAt == null) {
                "例外必须保留原系列的所属工作区。"
            }
        }
        val parentWrite = parent?.let { p -> events.lastOrNull { it.entityId == p.id || it.nextSeriesId() == p.id } }
        val prerequisites = listOfNotNull(splitCreator, parentWrite)
        check(prerequisites.none { it.status in terminalErrors }) { "原系列存在未处理的同步冲突，请先刷新。" }
        val payload = buildJsonObject {
            if (action == "DELETE") return@buildJsonObject
            val fields = split ?: row
            if (creating) put("workspaceId", row.workspaceId)
            fields.eventFields().forEach { (key, field) -> put(key, field) }
            if (parent == null) {
                put("repeatWeekdays", fields.repeatWeekdays?.split(',')?.let { days ->
                    JsonArray(days.map { JsonPrimitive(it.toInt()) })
                } ?: JsonNull)
                put("repeatUntil", fields.repeatUntil)
            } else {
                if (creating) {
                    put("seriesId", parent.id)
                    put("seriesVersion", when {
                        parentWrite == null -> requireNotNull(parent.serverVersion)
                        parentWrite.entityId != parent.id -> 1L
                        else -> (parentWrite.baseVersion ?: 0L) + 1L
                    })
                    put("originalDate", requireNotNull(row.originalDate))
                    put("isOverride", true)
                }
                put("isCancelled", row.deletedAt != null)
            }
            if (split != null) {
                put("splitFrom", requireNotNull(from))
                put("nextSeriesId", split.id)
            }
        }
        db.enqueueChange("FIXED_EVENT", id, action, scope,
            if (splitCreator != null) 1L else row.serverVersion, row.localRevision, payload,
            prerequisites = prerequisites, basePayload = before?.eventFields()?.toString())
        queue.merge(row.copy(syncState = SyncState.PENDING))
        if (split != null) queue.merge(split.copy(syncState = SyncState.PENDING))
    }

    override suspend fun createEvent(value: FixedEvent) = write {
        require(!value.isCancelled || value.isOccurrenceOverride)
        val saved = source.createEvent(value.copy(createdBy = local.actorId))
        if (value.isCancelled) check(source.deleteEventById(saved.id))
        enqueue(saved.id, "CREATE")
        saved.copy(isCancelled = value.isCancelled)
    }

    override suspend fun updateEvent(value: FixedEvent) = write {
        val old = source.findEventById(value.id) ?: return@write false
        require(old.workspaceId == value.workspaceId) { "账号事件不能跨工作区移动。" }
        require(old.createdBy == value.createdBy && old.seriesId == value.seriesId &&
            old.originalDate == value.originalDate && !value.isCancelled)
        // 仅本机详情变化时不创建同步命令，也不修改服务端版本或待提交状态。
        if (old.localNotes != value.localNotes && old.copy(localNotes = value.localNotes) == value) {
            val row = requireNotNull(queue.event(value.id))
            writable(row)
            queue.merge(row.copy(localNotes = value.localNotes.toStorage()))
            return@write true
        }
        if (old.isRecurring) requireNoExceptions(old.id)
        val before = queue.event(value.id)?.takeIf { it.singleEvent() }
        check(source.updateEvent(value))
        enqueue(value.id, "UPDATE", before = before)
        true
    }

    override suspend fun deleteEventById(id: String) = write {
        val old = source.findEventById(id) ?: return@write false
        check(source.deleteEventById(id))
        enqueue(id, if (old.isOccurrenceOverride) "UPDATE" else "DELETE")
        true
    }

    private suspend fun requireNoExceptions(seriesId: String, from: String? = null) {
        require(source.listOverridesIncludingDeleted().none {
            it.seriesId == seriesId && (from == null || it.originalDate.orEmpty() >= from)
        }) { "已有改期或取消，未保存修改。请选择仅本次或先处理例外课次。" }
    }

    override suspend fun truncateSeriesUntil(id: String, until: String?) = write {
        requireNoExceptions(id)
        if (!source.truncateSeriesUntil(id, until)) return@write false
        enqueue(id, "UPDATE")
        true
    }

    override suspend fun splitSeries(series: FixedEvent, from: String, until: String, next: FixedEvent) = write {
        require(series.workspaceId == next.workspaceId && series.createdBy == next.createdBy)
        requireNoExceptions(series.id, from)
        check(source.truncateSeriesUntil(series.id, until))
        val saved = source.createEvent(next)
        enqueue(series.id, "UPDATE", requireNotNull(queue.event(saved.id)), from)
        saved
    }
}

internal fun SyncOutboxEntity.nextSeriesId(): String? =
    if (operationType == "FIXED_EVENT_UPDATE")
        Json.parseToJsonElement(payloadJson).jsonObject["nextSeriesId"]?.jsonPrimitive?.content
    else null
