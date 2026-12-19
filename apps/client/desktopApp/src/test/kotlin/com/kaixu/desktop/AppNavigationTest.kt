package com.kaixu.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.kaixu.app.di.AppGraph
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.entity.newLocalId
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.presentation.theme.KaiXuThemeStore
import com.kaixu.domain.model.tasks.Task
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** 用实际导航和页面验证侧栏首页/日程/工作区、标题栏预览及历史前进后退逻辑。 */
class AppNavigationTest {
    @get:Rule
    val compose = createComposeRule()
    private val owner = TestHostOwner()
    private val showApp = mutableStateOf(true)
    private val directory = Files.createTempDirectory("kaixu-navigation-test").toFile()
    private val database = openDesktopDatabase(directory.resolve("navigation.db"))
    private val sources = LocalDataSources(database)
    private val graph = AppGraph(sources)

    @Before
    fun setUp() {
        KaiXuThemeStore.resetForTesting(suppressPersistence = true)
    }

    @After
    fun clearHost() {
        KaiXuThemeStore.resetForTesting(suppressPersistence = false)
        try {
            compose.runOnIdle { showApp.value = false }
            compose.waitForIdle()
            compose.runOnUiThread {
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
                owner.viewModelStore.clear()
            }
        } finally {
            database.close()
            directory.deleteRecursively()
        }
    }

