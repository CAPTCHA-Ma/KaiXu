package com.kaixu.desktop

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.presentation.viewmodel.sources.LocalSourceModel
import com.kaixu.desktop.sync.*
import java.net.URI
import java.util.UUID
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QqAuthorizationTest {
    private val url = "http://127.0.0.1:6099/webui/qq_login"

    private fun repository(bridge: LocalBridge, current: () -> Boolean = { true }) =
        SourceRepository(false, current, true, bridge) { _, _, _ -> error("Unexpected remote request") }

    @Test
    fun loginAndStatusMustMatchLoopbackProtocol() = runBlocking {
        SourceFixture().use { server ->
            val chat = LocalSourceModel(this, repository(server.bridge), { emptySet() }) { _, _ -> }
            suspend fun idle() = withTimeout(10_000) { while (chat.state.value.busy) delay(10) }
            val valid = server.loginReply
            for (bad in listOf(valid.replace("INTERACTIVE", "READY"), valid.replace("6099", "6100"),
                valid.replace("127.", "user@127."), valid.replace("qq_login", "qq_login?"),
                valid.replace("qq_login", "qq_login#"), valid.replace("qq_login", "qq_login/"))) {
                server.loginReply = bad
                chat.login { fail("Invalid page opened") }
                idle()
                assertTrue("已阻止" in chat.state.value.notice.orEmpty())
                assertFalse(chat.state.value.waiting)
            }
            server.loginReply = valid
            chat.login { error("private detail") }
            idle()
            assertTrue("默认浏览器" in chat.state.value.notice.orEmpty())
            assertFalse("private detail" in chat.state.value.toString())
            assertFalse(chat.state.value.waiting)
            assertTrue(server.statusRequests.isEmpty())

            for (failure in listOf(
                401 to """{"code":"SOURCE_AUTH_FAILED"}""",
                401 to """{"code":"OTHER","state":"SCAN_REQUIRED"}""",
                503 to """{"code":"SOURCE_UNAVAILABLE","state":"SCAN_REQUIRED"}""",
                200 to """{"state":"READY","platform":"WECHAT","accountId":"demo"}""",
                200 to """{"state":"READY","platform":"QQ","accountId":""}""",
                200 to """{"state":"INTERACTIVE","platform":"QQ","accountId":"demo"}""",
            )) {
                server.statusReply = failure
                chat.login { assertEquals(url, it.toString()) }
                idle()
                assertTrue(chat.state.value.waiting)
                chat.refreshScan()
                idle()
                assertFalse(chat.state.value.waiting)
                assertFalse(chat.state.value.ready)
                assertNotNull(chat.state.value.notice)
            }
            assertTrue(server.groupRequests.isEmpty())
        }
    }

    // Deliberately ignore cancellation until the test resumes the suspended HTTP substitute.
    private inner class ControlledBridge(delegate: LocalBridge) : LocalBridge by delegate {
        var logins = 0
        var checks = 0
        var groups = 0
        var hold = false
        var ready = false
        lateinit var late: Continuation<String>
        override suspend fun login(): URI {
            logins++
            return URI(url)
        }

        override suspend fun status(type: SourceType): String {
            checks++
            if (hold) return suspendCoroutine { late = it }
            if (!ready) throw SyncProblem(401, "SCAN_REQUIRED")
            return "demo"
        }

        override suspend fun groups(type: SourceType, account: String, cursor: String?, query: String): Page<Group> {
            groups++
            return Page(listOf(Group("g1", "课程讨论")))
        }
    }

    private fun TestScope.scenario(block: TestScope.(LocalSourceModel, ControlledBridge) -> Unit) {
        SourceFixture().use { server ->
            val bridge = ControlledBridge(server.bridge)
            val chat = LocalSourceModel(this, repository(bridge), { emptySet() }, testScheduler.timeSource) { _, _ -> }
            block(chat, bridge)
            chat.close()
        }
    }

    @Test
    fun explicitClickThenOneCheckPerTickAndOneGroupLoad() = runTest {
        scenario { chat, bridge ->
            chat.open(SourceType.QQ, null)
            advanceTimeBy(130_000)
            assertEquals(1, bridge.checks)
            assertEquals(0, bridge.logins)
            chat.login { error("browser failed") }
            advanceTimeBy(130_000)
            assertEquals(1, bridge.checks)
            chat.login {}
            runCurrent()
            chat.login { fail("Duplicate login") }
            assertEquals(2, bridge.logins)
            advanceTimeBy(2_000)
            assertEquals(1, bridge.checks)
            runCurrent()
            assertEquals(2, bridge.checks)
            assertTrue(chat.state.value.waiting)
            bridge.hold = true
            chat.refreshScan()
            chat.refreshScan()
            advanceTimeBy(8_000)
            runCurrent()
            assertEquals(3, bridge.checks)
            assertEquals(0, bridge.groups)
            bridge.late.resume("demo")
            runCurrent()
            assertFalse(chat.state.value.waiting)
            assertTrue(chat.state.value.ready)
            assertEquals("g1", chat.state.value.groups!!.items.single().id)
            advanceTimeBy(130_000)
            assertEquals(1, bridge.groups)
            assertEquals(3, bridge.checks)
        }
    }

    @Test
    fun deadlineIncludesPendingRequestAndManualRefreshDoesNotExtendIt() = runTest {
        scenario { chat, bridge ->
            chat.login {}
            advanceTimeBy(119_999)
            assertEquals(59, bridge.checks)
            bridge.hold = true
            chat.refreshScan()
            runCurrent()
            assertTrue(chat.state.value.waiting && chat.state.value.busy)
            advanceTimeBy(1)
            runCurrent()
            val timeout = chat.state.value
            assertFalse(timeout.waiting || timeout.busy || timeout.ready)
            assertTrue("手动刷新本机状态" in timeout.notice.orEmpty())
            bridge.late.resume("demo")
            advanceTimeBy(130_000)
            assertEquals(timeout, chat.state.value)
            assertEquals(60, bridge.checks)
            assertEquals(0, bridge.groups)
            bridge.hold = false
            bridge.ready = true
            chat.open(SourceType.QQ, null)
            runCurrent()
            assertTrue(chat.state.value.ready)
            assertEquals(1, bridge.groups)
        }
    }

    @Test
    fun detachedAccountOrLateLoginCannotStartOrContinueWaiting() = runTest {
        SourceFixture().use { server ->
            var current = true
            lateinit var login: Continuation<URI>
            val controlled = ControlledBridge(server.bridge)
            val bridge = object : LocalBridge by controlled {
                override suspend fun login(): URI = suspendCoroutine { login = it }
            }
            val chat = LocalSourceModel(this, repository(bridge) { current }, { emptySet() },
                testScheduler.timeSource) { _, _ -> }
            chat.login { fail("Late login opened browser") }
            runCurrent()
            chat.close()
            login.resume(URI(url))
            advanceTimeBy(130_000)
            assertEquals(0, controlled.checks)

            controlled.hold = true
            chat.login {}
            runCurrent()
            login.resume(URI(url))
            advanceTimeBy(2_001)
            assertTrue(chat.state.value.waiting)
            current = false
            controlled.late.resume("demo")
            runCurrent()
            assertFalse(chat.state.value.waiting || chat.state.value.ready)
            advanceTimeBy(130_000)
            assertEquals(1, controlled.checks)
            assertEquals(0, controlled.groups)
        }
    }

    @Test
    fun cancelSwitchSourceOrAccountAndLeaveDiscardLateReady() = runTest {
        val other = Source(UUID.randomUUID().toString(),
            SourceConfig(SourceType.QQ, "other", "小组", listOf("g1"), listOf("u1")),
            false, "CONNECTED", "IDLE", null, null, null, false, false, false, emptyList())
        for (action in listOf("cancel", "switch", "account", "leave", "restart")) {
            scenario { chat, bridge ->
                bridge.hold = true
                chat.login {}
                advanceTimeBy(2_001)
                bridge.hold = false
                when (action) {
                    "cancel" -> chat.cancel()
                    "switch" -> chat.open(SourceType.WECHAT, null)
                    "account" -> {
                        bridge.ready = true
                        chat.open(SourceType.QQ, other)
                    }
                    "leave" -> chat.close()
                    "restart" -> {
                        chat.cancel()
                        chat.login {}
                    }
                }
                runCurrent()
                val after = chat.state.value
                assertEquals(action == "restart", after.waiting)
                assertFalse(after.ready)
                val count = bridge.checks
                bridge.late.resume("demo")
                runCurrent()
                assertEquals(after, chat.state.value)
                if (action == "restart") chat.cancel()
                advanceTimeBy(130_000)
                assertEquals(count, bridge.checks)
                assertEquals(0, bridge.groups)
            }
        }
    }
}
