package com.kaixu.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.kaixu.app.di.AppGraph
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.sync.*
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.presentation.theme.KaiXuTheme
import com.kaixu.desktop.presentation.ui.resources.*
import com.kaixu.desktop.sync.*
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.io.File
import java.net.SocketTimeoutException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.jetbrains.skia.Image
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** 以合成响应检查向后兼容，另用真实服务、Room 与桌面导航验证完整操作。 */
class ResourceVersionsUiTest {
    @get:Rule val compose = createComposeRule()

    private class Owner : LifecycleOwner, ViewModelStoreOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val viewModelStore = ViewModelStore()
    }

    private fun waitFor(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        compose.waitUntil(45_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher)
    }

    private fun click(matcher: SemanticsMatcher) {
        waitFor(matcher and isEnabled()).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }

    private fun screenshot(name: String, node: SemanticsNodeInteraction = compose.onRoot()) {
        val path = File(System.getenv("KAIXU_SCREENSHOT_DIR") ?: "build/reports/resources", "$name.png")
        path.parentFile.mkdirs()
        compose.waitForIdle()
        Image.makeFromBitmap(node.captureToImage().asSkiaBitmap()).use {
            path.writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
    }

    @Test fun versionLabelsFollowTheDirectSourceAndAcceptLegacyRows() {
        fun version(number: Int, source: JsonPrimitive? = null) = buildJsonObject {
            put("attachmentId", "00000000-0000-4000-8000-00000000000$number")
            put("versionNo", number)
            put("fileName", "课堂笔记.txt")
            put("sizeBytes", 9)
            put("sha256", "a".repeat(64))
            put("uploadedByUserId", "00000000-0000-4000-8000-000000000010")
            put("uploadedByDisplayName", "林老师")
            put("createdAt", "2026-12-16T12:00:00+08:00")
            put("isCurrent", number == 4)
            if (source != null) put("restoredFromVersionNo", source)
        }.attachment()
        val history = listOf(version(4, JsonPrimitive(3)), version(3, JsonPrimitive(1)), version(2, JsonNull), version(1))
        assertEquals(listOf(3, 1, null, null), history.map { it.restoredFromVersionNo })
        compose.setContent {
            KaiXuTheme { Column { history.forEach { VersionLabel(it) } } }
        }
        compose.onNodeWithText("v4 · 当前版本").assertIsDisplayed()
        compose.onNodeWithText("由 v3 恢复").assertIsDisplayed()
        compose.onNodeWithText("由 v1 恢复").assertIsDisplayed()
        compose.onAllNodesWithText("恢复", substring = true).assertCountEquals(2)
    }

    @Test fun referenceNoticeListsOnlyReadableTasksAndFallsBackWhenEmpty() {
        val longTitle = "整理课堂笔记与课程材料".repeat(12)
        val titles = mutableStateOf(mapOf("one" to longTitle, "two" to "核对结论", "other" to "无关任务", "blank" to " "))
        compose.setContent {
            KaiXuTheme {
                Column(Modifier.width(240.dp)) {
                    ReferenceNotice(setOf("one", "two", "unavailable", "blank"), titles.value)
                }
            }
        }
        compose.onNodeWithText(longTitle).assertExists()
        compose.onNodeWithText("核对结论").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("无关任务").assertDoesNotExist()
        compose.onNodeWithText("unavailable", substring = true).assertDoesNotExist()
        compose.runOnIdle { titles.value = mapOf("blank" to " ") }
        compose.onNodeWithText("仍有任务引用此资料，请先核对并解除关联。").assertIsDisplayed()
        compose.onNodeWithText(longTitle).assertDoesNotExist()
    }

    @Test fun workspaceTaskAndHistory() {
        assumeTrue(System.getenv("KAIXU_RESOURCE_TEST") == "1")
        val owner = runBlocking { testSession("林老师", 58280) }
        val member = runBlocking { testSession("陈同学", 58281) }
        val dir = Files.createTempDirectory("k11-ui").toFile()
        val db = openDesktopDatabase(dir.resolve("owner/kaixu.db"))
        val a = LocalDataSources(db, SpaceContext.account(owner.account, 1))
        val b = LocalDataSources(openDesktopDatabase(dir.resolve("member/kaixu.db")), SpaceContext.account(member.account, 1))
        val aa = ResourceClient(a, owner) { true }
        val bb = ResourceClient(b, member) { true }
        val graph = AppGraph(a)
        val lifecycle = Owner()
        val visible = mutableStateOf(true)
        val primary = dir.resolve("课堂笔记.txt").apply { writeText("第一版") }
        val revised = dir.resolve("课后补充.txt").apply { writeText("第二版") }
        val dest = dir.resolve("下载.txt")
        try {
            val workspace = runBlocking { a.workspaces.createWorkspace(WorkspaceKind.PROJECT, "课程资料协作") }
            val wid = workspace.id
            val task = runBlocking { graph.taskUseCases.create(Task(title = "整理课堂笔记", workspaceId = wid)) }
            runBlocking {
                assertEquals(SyncResult.COMPLETE, aa.sync.synchronize(owner))
                share(owner, member, aa.sync.resourceScopes.value.getValue(wid))
                aa.refresh()
                bb.refresh()
            }
            compose.setContent {
                if (visible.value) CompositionLocalProvider(
                    LocalLifecycleOwner provides lifecycle, LocalViewModelStoreOwner provides lifecycle,
                    LocalResourceClient provides aa, LocalFilePicker provides { listOf(primary) },
                    LocalSaveVersion provides { dest },
                ) {
                    DesktopApp(graph, localDataSources = a)
                }
            }
            click(hasTestTag("nav-workspaces"))
            click(hasTestTag("workspace-card-$wid"))
            click(hasText("全部资料"))
            waitFor(hasText("上传文件"))
            screenshot("account-library")
            click(hasText("上传文件"))
            waitFor(hasText("v1 · 当前版本"))
            val first = aa.sync.resourceScopes.value.getValue(wid).records.values.single()
            val id = first.resource.id
            runBlocking {
                bb.refresh()
                bb.upload(wid, Upload(revised, id))
            }
            click(hasText("刷新资料"))
            waitFor(hasText("v2 · 当前版本"))
            click(hasText("← 返回"))
            waitFor(hasTestTag("account-resource-$id"))
            screenshot("account-library-file")
            click(hasTestTag("workspace-resources-back"))
            click(hasTestTag("overview-task-${task.id}"))
            click(hasTestTag("task-links-create"))
            click(hasTestTag("resource-kind-TEXT"))
            waitFor(hasTestTag("resource-name")).performTextReplacement("课堂笔记摘要")
            waitFor(hasTestTag("resource-text")).performTextReplacement("整理重点")
            click(hasTestTag("resource-save"))
            waitFor(hasText("解除关联"))
            val note = aa.sync.resourceScopes.value.getValue(wid).records.values.single { it.resource.name == "课堂笔记摘要" }
            assertTrue(task.id in note.linkedTaskIds)
            click(hasTestTag("task-link-${note.resource.id}"))
            compose.waitUntil(10_000) {
                aa.sync.resourceScopes.value[wid]?.records?.get(note.resource.id)?.linkedTaskIds?.isEmpty() == true
            }
            click(hasText("关联已有资料"))
            click(hasTestTag("task-link-$id"))
            waitFor(hasText("解除关联")).performScrollTo()
            screenshot("task")
            click(hasText(primary.name))
            waitFor(hasText("v2 · 当前版本"))
            click(hasText("删除资料"))
            waitFor(hasText("资料仍在使用"))
            waitFor(hasText("整理课堂笔记") and hasAnyAncestor(hasTestTag("delete-resource-dialog")))
            compose.onNodeWithText("确认删除").assertDoesNotExist()
            screenshot("protected", compose.onNodeWithTag("delete-resource-dialog"))
            click(hasText("知道了"))
            click(hasTestTag("restore-v1"))
            click(hasText("确认恢复"))
            waitFor(hasText("v3 · 当前版本"))
            val restored = runBlocking { aa.history(aa.sync.resourceScopes.value.getValue(wid).records.getValue(id)) }
                .single { it.current }
            if (restored.restoredFromVersionNo != null) {
                assertEquals(1, restored.restoredFromVersionNo)
                waitFor(hasText("由 v1 恢复") and hasAnyAncestor(hasTestTag("attachment-v3")))
            } else compose.onNodeWithText("由 v1 恢复").assertDoesNotExist()
            waitFor(hasTestTag("download-v1")).performScrollTo()
            screenshot("history")
            click(hasTestTag("download-v1"))
            waitFor(hasText("v1 已校验并保存。"))
            assertEquals(primary.readText(), dest.readText())
            runBlocking {
                val offline = object : SyncRemote by owner {
                    override suspend fun verify(): String = throw SocketTimeoutException()
                }
                assertEquals(SyncResult.UNAVAILABLE, aa.sync.synchronize(offline))
            }
            waitFor(hasTestTag("resource-unavailable"))
            compose.onNodeWithText(primary.name).assertDoesNotExist()
            compose.onNodeWithTag("download-v1").assertDoesNotExist()
            screenshot("offline")
            click(hasText("刷新资料"))
            waitFor(hasText("v3 · 当前版本"))
            click(hasText("解除关联"))
            compose.waitUntil(45_000) { aa.sync.resourceScopes.value[wid]?.records?.get(id)?.linkedTaskIds?.isEmpty() == true }
            runBlocking {
                bb.refresh()
                assertEquals(3, bb.history(bb.sync.resourceScopes.value.getValue(wid).records.getValue(id)).size)
            }
            if (restored.restoredFromVersionNo != null) {
                // 同一份内容连续恢复，v4 必须指向直接选择的 v3，不能按摘要追溯到 v1。
                runBlocking {
                    aa.restore(aa.sync.resourceScopes.value.getValue(wid).records.getValue(id), Restore(restored))
                }
                click(hasText("刷新资料"))
                waitFor(hasText("v4 · 当前版本"))
                waitFor(hasText("由 v3 恢复") and hasAnyAncestor(hasTestTag("attachment-v4")))
                waitFor(hasText("由 v1 恢复") and hasAnyAncestor(hasTestTag("attachment-v3")))
                screenshot("history-chain")
            }
            click(hasText("删除资料"))
            click(hasText("确认删除"))
            compose.waitUntil(45_000) { aa.sync.resourceScopes.value[wid]?.records?.keys == setOf(note.resource.id) }
            assertEquals("第一版", primary.readText())
        } finally {
            compose.runOnUiThread { visible.value = false }
            compose.waitForIdle()
            compose.runOnUiThread {
                lifecycle.lifecycle.currentState = Lifecycle.State.DESTROYED
                lifecycle.viewModelStore.clear()
            }
            runBlocking { a.close(); b.close() }
            dir.deleteRecursively()
        }
    }
}
