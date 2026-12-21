package com.kaixu.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.kaixu.desktop.presentation.ui.sources.LocalCandidateSaveAs
import com.kaixu.desktop.presentation.ui.sources.candidatePreview
import com.kaixu.desktop.presentation.viewmodel.sources.SourceViewModel
import com.kaixu.desktop.sync.FileRestriction
import java.io.File
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import org.jetbrains.skia.Image
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
class CandidateFilesUiTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private fun shown(text: String): SemanticsNodeInteraction {
        compose.waitUntil(20_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNodeWithText(text)
    }

    private fun click(text: String) {
        shown(text).assertIsEnabled().performScrollTo().performClick()
    }

    private fun capture(name: String, text: String) {
        shown(text).performScrollTo().assertIsDisplayed()
        compose.onAllNodesWithText("PRIVATE", substring = true).assertCountEquals(0)
        val dir = System.getenv("KAIXU_CANDIDATE_EVIDENCE")?.let(::File) ?: return
        dir.mkdirs()
        Image.makeFromBitmap(compose.onRoot().captureToImage().asSkiaBitmap()).use {
            dir.resolve("$name.png").writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
    }

    private fun preview(server: CandidateFileServer, pick: (String) -> File? = { error("Unexpected dialog") },
                        run: () -> Unit) {
        val owner = TestHostOwner()
        val mounted = mutableStateOf(true)
        try {
            compose.setContent {
                if (mounted.value) CompositionLocalProvider(
                    LocalLifecycleOwner provides owner,
                    LocalViewModelStoreOwner provides owner,
                    LocalCandidateSaveAs provides pick,
                    LocalTextStyle provides LocalTextStyle.current.copy(fontFamily = if (
                        System.getProperty("os.name").startsWith("Windows")) FontFamily("Microsoft YaHei UI")
                        else FontFamily.SansSerif),
                ) {
                    // 账号绑定页只显示连接状态，附件交互由候选预览组件负责。
                    val model = viewModel<SourceViewModel> { SourceViewModel(server.repo) }
                    val ui = model.state.collectAsStateWithLifecycle().value
                    LazyColumn(Modifier.fillMaxSize().background(Color.White)) {
                        candidatePreview(ui, model)
                    }
                }
            }
            run()
        } finally {
            compose.runOnIdle { mounted.value = false }
            compose.waitForIdle()
            compose.runOnUiThread {
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
                owner.viewModelStore.clear()
            }
        }
    }

    @Test
    fun normalCanvasPreviewCancelSaveConflictAndPermissions() {
        CandidateFileServer().use { server ->
            var next: File? = null
            val saved = folder.root.resolve("picked.txt")
            preview(server, { name -> assertEquals("练习.txt", name); next }) {
                click("查看原文")
                click("下载附件")
                assertFalse(server.filePath in server.calls)
                next = saved
                click("下载附件")
                capture("canvas", "附件已保存。")
                assertArrayEquals(byteArrayOf(7, 7, 7), saved.readBytes())
                click("下载附件")
                shown("目标已有同名文件，请另选文件名。")
                assertEquals(1, server.calls.count { it == server.filePath })
                next = folder.root.resolve("denied.txt")
                server.download = { json("""{"code":"FORBIDDEN","detail":"PRIVATE"}""", 403) }
                click("下载附件")
                capture("denied", "当前账号没有操作权限，请核对授权。")
                assertFalse(next!!.exists())
            }
        }
    }

    @Test
    fun normalWeChatPreviewIdentifiesConflictAndBadReceipt() {
        CandidateFileServer("WECHAT").use { server ->
            preview(server) {
                click("查看详情")
                shown("接收文件")
                assertTrue(server.receipts.isEmpty())
                click("接收文件")
                capture("wechat", "已接收，大小和摘要校验通过。")
                server.receipt = """{"code":"FILE_EXISTS","detail":"PRIVATE"}"""
                server.receiptStatus = 409
                click("接收文件")
                capture("conflict", "接收目录已有同名文件，内容未核验，未覆盖。")
                server.receipt = """{"status":"VERIFIED","fileName":"练习.txt","sizeBytes":3}"""
                server.receiptStatus = 200
                click("接收文件")
                shown("大小或摘要校验失败")
                assertEquals(3, server.receipts.size)
            }
        }
    }

    @Test
    fun sourceReceivesWeChatAndRestrictsLegacyFiles() {
        CandidateFileServer("WECHAT").use { server ->
            preview(server) {
                shown("课程资料更新")
                click("查看详情")
                click("接收文件")
                capture("all-wechat", "已接收，大小和摘要校验通过。")
                server.detail = JsonObject(server.detail - "sourceMessageId")
                click("查看详情")
                capture("legacy", FileRestriction.HISTORY.label)
                shown("接收文件").assertIsNotEnabled()
                assertEquals(1, server.receipts.size)
            }
        }
    }
}
