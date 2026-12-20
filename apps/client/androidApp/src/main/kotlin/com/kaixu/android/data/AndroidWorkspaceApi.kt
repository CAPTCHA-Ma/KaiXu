package com.kaixu.android.data

import com.kaixu.android.BuildConfig
import com.kaixu.data.remote.attachmentPath
import com.kaixu.data.remote.resourceDigest
import com.kaixu.domain.model.resources.ResourceFile
import com.kaixu.core.session.SpaceContext
import com.kaixu.core.session.isTemporarySessionFailure
import com.kaixu.core.session.SessionCredentialStore
import com.kaixu.core.session.rotateSession
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.data.datasource.remote.WorkspaceReads
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal class SessionStore {
    var current: OnlineSession? = null
}

internal class OnlineSession(
    val context: SpaceContext,
    val lifetimeMs: Long,
    val reads: WorkspaceReads,
    val account: AccountApi? = null,
    val displayName: String? = null,
)

internal fun interface SignIn {
    suspend fun restore(generation: Long): OnlineSession? = null
    fun forget() {}
    suspend fun login(email: String, password: String, generation: Long): OnlineSession
    suspend fun register(email: String, password: String, name: String, generation: Long): OnlineSession =
        error("Registration unavailable")
}

internal interface Transport {
    suspend fun download(id: String, signedPath: String, expected: ResourceFile, bearer: String): ByteArray =
        error("Attachment transfer unavailable")
    suspend fun send(
        path: String, body: JsonObject? = null, bearer: String? = null,
        method: String = if (body == null) "GET" else "POST", key: String? = null,
    ): JsonObject
}

internal class AndroidWorkspaceApi(
    private val transport: Transport = AndroidHttp(),
    private val credentials: SessionCredentialStore? = null,
    private val deviceId: () -> String,
) : SignIn {
    private val restoring = Mutex()

    override fun forget() {
        credentials?.clear()
    }

    override suspend fun restore(generation: Long): OnlineSession? = restoring.withLock {
        val store = credentials ?: return@withLock null
        val saved = withContext(Dispatchers.IO) { store.load() } ?: return@withLock null
        val auth = rotateSession(store, saved.account, saved.refresh) { transport.send("/auth/refresh", it) }
        verified(auth, generation)
    }

    override suspend fun login(email: String, password: String, generation: Long) =
        authenticate(email, password, null, generation)

    override suspend fun register(email: String, password: String, name: String, generation: Long) =
        authenticate(email, password, name, generation)

    private suspend fun authenticate(email: String, password: String, name: String?, generation: Long): OnlineSession {
        val auth = transport.send(if (name == null) "/auth/login" else "/auth/register", buildJsonObject {
            put("email", email.trim())
            put("password", password)
            put("deviceId", deviceId())
            if (name != null) put("displayName", name.trim())
        })
        val session = verified(auth, generation, name ?: email.trim().substringBefore('@'))
        if (credentials != null) withContext(Dispatchers.IO) {
            credentials.save(requireNotNull(session.context.accountId), auth.credential("refreshToken"))
        }
        return session
    }

    private suspend fun verified(auth: JsonObject, generation: Long, fallback: String? = null): OnlineSession {
        val context = SpaceContext.account(auth.getValue("user").jsonObject.text("id"), generation)
        val api = AccountApi(transport, requireNotNull(context.accountId), auth, credentials)
        api.verify()
        val resolvedName = api.displayName ?: fallback?.trim()?.takeIf { it.isNotEmpty() }
        return OnlineSession(context, api.ttl, WorkspaceReads(context) { api.call(it) }, api, resolvedName)
    }
}

internal fun JsonObject.text(field: String) = getValue(field).jsonPrimitive.also {
    require(it.isString && it.content.isNotBlank())
}.content

private fun JsonObject.credential(field: String) = text(field).also { token ->
    require(token.none { it.isWhitespace() || it.isISOControl() })
}

private fun JsonObject.lifetime() = Math.multiplyExact(
    getValue("expiresIn").jsonPrimitive.long.also { require(it > 0) }, 1000L,
)

