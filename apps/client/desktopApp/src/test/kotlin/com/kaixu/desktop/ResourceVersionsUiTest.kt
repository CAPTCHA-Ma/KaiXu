package com.kaixu.desktop

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.kaixu.app.di.AppGraph
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.sync.*
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.presentation.ui.resources.*
import com.kaixu.desktop.sync.*
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.io.File
import java.net.SocketTimeoutException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** 用真实服务、Room、桌面导航与 Compose 操作。仅替代系统文件对话框。 */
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
            click(hasTestTag("workspace-resources-back"))
            click(hasTestTag("overview-task-${task.id}"))
            click(hasText("关联已有资料"))
            click(hasText("关联"))
            waitFor(hasText("解除关联")).performScrollTo()
            screenshot("task")
            click(hasText(primary.name))
            waitFor(hasText("v2 · 当前版本"))
            click(hasText("删除资料"))
            waitFor(hasText("资料仍在使用"))
            waitFor(hasText("关联任务为 整理课堂笔记", substring = true))
            screenshot("protected", compose.onNodeWithTag("delete-resource-dialog"))
            click(hasText("知道了"))
            click(hasTestTag("restore-v1"))
            click(hasText("确认恢复"))
            waitFor(hasText("v3 · 当前版本"))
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
            click(hasText("删除资料"))
            click(hasText("确认删除"))
            compose.waitUntil(45_000) { aa.sync.resourceScopes.value[wid]?.records?.isEmpty() == true }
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
