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
import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.desktop.presentation.ui.sources.LocalCandidateSaveAs
import com.kaixu.desktop.sync.*
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.*
import org.jetbrains.skia.Image
import org.junit.Rule
import org.junit.Test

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

    private fun click(text: String) = tap(hasText(text))

    private fun openCandidateOriginal() {
        // 获取结束先发布状态，再异步刷新候选。旧行仍可见，加载提示消失时会改变按钮位置。
        waitFor(hasText("刷新候选") and isEnabled())
        compose.onNodeWithText("查看原文").performScrollTo()
        compose.waitForIdle()
        click("查看原文")
    }

    private fun tag(name: String) = compose.onNodeWithTag(name)
    private fun input(name: String, value: String) {
        waitFor(hasTestTag(name))
        tag(name).performTextReplacement(value)
        compose.waitForIdle()
    }

    private fun capture(name: String, anchor: SemanticsMatcher, dialog: Boolean = false) {
        val dir = System.getenv("KAIXU_DISCOVERY_EVIDENCE")?.let { File(it) } ?: return
        dir.mkdirs()
        if (!dialog) compose.onAllNodes(anchor).onFirst().performScrollTo()
        compose.waitForIdle()
        val root = if (dialog) compose.onNode(isDialog()) else compose.onRoot()
        Image.makeFromBitmap(root.captureToImage().asSkiaBitmap()).use { image ->
            dir.resolve("$name.png").writeBytes(requireNotNull(image.encodeToData()).bytes)
        }
    }

    private var canvasTarget: File? = null

    private fun withHost(
        api: DesktopApi, email: String, password: String,
        actions: (DesktopAppContainer) -> Unit,
    ) {
        val root = Files.createTempDirectory("source-ui").toFile()
        val host = DesktopAppContainer(root, api)
        val owner = TestHostOwner()
        val mounted = mutableStateOf(true)
        try {
            compose.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides owner,
                    LocalCandidateSaveAs provides { name ->
                        check(name == "练习.txt")
                        root.resolve("canvas.txt").also { canvasTarget = it }
                    }) {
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
    fun connectOffersOnlyCanvasAndWeChat() {
        SourceFixture().use { stub ->
            withHost(stub.api, "example@example.test", UUID.randomUUID().toString()) {
                click("＋  连接来源")
                shown("连接来源")
                compose.onAllNodes(hasAnyAncestor(hasTestTag("source-types")) and hasClickAction()).assertCountEquals(2)
                compose.onNodeWithText("Canvas").assertIsEnabled()
                compose.onNodeWithText("微信").assertIsEnabled()
                compose.onNodeWithText("QQ").assertDoesNotExist()
                compose.onNodeWithText("课表").assertDoesNotExist()
                capture("connect", hasText("Canvas"))
                click("微信")
                shown("请在本机桥接配置已授权的微信导出")
                click("Canvas")
                waitFor(hasTestTag("canvas-pat"))
            }
            check(stub.bridgeRequests.isEmpty())
        }
    }

    private fun verifyRetiredHistory(prefix: String = "", afterCancel: () -> Unit = {}) {
        shown("QQ  ·  已下线")
        shown("QQ   /   已下线")
        shown("往期实验安排")
        capture(prefix + "source", hasText("删除来源"))
        for (label in listOf("修改配置", "群成员与文件", "暂停", "恢复", "刷新状态", "获取", "预览消息与文件"))
            compose.onNodeWithText(label).assertDoesNotExist()
        fun verifyHistory() {
            shown("QQ 来源已下线，历史候选仅供查看。")
            click("查看详情")
            waitFor(hasTestTag("candidate-original"))
            tag("candidate-original").assertTextEquals("周五提交报告。请查阅附件。")
            shown("往期练习.pdf  ·  application/pdf  ·  123 字节")
            shown(FileRestriction.RETIRED.label)
            compose.onNodeWithText("接收文件").assertDoesNotExist()
            compose.onNodeWithText("下载附件").assertDoesNotExist()
            check(canvasTarget == null)
        }
        verifyHistory()
        capture(prefix + "detail", hasText(FileRestriction.RETIRED.label))
        click("删除来源")
        shown("确认删除来源？")
        click("取消")
        afterCancel()
        click("删除来源")
        shown("确认删除来源？")
        capture(prefix + "delete", hasText("确认删除"), dialog = true)
        click("确认删除")
        shown("来源已删除。已导入的候选和已有任务均保留。")
        compose.onNodeWithText("往期课程群").assertDoesNotExist()
        compose.onNodeWithText("全部候选").assertDoesNotExist()
    }

    @Test
    fun retiredHistoryIsReadOnlyUntilConfirmedDelete() {
        SourceFixture().use { stub ->
            stub.savedHistory()
            withHost(stub.api, "example@example.test", UUID.randomUUID().toString()) {
                verifyRetiredHistory { check(stub.deletes == 0) }
            }
            check(stub.detailRequests == 1 && stub.deleted && stub.historyRequests == listOf("DELETE"))
            check(stub.bridgeRequests.isEmpty() && stub.ingestAttempts == 0)
        }
    }

    @Test
    fun cancelDenyThenDeleteFromEditor() {
        SourceFixture().use { stub ->
            stub.savedCourses()
            stub.canvasRequests = 1
            withHost(stub.api, "example@example.test", UUID.randomUUID().toString()) {
                shown("第八周实验安排")
                click("删除来源")
                shown("确认删除来源？")
                capture("confirm-delete", hasText("确认删除"), dialog = true)
                click("取消")
                check(stub.deletes == 0)
                stub.denyDelete = true
                click("删除来源")
                click("确认删除")
                shown("当前账号没有操作权限")
                shown("第八周实验安排")
                check(stub.deletes == 1 && !stub.deleted)
                stub.denyDelete = false
                click("修改配置")
                click("删除来源")
                click("确认删除")
                shown("来源已删除。已导入的候选和已有任务均保留。")
                check(stub.deletes == 2 && stub.deleted)
                compose.onNodeWithText("课程公告").assertDoesNotExist()
                compose.onNodeWithText("全部候选").assertDoesNotExist()
            }
        }
    }

    @Test
    fun savedCanvasRetrievalAndNativeCandidatePreview() {
        SourceFixture().use { stub ->
            stub.savedCourses()
            withHost(stub.api, "example@example.test", UUID.randomUUID().toString()) {
                shown("课程  1、8")
                click("获取")
                shown("等待服务器接受")
                compose.onNodeWithText("等待接受…").assertIsNotEnabled()
                stub.accept.countDown()
                shown("获取中…")
                compose.onNodeWithText("获取中…").assertIsNotEnabled()
                waitFor(hasText("获取中  ·  已用时", substring = true) and !hasText("不足", substring = true))
                capture("retrieving", hasText("取消获取"))
                stub.finish.countDown()
                shown("获取已结束  ·  已用时")
                click("获取")
                shown("获取已结束  ·  已用时")
                shown("08:30:02")
                check(stub.canvasRequests == 2)
                shown("第八周实验安排")
                openCandidateOriginal()
                waitFor(hasTestTag("candidate-original"))
                check(stub.detailRequests == 1)
                val body = tag("candidate-original").fetchSemanticsNode().config[SemanticsProperties.Text].single()
                check("实验课 & 答疑" in body.text && "阅读说明文档" in body.text && "school.invalid" in body.text)
                check("PRIVATE" !in body.text && "<" !in body.text && "verifier" !in body.text)
                check(body.spanStyles.isNotEmpty())
                capture("original", hasTestTag("candidate-original"))
            }
        }
    }

    @Test
    fun gatewayTimeoutAndWrappedOriginalsFromSavedSource() {
        SourceFixture().use { stub ->
            stub.savedCourses()
            stub.accept.countDown()
            stub.finish.countDown()
            stub.gatewayTimeout = true
            withHost(stub.api, "example@example.test", UUID.randomUUID().toString()) {
                shown("课程  1、8")
                click("获取")
                shown("获取结果待确认")
                shown("未自动重发")
                shown("第八周实验安排")
                check(stub.detailRequests == 0)

                fun openOriginal(input: String, visible: String): String {
                    stub.original = input
                    openCandidateOriginal()
                    waitFor(hasTestTag("candidate-original") and hasText(visible, substring = true))
                    val config = tag("candidate-original").fetchSemanticsNode().config
                    check(SemanticsActions.OnClick !in config)
                    return config[SemanticsProperties.Text].single().text
                }
                val links = openOriginal(foldedNotice, "手动换行")
                check("第 #7 讲 · 如何提交?" in links && links.split("school.invalid").size == 5)
                check(listOf("SYNTHETIC", "PRIVATE", "PART", "fragment", "pass", "verifier", "token").none { it in links })
                capture("wrapped", hasTestTag("candidate-original"))
                check(openOriginal(codeNotice, "代码示例") == codeNotice)
                capture("literal", hasTestTag("candidate-original"))
                val captions = openOriginal(prefixedNotice, "附件下载")
                check(captions == "附件下载\n\n英文说明　链接\n样式分段　链接\n相对地址　链接\n普通标题　第 #12 讲 · 要点 & 复习?")
                capture("prefixed", hasTestTag("candidate-original"))
                check(stub.canvasRequests == 1 && stub.detailRequests == 3)
            }
        }
    }

    @Test
    fun fixedBackendAndBridge() {
        assumeTrue(System.getenv("KAIXU_DISCOVERY_LIVE") == "true")
        val port = checkNotNull(System.getenv("KAIXU_ISOLATED_API_PORT")).toInt()
        val local = checkNotNull(System.getenv("KAIXU_ISOLATED_BRIDGE_PORT")).toInt()
        check(port in 1024..65535 && local in 1024..65535 && local != 17881)
        val base = "http://127.0.0.1:$port/api/v1"
        check(System.getenv("KAIXU_API_URL") == base)
        val bridge = LoopbackBridge(checkNotNull(System.getenv("KAIXU_BRIDGE_TOKEN")), local)
        val api = DesktopApi(base, bridge, syntheticSources = true) { UUID.randomUUID().toString() }
        val email = "test-${UUID.randomUUID()}@example.test"
        val password = UUID.randomUUID().toString()
        runBlocking {
            DesktopSession(api, api.send("/auth/register", buildJsonObject {
                put("email", email)
                put("password", password)
                put("deviceId", UUID.randomUUID().toString())
                put("displayName", "联调用户")
            })).logout()
        }
        withHost(api, email, password) { host ->
            val repo = compose.runOnIdle {
                checkNotNull(host.sourceRepository((host.state.value as DesktopSpace).sources))
            }
            shown("往期课程群")
            val before = runBlocking(Dispatchers.Main) {
                val source = repo.sources(null).items.single()
                check(source.config.type.retired && source.status == "CONNECTED" && source.hasCredential == true)
                check(!repo.enabled(source) && !repo.canStart(source))
                repo.detail(repo.candidates(source.id, null).items.single())
            }
            check(before.retired && before.sourceMessageId == "m1" && before.attachments.single().bytes == 123L)
            verifyRetiredHistory("fixed-")
            runBlocking(Dispatchers.Main) {
                val id = requireNotNull(before.sourceId)
                val error = runCatching { repo.status(id) }.exceptionOrNull() as SyncProblem
                check(error.status == 404)
                check(repo.candidates(id, null).items.isEmpty())
                val after = repo.detail(repo.candidates(null, null).items.single())
                check(after.id == before.id && after.sourceId == null && after.retired)
                check(after.text == before.text && after.attachments == before.attachments)
            }
            click("＋  连接来源")
            input("source-name", "课程发现")
            input("source-url", "https://canvas.example/")
            input("canvas-pat", UUID.randomUUID().toString())
            click("保存令牌")
            shown("令牌已保存")
            input("canvas-pat", UUID.randomUUID().toString())
            click("更新令牌")
            click("获取课程列表")
            click("选择课程")
            tap(hasTestTag("course-101"))
            click("保存配置")
            shown("课程  101")
            click("获取")
            shown("已跳过测验")
            shown("已跳过公告")
            shown("示例课程")
            shown("附件作业")
            tap(hasText("查看原文") and hasAnySibling(hasText("附件作业")))
            waitFor(hasTestTag("candidate-original"))
            check("verifier" !in tag("candidate-original").fetchSemanticsNode().config[SemanticsProperties.Text].single().text)
            click("下载附件")
            shown("附件已保存。")
            check(canvasTarget?.readText() == "synthetic")
            capture("fixed-canvas", hasText("附件已保存。"))
            click("下载附件")
            shown("目标已有同名文件")
            click("＋  连接来源")
            click("微信")
            input("source-name", "联调 微信")
            click("刷新本机状态")
            click("课程讨论  ·  g1")
            tap(hasTestTag("member-u1"))
            click("保存群与成员范围")
            shown("范围已保存")
            click("预览消息与文件")
            val body = "微信 提交说明\n请查阅练习。"
            shown("微信 提交说明")
            repeat(2) { attempt ->
                tap(hasTestTag("message-m1"))
                click("导入所选到候选箱（1）")
                waitFor(hasTestTag("confirm-body-m1"))
                tag("confirm-body-m1").assertTextEquals(body)
                click("确认导入")
                shown("已知重复 $attempt 条")
            }
            click("返回候选")
            shown("发送者  示例甲")
            click("查看详情")
            waitFor(hasTestTag("candidate-original"))
            tag("candidate-original").assertTextEquals(body)
            click("接收文件")
            shown("目标磁盘需可写且支持硬链接")
            click("接收文件")
            shown("已接收，大小和摘要校验通过。")
            capture("fixed-wechat", hasText("已接收，大小和摘要校验通过。"))
            click("接收文件")
            shown("目录已有同名文件，内容未核验")
            runBlocking(Dispatchers.Main) {
                val source = repo.sources(null).items.single { it.config.name == "联调 微信" }
                check(!source.hasOtherScope && source.lastSuccessAt != null && source.hasCredential == false)
                val item = repo.detail(repo.candidates(source.id, null).items.single())
                check(item.text == body.replace('\n', '\u2028') && item.senderId == "u1" && item.groupId == "g1")
                check(item.sourceMessageId == "m1")
                check(item.attachments.single().bytes == 9L)
            }
            compose.runOnIdle { host.logout() }
        }
    }

    @Test
    fun sidebarThroughDiscoveryFilesConfirmationDedupAndSignOut() {
        SourceFixture().use { stub ->
            withHost(stub.api, "example@example.test", UUID.randomUUID().toString()) { host ->
                click("＋  连接来源")
                input("source-name", "课程发现")
                input("source-url", "https://canvas.example/courses/7")
                input("canvas-pat", stub.syntheticInput())
                compose.onNodeWithText("保存令牌").assertIsNotEnabled()
                input("source-url", "https://canvas.example/")
                capture("canvas-connection", hasTestTag("canvas-pat"))
                val semantics = tag("canvas-pat").fetchSemanticsNode().config
                check(SemanticsProperties.Password in semantics)
                check(SemanticsActions.CopyText !in semantics && SemanticsActions.CutText !in semantics)
                input("canvas-pat", stub.syntheticInput())
                click("保存令牌")
                shown("令牌已保存")
                check(tag("canvas-pat").fetchSemanticsNode().config[SemanticsProperties.EditableText].isEmpty())
                check(stub.writes == 1)
                stub.courseError = true
                click("获取课程列表")
                shown("来源授权已失效")
                stub.courseError = false
                stub.empty = true
                click("获取课程列表")
                shown("共 0 门课程")
                stub.empty = false
                click("获取课程列表")
                shown("共 8 门课程")
                capture("canvas-count", hasTestTag("canvas-course-count"))
                tag("course-1").assertDoesNotExist()
                click("选择课程")
                tap(hasTestTag("course-1"))
                click("下一页")
                tap(hasTestTag("course-8"))
                shown("已选 2 / 20")
                capture("courses", hasText("保存配置"))
                click("保存配置")
                shown("课程  1、8")
                check(stub.writes == 1)
                click("＋  连接来源")
                click("微信")
                input("source-name", "班级群")
                click("刷新本机状态")
                shown("SOURCE_AUTH_FAILED")
                stub.userReady = true
                click("刷新本机状态")
                click("课程讨论  ·  g1")
                tap(hasTestTag("member-u1"))
                click("更多成员")
                tap(hasTestTag("member-u2"))
                input("member-days", "91")
                shown("请输入 1–90")
                compose.onNodeWithText("保存群与成员范围").assertIsNotEnabled()
                input("member-days", "7")
                input("member-query", "答疑")
                click("搜索")
                waitFor(hasTestTag("member-u1"))
                tag("member-u2").assertDoesNotExist()
                capture("members", hasText("保存群与成员范围"))
                click("保存群与成员范围")
                shown("范围已保存")
                stub.empty = true
                click("预览消息与文件")
                shown("此范围内暂无消息")
                stub.empty = false
                click("预览消息与文件")
                shown("提交说明")
                for (id in listOf("stray", "old", "new")) tag("message-$id").assertDoesNotExist()
                stub.fileError = "FILE_EXISTS"
                click("接收文件")
                shown("已有同名文件")
                stub.fileError = null
                click("接收文件")
                shown("校验通过")
                tap(hasTestTag("message-m1"))
                tag("message-title-m1").assertTextContains("提交说明")
                input("message-title-m1", "修改后的标题")
                input("message-body-m1", "测试正文\n第二行")
                click("导入所选到候选箱（1）")
                tag("confirm-body-m1").assertTextEquals("测试正文\n第二行")
                click("继续核对")
                tag("message-title-m1").assertTextContains("修改后的标题")
                tap(hasTestTag("message-send-m1"))
                click("导入所选到候选箱（1）")
                tag("confirm-body-m1").assertDoesNotExist()
                shown("不发送正文，候选原文将使用标题。")
                click("继续核对")
                check(stub.ingestAttempts == 0)
                tap(hasTestTag("message-send-m1"))
                input("message-title-m1", "提交说明")
                input("message-body-m1", stub.chatText)
                capture("files", hasText("导入所选到候选箱（1）"))
                click("导入所选到候选箱（1）")
                shown("确认导入以下 1 条")
                tag("confirm-body-m1").assertTextEquals(stub.chatText)
                capture("confirm-content", hasText("确认导入"), dialog = true)
                check(stub.synced == 0)
                stub.failOnce = true
                click("确认导入")
                shown("来源暂时无法连接")
                click("导入所选到候选箱（1）")
                click("确认导入")
                shown("已知重复 0 条")
                check(stub.synced == 1)
                tap(hasTestTag("message-m1"))
                click("导入所选到候选箱（1）")
                click("确认导入")
                shown("已知重复 1 条")
                check(stub.synced == 2)
                click("返回候选")
                shown("发送者  示例甲")
                click("查看详情")
                waitFor(hasTestTag("candidate-original"))
                tag("candidate-original").assertTextEquals(stub.chatText)
                val body = tag("candidate-original").fetchSemanticsNode().config
                check(SemanticsActions.OnClick !in body && body[SemanticsProperties.Text].single().spanStyles.isEmpty())
                capture("chat-detail", hasTestTag("candidate-original"))
                click("群成员与文件")
                click("刷新本机状态")
                click("课程讨论  ·  g1")
                waitFor(hasTestTag("member-u1"))
                tag("member-u1").assertIsOn()
                stub.slow = true
                click("预览消息与文件")
                compose.waitUntil(15_000) { stub.delayed.count == 0L }
                click("实验小组  ·  g2")
                compose.waitUntil(15_000) { stub.cancelled.count == 0L }
                stub.release.countDown()
                tag("message-m1").assertDoesNotExist()
                click("返回候选")
                click("＋  连接来源")
                click("微信")
                input("source-name", "作业群")
                click("刷新本机状态")
                shown("已授权的微信导出已就绪")
                input("group-query", "实验")
                click("搜索群")
                shown("实验小组  ·  g2")
                compose.onNodeWithText("课程讨论  ·  g1").assertDoesNotExist()
                click("清空")
                shown("课程讨论  ·  g1")
                input("group-query", "G1")
                click("搜索群")
                click("课程讨论  ·  g1")
                input("member-query", "助教")
                click("搜索")
                shown("示例甲  ·  助教")
                tag("member-u2").assertDoesNotExist()
                capture("group-search", hasTestTag("member-u1"))
                tap(hasTestTag("member-u1"))
                click("保存群与成员范围")
                shown("范围已保存")
                click("预览消息与文件")
                waitFor(hasTestTag("wechat-auto"))
                tag("wechat-auto").assertIsOff()
                tap(hasTestTag("wechat-auto"))
                click("接收文件")
                shown("校验通过")
                check(stub.lastAuto)
                tap(hasTestTag("message-m1"))
                shown("未选消息与附件原件留在本机")
                capture("wechat", hasText("导入所选到候选箱（1）"))
                click("导入所选到候选箱（1）")
                click("确认导入")
                shown("已导入 1 条")
                check(stub.synced == 3)
                click("返回候选")
                click("查看详情")
                waitFor(hasTestTag("candidate-original"))
                tag("candidate-original").assertTextEquals(stub.chatText)
                compose.runOnIdle { host.logout() }
                tap(hasTestTag("titlebar-settings"))
                waitFor(hasTestTag("settings-sources") and !isEnabled())
                tag("message-m1").assertDoesNotExist()
            }
        }
    }
}
