package com.kaixu.desktop.sync

import com.kaixu.desktop.presentation.ui.workspaces.FeedBinding
import com.kaixu.desktop.presentation.ui.workspaces.FeedKind
import com.sun.jna.platform.win32.Crypt32Util
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.serialization.json.*

internal val windowsProfile = System.getProperty("os.name").startsWith("Windows")

internal fun File.readPrivate(limit: Int): JsonObject {
    require(length() in 1..limit.toLong())
    val bytes = readBytes()
    val plain = if (windowsProfile) Crypt32Util.cryptUnprotectData(bytes) else bytes
    return Json.parseToJsonElement(plain.decodeToString()).jsonObject
}

internal fun File.writePrivate(content: JsonObject, limit: Int, current: () -> Boolean = { true }) {
    val plain = content.toString().encodeToByteArray()
    val bytes = if (windowsProfile) Crypt32Util.cryptProtectData(plain) else plain
    require(bytes.size <= limit)
    Files.createDirectories(parentFile.toPath())
    val tmp = Files.createTempFile(parentFile.toPath(), "private-", ".tmp")
    try {
        Files.write(tmp, bytes)
        check(current())
        Files.move(tmp, toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally { Files.deleteIfExists(tmp) }
}

/** Local consent never expands the server-side :ingest scope. The same account may have many local groups. */
internal data class FeedRule(
    val workspace: String, val account: String, val binding: FeedBinding, val since: OffsetDateTime,
) {
    val id get() = binding.bindingId
    val source get() = binding.sourceId
    val type get() = binding.type
    val target get() = binding.targetId
    val identity get() = listOf(workspace, source, target)
    val watch get() = if (type.retired || type == SourceType.WECHAT && !binding.allMembers)
        ChatWatch(workspace, source, type, account, target, binding.members) else null

    init {
        require(listOf(workspace, source, id).all { UUID.fromString(it).toString() == it })
        require(safeIdentifier(account) && safeIdentifier(target) && binding.name.length in 1..256)
        when (type) {
            SourceType.WECHAT, SourceType.QQ -> {
                require(binding.kinds.isEmpty())
                if (binding.allMembers) require(!type.retired && !binding.ai && binding.members.isEmpty())
                else require(binding.members.size in 1..200 && binding.members.all(::safeIdentifier))
            }
            SourceType.CANVAS -> {
                require(courseId.matches(target) && !binding.allMembers && !binding.ai && binding.members.isEmpty())
                require(binding.kinds.isNotEmpty() && FeedKind.MESSAGE !in binding.kinds)
            }
            else -> error("Unsupported source")
        }
    }

    fun json() = buildJsonObject {
        put("bindingId", id)
        put("workspaceId", workspace)
        put("sourceId", source)
        put("type", type.name)
        put("targetId", target)
        put("account", account)
        put("name", binding.name)
        put("enabled", binding.enabled)
        put("since", since.toString())
        put("ai", binding.ai)
        put("allMembers", binding.allMembers)
        put("members", JsonArray(binding.members.sorted().map(::JsonPrimitive)))
        put("kinds", JsonArray(binding.kinds.map { JsonPrimitive(it.name) }))
    }

    companion object {
        fun parse(data: JsonObject): FeedRule {
            fun field(key: String) = requireNotNull(data.value(key))
            val binding = FeedBinding(field("sourceId"), SourceType.valueOf(field("type")), field("targetId"),
                field("name"), field("bindingId"), field("enabled").toBooleanStrict(),
                data.getValue("members").jsonArray.map { it.jsonPrimitive.content }.toSet(),
                field("allMembers").toBooleanStrict(), field("ai").toBooleanStrict(),
                data.getValue("kinds").jsonArray.map { FeedKind.valueOf(it.jsonPrimitive.content) }.toSet())
            return FeedRule(field("workspaceId"), field("account"), binding, OffsetDateTime.parse(field("since")))
        }

        fun migrate(watch: ChatWatch, name: String?, now: OffsetDateTime) = with(watch) {
            FeedRule(workspaceId, externalAccount, FeedBinding(sourceId, type, groupId,
                name?.takeIf(String::isNotBlank)?.take(256) ?: groupId,
                UUID.nameUUIDFromBytes(key.toByteArray()).toString(), members = senders, ai = !type.retired), now)
        }
    }
}

internal fun checkFrequency(wechat: Int, canvas: Int) {
    require(wechat in listOf(0, 1, 5, 15) && canvas in listOf(0, 5, 15, 30, 60))
}
