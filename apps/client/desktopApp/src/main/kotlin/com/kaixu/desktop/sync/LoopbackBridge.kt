package com.kaixu.desktop.sync

import com.kaixu.data.datasource.local.sync.SyncProblem
import java.io.IOException
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal fun loginPage(url: String, port: Int?): URI {
    if (port == null || port !in 1..65535) throw SyncProblem(503, "SOURCE_NOT_CONFIGURED")
    val expected = URI("http://127.0.0.1:$port/webui/qq_login")
    if (url != expected.toASCIIString()) throw SyncProblem(403, "INVALID_LOGIN_PAGE")
    return expected
}

/** Native POST only. The test constructor varies the port, never the host or scheme. */
internal class LoopbackBridge(
    private val token: String,
    private val webPort: Int?,
    port: Int = 17881,
) : LocalBridge {
    companion object {
        fun configured(): LoopbackBridge? {
            val token = System.getenv("KAIXU_BRIDGE_TOKEN")?.takeIf {
                it.matches(Regex("[A-Za-z0-9_-]{43,128}")) && it.toSet().size >= 12
            }
                ?: return null
            return LoopbackBridge(token, System.getenv("KAIXU_NAPCAT_WEBUI_PORT")?.toIntOrNull())
        }
    }

    private val root = "http://127.0.0.1:$port/v1"
    private val client by lazy {
        HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).proxy(ProxySelector.of(null))
            .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(4)).build()
    }

    private fun post(type: SourceType, action: String, id: String, body: JsonObjectBuilder.() -> Unit): JsonObject {
        require(type == SourceType.QQ || type == SourceType.WECHAT)
        val request = HttpRequest.newBuilder(URI("$root/${type.name}/$action"))
            .header("X-KaiXu-Bridge-Token", token).header("Content-Type", "application/json")
            .timeout(Duration.ofSeconds(if (action == "receive") 90L else if (action == "cancel") 3L else 15L))
            .POST(HttpRequest.BodyPublishers.ofString(buildJsonObject {
                put("requestId", id)
                body()
            }.toString())).build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofString(Charsets.UTF_8))
        val data = runCatching { Json.parseToJsonElement(response.body()).jsonObject }.getOrNull()
        if (response.statusCode() !in 200..299 || data == null) {
            val code = when {
                response.statusCode() == 401 && data?.value("code") == "SOURCE_AUTH_FAILED" &&
                    data.value("state") == "SCAN_REQUIRED" -> "SCAN_REQUIRED"
                response.statusCode() == 401 -> "SOURCE_AUTH_FAILED"
                else -> data?.value("code") ?: "SOURCE_UNAVAILABLE"
            }
            throw SyncProblem(response.statusCode(), code)
        }
        return data
    }

    private suspend fun call(type: SourceType, action: String, body: JsonObjectBuilder.() -> Unit = {}): JsonObject {
        val id = UUID.randomUUID().toString()
        try {
            return runInterruptible(Dispatchers.IO) { post(type, action, id, body) }
        } catch (error: Exception) {
            if (error is CancellationException || error is IOException) {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { post(type, "cancel", id) {} }
                }
            }
            throw error
        }
    }

    override suspend fun status(type: SourceType): String {
        val data = call(type, "status")
        if (data.value("state") != "READY" || data.value("platform") != type.name)
            throw SyncProblem(401, "SOURCE_AUTH_FAILED")
        return data.required("accountId")
    }

    override suspend fun login(): URI {
        if (webPort == null || webPort !in 1..65535) throw SyncProblem(503, "SOURCE_NOT_CONFIGURED")
        val data = call(SourceType.QQ, "login")
        if (data.value("state") != "INTERACTIVE") throw SyncProblem(403, "INVALID_LOGIN_PAGE")
        return loginPage(data.value("loginUrl").orEmpty(), webPort)
    }

    private suspend fun <T> page(
        type: SourceType, account: String, action: String, cursor: String?,
        scope: JsonObjectBuilder.() -> Unit = {}, read: (JsonObject) -> T,
    ): Page<T> {
        val response = call(type, action) {
            put("accountId", account)
            put("limit", 50)
            if (cursor != null) put("cursor", cursor)
            scope()
        }
        val next = if (response.value("hasMore") == "true")
            response.required("nextCursor").also { require(it != cursor) } else null
        return Page(response.getValue("items").jsonArray.map { read(it.jsonObject) }, next)
    }

    override suspend fun groups(type: SourceType, account: String, cursor: String?, query: String) =
        page(type, account, "groups", cursor, {
            if (query.isNotEmpty()) put("query", query)
        }) { Group(it.required("groupId"), it.required("groupName")) }

    override suspend fun members(type: SourceType, account: String, groupId: String, query: String, cursor: String?) =
        page(type, account, "members", cursor, {
            put("groupId", groupId)
            if (query.isNotEmpty()) put("query", query)
        }) {
            GroupMember(it.required("memberId"), it.value("nickname").orEmpty(), it.value("card").orEmpty(),
                it.value("role").orEmpty(), it.value("username").orEmpty(), it.value("remark").orEmpty())
        }

    private fun JsonObjectBuilder.selection(filter: MessageFilter, members: Set<String> = filter.members) {
        put("groupId", filter.groupId)
        put("memberIds", JsonArray(members.map(::JsonPrimitive)))
        put("days", filter.days)
    }

    override suspend fun messages(filter: MessageFilter, cursor: String?): Page<LocalMessage> {
        val config = filter.source.config
        return page(config.type, config.account, "messages", cursor, { selection(filter) }) { item ->
            LocalMessage(item.required("messageId"), item.value("accountId") ?: config.account,
                item.value("groupId") ?: filter.groupId, item.required("senderId"), item.required("senderName"),
                OffsetDateTime.parse(item.required("occurredAt")), item.value("text").orEmpty(),
                item["attachments"]?.jsonArray.orEmpty().map { entry ->
                    val file = entry.jsonObject
                    val state = when (file.value("status")) {
                        "AVAILABLE" -> FileState.AVAILABLE
                        "MISSING" -> FileState.MISSING
                        "EXPIRED" -> FileState.EXPIRED
                        else -> FileState.UNVERIFIED
                    }
                    LocalFile(file.required("sourceAttachmentId"), file.required("fileName"),
                        file.value("sizeBytes")?.toLongOrNull() ?: -1, state, file.value("contentType"))
                })
        }
    }

    override suspend fun receive(filter: MessageFilter, row: LocalMessage, file: LocalFile, auto: Boolean): FileState {
        val config = filter.source.config
        require(filter.contains(row) && file in row.files && safeFileName(file.name))
        if (file.state == FileState.EXPIRED) return FileState.EXPIRED
        val receipt = try {
            call(config.type, "receive") {
                put("accountId", config.account)
                selection(filter, setOf(row.senderId))
                put("messageId", row.id)
                put("sourceAttachmentId", file.id)
                put("allowUiDownload", auto && config.type == SourceType.WECHAT)
            }
        } catch (problem: SyncProblem) {
            return when (problem.code) {
                "FILE_INVALID" -> FileState.INVALID
                "FILE_MISSING" -> FileState.MISSING
                "FILE_EXISTS" -> FileState.EXISTS
                "FILE_AMBIGUOUS" -> FileState.AMBIGUOUS
                "FILE_EXPIRED" -> FileState.EXPIRED
                else -> throw problem
            }
        }
        val bytes = (receipt["sizeBytes"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        val hash = (receipt["sha256"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return if (receipt.value("status") == "VERIFIED" && receipt["fileName"] == JsonPrimitive(file.name) &&
            file.size >= 0 && bytes == file.size && hash?.matches(Regex("[a-fA-F0-9]{64}")) == true)
            FileState.VERIFIED else FileState.INVALID
    }
}

private fun JsonObject.required(name: String) = requireNotNull(value(name)).also { require(it.isNotBlank()) }
