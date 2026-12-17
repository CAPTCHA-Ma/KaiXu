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
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.room.execSQL
import androidx.room.useWriterConnection
import com.kaixu.app.di.AppGraph
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.entity.WorkspaceEntity
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.domain.model.workspaces.CourseRelationState
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import com.kaixu.data.datasource.local.sync.SyncRemote
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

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
            compose.onAllNodes(hasTestTag("workspace-create-btn") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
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

    private fun awaitTag(tag: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun save() {
        clickTag("workspace-editor-save")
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
            awaitTag("workspace-back")
            clickTag("workspace-edit-btn")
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
            // 零噪音校验：不再渲染“账号空间 / 独立本地”冗余文案，账号空间下提供“加入项目”入口
            compose.onNodeWithText("账号空间").assertDoesNotExist()
            compose.onNodeWithText("独立本地").assertDoesNotExist()
            compose.onNodeWithTag("workspace-join-btn").assertIsDisplayed()
            compose.onNodeWithText("甲的课程").assertDoesNotExist()
            compose.onNodeWithText("仅甲的草稿").assertDoesNotExist()
            compose.onNodeWithTag("workspace-back").assertDoesNotExist()
            compose.onNodeWithTag("workspace-search").assert(
                SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")),
            )
            screenshot("account-switch")
        } finally {
            runBlocking { host.shutdown() }
        }
    }

    private suspend fun authorize(account: LocalDataSources, project: WorkspaceEntity) {
        database.syncDao().merge(project)
        assertEquals(null, account.workspaces.findWorkspaceById(project.id))
        val scope = "workspace:" + project.id
        val remote = object : SyncRemote {
            override suspend fun verify() = account.actorId
            override suspend fun receipt(operationId: String): JsonObject = error("unexpected receipt")
            override suspend fun push(operations: List<JsonObject>): JsonObject = error("unexpected write")
            override suspend fun scopes(known: List<String>) = buildJsonObject {
                putJsonArray("scopes") { addJsonObject { put("scopeKey", scope); put("revision", "1") } }
                putJsonArray("revokedScopeKeys") {}
            }
            override suspend fun workspace(id: String) = buildJsonObject {
                put("id", id)
                put("ownerUserId", project.ownerUserId)
                put("name", project.name)
                put("version", project.serverVersion)
                put("visibility", "SHARED")
                put("kind", "PROJECT")
                put("status", "ACTIVE")
                put("description", JsonNull)
                put("archivedAt", JsonNull)
                put("createdAt", "2026-12-12T00:00:00Z")
                put("updatedAt", "2026-12-12T00:00:00Z")
                putJsonObject("courseRelation") { put("state", "PRIVATE"); put("label", "私人课程") }
                putJsonArray("allowedActions") { add("UPDATE"); add("CREATE_TASK") }
            }
            override suspend fun pull(key: String, revision: String, limit: Int, cursor: String?): JsonObject {
                val record = workspace(project.id)
                return buildJsonObject {
                    put("scopeKey", key)
                    put("revision", revision)
                    put("nextCursor", JsonNull)
                    put("complete", true)
                    putJsonArray("items") { addJsonObject { put("entityType", "WORKSPACE"); put("record", record) } }
                }
            }
        }
        requireNotNull(account.sync).refreshResources(remote)
    }

    @Test fun memberEditsDescriptionOfLongPrivateProjectWithoutCourseControlsAndKeepsDraftOnAbort() {
        val account = LocalDataSources(database, SpaceContext.account(ACCOUNT_B, 1))
        val long = "远".repeat(101)
        val project = WorkspaceEntity(
            name = long,
            kind = WorkspaceKind.PROJECT,
            ownerUserId = ACCOUNT_A,
            visibility = "SHARED",
            serverVersion = 1,
            syncState = SyncState.SYNCED,
            courseRelationState = CourseRelationState.PRIVATE,
        )
        runBlocking {
            authorize(account, project)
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
        // 目录卡片显示私人课程摘要与多人项目成员栏，已同步状态可见
        awaitText("私人课程")
        compose.onNodeWithTag("workspace-card-members-${project.id}", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("sync-${project.id}").assertTextContains("已同步")

        clickTag("workspace-card-${project.id}")
        awaitTag("workspace-shared-member-bar")
        // 详情头部：PRIVATE 课程不渲染跳转胶囊，非组长无归档菜单项，也不渲染说教式无权限文案
        compose.onNodeWithTag("workspace-linked-course-chip").assertDoesNotExist()
        compose.onNodeWithText("只有所有者可以归档。").assertDoesNotExist()

        clickTag("workspace-edit-btn")
        compose.onNodeWithTag("workspace-course").assertDoesNotExist()
        compose.onNodeWithTag("workspace-description").performTextInput("成员草稿")
        clickTag("workspace-editor-save")
        awaitText("保存失败，输入已保留。请核对权限和当前版本后重试。")
        compose.onNodeWithTag("workspace-description").assertTextContains("成员草稿")
        runBlocking {
            assertTrue(database.syncDao().outstanding().isEmpty())
            database.useWriterConnection { it.execSQL("DROP TRIGGER abort_insert") }
        }
        save()
        awaitTag("sync-${project.id}")
        compose.onNodeWithTag("sync-${project.id}").assertTextContains("待同步")
        val op = runBlocking { database.syncDao().outstanding().single() }
        val fields = Json.parseToJsonElement(op.payloadJson).jsonObject
        assertEquals(setOf("courseRelation", "description"), fields.keys)
        assertEquals(JsonPrimitive("KEEP"), fields.getValue("courseRelation").jsonObject["action"])
        assertEquals(long, runBlocking { account.workspaces.findWorkspaceById(project.id)?.name })
    }

    @Test fun ownerCanExplicitlyClearPrivateCourseFromEditor() {
        val account = LocalDataSources(database, SpaceContext.account(ACCOUNT_A, 1))
        val project = WorkspaceEntity(
            name = "交接后的项目",
            kind = WorkspaceKind.PROJECT,
            ownerUserId = ACCOUNT_A,
            visibility = "SHARED",
            serverVersion = 3,
            syncState = SyncState.SYNCED,
            courseRelationState = CourseRelationState.PRIVATE,
        )
        runBlocking { authorize(account, project) }
        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner) {
                    DesktopApp(AppGraph(account), account.workspaces, account)
                }
            }
        }
        clickTag("nav-workspaces")
        awaitText(project.name)
        awaitText("私人课程")
        clickTag("workspace-card-${project.id}")
        awaitTag("workspace-shared-member-bar")
        screenshot("private-owner")
        clickTag("workspace-edit-btn")
        compose.onNodeWithTag("workspace-course").assertExists()
        compose.onNodeWithText("解除关联").assertIsDisplayed().performClick()
        save()
        awaitTag("sync-${project.id}")
        compose.onNodeWithTag("sync-${project.id}").assertTextContains("待同步")
        screenshot("pending-owner")
        val op = runBlocking { database.syncDao().outstanding().single() }
        val fields = Json.parseToJsonElement(op.payloadJson).jsonObject
        assertEquals(JsonPrimitive("CLEAR"), fields.getValue("courseRelation").jsonObject["action"])
        assertEquals(CourseRelationState.NONE, runBlocking { account.workspaces.findWorkspaceById(project.id)?.courseRelationState })
    }

    @Test fun courseAndProjectManagementUseSamePersistentRecordsAndSwitchDirectoryViews() {
        assertTrue(runBlocking { sources.workspaces.listWorkspaces().isEmpty() })
        start()
        compose.onNodeWithText("独立本地").assertDoesNotExist()
        compose.onNodeWithTag("workspace-join-btn").assertDoesNotExist()

        clickTag("workspace-create-btn")
        compose.onNodeWithTag("workspace-name").performTextInput("数据库")
        save()
        awaitTag("workspace-back")
        compose.onNodeWithTag("workspace-shared-member-bar").assertDoesNotExist()
        screenshot("course")

        click("创建关联项目")
        compose.onNodeWithTag("workspace-name").performTextInput("数据库课程设计")
        save()
        awaitText("数据库课程设计")
        compose.onNodeWithTag("workspace-linked-course-chip").assertTextContains("数据库", substring = true)

        clickTag("workspace-edit-btn")
        compose.onNodeWithTag("workspace-description").performTextInput("小组项目")
        save()
        awaitText("小组项目")

        // 归档动作直达顶栏，页内展开确认，彻底移除 ··· 浮层菜单
        compose.onNodeWithTag("workspace-overflow-menu").assertDoesNotExist()
        awaitTag("workspace-action-archive")
        clickTag("workspace-action-archive")
        awaitTag("workspace-confirm-archive")
        compose.onNodeWithText("取消").assertIsDisplayed().performClick()
        compose.onNodeWithTag("workspace-confirm-archive").assertDoesNotExist()
        val beforeArchive = runBlocking { sources.workspaces.listWorkspaces(null) }
        assertEquals(WorkspaceStatus.ACTIVE, beforeArchive.single { it.kind == WorkspaceKind.PROJECT }.status)
        clickTag("workspace-action-archive")
        clickTag("workspace-confirm-archive")
        awaitTag("workspace-restore-btn")
        compose.onNodeWithTag("overview-archived").assertTextContains("归档项目")
        clickTag("workspace-restore-btn")
        awaitTag("workspace-edit-btn")
        screenshot("project")

        clickTag("workspace-back")
        awaitTag("workspace-create-btn")
        // 切换紧凑列表视图与页内名称排序滑块（无浮层下拉菜单）
        clickTag("workspace-view-LIST")
        compose.onNodeWithTag("workspace-view-LIST").assertIsSelected()
        compose.onNodeWithTag("workspace-sort-btn").assertDoesNotExist()
        awaitTag("workspace-sort-NAME_ASC")
        clickTag("workspace-sort-NAME_ASC")
        compose.onNodeWithTag("workspace-sort-NAME_ASC").assertIsSelected()
        clickTag("workspace-view-GRID")
        compose.onNodeWithTag("workspace-view-GRID").assertIsSelected()
        compose.onNodeWithTag("workspace-sort-NAME_ASC").assertIsSelected()
        screenshot("directory")

        val saved = runBlocking { sources.workspaces.listWorkspaces() }
        assertEquals(2, saved.size)
        val project = saved.single { it.kind == WorkspaceKind.PROJECT }
        assertEquals("小组项目", project.description)
        assertEquals(WorkspaceStatus.ACTIVE, project.status)
        assertEquals(saved.single { it.kind == WorkspaceKind.COURSE }.id, project.linkedCourseId)
        val reopened = openDesktopDatabase(file)
        try {
            assertEquals(project, runBlocking { LocalDataSources(reopened).workspaces.findWorkspaceById(project.id) })
        } finally {
            reopened.close()
        }
    }

    @Test fun returningFromDetailsRetainsFiltersAndCancelledDraftDoesNotWrite() {
        val course = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "算法") }
        runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "其他项目") }
        start()
        compose.onNodeWithTag("workspace-search").performTextInput("算法")
        clickTag("workspace-card-${course.id}")
        awaitTag("workspace-back")
        clickTag("workspace-back")
        compose.onNodeWithTag("workspace-search").assertTextContains("算法")
        compose.onNodeWithText("其他项目").assertDoesNotExist()
        clickTag("workspace-create-btn")
        compose.onNodeWithTag("workspace-name").performTextInput("未保存草稿")
        click("取消")
        clickTag("workspace-create-btn")
        compose.onNodeWithTag("workspace-name").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")),
        )
        click("取消")
        assertEquals(2, runBlocking { sources.workspaces.listWorkspaces(null).size })
    }

    @Test fun longDescriptionKeepsHeaderEditAccessibleAndFullTextScrollable() {
        val description = (1..40).joinToString("\n") { "第 $it 行：需要完整保留的课程说明。" }
        val course = runBlocking {
            sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "长说明课程", description)
        }
        start()
        compose.onNodeWithTag("workspace-card-${course.id}").performClick()
        awaitTag("workspace-back")

        // 长说明默认折叠不挤出顶栏编辑按钮及下方任务面板
        compose.onNodeWithTag("workspace-edit-btn").assertIsDisplayed().performClick()
        compose.onNodeWithTag("workspace-description").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(description)),
        )
        compose.onNodeWithText("取消").performClick()

        // 展开完整说明后可在限高区域内滚动至底部，且顶栏编辑按钮始终可见
        compose.onNodeWithTag("workspace-description-toggle").assertIsDisplayed().performClick()
        awaitTag("workspace-description-scroll")
        val descBox = compose.onNodeWithTag("workspace-description-scroll")
        descBox.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        compose.waitForIdle()
        val range = descBox.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("完整说明应能在限高容器内滚动阅读", range.maxValue() > 0f)
        assertEquals("说明能滚动至末尾", range.maxValue().toDouble(), range.value().toDouble(), 1.0)
        compose.onNodeWithTag("workspace-edit-btn").assertIsDisplayed()
        assertEquals(description, runBlocking { sources.workspaces.findWorkspaceById(course.id)?.description })
    }
}

private class WorkspaceTestOwner : LifecycleOwner, ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    override val viewModelStore = ViewModelStore()
}
