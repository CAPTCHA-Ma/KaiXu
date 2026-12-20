package com.kaixu.data.mapper

import com.kaixu.data.datasource.local.entity.WorkSessionEntity
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionNotes
import com.kaixu.domain.model.tasks.TaskStep
import kotlinx.serialization.json.*

internal fun WorkSessionEntity.toDomain(): WorkSession = WorkSession(
    localNotes = decodeSessionNotes(localNotes),
    id = id,
    taskId = taskId,
    startsAt = startsAt,
    endsAt = endsAt,
    ownerUserId = ownerUserId,
    stageId = stageId,
    note = note,
    status = status,
    isLocked = isLocked,
    overlapConfirmed = overlapConfirmed,
    detachedAt = detachedAt,
    detachReason = detachReason,
    focusTargetSeconds = focusTargetSeconds,
)

/** 修改时从已存实体复制，保留创建时间与同步元数据。 */
internal fun WorkSession.toEntity(original: WorkSessionEntity? = null): WorkSessionEntity =
    (original ?: WorkSessionEntity(
        id = id,
        taskId = taskId,
        startsAt = startsAt,
        endsAt = endsAt,
        ownerUserId = ownerUserId,
        stageId = stageId,
        note = note,
        status = status,
        isLocked = isLocked,
        overlapConfirmed = overlapConfirmed,
        detachedAt = detachedAt,
        detachReason = detachReason,
        focusTargetSeconds = focusTargetSeconds,
    )).copy(
        localNotes = localNotes.toStorage(),
        id = id,
        taskId = taskId,
        startsAt = startsAt,
        endsAt = endsAt,
        ownerUserId = ownerUserId,
        stageId = stageId,
        note = note,
        status = status,
        isLocked = isLocked,
        overlapConfirmed = overlapConfirmed,
        detachedAt = detachedAt,
        detachReason = detachReason,
        focusTargetSeconds = focusTargetSeconds,
    )

private fun WorkSessionNotes.toStorage(): String? {
    if (steps.isEmpty() && links.isEmpty() && workspaceIds.isEmpty()) return null
    return buildJsonObject {
        put("workspaceIds", Json.encodeToJsonElement(workspaceIds))
        putJsonArray("steps") {
            steps.forEach { step ->
                addJsonObject {
                    put("id", step.id)
                    put("text", step.text)
                    put("done", step.done)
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

private fun decodeSessionNotes(raw: String?): WorkSessionNotes {
    if (raw == null) return WorkSessionNotes()
    val data = Json.parseToJsonElement(raw).jsonObject
    fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
    return WorkSessionNotes(
        workspaceIds = Json.decodeFromJsonElement(data.getValue("workspaceIds")),
        steps = data.getValue("steps").jsonArray.map {
            val step = it.jsonObject
            TaskStep(step.text("id"), step.text("text"), step.getValue("done").jsonPrimitive.boolean)
        },
        links = data.getValue("links").jsonArray.map {
            val link = it.jsonObject
            WorkSessionNotes.Link(link.text("id"), link.text("name"), link.text("content"),
                link.getValue("isLink").jsonPrimitive.boolean)
        },
    )
}
