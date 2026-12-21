package com.kaixu.desktop.sync

import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.serialization.json.*

internal data class ChatWatch(
    val workspaceId: String, val sourceId: String, val type: SourceType,
    val externalAccount: String, val groupId: String, val senders: Set<String>,
    val allMembers: Boolean = false,
) {
    init {
        require(UUID.fromString(workspaceId).toString() == workspaceId && UUID.fromString(sourceId).toString() == sourceId)
        require(type.retired || type == SourceType.WECHAT)
        require(safeIdentifier(externalAccount) && safeIdentifier(groupId))
        require(if (allMembers) !type.retired && senders.isEmpty() else senders.size in 1..200 && senders.all(::safeIdentifier))
    }

    fun permits(source: Source): Boolean = source.id == sourceId && source.status == "CONNECTED" &&
        !source.running && !source.isTest && !source.hasOtherScope && source.config.run {
            valid(false) && type == this@ChatWatch.type && account == externalAccount
        }

    // Pin the consent boundary. Changing the account, group or senders starts a new watch.
    val key = digest(listOf(workspaceId, sourceId, type.name, externalAccount, groupId) + senders.sorted())
}

internal class ChatSettings(
    val watches: List<ChatWatch>, val extractor: ChatExtractor, val enabledSince: OffsetDateTime? = null,
) {
    companion object {
        fun configured(account: String, env: (String) -> String? = System::getenv): ChatSettings? {
            if (env("KAIXU_AI_ENABLED") != "true" || env("KAIXU_AI_ACCOUNT") != account) return null
            val key = requireNotNull(env("KAIXU_AI_API_KEY")?.takeIf(String::isNotBlank))
            val watches = parseWatches(Json.parseToJsonElement(requireNotNull(env("KAIXU_AI_WATCHES"))).jsonArray)
            require(watches.isNotEmpty() && watches.distinctBy { it.sourceId }.size == watches.size)
            val extractor = ChatCompletions(URI(requireNotNull(env("KAIXU_AI_ENDPOINT"))),
                requireNotNull(env("KAIXU_AI_MODEL")), key)
            return ChatSettings(watches, extractor)
        }
    }
}

internal fun digest(parts: List<String>): String = java.util.HexFormat.of().formatHex(
    MessageDigest.getInstance("SHA-256").digest(JsonArray(parts.map(::JsonPrimitive)).toString().toByteArray())
)

internal data class HomeSuggestion(
    val id: String, val watch: ChatWatch, val message: LocalMessage, val draft: AgendaDraft,
)

/** One private journal per account and binding. Negative decisions retain only a digest and timestamp. */
internal class ChatInboxStore(private val directory: File, val watch: ChatWatch) {
    private val file = directory.resolve(watch.key + ".json")
    private var entries: Map<String, JsonElement> = emptyMap()
    private var loaded = false

    // 旧绑定仅读取既有日志，不创建、裁剪或重写。
    fun history(): List<HomeSuggestion> {
        require(watch.type.retired)
        if (!file.exists()) return emptyList()
        if (!loaded) readJournal()
        return pending()
    }

    private fun readJournal() {
        entries = Json.parseToJsonElement(file.readText()).jsonObject
        loaded = true
    }

    fun open(now: OffsetDateTime): OffsetDateTime {
        if (!loaded) {
            if (file.exists()) readJournal()
            else {
                replace(mapOf("since" to JsonPrimitive(now.toString())))
                loaded = true
            }
        }
        return OffsetDateTime.parse(entries.getValue("since").jsonPrimitive.content)
    }

    private fun replace(next: Map<String, JsonElement>) {
        Files.createDirectories(directory.toPath())
        val temp = Files.createTempFile(directory.toPath(), "watch-", ".tmp")
        try {
            Files.writeString(temp, JsonObject(next).toString())
            Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            entries = next
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun prune(from: OffsetDateTime) {
        val keep = entries.filter { (key, value) ->
            key == "since" || !OffsetDateTime.parse(
                if (value is JsonObject) value.value("at") else value.jsonPrimitive.content
            ).isBefore(from)
        }
        if (keep.size != entries.size) replace(keep)
    }

    fun seen(id: String) = id in entries
    fun dismiss(id: String, at: OffsetDateTime) = replace(entries + (id to JsonPrimitive(at.toString())))

    fun save(item: HomeSuggestion) {
        val row = item.message
        val value = buildJsonObject {
            put("id", row.id)
            put("senderId", row.senderId)
            put("senderName", row.senderName)
            put("at", row.at.toString())
            put("text", row.text)
            put("kind", item.draft.kind.name)
            put("uncertain", item.draft.needsDateReview)
            put("fields", item.draft.fields(review = false))
            putJsonArray("files") {
                row.files.forEach { file ->
                    addJsonObject {
                        put("id", file.id)
                        put("name", file.name)
                        put("size", file.size)
                        put("state", file.state.name)
                        file.contentType?.let { put("mime", it) }
                    }
                }
            }
        }
        replace(entries + (item.id to value))
    }

    fun pending() = entries.mapNotNull { (id, value) ->
        val obj = value as? JsonObject ?: return@mapNotNull null
        fun field(name: String) = obj.getValue(name).jsonPrimitive.content
        val files = obj.getValue("files").jsonArray.map { element ->
            val f = element.jsonObject
            LocalFile(f.getValue("id").jsonPrimitive.content, f.getValue("name").jsonPrimitive.content,
                f.getValue("size").jsonPrimitive.long, FileState.valueOf(f.getValue("state").jsonPrimitive.content),
                f.value("mime"))
        }
        val row = LocalMessage(field("id"), watch.externalAccount, watch.groupId, field("senderId"),
            field("senderName"), OffsetDateTime.parse(field("at")), field("text"), files)
        val draft = AgendaDraft.parse(AgendaKind.valueOf(field("kind")), obj.getValue("fields").jsonObject,
            field("uncertain").toBooleanStrict())
        HomeSuggestion(id, watch, row, draft.withMessageLocation(row.text))
    }
}
