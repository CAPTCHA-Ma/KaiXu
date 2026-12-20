package com.kaixu.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.entity.SyncState
import com.kaixu.data.datasource.local.entity.WorkspaceEntity
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.desktop.presentation.theme.KaiXuThemeStore
import com.kaixu.desktop.sync.DesktopApi
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class SettingsAccountUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val owner = TestHostOwner()
    private val mountedUi = mutableStateOf(true)
    private val root = Files.createTempDirectory("kaixu-settings-account-ui").toFile()

    @Before
    fun setUp() {
        KaiXuThemeStore.resetForTesting(suppressPersistence = true)
    }

    @After
    fun tearDown() {
        KaiXuThemeStore.resetForTesting(suppressPersistence = false)
        compose.runOnUiThread {
            mountedUi.value = false
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            owner.viewModelStore.clear()
        }
        compose.waitForIdle()
        root.deleteRecursively()
    }

    private fun clickTag(tag: String) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun captureScreenshot(name: String) {
        val dir = System.getProperty("kaixu.uiRefactorScreenshotDir")
            ?: System.getenv("KAIXU_UI_REFACTOR_SHOT_DIR")
            ?: return
        compose.waitForIdle()
        val image = compose.onAllNodes(isRoot()).onFirst().captureToImage()
        val output = File(dir, "$name.png")
        output.parentFile.mkdirs()
        Image.makeFromBitmap(image.asSkiaBitmap()).use {
            output.writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
    }

    @Test
    fun resourcesResumeInPlaceWhenLoginFinishesAfterOpeningWorkspace() {
        org.junit.Assume.assumeTrue(com.kaixu.desktop.sync.windowsProfile)
        val project = WorkspaceEntity(ownerUserId = ACCOUNT_A, kind = WorkspaceKind.PROJECT,
            name = "资料测试", serverVersion = 1, syncState = SyncState.SYNCED)
        val database = openDesktopDatabase(root.resolve("accounts/$ACCOUNT_A/kaixu.db"))
        try {
            runBlocking { database.syncDao().merge(project) }
        } finally {
            database.close()
        }

        val ready = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val user = """{"id":"$ACCOUNT_A"}"""
        val key = "workspace:${project.id}"
        val record = """{"id":"${project.id}","ownerUserId":"$ACCOUNT_A","name":"${project.name}","version":1,
            "visibility":"PERSONAL","kind":"PROJECT","status":"ACTIVE","description":null,"archivedAt":null,
            "createdAt":"2026-12-12T00:00:00Z","updatedAt":"2026-12-12T00:00:00Z",
            "courseRelation":{"state":"NONE"},"allowedActions":["UPDATE"]}"""
        val resourceId = java.util.UUID.randomUUID().toString()
        val resource = """{"id":"$resourceId","workspaceId":"${project.id}","createdBy":"$ACCOUNT_A",
            "kind":"TEXT","name":"会议纪要","version":1,"description":null,"currentAttachmentId":null,
            "url":null,"textContent":"已恢复的资料正文","linkedTaskIds":[],
            "createdAt":"2026-12-12T00:00:00Z","updatedAt":"2026-12-12T00:00:00Z"}"""
        server.createContext("/") { exchange ->
            val body = when (exchange.requestURI.path) {
                "/auth/refresh" -> {
                    ready.await(12, TimeUnit.SECONDS)
                    """{"user":$user,"accessToken":"access","refreshToken":"rotated"}"""
                }
                "/me" -> user
                "/sync/scopes" -> """{"scopes":[{"scopeKey":"$key","revision":"1"}],"revokedScopeKeys":[]}"""
                "/sync/pull" -> """{"scopeKey":"$key","revision":"1","nextCursor":null,"complete":true,
                    "items":[{"entityType":"WORKSPACE","record":$record},{"entityType":"RESOURCE","record":$resource}]}"""
                else -> "{}"
            }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val api = DesktopApi("http://127.0.0.1:${server.address.port}")
        root.resolve("last-verified-account").writeText(ACCOUNT_A)
        requireNotNull(api.credentials(root)).save(ACCOUNT_A, "saved")
        val host = DesktopAppContainer(root, api)
        try {
            compose.setContent {
                if (mountedUi.value) CompositionLocalProvider(
                    LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner,
                ) {
                    Box(Modifier.width(1200.dp).height(800.dp)) { DesktopApp(container = host) }
                }
            }
            for (tag in listOf("nav-workspaces", "workspace-card-${project.id}", "resource-open-all")) {
                awaitTag(tag)
                clickTag(tag)
            }
            awaitTag("resources-offline")
            val space = host.state.value as DesktopSpace
            assertTrue(!host.hasOnlineSession)
            ready.countDown()
            compose.waitUntil(10_000) { space.sources.sync!!.resourceScopes.value.containsKey(project.id) }
            awaitTag("resource-create")
            compose.onNodeWithText("上传文件").assertExists()
            compose.onNodeWithTag("resources-offline").assertDoesNotExist()
            assertTrue(host.state.value === space)
            clickTag("account-resource-$resourceId")
            compose.waitUntil(10_000) { compose.onAllNodesWithText("已恢复的资料正文").fetchSemanticsNodes().isNotEmpty() }
        } finally {
            ready.countDown()
            compose.runOnIdle { mountedUi.value = false }
            compose.waitForIdle()
            runBlocking { host.shutdown() }
            server.stop(0)
        }
    }

    @Test
    fun settingsAccountPanelShowsOnlyNicknameLoginSyncAndLogout() {
        val syncScopesCalls = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val userJson = """{"id":"$ACCOUNT_A","email":"chennan@example.org","displayName":"陈楠"}"""
        val tokensJson = """{"user":$userJson,"accessToken":"access-token","refreshToken":"refresh-token","expiresIn":900}"""
        server.createContext("/") { exchange ->
            val (status, body) = when (exchange.requestURI.path) {
                "/api/v1/auth/login" -> 200 to tokensJson
                "/api/v1/me" -> 200 to userJson
                "/api/v1/auth/logout" -> 204 to ""
                "/api/v1/sync/scopes" -> {
                    syncScopesCalls.incrementAndGet()
                    200 to """{"scopes":[]}"""
                }
                "/api/v1/sync/pull" -> 200 to """{"changes":[],"nextRevision":"0","hasMore":false}"""
                else -> 404 to "{}"
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(status, if (status == 204) -1L else bytes.size.toLong())
            if (status != 204) exchange.responseBody.use { it.write(bytes) }
            else exchange.responseBody.close()
        }
        server.start()

        val api = DesktopApi("http://127.0.0.1:${server.address.port}/api/v1")
        val host = DesktopAppContainer(root, api)
        try {
            runBlocking {
                withTimeout(15_000) {
                    host.state.filterIsInstance<DesktopSpace>().first { it.context.accountId == null }
                }
            }
            compose.setContent {
                if (mountedUi.value) {
                    CompositionLocalProvider(
                        LocalLifecycleOwner provides owner,
                        LocalViewModelStoreOwner provides owner,
                    ) {
                        Box(Modifier.width(1200.dp).height(800.dp)) {
                            DesktopApp(container = host)
                        }
                    }
                }
            }

            awaitTag("titlebar-settings")
            clickTag("titlebar-settings")
            awaitTag("settings-screen")
            awaitTag("settings-account-panel")

            // 未登录态：仅展示「未登录」与「登录」按钮，无冗余说明或记录弹窗入口
            compose.onNodeWithTag("settings-account-nickname").assertTextEquals("未登录")
            compose.onNodeWithTag("settings-account-login").assertExists().assertIsEnabled()
            compose.onNodeWithTag("settings-account-sync").assertDoesNotExist()
            compose.onNodeWithTag("settings-account-logout").assertDoesNotExist()
            compose.onNodeWithText("逐条查看保存状态").assertDoesNotExist()
            captureScreenshot("settings-01-logged-out")

            // 点击「登录」输入凭据完成登录
            clickTag("settings-account-login")
            awaitTag("account-email")
            captureScreenshot("settings-02-login-modal")
            compose.onNodeWithTag("account-email").performTextReplacement("chennan@example.org")
            compose.onNodeWithTag("account-password").performTextReplacement("password123")
            clickTag("account-submit")

            runBlocking {
                withTimeout(15_000) {
                    host.state.filterIsInstance<DesktopSpace>().first { it.context.accountId == ACCOUNT_A }
                }
            }
            // 空间切换后重新进入设置页校验已登录态
            awaitTag("titlebar-settings")
            clickTag("titlebar-settings")
            awaitTag("settings-screen")
            awaitTag("settings-account-nickname")

            compose.onNodeWithTag("settings-account-nickname").assertTextEquals("陈楠")
            compose.onNodeWithTag("settings-account-login").assertDoesNotExist()
            compose.onNodeWithTag("settings-account-sync").assertTextEquals("同步").assertIsEnabled()
            compose.onNodeWithTag("settings-account-logout").assertTextEquals("退出登录").assertIsEnabled()

            // 验证旧版冗余元素已全部清除
            compose.onNodeWithText(ACCOUNT_A, substring = true).assertDoesNotExist()
            compose.onNodeWithText("逐条查看保存状态").assertDoesNotExist()
            compose.onNodeWithText("最近刷新", substring = true).assertDoesNotExist()
            compose.onNodeWithText("账号空间").assertDoesNotExist()
            compose.onNodeWithText("重新登录或换号").assertDoesNotExist()
            compose.onNodeWithText("立即同步").assertDoesNotExist()
            compose.onNodeWithText("退出账号").assertDoesNotExist()
            captureScreenshot("settings-03-logged-in")

            // 点击「同步」触发同步请求
            val beforeSyncCalls = syncScopesCalls.get()
            clickTag("settings-account-sync")
            compose.waitUntil(10_000) { syncScopesCalls.get() > beforeSyncCalls }
            assertTrue(syncScopesCalls.get() > beforeSyncCalls)

            // 验证缓存账号重启后仍保留账号昵称
            val restarted = DesktopAppContainer(root, api)
            try {
                runBlocking {
                    withTimeout(15_000) {
                        val restoredSpace = restarted.state.filterIsInstance<DesktopSpace>().first { it.context.accountId == ACCOUNT_A }
                        assertEquals("陈楠", restoredSpace.accountDisplayName)
                    }
                }
            } finally {
                runBlocking(Dispatchers.Main) { restarted.shutdown() }
            }

            // 点击「退出登录」回到未登录状态
            clickTag("settings-account-logout")
            runBlocking {
                withTimeout(15_000) {
                    host.state.filterIsInstance<DesktopSpace>().first { it.context.accountId == null }
                }
            }
            awaitTag("titlebar-settings")
            clickTag("titlebar-settings")
            awaitTag("settings-account-nickname")
            compose.onNodeWithTag("settings-account-nickname").assertTextEquals("未登录")
            compose.onNodeWithTag("settings-account-login").assertExists().assertIsEnabled()
            compose.onNodeWithTag("settings-account-sync").assertDoesNotExist()
            compose.onNodeWithTag("settings-account-logout").assertDoesNotExist()
        } finally {
            runBlocking(Dispatchers.Main) { host.shutdown() }
            server.stop(0)
        }
    }
}
