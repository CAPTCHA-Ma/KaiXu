package com.kaixu.desktop

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.presentation.viewmodel.sources.*
import com.kaixu.desktop.sync.*
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SourceDiscoveryTest {
    private val config = SourceConfig(SourceType.QQ, "demo", "小组", listOf("g1"), listOf("u1"))
    private val source = Source(UUID.randomUUID().toString(), config, false, "CONNECTED", "IDLE", null,
        null, null, false, false, false, emptyList())
    private val window = MessageFilter(source, "g1", setOf("u1"), 7)
    private val row = LocalMessage("m1", "demo", "g1", "u1", "示例甲", window.until.minusMinutes(1),
        "只在本机", listOf(LocalFile("f1", "课堂.pdf", 123, FileState.AVAILABLE)))

    @Test
    fun canonicalLocalLoginOnly() {
        val url = "http://127.0.0.1:6099/webui/qq_login"
        assertEquals(url, loginPage(url, 6099).toString())
        for (bad in listOf("$url?key=bad", "$url#bad", "$url/", url.replace("6099", "6098"),
            url.replace("http:", "https:"), url.replace("127.0.0.1", "example.test"),
            url.replace("127", "user@127"), url.replace("webui", "a/../webui"),
            url.replace("127.0.0.1", "localhost"))) {
            assertThrows(SyncProblem::class.java) { loginPage(bad, 6099) }
        }
        assertThrows(SyncProblem::class.java) { loginPage(url, null) }
    }

    @Test
    fun credentialsOnlyOnExplicitSecureWriteAndNoMixedScope() = runBlocking {
        val canvas = SourceConfig(SourceType.CANVAS, "school", "课程", emptyList())
        assertFalse(canvas.valid(false))
        assertTrue(canvas.valid(false, discovering = true))
        for (n in listOf(1, 20, 21)) assertEquals(n <= 20, canvas.copy(range = (1..n).map(Int::toString)).valid(false))
        for (bad in listOf("0", "001", "-1", "a", "1 ", "https://example.test"))
            assertFalse(canvas.copy(range = listOf(bad)).valid(false))
        val api = DesktopApi("http://127.0.0.1:8000/api/v1", bridge = null)
        assertFalse(api.secureSources)
        val insecure = SourceRepository(false, { true }) { _, _, _ -> error("Unexpected HTTP") }
        assertTrue(runCatching { insecure.save(canvas, null, UUID.randomUUID().toString()) }
            .exceptionOrNull() is IllegalArgumentException)
        val credential = UUID.randomUUID().toString()
        val writes = mutableListOf<Set<String>>()
        val secure = SourceRepository(true, { true }, true) { path, json, _ ->
            if (json != null) writes.add(json.keys)
            buildJsonObject {
                put("sourceId", source.id)
                put("sourceType", "CANVAS")
                put("externalAccountId", "school")
                put("displayName", "课程")
                put("status", "CONNECTED")
                put("hasCredential", true)
                put("credential", credential)
                putJsonObject("scope") { if (path.endsWith("/status")) putJsonArray("memberIds") {} }
                putJsonArray("warnings") {
                    addJsonObject { put("resource", "quizzes"); put("status", 403); put("count", 2) }
                    addJsonObject { put("resource", credential); put("status", 404); put("count", 1) }
                }
            }
        }
        assertTrue(runCatching { secure.save(canvas.copy(account = DEMO_ACCOUNT, range = listOf("ok")), null, credential) }.isFailure)
        val created = secure.save(canvas, null, credential)
        assertFalse(created.canRetrieve)
        assertFalse(created.toString().contains(credential))
        assertEquals(1, created.warnings.size)
        assertTrue(secure.status(source.id).hasOtherScope)
        secure.save(canvas, created, credential)
        secure.save(canvas.copy(range = listOf("101")), created)
        assertEquals(setOf("credential"), writes[1])
        assertEquals(setOf("scope", "displayName"), writes[2])
    }

    @Test
    fun memberFiltersShanghaiLimitsAndConfirmationWhitelist() {
        assertFalse(config.copy(account = "school/account").valid(false))
        assertTrue(config.copy(account = "school/account", memberIds = emptyList()).valid(false))
        val member = GroupMember("id1", "名字", "名片", "member", "wx1", "备注")
        for (query in listOf("名字", "ID1", "名片", "备注", "wx1")) assertTrue(member.matches(query))
        assertFalse(member.matches("未知"))
        assertEquals(8 * 3600, window.until.offset.totalSeconds)
        for (days in listOf(0, 1, 7, 90, 91)) {
            assertEquals(days in 1..90, runCatching {
                MessageFilter(source.copy(config = config.copy(days = days)), "g1", setOf("u1"), days)
            }.isSuccess)
        }
        assertTrue(window.contains(row.copy(at = window.from)))
        assertTrue(window.contains(row.copy(at = window.until)))
        for (wrong in listOf(row.copy(at = window.until.plusNanos(1)), row.copy(at = window.from.minusNanos(1)),
            row.copy(groupId = "g2"), row.copy(account = "else"), row.copy(senderId = "u2"))) {
            assertFalse(window.contains(wrong))
            assertThrows(IllegalArgumentException::class.java) {
                selectedBatch(source, window, listOf(wrong), mapOf("m1" to MessageDraft("练习")))
            }
        }
        for (bad in listOf("CON.txt", "COM0", "LPT²", "a/b", "c:\\temp", "data:stream", "x.", "..")) {
            assertFalse(safeFileName(bad))
        }
        for (file in listOf(row.files.single().copy(id = "https://example.test"),
            row.files.single().copy(contentType = "file:/temp"), row.files.single().copy(name = "../other"))) {
            assertThrows(IllegalArgumentException::class.java) {
                selectedBatch(source, window, listOf(row.copy(files = listOf(file))), mapOf("m1" to MessageDraft("练习")))
            }
        }
        val batch = selectedBatch(source, window, listOf(row), mapOf("m1" to MessageDraft("练习")))
        assertFalse(batch.toString().contains(row.text))
        assertFalse("status" in batch.toString())
        assertTrue("senderName" in batch.toString())
        assertFalse(validTitle("https://example.test"))
        fun many(n: Int, files: List<LocalFile> = row.files) = (1..n).map { row.copy(id = it.toString(), files = files) }
            .let { selectedBatch(source, window, it, it.associate { r -> r.id to MessageDraft("练习") }) }
        assertEquals(200, many(200)["records"]!!.jsonArray.size)
        assertThrows(SyncProblem::class.java) { many(201) }
        assertThrows(SyncProblem::class.java) {
            many(200, List(40) { row.files.single().copy(id = "$it", name = "名".repeat(120)) })
        }
    }

    @Test
    fun localLoginDoesNotGrantReadAndErrorsAreSafe() = runBlocking {
        SourceFixture().use { server ->
            val repo = SourceRepository(false, { true }, true, server.bridge) { _, _, _ -> error("Unexpected") }
            val chat = LocalSourceModel(this, repo, { emptySet() }) { _, _ -> }
            suspend fun idle() = withTimeout(15_000) { while (chat.state.value.busy) delay(10) }
            chat.open(SourceType.QQ, null)
            idle()
            assertTrue("SCAN_REQUIRED" in chat.state.value.notice.orEmpty())
            assertEquals(0, server.loginCount)
            var opened = false
            chat.login { opened = true }
            idle()
            assertTrue(opened)
            assertEquals(1, server.loginCount)
            assertFalse(chat.state.value.ready)
            assertNull(chat.state.value.groups)
            for (code in listOf("SOURCE_NOT_CONFIGURED", "SOURCE_AUTH_FAILED", "SOURCE_UNAVAILABLE", "SOURCE_BLOCKED")) {
                server.error = code
                chat.open(SourceType.QQ, null)
                idle()
                assertTrue(code in chat.state.value.notice.orEmpty())
                assertFalse("untrusted" in chat.state.value.toString())
            }
            server.error = null
            server.userReady = true
            chat.open(SourceType.QQ, null)
            idle()
            assertTrue(chat.state.value.ready)
            assertEquals(2, chat.state.value.groups!!.items.size)
            server.verifyClean(chat.state.value.toString())
        }
    }

    @Test
    fun groupsSearchBindsCursorFiltersOldPagesAndPreservesAuthFailure() = runBlocking {
        SourceFixture().use { server ->
            server.userReady = true
            val repo = SourceRepository(false, { true }, true, server.bridge) { _, _, _ -> error("Unexpected") }
            val chat = LocalSourceModel(this, repo, { emptySet() }) { _, _ -> }
            suspend fun idle(): LocalState = withTimeout(10_000) {
                while (chat.state.value.busy) delay(10)
                chat.state.value
            }
            server.groupMode = "pages"
            chat.open(SourceType.WECHAT, null)
            idle()
            chat.groupQuery("  lab  ")
            chat.searchGroups()
            assertTrue(idle().groups!!.items.isEmpty())
            chat.moreGroups()
            val group = idle().groups!!.items.single()
            assertEquals("G2", group.id)
            assertEquals(listOf("lab" to null, "lab" to "a+=/"), server.groupRequests.takeLast(2))
            chat.choose(group)
            idle()
            chat.query("助教")
            chat.search()
            assertEquals("u1", idle().members!!.items.single().id)
            chat.member("u1")
            chat.groupQuery("g2")
            assertTrue(chat.state.value.selected.isEmpty())
            assertNull(chat.state.value.group)
            chat.moreGroups()
            server.groupMode = "legacy"
            chat.searchGroups()
            assertTrue(idle().localGroupSearch)
            chat.moreGroups()
            assertEquals(group, idle().groups!!.items.single())
            assertEquals(listOf("g2" to null, null to null, null to "a+=/"), server.groupRequests.takeLast(3))
            chat.groupQuery("")
            assertEquals("g1", idle().groups!!.items.single().id)
            assertEquals(null to null, server.groupRequests.last())
            server.groupMode = "expired"
            chat.groupQuery("g")
            chat.searchGroups()
            idle()
            chat.moreGroups()
            assertTrue("筛选条件" in idle().notice.orEmpty())
            assertEquals("g" to "a+=/", server.groupRequests.last())
            server.groupMode = "auth"
            chat.searchGroups()
            val failed = idle()
            assertFalse(failed.ready)
            assertNull(failed.groups)
            assertTrue("SOURCE_AUTH_FAILED" in failed.notice.orEmpty())
            assertEquals("g" to null, server.groupRequests.last())
        }
    }

    @Test
    fun lateGroupPageDoesNotOverwriteANewQueryOrPlatform() = runBlocking {
        SourceFixture().use { server ->
            server.userReady = true
            lateinit var pending: Continuation<Page<Group>>
            val bridge = object : LocalBridge by server.bridge {
                override suspend fun groups(type: SourceType, account: String, cursor: String?, query: String): Page<Group> =
                    if (query == "old") suspendCoroutine { pending = it } else Page(listOf(Group("new", type.name)))
            }
            val repo = SourceRepository(false, { true }, true, bridge) { _, _, _ -> error("Unexpected") }
            val chat = LocalSourceModel(this, repo, { emptySet() }) { _, _ -> }
            suspend fun idle() = withTimeout(10_000) { while (chat.state.value.busy) delay(10) }
            chat.open(SourceType.WECHAT, null)
            idle()
            for (switch in listOf(false, true)) {
                chat.groupQuery("old")
                chat.searchGroups()
                yield()
                if (switch) chat.open(SourceType.QQ, null) else {
                    chat.groupQuery("new")
                    chat.searchGroups()
                }
                idle()
                pending.resume(Page(listOf(Group("old", "old")), "stale"))
                yield()
                val state = chat.state.value
                assertEquals(if (switch) "" else "new", state.groupQuery)
                val groups = checkNotNull(state.groups)
                assertEquals(if (switch) "QQ" else "WECHAT", groups.items.single().name)
                assertNull(groups.next)
            }
        }
    }

    @Test
    fun receiveHasNoPathValidatesReceiptAndCancelUsesOriginalRequest() = runBlocking {
        SourceFixture().use { server ->
            val bridge = server.bridge
            val first = bridge.messages(window, null).items.first()
            for ((code, state) in mapOf("FILE_EXISTS" to FileState.EXISTS, "FILE_INVALID" to FileState.INVALID,
                "FILE_AMBIGUOUS" to FileState.AMBIGUOUS, "FILE_EXPIRED" to FileState.EXPIRED,
                "FILE_MISSING" to FileState.MISSING, "size" to FileState.INVALID, null to FileState.VERIFIED)) {
                server.fileError = code
                assertEquals(state, bridge.receive(window, first, first.files.single(), true))
                assertFalse(server.lastAuto)
            }
            val wechat = window.copy(source = source.copy(config = config.copy(type = SourceType.WECHAT)))
            bridge.receive(wechat, first, first.files.single(), true)
            assertTrue(server.lastAuto)
            server.slow = true
            val job = launch(Dispatchers.Default) { bridge.messages(window, null) }
            assertTrue(server.delayed.await(10, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue(server.cancelled.await(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun staleGroupSearchOrDetachedMountCannotPublish() = runBlocking {
        SourceFixture().use { server ->
            var current = true
            server.userReady = true
            lateinit var late: Continuation<Page<LocalMessage>>
            val fake = object : LocalBridge by server.bridge {
                override suspend fun messages(filter: MessageFilter, cursor: String?) = suspendCoroutine { late = it }
            }
            val repo = SourceRepository(false, { current }, true, fake) { _, _, _ -> error("Unexpected") }
            val chat = LocalSourceModel(this, repo, { emptySet() }) { _, _ -> }
            suspend fun idle() = withTimeout(15_000) { while (chat.state.value.busy) delay(10) }
            chat.open(SourceType.QQ, source)
            idle()
            val groups = chat.state.value.groups!!.items
            for (action in 1..4) {
                chat.choose(groups.first())
                idle()
                chat.preview()
                yield()
                when (action) {
                    1 -> chat.choose(groups.last())
                    2 -> chat.query("新条件")
                    3 -> chat.cancel()
                    4 -> current = false
                }
                late.resume(Page(listOf(row)))
                yield()
                assertNull(chat.state.value.messages)
                chat.close()
                if (current) {
                    chat.open(SourceType.QQ, source)
                    idle()
                }
            }
        }
    }
}
