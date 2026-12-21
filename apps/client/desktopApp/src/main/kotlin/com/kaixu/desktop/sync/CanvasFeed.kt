package com.kaixu.desktop.sync

import com.kaixu.desktop.presentation.ui.workspaces.*
import java.time.OffsetDateTime
import kotlinx.coroutines.delay

internal class FeedUnavailable(val code: String, val retry: Long? = null) : Exception()
private val locator = Regex("course:([1-9][0-9]{0,19}):(announcement|assignment|quiz|file):([1-9][0-9]{0,19})")
private val hex = Regex("[0-9a-f]{64}")

internal fun Source.checkFeed(type: SourceType, account: String) {
    check(!isTest && !hasOtherScope && !type.retired && config.type == type && config.account == account &&
        config.valid(false, discovering = true) && status in setOf("CONNECTED", "ERROR"))
    if (type == SourceType.CANVAS && hasCredential == false) throw FeedUnavailable("SOURCE_AUTH_FAILED")
}

internal suspend fun SourceRepository.retrieveCanvas(before: Source, resume: Boolean): Source {
    if (!resume && before.lastErrorCode == "SOURCE_AUTH_FAILED") throw FeedUnavailable("SOURCE_AUTH_FAILED")
    if (before.lastErrorCode == "SOURCE_RATE_LIMITED" && before.retryAfterSeconds != null)
        throw FeedUnavailable("SOURCE_RATE_LIMITED", before.retryAfterSeconds)
    val started = if (before.running) before else act(before, SourceAction.RETRIEVE)
    check(started.config == before.config && started.jobId != null)
    repeat(120) { index ->
        delay(if (index < 4) 500 else 2_500)
        val source = status(started.id)
        source.checkFeed(SourceType.CANVAS, before.config.account)
        check(source.config == before.config)
        if (source.running) {
            check(source.jobId == started.jobId)
        } else {
            source.lastErrorCode?.let { throw FeedUnavailable(it, source.retryAfterSeconds) }
            check(source.jobStatus == "IDLE" && source.jobId == null && source.lastSuccessAt != null &&
                source.lastSuccessAt != before.lastSuccessAt)
            source.observation?.let { check(it.jobId == started.jobId) }
            return source
        }
    }
    throw FeedUnavailable("SOURCE_UNAVAILABLE")
}

internal data class CanvasBatch(val rows: Map<String, List<FeedRecord>>, val historyOnly: Boolean)

/** Candidate lists include old versions. Only a completed observation can choose the current one. */
internal suspend fun SourceRepository.canvasBatch(
    source: Source, journals: Map<FeedRule, FeedJournal>, checkScope: (Source) -> Unit, live: (FeedRule) -> Boolean,
): CanvasBatch {
    val observation = source.observation
    val wanted = observation?.candidateIds?.toMutableSet()
    val pages = mutableSetOf<String?>()
    val selected = mutableMapOf<String, Candidate>()
    var cursor: String? = null
    var count = 0
    if (wanted == null || wanted.isNotEmpty()) do {
        check(pages.add(cursor) && pages.size <= 500 && journals.keys.any(live))
        val page = feedCandidates(source.id, cursor)
        count += page.items.size
        require(count <= 50_000)
        for (item in page.items) {
            if (wanted != null && !wanted.remove(item.id)) continue
            check(item.sourceType == "CANVAS" && !item.isTest)
            val match = locator.matchEntire(item.recordId.orEmpty()) ?: continue
            val course = match.groupValues[1]
            if (course !in source.config.range) continue
            val kind = FeedKind.valueOf(match.groupValues[2].uppercase())
            if (journals.keys.none { it.target == course && kind in it.binding.kinds }) continue
            val key = requireNotNull(item.recordKey)
            require(hex.matches(key) && hex.matches(item.sourceVersion.orEmpty()))
            // An old server exposes history only. Do not promote a historical row to the current version.
            if (wanted == null) {
                if (selected.size < 500) selected[item.id] = item
            } else check(selected.put(key, item) == null)
        }
        cursor = page.next
    } while (cursor != null && wanted?.isEmpty() != true)
    check(wanted.isNullOrEmpty())
    val output = journals.keys.associate { it.id to mutableListOf<FeedRecord>() }
    var bytes = 0
    for (item in selected.values) {
        val (course, type, upstreamId) = locator.matchEntire(item.recordId!!)!!.destructured
        val kind = FeedKind.valueOf(type.uppercase())
        val interested = journals.filter { (rule, state) ->
            val id = entryId(rule, item, observation == null)
            live(rule) && rule.target == course && kind in rule.binding.kinds &&
                state.versions[id] != item.sourceVersion
        }
        if (interested.isEmpty()) continue
        val detail = detail(item)
        check(!detail.isTest && detail.recordId == item.recordId && detail.recordKey == item.recordKey &&
            detail.sourceVersion == item.sourceVersion)
        val body = detail.text.orEmpty().displayLines()
        bytes += body.toByteArray().size
        require(bytes <= 8 * 1024 * 1024 && body.length <= 100_000 && detail.attachments.size <= 50)
        val attachments = detail.attachments.mapNotNull { file ->
            val id = file.sourceId ?: return@mapNotNull null
            if (!safeFileName(file.name) || !safeSelectionText(file.name) ||
                detail.attachments.count { it.sourceId == id } != 1) return@mapNotNull null
            val available = file.bytes == null || file.bytes <= MAX_RESOURCE_BYTES
            FeedAttachment(id, file.name, file.bytes, available, if (available) null else "超过 20 MiB 下载上限")
        }
        if (kind == FeedKind.FILE) require(attachments.single().id == upstreamId)
        val deadline = if (kind in setOf(FeedKind.ASSIGNMENT, FeedKind.QUIZ))
            detail.fields.value("deadlineAt")?.let { OffsetDateTime.parse(it).toInstant().toEpochMilli() } else null
        for (rule in interested.keys) {
            val row = FeedEntry(entryId(rule, item, observation == null), rule.id, kind,
                detail.title.take(256), body, detail.occurredAt?.toInstant()?.toEpochMilli(),
                deadlineAt = deadline, attachments = attachments, version = item.sourceVersion,
                result = if (observation == null) "历史记录" else null)
            output.getValue(rule.id) += FeedRecord(row)
        }
    }
    val latest = status(source.id)
    checkScope(latest)
    latest.checkFeed(SourceType.CANVAS, source.config.account)
    check(latest.config == source.config && latest.observation == observation && !latest.running &&
        latest.lastErrorCode == source.lastErrorCode && latest.lastSuccessAt == source.lastSuccessAt)
    return CanvasBatch(output, observation == null)
}

private fun entryId(rule: FeedRule, item: Candidate, history: Boolean) =
    digest(listOf(rule.id, if (history) "history:${item.id}" else requireNotNull(item.recordKey)))
