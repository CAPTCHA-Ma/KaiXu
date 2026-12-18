package com.kaixu.desktop.sync

import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.net.URI
import java.time.OffsetDateTime
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal data class ChatProfile(
    val enabled: Boolean = false,
    val endpoint: String = "",
    val model: String = "",
    val hasKey: Boolean = false,
    val bindings: Map<String, ChatWatch> = emptyMap(),
    val names: Map<String, String> = emptyMap(),
    val enabledSince: OffsetDateTime? = null,
)

/** The API key never enters observable UI state. A different endpoint must supply its own key. */
internal class ChatPreferences(
    private val directory: File, private val account: String,
    private val clock: () -> OffsetDateTime = { OffsetDateTime.now(shanghai) },
) {
    private val file = directory.resolve("ai-settings.dat")
    private val lock = Mutex()
    private val state = MutableStateFlow(ChatProfile())
    val profile = state.asStateFlow()
    private val active = MutableStateFlow<ChatSettings?>(null)
    val settings = active.asStateFlow()
    private var secret = ""
    private val windows = System.getProperty("os.name").startsWith("Windows")

    suspend fun load() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (file.exists()) {
                val raw = file.readBytes()
                val json = Json.parseToJsonElement((if (windows) Crypt32Util.cryptUnprotectData(raw) else raw)
                    .decodeToString()).jsonObject
                require(json.value("account") == account)
                val key = json.value("key").orEmpty()
                val watches = parseWatches(json.getValue("watches").jsonArray)
                val names = json.getValue("names").jsonObject.mapValues { it.value.jsonPrimitive.content }
                applyProfile(ChatProfile(json.value("enabled") == "true" && key.isNotEmpty(),
                    json.value("endpoint").orEmpty(), json.value("model").orEmpty(), key.isNotEmpty(),
                    watches.associateBy { it.workspaceId }, names,
                    json.value("enabledSince")?.let(OffsetDateTime::parse)), key)
            } else if (System.getenv("KAIXU_AI_ACCOUNT") == account) {
                val env = ChatSettings.configured(account) ?: return@withLock
                applyProfile(ChatProfile(true, System.getenv("KAIXU_AI_ENDPOINT"), System.getenv("KAIXU_AI_MODEL"),
                    true, env.watches.associateBy { it.workspaceId }), System.getenv("KAIXU_AI_API_KEY"))
            }
        }
    }

    suspend fun configure(enabled: Boolean, endpoint: String, model: String, newKey: String) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val before = state.value
                val key = newKey.trim().ifEmpty { if (endpoint.trim() == before.endpoint) secret else "" }
                require(key.none(Char::isWhitespace))
                if (key.isNotEmpty() || enabled) ChatCompletions(URI(endpoint.trim()), model.trim(), key)
                save(before.copy(enabled = enabled, endpoint = endpoint.trim(), model = model.trim(),
                    hasKey = key.isNotEmpty(),
                    enabledSince = if (enabled && !before.enabled) clock() else before.enabledSince), key)
            }
        }

    suspend fun bind(workspaceId: String, watch: ChatWatch?, name: String = "") = withContext(Dispatchers.IO) {
        lock.withLock {
            val old = state.value
            val bindings = old.bindings.toMutableMap()
            val names = old.names.toMutableMap()
            if (watch == null) {
                bindings.remove(workspaceId)
                names.remove(workspaceId)
            } else {
                require(watch.type == SourceType.WECHAT && workspaceId == watch.workspaceId && bindings.values.none {
                    it.workspaceId != workspaceId && it.sourceId == watch.sourceId
                })
                bindings[workspaceId] = watch
                names[workspaceId] = name
            }
            save(old.copy(bindings = bindings, names = names), secret)
        }
    }

    private fun save(next: ChatProfile, key: String) {
        val bytes = buildJsonObject {
            put("account", account)
            put("enabled", next.enabled)
            next.enabledSince?.let { put("enabledSince", it.toString()) }
            put("endpoint", next.endpoint)
            put("model", next.model)
            if (windows) put("key", key)
            putJsonObject("names") { next.names.forEach { (id, name) -> put(id, name) } }
            putJsonArray("watches") {
                next.bindings.values.forEach { w ->
                    addJsonObject {
                        put("workspaceId", w.workspaceId)
                        put("sourceId", w.sourceId)
                        put("sourceType", w.type.name)
                        put("externalAccountId", w.externalAccount)
                        put("groupId", w.groupId)
                        put("memberIds", JsonArray(w.senders.sorted().map(::JsonPrimitive)))
                    }
                }
            }
        }.toString().encodeToByteArray()
        val data = if (windows) Crypt32Util.cryptProtectData(bytes) else bytes
        Files.createDirectories(directory.toPath())
        val tmp = Files.createTempFile(directory.toPath(), "ai-", ".tmp")
        try {
            Files.write(tmp, data)
            Files.move(tmp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { Files.deleteIfExists(tmp) }
        applyProfile(next, key)
    }

    private fun applyProfile(next: ChatProfile, key: String) {
        val config = if (next.enabled && next.bindings.isNotEmpty())
            ChatSettings(next.bindings.values.toList(), ChatCompletions(URI(next.endpoint), next.model, key),
                next.enabledSince)
        else null
        secret = key
        state.value = next
        active.value = config
    }
}

internal fun parseWatches(items: JsonArray) = items.map {
    val obj = it.jsonObject
    fun string(field: String) = requireNotNull(obj.value(field))
    ChatWatch(string("workspaceId"), string("sourceId"), SourceType.valueOf(string("sourceType")),
        string("externalAccountId"), string("groupId"),
        obj.getValue("memberIds").jsonArray.map { id -> id.jsonPrimitive.content }.toSet())
}
