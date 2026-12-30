package com.kaixu.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.kaixu.desktop.presentation.theme.KaiXuTheme
import com.kaixu.desktop.presentation.ui.sources.SourceRoute
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.desktop.sync.*
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.jetbrains.skia.Image
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** 显式选择本机隔离 API 才运行。使用两个真实桌面容器，不打印响应、令牌或合成用户标识。 */
class SourceLiveTest {
    @get:Rule val compose = createComposeRule()

    private fun waitText(text: String) {
        compose.waitUntil(60_000) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun tap(node: SemanticsNodeInteraction) {
        val action = node.assertIsEnabled().fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnUiThread { action() }
        compose.waitForIdle()
    }

    private fun click(label: String) {
        waitText(label)
        tap(compose.onAllNodesWithText(label).onFirst())
    }

    private fun capture(name: String) {
        val dir = File(requireNotNull(System.getenv("KAIXU_SOURCE_EVIDENCE")))
        dir.mkdirs()
        compose.waitForIdle()
        Image.makeFromBitmap(compose.onRoot().captureToImage().asSkiaBitmap()).use { image ->
            dir.resolve("$name.png").writeBytes(requireNotNull(image.encodeToData()).bytes)
        }
    }

    @Test
    fun twoDesktopDirectoriesWithIsolatedServer() {
        assumeTrue(System.getenv("KAIXU_SOURCE_EVIDENCE") != null)
        val base = "http://127.0.0.1:58181/api/v1"
        check(System.getenv("KAIXU_API_URL") == base && System.getenv("KAIXU_TEST_SOURCE_ENABLED") == "true")
        val root = Files.createTempDirectory("kaixu-source-81").toFile()
        val email = "sim-${UUID.randomUUID()}@example.test"
        val password = UUID.randomUUID().toString()
        val api = DesktopApi(base) { UUID.randomUUID().toString() }
        runBlocking {
            val registration = DesktopSession(api, api.send("/auth/register", buildJsonObject {
                put("email", email)
                put("password", password)
                put("deviceId", UUID.randomUUID().toString())
                put("displayName", "联调测试")
            }))
            registration.logout()
        }
        val owner = TestHostOwner()
        val first = DesktopAppContainer(root = root.resolve("a"))
        val second = DesktopAppContainer(root = root.resolve("b"))
        val mounted = mutableStateOf<DesktopAppContainer?>(first)
        val simulator = mutableStateOf<SourceRepository?>(null)
        fun login(host: DesktopAppContainer) = runBlocking(Dispatchers.Main) {
            withTimeout(60_000) {
                while (host.state.value !is DesktopSpace) delay(50)
                host.login(email, password)
                while (!host.hasOnlineSession) {
                    check(host.accountStatus.value.error == null)
                    delay(50)
                }
                checkNotNull(host.sourceRepository((host.state.value as DesktopSpace).sources))
            }
        }
        try {
            compose.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    mounted.value?.let { host ->
                        val space = host.state.collectAsState().value as? DesktopSpace
                        val repo = simulator.value
                        key(host, space) {
                            if (space != null && repo != null && repo.isCurrent()) {
                                CompositionLocalProvider(LocalViewModelStoreOwner provides space) {
                                    KaiXuTheme { SourceRoute(repo, onLogin = {}) }
                                }
                            } else DesktopApp(container = host)
                        }
                    }
                }
            }
            val a = login(first)
            val b = login(second)
            fun open(repository: SourceRepository? = null) {
                compose.waitUntil(60_000) { compose.onAllNodesWithTag("titlebar-settings").fetchSemanticsNodes().isNotEmpty() }
                tap(compose.onNodeWithTag("titlebar-settings"))
                compose.waitUntil(10_000) { compose.onAllNodesWithTag("settings-sources").fetchSemanticsNodes().isNotEmpty() }
                val bindings = compose.onNodeWithTag("settings-sources")
                if (repository == null) {
                    bindings.assertIsNotEnabled()
                    return
                }
                tap(bindings)
                compose.waitUntil(10_000) { compose.onAllNodesWithTag("source-card-canvas").fetchSemanticsNodes().isNotEmpty() }
                // 设置页只绑定真实账号。模拟场景在隔离测试中单独挂载，沿用当前登录会话。
                check(repository.allowTest)
                compose.runOnIdle { simulator.value = repository }
                compose.waitUntil(60_000) {
                    compose.onAllNodes(hasText("＋  连接来源") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                }
            }
            fun latest() = runBlocking(Dispatchers.Main) { b.sources(null).items.single() }
            fun rows() = runBlocking(Dispatchers.Main) { b.candidates(b.sources(null).items.single().id, null).items }
            fun scenario(value: String) {
                click("修改配置")
                click(value)
                click("保存配置")
                waitText("测试场景  $value")
            }
            fun retrieve() {
                click("获取")
                waitText("查看原文")
            }
            open(a)
            click("＋  连接来源")
            click("模拟 Canvas")
            click("连接")
            waitText("测试场景  ok")
            retrieve()
            val v1 = rows().single()
            check(v1.isTest && v1.sourceVersion == "1" && !v1.recordKey.isNullOrEmpty())
            click("查看原文")
            waitText("123 字节")
            capture("preview")
            val success = checkNotNull(latest().lastSuccessAt)
            click("获取")
            compose.waitUntil(60_000) { latest().lastSuccessAt?.isAfter(success) == true }
            check(rows().single().id == v1.id)
            scenario("updated")
            click("获取")
            waitText("来源版本 2")
            val updated = rows()
            check(updated.size == 2 && updated.first().id != v1.id && updated.all { it.recordKey == v1.recordKey })
            check(updated.last().status == "SUPERSEDED")
            val before = latest().lastSuccessAt
            scenario("slow")
            click("获取")
            waitText("取消获取")
            click("取消获取")
            waitText("Canvas   /   已连接")
            click("暂停")
            waitText("暂停期间")
            compose.onNodeWithText("获取").assertIsNotEnabled()
            capture("paused")
            click("恢复")
            waitText("Canvas   /   已连接")
            Thread.sleep(5500)
            check(latest().let { !it.running && it.lastSuccessAt == before })
            check(rows() == updated)
            scenario("unauthorized")
            click("获取")
            waitText("来源授权已失效")
            check(latest().lastSuccessAt == before)
            scenario("unavailable")
            click("重试")
            waitText("来源暂时无法连接")
            capture("unavailable")
            check(latest().lastSuccessAt == before)
            scenario("updated")
            click("重试")
            waitText("Canvas   /   已连接")
            compose.waitUntil(60_000) { latest().lastSuccessAt?.isAfter(before) == true }
            compose.runOnIdle {
                simulator.value = null
                mounted.value = second
            }
            open(b)
            waitText("来源版本 2")
            capture("versions")
            check(rows() == updated)
            compose.runOnIdle { first.logout() }
            check(runCatching { runBlocking(Dispatchers.Main) { a.sources(null) } }.isFailure)
            compose.runOnIdle { second.logout() }
            open()
            compose.onAllNodesWithText("来源版本", substring = true).assertCountEquals(0)
        } finally {
            compose.runOnIdle { mounted.value = null }
            compose.waitForIdle()
            compose.runOnUiThread {
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
                owner.viewModelStore.clear()
            }
            runBlocking { first.shutdown(); second.shutdown() }
            root.deleteRecursively()
        }
    }
}
