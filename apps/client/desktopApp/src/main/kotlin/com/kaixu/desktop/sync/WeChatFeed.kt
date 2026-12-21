package com.kaixu.desktop.sync

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.presentation.ui.workspaces.*
import com.kaixu.domain.validation.tasks.TaskTitle
import java.time.OffsetDateTime

internal fun FeedRule.filter(source: Source, until: OffsetDateTime, days: Int): MessageFilter {
    source.checkFeed(SourceType.WECHAT, account)
    require(type == SourceType.WECHAT && this.source == source.id && source.status == "CONNECTED")
    // A projection for loopback reads only. Never PATCH a shared source to switch groups.
    val local = source.copy(config = source.config.copy(range = listOf(target),
        memberIds = binding.members.sorted(), days = days))
    return MessageFilter(local, target, binding.members, days, until, binding.allMembers)
}

internal suspend fun SourceRepository.readMessages(
    filter: MessageFilter, since: OffsetDateTime, active: () -> Boolean,
): List<LocalMessage> {
    suspend fun scan(): List<LocalMessage> {
        val cursors = mutableSetOf<String?>()
        val messages = linkedMapOf<String, LocalMessage>()
        var cursor: String? = null
        var size = 0L
        do {
            check(active() && cursors.add(cursor) && cursors.size <= 400)
            val page = local { messages(filter, cursor) }
            for (row in page.items) {
                if (!filter.contains(row) || row.at.isBefore(since)) continue
                require(safeIdentifier(row.id) && row.files.size <= 50)
                size += row.text.length + row.files.size * 600
                require(size <= 4_000_000 && messages.size < 20_000)
                messages.putIfAbsent(row.id, row)
            }
            // The bridge orders by occurredAt descending. Include ties at the consent boundary.
            cursor = if (page.items.lastOrNull()?.at?.isBefore(since) == true) null else page.next
        } while (cursor != null)
        return messages.values.toList().asReversed()
    }
    return try { scan() } catch (error: SyncProblem) {
        if (error.status != 400 || filter.allMembers) throw error
        scan()
    }
}

internal fun FeedRule.messageEntryId(messageId: String) = digest(listOf(id, messageId))

internal fun FeedRule.messageRecord(row: LocalMessage): FeedRecord {
    val files = row.files.mapNotNull { file ->
        if (!safeIdentifier(file.id) || !safeFileName(file.name) || !safeSelectionText(file.name) ||
            row.files.count { it.id == file.id } != 1) return@mapNotNull null
        FeedAttachment(file.id, file.name, file.size, file.size >= 0 && file.state != FileState.EXPIRED,
            file.state.label)
    }
    val key = messageEntryId(row.id)
    val item = FeedEntry(key, id, FeedKind.MESSAGE, row.senderName, row.text.take(100_000).displayLines(),
        row.at.toInstant().toEpochMilli(), attachments = files, version = key)
    return FeedRecord(item.withMessageTitle(), row.id, row.senderId)
}

private val rawSenderLine = Regex("""^wxid_[a-zA-Z0-9_-]+:\r?\n""")

/** Older journals kept the display name in title. Preserve the message identity and the full cleaned body. */
internal fun FeedEntry.withMessageTitle(): FeedEntry {
    val cleaned = body.replaceFirst(rawSenderLine, "")
    val first = cleaned.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
    val summary = (first ?: attachments.firstOrNull()?.name ?: "群消息")
        .take(TaskTitle.MAX_LENGTH).dropLastWhile { it.isHighSurrogate() }.trimEnd()
    return copy(title = summary.ifBlank { "群消息" }, body = cleaned,
        senderName = title.takeIf { safeIdentifier(it) && safeSelectionText(it) } ?: "群成员")
}
