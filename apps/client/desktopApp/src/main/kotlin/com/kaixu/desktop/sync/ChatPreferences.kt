package com.kaixu.desktop.sync

import java.io.File
import java.net.URI
import java.time.OffsetDateTime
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
    val rules: List<FeedRule> = emptyList(),
    val enabledSince: OffsetDateTime? = null,
    val wechatMinutes: Int = 5,
    val canvasMinutes: Int = 15,
) {
    init {
        checkFrequency(wechatMinutes, canvasMinutes)
        require(rules.size <= 200 && rules.distinctBy { it.id }.size == rules.size &&
            rules.distinctBy { it.identity }.size == rules.size)
    }
    val watches get() = rules.filter { it.type.retired || it.binding.enabled }.mapNotNull { it.watch }
    // Legacy single-group editor. The scheduler and the new editor always use rules.
    val bindings get() = rules.mapNotNull { it.watch }.associateBy { it.workspaceId }
    val names get() = rules.associate { it.workspace to it.binding.name }
}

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

    // 拆解无需绑定群聊，复用当前账号的已解密配置。
    suspend fun breakdownClient(expected: ChatProfile): ChatCompletions = lock.withLock {
        val profile = state.value
        require(profile == expected && profile.enabled && secret.isNotBlank())
        active.value?.extractor as? ChatCompletions ?: ChatCompletions(URI(profile.endpoint), profile.model, secret)
    }

    private var writable = !file.exists()
    private val limit = 16 * 1024 * 1024

    suspend fun load() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!file.exists()) return@withLock
            val json = file.readPrivate(limit)
            require(json.value("account") == account)
            val key = json.value("key").orEmpty()
            val migrated = "bindings" !in json
            val rules = if (migrated) {
                val names = json.getValue("names").jsonObject
                parseWatches(json.getValue("watches").jsonArray).map {
                    val journal = directory.resolve("chat-inbox/${it.key}.json")
                    val start = runCatching {
                        // Keep the old consent watermark. Never inspect a retired source remotely.
                        OffsetDateTime.parse(Json.parseToJsonElement(journal.readText()).jsonObject.value("since"))
                    }.getOrNull() ?: clock()
                    FeedRule.migrate(it, names.value(it.workspaceId), start)
                }
            } else json.getValue("bindings").jsonArray.map { FeedRule.parse(it.jsonObject) }
            // Existing accounts may have deliberately excluded some groups from AI.
            // Start the expanded scope at upgrade time, never replay their prior messages.
            val upgraded = "workspaceAi" !in json && rules.any { it.type == SourceType.WECHAT }
            val next = ChatProfile(json.value("enabled") == "true" && key.isNotEmpty(),
                json.value("endpoint").orEmpty(), json.value("model").orEmpty(), key.isNotEmpty(), rules,
                if (upgraded && key.isNotEmpty()) clock() else json.value("enabledSince")?.let(OffsetDateTime::parse),
                json.value("wechatMinutes")?.toInt() ?: 5, json.value("canvasMinutes")?.toInt() ?: 15)
            val config = config(next, key)
            writable = true
            // A retired-only profile must remain byte-for-byte unchanged when opened.
            if (upgraded || migrated && rules.any { !it.type.retired }) save(next, key) else publish(next, key, config)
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
                    hasKey = key.isNotEmpty(), enabledSince = if (enabled &&
                        (!before.enabled || endpoint.trim() != before.endpoint)) clock() else before.enabledSince), key)
            }
        }

    suspend fun edit(current: () -> Boolean, change: (ChatProfile) -> ChatProfile) = withContext(Dispatchers.IO) {
        lock.withLock {
            check(current())
            save(change(state.value), secret, current)
        }
    }

    suspend fun bind(workspaceId: String, watch: ChatWatch?, name: String = "") = edit({ true }) { old ->
        val retained = old.rules.filterNot { it.workspace == workspaceId && it.watch != null }
        require(old.rules.size - retained.size <= 1)
        if (watch == null) old.copy(rules = retained) else {
            require(watch.type == SourceType.WECHAT && workspaceId == watch.workspaceId)
            old.copy(rules = retained + FeedRule.migrate(watch, name, clock()))
        }
    }

    private fun save(next: ChatProfile, key: String, current: () -> Boolean = { true }) {
        check(writable)
        val config = config(next, key)
        file.writePrivate(buildJsonObject {
            put("account", account)
            put("enabled", next.enabled)
            put("workspaceAi", true)
            next.enabledSince?.let { put("enabledSince", it.toString()) }
            put("endpoint", next.endpoint)
            put("model", next.model)
            if (windowsProfile) put("key", key)
            put("wechatMinutes", next.wechatMinutes)
            put("canvasMinutes", next.canvasMinutes)
            put("bindings", JsonArray(next.rules.map { it.json() }))
        }, limit, current)
        publish(next, key, config)
    }

    private fun config(next: ChatProfile, key: String): ChatSettings? {
        if (!next.enabled) {
            val history = next.watches.filter { it.type.retired }
            return if (history.isEmpty()) null else ChatSettings(history, ChatExtractor { _, _, _ -> null })
        }
        if (next.watches.isEmpty()) return null
        if (state.value.copy(rules = next.rules, wechatMinutes = next.wechatMinutes, canvasMinutes = next.canvasMinutes) == next &&
            active.value?.watches == next.watches && key == secret) return active.value
        return ChatSettings(next.watches, ChatCompletions(URI(next.endpoint), next.model, key), next.enabledSince)
    }

    private fun publish(next: ChatProfile, key: String, config: ChatSettings?) {
        secret = key
        active.value = config
        state.value = next
    }
}

internal fun parseWatches(items: JsonArray) = items.map {
    val obj = it.jsonObject
    fun string(field: String) = requireNotNull(obj.value(field))
    ChatWatch(string("workspaceId"), string("sourceId"), SourceType.valueOf(string("sourceType")),
        string("externalAccountId"), string("groupId"),
        obj.getValue("memberIds").jsonArray.map { id -> id.jsonPrimitive.content }.toSet())
}
