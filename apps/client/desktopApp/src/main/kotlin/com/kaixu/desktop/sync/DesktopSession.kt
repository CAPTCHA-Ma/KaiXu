package com.kaixu.desktop.sync

import com.kaixu.core.session.SpaceContext
import com.kaixu.core.session.SessionCredentialStore
import com.kaixu.core.session.rotateSession
import com.sun.jna.platform.win32.Crypt32Util
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.data.datasource.local.sync.SyncRemote
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** 只允许 HTTPS 或本机回环开发服务。禁跟随重定向，不记录请求、Problem 或凭据。 */
internal class DesktopApi(
    base: String = if (System.getProperty("jpackage.app-path") != null) {
        requireNotNull(System.getProperty("kaixu.api")) { "安装包缺少服务地址" }
    } else {
        System.getenv("KAIXU_API_URL") ?: "http://127.0.0.1:8000/api/v1"
    },
    bridge: LocalBridge? = null,
    private val syntheticSources: Boolean = false,
    private val deviceId: () -> String = {
        val settings = java.util.prefs.Preferences.userRoot().node("com/kaixu/desktop")
        settings.get("deviceId", null) ?: UUID.randomUUID().toString().also { settings.put("deviceId", it) }
    },
) {
    private val root = base.trimEnd('/')
    internal val localBridge by lazy { bridge ?: LoopbackBridge.configured() }
    internal val secureSources get() = URI(root).let {
        it.host != null && it.userInfo == null && it.query == null && it.fragment == null &&
            (it.scheme == "https" || syntheticSources && it.host == "127.0.0.1" && it.scheme == "http")
    }
    val allowTestSource: Boolean
        get() = System.getenv("KAIXU_TEST_SOURCE_ENABLED") == "true" &&
            URI(root).host in setOf("127.0.0.1", "[::1]", "localhost")
    private val client by lazy { newClient() }

    private fun newClient(write: Boolean = false): HttpClient {
        val uri = URI(root)
        require(uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null)
        require(uri.scheme == "https" || uri.scheme == "http" && uri.host in setOf("127.0.0.1", "[::1]", "localhost"))
        return HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            // 回环 Uvicorn 不接受 h2c 升级。首个 POST 升级会让服务端收到空的 JSON 正文。
            .apply { if (write || uri.scheme == "http") version(HttpClient.Version.HTTP_1_1) }
            .build()
    }

    suspend fun send(
        path: String,
        json: JsonObject? = null,
        bearer: String? = null,
        method: String? = null,
        idempotencyKey: String? = null,
    ): JsonObject =
        withContext(Dispatchers.IO) {
            val request = HttpRequest.newBuilder(URI(root + path)).timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json, application/problem+json")
            if (bearer != null) request.header("Authorization", "Bearer $bearer")
            if (idempotencyKey != null) request.header("Idempotency-Key", idempotencyKey)
            val resolvedMethod = method ?: when {
                json != null -> "POST"
                path == "/auth/logout" -> "POST"
                else -> "GET"
            }
            if (json != null) {
                request.header("Content-Type", "application/json")
                    .method(resolvedMethod, HttpRequest.BodyPublishers.ofString(json.toString()))
            } else {
                request.method(resolvedMethod, HttpRequest.BodyPublishers.noBody())
            }
            val handler = HttpResponse.BodyHandlers.ofString(Charsets.UTF_8)
            val built = request.build()
            val response = if (resolvedMethod in setOf("POST", "PATCH", "DELETE")) {
                // 每次写入独占连接。重连复用已构造的请求，正文、凭据和幂等键均不变。
                suspend fun write() = runInterruptible {
                    newClient(write = true).use { it.send(built, handler) }
                }
                try {
                    write()
                } catch (error: IOException) {
                    if (!supportsReplay(resolvedMethod, path, idempotencyKey) || !error.lostBeforeResponse()) throw error
                    ensureActive()
                    write()
                }
            } else runInterruptible { client.send(built, handler) }
            val status = response.statusCode()
            if (status !in 200..299) {
                val problem = runCatching { Json.parseToJsonElement(response.body()).jsonObject }.getOrNull()
                if (status == 429 && path.startsWith("/sources/") && path.endsWith(":retrieve")) {
                    val seconds = response.headers().allValues("Retry-After").singleOrNull()
                        ?.toLongOrNull()?.takeIf { it in 1..86400 }
                    if (seconds != null) throw FeedUnavailable("SOURCE_RATE_LIMITED", seconds)
                }
                throw problem.asProblem(status)
            }
            if (path == "/auth/logout" || resolvedMethod == "DELETE" && path.matches(sourcePath)) {
                check(status == 204)
                buildJsonObject {}
            } else if (status == 204 || response.body().isBlank()) {
                buildJsonObject {}
            } else Json.parseToJsonElement(response.body()).jsonObject
        }

    /** 只接受服务端约定的本站相对路径。票据和请求地址不能进入异常或日志。 */
    suspend fun transfer(id: String, signedPath: String, bearer: String, bytes: ByteArray?): ByteArray =
        runInterruptible(Dispatchers.IO) {
            try {
                val contentPath = com.kaixu.data.remote.attachmentPath(root, id, signedPath)
                val request = HttpRequest.newBuilder(URI(root + contentPath))
                    .timeout(Duration.ofSeconds(90)).header("Authorization", "Bearer $bearer")
                if (bytes != null) request.PUT(HttpRequest.BodyPublishers.ofByteArray(bytes))
                val response = client.send(request.build(), HttpResponse.BodyHandlers.ofInputStream())
                response.body().use { stream ->
                    if (response.statusCode() != if (bytes == null) 200 else 204) {
                        val problem = runCatching {
                            Json.parseToJsonElement(stream.readNBytes(8192).decodeToString()).jsonObject
                        }.getOrNull()
                        throw problem.asProblem(response.statusCode())
                    }
                    stream.readNBytes(MAX_RESOURCE_BYTES + 1)
                }
            } catch (e: SyncProblem) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                throw IOException("附件传输未完成")
            }
        }

    internal suspend fun downloadCanvas(
        sourceId: String, fileId: String, destination: java.io.File, bearer: String, isCurrent: () -> Boolean,
    ) {
        require(secureSources && URI(root).rawPath == "/api/v1")
        require(keyPattern.matches(sourceId) && courseId.matches(fileId))
        val request = HttpRequest.newBuilder(URI("$root/sources/$sourceId/files/$fileId"))
            .timeout(Duration.ofSeconds(90)).header("Authorization", "Bearer $bearer").GET().build()
        saveCanvasDownload(client, request, destination, isCurrent)
    }

    fun credentials(directory: java.io.File) = if (windowsProfile) SessionCredentialStore(
        directory.resolve("session.dat"), root,
        { Crypt32Util.cryptProtectData(it) }, { Crypt32Util.cryptUnprotectData(it) },
    ) else null

    suspend fun restore(store: SessionCredentialStore, saved: SessionCredentialStore.Saved): DesktopSession {
        val response = rotateSession(store, saved.account, saved.refresh) { send("/auth/refresh", it) }
        return DesktopSession(this, response, store).also { it.verify() }
    }

    suspend fun login(email: String, password: String, displayName: String? = null): DesktopSession {
        val response = send(if (displayName == null) "/auth/login" else "/auth/register", buildJsonObject {
            displayName?.let { put("displayName", it.trim()) }
            put("email", email.trim())
            put("password", password)
            put("deviceId", deviceId())
        })
        return DesktopSession(this, response).also { it.verify() }
    }
}

