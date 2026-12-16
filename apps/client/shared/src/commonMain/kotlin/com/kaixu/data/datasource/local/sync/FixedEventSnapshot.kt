@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.local.dao.SyncDao
import com.kaixu.data.datasource.local.entity.FixedEventEntity
import com.kaixu.data.datasource.local.entity.SyncOutboxEntity
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.validation.scheduling.FixedEventForm
import com.kaixu.domain.validation.scheduling.ShanghaiTime
import kotlinx.serialization.json.*
import kotlin.time.Instant

/** 旧快照没有提醒字段，新快照的显式 null 代表关闭。 */
internal data class EventProjection(val row: FixedEventEntity, val hasReminder: Boolean)

internal fun JsonObject.eventProjection(account: String, scope: String): EventProjection {
    fun millis(key: String) = Instant.parse(string(key)).toEpochMilliseconds()
    fun id(key: String) = get(key)?.takeUnless { it == JsonNull }?.let { uuid(key) }
    fun flag(key: String) = get(key)?.jsonPrimitive?.let { require(!it.isString); it.boolean } ?: false
    val space = id("workspaceId")
    val owner = uuid("ownerUserId")
    require((space?.let(::workspaceKey) ?: "me") == scope && (space != null || owner == account))
    val days = get("repeatWeekdays")?.takeUnless { it == JsonNull }?.jsonArray?.map {
        require(!it.jsonPrimitive.isString)
        it.jsonPrimitive.int
    }?.sorted()
    val reminder = get("reminderOffsetMinutes")?.takeUnless { it == JsonNull }?.jsonPrimitive?.let {
        require(!it.isString && it.int in 0..FixedEventForm.MAX_REMINDER_MINUTES)
        it.int
    }
    val series = id("seriesId")
    val cancelled = flag("isCancelled")
    require(flag("isOverride") == (series != null) && (!cancelled || series != null))
    val updated = millis("updatedAt")
    val row = FixedEventEntity(
        id = uuid("id"), title = string("title"), startsAt = millis("startsAt"), endsAt = millis("endsAt"),
        description = optional("description"), workspaceId = space, createdBy = owner,
        createdAt = millis("createdAt"), updatedAt = updated,
        repeatWeekdays = days?.joinToString(","), repeatUntil = if ("repeatUntil" in this) optional("repeatUntil") else null,
        seriesId = series, originalDate = if ("originalDate" in this) optional("originalDate") else null,
        isOverride = series != null, reminderOffsetMinutes = reminder,
        // 服务端保留显式取消行。映射到 Room 已有占位，展开查询会读取它而普通列表不会。
        deletedAt = updated.takeIf { cancelled }, serverVersion = version("version"), syncState = SyncState.SYNCED,
    )
    return EventProjection(row, "reminderOffsetMinutes" in this)
}

/** 按 ID 分页，父行可能晚于例外到达。完整范围校验成功后再交给 Room。 */
internal fun validateEventSeries(events: Map<String, EventProjection>) {
    val seen = mutableSetOf<Pair<String, String>>()
    for ((row) in events.values) {
        val id = row.seriesId ?: continue
        val parent = requireNotNull(events[id]).row
        val date = requireNotNull(row.originalDate)
        require(parent.workspaceId == row.workspaceId && parent.createdBy == row.createdBy)
        require(date in ShanghaiTime.localDateOf(parent.startsAt)..requireNotNull(parent.repeatUntil))
        require(ShanghaiTime.isoWeekday(date).toString() in requireNotNull(parent.repeatWeekdays).split(','))
        require(seen.add(id to date))
    }
}

internal suspend fun SyncDao.markEvent(op: SyncOutboxEntity, state: SyncState, version: Long?) {
    suspend fun mark(id: String, accepted: Long?) {
        val row = event(id) ?: return
        val later = outstanding().any {
            it.entityType == "FIXED_EVENT" && it.entityId == id && it.operationId != op.operationId
        }
        merge(row.copy(serverVersion = accepted ?: row.serverVersion,
            syncState = if (later && state == SyncState.SYNCED) SyncState.PENDING else state))
    }
    mark(op.entityId, version)
    op.nextSeriesId()?.let { mark(it, version?.let { 1L }) }
}

internal suspend fun SyncDao.mergeEvents(workspaceId: String?, events: List<EventProjection>) {
    val ids = events.mapTo(mutableSetOf()) { it.row.id }
    for (old in scopedEvents(workspaceId)) {
        if (old.syncState == SyncState.SYNCED && old.id !in ids) removeEvent(old.id)
    }
    for ((row, hasReminder) in events) {
        val old = event(row.id)
        if (old != null) {
            require(old.workspaceId == workspaceId && old.createdBy == row.createdBy)
            if (old.syncState != SyncState.SYNCED) continue
            require(requireNotNull(row.serverVersion) >= requireNotNull(old.serverVersion))
        }
        merge(row.copy(localRevision = old?.localRevision ?: 0,
            reminderOffsetMinutes = if (hasReminder) row.reminderOffsetMinutes else old?.reminderOffsetMinutes))
    }
}
