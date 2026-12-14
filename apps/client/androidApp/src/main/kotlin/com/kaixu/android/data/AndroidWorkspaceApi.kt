package com.kaixu.android.data

import com.kaixu.android.BuildConfig
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.data.datasource.remote.WorkspaceReads
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal class OnlineSession(val context: SpaceContext, val lifetimeMs: Long, val reads: WorkspaceReads)

internal fun interface SignIn {
    suspend fun login(email: String, password: String, generation: Long): OnlineSession
}

internal class AndroidWorkspaceApi(
    private val root: String = BuildConfig.API_ROOT,
    private val deviceId: () -> String,
) : SignIn {
    override suspend fun login(email: String, password: String, generation: Long): OnlineSession {
        val auth = send("/auth/login", body = buildJsonObject {
            put("email", email.trim())
            put("password", password)
            put("deviceId", deviceId())
        })
        val id = auth.getValue("user").jsonObject.getValue("id").jsonPrimitive.content
        val context = SpaceContext.account(id, generation)
        val token = auth.getValue("accessToken").jsonPrimitive.also {
            require(it.isString && it.content.isNotBlank() && it.content.none(Char::isWhitespace))
        }.content
        val ttl = auth.getValue("expiresIn").jsonPrimitive.long.also { require(it > 0) }
        return OnlineSession(context, Math.multiplyExact(ttl, 1000L),
            WorkspaceReads(context) { path -> send(path, bearer = token) })
    }

    // 禁止重定向和 HTTP 缓存。错误只传状态码，不向日志或界面传递 URL、凭据或正文。
    private suspend fun send(path: String, body: JsonObject? = null, bearer: String? = null) =
        withContext(Dispatchers.IO) {
            val url = URL(root + path)
            require(url.protocol == "https" || BuildConfig.DEBUG &&
                url.protocol == "http" && url.host == "127.0.0.1")
            val http = url.openConnection() as HttpURLConnection
            suspendCancellableCoroutine<JsonObject> { continuation ->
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
                    http.setRequestProperty("Accept", "application/json")
                    if (bearer != null) http.setRequestProperty("Authorization", "Bearer $bearer")
                    if (body != null) {
                        http.requestMethod = "POST"
                        http.doOutput = true
                        http.setRequestProperty("Content-Type", "application/json")
                        http.outputStream.use { it.write(body.toString().toByteArray()) }
                    }
                    val status = http.responseCode
                    if (status != 200) throw SyncProblem(status, null)
                    http.inputStream.bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }
                }
                http.disconnect()
                continuation.resumeWith(result)
            }
        }
}
