package com.kaixu.desktop

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.presentation.viewmodel.sources.SourceViewModel
import com.kaixu.desktop.presentation.viewmodel.sources.sourceMessage
import com.kaixu.desktop.sync.*
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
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
        for (type in listOf(SourceType.WECHAT, SourceType.QQ)) {
            repo.save(real.copy(type = type), null)
            assertTrue("groupIds" in writes.last().getValue("scope").jsonObject)
        }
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
    fun errorTextIsAllowlistedAndActionable() {
        assertTrue(sourceMessage("SOURCE_AUTH_FAILED").contains("重新授权"))
        assertTrue(sourceMessage("SOURCE_UNAVAILABLE").contains("稍后重试"))
        assertTrue(sourceMessage("SOURCE_NOT_CONFIGURED").contains("配置"))
        assertTrue(sourceMessage("SOURCE_BLOCKED").contains("受限"))
        assertFalse(sourceMessage("upstream-secret").contains("secret"))
        assertTrue(sourceMessage(null, 401).contains("登录"))
    }
}
