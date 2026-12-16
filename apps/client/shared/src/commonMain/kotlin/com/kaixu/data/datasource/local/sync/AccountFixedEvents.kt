@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.AccountSeriesWriter
import com.kaixu.data.datasource.FixedEventDataSource
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.FixedEventEntity
import com.kaixu.data.datasource.local.entity.SyncOutboxEntity
import com.kaixu.data.datasource.local.entity.newLocalId
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.validation.scheduling.FixedEventForm
import kotlinx.serialization.json.*
import kotlin.time.Instant

/** 只向现有账号 outbox 提交事件命令。系列、例外与工作区可以在首次联网前连续创建。 */
internal class AccountFixedEvents(
    private val local: LocalDataSources,
    private val db: KaiXuDatabase,
    private val sync: AccountSync,
    private val source: FixedEventDataSource,
) : FixedEventDataSource by source, AccountSeriesWriter {
    private val queue = db.syncDao()

    private suspend fun <T> write(block: suspend () -> T) =
        local.writeTransaction(block).also { sync.request() }

    private suspend fun writable(row: FixedEventEntity) {
        require(row.createdBy == local.actorId) { "只能操作本人创建的事件。" }
        row.workspaceId?.let { id ->
            val space = db.workspaceDao().findById(id)
            require(space != null && space.ownerUserId == local.actorId && space.status == WorkspaceStatus.ACTIVE) {
                "所属工作区已归档或不可用。"
            }
        }
        require(row.reminderOffsetMinutes == null || row.reminderOffsetMinutes in 0..FixedEventForm.MAX_REMINDER_MINUTES)
    }

    private suspend fun enqueue(
        id: String, action: String, split: FixedEventEntity? = null, from: String? = null,
    ) {
        val row = requireNotNull(queue.event(id))
        writable(row)
        val scope = row.workspaceId?.let(::workspaceKey) ?: "me"
        val pending = queue.outstanding().filter { it.scopeKey == scope }
        val events = pending.filter { it.entityType == "FIXED_EVENT" }
        val dependencies = mutableSetOf<String>()
        pending.lastOrNull { it.entityType == "WORKSPACE" }?.let { dependencies += it.operationId }

        // nextSeriesId 由父序列 UPDATE 创建，不能把它误作无服务器基线的本机行。
        fun version(entity: FixedEventEntity): Long {
            val op = events.lastOrNull { it.entityId == entity.id || it.nextSeriesId() == entity.id }
                ?: return requireNotNull(entity.serverVersion) { "旧版本本机事件没有服务器基线，请先核对。" }
            check(op.status !in terminalErrors) { "存在未处理的同步冲突，请先刷新。" }
            dependencies += op.operationId
            return if (op.entityId != entity.id) 1L else (op.baseVersion ?: 0L) + 1L
        }

        val creating = action == "CREATE"
        val base = if (creating) null else version(row)
        val parent = row.seriesId?.let { requireNotNull(queue.event(it)) }
        if (parent != null) {
            writable(parent)
            require(parent.workspaceId == row.workspaceId && parent.repeatWeekdays != null && parent.deletedAt == null) {
                "例外必须保留原系列的所属工作区。"
            }
        }
        val payload = buildJsonObject {
            if (action == "DELETE") return@buildJsonObject
            val fields = split ?: row
            if (creating) put("workspaceId", row.workspaceId)
            put("title", fields.title)
            put("description", fields.description)
            put("startsAt", Instant.fromEpochMilliseconds(fields.startsAt).toString())
            put("endsAt", Instant.fromEpochMilliseconds(fields.endsAt).toString())
            put("reminderOffsetMinutes", fields.reminderOffsetMinutes)
            if (parent == null) {
                put("repeatWeekdays", fields.repeatWeekdays?.split(',')?.let { days ->
                    JsonArray(days.map { JsonPrimitive(it.toInt()) })
                } ?: JsonNull)
                put("repeatUntil", fields.repeatUntil)
            } else {
                if (creating) {
                    put("seriesId", parent.id)
                    put("seriesVersion", version(parent))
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
        queue.enqueue(SyncOutboxEntity(
            newLocalId(), scope, "FIXED_EVENT", id, "FIXED_EVENT_$action", base, row.localRevision,
            payload.toString(), JsonArray(dependencies.map(::JsonPrimitive)).toString(),
        ))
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
        if (old.isRecurring) requireNoExceptions(old.id)
        check(source.updateEvent(value))
        enqueue(value.id, "UPDATE")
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
