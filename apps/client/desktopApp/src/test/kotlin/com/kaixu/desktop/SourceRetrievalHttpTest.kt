package com.kaixu.desktop

import com.kaixu.desktop.presentation.viewmodel.sources.SourceViewModel
import com.kaixu.desktop.presentation.viewmodel.sources.RetrievalPhase
import com.kaixu.desktop.sync.*
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Only synthetic data. No system API endpoint, real token, proxy fixture or persistent device ID. */
class SourceRetrievalHttpTest {
    private enum class Mode {
        CUT_REUSED, LOST_RUNNING, LOST_IDLE, BAD_JSON, AUTH, PAUSED, LIMITED,
        GATEWAY_IDLE, GATEWAY_RUNNING, GATEWAY_BUSINESS,
    }

    private class Endpoint(val mode: Mode) : AutoCloseable {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool()
        private val id = UUID.randomUUID()
        val accepted = AtomicInteger()
        val dropped = AtomicInteger()
        val rejected = AtomicInteger()
        val statuses = AtomicInteger()
        val candidates = AtomicInteger()
        val idleCloses = AtomicInteger()
        @Volatile private var job: UUID? = null

        init {
            pool.submit {
                while (!server.isClosed) {
                    val socket = server.accept()
                    pool.submit { socket.use(::serve) }
                }
            }
        }

        fun model(): SourceViewModel {
            val api = DesktopApi("http://127.0.0.1:${server.localPort}", syntheticSources = true) { "unused" }
            val session = DesktopSession(api, buildJsonObject {
                putJsonObject("user") { put("id", UUID.randomUUID().toString()) }
                put("accessToken", "synthetic")
                put("refreshToken", "unused")
            })
            return SourceViewModel(session.sourceRepository { true })
        }

        private fun source() = buildJsonObject {
            put("id", id.toString())
            put("displayName", "示例课程")
            put("sourceType", "CANVAS")
            put("externalAccountId", "school")
            putJsonObject("scope") { putJsonArray("courseIds") { add("8") } }
            put("hasCredential", true)
            put("status", "CONNECTED")
            put("jobStatus", if (job == null) "IDLE" else "RUNNING")
            job?.let { put("jobId", it.toString()) }
        }

        private fun serve(socket: Socket) {
            socket.soTimeout = 500
            val reader = socket.getInputStream().bufferedReader()
            val output = socket.getOutputStream()
            var reused = false
            try {
                while (true) {
                    val line = reader.readLine()?.substringBefore(" HTTP/") ?: return
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    var status = "200 OK"
                    val body = when (line) {
                        "GET /sources?limit=20" -> """{"items":[${source()}]}"""
                        "GET /candidates?sourceId=$id&limit=20" -> {
                            candidates.incrementAndGet()
                            """{"items":[]}"""
                        }
                        "GET /sources/$id/status" -> {
                            val poll = statuses.incrementAndGet()
                            if (mode !in setOf(Mode.LOST_RUNNING, Mode.GATEWAY_RUNNING) || poll > 1) job = null
                            source().toString()
                        }
                        "POST /sources/$id:retrieve" -> {
                            // Simulate a dropped old connection at handoff, before the application receives the POST.
                            if (mode == Mode.CUT_REUSED && reused && accepted.get() > 0) {
                                dropped.incrementAndGet()
                                return
                            }
                            if (mode in setOf(Mode.AUTH, Mode.PAUSED, Mode.LIMITED, Mode.GATEWAY_BUSINESS)) {
                                rejected.incrementAndGet()
                            } else {
                                accepted.incrementAndGet()
                                job = UUID.randomUUID()
                                status = "202 Accepted"
                            }
                            when (mode) {
                                Mode.GATEWAY_IDLE, Mode.GATEWAY_RUNNING, Mode.GATEWAY_BUSINESS -> {
                                    status = "504 Gateway Timeout"
                                    when (mode) {
                                        Mode.GATEWAY_RUNNING -> "<html>timeout</html>"
                                        Mode.GATEWAY_BUSINESS -> """{"code":"SOURCE_UNAVAILABLE"}"""
                                        else -> """{"code":"HTTP_ERROR"}"""
                                    }
                                }
                                Mode.AUTH -> {
                                    status = "401 Unauthorized"
                                    """{"code":"SOURCE_AUTH_FAILED"}"""
                                }
                                Mode.PAUSED -> {
                                    status = "409 Conflict"
                                    """{"code":"SOURCE_PAUSED"}"""
                                }
                                Mode.LIMITED -> {
                                    status = "429 Too Many Requests"
                                    """{"code":"RATE_LIMITED"}"""
                                }
                                Mode.LOST_RUNNING, Mode.LOST_IDLE -> return
                                Mode.BAD_JSON -> "{"
                                Mode.CUT_REUSED -> source().toString()
                            }
                        }
                        else -> return
                    }.toByteArray()
                    output.write(("HTTP/1.1 $status\r\nContent-Length: ${body.size}\r\n\r\n").toByteArray())
                    output.write(body)
                    output.flush()
                    reused = true
                }
            } catch (_: SocketTimeoutException) {
                idleCloses.incrementAndGet()
            } catch (_: IOException) {
                // A cancelled or single-use client may have closed the connection.
            }
        }