// Only this instance owns the rotating credentials for one verified login.
internal class AccountApi(
    private val http: Transport,
    val user: String,
    auth: JsonObject,
    private val credentials: SessionCredentialStore? = null,
) {
    private val rotation = Mutex()
    private var access = auth.credential("accessToken")
    private var refresh = auth.credential("refreshToken")
    private var closed = false
    var ttl = auth.lifetime()
        private set
    var displayName: String? = auth["user"]?.jsonObject?.get("displayName")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        private set

    private fun ensureOpen() {
        if (closed) throw SyncProblem(401, null)
    }

    suspend fun verify() {
        val me = http.send("/me", bearer = access)
        if (me.text("id") != user) throw SyncProblem(401, null)
        me["displayName"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { displayName = it }
    }

    suspend fun renew(observed: String = access) = rotation.withLock {
        ensureOpen()
        if (observed != access) return@withLock
        try {
            val next = rotateSession(credentials, user, refresh) { http.send("/auth/refresh", it) }
            if (next.getValue("user").jsonObject.text("id") != user) throw SyncProblem(401, null)
            val token = next.credential("accessToken")
            refresh = next.credential("refreshToken")
            val me = http.send("/me", bearer = token)
            if (me.text("id") != user) throw SyncProblem(401, null)
            me["displayName"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { displayName = it }
            ttl = next.lifetime()
            access = token
        } catch (e: Exception) {
            if (e is CancellationException || e.isTemporarySessionFailure()) throw e
            closed = true
            throw SyncProblem(401, null)
        }
    }

    suspend fun call(
        path: String, body: JsonObject? = null,
        method: String = if (body == null) "GET" else "POST", key: String? = null,
    ): JsonObject {
        ensureOpen()
        val before = access
        val result = try {
            http.send(path, body, before, method, key)
        } catch (e: SyncProblem) {
            if (e.status != 401) throw e
            renew(before)
            http.send(path, body, access, method, key)
        }
        ensureOpen()
        return result
    }

    suspend fun download(id: String, expected: ResourceFile): ByteArray {
        val ticket = call("/attachments/$id/download-url").text("downloadUrl")
        ensureOpen()
        return http.download(id, ticket, expected, access).also { ensureOpen() }
    }

    suspend fun logout() = rotation.withLock {
        closed = true
        try {
            http.send("/auth/logout", bearer = access, method = "POST")
        } finally {
            access = ""
            refresh = ""
        }
    }
}

internal fun isDebugApi(url: URL): Boolean =
    BuildConfig.DEBUG && url.protocol == "http" &&
        (url.host == "127.0.0.1" || url.host == "10.0.2.2" && url.port == 8000)

internal class AndroidHttp(private val root: String = BuildConfig.API_ROOT) : Transport {
    // 禁止重定向和 HTTP 缓存。错误只传状态码及同步协议字段，不向日志或界面传递 URL、凭据或正文。
    override suspend fun send(path: String, body: JsonObject?, bearer: String?, method: String, key: String?) =
        request(path, body, bearer, method, key, "application/json") { http ->
            if (http.responseCode == 204) buildJsonObject {}
            else http.inputStream.bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
        }

    override suspend fun download(id: String, signedPath: String, expected: ResourceFile, bearer: String) =
        request(attachmentPath(root, id, signedPath), null, bearer, "GET", null, "*/*") { http ->
            require(expected.byteCount in 1..com.kaixu.data.remote.MAX_RESOURCE_BYTES.toLong())
            val bytes = ByteArray(expected.byteCount.toInt())
            java.io.DataInputStream(http.inputStream).use {
                it.readFully(bytes)
                require(it.read() == -1)
            }
            require(resourceDigest(bytes) == expected.sha256)
            bytes
        }

    private suspend fun <T> request(
        path: String, body: JsonObject?, bearer: String?, method: String, key: String?,
        accept: String, read: (HttpURLConnection) -> T,
    ): T = withContext(Dispatchers.IO) {
            val url = URL(root + path)
            require(url.protocol == "https" || isDebugApi(url))
            val http = url.openConnection() as HttpURLConnection
            suspendCancellableCoroutine<T> { continuation ->
                continuation.invokeOnCancellation {
                    Dispatchers.IO.dispatch(EmptyCoroutineContext) { http.disconnect() }
                }
                if (!continuation.isActive) return@suspendCancellableCoroutine
                val result = runCatching {
                    http.instanceFollowRedirects = false
                    http.useCaches = false
                    http.connectTimeout = 5000
                    http.readTimeout = 15000
                    http.setRequestProperty("Cache-Control", "no-store")
                    http.setRequestProperty("Accept", accept)
                    if (bearer != null) http.setRequestProperty("Authorization", "Bearer $bearer")
                    http.requestMethod = method
                    if (key != null) http.setRequestProperty("Idempotency-Key", key)
                    if (body != null) {
                        http.doOutput = true
                        http.setRequestProperty("Content-Type", "application/json")
                        http.outputStream.use { it.write(body.toString().toByteArray()) }
                    }
                    val status = http.responseCode
                    if (status !in 200..299) {
                        // 同步需要区分版本变化、成员撤权与未找到回执，只提取协议字段。
                        val problem = if (status == 403 || status == 404 || status == 409) runCatching {
                            http.errorStream?.bufferedReader()?.use {
                                Json.parseToJsonElement(it.readText()).jsonObject
                            }
                        }.getOrNull() else null
                        fun field(name: String) = (problem?.get(name) as? JsonPrimitive)?.contentOrNull
                        throw SyncProblem(status, field("code"), field("scopeKey"))
                    }
                    read(http)
                }
                http.disconnect()
                continuation.resumeWith(result)
            }
        }
}
