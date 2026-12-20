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
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.desktop.presentation.theme.KaiXuThemeStore
import com.kaixu.desktop.sync.DesktopApi
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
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
