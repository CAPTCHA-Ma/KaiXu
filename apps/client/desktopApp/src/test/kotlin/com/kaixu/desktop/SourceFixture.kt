package com.kaixu.desktop

import com.kaixu.desktop.sync.*
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.*

/** Disposable, synthetic only. Never touches an existing port, database or platform. */
internal class SourceFixture : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val workers = Executors.newCachedThreadPool()
    private val port = server.address.port
    private val account = uuid()
    private val bearer = uuid()
    private val localToken = uuid()
    private val pat = uuid()
    private val candidateId = uuid()
    private val received = mutableMapOf<String, JsonObject>()
    private var chatCandidate: JsonObject? = null
    @Volatile var ingestAttempts = 0
    val chatText = "提交说明\n请查阅练习。\n条件为 1 < 2，示例 &amp; 保持原样。"
    private val sources = linkedMapOf<String, JsonObject>()
    private val canvas = uuid()
    private val canvasRow = buildJsonObject {
        put("id", candidateId)
        put("sourceId", canvas)
        put("sourceType", "CANVAS")
        put("title", "第八周实验安排")
        put("type", "NEW")
        put("status", "PENDING")
        put("version", 1)
        put("sourceVersion", "1")
        put("occurredAt", "2031-05-01T08:00:00+08:00")
    }
    val accept = CountDownLatch(1)
    val finish = CountDownLatch(1)
    @Volatile var canvasRequests = 0
    @Volatile var gatewayTimeout = false
    @Volatile var original = canvasNotice
    @Volatile var detailRequests = 0
    @Volatile var deletes = 0
    @Volatile var denyDelete = false
    @Volatile var deleted = false
    @Volatile var groupMode = "default"
    val groupRequests = CopyOnWriteArrayList<Pair<String?, String?>>()

    private fun currentCandidate() = if (deleted) JsonObject(canvasRow + ("sourceId" to JsonNull)) else canvasRow

    fun savedCourses() {
        sources[canvas] = buildJsonObject {
            put("id", canvas)
            put("externalAccountId", "school")
            put("displayName", "课程公告")
            put("sourceType", "CANVAS")
            put("hasCredential", true)
            put("status", "CONNECTED")
            putJsonObject("scope") { putJsonArray("courseIds") { add("1"); add("8") } }
        }
    }
    private val retiredId = uuid()
    val bridgeRequests = CopyOnWriteArrayList<String>()
    val historyRequests = CopyOnWriteArrayList<String>()

    fun savedHistory() {
        sources[retiredId] = buildJsonObject {
            put("sourceId", retiredId)
            put("hasCredential", true)
            put("externalAccountId", "sample")
            put("displayName", "往期课程群")
            put("sourceType", "QQ")
            put("status", "CONNECTED")
            putJsonObject("scope") {
                putJsonArray("groupIds") { add("g1") }
                putJsonArray("memberIds") { add("u1") }
                putJsonArray("days") { add("7") }
            }
        }
        chatCandidate = buildJsonObject {
            put("candidateId", candidateId)
            put("candidateVersion", 1)
            put("sourceId", retiredId)
            put("sourceType", "QQ")
            put("type", "NEW")
            put("status", "PENDING")
            put("title", "往期实验安排")
            put("originalText", "周五提交报告。请查阅附件。")
            put("groupId", "g1")
            put("senderId", "u1")
            put("senderName", "示例甲")
            put("sourceMessageId", "m1")
            put("occurredAt", OffsetDateTime.now(shanghai).minusHours(1).toString())
            putJsonArray("attachments") {
                addJsonObject {
                    put("sourceAttachmentId", "f1")
                    put("fileName", "往期练习.pdf")
                    put("sizeBytes", 123)
                    put("contentType", "application/pdf")
                }
            }
        }
    }

    val bridge = LoopbackBridge(localToken, port)
    val api = DesktopApi("http://127.0.0.1:$port/api/v1", bridge, syntheticSources = true) { uuid() }
    val delayed = CountDownLatch(1)
    val cancelled = CountDownLatch(1)
    val release = CountDownLatch(1)
    @Volatile var failure = false
    @Volatile var error: String? = null
    @Volatile var courseError = false
    @Volatile var empty = false
    @Volatile var slow = false
    @Volatile var userReady = false
    @Volatile var writes = 0
    @Volatile var fileError: String? = null
    @Volatile var synced = 0
    @Volatile var failOnce = false
    @Volatile var lastAuto = false
    @Volatile var originalId: String? = null

    init {
        server.executor = workers
        server.createContext("/") { exchange ->
            exchange.use {
                try {
                    val path = it.requestURI.path
                    if (path.startsWith("/v1/")) bridgeRequests += path
                    val body = it.requestBody.reader(Charsets.UTF_8).readText()
                    val json = if (body.isEmpty()) buildJsonObject {} else Json.parseToJsonElement(body).jsonObject
                    check(localToken !in body && bearer !in body)
                    if (path.startsWith("/v1/")) local(it, path, json) else remote(it, path.removePrefix("/api/v1"), json)
                } catch (_: java.io.IOException) {
                    // Caller may have cancelled the exchange.
                } catch (_: Throwable) {
                    failure = true
                    it.respond("""{"code":"INVALID_REQUEST"}""", 400)
                }
            }
        }
        server.start()
    }

    fun syntheticInput() = pat
    fun verifyClean(value: String) = check(pat !in value && localToken !in value && bearer !in value)

    private fun local(x: HttpExchange, path: String, data: JsonObject) {
        check(x.requestMethod == "POST")
        check(x.requestHeaders.getFirst("Host") == "127.0.0.1:$port")
        check(x.requestHeaders.getFirst("Authorization") == null && x.requestHeaders.getFirst("Origin") == null)
        check(x.requestHeaders.getFirst("X-KaiXu-Bridge-Token") == localToken)
        check(pat !in data.toString())
        val id = UUID.fromString(data.value("requestId")).toString()
        check(path.startsWith("/v1/WECHAT/"))
        when (path.substringAfterLast('/')) {
            "status" -> {
                check(data.keys == setOf("requestId"))
                val issue = error
                if (issue != null) x.respond("""{"code":"$issue","detail":"untrusted"}""", 503)
                else if (!userReady) x.respond("""{"code":"SOURCE_AUTH_FAILED"}""", 401)
                else x.respond("""{"state":"READY","platform":"WECHAT","accountId":"demo"}""")
            }
            "groups" -> {
                check(data.value("accountId") == "demo")
                val query = data.value("query")
                val cursor = data.value("cursor")
                groupRequests += query to cursor
                val first = """{"groupId":"g1","groupName":"课程讨论"}"""
                val last = """{"groupId":"G2","groupName":"LAB 实验小组"}"""
                when {
                    groupMode == "auth" -> x.respond("""{"code":"SOURCE_AUTH_FAILED"}""", 401)
                    groupMode == "legacy" && query != null || groupMode == "expired" && cursor != null ->
                        x.respond("""{"code":"VALIDATION_FAILED"}""", 400)
                    groupMode == "default" -> x.respond("""{"items":[$first,{"groupId":"g2","groupName":"实验小组"}]}""")
                    cursor == null -> x.respond("""{"items":[$first],"hasMore":true,"nextCursor":"a+=/"}""")
                    cursor == "a+=/" -> x.respond("""{"items":[$first,$last]}""")
                    else -> error("Bad cursor")
                }
            }
            "members" -> {
                val a = """{"memberId":"u1","nickname":"示例甲","card":"助教","role":"member","remark":"答疑"}"""
                val b = """{"memberId":"u2","nickname":"示例乙","card":null,"username":"class-b"}"""
                when {
                    empty -> x.respond("""{"items":[]}""")
                    data.value("cursor") == "a+=/" -> x.respond("""{"items":[$b]}""")
                    data.value("query") != null -> x.respond("""{"items":[$a,$b]}""")
                    else -> x.respond("""{"items":[$a],"hasMore":true,"nextCursor":"a+=/"}""")
                }
            }
            "messages" -> {
                check(data.value("accountId") == "demo" && data.value("groupId") == "g1")
                check(data["memberIds"]!!.jsonArray.contains(JsonPrimitive("u1")))
                check(data.value("days")!!.toInt() in 1..90)
                if (slow) {
                    originalId = id
                    delayed.countDown()
                    release.await(15, TimeUnit.SECONDS)
                }
                val now = OffsetDateTime.now(shanghai).minusMinutes(5)
                val file = """{"sourceAttachmentId":"f1","fileName":"练习.pdf","sizeBytes":123,"status":"AVAILABLE","url":"private-url"}"""
                fun msg(key: String, sender: String, at: OffsetDateTime): String {
                    val text = JsonPrimitive(if (key == "m1") chatText else "仅本机 $key")
                    return """{"messageId":"$key","senderId":"$sender","senderName":"示例甲","occurredAt":"$at","text":$text,"attachments":[$file]}"""
                }
                val items = listOf(msg("m1", "u1", now), msg("m2", "u1", now),
                    msg("stray", "u9", now), msg("old", "u1", now.minusDays(91)), msg("new", "u1", now.plusDays(1)))
                x.respond("""{"items":[${if (empty) "" else items.joinToString()}]}""")
            }
            "receive" -> {
                check(data.keys == setOf("requestId", "accountId", "groupId", "memberIds", "days",
                    "messageId", "sourceAttachmentId", "allowUiDownload"))
                lastAuto = data.value("allowUiDownload").toBoolean()
                val code = fileError
                if (code != null && code != "size") x.respond("""{"code":"$code"}""", 409)
                else x.respond("""{"status":"VERIFIED","fileName":"练习.pdf","sizeBytes":${if (code == null) 123 else 321},"sha256":"${"a".repeat(64)}"}""")
            }
            "cancel" -> {
                if (id == originalId) cancelled.countDown()
                x.respond("""{"cancelled":true}""")
            }
            else -> error("Unsupported local action")
        }
    }

    @Synchronized
    private fun remote(x: HttpExchange, path: String, data: JsonObject) {
        check(x.requestHeaders.getFirst("X-KaiXu-Bridge-Token") == null)
        if (path != "/auth/login") check(x.requestHeaders.getFirst("Authorization") == "Bearer $bearer")
        val id = path.removePrefix("/sources/").substringBefore('/').substringBefore(':')
        if (id == retiredId) historyRequests += x.requestMethod
        val raw = data.toString()
        check("仅本机" !in raw && "private-url" !in raw && "sha256" !in raw)
        if ("credential" in data) {
            check(data.value("credential") == pat)
            writes++
        }
        when {
            path == "/auth/login" -> x.respond("""{"user":{"id":"$account"},"accessToken":"$bearer","refreshToken":"${uuid()}"}""")
            path == "/me" -> x.respond("""{"id":"$account"}""")
            path == "/auth/logout" -> x.sendResponseHeaders(204, -1)
            path.startsWith("/sync/") -> x.respond("""{"scopes":[]}""")
            path == "/sources" && x.requestMethod == "GET" ->
                x.respond("""{"items":[${sources.values.joinToString()}]}""")
            id in sources && path == "/sources/$id" && x.requestMethod == "DELETE" -> {
                check(data.isEmpty() && x.requestHeaders["Idempotency-Key"] == null)
                deletes++
                if (denyDelete) return x.respond("""{"code":"FORBIDDEN"}""", 403)
                check(sources.remove(id) != null)
                if (id == retiredId) chatCandidate = JsonObject(checkNotNull(chatCandidate) + ("sourceId" to JsonNull))
                deleted = true
                x.sendResponseHeaders(204, -1)
            }
            id in sources && (path == "/sources/$id:pause" || path == "/sources/$id:resume") && x.requestMethod == "POST" -> {
                val nextStatus = if (path.endsWith(":pause")) "PAUSED" else "CONNECTED"
                val updated = JsonObject(sources.getValue(id) + ("status" to JsonPrimitive(nextStatus)))
                sources[id] = updated
                x.respond(updated.toString())
            }
            path == "/sources" || x.requestMethod == "PATCH" -> {
                val sourceId = if (path == "/sources") uuid() else id
                val old = sources[sourceId].orEmpty()
                if (path == "/sources" && data.value("sourceType") == "CANVAS") {
                    check(data.value("canvasUrl") == "https://canvas.example")
                }
                if (old.isNotEmpty() && "credential" in data) check(data.keys == setOf("credential"))
                val result = buildJsonObject {
                    put("id", sourceId)
                    put("status", "CONNECTED")
                    put("hasCredential", "credential" in data || old["hasCredential"] == JsonPrimitive(true))
                    (data["canvasUrl"] ?: old["canvasUrl"])?.let { put("canvasUrl", it) }
                    for (field in listOf("externalAccountId", "sourceType", "scope", "displayName"))
                        put(field, data[field] ?: old.getValue(field))
                }
                sources[sourceId] = result
                x.respond(result.toString())
            }
            path.endsWith("/courses") -> {
                check(x.requestURI.rawQuery == null && sources.getValue(id).value("hasCredential") == "true")
                if (courseError) x.respond("""{"code":"SOURCE_AUTH_FAILED","detail":"untrusted"}""", 503)
                else {
                    val courses = (1..8).joinToString { """{"id":"$it","name":"示例课程 $it"}""" }
                    x.respond("""{"items":[${if (empty) "" else courses}]}""")
                }
            }
            path == "/sources/$canvas:retrieve" -> {
                check(x.requestMethod == "POST" && data.isEmpty() && x.requestHeaders["Idempotency-Key"] == null)
                canvasRequests++
                check(accept.await(12, TimeUnit.SECONDS))
                if (gatewayTimeout) return x.respond("""{"code":"HTTP_ERROR"}""", 504)
                val running = sources.getValue(id) + mapOf("jobStatus" to JsonPrimitive("RUNNING"), "jobId" to JsonPrimitive(uuid()))
                x.respond(JsonObject(running).toString(), 202)
            }
            path == "/sources/$canvas/status" -> {
                check(finish.await(12, TimeUnit.SECONDS))
                val result = sources.getValue(id) + ("lastSuccessAt" to JsonPrimitive("2031-05-01T08:30:0$canvasRequests+08:00"))
                x.respond(JsonObject(result).toString())
            }
            path.endsWith("/status") -> x.respond(sources.getValue(id).toString())
            path == "/candidates/$candidateId" -> {
                detailRequests++
                chatCandidate?.let { return x.respond(it.toString()) }
                check(canvasRequests > 0)
                x.respond(JsonObject(currentCandidate() + ("originalText" to JsonPrimitive(original))).toString())
            }
            path.endsWith(":ingest") -> {
                ingestAttempts++
                val key = UUID.fromString(x.requestHeaders.getFirst("Idempotency-Key")).toString()
                val record = data.getValue("records").jsonArray.single().jsonObject
                check(data.keys == setOf("confirmed", "sourceType", "externalAccountId", "groupId", "days", "records"))
                check(data.value("sourceType") == "WECHAT" && sources.getValue(id).value("sourceType") == "WECHAT")
                check(data["confirmed"] == JsonPrimitive(true) && data.value("groupId") == "g1")
                check(record.value("messageId") == "m1" && record.value("title") == "提交说明")
                check(record.value("content") == chatText.replace('\n', '\u2028'))
                check(record.keys == setOf("senderId", "senderName", "occurredAt", "messageId", "title", "content", "attachments"))
                check(record["attachments"]!!.jsonArray.single().jsonObject.keys ==
                    setOf("fileName", "sourceAttachmentId", "sizeBytes", "contentType"))
                check(received.put(key, data)?.let { it == data } != false)
                if (failOnce) {
                    failOnce = false
                    x.respond("""{"code":"SOURCE_UNAVAILABLE"}""", 503)
                } else {
                    chatCandidate = buildJsonObject {
                        put("id", candidateId)
                        put("sourceId", id)
                        put("sourceType", data.getValue("sourceType"))
                        put("title", record.getValue("title"))
                        put("originalText", record.getValue("content"))
                        put("senderName", record.getValue("senderName"))
                        put("senderId", record.getValue("senderId"))
                        put("groupId", data.getValue("groupId"))
                        put("type", "NEW")
                        put("status", "PENDING")
                        put("version", 1)
                    }
                    synced = received.size
                    x.respond("""{"candidateIds":["$candidateId"]}""")
                }
            }
            path == "/candidates" -> {
                val sourceId = x.requestURI.query.substringAfter("sourceId=", "").substringBefore('&')
                val item = when {
                    (sourceId.isEmpty() || sourceId == canvas && !deleted) && canvasRequests > 0 -> currentCandidate().toString()
                    chatCandidate != null && (sourceId.isEmpty() || chatCandidate?.value("sourceId") == sourceId) ->
                        JsonObject(chatCandidate!! - "originalText").toString()
                    else -> ""
                }
                x.respond("""{"items":[$item]}""")
            }
            else -> error("Unsupported server action")
        }
    }

    private fun HttpExchange.respond(json: String, status: Int = 200) {
        if (!requestURI.path.endsWith("/auth/login")) verifyClean(json)
        val bytes = json.toByteArray()
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.write(bytes)
    }

    private fun uuid() = UUID.randomUUID().toString()

    override fun close() {
        accept.countDown()
        finish.countDown()
        release.countDown()
        server.stop(0)
        workers.shutdownNow()
        check(!failure)
    }
}