    private fun startApp(fullNavigation: Boolean = true) {
        compose.setContent {
            if (showApp.value) {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner,
                    LocalViewModelStoreOwner provides owner,
                ) {
                    DesktopApp(graph = graph, localDataSources = if (fullNavigation) LocalDataSources(database) else null)
                }
            }
        }
        compose.onNodeWithTag("home-screen").assertExists()
        compose.waitForIdle()
    }

    @Test
    fun localSpaceOffersSettingsInsteadOfOnlineSourceActions() {
        startApp()
        fun tap(node: SemanticsNodeInteraction) {
            val click = node.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
            compose.runOnUiThread { click() }
            compose.waitForIdle()
        }
        compose.onNodeWithTag("nav-sources").assertDoesNotExist()
        tap(compose.onNodeWithTag("titlebar-settings"))
        compose.onNodeWithTag("settings-sources").assertIsNotEnabled()
    }

    @Test
    fun hoveringChromePreviewsWithoutNavigatingAndClickCommitsThePageTitle() {
        startApp(fullNavigation = true)
        val caption = compose.onNodeWithTag("titlebar-caption")
        fun foregroundInk(): Int {
            val pixels = caption.captureToImage().toPixelMap()
            return (0 until pixels.width).sumOf { x ->
                (0 until pixels.height).count { y ->
                    val color = pixels[x, y]
                    maxOf(color.red, color.green, color.blue) < .25f
                }
            }
        }
        caption.assertContentDescriptionEquals("首页")
        // 禁用的历史按钮不产生预览。
        compose.onNodeWithTag("titlebar-forward").performMouseInput { enter(center) }
        caption.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "当前页面"))
        caption.performMouseInput { moveTo(center) }

        compose.onNodeWithTag("titlebar-settings").performMouseInput { moveTo(center) }
        caption.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "预览：设置"))
        caption.assertContentDescriptionEquals("首页")
        compose.onNodeWithTag("home-screen").assertExists()
        screenshot("caption-preview-settings")
        caption.performMouseInput { moveTo(center) }
        caption.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "当前页面"))
        caption.assertContentDescriptionEquals("首页")

        compose.onNodeWithTag("nav-workspaces").performMouseInput { moveTo(center) }
        caption.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "预览：工作区"))
        clickTag("nav-workspaces")
        caption.assertContentDescriptionEquals("工作区")
        caption.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "当前页面"))
        screenshot("caption-committed-workspaces")
        val workspaceInk = foregroundInk()
        caption.performMouseInput { moveTo(center) }
        compose.onNodeWithTag("titlebar-settings").performMouseInput { moveTo(center) }
        screenshot("caption-preview-settings-from-workspaces")
        caption.performMouseInput { moveTo(center) }

        compose.onNodeWithTag("titlebar-back").performMouseInput { moveTo(center) }
        caption.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "预览：首页"))
        clickTag("titlebar-back")
        caption.assertContentDescriptionEquals("首页")
        caption.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "当前页面"))
        caption.performMouseInput { moveTo(center) }
        // 用独立显示时的字形墨量检查较长的新标题，防止右侧再次被动画裁剪。
        compose.onNodeWithTag("nav-workspaces").performMouseInput { moveTo(center) }
        val previewInk = foregroundInk()
        assertTrue("预览应完整显示工作区三个字", previewInk >= workspaceInk * .9f)
        screenshot("caption-preview-workspaces")
        caption.performMouseInput { moveTo(center) }
    }

    @Test
    fun quickHoverChangesRollVerticallyAndPreserveTheFadedPageTitle() {
        startApp(fullNavigation = true)
        val caption = compose.onNodeWithTag("titlebar-caption")
        fun pixels(): ByteArray = Image.makeFromBitmap(caption.captureToImage().asSkiaBitmap()).use {
            requireNotNull(it.encodeToData()).bytes
        }
        val restingPixels = pixels()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("titlebar-settings").performMouseInput { enter(center) }
            compose.mainClock.advanceTimeBy(400)
            val heldPixels = pixels()
            val before = caption.captureToImage().toPixelMap()
            caption.performMouseInput { moveTo(center) }
            compose.mainClock.advanceTimeBy(220)
            assertArrayEquals("跨越按钮空隙时不应回弹", heldPixels, pixels())

            compose.onNodeWithTag("nav-schedule").performMouseInput { moveTo(center) }
            compose.mainClock.advanceTimeBy(96)
            val rolling = caption.captureToImage().toPixelMap()
            for (x in 0 until before.width / 2 - 16) {
                for (y in 0 until before.height) {
                    assertEquals("左侧页面标题应保持淡出状态", before[x, y], rolling[x, y])
                }
            }
            fun inkRows(pixels: androidx.compose.ui.graphics.PixelMap): List<Int> =
                (0 until pixels.height).filter { y ->
                    (pixels.width / 2 until pixels.width).any { x ->
                        val color = pixels[x, y]
                        maxOf(color.red, color.green, color.blue) < .9f
                    }
                }
            val rollingFrames = mutableListOf(rolling)
            screenshot("caption-vertical-roll")
            repeat(2) { index ->
                compose.mainClock.advanceTimeBy(48)
                rollingFrames.add(caption.captureToImage().toPixelMap())
                screenshot("caption-vertical-roll-${index + 1}")
            }
            compose.mainClock.advanceTimeBy(300)
            val restingRows = inkRows(before) + inkRows(caption.captureToImage().toPixelMap())
            assertTrue("静止标题应包含可见文字", restingRows.isNotEmpty())
            val rollingRows = rollingFrames.map(::inkRows).filter { it.isNotEmpty() }
            assertTrue("新文字应从上方进入", rollingRows.any { it.first() < restingRows.min() })
            assertTrue("原文字应向下退出", rollingRows.any { it.last() > restingRows.max() })
            caption.assertContentDescriptionEquals("首页")

            // 连续打断纵向替换，再在途中点击；旧预览不得覆盖实际页面。
            compose.onNodeWithTag("nav-workspaces").performMouseInput { moveTo(center) }
            compose.mainClock.advanceTimeBy(64)
            compose.onNodeWithTag("nav-schedule").performMouseInput { moveTo(center) }
            compose.mainClock.advanceTimeBy(64)
            clickTag("nav-schedule")
            compose.mainClock.advanceTimeBy(700)
            caption.assertContentDescriptionEquals("日程")
            caption.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "当前页面"))

            clickTag("titlebar-back")
            compose.mainClock.advanceTimeBy(700)
            caption.performMouseInput { moveTo(center) }
            compose.onNodeWithTag("titlebar-settings").performMouseInput { moveTo(center) }
            compose.mainClock.advanceTimeBy(400)
            caption.performMouseInput { moveTo(center) }
            compose.mainClock.advanceTimeBy(700)
            assertArrayEquals("离开超过宽限时间后应恢复页面标题", restingPixels, pixels())
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun longAndShortPreviewTitlesFinishAlignmentWithTheVerticalTransition() {
        startApp(fullNavigation = true)
        val caption = compose.onNodeWithTag("titlebar-caption")
        fun pixels(): ByteArray = Image.makeFromBitmap(caption.captureToImage().asSkiaBitmap()).use {
            requireNotNull(it.encodeToData()).bytes
        }
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("titlebar-settings").performMouseInput { enter(center) }
            compose.mainClock.advanceTimeBy(400)
            for (tag in listOf("nav-workspaces", "titlebar-settings", "nav-workspaces", "nav-schedule")) {
                compose.onNodeWithTag(tag).performMouseInput { moveTo(center) }
                compose.mainClock.advanceTimeBy(336)
                val transitionFinished = pixels()
                compose.mainClock.advanceTimeBy(400)
                assertArrayEquals("长短标题应在纵向切换后完成对齐：$tag", transitionFinished, pixels())
            }
            caption.performMouseInput { moveTo(center) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun interruptedTitlePreviewRestoresItsPixelsAndClickCanCommitMidAnimation() {
        startApp(fullNavigation = true)
        val caption = compose.onNodeWithTag("titlebar-caption")
        fun pixels(): ByteArray = Image.makeFromBitmap(caption.captureToImage().asSkiaBitmap()).use {
            requireNotNull(it.encodeToData()).bytes
        }
        val restingPixels = pixels()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("titlebar-settings").performMouseInput { enter(center) }
            compose.mainClock.advanceTimeBy(160)
            assertFalse("预览动画应该已改变标题图像", restingPixels.contentEquals(pixels()))
            screenshot("caption-moving")
            compose.onNodeWithTag("nav-workspaces").performMouseInput { moveTo(center) }
            compose.mainClock.advanceTimeBy(80)
            caption.performMouseInput { moveTo(center) }
            compose.mainClock.advanceTimeBy(600)
            assertArrayEquals(restingPixels, pixels())
            caption.assertContentDescriptionEquals("首页")

            compose.onNodeWithTag("titlebar-settings").performMouseInput { moveTo(center) }
            compose.mainClock.advanceTimeBy(160)
            clickTag("titlebar-settings")
            compose.mainClock.advanceTimeBy(600)
            caption.assertContentDescriptionEquals("设置")
            caption.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "当前页面"))
            screenshot("caption-committed-settings")
            caption.performMouseInput { moveTo(center) }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun sidebarHomeReplacesTaskSlotMatchesSidebarSizingAndSelectionLogic() {
        startApp(fullNavigation = true)
        val caption = compose.onNodeWithTag("titlebar-caption")

        // 旧的任务入口与标题栏首页按钮均已移除，首页按钮位于侧栏首位且尺寸与相邻按钮严格一致
        compose.onNodeWithTag("titlebar-home").assertDoesNotExist()
        compose.onNodeWithTag("nav-task-editor").assertDoesNotExist()

        val homeBounds = compose.onNodeWithTag("nav-home").fetchSemanticsNode().boundsInRoot
        val scheduleBounds = compose.onNodeWithTag("nav-schedule").fetchSemanticsNode().boundsInRoot
        val workspacesBounds = compose.onNodeWithTag("nav-workspaces").fetchSemanticsNode().boundsInRoot
        assertEquals("侧栏首页与日程按钮左边缘应对齐", scheduleBounds.left, homeBounds.left, .5f)
        assertEquals("侧栏首页与日程按钮宽度应一致", scheduleBounds.width, homeBounds.width, .5f)
        assertEquals("侧栏首页与日程按钮高度应一致", scheduleBounds.height, homeBounds.height, .5f)
        assertTrue("首页按钮应位于侧栏最上方原任务位置", homeBounds.top < scheduleBounds.top && scheduleBounds.top < workspacesBounds.top)

        // 启动位于首页时，侧栏首页按钮处于激活选中态；重复点击当前首页不产生冗余历史
        caption.assertContentDescriptionEquals("首页")
        compose.onNodeWithTag("nav-home").assertIsSelected()
        compose.onNodeWithTag("nav-schedule").assertIsNotSelected()
        compose.onNodeWithTag("nav-workspaces").assertIsNotSelected()
        compose.onNodeWithTag("titlebar-back").assertIsNotEnabled()
        compose.onNodeWithTag("titlebar-forward").assertIsNotEnabled()
        clickTag("nav-home")
        compose.onNodeWithTag("titlebar-back").assertIsNotEnabled()

        // 前往工作区后，首页按钮取消选中、工作区选中，悬停首页显示预览，点击首页切回并保留工作区筛选
        clickTag("nav-workspaces")
        compose.onNodeWithTag("nav-home").assertIsNotSelected()
        compose.onNodeWithTag("nav-workspaces").assertIsSelected()
        compose.onNodeWithTag("workspace-search").performTextInput("首页往返筛选")

        compose.onNodeWithTag("nav-home").performMouseInput { enter(center) }
        caption.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "预览：首页"))
        clickTag("nav-home")
        caption.assertContentDescriptionEquals("首页")
        compose.onNodeWithTag("home-screen").assertExists()
        compose.onNodeWithTag("nav-home").assertIsSelected()
        compose.onNodeWithTag("nav-workspaces").assertIsNotSelected()
        caption.performMouseInput { moveTo(center) }

        clickTag("titlebar-back")
        compose.onNodeWithTag("workspace-search").assertTextContains("首页往返筛选")
        compose.onNodeWithTag("nav-workspaces").assertIsSelected()
        clickTag("titlebar-forward")
        compose.onNodeWithTag("home-screen").assertExists()
        compose.onNodeWithTag("nav-home").assertIsSelected()

        // 进入设置页时标题栏设置按钮选中、侧栏全部取消选中，返回后恢复首页选中态
        clickTag("titlebar-settings")
        compose.onNodeWithTag("titlebar-settings").assertIsSelected()
        compose.onNodeWithTag("nav-home").assertIsNotSelected()
        compose.onNodeWithText("返回首页").assertExists()
        clickTag("settings-back-btn")
        compose.onNodeWithTag("home-screen").assertExists()
        compose.onNodeWithTag("nav-home").assertIsSelected()
        compose.onNodeWithTag("titlebar-settings").assertIsNotSelected()
    }

    @Test
    fun globalHistoryIncludesSidebarAndNewNavigationDropsForwardBranch() {
        startApp(fullNavigation = true)
        clickTag("nav-workspaces")
        compose.onNodeWithTag("workspace-search").performTextInput("过滤条件")
        clickTag("titlebar-settings")
        compose.onNodeWithText("返回工作区").assertExists()
        clickTag("titlebar-back")
        compose.onNodeWithTag("workspace-search").assertTextContains("过滤条件")
        clickTag("titlebar-forward")
        compose.onNodeWithText("设置与说明").assertExists()
        clickTag("titlebar-back")
        clickTag("nav-schedule")
        compose.onNodeWithTag("titlebar-forward").assertIsNotEnabled()
        awaitTag("schedule-create")
        clickTag("titlebar-back")
        compose.onNodeWithTag("workspace-search").assertTextContains("过滤条件")
        clickTag("titlebar-back")
        compose.onNodeWithTag("home-screen").assertExists()
        compose.onNodeWithTag("nav-home").assertIsSelected()
        compose.onNodeWithTag("titlebar-back").assertIsNotEnabled()
    }

    @Test
    fun homeRoundTripRestoresWorkspaceFiltersAndKeepsAllPagesInThePanel() {
        startApp(fullNavigation = true)
        clickTag("nav-workspaces")
        compose.onNodeWithTag("workspace-search").performTextInput("首页筛选条件")
        clickTag("nav-home")
        compose.onNodeWithTag("nav-home").assertIsSelected()
        clickTag("nav-workspaces")
        compose.onNodeWithTag("workspace-search").assertTextContains("首页筛选条件")
        compose.onNodeWithTag("desktop-content-panel").assertExists()
        screenshot("workspace-panel")
        clickTag("nav-schedule")
        awaitTag("schedule-create")
        compose.onNodeWithTag("desktop-content-panel").assertExists()
        screenshot("schedule-panel")
    }

    @Test
    fun historyReturnsToTheExactRecordWhenDifferentTasksShareTheSameRoutePattern() {
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai")).toString()
        val (taskA, taskB) = runBlocking {
            val a = sources.tasks.createTask(Task(newLocalId(), "记录甲", deadlineDate = today))
            val b = sources.tasks.createTask(Task(newLocalId(), "记录乙", deadlineDate = today))
            a to b
        }

        startApp(fullNavigation = true)
        clickTag("nav-schedule")
        awaitTag("schedule-task-${taskA.id}")

        fun assertRecord(title: String) {
            awaitTag("record-title")
            compose.onNodeWithTag("record-title").assertTextEquals(title)
            compose.onNodeWithTag("nav-schedule").assertIsSelected()
        }

        clickTag("schedule-task-${taskA.id}")
        awaitTag("schedule-drawer-editor")
        clickTag("schedule-editor-open-record")
        assertRecord("记录甲")

        clickTag("nav-schedule")
        awaitTag("schedule-task-${taskB.id}")
        clickTag("schedule-task-${taskB.id}")
        awaitTag("schedule-drawer-editor")
        clickTag("schedule-editor-open-record")
        assertRecord("记录乙")

        clickTag("titlebar-back")
        clickTag("titlebar-back")
        assertRecord("记录甲")
        clickTag("titlebar-forward")
        awaitTag("schedule-create")
        clickTag("titlebar-forward")
        assertRecord("记录乙")
        compose.onNodeWithTag("titlebar-forward").assertIsNotEnabled()
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun clickTag(tag: String) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }

    private fun screenshot(name: String) {
        val outputDirectory = System.getenv("KAIXU_SCREENSHOT_DIR") ?: return
        val bitmap = compose.onRoot().captureToImage().asSkiaBitmap()
        val output = File(outputDirectory, "titlebar-$name.png")
        output.parentFile.mkdirs()
        Image.makeFromBitmap(bitmap).use { output.writeBytes(requireNotNull(it.encodeToData()).bytes) }
    }
}

internal class TestHostOwner : LifecycleOwner, ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry.createUnsafe(this).apply {
        currentState = Lifecycle.State.RESUMED
    }
    override val viewModelStore = ViewModelStore()
}
