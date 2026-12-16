package com.kaixu.desktop.sync

import java.net.URLEncoder
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

internal const val DEMO_ACCOUNT = "kaixu-test:demo"
internal val demoScenarios = listOf("ok", "updated", "slow", "unauthorized", "unavailable")

internal enum class SourceType(val label: String, val scopeKey: String) {
    CANVAS("Canvas", "courseIds"), WECHAT("微信", "groupIds"), QQ("QQ", "groupIds"),
    TIMETABLE("课表", "calendarIds")
}

internal data class SourceConfig(
    val type: SourceType,
    val account: String,
    val name: String,
    val range: List<String>,
) {
    val demo get() = account.startsWith("kaixu-test:")
    val scopeKey get() = if (demo) "scenario" else type.scopeKey

    fun valid(allowTest: Boolean): Boolean {
        if (name.isBlank() || name.length > 120 || account.isBlank() || account.length > 256) return false
        if (demo) return allowTest && account == DEMO_ACCOUNT && type == SourceType.CANVAS &&
            range.singleOrNull() in demoScenarios
        return type != SourceType.TIMETABLE && range.isNotEmpty() && range.all { it.isNotBlank() }
    }
}

internal data class Source(
    val id: String,
    val config: SourceConfig,
    val isTest: Boolean,
    val status: String,
    val jobStatus: String,
    val jobId: String?,
    val lastSuccessAt: OffsetDateTime?,
    val lastErrorCode: String?,
    val retryable: Boolean,
    val hasOtherScope: Boolean,
) {
    val running get() = jobStatus == "RUNNING"
    val paused get() = status == "PAUSED"
    val revoked get() = status == "REVOKED"
    val canRetrieve get() = !running && status in setOf("CONNECTED", "ERROR") &&
        (lastErrorCode == null || retryable)
}

internal data class Attachment(val name: String, val type: String?, val bytes: Long?, val sourceId: String?)

internal data class Candidate(
    val id: String,
    val version: Long,
    val sourceId: String,
    val sourceType: String,
    val recordKey: String?,
    val recordId: String?,
    val sourceVersion: String?,
    val title: String,
    val isTest: Boolean,
    val type: String,
    val status: String,
    val occurredAt: OffsetDateTime?,
    val occurredDate: LocalDate?,
    val text: String?,
    val attachments: List<Attachment>,
)

internal data class Page<T>(val items: List<T>, val next: String? = null)
internal enum class SourceAction(val path: String) {
    RETRIEVE("retrieve"), CANCEL("cancel"), PAUSE("pause"), RESUME("resume")
}

