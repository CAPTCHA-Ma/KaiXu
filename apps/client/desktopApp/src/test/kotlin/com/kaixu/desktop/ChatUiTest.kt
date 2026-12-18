package com.kaixu.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.ui.home.*
import com.kaixu.desktop.presentation.ui.settings.AiSettings
import com.kaixu.desktop.presentation.ui.workspaces.*
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.desktop.sync.*
import java.io.File
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatUiTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temp = TemporaryFolder()
    private val workspace = UUID.randomUUID().toString()
    private val watch = ChatWatch(workspace, UUID.randomUUID().toString(), SourceType.WECHAT, "demo", "g1", setOf("u1"))
    private val space = Workspace(workspace, "demo", WorkspaceKind.COURSE, "操作系统", null, null,
        WorkspaceStatus.ACTIVE, 0, 0, null)

    /** Retain the legacy storage round trip while exercising the new binding controls. */
    @Composable
    private fun LegacyBindings(prefs: ChatPreferences, repo: SourceRepository) {
        val profile by prefs.profile.collectAsState()
        val saved = profile.bindings[workspace]
        val row = saved?.let {
            FeedBinding(it.sourceId, it.type, it.groupId, profile.names.getValue(workspace), "legacy", members = it.senders)
        }
        val engine = remember(prefs) {
            object : FeedTestEngine(emptyMap()) {
                override suspend fun save(workspaceId: String, binding: FeedBinding) {
                    prefs.bind(workspaceId, watch.copy(sourceId = binding.sourceId, groupId = binding.targetId,
                        senders = binding.members), binding.name)
                }
                override suspend fun remove(workspaceId: String, bindingId: String) = prefs.bind(workspaceId, null)
            }
        }
        val scope = rememberCoroutineScope()
        FeedBindings(space, WorkspaceFeedState(), WorkspaceFeed(bindings = listOfNotNull(row)), engine,
            repo, remember(scope) { FeedActions(scope) }, null) {}
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }

    private fun shot(name: String, dialog: Boolean = false) {
        val dir = System.getenv("KAIXU_SCREENSHOT_DIR")?.let(::File) ?: return
        dir.mkdirs()
        compose.waitForIdle()
        val root = if (dialog) compose.onNode(isDialog()) else compose.onRoot()
        Image.makeFromBitmap(root.captureToImage().asSkiaBitmap()).use {
            dir.resolve("inbox-$name.png").writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
    }

    @Test fun cardUsesUpperHalfAndOpensEditableRecord() {
        val now = OffsetDateTime.parse("2026-12-17T15:00:00+08:00")
        val message = LocalMessage("m", "demo", "g1", "u1", "陈老师", now, "明天下午三点在实验室讨论，请提前阅读附件。",
            listOf(LocalFile("f", "实验安排.pdf", 234, FileState.AVAILABLE)))
        val item = HomeSuggestion("first", watch, message, AgendaDraft(AgendaKind.EVENT, "实验室小组讨论",
            "提前阅读实验安排，在实验室集合。", startsAt = now.plusDays(1), endsAt = now.plusDays(1).plusHours(1),
            needsDateReview = true))
        val task = item.copy(id = "next", draft = AgendaDraft(AgendaKind.TASK, "提交实验报告", "附实验结果"))
        var submitted: AgendaDraft? = null
        compose.setContent {
            var selected by remember { mutableStateOf<HomeSuggestion?>(null) }
            Box(Modifier.width(1000.dp).height(720.dp)) {
                if (selected == null) HomeScreen(candidates = {
                    CandidatePanel(listOf(item, task), mapOf(workspace to "操作系统"), "") { selected = it }
                })
                else CandidateDetail(requireNotNull(selected), "操作系统", { selected = null }, { submitted = it }, {})
            }
        }
        val right = compose.onNodeWithTag("home-secondary-pane").fetchSemanticsNode().boundsInRoot
        val home = compose.onNodeWithTag("home-screen").fetchSemanticsNode().boundsInRoot
        assertEquals(home.height / 2, right.height, 1f)
        assertEquals(home.top, right.top, 1f)
        shot("home")
        tap("suggestion-first")
        compose.onNodeWithTag("suggestion-confirm").assertIsNotEnabled()
        compose.onNodeWithText("实验安排.pdf").assertExists()
        shot("detail")
        compose.onNodeWithTag("record-edit-title").performTextReplacement("小组讨论")
        tap("suggestion-verified")
        tap("suggestion-confirm")
        assertEquals("小组讨论", submitted?.title)
        assertEquals(now.plusDays(1), submitted?.startsAt)
        tap("suggestion-next")
        compose.onNodeWithTag("suggestion-date").performTextReplacement("2026-12-19")
        tap("suggestion-confirm")
        assertEquals("2026-12-19", submitted?.deadlineDate?.toString())
    }

    @Test fun retiredHomeDetailShowsOriginalAndFileMetadataWithoutActions() {
        val row = LocalMessage("m", "demo", "g1", "u1", "示例甲", OffsetDateTime.now(), "历史消息正文",
            listOf(LocalFile("f", "实验.pdf", 123, FileState.AVAILABLE, "application/pdf")))
        val old = HomeSuggestion("old", watch.copy(type = SourceType.QQ), row, AgendaDraft(AgendaKind.TASK, "历史任务", "描述"))
        compose.setContent {
            CandidateDetail(old, "示例工作区", {}, { error("Unexpected confirmation") }, { error("Unexpected dismissal") })
        }
        compose.onNodeWithText("QQ 来源已下线，历史候选仅供查看。").assertExists()
        compose.onNodeWithText("历史消息正文").assertExists()
        compose.onNodeWithText("实验.pdf · application/pdf · 123 字节").assertExists()
        for (tag in listOf("record-edit-title", "suggestion-confirm", "suggestion-ignore"))
            compose.onNodeWithTag(tag).assertDoesNotExist()
    }

    @Test fun configIsProtectedAndEndpointChangeCannotReuseKey() {
        val prefs = ChatPreferences(temp.root, workspace)
        val key = "synthetic-test-value"
        compose.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { AiSettings(prefs) } }
        tap("ai-enabled")
        compose.onNodeWithTag("ai-endpoint").performTextReplacement("https://example.invalid/v1/chat/completions")
        compose.onNodeWithTag("ai-model").performTextReplacement("demo")
        compose.onNodeWithTag("ai-key").performTextReplacement(key)
        shot("settings")
        tap("ai-save")
        compose.waitUntil(8_000) { prefs.profile.value.enabled }
        assertFalse(temp.root.resolve("ai-settings.dat").readBytes().decodeToString().contains(key))
        val restored = ChatPreferences(temp.root, workspace)
        runBlocking { restored.load() }
        if (System.getProperty("os.name").startsWith("Windows")) assertEquals(prefs.profile.value, restored.profile.value)
        compose.onNodeWithTag("ai-endpoint").performTextReplacement("https://another.invalid/v1/chat/completions")
        compose.onNodeWithTag("ai-save").assertIsNotEnabled()
        tap("ai-enabled")
        compose.waitUntil(8_000) { !prefs.profile.value.enabled }
        assertEquals("https://example.invalid/v1/chat/completions", prefs.profile.value.endpoint)
        assertTrue(prefs.profile.value.hasKey)
    }

    @Test fun persistedRetiredBindingOpensWithoutStartingDiscovery() {
        val bytes = """{"account":"$workspace","enabled":false,"names":{"$workspace":"历史课程群"},
            "watches":[{"workspaceId":"$workspace","sourceId":"${watch.sourceId}","sourceType":"QQ",
            "externalAccountId":"demo","groupId":"g1","memberIds":["u1"]}]}""".encodeToByteArray()
        val file = temp.root.resolve("ai-settings.dat")
        file.writeBytes(if (System.getProperty("os.name").startsWith("Windows"))
            com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(bytes) else bytes)
        val saved = file.readBytes()
        val prefs = ChatPreferences(temp.root, workspace)
        runBlocking { prefs.load() }
        assertEquals(SourceType.QQ, prefs.profile.value.bindings.getValue(workspace).type)
        SourceFixture().use { fixture ->
            val calls = mutableListOf<String>()
            val repo = SourceRepository(false, { true }, true, fixture.bridge) { path, _, _ ->
                calls += path
                error("Unexpected request")
            }
            val owner = TestHostOwner()
            compose.setContent {
                CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner) {
                    LegacyBindings(prefs, repo)
                }
            }
            compose.onNodeWithText("QQ 来源已下线", substring = true).assertExists()
            compose.onNodeWithText("解除绑定").assertDoesNotExist()
            compose.onNodeWithText("刷新本机状态").assertDoesNotExist()
            compose.onNodeWithTag("chat-bind").assertDoesNotExist()
            assertTrue(calls.isEmpty() && fixture.bridgeRequests.isEmpty())
            assertArrayEquals(saved, file.readBytes())
        }
    }

    @Test fun bindOneGroupSelectMemberAndRemoveAfterReload() {
        val prefs = ChatPreferences(temp.root, workspace)
        SourceFixture().use { fixture ->
            val repo = runBlocking { fixture.api.login("example@example.com", "synthetic").sourceRepository { true } }
            fixture.userReady = true
            val source = runBlocking {
                repo.save(SourceConfig(SourceType.WECHAT, "demo", "授权微信", listOf("g2"), listOf("u2")), null)
            }
            val owner = TestHostOwner()
            compose.setContent {
                CompositionLocalProvider(
                    androidx.lifecycle.compose.LocalLifecycleOwner provides owner,
                ) {
                    LegacyBindings(prefs, repo)
                }
            }
            compose.onNodeWithText("QQ").assertDoesNotExist()
            tap("feed-add")
            compose.waitUntil(8_000) { compose.onAllNodesWithTag("feed-source-${source.id}").fetchSemanticsNodes().isNotEmpty() }
            tap("feed-source-${source.id}")
            val group = hasText("课程讨论", substring = true)
            compose.waitUntil(8_000) { compose.onAllNodes(group).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(group).performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.waitUntil(8_000) { compose.onAllNodesWithTag("member-u1").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("chat-bind").assertIsNotEnabled()
            tap("member-u1")
            shot("group")
            compose.onNodeWithTag("chat-bind").assertIsEnabled()
            tap("chat-bind")
            // Wait for both the protected file write and the editor's return to the list.
            compose.waitUntil(20_000) {
                prefs.profile.value.bindings.isNotEmpty() &&
                    compose.onAllNodesWithTag("feed-edit-legacy").fetchSemanticsNodes().isNotEmpty()
            }
            val restored = ChatPreferences(temp.root, workspace)
            runBlocking { restored.load() }
            val bound = requireNotNull(restored.profile.value.bindings[workspace])
            assertEquals(SourceType.WECHAT, bound.type)
            assertEquals("g1", bound.groupId)
            assertEquals(setOf("u1"), bound.senders)
            assertEquals(listOf("g2"), runBlocking { repo.status(source.id).config.range })
            tap("feed-edit-legacy")
            compose.waitUntil(8_000) { compose.onAllNodesWithTag("member-u1").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("member-u1").assertIsOn()
            tap("feed-bindings-back")
            tap("feed-remove-legacy")
            tap("feed-remove-confirm")
            compose.waitUntil(20_000) { prefs.profile.value.bindings.isEmpty() }
            assertTrue(prefs.profile.value.bindings.isEmpty())
            assertFalse(fixture.failure)
        }
    }
}
