@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.kaixu.desktop

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.presentation.viewmodel.sources.FeedSourcePicker
import com.kaixu.desktop.presentation.ui.workspaces.*
import com.kaixu.desktop.sync.*
import java.io.File
import java.nio.file.Files
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkspaceFeedTest {
    @get:Rule val temp = TemporaryFolder()
    private fun uuid() = UUID.randomUUID().toString()
    private val account = uuid()
    private val a = uuid()
    private val b = uuid()
    private val canvas = uuid()
    private val other = uuid()
    private val chat = uuid()
    private val start = OffsetDateTime.parse("2026-12-18T16:00:00+08:00")
    private val grants = mutableMapOf(a to FeedAccess("个人", true, true), b to FeedAccess("项目", true, false))
    private var mounted = true
    private var background = false
    private var fingerprint: String? = "a"
    private var unavailable = false
    private var snapshots = 0
    private val queries = mutableListOf<MessageFilter>()
    private val messages = mutableListOf<LocalMessage>()
    private var hold: CompletableDeferred<Unit>? = null
    private var activeRequests = 0
    private val writes = mutableListOf<String>()
    private val details = mutableListOf<String>()
    private var version = "a"
    private var job = uuid()
    private var step = 1
    private var error: String? = null
    private var failure: String? = null
    private var observation = true
    private var stale = false
    private var miss = false
    private var badCursor = false
    private var narrowOnPage = false
    private var invalidateOnPage = false
    private var pausePage: CompletableDeferred<Unit>? = null
    private var downloading: CompletableDeferred<Unit>? = null
    private var releaseDownload: CompletableDeferred<Unit>? = null
    private var selected = listOf("7", "8")
    private var receiptCalls = 0
    private var receiptState = FileState.VERIFIED
    private lateinit var prefs: ChatPreferences
    private val home = MutableStateFlow<ChatInbox?>(null)
    private lateinit var runtime: DesktopFeeds
    private val history = mutableMapOf<String, JsonObject>()
    private fun item(kind: String, course: String = "7", value: String = version): JsonObject {
        val key = "course:$course:$kind:42"
        val id = UUID.nameUUIDFromBytes("$key$value".toByteArray()).toString()
        return buildJsonObject {
            put("candidateId", id)
            put("candidateVersion", 1)
            put("sourceId", canvas)
            put("sourceType", "CANVAS")
            put("sourceRecordKey", digest(listOf(key)))
            put("sourceRecordId", key)
            put("sourceVersion", digest(listOf(value)))
            put("title", "$kind $value")
            put("type", "NEW")
            put("status", "PENDING")
            put("receivedAt", start.toString())
            put("originalText", "合成正文")
            putJsonObject("fields") { put("deadlineAt", start.plusDays(1).toString()) }
            if (kind == "file") putJsonArray("attachments") {
                addJsonObject {
                    put("fileName", "讲义.pdf")
                    put("sourceAttachmentId", "42")
                    put("sizeBytes", 4)
                }
            }
        }.also { history[id] = it }
    }

    private val kinds = listOf("announcement", "assignment", "quiz", "file")
    private fun source(id: String, running: Boolean = false) = buildJsonObject {
        val local = id == chat
        val failed = if (id == canvas && !running) failure else null
        put("sourceId", id)
        put("sourceType", if (local) "WECHAT" else "CANVAS")
        put("externalAccountId", "user")
        put("displayName", "课程")
        put("status", if (failed == null) "CONNECTED" else "ERROR")
        put("jobStatus", if (running) "RUNNING" else if (failed == null) "IDLE" else "FAILED")
        put("lastSuccessAt", start.plusSeconds(step.toLong()).toString())
        if (running) put("jobId", job)
        if (failed != null) {
            put("lastErrorCode", failed)
            if (failed == "SOURCE_RATE_LIMITED") put("retryAfterSeconds", 45)
            put("retryable", true)
        }
        putJsonObject("scope") {
            if (local) {
                putJsonArray("groupIds") { add("g") }
                putJsonArray("memberIds") { add("one"); add("two") }
            } else putJsonArray("courseIds") { selected.forEach { add(it) } }
        }
        if (!local && observation) putJsonObject("canvasObservation") {
            put("jobId", job)
            putJsonArray("candidateIds") {
                if (id == canvas) {
                    kinds.forEach { add(item(it).value("candidateId")!!) }
                    add(item("quiz", "8").value("candidateId")!!)
                    if (miss) add(uuid())
                }
            }
        }
    }

    private fun message(id: String, sender: String = "one", group: String = "g", seconds: Long = 0) =
        LocalMessage(id, "user", group, sender, "老师", start.plusSeconds(seconds), "私有正文 $id",
            listOf(LocalFile("file", "讲义.pdf", 4, FileState.AVAILABLE)))

    private val bridge = object : LocalBridge {
        override suspend fun status() = "user"
        override suspend fun snapshot(): BridgeSnapshot {
            snapshots++
            if (unavailable) throw SyncProblem(503, "SOURCE_UNAVAILABLE")
            return BridgeSnapshot(status(), fingerprint)
        }
        override suspend fun messages(filter: MessageFilter, cursor: String?): Page<LocalMessage> {
            check(activeRequests++ == 0)
            try {
                queries += filter
                val result = messages.toList().sortedByDescending { it.at }
                withContext(NonCancellable) { hold?.await() }
                return Page(result)
            } finally { activeRequests-- }
        }
        override suspend fun groups(account: String, cursor: String?, query: String) = error("unexpected")
        override suspend fun members(account: String, groupId: String, query: String, cursor: String?) = error("unexpected")
        override suspend fun receive(filter: MessageFilter, row: LocalMessage, file: LocalFile, auto: Boolean) =
            error("no automatic downloads")
        override suspend fun receipt(filter: MessageFilter, row: LocalMessage, file: LocalFile): ReceivedFile {
            receiptCalls++
            return ReceivedFile(
                receiptState,
                if (receiptState == FileState.VERIFIED) com.kaixu.desktop.app.WorkspaceFiles.digest("test".toByteArray()) else null,
            )
        }
    }

    private var ingest: (String, JsonObject) -> JsonObject = { _, _ -> error("private data left device") }
    private val repo = SourceRepository(false, { mounted }, true, bridge,
        ingest = { path, body, _ -> ingest(path, body) },
        canvasDownload = { _, fileId, file ->
            check(fileId == "42")
            downloading?.complete(Unit)
            withContext(NonCancellable) { releaseDownload?.await() }
            if (releaseDownload != null) throw SyncProblem(503, "SOURCE_AUTH_FAILED")
            file.writeText("test")
        }) { path, body, method ->
        if (method == "PATCH" && path == "/sources/$canvas") {
            selected = body!!.getValue("scope").jsonObject.getValue("courseIds").jsonArray.map { it.jsonPrimitive.content }
            return@SourceRepository source(canvas)
        }
        check(body == null)
        val id = path.substringAfter("/sources/").substringBefore('/').substringBefore(':')
        if (method != "GET") writes += path
        when {
            path.endsWith("/status") -> source(id)
            path.endsWith(":retrieve") -> {
                check(method == "POST")
                job = uuid()
                step++
                if (id == canvas) failure = error
                source(id, true)
            }
            path.startsWith("/candidates?") -> {
                if (narrowOnPage) selected = listOf("8")
                if (invalidateOnPage) observation = false
                withContext(NonCancellable) { pausePage?.await() }
                val more = !path.contains("cursor=")
                val items = history.values.toList()
                if (stale) job = uuid()
                buildJsonObject {
                    put("items", JsonArray(if (more) items.take(2) else items.drop(2)))
                    put("hasMore", more || badCursor)
                    put("nextCursor", "next")
                }
            }
            path.startsWith("/candidates/") -> {
                details += path
                history.getValue(path.substringAfterLast('/'))
            }
            else -> error(path)
        }
    }

    private fun wechat(workspace: String, members: Set<String> = setOf("one"), group: String = "g",
                       all: Boolean = false) = FeedRule(workspace, "user",
        FeedBinding(chat, SourceType.WECHAT, group, "小组 $group", uuid(), members = members, allMembers = all), start)

    private fun course(workspace: String, target: String = "7", id: String = canvas) =
        FeedRule(workspace, "user", FeedBinding(id, SourceType.CANVAS, target, "课程 $target", uuid(),
            kinds = FeedKind.entries.toSet() - FeedKind.MESSAGE), start)

    private suspend fun TestScope.mount(vararg bindings: FeedRule, owner: String = account) {
        val dir = temp.root.resolve(owner)
        prefs = ChatPreferences(dir, owner) { start }
        prefs.load()
        if (bindings.isNotEmpty()) prefs.edit({ true }) { it.copy(rules = bindings.toList()) }
        runtime = DesktopFeeds(backgroundScope, prefs, repo, FeedStore(dir.resolve("feeds"), owner),
            dir.resolve("chat-inbox"), home, { mounted }, { it in grants }, {},
            FeedFiles(repo, { _, _, _ -> error("automatic upload") }, { _, _, _ -> dir.resolve("手册.pdf") }),
            { start.plusNanos(testScheduler.currentTime * 1_000_000) },
            { testScheduler.currentTime }, { background }, StandardTestDispatcher(testScheduler))
        runtime.permissions(grants.toMap())
        advanceTimeBy(100)
        runCurrent()
    }

    private fun feed(id: String) = runtime.state.value.workspaces.getValue(id)
    private fun TestScope.advance(ms: Long) { advanceTimeBy(ms); runCurrent() }

    @Test fun pickerHonorsObservationAndPrunesRemovedOrReassignedCourses() = runBlocking {
        val cache = CanvasCourseCache(account, temp.root.resolve("courses.dat"))
        val first = uuid()
        fun root(id: String, title: String, at: Long) = buildJsonObject {
            put("candidateId", id)
            put("sourceId", canvas)
            put("sourceType", "CANVAS")
            put("sourceRecordId", "course:7")
            put("title", title)
            put("receivedAt", start.plusHours(at).toString())
        }
        val rows = JsonArray(listOf(root(uuid(), "较晚入箱的旧版", 2), root(first, "当前版本", 1)))
        val observation = buildJsonObject {
            put("jobId", job)
            putJsonArray("candidateIds") { add(first) }
        }
        selected = listOf("7")
        val original = JsonObject(source(canvas) + ("canvasObservation" to observation))
        var next = original
        var offline = false
        val repository = SourceRepository(false, { mounted }, true, courseCache = cache) { path, _, _ ->
            when {
                path.startsWith("/sources?") -> buildJsonObject { put("items", JsonArray(listOf(next))) }
                offline -> throw java.io.IOException()
                path.startsWith("/candidates?") -> buildJsonObject { put("items", rows) }
                else -> error(path)
            }
        }
        val picker = FeedSourcePicker(repository)
        suspend fun read(): Map<String, String> {
            val source = picker.connected().single()
            var names = emptyMap<String, String>()
            try { picker.courseNames(source, false) { names = it } }
            catch (_: java.io.IOException) { assertTrue(offline) }
            return names
        }
        assertEquals(mapOf("7" to "当前版本"), read())
        offline = true
        assertEquals(mapOf("7" to "当前版本"), read())
        next = JsonObject(original + ("externalAccountId" to JsonPrimitive("other")))
        assertTrue(read().isEmpty())
        next = original
        offline = false
        assertEquals(mapOf("7" to "当前版本"), read())
        offline = true
        selected = listOf("8")
        next = source(canvas)
        assertTrue(read().isEmpty())
        next = original
        assertTrue(read().isEmpty())
        mounted = false
        assertTrue(runCatching { picker.connected() }.exceptionOrNull() is CancellationException)
    }

    @Test fun lateDownloadCannotReturnAfterRevisionRevocationOrAccountSwitch() = runTest {
        mount(course(a), course(b))
        fun file() = feed(a).entries.single { it.kind == FeedKind.FILE }
        fun feedback() = file().attachments.single().download
        suspend fun startDownload(): Job {
            val entry = file()
            downloading = CompletableDeferred()
            releaseDownload = CompletableDeferred()
            val action = launch { runtime.attachment(a, entry.id, "42", false, entry.version) }
            downloading!!.await()
            assertEquals("下载中…", feedback()?.label)
            assertNull(feed(b).entries.single { it.kind == FeedKind.FILE }.attachments.single().download)
            return action
        }
        val first = startDownload()
        version = "b"
        runtime.refresh(a)
        assertNull(feedback())
        version = "a"
        runtime.refresh(a)
        releaseDownload!!.complete(Unit)
        first.join()
        assertNull(feedback())
        val second = startDownload()
        runtime.revoke(a)
        runtime.permissions(grants)
        advance(100)
        releaseDownload!!.complete(Unit)
        second.join()
        assertNull(feedback())
        val third = startDownload()
        mounted = false
        runtime.close()
        releaseDownload!!.complete(Unit)
        third.join()
        assertTrue(runtime.state.value.workspaces.isEmpty())
    }

    @Test fun messageTitlesPreserveColonsAndUseUtf16SafeFirstLineOrAttachment() {
        val rule = wechat(a)
        fun row(body: String) = rule.messageRecord(message("m").copy(text = body)).entry
        for (line in listOf("\n", "\r\n")) {
            val entry = row("wxid_a3_1:$line$line  明天 10:30 讨论$line  带上笔记")
            assertEquals("明天 10:30 讨论", entry.title)
            assertEquals("老师", entry.senderName)
            assertFalse("wxid_" in entry.body)
            assertTrue(entry.body.endsWith("带上笔记"))
        }
        for (text in listOf("通知:\n明天见", "wxid_a: 备注", "正文\nwxid_a:\n保留", " wxid_a:\n保留",
            "wxid_:\n空标识", "wxid_a：\n全角", "说明 https://example.invalid")) assertEquals(text, row(text).body)
        assertEquals("讲义.pdf", row("wxid_ab:\r\n").title)
        assertEquals("群消息", rule.messageRecord(message("m").copy(text = " ", files = emptyList())).entry.title)
        assertEquals("字".repeat(119), row("字".repeat(119) + "📍结束").title)
        assertEquals(120, row("字".repeat(150)).title.length)
    }

    @Test fun legacyJournalMigratesSenderWithoutRedeliveryOrLosingReadMarksAndReceipts() {
        val rule = wechat(a)
        val record = rule.messageRecord(message("m"))
        val legacy = record.copy(entry = record.entry.copy(title = "旧助教", senderName = null,
            body = "wxid_demo:\r\n交作业\n第 3 题", result = "已转为任务"), receipts = mapOf("file" to "hash"))
        val store = FeedStore(temp.root, account)
        store.write(rule, FeedJournal().merge(listOf(legacy), 1, true)) { true }
        val page = store.read(rule)
        val migrated = page.records.values.single()
        assertEquals("旧助教", migrated.entry.senderName)
        assertEquals("交作业", migrated.entry.title)
        assertEquals("交作业\n第 3 题", migrated.entry.body)
        assertEquals("已转为任务", migrated.entry.result)
        assertFalse(migrated.entry.unread)
        assertEquals(legacy.receipts, migrated.receipts)
        assertEquals(page.records, page.merge(listOf(record), 2, false).records)
        store.write(rule, page) { true }
        assertEquals(page, store.read(rule))
    }

    @Test fun homeDecisionsUpdateOnlyTheMatchingFeedAndSurviveReload() = runTest {
        val rule = wechat(a)
        val watch = rule.watch!!
        val rows = listOf(message("ignore"), message("task"), message("event"))
        messages += rows
        mount(rule, wechat(b))
        assertEquals(3, feed(a).unreadCount)
        val draft = AgendaDraft(AgendaKind.TASK, "课程作业", "提交报告")
        val store = ChatInboxStore(temp.root.resolve("$account/chat-inbox"), watch)
        store.open(start)
        fun id(row: LocalMessage) = digest(listOf(watch.key, row.id))
        rows.forEach { store.save(HomeSuggestion(id(it), watch, it, draft)) }
        prefs.configure(true, "https://example.invalid/v1/chat/completions", "demo", "synthetic")
        runCurrent()
        val inbox = requireNotNull(home.value)
        // 读取已保存的候选，不访问模型。
        inbox.consume(watch, repo.status(chat), emptyList(), start) { true }
        assertEquals(3, inbox.suggestions.value.size)
        inbox.ignore(id(rows[0]))
        assertEquals(2, feed(a).unreadCount)
        assertFalse(feed(a).entries.any { it.body == rows[0].text })

        suspend fun confirm(row: LocalMessage, reviewed: AgendaDraft) {
            val candidate = uuid()
            history[candidate] = buildJsonObject {
                put("candidateId", candidate)
                put("candidateVersion", 1)
                put("title", draft.title)
                put("sourceId", chat)
                put("sourceType", "WECHAT")
                put("sourceMessageId", row.id)
                put("groupId", row.groupId)
                put("senderId", row.senderId)
                put("type", "NEW")
                put("status", "PENDING")
            }
            ingest = { path, body ->
                when (path) {
                    "/sources/$chat:ingest" -> buildJsonObject { putJsonArray("candidateIds") { add(candidate) } }
                    "/candidates/$candidate:accept" -> buildJsonObject {
                        putJsonObject(body.value("targetType")!!.lowercase()) { put("id", uuid()) }
                    }
                    else -> error(path)
                }
            }
            inbox.confirm(id(row), reviewed)
        }
        assertTrue(runCatching { inbox.confirm(id(rows[1]), draft.copy(needsDateReview = true)) }.isFailure)
        assertEquals(2, feed(a).unreadCount)
        confirm(rows[1], draft)
        assertEquals(1, feed(a).unreadCount)
        confirm(rows[2], draft.copy(kind = AgendaKind.EVENT, startsAt = start, endsAt = start.plusHours(1)))
        fun checkResults() {
            assertEquals(0, feed(a).unreadCount)
            assertEquals(mapOf(rows[1].text to "已转为任务", rows[2].text to "已转为固定事件"),
                feed(a).entries.associate { it.body to it.result })
            assertEquals(3, feed(b).unreadCount)
        }
        checkResults()
        assertTrue(inbox.suggestions.value.isEmpty())
        advance(10_250)
        assertEquals(b, runtime.state.value.notice?.workspaceId)
        prefs.configure(false, "", "", "")
        runtime.close()
        mount()
        checkResults()
    }

    @Test fun manyToManyFiltersIndependentMarksAndRemount() = runTest {
        messages += listOf(message("1"), message("2", "two"), message("3", "x", "h"),
            message("0", seconds = -1), message("wrong").copy(account = "other"))
        val all = wechat(a, emptySet(), "h", true)
        mount(wechat(a), all, wechat(b, setOf("two")), course(a), course(a, "8"), course(b))
        assertEquals(7, feed(a).entries.size)
        assertEquals(5, feed(b).entries.size)
        assertEquals(2, feed(a).unreadCount)
        assertEquals(1, feed(b).unreadCount)
        assertEquals(5, details.size)
        assertEquals(1, queries.count { it.allMembers })
        assertTrue(feed(a).entries.any { it.body == "私有正文 1" })
        assertFalse(feed(b).entries.any { it.body == "私有正文 1" })
        assertTrue(writes.isEmpty())
        assertNull(home.value)
        val row = feed(a).entries.first { it.kind == FeedKind.MESSAGE }
        val otherRow = feed(a).entries.single { it.kind == FeedKind.FILE }
        runtime.mark(a, row.id, FeedMark.READ, row.version)
        runtime.mark(a, otherRow.id, FeedMark.IGNORE, otherRow.version)
        runCurrent()
        assertEquals(1, feed(a).unreadCount)
        assertTrue(feed(b).entries.any { it.kind == FeedKind.FILE })
        advance(10_250)
        assertEquals(1, runtime.state.value.notice!!.count)
        runtime.dismissNotice(runtime.state.value.notice!!.id)
        assertNotNull(runtime.state.value.notice)
        runtime.close()
        assertTrue(runtime.state.value.workspaces.isEmpty())
        mount()
        assertEquals(6, feed(a).entries.size)
        assertEquals(1, feed(a).unreadCount)
        assertFalse(feed(a).entries.any { it.kind == FeedKind.FILE })
        runtime.close()
        mount(owner = uuid())
        assertTrue(feed(a).entries.isEmpty())
        assertNull(runtime.state.value.notice)
    }

    @Test fun opaqueProbeDebounceBackfillDisabledAndLegacyFallback() = runTest {
        messages += message("old", seconds = -60)
        mount(wechat(a), wechat(b))
        assertEquals(1, queries.size)
        assertTrue(feed(a).entries.isEmpty())
        advance(300_200)
        assertEquals(1, queries.size)
        messages += message("new", seconds = 50)
        fingerprint = "b"
        advance(300_000)
        assertEquals(1, queries.size)
        advance(2_500)
        assertEquals(2, queries.size)
        assertEquals(1, feed(a).unreadCount)
        runtime.changed(chat)
        advance(2_000)
        runtime.changed(chat)
        advance(2_000)
        assertEquals(2, queries.size)
        advance(750)
        assertEquals(3, queries.size)
        runtime.refresh(a, days = 1)
        assertEquals(2, feed(a).entries.size)
        assertEquals(1, feed(b).entries.size)
        assertEquals(1, feed(a).unreadCount)
        assertEquals(1, queries.last().days)
        fingerprint = null
        advance(300_250)
        assertEquals(5, queries.size)
        background = true
        advance(600_000)
        assertEquals(5, queries.size)
        advance(300_000)
        assertEquals(6, queries.size)
        runtime.frequencies(0, 0)
        runtime.changed(chat)
        advance(1_000_000)
        assertEquals(6, queries.size)
        runtime.refresh(a)
        assertEquals(7, queries.size)
        assertTrue(writes.isEmpty())
        assertTrue(runCatching { runtime.refresh(a, 91) }.isFailure)
    }

    @Test fun noDuplicatesAfterRollbackAndStaleReceiptDoesNotCommit() = runTest {
        mount(course(a), course(b))
        assertEquals(0, feed(a).unreadCount)
        assertEquals(4, details.size)
        val first = feed(a).entries.single { it.kind == FeedKind.ASSIGNMENT }
        assertEquals(start.plusDays(1).toInstant().toEpochMilli(), first.deadlineAt)
        assertNull(first.at)
        advance(899_900)
        version = "b"
        launch { runtime.refresh(a) }
        launch { runtime.refresh(b) }
        advance(800)
        assertEquals(1, writes.size)
        assertEquals(4, feed(b).unreadCount)
        assertTrue(feed(a).entries.all { it.updated && it.unread })
        runtime.mark(a, first.id, FeedMark.READ, first.version)
        runCurrent()
        assertEquals(4, feed(a).unreadCount)
        version = "a"
        runtime.refresh(a)
        assertEquals(first.version, feed(a).entries.single { it.id == first.id }.version)
        assertTrue(feed(a).entries.all { it.updated })
        runtime.mark(a, first.id, FeedMark.TASK, first.version)
        runCurrent()
        runtime.refresh(b)
        assertEquals(12, details.size)
        assertEquals(3, feed(a).unreadCount)
        assertEquals(4, feed(b).unreadCount)
        version = "c"
        stale = true
        runtime.refresh(a)
        stale = false
        miss = true
        runtime.refresh(a)
        miss = false
        badCursor = true
        runtime.refresh(a)
        badCursor = false
        assertEquals(3, feed(a).unreadCount)
        assertTrue(feed(a).entries.all { it.title.endsWith("a") })
        runtime.refresh(b)
        assertTrue(feed(a).entries.all { it.title.endsWith("c") })
        assertTrue(writes.all { it == "/sources/$canvas:retrieve" })
    }

    @Test fun narrowedSelectionHidesOldResultsAndDoesNotCommitEitherPage() = runTest {
        mount(course(a), course(b, "8"))
        assertEquals(4, feed(a).entries.size)
        version = "b"
        narrowOnPage = true
        runtime.refresh(a)
        assertTrue(feed(a).entries.isEmpty())
        assertEquals("quiz a", feed(b).entries.single().title)
        assertNull(runtime.state.value.notice)
        runtime.refresh(b)
        assertEquals("quiz b", feed(b).entries.single().title)
        assertTrue(feed(a).entries.isEmpty())
    }

    @Test fun credentialChangeInvalidatesPagingUntilNextObservation() = runTest {
        mount(course(a))
        version = "b"
        invalidateOnPage = true
        runtime.refresh(a)
        assertTrue(feed(a).entries.all { it.title.endsWith("a") })
        assertEquals(0, feed(a).unreadCount)
        invalidateOnPage = false
        observation = true
        runtime.refresh(a)
        assertEquals(4, feed(a).unreadCount)
        runtime.frequencies(5, 0)
        version = "c"
        pausePage = CompletableDeferred()
        launch { runtime.refresh(a) }
        advance(550)
        observation = false
        runtime.sourceEdited(canvas, repo.status(canvas), true)
        pausePage!!.complete(Unit)
        runCurrent()
        assertTrue(feed(a).entries.all { it.title.endsWith("b") })
        observation = true
        runtime.refresh(a)
        assertTrue(feed(a).entries.all { it.title.endsWith("c") })
    }

    @Test fun rateLimitTransientAndAuthPauseArePerSource() = runTest {
        mount(course(a), course(b), course(a, id = other))
        error = "SOURCE_RATE_LIMITED"
        runtime.refresh(a)
        assertNotNull(feed(b).message)
        failure = null
        error = "SOURCE_UNAVAILABLE"
        advance(44_900)
        assertEquals(2, writes.size)
        advance(1_000)
        assertEquals(3, writes.size)
        error = "SOURCE_AUTH_FAILED"
        advance(29_000)
        assertEquals(3, writes.size)
        advance(2_000)
        assertTrue(feed(b).bindings.single().needsResume)
        advance(900_000)
        assertEquals(3, writes.count { it.contains(canvas) })
        assertEquals(2, writes.count { it.contains(other) })
        runtime.refresh(b)
        assertEquals(3, writes.count { it.contains(canvas) })
        error = null
        runtime.resume(b, canvas)
        assertEquals(4, writes.count { it.contains(canvas) })
        assertFalse(feed(b).bindings.single().needsResume)
    }

    @Test fun revokedAndRestoredGrantCannotUseLateBatchOrNotice() = runTest {
        mount(wechat(a), wechat(b))
        messages += message("late")
        hold = CompletableDeferred()
        launch { runtime.refresh(a) }
        runCurrent()
        assertEquals(1, activeRequests)
        grants.remove(a)
        runtime.permissions(grants.toMap())
        assertNull(runtime.state.value.workspaces[a])
        assertTrue(runCatching { runtime.refresh(a) }.isFailure)
        grants[a] = FeedAccess("恢复", true, false)
        runtime.permissions(grants.toMap())
        messages.clear()
        advance(100)
        hold!!.complete(Unit)
        runCurrent()
        assertTrue(feed(a).entries.isEmpty())
        assertEquals(1, feed(b).unreadCount)
        advance(10_250)
        assertEquals(b, runtime.state.value.notice!!.workspaceId)
        grants.remove(b)
        runtime.permissions(grants.toMap())
        assertNull(runtime.state.value.notice)
        hold = CompletableDeferred()
        launch { runtime.refresh(a) }
        runCurrent()
        mounted = false
        runtime.close()
        hold!!.complete(Unit)
        runCurrent()
        assertTrue(runtime.state.value.workspaces.isEmpty())
        assertNull(runtime.state.value.notice)
    }

    @Test fun workspaceCoursesShareOneSelectionAndCanBeCleared() = runTest {
        selected = emptyList()
        mount()
        runtime.setCourses(a, canvas, listOf(Course("7", "甲"), Course("8", "乙")))
        runtime.setCourses(b, canvas, listOf(Course("8", "乙")))
        assertEquals(setOf("7", "8"), selected.toSet())
        assertEquals(2, feed(a).bindings.size)
        runtime.setCourses(a, canvas, emptyList())
        assertEquals(listOf("8"), selected)
        assertEquals("8", feed(b).bindings.single().targetId)
        runtime.setCourses(b, canvas, emptyList())
        assertTrue(selected.isEmpty())
        assertTrue(feed(b).bindings.isEmpty())
    }

    @Test fun globalAiFollowsEnabledWorkspaceMembersAcrossGroups() = runTest {
        val first = wechat(a)
        val second = wechat(a, setOf("three"), "other")
        mount(first, second)
        assertNull(prefs.settings.value)
        prefs.configure(true, "https://example.invalid/v1/chat/completions", "demo", "synthetic")
        assertEquals(setOf("g", "other"), prefs.settings.value!!.watches.map { it.groupId }.toSet())
        runtime.save(a, first.binding.copy(enabled = false))
        assertEquals(setOf("three"), prefs.settings.value!!.watches.single().senders)
        prefs.configure(false, "", "", "")
        assertNull(prefs.settings.value)
    }

    @Test fun legacyMigrationCollisionAndFiniteBounds() = runTest {
        val directory = temp.root.resolve(account)
        val old = listOf(wechat(a), wechat(b).copy(binding = wechat(b).binding.copy(type = SourceType.QQ)))
        val file = directory.resolve("ai-settings.dat")
        file.writePrivate(buildJsonObject {
            put("account", account)
            put("enabled", false)
            putJsonObject("names") { put(a, "旧群"); put(b, "旧 QQ") }
            putJsonArray("watches") {
                for (rule in old) addJsonObject {
                    put("workspaceId", rule.workspace)
                    put("sourceId", rule.source)
                    put("sourceType", rule.type.name)
                    put("externalAccountId", rule.account)
                    put("groupId", rule.target)
                    putJsonArray("memberIds") { add("one") }
                }
            }
        }, 65_536)
        mount()
        assertEquals(2, file.readPrivate(65_536).getValue("bindings").jsonArray.size)
        assertEquals(SourceType.QQ, feed(b).bindings.single().type)
        assertEquals(1, snapshots)
        val duplicate = wechat(a).binding.copy(bindingId = "")
        assertTrue(runCatching { runtime.save(a, duplicate) }.isFailure)
        assertTrue(runCatching { wechat(a, emptySet()) }.isFailure)
        assertTrue(runCatching { wechat(a, setOf("one"), all = true) }.isFailure)
        assertTrue(runCatching { wechat(a, (1..201).map { it.toString() }.toSet()) }.isFailure)
        assertTrue(runCatching { runtime.frequencies(2, 60) }.isFailure)
        val added = wechat(a, (1..200).map { it.toString() }.toSet(), "new").binding.copy(bindingId = "")
        runtime.save(a, added)
        assertEquals(2, feed(a).bindings.size)
        assertTrue(writes.isEmpty())
        if (windowsProfile) assertFalse(file.readBytes().decodeToString().contains("旧 QQ"))
        assertTrue(runCatching { ChatPreferences(directory, uuid()).load() }.isFailure)
    }

    @Test fun optionalSuggestionsShareFilteredRowsAndStopBeforeLatePublication() = runTest {
        val rule = wechat(a)
        val watch = rule.watch!!
        val sources = repo.status(chat)
        val texts = mutableListOf<String>()
        var valid = true
        val model = ChatInbox(temp.root, ChatSettings(listOf(watch), ChatExtractor { text, _, files ->
            assertEquals(listOf("讲义.pdf"), files)
            texts += text
            if (text.endsWith("slow")) valid = false
            ChatSuggestion(AgendaDraft(AgendaKind.TASK, "作业", "练习"), setOf(0))
        }, start), repo, { true }, {}, { start })
        val rows = listOf(message("ok"), message("ok"), message("unselected", "two"),
            message("old", seconds = -1), message("long").copy(text = "x".repeat(4001)),
            message("sensitive").copy(text = "password=synthetic"))
        model.consume(watch, sources, rows, start) { valid }
        assertEquals(listOf("私有正文 ok"), texts)
        assertEquals(1, model.suggestions.value.size)
        assertTrue(runCatching { model.consume(watch, sources, listOf(message("slow")), start) { valid } }.isFailure)
        model.restrict(emptySet())
        assertTrue(model.suggestions.value.isEmpty())
        assertTrue(writes.isEmpty())
        assertTrue(queries.isEmpty())
        val whole = wechat(a, emptySet(), all = true).watch!!
        assertTrue(whole.allMembers)
        val groupInbox = ChatInbox(temp.root, ChatSettings(listOf(whole), ChatExtractor { text, _, _ ->
            ChatSuggestion(AgendaDraft(AgendaKind.TASK, text, "练习"), emptySet())
        }, start), repo, { true }, {}, { start })
        groupInbox.consume(whole, sources, listOf(message("ok", "three"), message("wrong", group = "x")), start) { true }
        assertEquals("three", groupInbox.suggestions.value.single().message.senderId)
    }

    @Test fun onlyExplicitVerifiedFileCanLeaveTheAccount() = runTest {
        val picked = temp.newFile("讲义.pdf").apply { writeText("test") }
        val rule = wechat(a)
        val record = rule.messageRecord(message("1"))
        val uploads = mutableListOf<String>()
        val files = FeedFiles(repo, { id, attempt, valid ->
            check(valid() && id == a && attempt.file != picked)
            uploads += attempt.file.readText()
        }, { _, _, _ -> picked })
        files.transfer(rule, record, "file", false, start) { true }
        assertTrue(uploads.isEmpty())
        picked.writeText("fake")
        assertTrue(runCatching { files.transfer(rule, record, "file", true, start) { true } }.isFailure)
        assertTrue(uploads.isEmpty())
        picked.writeText("test")
        files.transfer(rule, record, "file", true, start) { true }
        assertEquals(listOf("test"), uploads)
        assertTrue(runCatching { files.transfer(rule, record, "file", true, start) { false } }.isFailure)
        assertEquals(1, uploads.size)
    }

    @Test fun noAuthorityMeansHistoryOnlyAndBridgeRetriesAreBounded() = runTest {
        observation = false
        item("quiz")
        mount(wechat(a), course(b))
        assertEquals("历史记录", feed(b).entries.single().result)
        assertEquals(0, feed(b).unreadCount)
        unavailable = true
        runtime.refresh(a)
        advance(14_000)
        assertEquals(2, snapshots)
        advance(2_000)
        assertEquals(3, snapshots)
        advance(28_000)
        assertEquals(3, snapshots)
        unavailable = false
        advance(2_000)
        assertEquals(4, snapshots)
        assertNull(feed(a).message)
        observation = true
        runtime.refresh(b)
        assertEquals(4, feed(b).entries.size)
        assertEquals(0, feed(b).unreadCount)
    }

    @Test fun wechatRepeatDownloadSkipsBridgeAndShowsNeutralFeedback() = runTest {
        messages += message("1")
        val rule = wechat(a)
        mount(rule)
        val entry = feed(a).entries.single()
        runtime.attachment(a, entry.id, "file", false, entry.version)
        assertEquals(1, receiptCalls)
        val first = feed(a).entries.single().attachments.single()
        assertEquals(FileState.VERIFIED.label, first.status)
        assertNull(first.download)

        receiptState = FileState.EXISTS
        runtime.attachment(a, entry.id, "file", false, entry.version)
        assertEquals(1, receiptCalls)
        val repeat = feed(a).entries.single().attachments.single()
        assertEquals(FileState.VERIFIED.label, repeat.status)
        assertEquals(DownloadFeedback("已接收到本机接收目录，无需重复下载。", false), repeat.download)
        val stored = FeedStore(temp.root.resolve(account).resolve("feeds"), account).read(rule).toString()
        assertFalse("无需重复下载" in stored)
        assertFalse(temp.root.path in stored)
    }

    @Test fun wechatReceiveErrorsMapToActionableMessagesWithoutGenericFallback() = runTest {
        val cases = listOf(
            FileState.EXISTS to "接收目录内已有同名文件，未覆盖。请清理接收目录中的同名文件或更换接收目录后重试。",
            FileState.MISSING to "未找到匹配的微信缓存文件，请先在微信中缓存或核对导出目录后重试。",
            FileState.EXPIRED to "文件已过期，无法接收。",
            FileState.AMBIGUOUS to "缓存中存在多个同名文件且无法唯一匹配，请清理多余副本后重试。",
            FileState.INVALID to "文件大小或摘要校验未通过，未保存。",
            FileState.BLOCKED to "自动接收受限，请先手动缓存后重试。",
            FileState.FAILED to "本机接收未完成，请核对微信桥接状态后重试。",
        )
        messages += message("1")
        val rule = wechat(a)
        mount(rule)
        val entry = feed(a).entries.single()
        val record = rule.messageRecord(message("1"))
        val files = FeedFiles(repo, { _, _, _ -> error("unexpected upload") }, { _, _, _, _ -> error("unexpected picker") })
        for ((state, expected) in cases) {
            receiptState = state
            runtime.attachment(a, entry.id, "file", false, entry.version)
            val feedback = feed(a).entries.single().attachments.single().download
            assertNotNull(feedback)
            assertTrue(feedback!!.failed)
            assertEquals(expected, feedback.label)
            assertNotEquals("下载失败，请检查网络、来源授权和保存位置后重试。", feedback.label)

            val uploadError = runCatching {
                files.transfer(rule, record, "file", true, start) { true }
            }.exceptionOrNull()
            assertTrue("Expected FeedTransferError for $state", uploadError is FeedTransferError)
            assertEquals(expected, (uploadError as FeedTransferError).userMessage)
            assertNotEquals("操作未完成，请核对来源授权、网络和工作区权限后重试。", uploadError.userMessage)
        }
        assertEquals("请选择普通文件。", downloadFailure(ResourceFileError("请选择普通文件。")))
    }

    @Test fun wechatUploadValidationReportsClearErrorsWithoutPathOrWrongNameLeak() = runTest {
        val receiveDir = temp.newFolder("receive-dir")
        val wrongName = receiveDir.resolve("敏感草稿_secret.pdf").apply { writeText("test") }
        val expectedFile = receiveDir.resolve("讲义.pdf")
        val expectedHash = com.kaixu.desktop.app.WorkspaceFiles.digest("test".toByteArray())
        val rule = wechat(a)
        val record = rule.messageRecord(message("1")).copy(receipts = mapOf("file" to expectedHash))
        val uploads = mutableListOf<String>()
        var pickedFile: File? = wrongName
        val files = FeedFiles(
            repo,
            { id, attempt, valid ->
                check(valid() && id == a)
                uploads += attempt.file.readText()
            },
            { _, _, _, _ -> pickedFile },
            { receiveDir.absolutePath },
        )

        val wrongNameError = runCatching {
            files.transfer(rule, record, "file", true, start) { true }
        }.exceptionOrNull() as? FeedTransferError
        assertNotNull(wrongNameError)
        assertEquals("所选文件名与附件「讲义.pdf」不一致，请在本机接收目录中选择同名原文件。", wrongNameError!!.userMessage)
        assertFalse("敏感草稿_secret.pdf" in wrongNameError.userMessage)
        assertFalse(receiveDir.absolutePath in wrongNameError.userMessage)
        assertFalse(temp.root.absolutePath in wrongNameError.userMessage)
        assertTrue(uploads.isEmpty())

        pickedFile = expectedFile.apply { writeText("too-long") }
        val wrongSizeError = runCatching {
            files.transfer(rule, record, "file", true, start) { true }
        }.exceptionOrNull() as? FeedTransferError
        assertNotNull(wrongSizeError)
        assertEquals("所选文件内容与已校验附件不一致，请在本机接收目录中选择原文件。", wrongSizeError!!.userMessage)
        assertFalse(receiveDir.absolutePath in wrongSizeError.userMessage)
        assertFalse(expectedHash in wrongSizeError.userMessage)
        assertTrue(uploads.isEmpty())

        pickedFile = expectedFile.apply { writeText("fake") }
        val wrongDigestError = runCatching {
            files.transfer(rule, record, "file", true, start) { true }
        }.exceptionOrNull() as? FeedTransferError
        assertNotNull(wrongDigestError)
        assertEquals("所选文件内容与已校验附件不一致，请在本机接收目录中选择原文件。", wrongDigestError!!.userMessage)
        assertFalse(expectedHash in wrongDigestError.userMessage)
        assertTrue(uploads.isEmpty())

        pickedFile = expectedFile.apply { writeText("test") }
        val receipt = files.transfer(rule, record, "file", true, start) { true }
        assertEquals("已存为资料", receipt?.label)
        assertEquals(expectedHash, receipt?.hash)
        assertEquals(listOf("test"), uploads)
        assertEquals(0, receiptCalls)
    }

    @Test fun wechatUploadPassesOnlyValidatedRealReceiveDirectoryToPicker() = runTest {
        val realDir = temp.newFolder("wechat-receive")
        val regularFile = temp.newFile("not-a-dir.txt")
        val missingDir = temp.root.resolve("does-not-exist")
        val linkPath = temp.root.toPath().resolve("receive-link")
        val createdLink = runCatching {
            Files.createSymbolicLink(linkPath, realDir.toPath())
            true
        }.getOrElse {
            if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
                runCatching {
                    val proc = ProcessBuilder("cmd", "/c", "mklink", "/J", linkPath.toString(), realDir.absolutePath)
                        .redirectErrorStream(true).start()
                    proc.waitFor() == 0 && Files.exists(linkPath)
                }.getOrDefault(false)
            } else false
        }

        val expectedHash = com.kaixu.desktop.app.WorkspaceFiles.digest("test".toByteArray())
        val rule = wechat(a)
        val record = rule.messageRecord(message("1")).copy(receipts = mapOf("file" to expectedHash))
        var configured: String? = null
        var observed: File? = File("sentinel")
        val files = FeedFiles(
            repo,
            { _, _, _ -> error("unexpected upload") },
            { save, title, name, initialDirectory ->
                assertFalse(save)
                assertEquals("选择本机已接收的同名原文件", title)
                assertEquals("讲义.pdf", name)
                observed = initialDirectory
                null
            },
            { configured },
        )

        configured = realDir.absolutePath
        assertNull(files.transfer(rule, record, "file", true, start) { true })
        assertEquals(realDir.toPath().normalize().toFile(), observed)

        val invalidCandidates = mutableListOf<String?>(
            null,
            "",
            "   ",
            "relative/receive",
            missingDir.absolutePath,
            regularFile.absolutePath,
            "\\\\server\\share\\receive",
            "//server/share/receive",
        )
        if (createdLink) invalidCandidates += linkPath.toAbsolutePath().toString()
        for (candidate in invalidCandidates) {
            observed = File("sentinel")
            configured = candidate
            assertNull(files.transfer(rule, record, "file", true, start) { true })
            assertNull("Expected null initialDirectory for candidate: $candidate", observed)
        }
    }
}