private const val uuidPath = "[a-fA-F0-9]{8}-(?:[a-fA-F0-9]{4}-){3}[a-fA-F0-9]{12}"
private val sourcePath = Regex("/sources/$uuidPath")
private val keyPattern = Regex(uuidPath)

// 只列出桌面实际调用且服务端按用户、键和负载核对回执的端点。:retrieve 沿用只读对账。
private val replayRoutes = mapOf(
    "POST" to Regex("/(?:sources/$uuidPath:ingest|candidates/$uuidPath(?::accept|:ignore|/field-decisions)|invitations:accept|" +
        "workspaces/$uuidPath(?:/invitations|/resources|:confirm-sharing|:leave)|" +
        "resources/$uuidPath/attachments(?::presign|/[1-9][0-9]*:restore))"),
    "PATCH" to Regex("/resources/$uuidPath"),
    "DELETE" to Regex("/(?:workspaces/$uuidPath/(?:members|invitations)/$uuidPath|resources/$uuidPath)"),
)

private fun supportsReplay(method: String, path: String, key: String?) =
    key != null && key.matches(keyPattern) && replayRoutes[method]?.matches(path.substringBefore('?')) == true

private fun IOException.lostBeforeResponse(): Boolean {
    val chain = generateSequence<Throwable>(this) { it.cause }.toList()
    // JBR 21 报告解析器尚未收到任何字节。部分状态行、已收响应头后断流、TLS 错误都不重发。
    return chain.none { it is SSLException } &&
        chain.any { it.message == "HTTP/1.1 header parser received no bytes" } &&
        chain.any { it is EOFException || it is SocketException && it.message == "Connection reset" }
}