/** 只接收展示所需字段。忽略服务端错误正文、凭据、下载地址及任意扩展字段。 */
private fun JsonObject.value(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull
private fun JsonObject.uuid(name: String, alias: String? = null): String =
    UUID.fromString(requireNotNull(value(name) ?: alias?.let { value(it) })).toString()

private fun JsonObject.source(): Source {
    val type = SourceType.valueOf(getValue("sourceType").jsonPrimitive.content)
    val account = requireNotNull(value("externalAccountId"))
    val config = SourceConfig(type, account, requireNotNull(value("displayName")), emptyList())
    val scope = get("scope")?.jsonObject.orEmpty()
    val range = scope[config.scopeKey]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    val jobId = value("jobId")?.let { uuid("jobId") }
    val error = value("lastErrorCode")
    return Source(
        id = uuid("sourceId", "id"), config = config.copy(range = range),
        isTest = value("isTest") == "true" || config.demo, status = requireNotNull(value("status")),
        jobStatus = value("jobStatus") ?: when {
            jobId != null -> "RUNNING"
            error != null -> "FAILED"
            else -> "IDLE"
        },
        jobId = jobId, lastSuccessAt = value("lastSuccessAt")?.let(OffsetDateTime::parse),
        lastErrorCode = error, retryable = value("retryable")?.toBooleanStrictOrNull() ?: (error != "SOURCE_BLOCKED"),
        hasOtherScope = scope.keys.any { it != config.scopeKey },
    )
}

internal fun JsonObject.candidate(sourceId: String): Candidate {
    require(uuid("sourceId") == sourceId)
    val at = value("occurredAt")?.let(OffsetDateTime::parse)
    val date = value("occurredDate")?.let(LocalDate::parse)
    require(at == null || date == null)
    return Candidate(
        id = uuid("candidateId", "id"), version = requireNotNull(value("candidateVersion") ?: value("version")).toLong(),
        sourceId = sourceId, sourceType = requireNotNull(value("sourceType")),
        recordKey = value("sourceRecordKey"), recordId = value("sourceRecordId"), sourceVersion = value("sourceVersion"),
        title = requireNotNull(value("title")), isTest = value("isTest") == "true",
        type = requireNotNull(value("type")), status = requireNotNull(value("status")),
        occurredAt = at, occurredDate = date, text = value("originalText"),
        attachments = get("attachments")?.jsonArray.orEmpty().map { item ->
            with(item.jsonObject) {
                Attachment(requireNotNull(value("fileName")), value("contentType"),
                    value("sizeBytes")?.toLongOrNull(), value("sourceAttachmentId"))
            }
        },
    )
}

internal class SourceRepository(
    val allowTest: Boolean,
    private val isCurrent: () -> Boolean,
    private val send: suspend (String, JsonObject?, String) -> JsonObject,
) {
    // 挂载身份和协程都要核对，覆盖同一账号重新登录以及不响应取消的迟到回包。
    private suspend fun ensureCurrent() {
        currentCoroutineContext().ensureActive()
        if (!isCurrent()) throw CancellationException()
    }

    private suspend fun request(path: String, body: JsonObject? = null, method: String = "GET"): JsonObject {
        ensureCurrent()
        return try {
            send(path, body, method)
        } finally {
            ensureCurrent()
        }
    }

    private suspend fun <T> page(path: String, cursor: String?, parse: (JsonObject) -> T): Page<T> {
        val query = cursor?.let { "&cursor=" + URLEncoder.encode(it, Charsets.UTF_8) }.orEmpty()
        val result = request(path + query)
        val next = if (result.value("hasMore") == "true") {
            requireNotNull(result.value("nextCursor")).also { require(it.isNotBlank() && it != cursor) }
        } else null
        return Page(result.getValue("items").jsonArray.map { parse(it.jsonObject) }, next)
    }

    suspend fun sources(cursor: String?) = page("/sources?limit=20", cursor) { it.source() }

    suspend fun status(id: String) = request("/sources/$id/status").source().also { require(it.id == id) }

    fun enabled(source: Source) = !source.revoked && (!source.isTest ||
        allowTest && source.config.type == SourceType.CANVAS && source.config.account == DEMO_ACCOUNT)

    suspend fun save(config: SourceConfig, previous: Source?): Source {
        require(config.valid(allowTest))
        if (previous != null) {
            require(enabled(previous) && !previous.hasOtherScope)
            require(previous.config.type == config.type && previous.config.account == config.account)
        }
        val body = buildJsonObject {
            if (previous == null) {
                put("sourceType", config.type.name)
                put("externalAccountId", config.account)
            }
            put("displayName", config.name)
            putJsonObject("scope") { put(config.scopeKey, JsonArray(config.range.map(::JsonPrimitive))) }
        }
        val result = if (previous == null) request("/sources", body, "POST")
            else request("/sources/${previous.id}", body, "PATCH")
        return result.source().also { require(previous == null || it.id == previous.id) }
    }

    suspend fun act(source: Source, action: SourceAction): Source {
        require(enabled(source))
        when (action) {
            SourceAction.CANCEL -> require(source.running)
            SourceAction.RETRIEVE -> require(source.canRetrieve)
            SourceAction.RESUME -> require(source.paused)
            SourceAction.PAUSE -> require(!source.paused)
        }
        val body = if (action == SourceAction.CANCEL) buildJsonObject {
            put("jobId", requireNotNull(source.jobId))
        } else null
        val result = request("/sources/${source.id}:${action.path}", body, "POST")
        if (action == SourceAction.CANCEL) require(result.uuid("cancelledJobId") == source.jobId)
        return result.source().also { require(it.id == source.id) }
    }

    suspend fun candidates(id: String, cursor: String?) =
        page("/candidates?sourceId=$id&limit=20", cursor) { it.candidate(id) }

    suspend fun detail(item: Candidate) = request("/candidates/${item.id}").candidate(item.sourceId)
        .also { require(it.id == item.id) }
}
