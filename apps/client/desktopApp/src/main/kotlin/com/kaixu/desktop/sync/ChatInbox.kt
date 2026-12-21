package com.kaixu.desktop.sync

import java.io.File
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class ConfirmedAgenda(val kind: AgendaKind, val id: String)
internal enum class WatchProblem { ACCESS, BRIDGE, EXTRACTION, STORAGE }

/** Scoped to one verified desktop login. Only confirm() may send a message-derived record to KaiXu. */
internal class ChatInbox(
    directory: File,
    settings: ChatSettings,
    private val repository: SourceRepository,
    private val workspaceActive: suspend (String) -> Boolean,
    private val refresh: () -> Unit,
    private val clock: () -> OffsetDateTime = { OffsetDateTime.now(shanghai) },
    private val saveLocation: suspend (String, String) -> Unit = { _, _ -> },
    private val onResolved: suspend (HomeSuggestion, AgendaKind?) -> Unit = { _, _ -> },
) {
    private val extractor = settings.extractor
    private val enabledSince = settings.enabledSince
    private val stores = settings.watches.associateWith { ChatInboxStore(directory, it) }
    private val polling = Mutex()
    private val edits = Mutex()
    private val home = MutableStateFlow<List<HomeSuggestion>>(emptyList())
    val suggestions = home.asStateFlow()
    private val failures = MutableStateFlow<Map<String, WatchProblem>>(emptyMap())
    val problems = failures.asStateFlow()

    private fun ChatWatch.selection(source: Source): MessageFilter {
        val scoped = source.copy(config = source.config.copy(range = listOf(groupId), memberIds = senders.sorted()))
        return MessageFilter(scoped, groupId, senders, source.config.days, clock(), allMembers)
    }

    private suspend fun authorized(watch: ChatWatch, confirming: Boolean = false): MessageFilter = repository.guarded {
        check(watch.type == SourceType.WECHAT && repository.secureSources && workspaceActive(watch.workspaceId))
        val source = repository.status(watch.sourceId)
        check(watch.permits(source))
        // Keep legacy single-group accounts unchanged until a reviewed import needs another scope.
        val config = source.config
        if (confirming && !config.workspaceChat &&
            (watch.allMembers || config.range.singleOrNull() != watch.groupId || !config.memberIds.containsAll(watch.senders))) {
            val updated = repository.save(config.copy(range = emptyList(), memberIds = emptyList(), days = 7), source)
            check(watch.permits(updated) && updated.config.workspaceChat && workspaceActive(watch.workspaceId))
            watch.selection(updated)
        } else watch.selection(source)
    }

    private fun publish(watch: ChatWatch, pending: List<HomeSuggestion>) {
        home.value = (home.value.filterNot { it.watch == watch } + pending).sortedByDescending { it.message.at.toInstant() }
    }

    fun restrict(workspaces: Set<String>) {
        home.value = home.value.filter { it.watch.workspaceId in workspaces }
    }

    /** A shared feed scan supplies rows. This path never starts another bridge poll. */
    suspend fun consume(
        watch: ChatWatch, source: Source?, rows: List<LocalMessage>, since: OffsetDateTime, current: () -> Boolean,
    ) = withContext(Dispatchers.IO) {
        val store = stores[watch] ?: return@withContext
        fun verify() { if (!current()) throw CancellationException() }
        verify()
        if (watch.type.retired) {
            edits.withLock {
                val history = store.history()
                verify()
                publish(watch, history)
            }
            return@withContext
        }
        if (source == null || !watch.permits(source) || !repository.secureSources) {
            edits.withLock { publish(watch, emptyList()) }
            return@withContext
        }
        val filter = watch.selection(source)
        val first = edits.withLock {
            val start = store.open(since)
            store.prune(filter.from)
            verify()
            publish(watch, store.pending())
            maxOf(start, since, enabledSince ?: start)
        }
        var failed = false
        var verified = filter.until
        for (row in rows) {
            if (!filter.contains(row) || row.at.isBefore(first)) continue
            val id = digest(listOf(watch.key, row.id))
            if (edits.withLock { store.seen(id) }) continue
            if (clock().isAfter(verified.plusMinutes(1))) {
                verify()
                val refreshed = authorized(watch)
                check(refreshed.days == filter.days)
                verified = refreshed.until
            }
            val item = try {
                repository.guarded { verify(); classify(watch, id, row) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true; continue }
            edits.withLock {
                verify()
                if (item == null) store.dismiss(id, row.at) else {
                    store.save(item)
                    verify()
                    publish(watch, store.pending())
                }
            }
        }
        verify()
        failures.value = if (failed) failures.value + (watch.sourceId to WatchProblem.EXTRACTION)
            else failures.value - watch.sourceId
    }

    suspend fun poll() = withContext(Dispatchers.IO) {
        polling.withLock {
            for ((watch, store) in stores) {
                var stage = WatchProblem.STORAGE
                try {
                    if (watch.type.retired) {
                        val history = repository.guarded {
                            if (repository.secureSources && workspaceActive(watch.workspaceId)) store.history()
                            else emptyList()
                        }
                        edits.withLock { publish(watch, history) }
                        failures.value = failures.value - watch.sourceId
                        continue
                    }
                    // Keep existing candidates, but never submit backlog from before the latest opt-in.
                    val firstWatch = edits.withLock { store.open(clock()) }
                    val since = enabledSince?.takeIf { it.isAfter(firstWatch) } ?: firstWatch
                    stage = WatchProblem.ACCESS
                    val filter = authorized(watch)
                    stage = WatchProblem.STORAGE
                    edits.withLock {
                        store.prune(filter.from)
                        publish(watch, store.pending())
                    }
                    val failed = scan(store, since, filter) { stage = it }
                    failures.value = if (failed) failures.value + (watch.sourceId to WatchProblem.EXTRACTION)
                        else failures.value - watch.sourceId
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (stage != WatchProblem.BRIDGE) edits.withLock { publish(watch, emptyList()) }
                    failures.value = failures.value + (watch.sourceId to stage)
                }
            }
        }
    }

    private suspend fun scan(
        store: ChatInboxStore, since: OffsetDateTime, filter: MessageFilter, stage: (WatchProblem) -> Unit,
    ): Boolean {
        val watch = store.watch
        stage(WatchProblem.BRIDGE)
        check(repository.local { status() } == watch.externalAccount)
        val restricted = filter.source.copy(config = filter.source.config.copy(memberIds = watch.senders.toList()))
        val selection = filter.copy(source = restricted, members = watch.senders)
        var cursor: String? = null
        var verifiedAt = filter.until
        val cursors = mutableSetOf<String?>()
        val retry = mutableSetOf<String>()
        do {
            stage(WatchProblem.BRIDGE)
            check(cursors.add(cursor))
            val page = repository.local { messages(selection, cursor) }
            for (row in page.items) {
                if (!selection.contains(row) || row.at.isBefore(since)) continue
                val id = digest(listOf(watch.key, row.id))
                if (id in retry || edits.withLock { store.seen(id) }) continue
                // Long pages must not extend an old authorization indefinitely.
                if (clock().isAfter(verifiedAt.plusMinutes(1))) {
                    stage(WatchProblem.ACCESS)
                    val renewed = authorized(watch)
                    check(renewed.days == filter.days)
                    verifiedAt = renewed.until
                }
                val item = try {
                    repository.guarded { classify(watch, id, row) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    retry += id
                    continue
                }
                stage(WatchProblem.STORAGE)
                edits.withLock {
                    if (item == null) store.dismiss(id, row.at)
                    else {
                        store.save(item)
                        publish(watch, store.pending())
                    }
                }
            }
            cursor = page.next
        } while (cursor != null)
        return retry.isNotEmpty()
    }

    private suspend fun classify(watch: ChatWatch, id: String, row: LocalMessage): HomeSuggestion? {
        val input = MessageDraft("消息", row.text)
        if (!input.valid || !safeIdentifier(row.id) || !safeSelectionText(row.id, true) ||
            !safeIdentifier(row.senderName) || !safeSelectionText(row.senderName)) return null
        val files = row.files.filter { safeFileName(it.name) && safeSelectionText(it.name) &&
            safeIdentifier(it.id) && safeSelectionText(it.id, true) && it.size >= 0 }.take(50)
        if (input.content == null && files.isEmpty()) return null
        val text = input.content.orEmpty().displayLines()
        val result = extractor.extract(text, row.at, files.map { it.name }) ?: return null
        val message = row.copy(text = text, files = files.filterIndexed { i, _ -> i in result.fileIndexes })
        return HomeSuggestion(id, watch, message, result.draft.withMessageLocation(text))
    }

    private fun pending(id: String) = home.value.single { it.id == id && !it.watch.type.retired }

    private suspend fun resolve(item: HomeSuggestion, kind: AgendaKind?) {
        // 先写入来源动态，写入失败时保留候选，重试可复用已确认的服务端结果。
        onResolved(item, kind)
        stores.getValue(item.watch).dismiss(item.id, item.message.at)
        home.value = home.value.filterNot { it.id == item.id }
    }

    suspend fun ignore(id: String) = withContext(Dispatchers.IO) {
        edits.withLock { repository.guarded { resolve(pending(id), null) } }
    }

    suspend fun confirm(id: String, reviewed: AgendaDraft): ConfirmedAgenda = withContext(Dispatchers.IO) {
        edits.withLock {
            val item = pending(id)
            reviewed.fields(review = true)
            val watch = item.watch
            val allowed = authorized(watch, confirming = true)
            val row = item.message
            require(allowed.contains(row))
            // The reviewed item always carries just its sender, even for a whole-group feed.
            val filter = if (watch.allMembers) {
                watch.copy(senders = setOf(row.senderId), allMembers = false).selection(allowed.source)
            } else allowed
            // Only the reviewed title and selected attachment metadata accompany the source locator.
            val selection = MessageDraft(reviewed.title.trim(), sendBody = false)
            val candidateId = repository.syncSelected(filter.source, filter, listOf(row),
                mapOf(row.id to selection), operationKey(id, "ingest:${filter.days}:${selection.title}")).single()
            val candidate = repository.reviewTarget(candidateId, item.watch.sourceId)
            require(candidate.sourceMessageId == row.id && candidate.groupId == row.groupId &&
                candidate.senderId == row.senderId && candidate.sourceType == item.watch.type.name)
            val result = if (candidate.status == "ACCEPTED") {
                // A lost acceptance response can be reconciled without issuing a second create.
                requireNotNull(candidate.target)
            } else {
                check(candidate.type == "NEW" && candidate.status == "PENDING")
                repository.accept(candidate, item.watch.workspaceId, reviewed)
            }
            if (result.kind == AgendaKind.EVENT && reviewed.location.isNotBlank()) {
                saveLocation(result.id, reviewed.location.trim())
            }
            resolve(item, result.kind)
            refresh()
            result
        }
    }

    private fun operationKey(id: String, action: String) = UUID.nameUUIDFromBytes("k06:$id:$action".toByteArray())
}
