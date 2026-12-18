package com.kaixu.desktop.sync

import com.kaixu.desktop.presentation.ui.workspaces.*
import java.io.File
import kotlinx.serialization.json.*

internal data class FeedRecord(
    val entry: FeedEntry, val messageId: String? = null, val sender: String? = null,
    val receipts: Map<String, String> = emptyMap(),
)

/** Keep compact version tombstones even for ignored and evicted content. A new version may become unread. */
internal data class FeedJournal(
    val checkedAt: Long? = null,
    val versions: Map<String, String> = emptyMap(),
    val records: Map<String, FeedRecord> = emptyMap(),
) {
    fun merge(rows: Collection<FeedRecord>, at: Long, silent: Boolean): FeedJournal {
        val seen = versions.toMutableMap()
        val next = records.toMutableMap()
        for (row in rows) {
            val item = row.entry
            val version = requireNotNull(item.version)
            val before = seen.put(item.id, version)
            if (before == version) continue
            next.remove(item.id)
            next[item.id] = row.copy(entry = item.copy(unread = !silent, updated = before != null))
        }
        // Never silently forget a watermark and announce old history again.
        require(seen.size <= 50_000)
        var budget = 2_000_000
        val retained = next.values.toList().asReversed().take(500).takeWhile {
            budget -= it.entry.body.length + it.entry.title.length + it.entry.senderName.orEmpty().length +
                it.entry.attachments.size * 600
            budget >= 0
        }.asReversed().associateBy { it.entry.id }
        return FeedJournal(at, seen, retained)
    }

    fun mark(id: String, action: FeedMark): FeedJournal {
        val record = records.getValue(id)
        val label = when (action) {
            FeedMark.TASK -> "已转为任务"
            FeedMark.EVENT -> "已转为固定事件"
            FeedMark.READ -> record.entry.result
            FeedMark.IGNORE -> return copy(records = records - id)
        }
        return copy(records = records + (id to record.copy(entry = record.entry.copy(unread = false, result = label))))
    }
}

private const val LIMIT = 24 * 1024 * 1024

/** Each file belongs to one account and one binding. A changed filter starts a different consent epoch. */
internal class FeedStore(private val directory: File, private val owner: String) {
    private fun file(rule: FeedRule) = directory.resolve("${rule.id}.dat")
    private fun key(rule: FeedRule) = with(rule.binding) {
        digest(rule.identity + listOf(owner, rule.account, rule.id, rule.since.toString(), type.name,
            allMembers.toString(), ai.toString()) + members.sorted() + kinds.map { it.name }.sorted())
    }

    fun read(rule: FeedRule): FeedJournal {
        val file = file(rule)
        if (!file.exists()) return FeedJournal()
        val data = file.readPrivate(LIMIT)
        if (data.value("key") != key(rule)) return FeedJournal()
        val versions = data.getValue("versions").jsonObject.mapValues { it.value.jsonPrimitive.content }
        val rows = data.getValue("rows").jsonArray.map { raw ->
            val obj = raw.jsonObject
            val files = obj.getValue("files").jsonArray.map {
                val f = it.jsonObject
                FeedAttachment(f.required("id"), f.required("name"), f.value("bytes")?.toLong(),
                    f.required("available").toBooleanStrict(), f.value("status"))
            }
            val id = obj.required("id")
            val entry = FeedEntry(id, rule.id, FeedKind.valueOf(obj.required("kind")), obj.required("title"),
                obj.required("body"), obj.value("at")?.toLong(), obj.required("unread").toBooleanStrict(),
                obj.required("updated").toBooleanStrict(), obj.value("deadline")?.toLong(), files,
                obj.value("result"), versions.getValue(id), obj.value("senderName"))
            val legacy = rule.type == SourceType.WECHAT && entry.kind == FeedKind.MESSAGE && entry.senderName == null
            FeedRecord(if (legacy) entry.withMessageTitle() else entry, obj.value("message"), obj.value("sender"),
                obj.getValue("receipts").jsonObject.mapValues { it.value.jsonPrimitive.content })
        }
        require(versions.size <= 50_000 && rows.size <= 500)
        return FeedJournal(data.value("checked")?.toLong(), versions, rows.associateBy { it.entry.id })
    }

    fun write(rule: FeedRule, journal: FeedJournal, current: () -> Boolean) {
        file(rule).writePrivate(buildJsonObject {
            put("key", key(rule))
            journal.checkedAt?.let { put("checked", it) }
            put("versions", JsonObject(journal.versions.mapValues { JsonPrimitive(it.value) }))
            putJsonArray("rows") {
                for ((id, record) in journal.records) addJsonObject {
                    val row = record.entry
                    put("id", id)
                    put("kind", row.kind.name)
                    put("title", row.title)
                    row.senderName?.let { put("senderName", it) }
                    put("body", row.body)
                    row.at?.let { put("at", it) }
                    put("unread", row.unread)
                    put("updated", row.updated)
                    row.deadlineAt?.let { put("deadline", it) }
                    row.result?.let { put("result", it) }
                    record.messageId?.let { put("message", it) }
                    record.sender?.let { put("sender", it) }
                    put("receipts", JsonObject(record.receipts.mapValues { JsonPrimitive(it.value) }))
                    putJsonArray("files") {
                        for (file in row.attachments) addJsonObject {
                            put("id", file.id)
                            put("name", file.name)
                            file.bytes?.let { put("bytes", it) }
                            put("available", file.available)
                            file.status?.let { put("status", it) }
                        }
                    }
                }
            }
        }, LIMIT, current)
    }

    fun remove(rule: FeedRule) { java.nio.file.Files.deleteIfExists(file(rule).toPath()) }
}

private fun JsonObject.required(key: String) = requireNotNull(value(key))
