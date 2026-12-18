package com.kaixu.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.kaixu.app.di.AppGraph
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.presentation.theme.KaiXuTheme
import com.kaixu.desktop.presentation.ui.workspaces.*
import com.kaixu.desktop.sync.SourceConfig
import com.kaixu.desktop.sync.SourceType
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.io.File
import java.nio.file.Files
import java.time.OffsetDateTime
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class WorkspaceFeedUiTest {
    @get:Rule val compose = createComposeRule()
    private val owner = TestHostOwner()
    private val mounted = mutableStateOf(true)
    private val directory = Files.createTempDirectory("workspace-feeds").toFile()
    private val db = openDesktopDatabase(directory.resolve("synthetic.db"))
    private val sources = LocalDataSources(db)
    private val graph = AppGraph(sources)
    private val project = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "交互设计小组") }
    private val a = project.id
    private val b = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "图形学基础").id }
    private val time = OffsetDateTime.parse("2031-05-07T10:20:00+08:00").toInstant().toEpochMilli()
    private val deadline = OffsetDateTime.parse("2031-05-09T06:30:00Z").toInstant().toEpochMilli()
    private val group = FeedBinding("wechat", SourceType.WECHAT, "group", "实验答疑群", "group", members = setOf("one"))
    private val course = FeedBinding("canvas", SourceType.CANVAS, "8", "交互设计", "course", kinds = setOf(FeedKind.ASSIGNMENT))
    private val task = FeedEntry("task", "course", FeedKind.ASSIGNMENT, "提交低保真原型", "请附上可用性测试记录。",
        time, updated = true, deadlineAt = deadline, version = "revision")
    private val message = FeedEntry("chat", "group", FeedKind.MESSAGE, "课程助教", "明天到设计教室讨论，会议材料见附件。",
        time - 120000, attachments = listOf(FeedAttachment("doc", "讨论提纲.pdf", 8092)), version = "chat-version")
    private val feed = WorkspaceFeed(listOf(group, course), listOf(task, message,
        task.copy(id = "file", kind = FeedKind.FILE, title = "参考材料", body = "", unread = false, updated = false,
            deadlineAt = null, attachments = listOf(FeedAttachment("99", "界面规范.pdf", 7680)))),
        time, canWrite = true, canUpload = true)
    private val engine = FeedTestEngine(mapOf(a to feed, b to feed))
    private val account = mutableStateOf(engine)
    private val notice = FeedNotice("notice", a, project.name, "实验答疑群、交互设计", 2)

    @After fun clear() {
        compose.runOnUiThread {
            mounted.value = false
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            owner.viewModelStore.clear()
        }
        db.close()
        directory.deleteRecursively()
    }

    private fun tag(name: String) = compose.onNodeWithTag(name)
    private fun tap(name: String) {
        tag(name).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }
    private fun waitFor(name: String) {
        compose.waitUntil(12_000) { compose.onAllNodesWithTag(name).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }
    private fun screenshot(name: String) {
        val dir = System.getenv("KAIXU_SCREENSHOT_DIR")?.let(::File) ?: return
        dir.mkdirs()
        Image.makeFromBitmap(compose.onRoot().captureToImage().asSkiaBitmap()).use {
            dir.resolve("feed-$name.png").writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
    }
    private fun app() {
        compose.setContent {
            if (mounted.value) CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalViewModelStoreOwner provides owner,
                LocalWorkspaceFeeds provides account.value,
            ) { DesktopApp(graph, localDataSources = sources) }
        }
    }
    private fun open(expectedUnread: Int = 2) {
        app()
        tap("nav-workspaces")
        waitFor("workspace-card-$a")
        compose.onNodeWithTag("feed-unread-$a", useUnmergedTree = true).assertTextEquals(expectedUnread.toString())
        tap("workspace-card-$a")
        waitFor("workspace-open-feed")
        tag("workspace-open-feed").assertIsDisplayed().performClick()
        waitFor("feed-list")
    }

    @Test fun directoryToFeedFiltersReadIgnoreAndPerWorkspaceIsolation() {
        open()
        compose.onNodeWithText("仅本机可见 · 不会自动同步给其他成员").assertIsDisplayed()
        compose.onNodeWithText("已更新").assertIsDisplayed()
        screenshot("overview")
        tap("feed-filter-group")
        tag("feed-entry-task").assertDoesNotExist()
        tag("feed-entry-chat").assertExists()
        compose.onNodeWithText("全部").performClick()
        tap("feed-only-files")
        tap("feed-only-unread")
        tag("feed-entry-task").assertDoesNotExist()
        tag("feed-entry-file").assertDoesNotExist()
        tap("feed-read-chat")
        compose.onNodeWithText("没有符合筛选条件的动态。").assertExists()
        tap("feed-only-files")
        tap("feed-ignore-task")
        assertEquals(listOf("READ:$a:chat:chat-version", "IGNORE:$a:task:revision"), engine.operations)
        tap("feed-back")
        tap("workspace-back")
        waitFor("workspace-card-$b")
        compose.onNodeWithTag("feed-unread-$a", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("feed-unread-$b", useUnmergedTree = true).assertTextEquals("2")
    }

    @Test fun noticeRoutesFromHomeToRealTaskAndEventFormsOnlyAfterReview() {
        engine.state.update { it.copy(notice = notice) }
        app()
        waitFor("feed-notice-open")
        screenshot("notice")
        tap("feed-notice-open")
        waitFor("feed-list")
        tap("feed-task-task")
        tag("workspace-quick-task-title").assertTextEquals(task.title)
        tag("workspace-quick-task-date").assertTextEquals("2031-05-09")
        tag("workspace-quick-task-time").assertTextEquals("14:30")
        assertTrue(runBlocking { sources.tasks.listTasks().isEmpty() })
        screenshot("review")
        compose.onNodeWithText("取消").performSemanticsAction(SemanticsActions.OnClick) { it() }
        assertTrue(engine.operations.isEmpty())
        tap("feed-task-task")
        tag("workspace-quick-task-title").performTextReplacement("检查交互原型")
        tap("workspace-quick-task-save")
        waitFor("feed-list")
        val saved = runBlocking { sources.tasks.listTasks().single() }
        assertEquals("检查交互原型", saved.title)
        assertEquals(a, saved.workspaceId)
        assertEquals(deadline, saved.deadlineAt)
        assertNull(saved.description)
        tap("feed-event-chat")
        tag("workspace-quick-event-title").performTextReplacement("设计讨论")
        assertTrue(runBlocking { sources.fixedEvents.listEvents().isEmpty() })
        tap("workspace-quick-event-save")
        waitFor("feed-list")
        val event = runBlocking { sources.fixedEvents.listEvents().single() }
        assertEquals(a, event.workspaceId)
        assertEquals("设计讨论", event.title)
        assertEquals(listOf("TASK:$a:task:revision", "EVENT:$a:chat:chat-version"), engine.operations)
    }

    @Test fun settingsRefreshBackfillAndReadableFailureStates() {
        open()
        tap("feed-refresh")
        tap("feed-settings")
        tag("feed-days").performTextReplacement("91")
        tag("feed-backfill").assertIsNotEnabled()
        tag("feed-days").performTextReplacement("14")
        tap("feed-backfill")
        tap("feed-interval-微信-0")
        tap("feed-interval-Canvas-30")
        tap("feed-frequency-save")
        assertEquals(0, engine.state.value.wechatMinutes)
        assertEquals(30, engine.state.value.canvasMinutes)
        assertEquals(listOf("refresh:$a:null", "refresh:$a:14"), engine.operations)
        engine.replace(a) { it.copy(entries = emptyList(), loading = true) }
        compose.onNodeWithText("正在加载来源动态…").assertExists()
        tag("feed-refresh").assertIsNotEnabled()
        engine.replace(a) { it.copy(loading = false, bindings = listOf(
            group.copy(status = "桥接离线，稍后自动重试"),
            course.copy(status = "授权已过期，请更新 Token", needsResume = true)),
            message = "更新频繁，已延长重试间隔") }
        compose.onNodeWithText("桥接离线", substring = true).assertExists()
        compose.onNodeWithText("请更新 Token", substring = true).assertExists()
        compose.onNodeWithText("暂无动态", substring = true).assertExists()
        screenshot("status")
        compose.onNodeWithText("已更新授权，恢复").performClick()
        assertEquals("resume:$a:canvas", engine.operations.last())
        engine.fail = true
        tap("feed-refresh")
        compose.onNodeWithText("操作未完成", substring = true).assertExists()
        compose.onNodeWithText("private-error", substring = true).assertDoesNotExist()
        engine.replace(a) { WorkspaceFeed() }
        compose.onNodeWithText("尚未绑定来源", substring = true).assertExists()
    }

    @Test fun accountSwitchOrRevocationInvalidatesNotificationsBadgesAndStaleApprovals() {
        open()
        tap("feed-filter-group")
        tap("feed-upload-chat-doc")
        val confirm = tag("feed-upload-confirm").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        engine.state.update { it.copy(notice = notice) }
        val navigate = tag("feed-notice-open").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        engine.state.update { it.copy(workspaces = it.workspaces - a) }
        compose.waitForIdle()
        tag("feed-notice").assertDoesNotExist()
        tag("feed-upload-confirm").assertDoesNotExist()
        tag("workspace-open-feed").assertDoesNotExist()
        compose.runOnIdle { confirm(); navigate() }
        assertTrue(engine.operations.isEmpty())
        tap("workspace-back")
        waitFor("workspace-card-$b")
        compose.onNodeWithTag("feed-unread-$a", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("feed-unread-$b", useUnmergedTree = true).assertExists()
        engine.state.update { it.copy(workspaces = it.workspaces + (a to feed), notice = notice.copy(id = "n2")) }
        tap("feed-notice-open")
        waitFor("feed-list")
        tap("feed-task-task")
        val save = tag("workspace-quick-task-save").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        compose.runOnIdle { account.value = FeedTestEngine(emptyMap()) }
        compose.waitForIdle()
        engine.state.update { it.copy(notice = notice.copy(id = "late")) }
        compose.runOnIdle { save(); navigate() }
        tag("feed-notice").assertDoesNotExist()
        tag("workspace-quick-task-save").assertDoesNotExist()
        tag("workspace-feed").assertDoesNotExist()
        assertTrue(runBlocking { sources.tasks.listTasks().isEmpty() })
        assertTrue(engine.operations.isEmpty())
    }

    @Test fun sharedFilesNeedReviewAndVersionChangesCancelPendingSubmission() {
        compose.setContent {
            if (mounted.value) KaiXuTheme {
                val state by engine.state.collectAsState()
                WorkspaceFeedScreen(project.copy(visibility = "SHARED"), engine, state, state.workspaces.getValue(a),
                    null, null, null, null) {}
            }
        }
        tap("feed-filter-group")
        tag("feed-event-chat").assertIsNotEnabled()
        tap("feed-download-chat-doc")
        tap("feed-upload-chat-doc")
        compose.onNodeWithText("共享成员可查看", substring = true).assertExists()
        screenshot("attachment")
        tap("feed-upload-cancel")
        assertEquals(listOf("file:$a:chat:doc:false:chat-version"), engine.operations)
        tap("feed-upload-chat-doc")
        engine.replace(a) { it.copy(entries = listOf(message.copy(version = "new"))) }
        compose.waitForIdle()
        tag("feed-upload-confirm").assertDoesNotExist()
        assertEquals(1, engine.operations.size)
        tap("feed-upload-chat-doc")
        tap("feed-upload-confirm")
        assertEquals("file:$a:chat:doc:true:new", engine.operations.last())
        engine.replace(a) { feed.copy(canUpload = false) }
        tag("feed-upload-chat-doc").assertIsNotEnabled()
        tap("feed-filter-course")
        tap("feed-only-files")
        tap("feed-download-file-99")
        assertEquals("file:$a:file:99:false:revision", engine.operations.last())
    }

    @Test fun authorizedCacheSurvivesFailureButCourseWithdrawalRejectsOldFileActions() {
        open()
        tap("feed-filter-course")
        tap("feed-only-files")
        engine.replace(a) { it.copy(message = "连接中断，将稍后重试。") }
        waitFor("feed-download-file-99")
        val download = tag("feed-download-file-99").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        tap("feed-upload-file-99")
        val upload = tag("feed-upload-confirm").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        engine.state.update { it.copy(notice = notice.copy(sourceLabel = course.name)) }
        waitFor("feed-notice-open")
        val navigate = tag("feed-notice-open").fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        engine.state.update { state ->
            val narrowed = feed.copy(entries = listOf(message), message = "课程不在当前选课范围。")
            state.copy(workspaces = state.workspaces + (a to narrowed), notice = null)
        }
        waitFor("feed-list")
        tag("feed-upload-confirm").assertDoesNotExist()
        tag("feed-entry-file").assertDoesNotExist()
        tag("feed-notice").assertDoesNotExist()
        compose.runOnIdle { upload(); download(); navigate() }
        tap("feed-filter-group")
        tag("feed-entry-chat").assertExists()
        assertTrue(engine.operations.isEmpty())
        assertEquals(feed, engine.state.value.workspaces[b])
    }

    @Test fun quizUsesOnlyReportedDeadlineAndUpdatesFollowSourceVersion() {
        val quiz = task.copy(kind = FeedKind.QUIZ, title = "图形学小测", version = "B", updated = false, deadlineAt = null)
        engine.replace(a) { it.copy(entries = listOf(quiz)) }
        open(expectedUnread = 1)
        compose.onNodeWithText("已更新").assertDoesNotExist()
        tap("feed-task-task")
        tag("workspace-quick-task-title").assertTextEquals(quiz.title)
        tag("workspace-quick-task-date").assertDoesNotExist()
        compose.onNodeWithText("没有可核实的 Canvas 截止时间", substring = true).assertExists()
        engine.replace(a) { it.copy(entries = listOf(quiz.copy(version = "A", updated = true, deadlineAt = deadline))) }
        waitFor("feed-list")
        compose.onNodeWithText("已更新").assertExists()
        tap("feed-task-task")
        tag("workspace-quick-task-time").assertTextEquals("14:30")
        engine.replace(a) { it.copy(canWrite = false) }
        waitFor("feed-list")
        tag("feed-task-task").assertIsNotEnabled()
        assertTrue(engine.operations.isEmpty())
        assertTrue(runBlocking { sources.tasks.listTasks().isEmpty() })
    }

    @Test fun multipleBindingsAreIndependentAllMembersExplicitAndCanvasLimitedToSelectedCourses() {
        SourceFixture().use { fixture ->
            fixture.userReady = true
            fixture.savedCourses()
            val repo = runBlocking { fixture.api.login("example@example.com", "synthetic").sourceRepository { true } }
            val canvas = runBlocking { repo.sources(null).items.single() }
            val wechat = runBlocking {
                repo.save(SourceConfig(SourceType.WECHAT, "demo", "授权微信", listOf("g1"), listOf("u1")), null)
            }
            engine.replace(a) { WorkspaceFeed() }
            engine.state.update { it.copy(aiEnabled = true) }
            compose.setContent {
                if (mounted.value) CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    KaiXuTheme {
                        val state by engine.state.collectAsState()
                        Box(Modifier.size(920.dp, 740.dp)) {
                            WorkspaceFeedScreen(project, engine, state, state.workspaces.getValue(a),
                                repo, null, null, null) {}
                        }
                    }
                }
            }
            tap("feed-bindings")
            fun add(source: String) {
                waitFor("feed-add")
                tap("feed-add")
                waitFor("feed-source-$source")
                tap("feed-source-$source")
            }
            fun group(label: String) {
                val match = hasText(label, substring = true) and hasClickAction()
                compose.waitUntil(10_000) { compose.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(match).performSemanticsAction(SemanticsActions.OnClick) { it() }
                waitFor("member-u1")
            }
            add(wechat.id)
            group("课程讨论")
            tag("chat-bind").assertIsNotEnabled()
            tap("member-u1")
            tap("feed-ai")
            tap("chat-bind")
            add(wechat.id)
            group("实验小组")
            tap("member-u1")
            tag("feed-ai").assertIsNotEnabled()
            tap("feed-all")
            tag("feed-ai").assertDoesNotExist()
            compose.onNodeWithText("全群消息量", substring = true).assertExists()
            screenshot("all-members")
            tap("chat-bind")
            for (id in listOf("1", "8")) {
                add(canvas.id)
                tap("feed-course-names")
                compose.waitUntil(10_000) { compose.onAllNodesWithText("示例课程 1").fetchSemanticsNodes().isNotEmpty() }
                tag("feed-course-2").assertDoesNotExist()
                tap("feed-course-$id")
                if (id == "1") {
                    tap("feed-kind-ANNOUNCEMENT")
                    tap("feed-kind-ASSIGNMENT")
                    tap("feed-kind-FILE")
                    tag("chat-bind").assertIsNotEnabled()
                    tap("feed-kind-FILE")
                }
                tap("chat-bind")
            }
            waitFor("feed-add")
            screenshot("bindings")
            val records = engine.state.value.workspaces.getValue(a).bindings
            assertEquals(4, records.size)
            assertTrue(records[0].ai && records[0].members == setOf("u1") && !records[0].allMembers)
            assertTrue(records[1].allMembers && records[1].members.isEmpty() && !records[1].ai)
            assertEquals(setOf(FeedKind.FILE), records[2].kinds)
            assertTrue(FeedKind.QUIZ in records[3].kinds)
            tap("feed-toggle-new-0")
            val after = engine.state.value.workspaces.getValue(a).bindings
            assertEquals("g1", after.single { !it.enabled }.targetId)
            assertEquals(feed, engine.state.value.workspaces[b])
            assertEquals(0, fixture.ingestAttempts)
            assertFalse(fixture.failure)
        }
    }
}