        override fun close() {
            server.close()
            pool.shutdownNow()
        }
    }

    private suspend fun SourceViewModel.ready() = withTimeout(10_000) {
        while (state.value.let { it.busy || it.listing || it.previewLoading || it.selected?.running != false }) delay(10)
        checkNotNull(state.value.selected)
    }

    @Test
    fun firstImmediateAndAfterKeepAlive() = runBlocking(Dispatchers.Main) {
        Endpoint(Mode.CUT_REUSED).use { endpoint ->
            val model = endpoint.model()
            repeat(3) { i ->
                val previous = model.ready()
                if (i == 2) {
                    val closes = endpoint.idleCloses.get()
                    val idleMs = System.getenv("KAIXU_TEST_IDLE_MS")?.toLong() ?: 1000L
                    delay(idleMs)
                    assertTrue(endpoint.idleCloses.get() > closes)
                    println("idleMs=$idleMs")
                }
                model.act(previous, SourceAction.RETRIEVE)
                val result = model.ready()
                println("round=${i + 1} accepted=${endpoint.accepted} cut=${endpoint.dropped} status=${endpoint.statuses} candidates=${endpoint.candidates} idleCloses=${endpoint.idleCloses} notice=${model.state.value.notice}")
                assertEquals(i + 1, endpoint.accepted.get())
                assertEquals(0, endpoint.dropped.get())
                assertEquals(i + 1, endpoint.statuses.get())
                assertEquals(i + 2, endpoint.candidates.get())
                assertNull(model.state.value.notice)
                assertEquals(listOf("8"), result.config.range)
            }
        }
    }

    @Test
    fun providerRejectionsAreNotRefreshedOrReplayedBySession() = runBlocking(Dispatchers.Main) {
        for ((mode, message) in mapOf(Mode.AUTH to "重新授权", Mode.PAUSED to "已暂停", Mode.LIMITED to "频繁")) {
            Endpoint(mode).use { endpoint ->
                val model = endpoint.model()
                model.act(model.ready(), SourceAction.RETRIEVE)
                model.ready()
                assertEquals(0, endpoint.accepted.get())
                assertEquals(1, endpoint.rejected.get())
                assertTrue(model.state.value.notice.orEmpty().contains(message))
            }
        }
    }

    @Test
    fun gatewayTimeoutReconcilesWithoutAssumingRejectionOrReplaying() = runBlocking(Dispatchers.Main) {
        for (mode in listOf(Mode.GATEWAY_IDLE, Mode.GATEWAY_RUNNING, Mode.GATEWAY_BUSINESS)) {
            Endpoint(mode).use { endpoint ->
                val model = endpoint.model()
                model.act(model.ready(), SourceAction.RETRIEVE)
                model.ready()
                val ui = model.state.value
                assertEquals(1, endpoint.accepted.get() + endpoint.rejected.get())
                assertEquals(if (mode == Mode.GATEWAY_RUNNING) 2 else 1, endpoint.statuses.get())
                assertTrue(endpoint.candidates.get() >= 2)
                when (mode) {
                    Mode.GATEWAY_IDLE -> {
                        assertEquals(RetrievalPhase.UNKNOWN, ui.progress?.phase)
                        assertTrue(ui.notice.orEmpty().contains("未自动重发"))
                    }
                    Mode.GATEWAY_RUNNING -> {
                        assertEquals(RetrievalPhase.ENDED, ui.progress?.phase)
                        assertNull(ui.notice)
                    }
                    Mode.GATEWAY_BUSINESS -> {
                        assertEquals(RetrievalPhase.FAILED, ui.progress?.phase)
                        assertTrue(ui.notice.orEmpty().contains("来源暂时无法连接"))
                    }
                    else -> error("unexpected mode")
                }
            }
        }
    }

    @Test
    fun lostReplyWhileRunningOrAlreadyIdleAndBroken202NeverReplay() = runBlocking(Dispatchers.Main) {
        for (mode in listOf(Mode.LOST_RUNNING, Mode.LOST_IDLE, Mode.BAD_JSON)) {
            Endpoint(mode).use { endpoint ->
                val model = endpoint.model()
                model.act(model.ready(), SourceAction.RETRIEVE)
                model.ready()
                println("mode=$mode accepted=${endpoint.accepted} status=${endpoint.statuses}")
                assertEquals(1, endpoint.accepted.get())
                assertEquals(if (mode == Mode.LOST_RUNNING) 2 else 1, endpoint.statuses.get())
                assertFalse(model.state.value.notice.orEmpty().contains("无法完成操作"))
                if (mode != Mode.LOST_RUNNING) assertTrue(model.state.value.notice.orEmpty().contains("未自动重发"))
            }
        }
    }
}
