package com.kaixu.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.*
import androidx.room.execSQL
import androidx.room.useWriterConnection
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.entity.WorkspaceEntity
import com.kaixu.domain.model.workspaces.CourseRelationState
import com.kaixu.domain.model.workspaces.SyncState
import kotlinx.serialization.json.*

import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.kaixu.app.di.AppGraph
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class WorkspaceScreenTest {
    @get:Rule val compose = createComposeRule()
    private val owner = WorkspaceTestOwner()
    private val visible = mutableStateOf(true)
    private val directory = Files.createTempDirectory("kaixu-workspace-ui").toFile()
    private val file = directory.resolve("test.db")
    private val database = openDesktopDatabase(file)
    private val sources = LocalDataSources(database)

    private fun start() {
        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner) {
                    Box(Modifier.fillMaxSize()) {
                        DesktopApp(AppGraph(sources), sources.workspaces)
                    }
                }
            }
        }
        clickTag("nav-workspaces")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("新建工作区") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }

    @After fun close() {
        compose.runOnUiThread {
            visible.value = false
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            owner.viewModelStore.clear()
        }
        compose.waitForIdle()
        database.close()
        directory.deleteRecursively()
    }

    private fun click(text: String) {
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick) { it() }
    }

    private fun clickTag(tag: String) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick) { it() }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun save() {
        click("保存")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("workspace-name").fetchSemanticsNodes().isEmpty()
        }
    }

    private fun screenshot(name: String) {
        val image = compose.onRoot().captureToImage()
        val output = File(System.getenv("KAIXU_SCREENSHOT_DIR") ?: "build/reports/workspaces", "$name.png")
        output.parentFile.mkdirs()
        Image.makeFromBitmap(image.asSkiaBitmap()).use {
            output.writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
    }

    @Test fun changingAccountDropsOpenEditorFiltersDetailsAndHistory() {
        val sessions = Channel<String?>()
        val host = DesktopAppContainer(sessions.receiveAsFlow(), directory)
        fun login(id: String, title: String) = runBlocking {
            withTimeout(30_000) {
                sessions.send(id)
                val space = host.state.filterIsInstance<DesktopSpace>().first { it.context.accountId == id }
                space.sources.workspaces.createWorkspace(WorkspaceKind.COURSE, title)
            }
        }
        try {
            val a = login(ACCOUNT_A, "甲的课程")
            compose.setContent {
                if (visible.value) {
                    CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner) {
                        DesktopApp(container = host)
                    }
                }
            }
            clickTag("nav-workspaces")
            awaitText("甲的课程")
            compose.onNodeWithTag("workspace-search").performTextInput("甲")
            clickTag("workspace-card-${a.id}")
            awaitText("← 返回工作区")
            click("设置")
            click("编辑工作区")
            compose.onNodeWithTag("workspace-description").performTextInput("仅甲的草稿")
            compose.onNodeWithTag("titlebar-back").assertIsEnabled()

            login(ACCOUNT_B, "乙的课程")
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("workspace-description").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodesWithTag("nav-workspaces").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("titlebar-back").assertIsNotEnabled()
            compose.onNodeWithTag("titlebar-forward").assertIsNotEnabled()
            clickTag("nav-workspaces")
            awaitText("乙的课程")
            compose.onNodeWithText("账号空间").assertIsDisplayed()
            compose.onNodeWithText("甲的课程").assertDoesNotExist()
            compose.onNodeWithText("仅甲的草稿").assertDoesNotExist()
            compose.onNodeWithText("← 返回工作区").assertDoesNotExist()
            compose.onNodeWithTag("workspace-search").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")),
            )
            screenshot("account-switch")
        } finally {
            runBlocking { host.shutdown() }
        }
    }

    @Test fun memberEditsDescriptionOfLongPrivateProjectWithoutCourseControlsAndKeepsDraftOnAbort() {
        val account = LocalDataSources(database, SpaceContext.account(ACCOUNT_B, 1))
        val long = "远".repeat(101)
        val project = WorkspaceEntity(name = long, kind = WorkspaceKind.PROJECT, ownerUserId = ACCOUNT_A,
            visibility = "SHARED", serverVersion = 1, syncState = SyncState.SYNCED,
            courseRelationState = CourseRelationState.PRIVATE)
        runBlocking {
            database.syncDao().merge(project)
            database.useWriterConnection {
                it.execSQL("CREATE TRIGGER abort_insert BEFORE INSERT ON sync_outbox BEGIN SELECT RAISE(ABORT,'test'); END")
            }
        }
        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner) {
                    DesktopApp(AppGraph(account), account.workspaces, account)
                }
            }
        }
        clickTag("nav-workspaces")
        awaitText(long)
        clickTag("workspace-card-${project.id}")
        awaitText("私人课程")
        click("设置")
        awaitText("只有所有者可以归档。")
        click("编辑工作区")
        compose.onNodeWithTag("workspace-course").assertDoesNotExist()
        compose.onNodeWithTag("workspace-description").performTextInput("成员草稿")
        click("保存")
        awaitText("保存失败，输入已保留。请核对权限和当前版本后重试。")
        compose.onNodeWithTag("workspace-description").assertTextContains("成员草稿")
        runBlocking {
            assertTrue(database.syncDao().outstanding().isEmpty())
            database.useWriterConnection { it.execSQL("DROP TRIGGER abort_insert") }
        }
        save()
        awaitText("已保存到本地 · 待同步")
        val op = runBlocking { database.syncDao().outstanding().single() }
        val fields = Json.parseToJsonElement(op.payloadJson).jsonObject
        assertEquals(setOf("courseRelation", "description"), fields.keys)
        assertEquals(JsonPrimitive("KEEP"), fields.getValue("courseRelation").jsonObject["action"])
        assertEquals(long, runBlocking { account.workspaces.findWorkspaceById(project.id)?.name })
    }

    @Test fun ownerCanExplicitlyClearPrivateCourseFromEditor() {
        val account = LocalDataSources(database, SpaceContext.account(ACCOUNT_A, 1))
        val project = WorkspaceEntity(name = "交接后的项目", kind = WorkspaceKind.PROJECT, ownerUserId = ACCOUNT_A,
            visibility = "SHARED", serverVersion = 3, syncState = SyncState.SYNCED,
            courseRelationState = CourseRelationState.PRIVATE)
        runBlocking { database.syncDao().merge(project) }
        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner) {
                    DesktopApp(AppGraph(account), account.workspaces, account)
                }
            }
        }
        clickTag("nav-workspaces")
        awaitText(project.name)
        clickTag("workspace-card-${project.id}")
        awaitText("私人课程")
        screenshot("private-owner")
        click("设置")
        click("编辑工作区")
        clickTag("workspace-course")
        click("解除关联")
        save()
        awaitText("已保存到本地 · 待同步")
        screenshot("pending-owner")
        val op = runBlocking { database.syncDao().outstanding().single() }
        val fields = Json.parseToJsonElement(op.payloadJson).jsonObject
        assertEquals(JsonPrimitive("CLEAR"), fields.getValue("courseRelation").jsonObject["action"])
        assertEquals(CourseRelationState.NONE, runBlocking { account.workspaces.findWorkspaceById(project.id)?.courseRelationState })
    }

    @Test fun courseAndProjectManagementUseSamePersistentRecords() {
        assertTrue(runBlocking { sources.workspaces.listWorkspaces().isEmpty() })
        start()
        click("新建工作区")
        compose.onNodeWithTag("workspace-name").performTextInput("数据库")
        save()
        awaitText("← 返回工作区")
        screenshot("course")
        click("创建关联项目")
        compose.onNodeWithTag("workspace-name").performTextInput("数据库课程设计")
        save()
        awaitText("数据库课程设计")
        click("设置")
        click("编辑工作区")
        compose.onNodeWithTag("workspace-description").performTextInput("小组项目")
        save()
        awaitText("小组项目")
        click("设置")
        click("归档工作区")
        click("确认归档")
        awaitText("恢复工作区")
        click("恢复工作区")
        awaitText("编辑工作区")
        click("概览")
        screenshot("project")
        click("← 返回工作区")
        awaitText("新建工作区")
        screenshot("directory")
        val saved = runBlocking { sources.workspaces.listWorkspaces() }
        assertEquals(2, saved.size)
        val project = saved.single { it.kind == WorkspaceKind.PROJECT }
        assertEquals("小组项目", project.description)
        assertEquals(WorkspaceStatus.ACTIVE, project.status)
        assertEquals(saved.single { it.kind == WorkspaceKind.COURSE }.id, project.linkedCourseId)
        // 另开连接重新读取同一文件，检查 UI 操作实际落库。
        val reopened = openDesktopDatabase(file)
        try {
            assertEquals(project, runBlocking { LocalDataSources(reopened).workspaces.findWorkspaceById(project.id) })
        } finally { reopened.close() }
    }

    @Test fun returningFromDetailsRetainsFiltersAndCancelledDraftDoesNotWrite() {
        val course = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "算法") }
        runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "其他项目") }
        start()
        compose.onNodeWithTag("workspace-search").performTextInput("算法")
        clickTag("workspace-card-${course.id}")
        awaitText("← 返回工作区")
        click("← 返回工作区")
        compose.onNodeWithTag("workspace-search").assertTextContains("算法")
        compose.onNodeWithText("其他项目").assertDoesNotExist()
        click("新建工作区")
        compose.onNodeWithTag("workspace-name").performTextInput("未保存草稿")
        click("取消")
        click("新建工作区")
        compose.onNodeWithTag("workspace-name").assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        click("取消")
        assertEquals(2, runBlocking { sources.workspaces.listWorkspaces(null).size })
    }

    @Test fun longDescriptionKeepsSettingsAccessibleAndFullTextEditable() {
        val description = (1..40).joinToString("\n") { "第 $it 行：需要完整保留的课程说明。" }
        val course = runBlocking {
            sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "长说明课程", description)
        }
        start()
        compose.onNodeWithTag("workspace-card-${course.id}").performClick()
        awaitText("← 返回工作区")

        // 必须先验证可见并实际点击，防止语义回调绕过被长说明挤出屏幕的设置页签。
        compose.onNodeWithText("设置").assertIsDisplayed().performClick()
        compose.onNodeWithText("编辑工作区").assertIsDisplayed().performClick()
        compose.onNodeWithTag("workspace-description").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(description)),
        )
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("概览").assertIsDisplayed().performClick()
        compose.onNodeWithText(description).assertExists()

        val body = compose.onNodeWithTag("workspace-detail-scroll")
        body.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()
        val range = body.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("完整说明应能在概览内容区域滚动阅读", range.maxValue() > 0f)
        assertEquals("概览能滚动至内容末尾", range.maxValue().toDouble(), range.value().toDouble(), 1.0)
        compose.onNodeWithText("设置").assertIsDisplayed().performClick()
        compose.onNodeWithText("编辑工作区").assertIsDisplayed()
        assertEquals(description, runBlocking { sources.workspaces.findWorkspaceById(course.id)?.description })
    }
}

private class WorkspaceTestOwner : LifecycleOwner, ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    override val viewModelStore = ViewModelStore()
}
