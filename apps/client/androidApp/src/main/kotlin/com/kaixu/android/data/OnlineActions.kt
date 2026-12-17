package com.kaixu.android.data

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.data.datasource.remote.ReadTask
import java.io.IOException
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.serialization.json.*

internal data class Focus(val id: String, val version: Long, val status: String)
internal data class Device(val id: String, val current: Boolean, val lastUsed: String)
internal data class Slot(val id: String, val version: Long, val start: OffsetDateTime, val end: OffsetDateTime)

internal sealed interface Action {
    data class NewProject(val name: String) : Action
    data class Create(val space: String, val title: String) : Action
    data class Edit(val task: ReadTask, val title: String, val date: String?) : Action
    data class Complete(val task: ReadTask, val cancelFuture: Boolean) : Action
    data class Reopen(val task: ReadTask) : Action
    data class Join(val token: String) : Action
    data class Leave(val space: String) : Action
    data class Paste(val text: String) : Action
    data object Devices : Action
    data class Revoke(val device: Device) : Action
    data object Schedule : Action
    data class Shift(val slot: Slot, val minutes: Long) : Action
    data class Start(val task: String) : Action
    data class ChangeFocus(val focus: Focus, val transition: Transition) : Action
}

internal enum class Transition { PAUSE, RESUME, STOP }

private fun uuid() = UUID.randomUUID().toString()
private fun JsonObject.rows() = getValue("items").jsonArray.map { it.jsonObject }
private fun JsonObject.id(field: String = "id") = UUID.fromString(text(field)).toString()
private fun JsonObject.version() = getValue("version").jsonPrimitive.long

internal suspend fun AccountApi.devices() = call("/devices").rows().map {
    Device(it.id("deviceId"), it.getValue("current").jsonPrimitive.boolean, it.text("lastUsedAt"))
}

private suspend fun AccountApi.pages(path: String): List<JsonObject> {
    val rows = mutableListOf<JsonObject>()
    val seen = mutableSetOf<String>()
    var url = "$path?limit=200"
    while (true) {
        val page = call(url)
        rows.addAll(page.rows())
        val cursor = page["nextCursor"]?.jsonPrimitive?.contentOrNull ?: return rows
        require(cursor.isNotEmpty() && seen.add(cursor))
        url = "$path?limit=200&cursor=" + URLEncoder.encode(cursor, "UTF-8")
    }
}

internal suspend fun AccountApi.schedule() = pages("/work-sessions").map {
    Slot(it.id(), it.version(), OffsetDateTime.parse(it.text("startsAt")), OffsetDateTime.parse(it.text("endsAt")))
}

internal suspend fun AccountApi.focus(id: String): Focus {
    val row = call("/focus-sessions/$id")
    require(row.id() == id)
    return Focus(id, row.version(), row.text("status"))
}

/** A new key belongs to one explicit user action, including any authenticated replay. */
internal suspend fun AccountApi.submit(action: Action): String? {
    val key = uuid()
    val created = if (action is Action.Create || action is Action.NewProject) uuid() else null
    try {
        return execute(action, key, created)
    } catch (failure: Exception) {
        if (failure !is IOException && (failure as? SyncProblem)?.status !in 500..599) throw failure
        val expected = when (action) {
            is Action.NewProject, is Action.Create -> created
            is Action.Edit -> action.task.id
            is Action.Complete -> action.task.id
            is Action.Reopen -> action.task.id
            is Action.Shift -> action.slot.id
            else -> throw failure
        }
        // A missing receipt is not proof that a write failed. Never send a second mutation.
        val receipt = try {
            call("/sync/operations/$key")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw failure
        }
        if (receipt.text("status") != "APPLIED" || receipt.id("operationId") != key ||
            receipt.id("entityId") != expected) throw failure
        return created
    }
}

private suspend fun AccountApi.execute(action: Action, key: String, created: String?): String? {
    when (action) {
        is Action.NewProject -> {
            val id = requireNotNull(created)
            val result = call("/workspaces", buildJsonObject {
                put("id", id)
                put("kind", "PROJECT")
                put("name", action.name)
            }, key = key)
            require(result.id() == id)
            return id
        }
        is Action.Create -> {
            val id = requireNotNull(created)
            val result = call("/tasks", buildJsonObject {
                put("id", id)
                put("workspaceId", action.space)
                put("title", action.title.trim())
            }, key = key)
            require(result.id() == id)
            return id
        }
        is Action.Edit -> call("/tasks/${action.task.id}", buildJsonObject {
            put("baseVersion", action.task.version)
            put("title", action.title.trim())
            if (action.date != action.task.deadlineDate) {
                put("deadlineDate", action.date)
                put("deadlineAt", JsonNull)
            }
        }, "PATCH", key)
        is Action.Complete -> call("/tasks/${action.task.id}:complete", buildJsonObject {
            put("baseVersion", action.task.version)
            put("sessionPolicy", if (action.cancelFuture) "CANCEL_FUTURE" else "KEEP_FUTURE")
        }, key = key)
        is Action.Reopen -> call("/tasks/${action.task.id}:reopen", buildJsonObject {
            put("baseVersion", action.task.version)
        }, key = key)
        is Action.Join -> return call("/invitations:accept", buildJsonObject {
            put("token", action.token.trim())
        }, key = key).id()
        is Action.Leave -> {
            val path = "/workspaces/${action.space}"
            val membership = pages("$path/members").single { it.text("userId") == user }
            call("$path:leave?membershipId=${membership.id("membershipId")}", method = "POST", key = key)
        }
        is Action.Paste -> {
            val candidate = call("/sources:manual-paste", buildJsonObject { put("text", action.text) }, key = key)
            val id = candidate.id()
            require(call("/candidates/$id").id() == id)
        }
        is Action.Revoke -> call("/devices/${action.device.id}", method = "DELETE")
        is Action.Shift -> call("/work-sessions/${action.slot.id}", buildJsonObject {
            fun shift(time: OffsetDateTime) = time.plusMinutes(action.minutes)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            put("baseVersion", action.slot.version)
            put("startsAt", shift(action.slot.start))
            put("endsAt", shift(action.slot.end))
        }, "PATCH", key)
        is Action.Start -> return call("/focus-sessions", buildJsonObject {
            put("taskId", action.task)
            put("targetMinutes", 25)
            put("clientSessionId", key)
        }).id()
        is Action.ChangeFocus -> {
            val path = "/focus-sessions/${action.focus.id}:${action.transition.name.lowercase()}"
            call(path, buildJsonObject {
                if (action.transition != Transition.STOP) put("baseVersion", action.focus.version)
            })
        }
        Action.Devices, Action.Schedule -> Unit
    }
    return null
}
