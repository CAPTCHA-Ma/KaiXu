package com.kaixu.desktop.sync

import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.data.datasource.local.sync.SyncRemote
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.*

/** 只允许 HTTPS 或本机回环开发服务。禁跟随重定向，不记录请求、Problem 或凭据。 */
internal class DesktopApi(
    base: String = System.getenv("KAIXU_API_URL") ?: "http://127.0.0.1:8000/api/v1",
    private val deviceId: () -> String = {
        val settings = java.util.prefs.Preferences.userRoot().node("com/kaixu/desktop")
        settings.get("deviceId", null) ?: UUID.randomUUID().toString().also { settings.put("deviceId", it) }
    },
) {
    private val root = base.trimEnd('/')
    private val client by lazy {
        val uri = URI(root)
        require(uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null)
        require(uri.scheme == "https" || uri.scheme == "http" && uri.host in setOf("127.0.0.1", "[::1]", "localhost"))
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            // 回环 Uvicorn 不接受 h2c 升级。首个 POST 升级会让服务端收到空的 JSON 正文。
            .apply { if (uri.scheme == "http") version(HttpClient.Version.HTTP_1_1) }
            .build()
    }

    suspend fun send(path: String, json: JsonObject? = null, bearer: String? = null): JsonObject =
        runInterruptible(Dispatchers.IO) {
            val request = HttpRequest.newBuilder(URI(root + path)).timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json, application/problem+json")
            if (bearer != null) request.header("Authorization", "Bearer $bearer")
            when {
                json != null -> request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.toString()))
                path == "/auth/logout" -> request.POST(HttpRequest.BodyPublishers.noBody())
                else -> request.GET()
            }
            val response = client.send(request.build(), HttpResponse.BodyHandlers.ofString(Charsets.UTF_8))
            val status = response.statusCode()
            if (status !in 200..299) {
                val problem = runCatching { Json.parseToJsonElement(response.body()).jsonObject }.getOrNull()
                throw SyncProblem(status, problem?.get("code")?.jsonPrimitive?.contentOrNull,
                    problem?.get("scopeKey")?.jsonPrimitive?.contentOrNull)
            }
            if (path == "/auth/logout") {
                check(status == 204)
                buildJsonObject {}
            } else Json.parseToJsonElement(response.body()).jsonObject
        }

    suspend fun login(email: String, password: String): DesktopSession {
        val response = send("/auth/login", buildJsonObject {
            put("email", email.trim())
            put("password", password)
            put("deviceId", deviceId())
        })
        return DesktopSession(this, response).also { it.verify() }
    }
}

private fun JsonObject.id() = requireNotNull(SpaceContext.account(getValue("id").jsonPrimitive.content, 0).accountId)

private class Tokens(data: JsonObject) {
    val account = data.getValue("user").jsonObject.id()
    val access = data.getValue("accessToken").jsonPrimitive.also { require(it.isString && it.content.isNotBlank()) }.content
    val refresh = data.getValue("refreshToken").jsonPrimitive.also { require(it.isString && it.content.isNotBlank()) }.content
}

/** 令牌不持久化。轮换后必须仍是本次登录的人，且 /me 再次确认。 */
internal class DesktopSession(private val api: DesktopApi, response: JsonObject) : SyncRemote {
    private var tokens = Tokens(response)
    val account = tokens.account

    override suspend fun verify(): String {
        val user = try {
            api.send("/me", bearer = tokens.access).id()
        } catch (error: SyncProblem) {
            if (error.status != 401) throw error
            refresh()
            return account
        }
        if (user != account) throw SyncProblem(401, "UNAUTHENTICATED")
        return user
    }

    suspend fun refresh() {
        val next = Tokens(api.send("/auth/refresh", buildJsonObject { put("refreshToken", tokens.refresh) }))
        if (next.account != account || api.send("/me", bearer = next.access).id() != account) {
            throw SyncProblem(401, "UNAUTHENTICATED")
        }
        tokens = next
    }

    suspend fun logout() { api.send("/auth/logout", bearer = tokens.access) }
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
        val query = "scopeKey=${encode(key)}&revision=$revision&limit=$limit" +
            (cursor?.let { "&cursor=${encode(it)}" } ?: "")
        return api.send("/sync/pull?$query", bearer = tokens.access)
    }
}
