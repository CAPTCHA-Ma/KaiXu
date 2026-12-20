package com.kaixu.android

import com.kaixu.android.data.*
import com.kaixu.android.presentation.theme.AndroidPaletteId
import com.kaixu.android.presentation.theme.AndroidPalettes
import com.kaixu.android.presentation.theme.AndroidThemeStore
import com.kaixu.android.presentation.viewmodel.Content
import com.kaixu.android.presentation.viewmodel.WorkspaceViewModel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import com.kaixu.data.datasource.local.sync.SyncProblem
import java.io.IOException
import java.util.UUID
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class AccountApiTest {
    private val user = UUID.randomUUID().toString()
    private fun credentials(token: String) = buildJsonObject {
        putJsonObject("user") { put("id", user) }
        put("accessToken", token)
        put("refreshToken", "rotation-$token")
        put("expiresIn", 900)
    }

    private class Fake(val respond: suspend (String, JsonObject?, String?, String?) -> JsonObject) : Transport {
        override suspend fun send(path: String, body: JsonObject?, bearer: String?, method: String, key: String?) =
            respond(path, body, bearer, key)
    }

    @Test fun debugApiOnlyAllowsEmulatorHostOnApiPortAndLoopback() {
        assertTrue(isDebugApi(java.net.URL("http://10.0.2.2:8000/api/v1")))
        assertTrue(isDebugApi(java.net.URL("http://127.0.0.1:8000/api/v1")))
        assertFalse(isDebugApi(java.net.URL("http://10.0.2.2:8001/api/v1")))
        assertFalse(isDebugApi(java.net.URL("http://10.0.2.20:8000/api/v1")))
    }

    @Test fun receiptRecoveryDistinguishesMissingOperationFromUnknownEndpoint() = runTest {
        val server = java.net.ServerSocket(0, 2, java.net.InetAddress.getByName("127.0.0.1"))
        server.soTimeout = 5000
        val responder = launch(Dispatchers.IO) {
            for (body in listOf("""{"code":"OPERATION_NOT_FOUND"}""", "Not found")) {
                server.accept().use { socket ->
                    socket.soTimeout = 5000
                    val reader = socket.getInputStream().bufferedReader()
                    while (!reader.readLine().isNullOrEmpty()) Unit
                    socket.getOutputStream().bufferedWriter().use {
                        it.write("HTTP/1.1 404 Not Found\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body")
                    }
                }
            }
        }
        try {
            val http = AndroidHttp("http://127.0.0.1:${server.localPort}")
            val remote = AndroidSyncRemote(AccountApi(http, user, credentials("valid")))
            val missing = assertFailsWith<SyncProblem> { remote.receipt("missing") }
            assertEquals(404, missing.status)
            assertEquals("OPERATION_NOT_FOUND", missing.code)
            val unknown = assertFailsWith<SyncProblem> { remote.receipt("unknown") }
            assertEquals(404, unknown.status)
            assertNull(unknown.code)
        } finally {
            server.close()
            responder.join()
        }
    }

    @Test fun accountSyncUsesVerifiedIdentityAndEncodedSnapshotCursor() = runTest {
        val scope = "workspace:$user"
        val paths = mutableListOf<String>()
        val remote = AndroidSyncRemote(AccountApi(Fake { path, body, token, _ ->
            assertEquals("valid", token)
            paths += path
            when (path) {
                "/me" -> buildJsonObject { put("id", user) }
                "/sync/scopes" -> {
                    assertEquals(listOf(JsonPrimitive(scope)), body!!.getValue("knownScopeKeys").jsonArray.toList())
                    buildJsonObject {}
                }
                else -> buildJsonObject {}
            }
        }, user, credentials("valid")))
        assertEquals(user, remote.verify())
        remote.scopes(listOf(scope))
        remote.pull(scope, "12", 200, "a+b/=")
        assertEquals(listOf(
            "/me", "/sync/scopes",
            "/sync/pull?scopeKey=workspace%3A$user&revision=12&limit=200&includeRecurring=true&cursor=a%2Bb%2F%3D",
        ), paths)
    }

    @Test fun restoreCommitsRotationBeforeVerificationAndClearsRejectedCredentials() = runTest {
        val root = java.nio.file.Files.createTempDirectory("android-restore").toFile()
        val file = root.resolve("session.dat")
        fun store() = com.kaixu.core.session.SessionCredentialStore(file, "test", { it }, { it })
        var rotations = 0
        val http = Fake { path, body, _, _ ->
            when (path) {
                "/auth/login" -> credentials("0")
                "/auth/refresh" -> {
                    assertEquals("rotation-$rotations", body!!.text("refreshToken"))
                    if (rotations == 2) throw SyncProblem(401, null)
                    credentials((++rotations).toString())
                }
                "/me" -> {
                    if (rotations == 1) throw IOException()
                    buildJsonObject { put("id", user) }
                }
                else -> error(path)
            }
        }
        fun client() = AndroidWorkspaceApi(http, store()) { "device" }
        try {
            client().login("a", "b", 1)
            assertFailsWith<IOException> { client().restore(2) }
            assertEquals("rotation-1", store().load()?.refresh)
            assertEquals(user, client().restore(3)?.context?.accountId)
            assertFailsWith<SyncProblem> { client().restore(4) }
            assertNull(client().restore(5))
            client().login("a", "b", 6)
            client().forget()
            assertNull(client().restore(7))
        } finally {
            root.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun temporaryRestoreFailureRetriesWithoutManualLogin() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        var attempts = 0
        val online = AndroidWorkspaceApi(Fake { path, _, _, _ ->
            when (path) {
                "/auth/login" -> credentials("valid")
                "/me" -> buildJsonObject { put("id", user) }
                "/workspaces" -> buildJsonObject { putJsonArray("items") {}; put("nextCursor", JsonNull) }
                "/auth/logout" -> buildJsonObject {}
                else -> error(path)
            }
        }) { "device" }
        val auth = object : SignIn by online {
            override suspend fun restore(generation: Long): OnlineSession {
                if (++attempts == 1) throw IOException()
                return online.login("test", "password", generation)
            }
        }
        val model = WorkspaceViewModel(auth, { testScheduler.currentTime })
        try {
            model.availability(true)
            assertFalse(model.state.value.signedIn)
            testScheduler.advanceTimeBy(15_001)
            assertEquals(2, attempts)
            assertEquals(user, model.state.value.user)
        } finally {
            model.signOut()
            Dispatchers.resetMain()
        }
    }

    @Test fun concurrentUnauthorizedCallsRotateOnlyOnce() = runTest {
        var rotations = 0
        val api = AccountApi(Fake { path, body, bearer, _ ->
            when (path) {
                "/auth/refresh" -> {
                    assertEquals("rotation-old", body!!.text("refreshToken"))
                    rotations++
                    delay(10)
                    credentials("new")
                }
                "/me" -> buildJsonObject { put("id", user) }
                else -> {
                    if (bearer == "old") throw SyncProblem(401, null)
                    assertEquals("new", bearer)
                    buildJsonObject {}
                }
            }
        }, user, credentials("old"))
        List(5) { async { api.call("/tasks") } }.awaitAll()
        assertEquals(1, rotations)
    }

    @Test fun registrationRequiresMatchingIdentity() = runTest {
        val auth = AndroidWorkspaceApi(Fake { path, body, _, _ ->
            if (path == "/auth/register") {
                assertEquals("test", body!!.text("displayName"))
                credentials("new")
            } else {
                assertEquals("/me", path)
                buildJsonObject { put("id", UUID.randomUUID().toString()) }
            }
        }) { UUID.randomUUID().toString() }
        assertEquals(401, assertFailsWith<SyncProblem> { auth.register("x", "y", "test", 1) }.status)
    }

    @Test fun syncTransportLeavesReceiptRecoveryToAccountSync() = runTest {
        val paths = mutableListOf<String>()
        val remote = AndroidSyncRemote(AccountApi(Fake { path, body, _, _ ->
            paths += path
            if (path == "/sync/push") {
                assertEquals(user, body!!.getValue("operations").jsonArray.single().jsonObject.text("operationId"))
                throw IOException()
            }
            buildJsonObject { put("operationId", user); put("status", "APPLIED") }
        }, user, credentials("valid")))
        val operation = buildJsonObject { put("operationId", user); put("type", "TASK_CREATE") }
        assertFailsWith<IOException> { remote.push(listOf(operation)) }
        assertEquals("APPLIED", remote.receipt(user).text("status"))
        assertEquals(listOf("/sync/push", "/sync/operations/$user"), paths)
    }

    @Test fun rejectedWriteDoesNotRetryAndLogoutBlocksNewCalls() = runTest {
        val paths = mutableListOf<String>()
        val api = AccountApi(Fake { path, _, _, _ ->
            paths += path
            if (path == "/sync/push") throw SyncProblem(409, null)
            buildJsonObject {}
        }, user, credentials("valid"))
        val remote = AndroidSyncRemote(api)
        assertEquals(409, assertFailsWith<SyncProblem> { remote.push(listOf(buildJsonObject {})) }.status)
        api.logout()
        assertFailsWith<SyncProblem> { api.call("/devices") }
        assertEquals(listOf("/sync/push", "/auth/logout"), paths)
    }

    @Test fun missingReceiptCannotTurnTimeoutIntoSuccess() = runTest {
        var writes = 0
        val remote = AndroidSyncRemote(AccountApi(Fake { path, _, _, _ ->
            if (path.startsWith("/sync/operations/")) throw SyncProblem(404, null)
            writes++
            throw IOException()
        }, user, credentials("valid")))
        assertFailsWith<IOException> { remote.push(listOf(buildJsonObject {})) }
        assertEquals(404, assertFailsWith<SyncProblem> { remote.receipt(user) }.status)
        assertEquals(1, writes)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun duplicateTapAndOfflineDuringWriteDoNotResubmit() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val calls = mutableListOf<String>()
        val auth = AndroidWorkspaceApi(Fake { path, _, _, _ ->
            calls += path
            when (path) {
                "/auth/login" -> credentials("valid")
                "/me" -> buildJsonObject { put("id", user) }
                "/workspaces" -> buildJsonObject {
                    put("items", JsonArray(emptyList()))
                    put("nextCursor", JsonNull)
                }
                "/sources:manual-paste" -> awaitCancellation()
                "/auth/logout" -> buildJsonObject {}
                else -> error("Unexpected request")
            }
        }) { UUID.randomUUID().toString() }
        val model = WorkspaceViewModel(auth, { testScheduler.currentTime })
        try {
            model.availability(true)
            model.login("email", "password")
            assertIs<Content.Directory>(model.state.value.content)
            repeat(2) { model.perform(Action.Paste("example")) }
            assertIs<Content.Loading>(model.state.value.content)
            model.availability(false)
            assertIs<Content.Offline>(model.state.value.content)
            model.availability(true)
            assertIs<Content.Directory>(model.state.value.content)
            assertTrue(model.state.value.message!!.contains("待确认"))
            assertEquals(1, calls.count { it == "/sources:manual-paste" })
        } finally {
            model.signOut()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun loginAndReconnectRetryAccountDatabaseButAnonymousNetworkChangesDoNot() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val auth = AndroidWorkspaceApi(Fake { path, _, _, _ ->
            when (path) {
                "/auth/login" -> credentials("valid")
                "/me" -> buildJsonObject { put("id", user) }
                "/workspaces" -> buildJsonObject { putJsonArray("items") {}; put("nextCursor", JsonNull) }
                "/auth/logout" -> buildJsonObject {}
                else -> error(path)
            }
        }) { UUID.randomUUID().toString() }
        val mounted = mutableListOf<String?>()
        val model = WorkspaceViewModel(auth, { testScheduler.currentTime }, openAccount = {
            mounted += it.accountId
            throw IOException("Database unavailable")
        })
        try {
            model.availability(true)
            assertTrue(mounted.isEmpty())
            model.login("test@example.org", "password")
            assertEquals(listOf(user), mounted.toList())
            model.availability(false)
            model.syncAccount()
            assertEquals(1, mounted.size)
            model.availability(true)
            model.availability(true)
            assertEquals(listOf(user, user), mounted.toList())
            model.signOut()
            model.availability(false)
            model.availability(true)
            assertEquals(2, mounted.size)
        } finally {
            model.signOut()
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun loginExposesDisplayNameAndThemeStoreSwitchesPalettes() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val auth = AndroidWorkspaceApi(Fake { path, _, _, _ ->
            when (path) {
                "/auth/login" -> buildJsonObject {
                    putJsonObject("user") {
                        put("id", user)
                        put("displayName", "陈楠")
                    }
                    put("accessToken", "valid")
                    put("refreshToken", "rotation-valid")
                    put("expiresIn", 900)
                }
                "/me" -> buildJsonObject {
                    put("id", user)
                    put("displayName", "陈楠")
                }
                "/workspaces" -> buildJsonObject {
                    put("items", JsonArray(emptyList()))
                    put("nextCursor", JsonNull)
                }
                "/auth/logout" -> buildJsonObject {}
                else -> error("Unexpected request: $path")
            }
        }) { UUID.randomUUID().toString() }
        val model = WorkspaceViewModel(auth, { testScheduler.currentTime })
        try {
            model.availability(true)
            model.login("chennan@example.org", "password")
            assertTrue(model.state.value.signedIn)
            assertEquals("陈楠", model.state.value.displayName)

            AndroidThemeStore.select(AndroidPaletteId.ULTRAVIOLET_STUDIO)
            assertEquals(AndroidPalettes.UltravioletStudio.primary, AndroidThemeStore.currentPalette.primary)
            AndroidThemeStore.select(AndroidPaletteId.KLEIN_COBALT)
        } finally {
            model.signOut()
            Dispatchers.resetMain()
        }
    }
}
