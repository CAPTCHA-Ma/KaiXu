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

    @Test fun lostCreateResponseUsesReceiptWithoutReposting() = runTest {
        var posts = 0
        var id = ""
        var operation = ""
        val api = AccountApi(Fake { path, body, _, key ->
            if (path == "/tasks") {
                posts++
                operation = requireNotNull(key)
                id = body!!.text("id")
                throw IOException()
            }
            assertEquals("/sync/operations/$operation", path)
            buildJsonObject {
                put("operationId", operation)
                put("status", "APPLIED")
                put("entityId", id)
            }
        }, user, credentials("valid"))
        val result = api.submit(Action.Create(user, "test"))
        assertEquals(1, posts)
        assertEquals(id, result)
    }

    @Test fun rejectedWriteDoesNotRetryAndLogoutBlocksNewCalls() = runTest {
        val paths = mutableListOf<String>()
        val api = AccountApi(Fake { path, _, _, _ ->
            paths += path
            if (path == "/tasks") throw SyncProblem(409, null)
            buildJsonObject {}
        }, user, credentials("valid"))
        assertEquals(409, assertFailsWith<SyncProblem> { api.submit(Action.Create(user, "test")) }.status)
        api.logout()
        assertFailsWith<SyncProblem> { api.call("/devices") }
        assertEquals(listOf("/tasks", "/auth/logout"), paths)
    }

    @Test fun missingReceiptCannotTurnTimeoutIntoSuccess() = runTest {
        var writes = 0
        val api = AccountApi(Fake { path, _, _, _ ->
            if (path.startsWith("/sync/operations/")) throw SyncProblem(404, null)
            writes++
            throw IOException()
        }, user, credentials("valid"))
        assertFailsWith<IOException> { api.submit(Action.Create(user, "test")) }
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
