package com.kaixu.desktop

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.sync.*
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Synthetic loopback only. Deliberately lose responses after recording the request. */
class DesktopWriteHttpTest {
    private val id = UUID.randomUUID().toString()
    private val key = UUID.randomUUID().toString()
    private val payload = buildJsonObject { put("title", "合成标题") }

    private data class Request(val line: String, val key: String?, val body: String, val auth: String?, val reused: Boolean)

    private class Server : AutoCloseable {
        private val listener = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool()
        val api = DesktopApi("http://127.0.0.1:${listener.localPort}/api/v1", syntheticSources = true) { "unused" }
        val session = DesktopSession(api, buildJsonObject {
            putJsonObject("user") { put("id", UUID.randomUUID().toString()) }
            put("accessToken", "synthetic")
            put("refreshToken", "unused")
        })
        val requests = CopyOnWriteArrayList<Request>()
        val idleCloses = AtomicInteger()
        val receipts = java.util.concurrent.ConcurrentHashMap<String, Request>()
        @Volatile var fault = ""
        @Volatile var reply = "{}"

        init {
            pool.submit {
                while (!listener.isClosed) {
                    val socket = listener.accept()
                    pool.submit { socket.use(::serve) }
                }
            }
        }

        private fun serve(socket: Socket) {
            socket.soTimeout = 5000
            val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val output = socket.getOutputStream()
            var reused = false
            try {
                while (true) {
                    val line = reader.readLine() ?: return
                    val headers = generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val length = headers["content-length"]?.toInt() ?: 0
                    val body = ByteArray(length) { reader.read().toByte() }.decodeToString()
                    val req = Request(line, headers["idempotency-key"], body, headers["authorization"], reused)
                    requests += req
                    val first = req.key?.let { receipts.putIfAbsent(it, req) == null } ?: true
                    when (fault) {
                        "drop" -> return
                        "lost" -> if (first) return
                        "reset" -> if (first) {
                            socket.setSoLinger(true, 0)
                            return
                        }
                        "partial" -> return output.write("HTTP/1.1 200 OK\r\nContent-Length: 50\r\n\r\n{".toByteArray())
                        "status" -> return output.write("HTTP/1.1 2".toByteArray())
                        "stall" -> { reader.read(); return }
                    }
                    val status = when {
                        fault == "problem" -> "409 Conflict"
                        fault == "redirect" -> "307 Temporary Redirect\r\nLocation: /different"
                        line.startsWith("DELETE") && fault != "wrong" -> "204 No Content"
                        else -> "200 OK"
                    }
                    val bytes = if (status.startsWith("204")) byteArrayOf() else reply.toByteArray()
                    output.write(("HTTP/1.1 $status\r\nContent-Length: ${bytes.size}\r\n\r\n").toByteArray())
                    output.write(bytes)
                    output.flush()
                    socket.soTimeout = 500
                    reused = true
                }
            } catch (_: SocketTimeoutException) {
                idleCloses.incrementAndGet()
            } catch (_: IOException) {
                // Client cancellation closes the socket.
            }
        }

        suspend fun idle() {
            val before = idleCloses.get()
            api.send("/warm")
            api.send("/warm")
            assertTrue(requests.last().reused)
            withTimeout(5000) { while (idleCloses.get() == before) delay(10) }
        }

        override fun close() {
            listener.close()
            pool.shutdownNow()
        }
    }

