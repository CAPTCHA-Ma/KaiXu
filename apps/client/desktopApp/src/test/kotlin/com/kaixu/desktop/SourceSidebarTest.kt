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
import com.kaixu.desktop.presentation.ui.sources.LocalQqLoginBrowser
import com.kaixu.desktop.sync.*
import kotlinx.serialization.json.*
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.URI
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
        browse: (URI) -> Unit = { throw AssertionError("Unexpected browser request") },
        actions: (DesktopAppContainer) -> Unit,
    ) {
        val root = Files.createTempDirectory("source-ui").toFile()
        val host = DesktopAppContainer(root, api)
        val owner = TestHostOwner()
        val mounted = mutableStateOf(true)
        try {
            compose.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides owner,
                    LocalQqLoginBrowser provides browse,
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
            tap(hasTestTag("nav-sources"))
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
    fun qqGuideWaitAndReadyFromSidebar() {
        SourceFixture().use { stub ->
            val opened = mutableListOf<URI>()
            withHost(stub.api, "example@example.test", UUID.randomUUID().toString(), { opened.add(it) }) {
                click("＋  连接来源")
                click("QQ")
                shown("手动启动已获授权的 NapCat")
                shown("退出电脑端同一账号的 QQ，保持手机 QQ 在线")
                capture("qq-guide", hasText("打开扫码授权页"))
                Thread.sleep(2_200) // 留出一个完整节拍，确认进入 QQ 不会启动轮询。
                check(opened.isEmpty() && stub.loginCount == 0 && stub.statusRequests.isEmpty())
                click("打开扫码授权页")
                shown("等待手机 QQ 扫码")
                check(opened.single().toString() == "http://127.0.0.1:6099/webui/qq_login")
                check(stub.loginCount == 1 && stub.groupRequests.isEmpty())
                capture("qq-wait", hasText("取消等待"))
                compose.waitUntil(10_000) { stub.statusRequests.isNotEmpty() }
                waitFor(hasText("立即刷新状态") and isEnabled())
                check(stub.groupRequests.isEmpty())
                stub.userReady = true
                shown("课程讨论  ·  g1")
                compose.onNodeWithText("取消等待").assertDoesNotExist()
                check(stub.statusRequests.all { it == "QQ" } && stub.groupRequests.size == 1)
                capture("qq-ready", hasText("课程讨论  ·  g1"))
            }
        }
    }

    @Test
    fun qqBrowserFailureCancelSwitchAndLeaveFromSidebar() {
        SourceFixture().use { stub ->
            var blocked = true
            withHost(stub.api, "example@example.test", UUID.randomUUID().toString(), {
                if (blocked) throw java.io.IOException("private detail")
            }) {
                click("＋  连接来源")
                click("QQ")
                click("打开扫码授权页")
                shown("无法打开扫码授权页")
                compose.onNodeWithText("取消等待").assertDoesNotExist()
                blocked = false
                click("打开扫码授权页")
                click("取消等待")
                shown("已取消等待")
                click("打开扫码授权页")
                shown("取消等待")
                click("微信")
                shown("已授权的微信导出")
                click("QQ")
                stub.holdStatus = true
                click("打开扫码授权页")
                click("立即刷新状态")
                compose.waitUntil(10_000) { stub.delayed.count == 0L }
                compose.onNodeWithText("立即刷新状态").assertIsNotEnabled()
                tap(hasTestTag("nav-home"))
                compose.waitUntil(10_000) { stub.cancelled.count == 0L }
                stub.userReady = true
                stub.release.countDown()
                check(stub.loginCount == 4 && stub.statusRequests == listOf("QQ") && stub.groupRequests.isEmpty())
            }
        }
    }

    @Test
    fun cancelDenyThenDeleteFromEditorAndReadDetachedHistory() {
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
                click("全部候选")
                shown("第八周实验安排")
                shown("来源已删除")
                click("查看原文")
                waitFor(hasTestTag("candidate-original"))
                capture("history", hasTestTag("candidate-original"))
                check(stub.detailRequests == 1)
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
        val bridge = LoopbackBridge(checkNotNull(System.getenv("KAIXU_BRIDGE_TOKEN")), null, local)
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
            click("＋  连接来源")
            input("source-name", "课程发现")
            input("source-account", "school")
            input("canvas-pat", UUID.randomUUID().toString())
            click("连接并保存令牌")
            shown("个人访问令牌已配置")
            input("canvas-pat", UUID.randomUUID().toString())
            click("更新令牌")
            click("获取我的课程列表")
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
            for (platform in listOf("QQ", "微信")) {
                click("＋  连接来源")
                click(platform)
                input("source-name", "联调 $platform")
                click("刷新本机状态")
                click("课程讨论  ·  g1")
                tap(hasTestTag("member-u1"))
                click("保存群与成员范围")
                shown("范围已保存")
                click("预览消息与文件")
                val body = "$platform 提交说明\n请查阅练习。"
                shown("$platform 提交说明")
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
                if (platform == "QQ") {
                    click("接收文件")
                    shown("目标磁盘需可写且支持硬链接")
                }
                click("接收文件")
                shown("已接收，大小和摘要校验通过。")
                capture(if (platform == "QQ") "fixed-qq" else "fixed-wechat", hasText("已接收，大小和摘要校验通过。"))
                click("接收文件")
                shown("目录已有同名文件，内容未核验")
                runBlocking(Dispatchers.Main) {
                    val repo = checkNotNull(host.sourceRepository((host.state.value as DesktopSpace).sources))
                    val source = repo.sources(null).items.single { it.config.name == "联调 $platform" }
                    check(!source.hasOtherScope && source.lastSuccessAt != null && source.hasCredential == false)
                    val item = repo.detail(repo.candidates(source.id, null).items.single())
                    check(item.text == body.replace('\n', '\u2028') && item.senderId == "u1" && item.groupId == "g1")
                    check(item.sourceMessageId == "m1")
                    check(item.attachments.single().bytes == 9L)
                }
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
                input("source-account", "school")
                val semantics = tag("canvas-pat").fetchSemanticsNode().config
                check(SemanticsProperties.Password in semantics)
                check(SemanticsActions.CopyText !in semantics && SemanticsActions.CutText !in semantics)
                input("canvas-pat", stub.syntheticInput())
                click("连接并保存令牌")
                shown("个人访问令牌已配置")
                check(tag("canvas-pat").fetchSemanticsNode().config[SemanticsProperties.EditableText].isEmpty())
                check(stub.writes == 1)
                stub.courseError = true
                click("获取我的课程列表")
                shown("来源授权已失效")
                stub.courseError = false
                stub.empty = true
                click("获取我的课程列表")
                shown("暂无可选课程")
                stub.empty = false
                click("获取我的课程列表")
                tap(hasTestTag("course-1"))
                click("下一页")
                tap(hasTestTag("course-8"))
                shown("已选 2 / 20")
                capture("courses", hasText("保存配置"))
                click("保存配置")
                shown("课程  1、8")
                check(stub.writes == 1)
                click("＋  连接来源")
                click("QQ")
                input("source-name", "班级群")
                click("刷新本机状态")
                shown("SCAN_REQUIRED")
                check(stub.loginCount == 0)
                capture("scan", hasText("打开扫码授权页"))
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
                tap(hasTestTag("nav-sources"))
                shown("前往设置登录")
                tag("message-m1").assertDoesNotExist()
            }
        }
    }
}
