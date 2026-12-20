package com.kaixu.data.mapper

import com.kaixu.data.datasource.local.entity.FixedEventEntity
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.FixedEventNotes
import kotlinx.serialization.json.*

internal fun FixedEventEntity.toDomain(): FixedEvent = FixedEvent(
    localNotes = decodeEventNotes(localNotes),
    id = id,
    title = title,
    startsAt = startsAt,
    endsAt = endsAt,
    description = description,
    workspaceId = workspaceId,
    createdBy = createdBy,
    reminderOffsetMinutes = reminderOffsetMinutes,
    repeatWeekdays = repeatWeekdays?.split(',')?.mapNotNull { it.toIntOrNull() }?.toSet(),
    repeatUntil = repeatUntil,
    seriesId = seriesId,
    originalDate = originalDate,
    isOverride = isOverride,
    isCancelled = deletedAt != null,
)

/** 修改时从已存实体复制，保留创建时间与同步元数据。 */
internal fun FixedEvent.toEntity(original: FixedEventEntity? = null): FixedEventEntity =
    (original ?: FixedEventEntity(
        id = id,
        title = title,
        startsAt = startsAt,
        endsAt = endsAt,
        description = description,
        workspaceId = workspaceId,
        createdBy = createdBy,
        reminderOffsetMinutes = reminderOffsetMinutes,
        repeatWeekdays = repeatWeekdays?.toStorage(),
        repeatUntil = repeatUntil,
        seriesId = seriesId,
        originalDate = originalDate,
        isOverride = isOverride,
    )).copy(
        localNotes = localNotes.toStorage(),
        id = id,
        title = title,
        startsAt = startsAt,
        endsAt = endsAt,
        description = description,
        workspaceId = workspaceId,
        createdBy = createdBy,
        reminderOffsetMinutes = reminderOffsetMinutes,
        repeatWeekdays = repeatWeekdays?.toStorage(),
        repeatUntil = repeatUntil,
        seriesId = seriesId,
        originalDate = originalDate,
        isOverride = isOverride,
    )

private fun Set<Int>.toStorage(): String = sorted().joinToString(",")

internal fun FixedEventNotes.toStorage(): String? {
    if (location.isEmpty() && steps.isEmpty() && links.isEmpty()) return null
    return buildJsonObject {
        put("location", location)
        putJsonArray("steps") {
            steps.forEach { step ->
                addJsonObject {
                    put("id", step.id)
                    put("text", step.text)
                    put("completedOn", Json.encodeToJsonElement(step.completedOn))
                }
            }
        }
        putJsonArray("links") {
            links.forEach { link ->
                addJsonObject {
                    put("id", link.id)
                    put("name", link.name)
                    put("content", link.content)
                    put("isLink", link.isLink)
                }
            }
        }
    }.toString()
}

private fun decodeEventNotes(raw: String?): FixedEventNotes {
    if (raw == null) return FixedEventNotes()
    val data = Json.parseToJsonElement(raw).jsonObject
    fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    return FixedEventNotes(
        location = data.text("location"),
        steps = data.getValue("steps").jsonArray.map {
            val step = it.jsonObject
            FixedEventNotes.Step(step.text("id"), step.text("text"),
                Json.decodeFromJsonElement(step.getValue("completedOn")))
        },
        links = data.getValue("links").jsonArray.map {
            val link = it.jsonObject
            FixedEventNotes.Link(link.text("id"), link.text("name"), link.text("content"),
                link.getValue("isLink").jsonPrimitive.boolean)
        },
    )
}
