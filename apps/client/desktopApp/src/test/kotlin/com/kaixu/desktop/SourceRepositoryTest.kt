package com.kaixu.desktop

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.presentation.viewmodel.sources.SourceViewModel
import com.kaixu.desktop.presentation.viewmodel.sources.RetrievalPhase
import com.kaixu.desktop.presentation.viewmodel.sources.sourceMessage
import com.kaixu.desktop.sync.*
import java.net.ConnectException
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SourceRepositoryTest {
    private fun JsonObjectBuilder.include(values: JsonObject) {
        values.forEach { (key, value) -> put(key, value) }
    }

    private val id = UUID.randomUUID().toString()
    private val job = UUID.randomUUID().toString()
    private val candidateId = UUID.randomUUID().toString()
    private val demo = SourceConfig(SourceType.CANVAS, DEMO_ACCOUNT, "联调", listOf("ok"))

    private fun source(active: String? = null, status: String = "CONNECTED", key: String = id) = buildJsonObject {
        put("id", key)
        put("sourceType", "CANVAS")
        put("externalAccountId", DEMO_ACCOUNT)
        put("displayName", "联调")
        putJsonObject("scope") { putJsonArray("scenario") { add("ok") } }
        put("status", status)
        put("jobStatus", if (active == null) "IDLE" else "RUNNING")
        if (active != null) put("jobId", active)
        put("lastSuccessAt", "2031-05-01T08:30:00+08:00")
        put("lastErrorMessage", "private-upstream-body")
        put("credential", "private-key")
    }

    private fun item(key: String = id) = buildJsonObject {
        put("id", candidateId)
        put("version", 4)
        put("sourceId", key)
        put("sourceType", "CANVAS")
        put("title", "测试")
        put("isTest", true)
        put("type", "NEW")
        put("status", "PENDING")
        put("receivedAt", "2031-05-01T11:00:00+08:00")
        put("originalText", "<img src='data:untrusted'>")
        putJsonArray("attachments") {
            addJsonObject {
                put("fileName", "实验.pdf")
                put("sizeBytes", 123)
                put("url", "private-url")
            }
        }
    }

    private fun page(vararg items: JsonObject) = buildJsonObject {
        put("items", JsonArray(items.toList()))
        put("hasMore", true)
        put("nextCursor", "a+/=")
    }

    @Test
    fun candidateDecisionsRequireAllFieldsAndBothVersions() = runBlocking {
        val changed = buildJsonObject {
            include(item())
            put("type", "FIELD_CHANGE")
            put("status", "NEEDS_REVIEW")
            put("targetTaskId", job)
            putJsonObject("fields") { put("title", "新标题") }
            putJsonArray("fieldChanges") {
                addJsonObject { put("field", "title"); put("before", "旧标题"); put("after", "新标题") }
                addJsonObject { put("field", "deadlineDate"); put("after", "2031-05-08") }
            }
        }
        val sent = mutableListOf<Triple<String, JsonObject, String>>()
        val repo = SourceRepository(true, { true }, true, ingest = { path, body, key ->
            sent += Triple(path, body, key)
            buildJsonObject { include(changed); put("status", if (path.endsWith(":ignore")) "IGNORED" else "ACCEPTED") }
        }) { _, _, _ -> error("unexpected") }
        val candidate = changed.candidate(id)
        assertEquals("新标题", candidate.fields.value("title"))
        assertEquals("旧标题", candidate.changes.first().before?.jsonPrimitive?.content)
        assertTrue(runCatching { repo.decide(candidate, 7, mapOf("title" to false)) }.isFailure)
        assertTrue(sent.isEmpty())
        val choices = mapOf("title" to false, "deadlineDate" to true)
        assertEquals("ACCEPTED", repo.decide(candidate, 7, choices).status)
        repo.decide(candidate, 7, choices.toSortedMap())
        assertEquals(sent.first(), sent.last())
        val (path, body) = sent.first()
        assertEquals("/candidates/$candidateId/field-decisions", path)
        assertEquals("7", body.value("targetVersion"))
        assertEquals("4", body.value("candidateVersion"))
        assertEquals("REJECT", body.getValue("decisions").jsonObject.value("title"))
        assertEquals("IGNORED", repo.ignore(candidate).status)
        assertEquals("/candidates/$candidateId:ignore", sent.last().first)
    }

    @Test
    fun fieldsAliasesTimesAndAttachmentsAreBoundToTheRequestedSource() {
        val old = item().candidate(id)
        assertEquals(4L, old.version)
        assertNull(old.occurredAt)
        assertNull(old.occurredDate)
        assertTrue(old.isTest)
        assertEquals("<img src='data:untrusted'>", old.text)
        assertFalse(old.toString().contains("private-url"))
        assertEquals(123L, old.attachments.single().bytes)
        val newId = UUID.randomUUID().toString()
        val new = buildJsonObject {
            include(item())
            put("candidateId", newId)
            put("candidateVersion", 5)
            put("occurredAt", "2031-05-01T09:00:00+08:00")
        }.candidate(id)
        assertEquals(5L, new.version)
        assertEquals(newId, new.id)
        assertEquals(ZoneOffset.ofHours(8), new.occurredAt?.offset)
        val date = buildJsonObject { include(item()); put("occurredDate", "2031-05-01") }
        assertEquals(LocalDate.of(2031, 5, 1), date.candidate(id).occurredDate)
        assertNull(date.candidate(id).occurredAt)
        assertTrue(runCatching { item().candidate(newId) }.isFailure)
        assertTrue(runCatching {
            buildJsonObject { include(date); put("occurredAt", "2031-05-01T09:00:00Z") }.candidate(id)
        }.isFailure)
        assertTrue(runCatching {
            buildJsonObject { include(item()); put("occurredAt", "2031-05-01T09:00:00") }.candidate(id)
        }.isFailure)
    }

    @Test
    fun bothCursorsKeepTheSourceFilterAndDetailUsesCandidateId() = runBlocking {
        val requests = mutableListOf<String>()
        val repo = SourceRepository(false, { true }) { path, _, method ->
            assertEquals("GET", method)
            requests += path
            when {
                "cursor=" in path -> buildJsonObject { putJsonArray("items") {}; put("hasMore", false) }
                path.startsWith("/sources") -> page(source())
                path.startsWith("/candidates?") -> page(item())
                else -> item()
            }
        }
        val rows = repo.sources(null)
        assertFalse(rows.items.single().toString().contains("private"))
        repo.sources(rows.next)
        val candidates = repo.candidates(id, null)
        repo.candidates(id, candidates.next)
        repo.detail(candidates.items.single())
        assertEquals(listOf(
            "/sources?limit=20", "/sources?limit=20&cursor=a%2B%2F%3D",
            "/candidates?sourceId=$id&limit=20", "/candidates?sourceId=$id&limit=20&cursor=a%2B%2F%3D",
            "/candidates/$candidateId",
        ), requests)
    }

    @Test
    fun explicitDemoGateAndRealScopeWritesNeverIncludeSecrets() = runBlocking {
        val writes = mutableListOf<JsonObject>()
        val repo = SourceRepository(false, { true }) { _, json, method ->
            writes += requireNotNull(json)
            assertEquals(if (writes.size == 2) "PATCH" else "POST", method)
            buildJsonObject {
                include(source())
                put("externalAccountId", "school/account")
                putJsonObject("scope") { putJsonArray("courseIds") { add("7") } }
            }
        }
        assertTrue(runCatching { repo.save(demo, null) }.isFailure)
        assertFalse(demo.copy(type = SourceType.QQ).valid(true))
        assertFalse(demo.copy(account = "kaixu-test:other").valid(true))
        assertFalse(demo.copy(range = listOf("other")).valid(true))
        val real = demo.copy(account = "school/account", range = listOf("7"))
        val created = repo.save(real, null)
        repo.save(real.copy(name = "新名称"), created)
        assertEquals(setOf("displayName", "scope"), writes.last().keys)
        assertEquals(listOf("7"), created.config.range)
        assertFalse(writes.toString().contains("credential"))
        repo.save(real.copy(type = SourceType.WECHAT), null)
        assertTrue("groupIds" in writes.last().getValue("scope").jsonObject)
        assertTrue(runCatching { repo.save(real.copy(type = SourceType.QQ), null) }.isFailure)
        assertEquals(3, writes.size)
    }

    @Test
    fun retiredSourceRejectsEveryActionEvenWithStaleRunningState() = runBlocking(Dispatchers.Main) {
        val history = buildJsonObject {
            include(source(job))
            put("sourceType", "QQ")
            put("externalAccountId", "legacy")
            putJsonObject("scope") {
                putJsonArray("groupIds") { add("g") }
                putJsonArray("memberIds") { add("m") }
            }
        }
        val calls = mutableListOf<String>()
        val repo = SourceRepository(false, { true }, true, ingest = { _, _, _ -> error("unexpected ingest") }) { path, _, method ->
            calls += "$method $path"
            when (path) {
                "/sources?limit=20" -> page(history)
                "/candidates?sourceId=$id&limit=20" -> page(buildJsonObject {
                    include(item())
                    put("sourceType", "QQ")
                })
                else -> error(path)
            }
        }
        val model = SourceViewModel(repo)
        val old = checkNotNull(model.state.value.selected)
        val candidate = model.state.value.candidates.items.single()
        assertFalse(repo.enabled(old))
        assertFalse(old.canRetrieve)
        assertNull(model.state.value.progress)
        model.edit(false)
        assertFalse(model.state.value.editing)
        model.refresh()
        model.chat.open(old)
        assertFalse(model.chat.state.value.busy)
        assertNull(model.chat.state.value.source)
        assertTrue(runCatching { MessageFilter(old, "g", setOf("m"), 7) }.isFailure)
        for (action in SourceAction.entries) {
            model.act(old, action)
            assertTrue(runCatching { repo.act(old, action) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(runCatching { repo.save(old.config, old) }.isFailure)
        assertTrue(runCatching { repo.ignore(candidate) }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(listOf("GET /sources?limit=20", "GET /candidates?sourceId=$id&limit=20"), calls)
    }

    @Test
    fun deleteRefreshesWithoutSelectingAnotherSourceAndHistoryKeepsNullOrigin() = runBlocking(Dispatchers.Main) {
        val other = UUID.randomUUID().toString()
        val historical = buildJsonObject { include(item()); put("sourceId", JsonNull); put("sourceRecordKey", "stable") }
        assertTrue(runCatching { historical.candidate(id) }.isFailure)
        assertTrue(runCatching { JsonObject(historical - "sourceId").candidate(null) }.isFailure)
        val calls = mutableListOf<String>()
        var deleted = false
        val repository = SourceRepository(true, { true }) { path, body, method ->
            calls += "$method $path"
            assertNull(body)
            when (path) {
                "/sources?limit=20" -> if (deleted) page(source(key = other)) else page(source(job), source(key = other))
                "/sources/$id" -> { deleted = true; buildJsonObject {} }
                "/candidates?sourceId=$id&limit=20" -> page(item())
                "/candidates?limit=20" -> page(historical)
                "/candidates?limit=20&cursor=a%2B%2F%3D" -> buildJsonObject {
                    put("items", JsonArray(listOf(item(other))))
                    put("hasMore", false)
                }
                "/candidates/$candidateId" -> historical
                else -> error("unexpected call $path")
            }
        }
        val model = SourceViewModel(repository)
        val selected = checkNotNull(model.state.value.selected)
        model.delete(selected)
        model.delete(selected)
        assertEquals(listOf("GET /sources?limit=20", "GET /candidates?sourceId=$id&limit=20",
            "DELETE /sources/$id", "GET /sources?limit=20"), calls)
        assertEquals(other, model.state.value.sources.items.single().id)
        assertNull(model.state.value.selected)
        assertNull(model.state.value.progress)
        val history = repository.candidates(null, null)
        val prior = history.items.single()
        assertNull(prior.sourceId)
        assertEquals("stable", repository.detail(prior).recordKey)
        repository.candidates(null, history.next)
        assertEquals("GET /candidates?limit=20&cursor=a%2B%2F%3D", calls.last())
    }

    @Test
    fun detachedDeleteAndCancelledPreviewCannotPublishOrReload() = runBlocking(Dispatchers.Main) {
        var current = true
        lateinit var deletion: Continuation<JsonObject>
        lateinit var preview: Continuation<JsonObject>
        var lists = 0
        var deletes = 0
        val model = SourceViewModel(SourceRepository(true, { current }) { path, _, method ->
            when {
                path.startsWith("/sources?") -> { lists++; page(source(status = "REVOKED")) }
                path.startsWith("/candidates?") -> suspendCoroutine { preview = it }
                method == "DELETE" -> { deletes++; suspendCoroutine { deletion = it } }
                else -> error(path)
            }
        })
        val selected = checkNotNull(model.state.value.selected)
        model.delete(selected)
        model.delete(selected)
        preview.resume(page(item()))
        yield()
        assertTrue(model.state.value.candidates.items.isEmpty())
        current = false
        val prior = model.state.value
        deletion.resume(buildJsonObject {})
        yield()
        assertEquals(1, deletes)
        assertEquals(1, lists)
        assertEquals(prior, model.state.value)
    }

    @Test
    fun pausedCannotRetrieveAndJobChangedRefreshesWithoutCancellingReplacement() = runBlocking(Dispatchers.Main) {
        val next = UUID.randomUUID().toString()
        val operations = mutableListOf<String>()
        val repo = SourceRepository(true, { true }) { path, json, method ->
            when {
                path.startsWith("/sources?") -> page(source(job))
                path.startsWith("/candidates?") -> page(item())
                path.endsWith(":cancel") -> {
                    operations += "cancel"
                    assertEquals("POST", method)
                    assertEquals(buildJsonObject { put("jobId", job) }, json)
                    throw SyncProblem(409, "JOB_CHANGED")
                }
                path.endsWith("/status") -> {
                    operations += "status"
                    source(next)
                }
                else -> error("unexpected request")
            }
        }
        val model = SourceViewModel(repo)
        val rendered = requireNotNull(model.state.value.selected)
        model.act(rendered, SourceAction.CANCEL)
        val current = requireNotNull(model.state.value.selected)
        assertEquals(next, current.jobId)
        model.act(rendered, SourceAction.CANCEL)
        assertEquals(listOf("cancel", "status"), operations)
        assertNotNull(model.state.value.notice)
        assertTrue(runCatching { repo.act(current.copy(jobId = null), SourceAction.CANCEL) }.isFailure)
        assertTrue(runCatching {
            repo.act(current.copy(status = "PAUSED", jobStatus = "IDLE"), SourceAction.RETRIEVE)
        }.isFailure)
        model.select(null)
    }

    @Test
    fun cancelledPreviewAndExpiredMountCannotPublishEvenWithNonCooperativeTransport() = runBlocking(Dispatchers.Main) {
        var current = true
        val other = UUID.randomUUID().toString()
        lateinit var late: Continuation<JsonObject>
        val repo = SourceRepository(true, { current }) { path, _, _ ->
            when {
                path.startsWith("/sources?") -> page(source(), source(key = other))
                path.contains("sourceId=$id") -> suspendCoroutine { late = it }
                path.contains("sourceId=$other") -> page(item(other))
                else -> source(key = other).also { current = false }
            }
        }
        val model = SourceViewModel(repo)
        model.select(model.state.value.sources.items.last())
        late.resume(page(item()))
        yield()
        assertEquals(other, model.state.value.candidates.items.single().sourceId)
        assertTrue(runCatching { repo.status(other) }.exceptionOrNull() is CancellationException)
    }

    @Test
    fun clockStartsOnClickSurvivesPollAndStopsAtFailureAndCancellation() = runBlocking(Dispatchers.Main) {
        val clock = TestTimeSource()
        val submit = CompletableDeferred<JsonObject>()
        val failure = CompletableDeferred<JsonObject>()
        var posts = 0
        val repo = SourceRepository(true, { true }) { path, _, _ ->
            when {
                path.startsWith("/sources?") -> page(source())
                path.startsWith("/candidates?") -> page()
                path.endsWith(":retrieve") -> { posts++; submit.await() }
                path.endsWith(":cancel") -> buildJsonObject { include(source()); put("cancelledJobId", job) }
                path.endsWith("/status") -> failure.await()
                else -> error("unexpected")
            }
        }
        val model = SourceViewModel(repo, clock)
        fun progress() = checkNotNull(model.state.value.progress)
        fun act(action: SourceAction) = model.act(checkNotNull(model.state.value.selected), action)
        act(SourceAction.RETRIEVE)
        act(SourceAction.RETRIEVE)
        assertEquals(1, posts)
        assertEquals(RetrievalPhase.SUBMITTING, progress().phase)
        clock += 4.seconds
        assertEquals(4L, progress().seconds)
        submit.complete(source(job))
        yield()
        assertEquals(RetrievalPhase.RUNNING, progress().phase)
        clock += 25.seconds
        assertEquals(29L, progress().seconds)
        failure.complete(buildJsonObject {
            include(source(status = "ERROR"))
            put("lastErrorCode", "SOURCE_AUTH_FAILED")
            put("jobStatus", "FAILED")
            put("retryable", true)
        })
        withTimeout(5_000) { while (progress().active) delay(10) }
        clock += 3.seconds
        assertEquals(RetrievalPhase.FAILED, progress().phase)
        assertEquals(29L, progress().seconds)
        assertTrue(checkNotNull(model.state.value.selected).canRetrieve)
        act(SourceAction.RETRIEVE)
        assertEquals(2, posts)
        assertEquals(0L, progress().seconds)
        clock += 2.seconds
        act(SourceAction.CANCEL)
        clock += 7.seconds
        assertEquals(RetrievalPhase.CANCELLED, progress().phase)
        assertEquals(2L, progress().seconds)
        model.select(null)
        assertNull(model.state.value.progress)
    }

    @Test
    fun rejectedOrUnsentSubmissionsAndUnreadableAcknowledgementsRemainDistinct() = runBlocking(Dispatchers.Main) {
        val errors = listOf(
            SyncProblem(401, "SOURCE_AUTH_FAILED") to "重新授权",
            SyncProblem(409, "SOURCE_PAUSED") to "已暂停",
            SyncProblem(429, "RATE_LIMITED") to "频繁",
            ConnectException() to "未发出",
            null to "未自动重发",
        )
        for ((error, hint) in errors) {
            var posts = 0
            var reads = 0
            val repo = SourceRepository(true, { true }) { path, _, _ ->
                when {
                    path.startsWith("/sources?") -> page(source())
                    path.startsWith("/candidates?") -> page()
                    path.endsWith(":retrieve") -> {
                        posts++
                        if (error != null) throw error
                        source(job).let { JsonObject(it - "jobId") }
                    }
                    path.endsWith("/status") -> { reads++; throw SyncProblem(403, "FORBIDDEN") }
                    else -> error("unexpected")
                }
            }
            val model = SourceViewModel(repo)
            model.act(checkNotNull(model.state.value.selected), SourceAction.RETRIEVE)
            assertTrue(model.state.value.notice.orEmpty().contains(hint))
            assertEquals(1, posts)
            assertEquals(if (error is ConnectException) 0 else 1, reads)
            assertFalse(model.state.value.busy)
            assertFalse(checkNotNull(model.state.value.progress).active)
        }
    }

    @Test
    fun terminalStatusEnablesNewRequestWhileLastPreviewIsStillInFlight() = runBlocking(Dispatchers.Main) {
        var posts = 0
        var reads = 0
        val stale = CompletableDeferred<Continuation<JsonObject>>()
        val repo = SourceRepository(true, { true }) { path, _, _ ->
            when {
                path.startsWith("/sources?") -> page(source())
                path.startsWith("/candidates?") -> if (++reads == 2) suspendCoroutine { stale.complete(it) } else page(item())
                path.endsWith(":retrieve") -> { posts++; source(job) }
                path.endsWith("/status") -> source()
                path.endsWith(":cancel") -> buildJsonObject { include(source()); put("cancelledJobId", job) }
                else -> error("unexpected")
            }
        }
        val model = SourceViewModel(repo)
        fun act(action: SourceAction) = model.act(checkNotNull(model.state.value.selected), action)
        act(SourceAction.RETRIEVE)
        val previousPreview = withTimeout(5_000) { stale.await() }
        assertTrue(model.state.value.previewLoading)
        act(SourceAction.RETRIEVE)
        assertEquals(2, posts)
        assertTrue(checkNotNull(model.state.value.selected).running)
        act(SourceAction.CANCEL)
        previousPreview.resume(page())
        yield()
        assertEquals(candidateId, model.state.value.candidates.items.single().id)
        assertEquals(RetrievalPhase.CANCELLED, model.state.value.progress?.phase)
    }

    @Test
    fun lateStatusCannotCrossSelectionCancellationOrAccountChange() = runBlocking(Dispatchers.Main) {
        for (transition in listOf("switch", "cancel", "logout")) {
            val other = UUID.randomUUID().toString()
            var current = true
            val poll = CompletableDeferred<Continuation<JsonObject>>()
            val repo = SourceRepository(true, { current }) { path, _, _ ->
                when {
                    path.startsWith("/sources?") -> page(source(), source(key = other))
                    path.startsWith("/candidates?") -> page()
                    path.endsWith(":retrieve") -> source(job)
                    path.endsWith(":cancel") -> buildJsonObject { include(source()); put("cancelledJobId", job) }
                    path.endsWith("/status") -> suspendCoroutine { poll.complete(it) }
                    else -> error("unexpected")
                }
            }
            val model = SourceViewModel(repo)
            model.act(checkNotNull(model.state.value.selected), SourceAction.RETRIEVE)
            val late = withTimeout(5_000) { poll.await() }
            when (transition) {
                "switch" -> model.select(model.state.value.sources.items.last())
                "cancel" -> model.act(checkNotNull(model.state.value.selected), SourceAction.CANCEL)
                "logout" -> current = false
            }
            val snapshot = model.state.value
            late.resume(source(status = "ERROR"))
            yield()
            assertEquals(snapshot, model.state.value)
            if (transition == "switch") assertNull(snapshot.progress)
            model.select(null)
        }
    }

    @Test
    fun errorTextIsAllowlistedAndActionable() {
        assertTrue(sourceMessage("SOURCE_AUTH_FAILED").contains("重新授权"))
        assertTrue(sourceMessage("SOURCE_UNAVAILABLE").contains("稍后重试"))
        assertTrue(sourceMessage("SOURCE_NOT_CONFIGURED").contains("配置"))
        assertTrue(sourceMessage("SOURCE_BLOCKED").contains("受限"))
        assertFalse(sourceMessage("upstream-secret").contains("secret"))
        assertTrue(sourceMessage(null, 401).contains("登录"))
    }
}
