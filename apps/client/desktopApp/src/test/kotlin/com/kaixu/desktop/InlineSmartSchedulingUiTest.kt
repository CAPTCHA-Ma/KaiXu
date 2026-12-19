package com.kaixu.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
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
        val nextMonday = LocalDate.now(zone).with(java.time.DayOfWeek.MONDAY).plusWeeks(1)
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
                    deadlineDate = nextMonday.plusDays(2).toString(),
                    estimatedMinutes = 90,
                ),
            )
            graph.taskUseCases.create(
                Task(
                    title = "梳理接口测试用例",
                    workspaceId = course.id,
                    priority = TaskPriority.NORMAL,
                    deadlineDate = nextMonday.plusDays(3).toString(),
                    estimatedMinutes = 60,
                ),
            )
            graph.taskUseCases.create(Task(title = "下阶段复盘", workspaceId = course.id,
                deadlineDate = nextMonday.plusWeeks(1).toString(), estimatedMinutes = 30))
        }

        startApp()
        clickTag("nav-schedule")
        awaitText("多任务周计划")
        captureScreenshot("01-schedule-default")

        // 打开内嵌智能周排程：不弹弹窗、不替换日历，排程配置默认直接清晰可见，左侧叠加草案预览块
        clickText("多任务周计划")
        awaitTag("week-timeline")
        awaitTag("week-config-card")
        awaitTag("week-start")
        awaitTag("week-review")
        compose.onNodeWithTag("week-replan").assertIsNotEnabled()
        clickTag("week-next")
        clickTag("week-period")
        compose.onNodeWithTag("range-first").assertTextContains(nextMonday.toString())
        clickTag("range-apply")
        clickTag("week-replan")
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
        clickTag("week-time")
        compose.onNodeWithTag("slot-start").performTextReplacement("14:15")
        compose.onNodeWithTag("slot-end").performTextReplacement("14:00")
        compose.onNodeWithTag("slot-apply").assertIsNotEnabled()
        compose.onNodeWithTag("slot-end").performTextReplacement("15:00")
        compose.onNodeWithTag("slot-apply").assertIsEnabled()
        captureScreenshot("04b-inline-time-edit")
        clickTag("slot-apply")
        assertTrue(compose.onAllNodesWithText("14:15", substring = true).fetchSemanticsNodes().isNotEmpty())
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
        clickTag("bar-draft-1")
        clickTag("week-time")
        compose.onNodeWithTag("slot-start").performTextReplacement("14:15")
        compose.onNodeWithTag("slot-end").performTextReplacement("15:00")
        clickTag("slot-apply")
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
        assertTrue(persisted.map { it.taskId }.distinct().size == 2)
        assertTrue(persisted.sumOf { it.endsAt - it.startsAt } == 150 * 60_000L)
        assertTrue(persisted.any { it.startsAt == nextMonday.atTime(14, 15).atZone(zone).toInstant().toEpochMilli() })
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
