package com.kaixu.android.data

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.data.datasource.remote.ReadTask
import com.kaixu.data.remote.acceptance
import com.kaixu.data.remote.reviewKey
import com.kaixu.domain.model.tasks.*
import java.util.UUID
import kotlinx.serialization.json.*

internal data class Focus(
    val id: String,
    val version: Long,
    val status: String,
    val taskId: String? = null,
    val workSessionId: String? = null,
)
internal data class Device(val id: String, val current: Boolean, val lastUsed: String)

internal sealed interface Action {
    sealed interface Write : Action
    sealed interface TaskWrite : Write { val task: ReadTask }
    sealed interface Remote : Action
    data class Create(val space: String, val title: String) : Write
    data class Complete(override val task: ReadTask, val cancelFuture: Boolean) : TaskWrite
    data class Reopen(override val task: ReadTask) : TaskWrite
    data class Review(val id: String, val version: Long, val taskTitle: String?) : Remote
    data class Paste(val text: String) : Remote
    data object Devices : Remote
    data class Revoke(val device: Device) : Remote
    data class Start(val task: String, val workSessionId: String? = null) : Remote
    data class ChangeFocus(val focus: Focus, val transition: Transition) : Remote
}

internal enum class Transition { PAUSE, RESUME, STOP }

private fun uuid() = UUID.randomUUID().toString()
private fun JsonObject.rows() = getValue("items").jsonArray.map { it.jsonObject }
private fun JsonObject.id(field: String = "id") = UUID.fromString(text(field)).toString()
private fun JsonObject.version() = getValue("version").jsonPrimitive.long

internal suspend fun AccountApi.devices() = call("/devices").rows().map {
    Device(it.id("deviceId"), it.getValue("current").jsonPrimitive.boolean, it.text("lastUsedAt"))
}

internal suspend fun AccountApi.focus(id: String): Focus {
    val row = call("/focus-sessions/$id")
    require(row.id() == id)
    val taskId = row["taskId"]?.jsonPrimitive?.contentOrNull?.let { UUID.fromString(it).toString() }
    val workSessionId = row["workSessionId"]?.jsonPrimitive?.contentOrNull?.let { UUID.fromString(it).toString() }
    return Focus(id, row.version(), row.text("status"), taskId = taskId, workSessionId = workSessionId)
}

/** 只转换现有控件的参数。校验、持久化和待同步操作由共享用例负责。 */
internal suspend fun AccountOverview.submit(action: Action.Write): String? {
    val tasks = graph.taskUseCases
    when (action) {
        is Action.Create -> return tasks.createFromDraft(
            TaskDraft(title = action.title, workspaceId = action.space)
        ).id
        is Action.TaskWrite -> {
            val row = action.task
            if (sources.tasks.planningVersion(row.id)?.second != row.version) throw SyncProblem(409, null)
            when (action) {
                is Action.Complete -> tasks.complete(row.id, policy = if (action.cancelFuture)
                    FutureSessionPolicy.CANCEL_FUTURE else FutureSessionPolicy.KEEP_FUTURE)
                is Action.Reopen -> tasks.reopen(row.id)
            }
        }
    }
    return null
}

internal suspend fun AccountApi.submit(action: Action.Remote): String? {
    val key = uuid()
    when (action) {
        is Action.Review -> {
            val path = "/candidates/${UUID.fromString(action.id)}" +
                if (action.taskTitle == null) ":ignore" else ":accept"
            val body = if (action.taskTitle == null) buildJsonObject { put("candidateVersion", action.version) }
                else acceptance(action.version, "TASK", null, buildJsonObject { put("title", action.taskTitle) })
            call(path, body, key = reviewKey(path, body).toString())
        }
        is Action.Paste -> {
            val candidate = call("/sources:manual-paste", buildJsonObject { put("text", action.text) }, key = key)
            val id = candidate.id()
            require(call("/candidates/$id").id() == id)
        }
        is Action.Revoke -> call("/devices/${action.device.id}", method = "DELETE")
        is Action.Start -> return call("/focus-sessions", buildJsonObject {
            put("taskId", action.task)
            action.workSessionId?.let { put("workSessionId", it) }
            put("targetMinutes", 25)
            put("clientSessionId", key)
        }).id()
        is Action.ChangeFocus -> {
            val path = "/focus-sessions/${action.focus.id}:${action.transition.name.lowercase()}"
            call(path, buildJsonObject {
                if (action.transition != Transition.STOP) put("baseVersion", action.focus.version)
            })
        }
        Action.Devices -> Unit
    }
    return null
}