private fun JsonObject?.asProblem(status: Int) = SyncProblem(status,
    this?.get("code")?.jsonPrimitive?.contentOrNull, this?.get("scopeKey")?.jsonPrimitive?.contentOrNull,
    (this?.get("linkedTaskIds") as? JsonArray).orEmpty().mapNotNull {
        runCatching { UUID.fromString(it.jsonPrimitive.content).toString() }.getOrNull()
    }.toSet())

private fun JsonObject.id() = requireNotNull(SpaceContext.account(getValue("id").jsonPrimitive.content, 0).accountId)

private fun JsonObject.optionalDisplayName(): String? =
    this["displayName"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private class Tokens(data: JsonObject) {
    private val userObj = data.getValue("user").jsonObject
    val account = userObj.id()
    val displayName: String? = userObj.optionalDisplayName()
    val access = data.getValue("accessToken").jsonPrimitive.also { require(it.isString && it.content.isNotBlank()) }.content
    val refresh = data.getValue("refreshToken").jsonPrimitive.also { require(it.isString && it.content.isNotBlank()) }.content
}

/** 仅持久化刷新令牌。轮换后必须仍是本次登录的人，且 /me 再次确认。 */
internal class DesktopSession(
    private val api: DesktopApi,
    response: JsonObject,
    private var credentials: SessionCredentialStore? = null,
) : SyncRemote {
    private val rotation = Mutex()
    @Volatile private var tokens = Tokens(response)

    private var refreshToken = tokens.refresh
    val account = tokens.account
    var displayName: String? = tokens.displayName
        private set

    fun remember(store: SessionCredentialStore?) {
        store?.save(account, refreshToken)
        credentials = store
    }

    override suspend fun verify(): String {
        val observed = tokens.access
        val me = try {
            api.send("/me", bearer = observed)
        } catch (error: SyncProblem) {
            if (error.status != 401) throw error
            refresh(observed)
            return account
        }
        val user = me.id()
        if (user != account) throw SyncProblem(401, "UNAUTHENTICATED")
        me.optionalDisplayName()?.let { displayName = it }
        return user
    }

    suspend fun refresh(observed: String = tokens.access) = rotation.withLock {
        if (observed != tokens.access) return@withLock
        val next = Tokens(rotateSession(credentials, account, refreshToken) { api.send("/auth/refresh", it) })
        // Keep the old access token until the new identity has been verified.
        refreshToken = next.refresh
        val me = api.send("/me", bearer = next.access)
        if (next.account != account || me.id() != account) {
            throw SyncProblem(401, "UNAUTHENTICATED")
        }
        tokens = next
        displayName = me.optionalDisplayName() ?: next.displayName ?: displayName
    }

    suspend fun logout() = rotation.withLock {
        api.send("/auth/logout", bearer = tokens.access)
    }
    override suspend fun scopes(known: List<String>) = api.send("/sync/scopes", buildJsonObject {
        put("knownScopeKeys", JsonArray(known.map(::JsonPrimitive)))
    }, tokens.access)

    override suspend fun receipt(operationId: String) =
        api.send("/sync/operations/$operationId", bearer = tokens.access)

    override suspend fun workspace(id: String) = api.send("/workspaces/$id", bearer = tokens.access)

    override suspend fun push(operations: List<JsonObject>) = api.send("/sync/push",
        buildJsonObject { put("operations", JsonArray(operations)) }, tokens.access)

    override suspend fun pull(key: String, revision: String, limit: Int, cursor: String?): JsonObject {
        fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8)
        val query = "scopeKey=${encode(key)}&revision=$revision&limit=$limit&includeRecurring=true" +
            (cursor?.let { "&cursor=${encode(it)}" } ?: "")
        return api.send("/sync/pull?$query", bearer = tokens.access)
    }

    internal suspend fun transfer(id: String, signedPath: String, bytes: ByteArray? = null) =
        api.transfer(id, signedPath, tokens.access, bytes)

    internal suspend fun authed(
        path: String,
        json: JsonObject? = null,
        method: String? = null,
        idempotencyKey: String? = null,
    ): JsonObject {
        val observed = tokens.access
        return try {
            api.send(path, json = json, bearer = observed, method = method, idempotencyKey = idempotencyKey)
        } catch (error: SyncProblem) {
            if (error.status != 401 || error.code == "SOURCE_AUTH_FAILED") throw error
            refresh(observed)
            api.send(path, json = json, bearer = tokens.access, method = method, idempotencyKey = idempotencyKey)
        }
    }

    fun sourceRepository(courseCache: CanvasCourseCache = CanvasCourseCache(), isCurrent: () -> Boolean) =
        SourceRepository(api.allowTestSource, isCurrent, api.secureSources, api.localBridge,
            courseCache = courseCache,
            ingest = { path, json, key -> authed(path, json, "POST", key) },
            canvasDownload = { sourceId, fileId, destination ->
                api.downloadCanvas(sourceId, fileId, destination, tokens.access, isCurrent)
            },
        ) { path, json, method -> authed(path, json, method) }

    suspend fun acceptInvitation(rawToken: String): JsonObject {
        val cleaned = rawToken.trim()
        require(cleaned.isNotEmpty())
        return authed(
            path = "/invitations:accept",
            json = buildJsonObject { put("token", cleaned) },
            method = "POST",
            idempotencyKey = UUID.randomUUID().toString(),
        )
    }

    suspend fun confirmSharing(workspaceId: String, baseVersion: Long, revision: String): JsonObject = authed(
        path = "/workspaces/$workspaceId:confirm-sharing",
        json = buildJsonObject {
            put("baseVersion", baseVersion)
            put("revision", revision)
        },
        method = "POST",
        idempotencyKey = UUID.randomUUID().toString(),
    )

    suspend fun listMembers(workspaceId: String) =
        com.kaixu.data.remote.workspaceMembers(workspaceId) { authed(path = it, method = "GET") }

    suspend fun listInvitations(workspaceId: String): JsonObject =
        authed(path = "/workspaces/$workspaceId/invitations", method = "GET")

    suspend fun createInvitation(workspaceId: String, expiresInDays: Int = 7): JsonObject = authed(
        path = "/workspaces/$workspaceId/invitations",
        json = buildJsonObject { put("expiresInDays", expiresInDays) },
        method = "POST",
        idempotencyKey = UUID.randomUUID().toString(),
    )

    suspend fun revokeInvitation(workspaceId: String, invitationId: String): JsonObject = authed(
        path = "/workspaces/$workspaceId/invitations/$invitationId",
        method = "DELETE",
        idempotencyKey = UUID.randomUUID().toString(),
    )

    suspend fun removeMember(workspaceId: String, userId: String, membershipId: String): JsonObject {
        val encoded = URLEncoder.encode(membershipId, Charsets.UTF_8)
        return authed(
            path = "/workspaces/$workspaceId/members/$userId?membershipId=$encoded",
            method = "DELETE",
            idempotencyKey = UUID.randomUUID().toString(),
        )
    }

    suspend fun leaveWorkspace(workspaceId: String, membershipId: String): JsonObject {
        val encoded = URLEncoder.encode(membershipId, Charsets.UTF_8)
        return authed(
            path = "/workspaces/$workspaceId:leave?membershipId=$encoded",
            method = "POST",
            idempotencyKey = UUID.randomUUID().toString(),
        )
    }
}
