package com.kaixu.desktop

import com.kaixu.desktop.sync.*
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpRequest
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.serialization.json.*

/** Only the disposable port allocated here accepts either of our two synthetic credentials. */
internal class CandidateFileServer(val platform: String = "CANVAS") : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val workers = Executors.newCachedThreadPool()
    private val port = server.address.port
    private val bearer = UUID.randomUUID().toString()
    private val token = UUID.randomUUID().toString()
    val sourceId = UUID.randomUUID().toString()
    private val candidateId = UUID.randomUUID().toString()
    val base = "http://127.0.0.1:$port/api/v1"
    private val bridge = LoopbackBridge(token, null, port)
    private val session = DesktopSession(DesktopApi(base, bridge, syntheticSources = true), buildJsonObject {
        put("accessToken", bearer)
        put("refreshToken", UUID.randomUUID().toString())
        putJsonObject("user") { put("id", UUID.randomUUID().toString()) }
    })
    @Volatile var current = true
    val repo = session.sourceRepository { current }
    private val canvas = platform == "CANVAS"
    val fileId = if (canvas) "42" else "f1"
    val filePath = "/api/v1/sources/$sourceId/files/$fileId"
    fun fileRequest(): HttpRequest = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$filePath"))
        .header("Authorization", "Bearer $bearer").GET().build()
    val calls = CopyOnWriteArrayList<String>()
    val receipts = CopyOnWriteArrayList<JsonObject>()
    private val failures = CopyOnWriteArrayList<Throwable>()
    @Volatile var status = "CONNECTED"
    @Volatile var account = "example"
    @Volatile var days = 7
    @Volatile var scopeGroup = "g1"
    @Volatile var members = listOf("u1", "u2")
    @Volatile var activeType = platform
    @Volatile var detail = buildJsonObject {
        put("candidateId", candidateId)
        put("sourceId", sourceId)
        put("sourceType", platform)
        put("title", if (canvas) "实验报告提交说明" else "课程资料更新")
        put("type", "NEW")
        put("status", "PENDING")
        put("version", 1)
        put("sourceVersion", "1")
        put("occurredAt", OffsetDateTime.now(shanghai).minusHours(1).toString())
        put("originalText", "请查阅附件中的课程安排。")
        if (!canvas) {
            put("groupId", "g1")
            put("senderId", "u1")
            put("senderName", "课程助教")
            put("sourceMessageId", "m1")
            put("sourceRecordId", "message:synthetic")
        }
        putJsonArray("attachments") {
            addJsonObject {
                put("sourceAttachmentId", fileId)
                put("fileName", "练习.txt")
                put("sizeBytes", 3)
                put("contentType", "text/plain")
                put("url", "https://example.invalid/?verifier=PRIVATE")
            }
        }
    }
    val candidate get() = detail.candidate(null)
    val source get() = buildJsonObject {
        put("id", sourceId)
        put("sourceType", activeType)
        put("displayName", if (canvas) "Canvas · 软件工程" else "课程讨论组")
        put("externalAccountId", "example")
        put("status", status)
        put("hasCredential", canvas)
        putJsonObject("scope") {
            if (canvas) putJsonArray("courseIds") { add("101") }
            else {
                putJsonArray("groupIds") { add(scopeGroup) }
                put("memberIds", JsonArray(members.map(::JsonPrimitive)))
                putJsonArray("days") { add(days.toString()) }
            }
        }
    }
    @Volatile var download: HttpExchange.() -> Unit = { binary(3) }
    @Volatile var bridgeStatus = 200
    @Volatile var receiptStatus = 200
    @Volatile var receipt = """{"status":"VERIFIED","fileName":"练习.txt","sizeBytes":3,"sha256":"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"}"""

    init {
        server.executor = workers
        server.createContext("/") { exchange ->
            exchange.use {
                try {
                    handle(it)
                } catch (_: IOException) {
                    // The client rejects oversized responses and may cancel an active stream.
                } catch (error: Throwable) {
                    failures += error
                }
            }
        }
        server.start()
    }

    private fun handle(x: HttpExchange) = with(x) {
        val path = requestURI.rawPath
        calls += path
        val body = requestBody.readAllBytes().decodeToString()
        check(requestHeaders.getFirst("Host") == "127.0.0.1:$port")
        if (path.startsWith("/api/v1/")) {
            check(requestMethod == "GET" && body.isEmpty())
            check(requestHeaders.getFirst("Authorization") == "Bearer $bearer")
            check(requestHeaders.getFirst("X-KaiXu-Bridge-Token") == null)
            check(path.endsWith("/sources") || path.endsWith("/candidates") || requestURI.rawQuery == null)
            when (path) {
                "/api/v1/sources" -> json("""{"items":[$source]}""")
                "/api/v1/candidates" -> json("""{"items":[${JsonObject(detail - "originalText")}]}""")
                "/api/v1/candidates/$candidateId" -> json(detail.toString())
                "/api/v1/sources/$sourceId/status" -> json(source.toString())
                filePath -> download(this)
                else -> error("Unexpected KaiXu path")
            }
        } else {
            check(requestMethod == "POST" && requestURI.rawQuery == null)
            check(requestHeaders.getFirst("Authorization") == null && requestHeaders.getFirst("Origin") == null)
            check(requestHeaders.getFirst("X-KaiXu-Bridge-Token") == token)
            val data = Json.parseToJsonElement(body).jsonObject
            UUID.fromString(data.value("requestId"))
            when (path) {
                "/v1/$platform/status" -> {
                    check(data.keys == setOf("requestId"))
                    if (bridgeStatus == 200) json("""{"state":"READY","platform":"$platform","accountId":"$account"}""")
                    else json("""{"code":"FORBIDDEN","detail":"PRIVATE"}""", bridgeStatus)
                }
                "/v1/$platform/receive" -> {
                    receipts += data
                    json(receipt, receiptStatus)
                }
                else -> error("Unexpected bridge path")
            }
        }
    }

    override fun close() {
        server.stop(0)
        workers.shutdownNow()
        failures.firstOrNull()?.let { throw it }
    }
}

internal fun HttpExchange.binary(size: Int, declared: Long = size.toLong()) {
    responseHeaders.add("Content-Type", "application/octet-stream")
    responseHeaders.add("Content-Disposition", "attachment; filename=untrusted.bin")
    sendResponseHeaders(200, declared)
    val block = ByteArray(64 * 1024) { 7 }
    var remaining = size
    while (remaining > 0) {
        val count = minOf(block.size, remaining)
        responseBody.write(block, 0, count)
        remaining -= count
    }
}

internal fun HttpExchange.json(body: String, status: Int = 200) {
    val bytes = body.toByteArray()
    responseHeaders.add("Content-Type", "application/json")
    sendResponseHeaders(status, bytes.size.toLong())
    responseBody.write(bytes)
}
