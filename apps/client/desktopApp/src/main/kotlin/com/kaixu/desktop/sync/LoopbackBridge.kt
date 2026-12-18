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

/** Native POST only. The test constructor varies the port, never the host or scheme. */
internal class LoopbackBridge(
    private val token: String,
    port: Int = 17881,
) : LocalBridge {
    companion object {
        fun configured(): LoopbackBridge? {
            val token = System.getenv("KAIXU_BRIDGE_TOKEN")?.takeIf {
                it.matches(Regex("[A-Za-z0-9_-]{43,128}")) && it.toSet().size >= 12
            }
                ?: return null
            return LoopbackBridge(token)
        }
    }

    private val root = "http://127.0.0.1:$port/v1/WECHAT"
    private val client by lazy {
        HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).proxy(ProxySelector.of(null))
            .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(4)).build()
    }

    private fun post(action: String, id: String, body: JsonObjectBuilder.() -> Unit): JsonObject {
        val request = HttpRequest.newBuilder(URI("$root/$action"))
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
                response.statusCode() == 401 -> "SOURCE_AUTH_FAILED"
                else -> data?.value("code") ?: "SOURCE_UNAVAILABLE"
            }
            throw SyncProblem(response.statusCode(), code)
        }
        return data
    }

    private suspend fun call(action: String, body: JsonObjectBuilder.() -> Unit = {}): JsonObject {
        val id = UUID.randomUUID().toString()
        try {
            return runInterruptible(Dispatchers.IO) { post(action, id, body) }
        } catch (error: Exception) {
            if (error is CancellationException || error is IOException) {
                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { post("cancel", id) {} }
                }
            }
            throw error
        }
    }

    override suspend fun status() = snapshot().account

    override suspend fun snapshot(): BridgeSnapshot {
        val data = call("status")
        if (data.value("state") != "READY" || data.value("platform") != SourceType.WECHAT.name)
            throw SyncProblem(401, "SOURCE_AUTH_FAILED")
        val version = data.value("snapshotVersion")?.also { require(safeIdentifier(it)) }
        return BridgeSnapshot(data.required("accountId"), version)
    }

    private suspend fun <T> page(
        account: String, action: String, cursor: String?,
        scope: JsonObjectBuilder.() -> Unit = {}, read: (JsonObject) -> T,
    ): Page<T> {
        val response = call(action) {
            put("accountId", account)
            put("limit", 50)
            if (cursor != null) put("cursor", cursor)
            scope()
        }
        val next = if (response.value("hasMore") == "true")
            response.required("nextCursor").also { require(it != cursor) } else null
        return Page(response.getValue("items").jsonArray.map { read(it.jsonObject) }, next)
    }

    override suspend fun groups(account: String, cursor: String?, query: String) =
        page(account, "groups", cursor, {
            if (query.isNotEmpty()) put("query", query)
        }) { Group(it.required("groupId"), it.required("groupName")) }

    override suspend fun members(account: String, groupId: String, query: String, cursor: String?) =
        page(account, "members", cursor, {
            put("groupId", groupId)
            if (query.isNotEmpty()) put("query", query)
        }) {
            GroupMember(it.required("memberId"), it.value("nickname").orEmpty(), it.value("card").orEmpty(),
                it.value("role").orEmpty(), it.value("username").orEmpty(), it.value("remark").orEmpty())
        }

    private fun JsonObjectBuilder.selection(filter: MessageFilter, members: Set<String> = filter.members) {
        put("groupId", filter.groupId)
        if (filter.allMembers && members.isEmpty()) put("allMembers", true)
        else put("memberIds", JsonArray(members.map(::JsonPrimitive)))
        put("days", filter.days)
    }

    override suspend fun messages(filter: MessageFilter, cursor: String?): Page<LocalMessage> {
        val config = filter.source.config
        return page(config.account, "messages", cursor, { selection(filter) }) { item ->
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

    override suspend fun receive(filter: MessageFilter, row: LocalMessage, file: LocalFile, auto: Boolean) =
        receiveFile(filter, row, file, auto).state

    override suspend fun receipt(filter: MessageFilter, row: LocalMessage, file: LocalFile) =
        receiveFile(filter, row, file, false)

    private suspend fun receiveFile(filter: MessageFilter, row: LocalMessage, file: LocalFile, auto: Boolean): ReceivedFile {
        val config = filter.source.config
        require(filter.contains(row) && file in row.files && safeFileName(file.name))
        if (file.state == FileState.EXPIRED) return ReceivedFile(FileState.EXPIRED)
        val receipt = try {
            call("receive") {
                put("accountId", config.account)
                selection(filter, setOf(row.senderId))
                put("messageId", row.id)
                put("sourceAttachmentId", file.id)
                put("allowUiDownload", auto)
            }
        } catch (problem: SyncProblem) {
            return ReceivedFile(when (problem.code) {
                "FILE_INVALID" -> FileState.INVALID
                "FILE_MISSING" -> FileState.MISSING
                "FILE_EXISTS" -> FileState.EXISTS
                "FILE_AMBIGUOUS" -> FileState.AMBIGUOUS
                "FILE_EXPIRED" -> FileState.EXPIRED
                else -> throw problem
            })
        }
        val bytes = (receipt["sizeBytes"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        val hash = (receipt["sha256"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return if (receipt.value("status") == "VERIFIED" && receipt["fileName"] == JsonPrimitive(file.name) &&
            file.size >= 0 && bytes == file.size && hash?.matches(Regex("[a-fA-F0-9]{64}")) == true)
            ReceivedFile(FileState.VERIFIED, hash.lowercase()) else ReceivedFile(FileState.INVALID)
    }
}

private fun JsonObject.required(name: String) = requireNotNull(value(name)).also { require(it.isNotBlank()) }
