package com.kaixu.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.desktop.presentation.ui.sources.LocalCandidateSaveAs
import com.kaixu.desktop.sync.*
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.*
import org.jetbrains.skia.Image
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/**
 * 验证设置页内的单账号来源绑定 UI：
 * - 仅展示 Canvas 与微信两个单账号绑定卡片，无候选预览或冗余配置项；
 * - Canvas 配置单个站点与访问令牌，支持校验、更新令牌、暂停恢复与解除绑定；
 * - 微信自动提取当前登录账号，支持一键绑定、账号检测、暂停恢复与解除绑定；
 * - 已下线旧来源仅提供精简清理入口，退出登录后禁用来源管理。
 */
class SourceSidebarTest {
    @get:Rule val compose = createComposeRule()

    private fun waitFor(matcher: SemanticsMatcher) {
        compose.waitUntil(30_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun shown(text: String) = waitFor(hasText(text, substring = true))

    private fun tap(matcher: SemanticsMatcher) {
        waitFor(matcher and isEnabled())
        val node = compose.onAllNodes(matcher and isEnabled()).onFirst()
        val action = node.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnUiThread { action() }
        compose.waitForIdle()
    }

    private fun tapTag(name: String) = tap(hasTestTag(name))
    private fun click(text: String) = tap(hasText(text))
    private fun tag(name: String) = compose.onNodeWithTag(name)

    private fun input(name: String, value: String) {
        waitFor(hasTestTag(name))
        tag(name).performTextReplacement(value)
        compose.waitForIdle()
    }

    private fun screenshot(name: String) {
        val dir = System.getenv("KAIXU_SCREENSHOT_DIR")?.let(::File) ?: return
        dir.mkdirs()
        compose.waitForIdle()
        Image.makeFromBitmap(compose.onRoot().captureToImage().asSkiaBitmap()).use {
            dir.resolve("settings-sources-$name.png").writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
    }

    private var canvasTarget: File? = null

    private fun withHost(
        api: DesktopApi,
        email: String,
        password: String,
        actions: (DesktopAppContainer) -> Unit,
    ) {
        val root = Files.createTempDirectory("source-ui").toFile()
        val host = DesktopAppContainer(root, api)
        val owner = TestHostOwner()
        val mounted = mutableStateOf(true)
        try {
            compose.setContent {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner,
                    LocalCandidateSaveAs provides { name ->
                        check(name == "练习.txt")
                        root.resolve("canvas.txt").also { canvasTarget = it }
                    },
                ) {
                    if (mounted.value) DesktopApp(container = host)
                }
            }
            runBlocking(Dispatchers.Main) {
                withTimeout(60_000) {
                    while (host.state.value !is DesktopSpace) delay(50)
                    host.login(email, password)
                    while (!host.hasOnlineSession) {
                        check(host.accountStatus.value.error == null)
                        delay(50)
                    }
                }
            }
            tap(hasTestTag("titlebar-settings"))
            tap(hasTestTag("settings-sources"))
            waitFor(hasTestTag("source-management"))
            actions(host)
        } finally {
            compose.runOnIdle { mounted.value = false }
            compose.waitForIdle()
            compose.runOnUiThread {
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
                owner.viewModelStore.clear()
            }
            runBlocking { host.shutdown() }
            root.deleteRecursively()
        }
    }

    @Test
    fun settingsShowsSingleCanvasAndWeChatCardsWithoutCandidatePreview() {
        SourceFixture().use { stub ->
            withHost(stub.api, "example@example.test", UUID.randomUUID().toString()) {
                waitFor(hasTestTag("source-card-canvas"))
                waitFor(hasTestTag("source-card-wechat"))
                // 不再出现多余的“连接来源”向导、QQ/课表或候选预览
                compose.onNodeWithText("＋  连接来源").assertDoesNotExist()
                compose.onNodeWithText("候选预览").assertDoesNotExist()
                compose.onNodeWithText("来源详情").assertDoesNotExist()
                compose.onNodeWithText("QQ").assertDoesNotExist()
                compose.onNodeWithText("课表").assertDoesNotExist()

                // Canvas 网址和令牌校验 + 密码语义保护
                waitFor(hasTestTag("canvas-pat"))
                val semantics = tag("canvas-pat").fetchSemanticsNode().config
                assertTrue(SemanticsProperties.Password in semantics)
                assertFalse(SemanticsActions.CopyText in semantics)
                assertFalse(SemanticsActions.CutText in semantics)

                input("source-url", "https://canvas.example/courses/7")
                input("canvas-pat", stub.syntheticInput())
                tag("canvas-bind-btn").assertIsNotEnabled()
                shown("不含课程路径或查询参数")

                // 微信自动探测本机账号并给出可读错误提示
                shown("请核对本机账号")
                screenshot("unbound")
            }
            assertTrue(stub.bridgeRequests.isNotEmpty())
        }
    }

    @Test
    fun bindSingleCanvasAndWeChatUpdatePauseUnbindAndSignOut() {
        SourceFixture().use { stub ->
            stub.userReady = true
            withHost(stub.api, "example@example.test", UUID.randomUUID().toString()) { host ->
                waitFor(hasTestTag("source-card-canvas"))
                waitFor(hasTestTag("source-card-wechat"))

                // 1. 绑定单个 Canvas 账号
                input("source-url", "https://canvas.example/")
                input("canvas-pat", stub.syntheticInput())
                tapTag("canvas-bind-btn")
                shown("已读取 8 门课程")
                // 绑定后不可重复新增 Canvas，只展示更改绑定相关操作，且不显示候选预览
                tag("canvas-bind-btn").assertDoesNotExist()
                tag("canvas-edit-token-btn").assertExists()
                compose.onNodeWithText("候选预览").assertDoesNotExist()
                compose.onNodeWithText("查看原文").assertDoesNotExist()

                // 更新 Canvas 令牌
                stub.empty = true
                tapTag("canvas-edit-token-btn")
                input("canvas-pat", stub.syntheticInput())
                tapTag("canvas-save-token-btn")
                shown("已读取 0 门课程")

                // 暂停与恢复 Canvas
                tapTag("canvas-pause-btn")
                shown("已暂停")
                tapTag("canvas-pause-btn")
                shown("已恢复同步")

                // 2. 微信自动提取本机账号并绑定单个账号
                shown("检测到当前微信账号：demo")
                tapTag("wechat-bind-btn")
                shown("当前账号  demo")
                tag("wechat-bind-btn").assertDoesNotExist()
                tag("wechat-check-btn").assertExists()

                // 检测当前本机账号一致
                tapTag("wechat-check-btn")
                shown("与绑定一致，连接正常")
                screenshot("bound")

                // 解除 Canvas 绑定后恢复为单账号绑定表单
                tapTag("canvas-unbind-btn")
                shown("解除 Canvas 绑定？")
                tapTag("source-unbind-confirm")
                waitFor(hasTestTag("canvas-bind-btn"))
                assertTrue(stub.writes == 2 && stub.ingestAttempts == 0)

                // 退出登录后禁用来源绑定入口
                compose.runOnIdle { host.logout() }
                tap(hasTestTag("titlebar-settings"))
                waitFor(hasTestTag("settings-sources") and !isEnabled())
            }
        }
    }

    @Test
    fun retiredSourceShowsOnlyCleanupWithoutCandidatePreview() {
        SourceFixture().use { stub ->
            stub.savedHistory()
            withHost(stub.api, "example@example.test", UUID.randomUUID().toString()) {
                waitFor(hasTestTag("retired-sources-card"))
                shown("往期课程群")
                // 设置页不展示历史候选预览
                compose.onNodeWithText("往期实验安排").assertDoesNotExist()
                compose.onNodeWithText("候选预览").assertDoesNotExist()
                compose.onNodeWithText("查看详情").assertDoesNotExist()

                click("删除来源")
                shown("确认删除旧来源？")
                click("取消")
                assertEquals(0, stub.deletes)

                click("删除来源")
                tapTag("source-unbind-confirm")
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithTag("retired-sources-card").fetchSemanticsNodes().isEmpty()
                }
            }
            assertEquals(0, stub.detailRequests)
            assertTrue(stub.deleted)
            assertEquals(listOf("DELETE"), stub.historyRequests)
            assertEquals(0, stub.ingestAttempts)
        }
    }

    @Test
    fun cancelDenyThenUnbindSavedCanvas() {
        SourceFixture().use { stub ->
            stub.savedCourses()
            withHost(stub.api, "example@example.test", UUID.randomUUID().toString()) {
                waitFor(hasTestTag("canvas-unbind-btn"))
                // 确认无候选信息拉取和展示
                compose.onNodeWithText("第八周实验安排").assertDoesNotExist()
                compose.onNodeWithText("候选预览").assertDoesNotExist()

                tapTag("canvas-unbind-btn")
                shown("解除 Canvas 绑定？")
                click("取消")
                assertEquals(0, stub.deletes)

                stub.denyDelete = true
                tapTag("canvas-unbind-btn")
                tapTag("source-unbind-confirm")
                shown("当前账号没有操作权限")
                assertEquals(1, stub.deletes)
                assertFalse(stub.deleted)

                stub.denyDelete = false
                tapTag("canvas-unbind-btn")
                tapTag("source-unbind-confirm")
                waitFor(hasTestTag("canvas-bind-btn"))
                assertEquals(2, stub.deletes)
                assertTrue(stub.deleted)
            }
        }
    }
}
