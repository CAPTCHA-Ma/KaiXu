package com.kaixu.core.session

import com.kaixu.data.datasource.local.sync.SyncProblem
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** A credential belongs to one API endpoint. Never log the token or fall back to plaintext. */
class SessionCredentialStore(
    private val file: File,
    private val endpoint: String,
    private val encrypt: (ByteArray) -> ByteArray,
    private val decrypt: (ByteArray) -> ByteArray,
) {
    class Saved(val account: String, val refresh: String)

    @Synchronized
    fun load(): Saved? {
        if (!file.isFile) return null
        require(file.length() in 1..65536L)
        val data = Json.parseToJsonElement(decrypt(file.readBytes()).decodeToString()).jsonObject
        if (data.getValue("endpoint").jsonPrimitive.content != endpoint) return null
        val account = data.getValue("account").jsonPrimitive.content
        SpaceContext.account(account, 0)
        return Saved(account, data.getValue("refresh").jsonPrimitive.content.also { require(it.isNotBlank()) })
    }

    @Synchronized
    fun save(account: String, refresh: String) {
        val bytes = encrypt(buildJsonObject {
            put("endpoint", endpoint)
            put("account", account)
            put("refresh", refresh)
        }.toString().encodeToByteArray())
        val directory = requireNotNull(file.absoluteFile.parentFile).toPath()
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, "session", ".tmp")
        try {
            Files.write(temp, bytes)
            Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    @Synchronized
    fun clear() {
        Files.deleteIfExists(file.toPath())
    }

    // A response arriving after sign-out or account switch must never restore the old session.
    @Synchronized
    fun replace(expected: String, account: String, next: String?) {
        val saved = load() ?: return
        if (saved.account != account || saved.refresh != expected) return
        if (next == null) clear() else save(account, next)
    }
}

fun Exception.isTemporarySessionFailure() = this is java.io.IOException ||
    this is SyncProblem && (status >= 500 || status == 429 || status == 408)

// Commit the rotated token before /me. Losing connectivity during verification must
// not cause the already consumed token to be sent again on the next launch.
suspend fun rotateSession(
    store: SessionCredentialStore?, account: String, refresh: String,
    send: suspend (JsonObject) -> JsonObject,
): JsonObject = withContext(NonCancellable) {
    try {
        val result = send(buildJsonObject { put("refreshToken", refresh) })
        if (result.getValue("user").jsonObject.getValue("id").jsonPrimitive.content != account)
            throw SyncProblem(401, null)
        val next = result.getValue("refreshToken").jsonPrimitive
        require(next.isString && next.content.isNotBlank())
        withContext(Dispatchers.IO) { store?.replace(refresh, account, next.content) }
        result
    } catch (error: SyncProblem) {
        if (error.status == 401) withContext(Dispatchers.IO) { store?.replace(refresh, account, null) }
        throw error
    }
}
