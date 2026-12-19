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
import com.kaixu.desktop.sync.*
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.io.File
import java.nio.file.Files
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.swing.Swing
import kotlinx.serialization.json.*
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
        .withMessageTitle()
    private val feed = WorkspaceFeed(listOf(group, course), listOf(task, message,
        task.copy(id = "file", kind = FeedKind.FILE, title = "参考材料", body = "", unread = false, updated = false,
            deadlineAt = null, attachments = listOf(FeedAttachment("99", "界面规范.pdf", 7680)))),
        time, canWrite = true, canUpload = true)
    private val engine = FeedTestEngine(mapOf(a to feed, b to feed))
    private val account = mutableStateOf<WorkspaceFeeds>(engine)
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
    private fun waitEnabled(name: String) {
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasTestTag(name) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }
    private fun waitText(text: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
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
        val eventDate = "workspace-quick-event-date"
        tap("$eventDate-calendar-toggle")
        waitFor("$eventDate-calendar-grid")
        tap("$eventDate-cal-next-month")
        tap("$eventDate-cal-prev-month")
        tap("$eventDate-calendar-dismiss")
        tag("$eventDate-calendar-grid").assertDoesNotExist()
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
        compose.onNodeWithText("检测到快照变化后约 2–3 秒", substring = true).assertExists()
        compose.onNodeWithText("不读取运行中的微信进程", substring = true).assertExists()
        screenshot("ux-settings")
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

    @Test fun normalFeedUsesCleanMessageForBothConfirmationForms() {
        val source = group.copy(sourceId = UUID.randomUUID().toString(), bindingId = UUID.randomUUID().toString())
        val rule = FeedRule(a, "demo", source, OffsetDateTime.parse("2031-05-07T10:18:00+08:00"))
        val row = LocalMessage("m", "demo", "group", "one", "课程助教", rule.since,
            "wxid_demo_1:\r\n提交原型草图\r\n请在周五前提交。", emptyList())
        val entry = rule.messageRecord(row).entry.copy(id = "chat")
        engine.replace(a) { it.copy(bindings = listOf(source), entries = listOf(entry)) }
        open(1)
        compose.onNodeWithText("实验答疑群 · 群消息 · 课程助教", substring = true).assertExists()
        compose.onNodeWithText("wxid_", substring = true).assertDoesNotExist()
        compose.onAllNodesWithText("提交原型草图", substring = true).assertCountEquals(1)
        compose.onNodeWithText("请在周五前提交。").assertExists()
        screenshot("ux-message")
        tap("feed-task-chat")
        tag("workspace-quick-task-title").assertTextEquals("提交原型草图")
        screenshot("ux-task")
        compose.onNodeWithText("取消").performSemanticsAction(SemanticsActions.OnClick) { it() }
        waitFor("feed-event-chat")
        tap("feed-event-chat")
        tag("workspace-quick-event-title").assertTextEquals("提交原型草图")
        screenshot("ux-event")
        assertTrue(runBlocking { sources.tasks.listTasks().isEmpty() && sources.fixedEvents.listEvents().isEmpty() })
    }

    @Test fun normalFeedDownloadUsesEdtAndOnlyTheSelectedFileShowsSafeFeedback() {
        CandidateFileServer().use { server ->
            val binding = course.copy(sourceId = server.sourceId, bindingId = UUID.randomUUID().toString(),
                targetId = "101", kinds = setOf(FeedKind.FILE))
            val rule = FeedRule(a, "example", binding, OffsetDateTime.now(shanghai))
            val prefs = ChatPreferences(directory, "synthetic")
            runBlocking { prefs.edit({ true }) { it.copy(rules = listOf(rule)) } }
            val store = FeedStore(directory.resolve("feeds"), "synthetic")
            val entry = FeedEntry("lecture", rule.id, FeedKind.FILE, "课程资料", "", time,
                attachments = listOf(FeedAttachment("42", "讲义.pdf", 3), FeedAttachment("43", "练习.pdf", 5)), version = "a")
            store.write(rule, FeedJournal().merge(listOf(FeedRecord(entry)), time, false)) { true }
            val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
            val local = directory.resolve("课程笔记.pdf")
            var pick: () -> File? = { local }
            val files = FeedFiles(server.repo, { _, _, _ -> error("upload") }) { save, _, name ->
                assertTrue(SwingUtilities.isEventDispatchThread())
                assertTrue(save)
                assertEquals("讲义.pdf", name)
                pick()
            }
            val runtime = DesktopFeeds(scope, prefs, server.repo, store, directory, MutableStateFlow(null),
                { true }, { it == a }, {}, files)
            val release = CountDownLatch(1)
            try {
                runBlocking {
                    withContext(Dispatchers.Swing) { runtime.permissions(mapOf(a to FeedAccess(project.name, true, true))) }
                    withTimeout(15_000) { runtime.state.first { it.workspaces[a]?.entries?.isNotEmpty() == true } }
                }
                account.value = runtime
                open(1)
                val button = "feed-download-lecture-42"
                fun checkResult(label: String) {
                    waitEnabled(button)
                    val attachments = runtime.state.value.workspaces.getValue(a).entries.single().attachments
                    assertNull(attachments.last().download)
                    assertEquals(label, attachments.first().download?.label)
                    compose.onNodeWithText(label).assertIsDisplayed()
                    for (bad in listOf("PRIVATE", "verifier", "PAT=", "https://", directory.path, "Exception"))
                        compose.onNodeWithText(bad, substring = true).assertDoesNotExist()
                }
                server.download = { check(release.await(30, TimeUnit.SECONDS)); binary(3) }
                tap(button)
                waitText("下载中…")
                screenshot("ux-progress")
                release.countDown()
                checkResult("已保存 · 课程笔记.pdf")
                screenshot("ux-saved")
                assertEquals(3, local.length())
                tap(button)
                checkResult("同名文件已存在，请换一个文件名。")
                assertTrue(local.delete())
                for ((status, code, label) in listOf(
                    Triple(503, "SOURCE_AUTH_FAILED", "Canvas 授权已失效，请前往来源管理更新令牌。"),
                    Triple(404, "NOT_FOUND", "文件不存在或已无权访问，请刷新来源。"),
                    Triple(413, "SOURCE_LIMIT_EXCEEDED", "文件超过 20 MiB 下载上限。"),
                    Triple(429, "RATE_LIMITED", "下载请求过于频繁，请稍后重试。"),
                    Triple(503, "PRIVATE", "下载失败，请检查网络、来源授权和保存位置后重试。"),
                )) {
                    server.download = { json("""{"code":"$code","detail":"https://example.invalid/?verifier=PRIVATE"}""", status) }
                    tap(button)
                    checkResult(label)
                    if (code == "SOURCE_AUTH_FAILED") screenshot("ux-auth")
                    assertFalse(local.exists())
                }
                val requests = server.calls.count { it == server.filePath }
                pick = { error("PAT=PRIVATE ${directory.path}") }
                tap(button)
                checkResult("无法打开保存窗口，请重试。")
                pick = { null }
                tap(button)
                waitEnabled(button)
                val filesAfterCancel = runtime.state.value.workspaces.getValue(a).entries.single().attachments
                assertTrue(filesAfterCancel.all { it.download == null })
                assertEquals(requests, server.calls.count { it == server.filePath })
                assertFalse("课程笔记.pdf" in store.read(rule).toString())
            } finally {
                release.countDown()
                compose.runOnUiThread { runtime.close(); scope.cancel() }
            }
        }
    }

    @Test fun normalBindingShowsLatestStoredNamesAndKeepsRefreshedNamesAcrossOfflineReopen() {
        val id = UUID.randomUUID().toString()
        val ownerId = UUID.randomUUID().toString()
        val file = directory.resolve("courses.dat")
        val source = buildJsonObject {
            put("id", id)
            put("sourceType", "CANVAS")
            put("displayName", "教学平台")
            put("externalAccountId", "school")
            put("status", "ERROR")
            put("lastErrorCode", "SOURCE_AUTH_FAILED")
            put("hasCredential", true)
            putJsonObject("scope") { putJsonArray("courseIds") { add("7"); add("8"); add("9") } }
        }
        fun root(key: String, name: String, day: Int, sourceId: String = id, account: String = "school") =
            buildJsonObject {
                put("candidateId", UUID.nameUUIDFromBytes(name.toByteArray()).toString())
                put("sourceId", sourceId)
                put("externalAccountId", account)
                put("sourceType", "CANVAS")
                put("sourceRecordId", key)
                put("title", name)
                put("receivedAt", "2031-01-0${day}T00:00:00Z")
            }
        val pages = listOf(
            listOf(root("course:7", "旧课程名称", 1), root("course:8", "图形学", 2)),
            listOf(root("course:8", "旧图形学", 1), root("course:7", "交互设计", 3),
                root("course:7:assignment:3", "错误作业", 4), root("course:2", "错误范围", 4),
                root("course:7", "错误来源", 4, UUID.randomUUID().toString()),
                root("course:7", "错误账号", 4, account = "another"),
                JsonObject(root("course:7", "错误测试来源", 5) + ("isTest" to JsonPrimitive(true)))),
        )
        var failed = true
        var calls = 0
        fun repository(owner: String, offline: Boolean) = SourceRepository(false, { true }, true,
            courseCache = CanvasCourseCache(owner, file)) { path, _, method ->
            check(method == "GET")
            if (offline) throw java.io.IOException()
            when (path) {
                "/sources?limit=20" -> buildJsonObject { put("items", JsonArray(listOf(source))) }
                "/candidates?sourceId=$id&limit=100" -> buildJsonObject {
                    put("items", JsonArray(pages.first()))
                    put("hasMore", true)
                    put("nextCursor", "next")
                }
                "/candidates?sourceId=$id&limit=100&cursor=next" ->
                    buildJsonObject { put("items", JsonArray(pages.last())) }
                "/sources/$id/courses" -> {
                    calls++
                    if (failed) throw SyncProblem(503, "SOURCE_AUTH_FAILED")
                    Json.parseToJsonElement("""{"items":[{"id":"7","name":"交互设计进阶"},{"id":"2","name":"错误课程"}]}""").jsonObject
                }
                else -> error(path)
            }
        }
        val mountedRepo = mutableStateOf(repository(ownerId, false))
        engine.replace(a) { WorkspaceFeed() }
        compose.setContent {
            if (mounted.value) KaiXuTheme {
                val state by engine.state.collectAsState()
                WorkspaceFeedScreen(project, engine, state, state.workspaces.getValue(a),
                    mountedRepo.value, null, null, null) {}
            }
        }
        tap("feed-bindings")
        tap("feed-add")
        waitFor("feed-source-$id")
        tap("feed-source-$id")
        waitEnabled("feed-course-names")
        assertEquals(0, calls)
        compose.onNodeWithText("交互设计").assertExists()
        compose.onNodeWithText("图形学").assertExists()
        compose.onNodeWithText("课程 9").assertExists()
        compose.onNodeWithText("错误", substring = true).assertDoesNotExist()
        tag("feed-course-2").assertDoesNotExist()
        screenshot("ux-courses")
        tap("feed-course-names")
        waitText("暂时无法刷新")
        compose.onNodeWithText("交互设计").assertExists()
        failed = false
        tap("feed-course-names")
        waitText("交互设计进阶")
        compose.onNodeWithText("图形学").assertExists()
        tag("feed-course-2").assertDoesNotExist()
        failed = true
        tap("feed-course-names")
        waitText("暂时无法刷新")
        compose.onNodeWithText("交互设计进阶").assertExists()
        assertEquals(3, calls)
        tap("feed-bindings-back")
        compose.runOnIdle { mountedRepo.value = repository(ownerId, true) }
        tap("feed-add")
        waitFor("feed-source-$id")
        tap("feed-source-$id")
        waitText("交互设计进阶")
        tap("feed-course-7")
        tag("chat-bind").assertIsNotEnabled()
        screenshot("ux-offline")
        tap("feed-bindings-back")
        compose.runOnIdle { mountedRepo.value = repository("another", true) }
        tap("feed-add")
        waitText("无法读取来源")
        tag("feed-source-$id").assertDoesNotExist()
        compose.onNodeWithText("交互设计进阶").assertDoesNotExist()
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
                waitEnabled("feed-course-names")
                tap("feed-course-names")
                waitEnabled("feed-course-names")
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

    @Test fun wechatAttachmentShowsReceivedLabelNeutralRepeatHintAndClearUploadErrors() {
        val sourceId = UUID.randomUUID().toString()
        val binding = group.copy(sourceId = sourceId, bindingId = UUID.randomUUID().toString())
        val rule = FeedRule(a, "demo", binding, OffsetDateTime.parse("2031-05-07T10:00:00+08:00"))
        val prefs = ChatPreferences(directory, "wechat-ux")
        runBlocking { prefs.edit({ true }) { it.copy(rules = listOf(rule)) } }
        val store = FeedStore(directory.resolve("feeds"), "wechat-ux")
        val row = LocalMessage(
            "m-1", "demo", "group", "one", "课程助教",
            OffsetDateTime.parse("2031-05-07T10:15:00+08:00"), "讨论材料见附件",
            listOf(LocalFile("doc", "讨论提纲.pdf", 4, FileState.AVAILABLE)),
        )
        val record = rule.messageRecord(row)
        val entryId = record.entry.id
        store.write(rule, FeedJournal().merge(listOf(record), time, false)) { true }

        val validHash = com.kaixu.desktop.app.WorkspaceFiles.digest("test".toByteArray())
        var receiptState = FileState.EXISTS
        var receiptCalls = 0
        val bridge = object : LocalBridge {
            override suspend fun status() = "demo"
            override suspend fun snapshot() = BridgeSnapshot("demo", "v1")
            override suspend fun groups(account: String, cursor: String?, query: String) = error("unexpected")
            override suspend fun members(account: String, groupId: String, query: String, cursor: String?) = error("unexpected")
            override suspend fun messages(filter: MessageFilter, cursor: String?) = Page(listOf(row))
            override suspend fun receive(filter: MessageFilter, row: LocalMessage, file: LocalFile, auto: Boolean) = error("unexpected")
            override suspend fun receipt(filter: MessageFilter, row: LocalMessage, file: LocalFile): ReceivedFile {
                receiptCalls++
                return ReceivedFile(receiptState, if (receiptState == FileState.VERIFIED) validHash else null)
            }
        }
        val repo = SourceRepository(false, { true }, true, bridge) { path, _, _ ->
            check(path.endsWith("/status"))
            buildJsonObject {
                put("sourceId", sourceId)
                put("sourceType", "WECHAT")
                put("externalAccountId", "demo")
                put("displayName", "实验答疑群")
                put("status", "CONNECTED")
                put("jobStatus", "IDLE")
                putJsonObject("scope") {
                    putJsonArray("groupIds") { add("group") }
                    putJsonArray("memberIds") { add("one") }
                }
            }
        }

        val receiveDir = directory.resolve("receive-dir").apply { mkdirs() }
        val wrongName = receiveDir.resolve("隐私草稿.pdf").apply { writeText("test") }
        val goodFile = receiveDir.resolve("讨论提纲.pdf").apply { writeText("test") }
        var picked: File? = wrongName
        var observedInitialDir: File? = null
        val uploaded = mutableListOf<String>()
        val scope = CoroutineScope(Dispatchers.Swing + SupervisorJob())
        val files = FeedFiles(
            repo,
            { _, attempt, _ -> uploaded += attempt.file.readText() },
            { _, _, _, initialDir ->
                observedInitialDir = initialDir
                picked
            },
            { receiveDir.absolutePath },
        )
        val runtime = DesktopFeeds(
            scope, prefs, repo, store, directory.resolve("inbox"), MutableStateFlow(null),
            { true }, { it == a }, {}, files,
            now = { OffsetDateTime.parse("2031-05-07T10:20:00+08:00") },
        )
        try {
            runBlocking {
                withContext(Dispatchers.Swing) { runtime.permissions(mapOf(a to FeedAccess(project.name, true, true))) }
                withTimeout(15_000) { runtime.state.first { it.workspaces[a]?.entries?.isNotEmpty() == true } }
            }
            account.value = runtime
            open(1)
            val downloadBtn = "feed-download-$entryId-doc"
            val uploadBtn = "feed-upload-$entryId-doc"
            waitEnabled(downloadBtn)
            tag(downloadBtn).assertTextEquals("下载到本机")

            tap(downloadBtn)
            waitText("接收目录内已有同名文件，未覆盖。")
            assertEquals(1, receiptCalls)
            compose.onNodeWithText("下载失败，请检查网络", substring = true).assertDoesNotExist()
            compose.onNodeWithText(receiveDir.absolutePath, substring = true).assertDoesNotExist()

            receiptState = FileState.VERIFIED
            tap(downloadBtn)
            waitText("已接收 · 校验通过")
            assertEquals(2, receiptCalls)
            tag(downloadBtn).assertTextEquals("已接收")

            receiptState = FileState.EXISTS
            tap(downloadBtn)
            waitText("已接收到本机接收目录，无需重复下载。")
            assertEquals(2, receiptCalls)
            val repeated = runtime.state.value.workspaces.getValue(a).entries.single().attachments.single().download
            assertEquals(DownloadFeedback("已接收到本机接收目录，无需重复下载。", false), repeated)
            assertFalse("无需重复下载" in store.read(rule).toString())

            tap(uploadBtn)
            waitFor("feed-upload-confirm")
            tap("feed-upload-confirm")
            waitText("所选文件名与附件「讨论提纲.pdf」不一致")
            assertEquals(receiveDir.toPath().normalize().toFile(), observedInitialDir)
            compose.onNodeWithText("隐私草稿.pdf", substring = true).assertDoesNotExist()
            compose.onNodeWithText(receiveDir.absolutePath, substring = true).assertDoesNotExist()
            compose.onNodeWithText("操作未完成", substring = true).assertDoesNotExist()

            picked = directory.resolve("same-name-dir").apply { mkdirs() }.resolve("讨论提纲.pdf").apply { mkdirs() }
            tap("feed-upload-confirm")
            waitText("请选择普通文件。")

            picked = goodFile
            tap("feed-upload-confirm")
            waitFor("feed-list")
            assertEquals(listOf("test"), uploaded)
        } finally {
            compose.runOnUiThread { runtime.close(); scope.cancel() }
        }
    }
}
