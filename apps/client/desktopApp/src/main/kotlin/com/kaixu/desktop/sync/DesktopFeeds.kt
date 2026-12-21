package com.kaixu.desktop.sync

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.presentation.ui.workspaces.*
import java.io.File
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class FeedAccess(val name: String, val write: Boolean, val upload: Boolean)

/** Confined to the mounted space's UI dispatcher. IO completions must still own the original grant and slot. */
internal class DesktopFeeds(
    parent: CoroutineScope,
    private val prefs: ChatPreferences,
    private val repository: SourceRepository,
    private val store: FeedStore,
    private val inboxDirectory: File,
    private val inbox: MutableStateFlow<ChatInbox?>,
    private val current: () -> Boolean,
    private val granted: (String) -> Boolean,
    private val sync: () -> Unit,
    private val files: FeedFiles,
    private val now: () -> OffsetDateTime = { OffsetDateTime.now(shanghai) },
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000 },
    private val background: () -> Boolean = { false },
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val saveLocation: suspend (String, String) -> Unit = { _, _ -> },
) : WorkspaceFeeds {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    private val view = MutableStateFlow(WorkspaceFeedState())
    override val state = view.asStateFlow()
    private var access = emptyMap<String, FeedAccess>()
    private val slots = mutableMapOf<String, Slot>()
    private val schedules = mutableMapOf<String, FeedSchedule>()
    private val notices = FeedNotices()
    private val runs = mutableMapOf<String, Job>()
    private val pending = mutableMapOf<String, Set<Slot>>()
    private var aiConfig: ChatSettings? = null
    @Volatile private var closed = false
    private val writes = Mutex()
    private val bridge = Mutex()

    private class Transfer(val job: Job, val entry: String, val version: String?)

    private inner class Slot(val rule: FeedRule) {
        @Volatile var valid = true
        var journal: FeedJournal? = null
        var inScope = rule.type != SourceType.CANVAS
        var message: String? = null
        var ai: Job? = null
        var transfer: Transfer? = null
        // Never persist a chosen filename, a transient error or progress in the private journal.
        val downloads = mutableMapOf<Pair<String, String>, DownloadFeedback>()
        fun clearTransfers() {
            downloads.clear()
            transfer?.job?.cancel()
            transfer = null
        }
        fun entries(): List<FeedEntry> = journal?.records.orEmpty().values.map { record ->
            val entry = record.entry
            if (downloads.isEmpty() || entry.attachments.isEmpty()) entry else
                entry.copy(attachments = entry.attachments.map { file ->
                    file.copy(download = downloads[entry.id to file.id])
                })
        }
        var read: Job? = null
        fun live() = valid && allowed(rule.workspace) && rule in prefs.profile.value.rules
        fun enabled() = live() && rule.binding.enabled && !rule.type.retired
        fun cancel() {
            valid = false
            read?.cancel()
            ai?.cancel()
            clearTransfers()
        }
    }

    private fun allowed(id: String) = !closed && current() && granted(id)
    private fun permitted(id: String) = id in access && allowed(id)
    private fun active(source: String) = slots.values.filter { it.rule.source == source && it.enabled() && it.journal != null }
    private fun frequency(type: SourceType) = prefs.profile.value.run {
        if (type == SourceType.WECHAT) wechatMinutes else canvasMinutes
    }

    init {
        scope.launch {
            prefs.profile.collect { reconcile() }
        }
        scope.launch {
            while (isActive) {
                tick()
                delay(250)
            }
        }
    }

    fun permissions(next: Map<String, FeedAccess>) {
        if (closed) return
        access = next
        reconcile()
    }

    fun revoke(id: String) = permissions(access - id)

    fun close() {
        closed = true
        slots.values.forEach { it.cancel() }
        scope.cancel()
        inbox.value?.restrict(emptySet())
        inbox.value = null
        view.value = WorkspaceFeedState()
    }

    private fun reconcile() {
        if (closed) return
        val profile = prefs.profile.value
        val rules = profile.rules.filter { permitted(it.workspace) }
        val removed = slots.values.filter { it.rule !in rules }
        for (slot in removed) {
            slot.cancel()
            slots.remove(slot.rule.id)
        }
        for ((id, running) in runs.toMap()) {
            if (pending[id].orEmpty().none { it.enabled() }) running.cancel()
        }
        val validIds = access.keys.filterTo(mutableSetOf(), ::allowed)
        notices.retain(validIds)
        inbox.value?.restrict(validIds)
        val config = prefs.settings.value
        val reconfigure = config !== aiConfig
        if (reconfigure) {
            aiConfig = config
            slots.values.forEach { it.ai?.cancel() }
            inbox.value?.restrict(emptySet())
            inbox.value = config?.let {
                ChatInbox(inboxDirectory, it, repository,
                    { id -> permitted(id) && prefs.settings.value === config }, sync, now, saveLocation) { item, kind ->
                    withContext(scope.coroutineContext.minusKey(Job)) {
                        if (prefs.settings.value === config) resolveSuggestion(item, kind)
                    }
                }
            }
        }
        schedules.keys.retainAll(rules.filter { !it.type.retired && it.binding.enabled }.map { it.source }.toSet())
        for (rule in rules) {
            if (rule.binding.enabled && !rule.type.retired) {
                val plan = schedules.getOrPut(rule.source) { FeedSchedule(rule.type) }
                if (frequency(rule.type) == 0) plan.pendingAt = null
            }
            val existing = slots[rule.id]
            if (existing?.rule == rule) {
                if (reconfigure && rule.type.retired) suggest(existing, null, emptyList())
                continue
            }
            val slot = Slot(rule)
            slots[rule.id] = slot
            if (rule.type.retired) {
                suggest(slot, null, emptyList())
                continue
            }
            slot.read = scope.launch {
                try {
                    val saved = withContext(io) { store.read(rule) }
                    if (!slot.live()) return@launch
                    slot.journal = saved
                    if (slot.enabled()) {
                        // Coalesce bindings loaded during the same mount. Seed even with periodic polling off.
                        delay(50)
                        if (slot.enabled() && (frequency(rule.type) > 0 || saved.checkedAt == null ||
                                rule.type == SourceType.CANVAS)) {
                            launchSource(rule.source, initial = true)
                        }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { slot.message = "无法读取本机动态，请检查存储。" }
                finally { publish() }
            }
        }
        publish()
    }

    private fun publish() {
        if (closed || !current()) return
        val profile = prefs.profile.value
        val visible = access.filterKeys(::allowed).mapValues { (id, rights) ->
            val members = slots.values.filter { it.rule.workspace == id && it.live() }
            val bindings = members.map {
                val plan = schedules[it.rule.source]?.takeIf { _ -> it.enabled() }
                it.rule.binding.copy(status = it.message ?: plan?.message ?: plan?.warning, needsResume = plan?.paused == true)
            }
            val visibleSlots = members.filter { it.enabled() && it.inScope }
            WorkspaceFeed(bindings, visibleSlots.flatMap { it.entries() }
                .sortedByDescending { it.at }, visibleSlots.mapNotNull { it.journal?.checkedAt }.maxOrNull(),
                members.any { it in pending[it.rule.source].orEmpty() },
                bindings.firstNotNullOfOrNull { it.status }, rights.write, rights.upload)
        }
        val notice = notices.next(elapsed(), visible) { access.getValue(it).name }
        view.value = WorkspaceFeedState(visible, notice, profile.wechatMinutes, profile.canvasMinutes, profile.enabled)
    }

    override fun dismissNotice(id: String) {
        notices.dismiss(id)
        publish()
    }

    /** Source management can narrow scope while a page, download, or previous poll is in flight. */
    fun sourceEdited(id: String, value: Source?, credential: Boolean) {
        if (closed || !current()) return
        val plan = schedules[id] ?: return
        runs[id]?.cancel()
        plan.version = null
        if (credential) {
            plan.paused = false
            plan.blockedUntil = 0
        }
        plan.last = null
        checkScope(id, value)
        publish()
    }

    private fun checkScope(id: String, source: Source?) {
        for (slot in slots.values.filter { it.rule.source == id && !it.rule.type.retired }) {
            val rule = slot.rule
            slot.inScope = source != null && !source.paused && !source.revoked && !source.isTest &&
                source.config.type == rule.type && source.config.account == rule.account && !source.hasOtherScope &&
                (rule.type != SourceType.CANVAS || rule.target in source.config.range && source.hasCredential != false)
            if (!slot.inScope) {
                slot.message = "来源或授权范围已变化，请在来源管理中核对。"
                slot.ai?.cancel()
                slot.clearTransfers()
            }
        }
    }

    override suspend fun frequencies(wechatMinutes: Int, canvasMinutes: Int) {
        checkFrequency(wechatMinutes, canvasMinutes)
        prefs.edit(current) { it.copy(wechatMinutes = wechatMinutes, canvasMinutes = canvasMinutes) }
        reconcile()
    }

    private val courseEdits = Mutex()

    override suspend fun setCourses(workspaceId: String, sourceId: String, courses: List<Course>) {
        courseEdits.withLock {
            require(repository.secureSources && permitted(workspaceId))
            val source = repository.status(sourceId)
            source.checkFeed(SourceType.CANVAS, source.config.account)
            val original = prefs.profile.value.rules.filter { it.source == sourceId }
            require(original.all { it.type == SourceType.CANVAS && it.account == source.config.account })
            val here = original.filter { it.workspace == workspaceId }.associateBy { it.target }
            val next = courses.distinctBy { it.id }.map { course ->
                here[course.id] ?: FeedRule(workspaceId, source.config.account,
                    FeedBinding(sourceId, SourceType.CANVAS, course.id, course.name.courseLabel() ?: "课程 ${course.id}",
                        UUID.randomUUID().toString(), kinds = FeedKind.entries.toSet() - FeedKind.MESSAGE), now())
            }
            val union = (original.filter { it.workspace != workspaceId } + next).map { it.target }.distinct()
            if (union.size > 20) throw FeedTransferError("该 Canvas 账号在所有工作区合计最多同步 20 门课程。")
            require(prefs.profile.value.rules.size - here.size + next.size <= 200)
            if (source.config.range.toSet() != union.toSet()) {
                repository.save(source.config.copy(range = union), source)
            }
            prefs.edit({ permitted(workspaceId) }) { profile ->
                check(profile.rules.filter { it.source == sourceId } == original)
                profile.copy(rules = profile.rules.filterNot { it.source == sourceId && it.workspace == workspaceId } + next)
            }
            reconcile()
            for (removed in here.values - next.toSet()) {
                writes.withLock { withContext(io) { store.remove(removed) } }
            }
            // Wait until all new journals are open, then start a single live retrieval.
            val added = next.filter { it.target !in here }
            if (added.isNotEmpty()) scope.launch {
                added.mapNotNull { slots[it.id]?.read }.forEach { it.join() }
                runs[sourceId]?.join()
                if (permitted(workspaceId)) launchSource(sourceId, manual = true)
            }
        }
    }

    override suspend fun save(workspaceId: String, binding: FeedBinding) {
        require(repository.secureSources && permitted(workspaceId) && binding.type in listOf(SourceType.WECHAT, SourceType.CANVAS))
        require(safeIdentifier(binding.name) && UUID.fromString(binding.sourceId).toString() == binding.sourceId)
        val previous = binding.bindingId.takeIf { it.isNotEmpty() }?.let {
            slots.getValue(it).also { slot -> require(slot.rule.workspace == workspaceId && slot.live()) }
        }
        val since = now()
        val source = repository.status(binding.sourceId)
        source.checkFeed(binding.type, source.config.account)
        val input = binding.copy(bindingId = previous?.rule?.id ?: UUID.randomUUID().toString(),
            members = binding.members.toSet(), kinds = binding.kinds.toSet(), status = null, needsResume = false)
        if (input.type == SourceType.CANVAS) require(input.targetId in source.config.range)
        else {
            require(repository.local { status() } == source.config.account)
        }
        val old = previous?.rule
        val unchanged = old != null && old.binding.copy(enabled = input.enabled, name = input.name) == input
        val rule = FeedRule(workspaceId, source.config.account, input, if (unchanged) old!!.since else since)
        require(old == null || old.identity == rule.identity && old.account == rule.account && old.type == rule.type)
        check(permitted(workspaceId))
        prefs.edit({ allowed(workspaceId) && previous?.valid != false }) { profile ->
            require(old == null || old in profile.rules)
            profile.copy(rules = profile.rules.filterNot { it.id == rule.id } + rule)
        }
        reconcile()
    }

    override suspend fun remove(workspaceId: String, bindingId: String) {
        val slot = slots.getValue(bindingId)
        require(slot.live() && slot.rule.workspace == workspaceId)
        prefs.edit({ allowed(workspaceId) && slot.valid }) { it.copy(rules = it.rules - slot.rule) }
        reconcile()
        if (!slot.rule.type.retired) writes.withLock { withContext(io) { store.remove(slot.rule) } }
    }

    override suspend fun refresh(workspaceId: String, days: Int?) {
        require(permitted(workspaceId) && (days == null || days in 1..90))
        val sources = slots.values.filter { it.rule.workspace == workspaceId && it.enabled() &&
            (days == null || it.rule.type == SourceType.WECHAT) }.map { it.rule.source }.distinct()
        sources.mapNotNull { launchSource(it, manual = true, history = days?.let { n -> workspaceId to n }) }.joinAll()
    }

    override suspend fun resume(workspaceId: String, sourceId: String) {
        require(permitted(workspaceId) && active(sourceId).any { it.rule.workspace == workspaceId })
        val plan = schedules.getValue(sourceId)
        require(plan.paused)
        plan.paused = false
        launchSource(sourceId, manual = true, resume = true)?.join()
    }

    private fun tick() {
        if (!current() || schedules.isEmpty()) return
        val time = elapsed()
        for ((id, plan) in schedules.toMap()) {
            if (plan.due(time, frequency(plan.type), background())) launchSource(id)
        }
        if (view.value.notice == null && notices.ready(time)) publish()
    }

    /** A future trusted notification contains no file path. The shipped bridge is probed on the normal cadence. */
    fun changed(source: String) {
        val plan = schedules[source] ?: return
        if (plan.type == SourceType.WECHAT && frequency(plan.type) > 0) plan.changed(elapsed())
    }

    private fun launchSource(
        id: String, manual: Boolean = false, initial: Boolean = false, resume: Boolean = false,
        history: Pair<String, Int>? = null,
    ): Job? {
        val plan = schedules[id] ?: return null
        if (plan.paused || !current() || plan.rateLimitedUntil > elapsed()) return null
        runs[id]?.let { running ->
            if (history == null) return running
            return scope.launch {
                running.join()
                if (permitted(history.first)) launchSource(id, manual = true, history = history)?.join()
            }
        }
        val batch = active(id).toSet()
        if (batch.isEmpty()) return null
        if (initial && batch.all { it.inScope && it.journal?.checkedAt != null } && plan.last != null) return null
        val debounced = plan.pendingAt != null
        plan.pendingAt = null
        pending[id] = batch
        val task = scope.launch(start = CoroutineStart.LAZY) {
            try {
                check(repository.secureSources)
                val source = repository.status(id)
                checkScope(id, source)
                publish()
                source.checkFeed(plan.type, batch.first().rule.account)
                check(batch.all { it.rule.account == source.config.account })
                if (batch.none { it.enabled() }) return@launch
                if (plan.type == SourceType.CANVAS) {
                    val selected = batch.filter { it.enabled() && it.rule.target in source.config.range }
                    for (slot in batch - selected.toSet()) if (slot.enabled()) {
                        slot.message = "课程不在当前选课范围。"
                    }
                    if (selected.isEmpty()) {
                        plan.success(elapsed())
                        return@launch
                    }
                    val result = if (initial && !source.running) {
                        if (source.lastErrorCode == "SOURCE_AUTH_FAILED") throw FeedUnavailable("SOURCE_AUTH_FAILED")
                        if (source.lastErrorCode != null) throw FeedUnavailable(source.lastErrorCode, source.retryAfterSeconds)
                        source
                    } else repository.retrieveCanvas(source, resume)
                    val journals = selected.associate { it.rule to requireNotNull(it.journal) }
                    val rows = repository.canvasBatch(result, journals, { checkScope(id, it) }) { rule ->
                        selected.any { it.rule == rule && it.enabled() }
                    }
                    for (slot in selected) if (slot.enabled()) {
                        slot.message = if (rows.historyOnly) "暂无可验证的本次结果，仅展示历史记录。" else null
                        commit(slot, rows.rows.getValue(slot.rule.id), silent = rows.historyOnly ||
                            slot.journal?.checkedAt == null, historyOnly = rows.historyOnly)
                    }
                    plan.success(elapsed(), result.warnings)
                } else bridge.withLock {
                    val snapshot = repository.local { snapshot() }
                    check(snapshot.account == source.config.account && source.status == "CONNECTED")
                    val version = snapshot.version
                    if (!manual && !initial && !debounced && plan.version != null && version != null && version != plan.version) {
                        plan.changed(elapsed())
                        return@withLock
                    }
                    if (version == null || version != plan.version || manual || initial || debounced ||
                        plan.failures > 0 || inbox.value?.problems?.value?.containsKey(id) == true) {
                        fetchMessages(source, batch, history)
                    }
                    if (history == null) plan.version = version
                    plan.success(elapsed())
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val failure = error as? FeedUnavailable
                val problem = error as? SyncProblem
                if (problem?.status == 404) checkScope(id, null)
                plan.failed(elapsed(), failure?.code ?: problem?.code, failure?.retry)
            } finally {
                runs.remove(id)
                pending.remove(id)
                publish()
                // A grant that arrived while this request ran must never consume its stale result.
                if (!closed && schedules[id] != null && active(id).any { it !in batch }) {
                    schedules[id]?.last = null
                    schedules[id]?.version = null
                }
            }
        }
        runs[id] = task
        publish()
        task.start()
        return task
    }

    private suspend fun fetchMessages(source: Source, batch: Set<Slot>, history: Pair<String, Int>?) {
        val at = now()
        val selected = batch.filter { it.enabled() && (history == null || it.rule.workspace == history.first) }
        val groups = selected.groupBy { it.rule.filter(source, at, history?.second ?: source.config.days) }
        var failure: Exception? = null
        for ((filter, targets) in groups) {
            if (targets.none { it.enabled() }) continue
            val start = if (history != null) filter.from else maxOf(filter.from, targets.minOf { it.rule.since })
            try {
                val rows = repository.readMessages(filter, start) { targets.any { it.enabled() } }
                for (slot in targets) if (slot.enabled()) {
                    val rule = slot.rule
                    val matched = rows.filter { history != null || !it.at.isBefore(rule.since) }
                    slot.message = null
                    commit(slot, matched.map(rule::messageRecord), silent = history != null)
                    if (history == null && aiConfig != null) suggest(slot, source, matched)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                if (targets.any { it.enabled() }) failure = error
            }
        }
        failure?.let { throw it }
    }

    private fun suggest(slot: Slot, source: Source?, rows: List<LocalMessage>) {
        val model = inbox.value ?: return
        val watch = slot.rule.watch ?: return
        val config = aiConfig ?: return
        val previous = slot.ai
        slot.ai = scope.launch {
            previous?.join()
            try {
                model.consume(watch, source, rows, slot.rule.since) {
                    slot.live() && prefs.settings.value === config && inbox.value === model
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                slot.message = "AI 建议暂时不可用，动态仍可查看。"
                publish()
            }
        }
    }

    private suspend fun commit(slot: Slot, rows: List<FeedRecord>, silent: Boolean, historyOnly: Boolean = false) {
        update(slot) { previous ->
            val merged = previous.merge(rows, now().toInstant().toEpochMilli(), silent)
            if (historyOnly) merged.copy(checkedAt = previous.checkedAt) else merged.copy(
                records = merged.records.filterValues { it.entry.result != "历史记录" })
        }
    }

    private suspend fun update(slot: Slot, transform: (FeedJournal) -> FeedJournal) {
        writes.withLock {
            if (!slot.enabled()) return
            val before = requireNotNull(slot.journal)
            val next = transform(before)
            if (next == before) return
            withContext(io) { store.write(slot.rule, next, slot::enabled) }
            if (!slot.enabled()) return
            slot.journal = next
            slot.downloads.keys.removeAll { (id, _) ->
                next.records[id]?.entry?.version != before.records[id]?.entry?.version
            }
            slot.transfer?.let {
                if (next.records[it.entry]?.entry?.version != it.version) {
                    slot.transfer = null
                    it.job.cancel()
                }
            }
            val changed = next.records.values.filter {
                it.entry.unread && before.versions[it.entry.id] != it.entry.version
            }.mapTo(mutableSetOf()) { it.entry.id }
            notices.add(elapsed(), slot.rule.workspace, changed)
            publish()
        }
    }

    private fun find(workspaceId: String, id: String, version: String?) = slots.values.singleOrNull {
        it.rule.workspace == workspaceId && it.enabled() && it.inScope &&
            it.journal?.records?.get(id)?.entry?.let { row -> row.version == version } == true
    }

    private suspend fun resolveSuggestion(item: HomeSuggestion, kind: AgendaKind?) {
        // 同一群消息可投递到多个工作区，只处理当前候选所属的绑定。
        val slot = active(item.watch.sourceId).singleOrNull { it.rule.watch == item.watch } ?: return
        val id = slot.rule.messageEntryId(item.message.id)
        val action = when (kind) {
            AgendaKind.TASK -> FeedMark.TASK
            AgendaKind.EVENT -> FeedMark.EVENT
            null -> FeedMark.IGNORE
        }
        update(slot) { journal ->
            val record = journal.records[id]
            if (record?.messageId == item.message.id && record.sender == item.message.senderId)
                journal.mark(id, action) else journal
        }
    }

    override fun mark(workspaceId: String, entryId: String, action: FeedMark, version: String?) {
        val slot = find(workspaceId, entryId, version) ?: return
        scope.launch {
            try {
                update(slot) { if (it.records[entryId]?.entry?.version == version) it.mark(entryId, action) else it }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                slot.message = "本机标记未保存，请重试。"
                publish()
            }
        }
    }

    override suspend fun attachment(
        workspaceId: String, entryId: String, fileId: String, saveToWorkspace: Boolean, version: String?,
    ) {
        val slot = requireNotNull(find(workspaceId, entryId, version))
        val row = requireNotNull(slot.journal?.records?.get(entryId))
        check(slot.transfer == null)
        val transfer = Transfer(currentCoroutineContext().job, entryId, version)
        slot.transfer = transfer
        val key = entryId to fileId
        fun authorized() = slot.transfer === transfer && transfer.job.isActive && slot.enabled() && slot.inScope &&
            slot.journal?.records?.get(entryId)?.entry?.version == version &&
            (!saveToWorkspace || access[workspaceId]?.upload == true)
        var feedback: DownloadFeedback? = null
        if (!saveToWorkspace) {
            slot.downloads[key] = DownloadFeedback("下载中…")
            publish()
        }
        try {
            val receipt = files.transfer(slot.rule, row, fileId, saveToWorkspace, now(), ::authorized) ?: return
            if (!authorized()) return
            if (!saveToWorkspace) {
                (receipt.feedback ?: receipt.label.takeIf { receipt.hash == null })?.let {
                    feedback = DownloadFeedback(it)
                }
            }
            update(slot) { journal ->
                val old = requireNotNull(journal.records[entryId])
                if (!authorized() || old.entry.version != version) return@update journal
                val attachments = old.entry.attachments.map {
                    if (it.id == fileId && (saveToWorkspace || receipt.hash != null)) it.copy(status = receipt.label) else it
                }
                val result = if (saveToWorkspace) "已存为资料" else old.entry.result
                val next = old.copy(entry = old.entry.copy(attachments = attachments, unread = false, result = result),
                    receipts = receipt.hash?.let { old.receipts + (fileId to it) } ?: old.receipts)
                journal.copy(records = journal.records + (entryId to next))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (saveToWorkspace) throw error
            feedback = DownloadFeedback(if (feedback != null) "文件已保存，本机标记未更新。" else downloadFailure(error), true)
        } finally {
            if (slot.transfer === transfer) {
                if (!saveToWorkspace) {
                    if (authorized() && feedback != null) slot.downloads[key] = feedback
                    else slot.downloads.remove(key)
                }
                slot.transfer = null
                publish()
            }
        }
    }
}