    @Test
    fun canvasWechatFirstInvitationAndDeleteAfterIdleUseFreshHttp11() = runBlocking {
        Server().use { server ->
            val session = server.session
            val repository = session.sourceRepository { true }
            val config = SourceConfig(SourceType.CANVAS, "school", "课程", listOf("1"))
            val canvas = Source(id, config, false, "CONNECTED", "IDLE", null, null, null, false, false, true, emptyList())
            server.idle()
            server.reply = """{"id":"$id","sourceType":"CANVAS","externalAccountId":"school","displayName":"课程","status":"CONNECTED"}"""
            repository.save(config, canvas, "synthetic")
            server.idle()
            val chat = canvas.copy(config = SourceConfig(SourceType.WECHAT, "demo", "合成", listOf("g"), listOf("u")))
            val filter = MessageFilter(chat, "g", setOf("u"), 7)
            val row = LocalMessage("m", "demo", "g", "u", "示例甲", filter.until, "仅本机", emptyList())
            server.reply = """{"candidateIds":["$id"]}"""
            val checked = mapOf("m" to MessageDraft("标题", row.text, sendBody = false))
            assertEquals(listOf(id), repository.syncSelected(chat, filter, listOf(row), checked, UUID.fromString(key)))
            server.idle()
            server.reply = """{"invitationId":"$id","token":"test-only"}"""
            assertEquals("test-only", session.createInvitation(id).value("token"))
            server.idle()
            repository.delete(canvas)
            // A still-live read socket must also stay out of the write path.
            server.api.send("/warm")
            repository.delete(chat)
            val writes = server.requests.filterNot { it.line.startsWith("GET") }
            assertEquals(listOf("PATCH /sources/$id", "POST /sources/$id:ingest",
                "POST /workspaces/$id/invitations", "DELETE /sources/$id", "DELETE /sources/$id")
                .map { it.replace(" /", " /api/v1/") + " HTTP/1.1" }, writes.map { it.line })
            assertTrue(writes.all { !it.reused && it.auth == "Bearer synthetic" })
            assertEquals("""{"credential":"synthetic"}""", writes[0].body)
            assertNull(writes[0].key)
            assertEquals(key, writes[1].key)
            assertFalse("仅本机" in writes[1].body)
            assertTrue("标题" in writes[1].body)
            assertNotNull(writes[2].key)
            assertTrue(writes.takeLast(2).all { it.key == null && it.body.isEmpty() })
        }
    }

    @Test
    fun lostReceiptUsesOneIdenticalRetryAndOneEffect() = runBlocking {
        for (fault in listOf("lost", "reset")) Server().use { server ->
            server.fault = fault
            server.reply = """{"invitationId":"$id"}"""
            val result = server.session.createInvitation(id)
            assertEquals(id, result.value("invitationId"))
            assertNull(result.value("token"))
            server.session.authed("/sources/$id:ingest", payload, "POST", key)
            server.session.authed("/resources/$id", payload, "PATCH", UUID.randomUUID().toString())
            server.session.revokeInvitation(id, id)
            assertEquals(4, server.receipts.size)
            assertEquals(8, server.requests.size)
            for (pair in server.requests.chunked(2)) {
                assertEquals(pair.first(), pair.last())
                assertFalse(pair.first().reused)
            }
        }
        Server().use { server ->
            server.fault = "drop"
            assertTrue(runCatching { server.session.createInvitation(id) }.exceptionOrNull() is IOException)
            assertEquals(2, server.requests.size)
            assertEquals(1, server.receipts.size)
        }
    }

    @Test
    fun noReplayWithoutContractOrAfterAnyResponseOrCancellation() = runBlocking {
        Server().use { server ->
            server.fault = "drop"
            for ((path, header) in listOf("/sources/$id:retrieve" to key, "/sources/$id:ingest" to null,
                "/sources/$id:ingest" to "bad", "/auth/login" to key, "/sources/$id:ingest" to " ")) {
                val count = server.requests.size
                assertTrue(runCatching { server.api.send(path, payload, idempotencyKey = header) }.isFailure)
                assertEquals(count + 1, server.requests.size)
            }
            for (verb in listOf("PATCH", "DELETE")) {
                val count = server.requests.size
                assertTrue(runCatching { server.session.authed("/sources/$id", method = verb) }.isFailure)
                assertEquals(count + 1, server.requests.size)
            }
            for (fault in listOf("status", "partial", "problem", "redirect")) {
                val count = server.requests.size
                server.fault = fault
                server.reply = """{"code":"OPERATION_ID_REUSED"}"""
                val error = runCatching { server.session.createInvitation(id) }.exceptionOrNull()
                assertNotNull(error)
                if (fault == "problem") assertEquals("OPERATION_ID_REUSED", (error as SyncProblem).code)
                if (fault == "redirect") assertEquals(307, (error as SyncProblem).status)
                assertEquals(count + 1, server.requests.size)
            }
            server.fault = "wrong"
            assertTrue(runCatching { server.session.authed("/sources/$id", method = "DELETE") }.isFailure)
            server.fault = "stall"
            val count = server.requests.size
            val job = launch { server.session.createInvitation(id) }
            withTimeout(3000) { while (server.requests.size == count) delay(1) }
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            assertEquals(count + 1, server.requests.size)
        }
    }
}
