package com.kaixu.desktop.sync

import com.kaixu.data.datasource.local.sync.SyncProblem
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlinx.serialization.json.*

internal data class Course(val id: String, val name: String)
internal data class Group(val id: String, val name: String) {
    fun matches(query: String) = id.contains(query, ignoreCase = true) || name.contains(query, ignoreCase = true)
}
internal data class GroupMember(val id: String, val nickname: String, val card: String, val role: String,
    val username: String, val remark: String) {
    fun matches(query: String) = listOf(id, nickname, card, username, remark).any { it.contains(query.trim(), ignoreCase = true) }
}

internal val shanghai: ZoneId = ZoneId.of("Asia/Shanghai")

internal data class MessageFilter(
    val source: Source,
    val groupId: String,
    val members: Set<String>,
    val days: Int,
    val until: OffsetDateTime = OffsetDateTime.now(shanghai),
    val allMembers: Boolean = false,
) {
    init {
        require(source.config.local)
        require(groupId == source.config.range.single() && safeIdentifier(groupId))
        require(if (allMembers) members.isEmpty() else members.size in 1..200 && members.all(::safeIdentifier))
        require(members == source.config.memberIds.toSet() && days == source.config.days)
        require(days in 1..90)
    }
    val from = until.minusDays(days.toLong())

    fun contains(row: LocalMessage): Boolean =
        row.account == source.config.account && row.groupId == groupId && safeIdentifier(row.senderId) &&
            (allMembers || row.senderId in members) &&
            !row.at.isBefore(from) && !row.at.isAfter(until) && row.id.isNotBlank()
}

internal data class LocalMessage(
    val id: String,
    val account: String,
    val groupId: String,
    val senderId: String,
    val senderName: String,
    val at: OffsetDateTime,
    val text: String,
    val files: List<LocalFile>,
)

internal data class LocalFile(
    val id: String,
    val name: String,
    val size: Long,
    val state: FileState,
    val contentType: String? = null,
)

internal enum class FileState(val label: String) {
    AVAILABLE("可接收 · 待校验"), MISSING("未缓存"), UNVERIFIED("未验证"), RECEIVING("接收中 · 正在校验"),
    VERIFIED("已接收 · 校验通过"), EXISTS("目录内已有同名文件，请更换目录"),
    AMBIGUOUS("无法唯一匹配同名文件"), EXPIRED("文件已过期"),
    INVALID("大小或摘要校验失败"), BLOCKED("自动下载受限，请手动缓存后重试"),
    FAILED("接收失败，请重试"),
}

/** 严格以本机协议划分能力，接收目录由桥接持有。 */
internal data class BridgeSnapshot(val account: String, val version: String? = null)
internal data class ReceivedFile(val state: FileState, val sha256: String? = null)

internal interface LocalBridge {
    suspend fun status(): String
    suspend fun snapshot(): BridgeSnapshot = BridgeSnapshot(status())
    suspend fun groups(account: String, cursor: String?, query: String = ""): Page<Group>
    suspend fun members(account: String, groupId: String, query: String, cursor: String?): Page<GroupMember>
    suspend fun messages(filter: MessageFilter, cursor: String?): Page<LocalMessage>
    suspend fun receive(filter: MessageFilter, row: LocalMessage, file: LocalFile, auto: Boolean): FileState
    suspend fun receipt(filter: MessageFilter, row: LocalMessage, file: LocalFile) =
        ReceivedFile(receive(filter, row, file, false))
}

private val deviceName = Regex("(?i)(CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|COM[0-9¹²³]|LPT[0-9¹²³])")
private val mime = Regex("[\\w.+-]+/[\\w.+-]+")

internal fun safeIdentifier(value: String) = value.length in 1..256 && value.isNotBlank() &&
    value.none { it.isISOControl() || it == '/' || it == '\\' }

internal fun safeFileName(name: String) = name.length in 1..255 && name.isNotBlank() &&
    name.none { it.isISOControl() || it in "\\/:*?\"<>|" } && name.last() !in ". " &&
    !deviceName.matches(name.substringBefore('.').trimEnd())

/** 构造全新的白名单载荷，禁止透传桥接响应或本机文件信息。 */
internal fun selectedBatch(
    source: Source, filter: MessageFilter, rows: List<LocalMessage>, checked: Map<String, MessageDraft>,
): JsonObject {
    require(!filter.allMembers && source == filter.source && rows.isNotEmpty() && rows.all(filter::contains))
    fun locator(value: String) = safeIdentifier(value) && safeSelectionText(value, identifier = true)
    require(locator(source.config.account) && locator(filter.groupId))
    if (rows.size > 200) throw SyncProblem(413, "SOURCE_LIMIT_EXCEEDED")
    require(rows.map { it.id }.toSet() == checked.keys && rows.size == checked.size)
    val body = buildJsonObject {
        put("confirmed", true)
        put("sourceType", source.config.type.name)
        put("externalAccountId", source.config.account)
        put("groupId", filter.groupId)
        put("days", filter.days)
        putJsonArray("records") {
            for (row in rows) addJsonObject {
                val draft = checked.getValue(row.id)
                require(draft.valid && row.files.size <= 50)
                require(locator(row.id) && locator(row.senderId))
                require(safeIdentifier(row.senderName) && safeSelectionText(row.senderName))
                put("messageId", row.id)
                put("senderId", row.senderId)
                put("senderName", row.senderName)
                put("occurredAt", row.at.atZoneSameInstant(shanghai).toOffsetDateTime()
                    .format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                put("title", draft.title.trim())
                draft.content?.let { put("content", it) }
                putJsonArray("attachments") {
                    for (file in row.files) addJsonObject {
                        require(locator(file.id) && safeFileName(file.name) && safeSelectionText(file.name) && file.size >= 0)
                        require(file.contentType == null || file.contentType.length <= 128 && mime.matches(file.contentType))
                        put("sourceAttachmentId", file.id)
                        put("fileName", file.name)
                        put("sizeBytes", file.size)
                        put("contentType", file.contentType)
                    }
                }
            }
        }
    }
    if (body.toString().toByteArray().size > 2 * 1024 * 1024) throw SyncProblem(413, "SOURCE_LIMIT_EXCEEDED")
    return body
}
