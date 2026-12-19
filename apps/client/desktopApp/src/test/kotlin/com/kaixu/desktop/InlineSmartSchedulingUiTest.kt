package com.kaixu.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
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
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.presentation.theme.KaiXuThemeStore
import com.kaixu.desktop.preview.seedDesktopCalendarShowcase
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class InlineSmartSchedulingUiTest {
    @get:Rule val compose = createComposeRule()
    private val owner = InlinePlannerTestOwner()
    private val visible = mutableStateOf(true)
    private val directory = Files.createTempDirectory("kaixu-inline-planner-ui").toFile()
    private val database = openDesktopDatabase(directory.resolve("test.db"))
    private val sources = LocalDataSources(database)
    private val zone = ZoneId.of("Asia/Shanghai")

    @Before
    fun setUp() {
        KaiXuThemeStore.resetForTesting(suppressPersistence = true)
    }

    @After
    fun close() {
        KaiXuThemeStore.resetForTesting(suppressPersistence = false)
        compose.runOnUiThread {
            visible.value = false
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            owner.viewModelStore.clear()
        }
        compose.waitForIdle()
        database.close()
        directory.deleteRecursively()
    }

    private fun startApp() {
        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner) {
                    Box(Modifier.width(1280.dp).height(820.dp)) {
                        DesktopApp(AppGraph(sources), localDataSources = sources)
                    }
                }
            }
        }
    }

    private fun clickTag(tag: String) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }

    private fun clickText(text: String) {
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(8_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(8_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun captureScreenshot(name: String) {
        val dir = System.getProperty("kaixu.uiRefactorScreenshotDir")
            ?: System.getenv("KAIXU_UI_REFACTOR_SHOT_DIR")
            ?: return
        compose.waitForIdle()
        val image = compose.onRoot().captureToImage()
        val output = File(dir, "$name.png")
        output.parentFile.mkdirs()
        Image.makeFromBitmap(image.asSkiaBitmap()).use {
            output.writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
    }

    @Test
    fun inlineWeeklyPlannerOverlaysCalendarPreservesContextAndAppliesPlan() {
        val today = LocalDate.now(zone)
        runBlocking {
            val graph = AppGraph(sources)
            val course = sources.workspaces.createWorkspace(
                name = "系统架构设计",
                kind = WorkspaceKind.COURSE,
                description = "周排程与项目协同验证",
            )
            graph.taskUseCases.create(
                Task(
                    title = "完成架构评审文档",
                    workspaceId = course.id,
                    priority = TaskPriority.HIGH,
                    deadlineDate = today.plusDays(2).toString(),
                    estimatedMinutes = 90,
                ),
            )
            graph.taskUseCases.create(
                Task(
                    title = "梳理接口测试用例",
                    workspaceId = course.id,
                    priority = TaskPriority.NORMAL,
                    deadlineDate = today.plusDays(3).toString(),
                    estimatedMinutes = 60,
                ),
            )
        }

        startApp()
        clickTag("nav-schedule")
        awaitText("多任务周计划")
        awaitTag("schedule-drawer-resizer")
        captureScreenshot("01-schedule-default")

        // 验证日程与侧边栏交界处支持鼠标左右拖拽调宽，并严格遵守两侧最小宽度限制
        val initialDrawerWidth = compose.onNodeWithTag("schedule-side-drawer").fetchSemanticsNode().size.width
        compose.onNodeWithTag("schedule-drawer-resizer").performTouchInput {
            down(center)
            moveBy(Offset(-110f, 0f))
            up()
        }
        compose.waitForIdle()
        val widenedDrawerWidth = compose.onNodeWithTag("schedule-side-drawer").fetchSemanticsNode().size.width
        assertTrue("Dragging resizer left should widen side drawer", widenedDrawerWidth > initialDrawerWidth + 50)
        captureScreenshot("13-schedule-resized-wide-drawer")

        // 向右大幅拖动，验证侧边栏不会小于最小宽度限制 (304.dp)
        compose.onNodeWithTag("schedule-drawer-resizer").performTouchInput {
            down(center)
            moveBy(Offset(900f, 0f))
            up()
        }
        compose.waitForIdle()
        val minClampedDrawerWidth = compose.onNodeWithTag("schedule-side-drawer").fetchSemanticsNode().size.width
        assertTrue("Side drawer must respect minimum width", minClampedDrawerWidth >= 300)

        // 向左大幅拖动，验证主日历面板同样保留最小宽度限制 (540.dp)
        compose.onNodeWithTag("schedule-drawer-resizer").performTouchInput {
            down(center)
            moveBy(Offset(-1400f, 0f))
            up()
        }
        compose.waitForIdle()
        val minClampedMainWidth = compose.onNodeWithTag("calendar-main-panel").fetchSemanticsNode().size.width
        assertTrue("Calendar main panel must respect minimum width", minClampedMainWidth >= 535)

        // 双击分隔条恢复默认宽度
        compose.onNodeWithTag("schedule-drawer-resizer").performTouchInput { doubleClick() }
        compose.waitForIdle()

        // 单任务智能排期：竖向精简界面，仅保留拆分时段与每段专属候选安排 + 单一紧凑起止/备注（无冗余加减步进/小日历/拖条）
        compose.onAllNodesWithText("智能排期")[0].performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
        awaitTag("plan-split-count-2")
        awaitTag("plan-part-0")
        awaitTag("plan-choice-0")
        awaitTag("plan-start")
        awaitTag("plan-end")
        awaitTag("plan-note")
        compose.onNodeWithTag("plan-duration").assertDoesNotExist()
        compose.onNodeWithTag("plan-today").assertDoesNotExist()
        compose.onNodeWithTag("plan-start-up").assertDoesNotExist()
        compose.onNodeWithTag("plan-personal-open").assertDoesNotExist()
        compose.onNodeWithText("修改").assertDoesNotExist()
        compose.onNodeWithTag("estimate-open").assertTextEquals("90 分钟")
        captureScreenshot("11-schedule-single-task-1seg")

        // 拆分为 2 段，验证每段独立展示并拥有各自无冲突的候选安排，同时在左侧日历实时预览所有拆分段
        clickTag("plan-split-count-2")
        awaitTag("plan-part-1")
        captureScreenshot("12-schedule-single-task-2seg-part1")
        compose.onNodeWithTag("plan-part-1").performClick()
        compose.waitForIdle()
        awaitTag("plan-choice-0")
        captureScreenshot("14-schedule-single-task-2seg-part2")

        clickTag("plan-dismiss")
        awaitTag("plan-discard")
        clickTag("plan-discard")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("plan-dialog").fetchSemanticsNodes().isEmpty()
        }

        // 打开内嵌智能周排程：不弹弹窗、不替换日历，排程配置默认直接清晰可见，左侧叠加草案预览块
        clickText("多任务周计划")
        awaitTag("week-timeline")
        awaitTag("week-config-card")
        awaitTag("week-start")
        awaitTag("week-review")
        awaitTag("bar-draft-1")
        assertTrue(
            "Inline smart scheduling must not open a popup dialog",
            compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty(),
        )
        captureScreenshot("02-schedule-inline-weekly-planner")

        // 可选收起与重新展开排程配置
        clickTag("week-settings")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("week-config-card").fetchSemanticsNodes().isEmpty()
        }
        captureScreenshot("03-schedule-inline-weekly-collapsed")
        clickTag("week-settings")
        awaitTag("week-config-card")

        // 点击日历中的草案块，在右侧抽屉内直接打开单条草案调整面板
        clickTag("bar-draft-1")
        awaitTag("week-lock")
        captureScreenshot("04-schedule-inline-draft-inspector")
        clickTag("week-lock")
        awaitTag("week-undo")
        clickTag("week-undo")

        // 退出时不写入任何工作时段，且保持原有日程上下文完整
        clickText("退出")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("week-timeline").fetchSemanticsNodes().isEmpty()
        }
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })

        // 重新打开并确认应用，验证真正落库
        clickText("多任务周计划")
        awaitTag("week-review")
        awaitTag("bar-draft-1")
        clickTag("week-review")
        awaitTag("week-save")
        captureScreenshot("05-schedule-inline-review")
        clickTag("week-save")
        awaitText("完成并返回日程")
        captureScreenshot("06-schedule-after-apply")
        clickText("完成并返回日程")
        compose.waitUntil(8_000) {
            compose.onAllNodesWithTag("week-timeline").fetchSemanticsNodes().isEmpty()
        }
        val persisted = runBlocking { sources.workSessions.listWorkSessions() }
        assertTrue("Expected applied weekly sessions to be persisted", persisted.isNotEmpty())
    }

    @Test
    fun unifiedDesktopPagesRenderCleanly() {
        runBlocking { seedDesktopCalendarShowcase(sources, System.currentTimeMillis()) }
        startApp()

        // 首页
        compose.waitForIdle()
        captureScreenshot("07-home-unified")

        // 工作区
        clickTag("nav-workspaces")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("workspace-week").fetchSemanticsNodes().isNotEmpty()
        }
        captureScreenshot("08-workspaces-unified")

        // 来源与动态
        clickTag("nav-sources")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("来源管理").fetchSemanticsNodes().isNotEmpty()
        }
        captureScreenshot("09-sources-unified")

        // 设置
        clickTag("titlebar-settings")
        awaitTag("settings-screen")
        captureScreenshot("10-settings-unified")
    }
}

private class InlinePlannerTestOwner : LifecycleOwner, ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    override val viewModelStore = ViewModelStore()
}
