package com.kaixu.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import com.kaixu.desktop.presentation.ui.scheduling.CalendarPreferences
import com.kaixu.desktop.presentation.ui.scheduling.LocalCalendarPreferences
import com.kaixu.desktop.presentation.ui.scheduling.CalendarWeeklyPlannerController
import com.kaixu.desktop.presentation.ui.scheduling.CalendarWeeklyPlannerDrawer
import com.kaixu.desktop.presentation.ui.scheduling.atMinute
import com.kaixu.desktop.preview.seedDesktopCalendarShowcase
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.ref
import com.kaixu.domain.model.scheduling.withMilestones
import com.kaixu.data.datasource.local.entity.newLocalId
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
    private val testPrefs = java.util.prefs.Preferences.userRoot().node("com/kaixu/test/${newLocalId()}")
    private val preferences = CalendarPreferences(testPrefs)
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
        testPrefs.removeNode()
        database.close()
        directory.deleteRecursively()
    }

    private fun startApp() {
        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(LocalCalendarPreferences provides preferences, LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner) {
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

    private fun chooseStart(date: LocalDate) {
        compose.waitUntil(8000) { compose.onAllNodes(hasTestTag("week-period") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        clickTag("week-period")
        if (date.month != LocalDate.now(zone).month) clickTag("week-cal-next-month")
        clickTag("week-cal-day-$date")
    }

    private fun checkHintSize(width: Int, height: Int) {
        val hint = compose.onNodeWithTag("week-drag-preview").getUnclippedBoundsInRoot()
        assertTrue("Oversized drag hint: $hint", hint.right - hint.left <= width.dp && hint.bottom - hint.top <= height.dp)
    }

    private fun awaitReady() {
        compose.waitUntil(10000) {
            compose.onAllNodes(hasTestTag("week-review") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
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

    private fun captureScreenshot(name: String, tag: String? = null) {
        val dir = System.getProperty("kaixu.uiRefactorScreenshotDir")
            ?: System.getenv("KAIXU_UI_REFACTOR_SHOT_DIR")
            ?: System.getenv("KAIXU_SCREENSHOT_DIR")
            ?: return
        compose.waitForIdle()
        val node = if (tag == null) compose.onAllNodes(isRoot()).onFirst() else compose.onNodeWithTag(tag)
        val image = node.captureToImage()
        val output = File(dir, "$name.png")
        output.parentFile.mkdirs()
        Image.makeFromBitmap(image.asSkiaBitmap()).use {
            output.writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
    }

    @Test
    fun resizableDrawerAndInlineSingleTaskPlannerPreserveCalendar() {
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
        awaitText("整周安排")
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
        assertTrue(CalendarPreferences(testPrefs).drawerWidth == widenedDrawerWidth.dp)
        clickTag("nav-workspaces")
        clickTag("nav-schedule")
        awaitTag("schedule-drawer-resizer")
        assertTrue(compose.onNodeWithTag("schedule-side-drawer").fetchSemanticsNode().size.width == widenedDrawerWidth)
        clickTag("calendar-week-plan")
        assertTrue(compose.onNodeWithTag("schedule-side-drawer").fetchSemanticsNode().size.width == widenedDrawerWidth)
        clickText("退出")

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

        // 验证任务卡片已移除「单段」按钮，并将「智能排期」统一为「安排」
        compose.onNodeWithText("单段").assertDoesNotExist()
        compose.onNodeWithText("智能排期").assertDoesNotExist()
        awaitText("安排")

        // 单任务安排：内联总预估数值输入 + 独立单位下拉（分钟/小时/天）、拆分段数输入框 + 新增按钮、最早开始日期（含日历）计算至多4个候选、手动日期与起止时间、备注与重叠变色
        compose.onAllNodesWithText("安排")[0].performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
        awaitTag("plan-split-input")
        awaitTag("plan-add")
        awaitTag("plan-part-0")
        awaitTag("plan-earliest-date-year")
        awaitTag("plan-earliest-calendar-toggle")
        awaitTag("plan-choice-0")
        awaitTag("plan-date-date-year")
        awaitTag("plan-start")
        awaitTag("plan-end")
        awaitTag("plan-note")
        compose.onNodeWithTag("plan-duration").assertDoesNotExist()
        compose.onNodeWithTag("plan-today").assertDoesNotExist()
        compose.onNodeWithTag("plan-start-up").assertDoesNotExist()
        compose.onNodeWithTag("plan-personal-open").assertDoesNotExist()
        compose.onNodeWithText("修改").assertDoesNotExist()
        compose.onNodeWithTag("estimate-open").assertTextContains("90")
        compose.onNodeWithTag("estimate-unit-trigger").assertTextContains("分钟")
        captureScreenshot("11-schedule-single-task-default")

        // 1. 内联修改任务总预估：切换单位下拉框（分钟 / 小时 / 天）并输入数字，不跳转任何二级页面
        clickTag("estimate-unit-trigger")
        awaitTag("estimate-unit-HOURS")
        awaitTag("estimate-unit-DAYS")
        captureScreenshot("12-schedule-single-task-unit-dropdown")
        clickTag("estimate-unit-HOURS")
        compose.onNodeWithTag("estimate-open").performTextReplacement("2")
        compose.waitForIdle()
        compose.onNodeWithTag("estimate-editor").assertDoesNotExist()
        compose.onNodeWithTag("estimate-unit-trigger").assertTextContains("小时")
        awaitTag("estimate-only")

        // 2. 拆分时段输入框 + 保留新增按钮
        compose.onNodeWithTag("plan-split-input").performTextReplacement("2")
        compose.waitForIdle()
        awaitTag("plan-part-1")
        clickTag("plan-add")
        awaitTag("plan-part-2")
        compose.onNodeWithTag("plan-split-input").assertTextContains("3")
        clickTag("plan-remove-2")
        compose.waitForIdle()
        compose.onNodeWithTag("plan-split-input").assertTextContains("2")

        // 3. 最早开始日期（复用首页快捷日期输入 + 右侧日历展开）动态计算至多 4 个候选时段
        compose.onNodeWithTag("plan-part-0").performClick()
        compose.waitForIdle()
        clickTag("plan-earliest-calendar-toggle")
        val tomorrow = today.plusDays(1)
        awaitTag("plan-earliest-cal-day-$tomorrow")
        captureScreenshot("14-schedule-single-task-earliest-calendar")
        clickTag("plan-earliest-cal-day-$tomorrow")
        awaitTag("plan-choice-0")
        compose.onNodeWithTag("plan-choice-0").assertTextContains("明天", substring = true)
        compose.onNodeWithTag("plan-choice-4").assertDoesNotExist()
        captureScreenshot("15-schedule-single-task-candidates-after-earliest")

        // 4 & 5. 手动输入日期、起止时间、备注，并验证时段重叠时的变色告警效果
        compose.onNodeWithTag("plan-date-date-day").performTextReplacement(tomorrow.dayOfMonth.toString().padStart(2, '0'))
        compose.onNodeWithTag("plan-start").performTextReplacement("10:00")
        compose.onNodeWithTag("plan-end").performTextReplacement("11:00")
        compose.onNodeWithTag("plan-note").performTextReplacement("第一阶段核心设计")
        compose.waitForIdle()

        compose.onNodeWithTag("plan-part-1").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("plan-date-date-year").performTextReplacement(tomorrow.year.toString().padStart(4, '0'))
        compose.onNodeWithTag("plan-date-date-month").performTextReplacement(tomorrow.monthValue.toString().padStart(2, '0'))
        compose.onNodeWithTag("plan-date-date-day").performTextReplacement(tomorrow.dayOfMonth.toString().padStart(2, '0'))
        compose.onNodeWithTag("plan-start").performTextReplacement("10:00")
        compose.onNodeWithTag("plan-end").performTextReplacement("11:00")
        compose.waitForIdle()
        awaitText("与本次其他时段重叠")
        captureScreenshot("16-schedule-single-task-overlap-tint")

        clickTag("plan-dismiss")
        awaitTag("plan-discard")
        clickTag("plan-discard")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("plan-dialog").fetchSemanticsNodes().isEmpty()
        }
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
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
        awaitText("整周安排")
        captureScreenshot("01-schedule-default")

        // 打开内嵌智能周排程：不弹弹窗、不替换日历，排程配置默认直接清晰可见，左侧叠加草案预览块
        clickText("整周安排")
        awaitTag("week-timeline")
        awaitTag("week-config-card")
        awaitTag("week-start")
        awaitTag("week-review")
        compose.onNodeWithTag("week-replan").assertDoesNotExist()
        chooseStart(nextMonday)
        clickTag("week-period")
        captureScreenshot("02a-date-menu")
        clickTag("week-cal-day-$nextMonday")
        compose.onNodeWithTag("week-settings").assertDoesNotExist()
        awaitTag("bar-draft-1")
        awaitReady()
        assertTrue(
            "Inline smart scheduling must not open a popup dialog",
            compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty(),
        )
        captureScreenshot("02-schedule-inline-weekly-planner")

        clickTag("schedule-filter-standalone")
        compose.onNodeWithTag("bar-draft-1").assertDoesNotExist()
        compose.onNodeWithTag("week-review").assertIsEnabled()
        clickTag("schedule-filter-all")
        awaitTag("bar-draft-1")

        // 输入未完成时禁止提交，输入完成后左右同步，无需切换到对比页面。
        compose.onNodeWithTag("week-end").performTextReplacement("08:00")
        compose.onNodeWithTag("week-review").assertIsNotEnabled()
        compose.onNodeWithTag("week-end").performTextReplacement("18:00")
        clickTag("pace-EARLY")
        clickTag("pace-EVEN")
        awaitReady()
        clickText("清空")
        compose.onNodeWithTag("bar-draft-1").assertDoesNotExist()
        clickText("全选")
        awaitReady()
        compose.onNodeWithText("重算方案对比").assertDoesNotExist()

        val bar = compose.onNodeWithTag("bar-draft-1")
        val before = bar.fetchSemanticsNode().boundsInRoot
        // The second block may now land in the afternoon. Drag onto its actual time.
        val target = compose.onNodeWithTag("bar-draft-2").fetchSemanticsNode().boundsInRoot
        val displacement = target.center - before.center
        assertTrue(displacement.x > 0)
        bar.performMouseInput {
            moveTo(center)
            press()
            moveTo(center + displacement)
        }
        awaitTag("week-drag-preview")
        compose.onNodeWithText("时段重叠").assertIsDisplayed()
        checkHintSize(112, 44)
        captureScreenshot("03a-week-conflict")
        bar.performMouseInput { moveTo(center + displacement + Offset(0f, height * 1.1f)) }
        compose.onNodeWithText("需间隔 10 分钟").assertIsDisplayed()
        bar.performMouseInput { release() }
        compose.waitForIdle()
        // 允许手动拖到间隔不足/重叠位置，保留红色提醒且不阻止继续核对
        assertTrue(bar.fetchSemanticsNode().boundsInRoot != before)
        compose.onNodeWithText("查看 · 需间隔 10 分钟").assertIsDisplayed()
        compose.onNodeWithTag("week-review").assertIsEnabled()
        val afterTightDrag = bar.fetchSemanticsNode().boundsInRoot
        bar.performMouseInput {
            moveTo(center)
            press()
            moveTo(center + Offset(0f, afterTightDrag.height * 0.4f))
        }
        awaitTag("week-drag-preview")
        checkHintSize(124, 30)
        captureScreenshot("03-week-drag")
        bar.performMouseInput { release() }
        compose.waitForIdle()
        val moved = bar.fetchSemanticsNode().boundsInRoot
        assertTrue(moved.left > before.left && moved.top > before.top)
        compose.onNodeWithText("查看 · 需间隔 10 分钟").assertDoesNotExist()
        clickTag("bar-draft-1")
        awaitTag("slot-apply")
        compose.onNodeWithTag("week-lock").assertDoesNotExist()
        compose.onNodeWithTag("week-remove").assertDoesNotExist()
        captureScreenshot("04-schedule-inline-draft-inspector")
        compose.onNodeWithTag("slot-minutes").performTextReplacement("5")
        compose.onNodeWithTag("slot-apply").assertIsEnabled()
        clickTag("slot-apply")
        clickTag("bar-draft-1")
        compose.onNodeWithTag("slot-minutes").assertTextContains("5")
        compose.onNodeWithTag("slot-minutes").performTextReplacement("1440")
        compose.onNodeWithTag("slot-apply").assertIsNotEnabled()
        compose.onNodeWithTag("slot-start").performTextReplacement("14:15")
        compose.onNodeWithTag("slot-end").performTextReplacement("14:00")
        compose.onNodeWithTag("slot-apply").assertIsNotEnabled()
        compose.onNodeWithTag("slot-end").performTextReplacement("15:00")
        compose.onNodeWithTag("slot-minutes").assertTextContains("45")
        compose.onNodeWithTag("slot-apply").assertIsEnabled()
        captureScreenshot("04b-inline-time-edit")
        clickTag("slot-apply")
        assertTrue(compose.onAllNodesWithText("14:15", substring = true).fetchSemanticsNodes().isNotEmpty())
        clickTag("pace-EARLY")
        awaitReady()
        clickTag("bar-draft-1")
        compose.onNodeWithTag("slot-start").assertTextContains("14:15")
        clickText("关闭")
        clickText("清空")
        bar.assertDoesNotExist()
        compose.onNodeWithTag("week-review").assertIsNotEnabled()
        compose.onNodeWithTag("week-undo").assertDoesNotExist()

        // 退出时不写入任何工作时段，且保持原有日程上下文完整
        clickText("退出")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("week-timeline").fetchSemanticsNodes().isEmpty()
        }
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })

        // 重新打开并确认应用，验证真正落库
        clickText("整周安排")
        chooseStart(nextMonday)
        awaitReady()
        clickTag("week-exclusion-add")
        compose.onNodeWithTag("week-exclusion-start").performTextReplacement("14:00")
        compose.onNodeWithTag("week-exclusion-end").performTextReplacement("15:00")
        captureScreenshot("04c-exclusion-editor")
        clickTag("week-exclusion-save")
        awaitReady()
        awaitTag("bar-draft-1")
        clickTag("bar-draft-1")
        compose.onNodeWithTag("slot-start").performTextReplacement("14:15")
        compose.onNodeWithTag("slot-end").performTextReplacement("15:00")
        compose.onNodeWithTag("slot-feedback").assertTextContains("超出可用时间")
        compose.onNodeWithTag("slot-apply").assertIsEnabled()
        clickTag("slot-apply")
        compose.onNodeWithTag("week-review").assertIsEnabled()
        captureScreenshot("04d-week-warning")
        clickTag("week-review")
        awaitTag("week-save")
        compose.onNodeWithText("超出可用时间").assertIsDisplayed()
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
    fun inlineWeeklyPlannerStartsTodayAndPersistsDailyExclusions() {
        val saturday = LocalDate.parse("2026-12-19")
        val sunday = saturday.plusDays(1)
        val now = saturday.atMinute(16 * 60 + 7)
        val graph = AppGraph(sources)
        val due = runBlocking {
            graph.taskUseCases.create(Task(title = "下周交付", estimatedMinutes = 30, deadlineDate = "2026-12-21"))
            graph.taskUseCases.create(Task(title = "今天已过期", estimatedMinutes = 30, deadlineAt = now - 60000))
            graph.taskUseCases.create(Task(title = "周末复盘", estimatedMinutes = 45, deadlineDate = sunday.toString()))
            graph.taskUseCases.create(Task(title = "整理实验报告", estimatedMinutes = 30, deadlineDate = saturday.toString()))
        }
        var clock = now
        lateinit var planner: CalendarWeeklyPlannerController
        compose.setContent {
            if (visible.value) {
                val scope = rememberCoroutineScope()
                planner = remember { CalendarWeeklyPlannerController(scope, sources, graph.workSessionUseCases, preferences) { clock } }
                LaunchedEffect(planner) { planner.open() }
                Box(Modifier.width(376.dp).height(720.dp).background(Color.White)) {
                    CalendarWeeklyPlannerDrawer(planner, accountSync = false, onExit = {}, onNavigateToDate = {})
                }
            }
        }
        awaitReady()
        compose.onNodeWithTag("week-period").assertTextContains(saturday.toString())
        compose.onNodeWithTag("week-days").assertTextContains("7 天")
        compose.onNodeWithText("已选 3 / 3").assertExists()
        val slots = compose.runOnIdle { requireNotNull(planner.plan).proposed }
        assertTrue(slots.single { it.taskId == due.id }.startsAt == saturday.atMinute(16 * 60 + 10))
        assertTrue(slots.all { it.startsAt > now })
        captureScreenshot("01a-week-open", "weekly-panel")
        clickTag("week-period")
        compose.onNodeWithTag("week-cal-day-2026-12-18").assertIsNotEnabled()
        clickTag("week-cal-day-2026-12-19")
        clickTag("week-days")
        clickTag("week-days-1")
        awaitReady()
        compose.onNodeWithText("已选 1 / 3").assertExists()
        clickTag("week-exclusion-add")
        compose.onNodeWithTag("week-exclusion-start").performTextReplacement("16:00")
        compose.onNodeWithTag("week-exclusion-save").assertIsNotEnabled()
        compose.onNodeWithTag("week-exclusion-end").performTextReplacement("17:00")
        captureScreenshot("01b-week-break")
        clickTag("week-exclusion-save")
        awaitReady()
        assertTrue(compose.runOnIdle { planner.plan!!.proposed.single().startsAt == saturday.atMinute(17 * 60) })
        assertTrue(CalendarPreferences(testPrefs).exclusions.single().from == 16 * 60)
        compose.runOnIdle {
            clock = sunday.atMinute(12 * 60)
            planner.open()
        }
        awaitReady()
        compose.onNodeWithTag("week-period").assertTextContains(sunday.toString())
        compose.onNodeWithText("已选 2 / 2").assertExists()
        clickTag("week-exclusion-0")
        clickTag("week-exclusion-delete")
        assertTrue(CalendarPreferences(testPrefs).exclusions.isEmpty())
        assertTrue(runBlocking { sources.workSessions.listWorkSessions() }.isEmpty())
    }

    @Test
    fun inlineWeeklyPlannerRespectsEveningAvailabilityInCalendarShowcase() = runBlocking {
        val saturday = LocalDate.parse("2026-12-19")
        val now = saturday.atMinute(21 * 60 + 7)
        seedDesktopCalendarShowcase(sources, now)
        val before = sources.workSessions.listWorkSessions()
        val planner = CalendarWeeklyPlannerController(this, sources, AppGraph(sources).workSessionUseCases, preferences) { now }
        suspend fun awaitPreview() {
            kotlinx.coroutines.withTimeout(8000) {
                while (planner.calculating) kotlinx.coroutines.delay(10)
            }
            assertTrue(planner.current)
        }
        planner.open()
        awaitPreview()
        assertTrue(planner.navigatePeriod(saturday, 2))
        awaitPreview()
        assertTrue(planner.selected.size == 1 && planner.plan!!.proposed.isEmpty())
        val all = requireNotNull(planner.tasks)
        planner.toggleAll(all.map { it.id })
        planner.toggleAll(all.map { it.id })
        awaitPreview()
        assertTrue(planner.selected.size == 8)
        assertTrue(planner.plan!!.input.tasks.none { it.deadlineAt?.let { cutoff -> cutoff <= now } == true ||
            (it.deadlineDate ?: "9999") < saturday.toString() })
        planner.open()
        awaitPreview()
        assertTrue(planner.navigatePeriod(saturday, 2))
        awaitPreview()
        val form = planner.form
        planner.updateForm(form.copy(common = form.common.copy(end = "23:30")))
        awaitPreview()
        val slots = planner.plan!!.proposed
        assertTrue(slots.size == 2 && slots.all { it.startsAt > now && it.endsAt <= saturday.atMinute(23 * 60 + 30) })
        assertTrue(planner.navigatePeriod(saturday.plusDays(2), 7))
        awaitPreview()
        assertTrue(planner.selected.size == 4 && planner.plan!!.proposed.isNotEmpty())
        assertTrue(sources.workSessions.listWorkSessions() == before)
    }

    @Test
    fun inlineWeeklyPlannerIsIndependentOfCalendarAndKeepsLastValidWindow() {
        val monday = LocalDate.now(zone).with(java.time.DayOfWeek.MONDAY).plusWeeks(1)
        runBlocking {
            val tasks = AppGraph(sources).taskUseCases
            for ((index, title) in listOf("访谈整理", "交互原型", "测试报告", "答辩演练").withIndex()) {
                tasks.create(Task(title = title, estimatedMinutes = 135,
                    deadlineDate = monday.plusDays(index + 2L).toString()))
            }
        }
        val ids = runBlocking { sources.tasks.listTasks().sortedBy { it.deadlineDate }.map { it.id } }
        startApp()
        clickTag("nav-schedule")
        awaitText("整周安排")
        clickText("整周安排")
        awaitTag("week-start")
        chooseStart(monday)
        awaitReady()
        clickTag("schedule-prev-week")
        compose.onNodeWithTag("week-period").assertTextContains(monday.toString())
        compose.onNodeWithText("12 段 · 9小时").assertExists()
        clickTag("schedule-next-week")
        awaitTag("bar-draft-1")
        compose.onNodeWithTag("week-period").assertTextContains(monday.toString())
        captureScreenshot("07-week-multiple")
        for (pace in listOf("EARLY", "FOCUS", "EVEN")) {
            clickTag("pace-$pace")
            awaitReady()
            compose.onNodeWithText("12 段 · 9小时").assertExists()
            if (pace != "EVEN") captureScreenshot("07-week-${pace.lowercase()}")
        }
        clickTag("week-task-${ids[0]}")
        clickTag("week-task-${ids[1]}")
        awaitReady()
        compose.onNodeWithText("6 段 · 4小时30分").assertExists()
        compose.onNodeWithTag("week-end").performTextReplacement("23:00")
        compose.onNodeWithTag("week-start").performTextReplacement("18:00")
        compose.onNodeWithTag("week-start").performTextReplacement("19:30")
        awaitReady()
        compose.onAllNodes(hasText("19:30", substring = true) and hasClickAction() and !hasSetTextAction()).onFirst().assertIsDisplayed()
        captureScreenshot("08-week-evening")
        clickTag("week-days")
        clickTag("week-days-14")
        awaitReady()
        compose.onNodeWithTag("week-days").assertTextContains("14 天")
        clickTag("week-period")
        if (monday.plusDays(2).month != monday.month) clickTag("week-cal-next-month")
        clickTag("week-cal-day-${monday.plusDays(2)}")
        clickTag("week-days")
        clickTag("week-days-3")
        awaitReady()
        compose.onNodeWithText("3 段 · 2小时15分").assertExists()
        compose.onNodeWithText("已选 1 / 4").assertExists()
        compose.onNodeWithText("其他任务").assertDoesNotExist()
        clickTag("week-task-${ids.last()}")
        awaitReady()
        compose.onNodeWithText("已选 2 / 4").assertExists()
        captureScreenshot("08a-week-single-list", "weekly-panel")
        clickTag("week-review")
        clickTag("week-save")
        awaitText("完成并返回日程")
        val saved = runBlocking { sources.workSessions.listWorkSessions() }
        assertTrue(saved.size == 6 && saved.all { it.taskId in ids.drop(2) && !it.isLocked })
        val first = java.time.Instant.ofEpochMilli(saved.minOf { it.startsAt }).atZone(zone)
        assertTrue(first.hour == 19 && first.minute == 30)
    }

    @Test
    fun inlineWeeklyPlannerUsesOneListAndKeepsSavedSessionControlsMinimal() {
        val monday = LocalDate.now(zone).with(java.time.DayOfWeek.MONDAY).plusWeeks(1)
        val ids = runBlocking {
            val titles = listOf("整理软件工程用户访谈纪要", "复习动态规划与最短路专题",
                "梳理平铺视图滚动与大面板布局方案，补充窄窗口与键盘导航的交互细节", "绘制交互原型", "准备现场演示")
            val tasks = titles.mapIndexed { index, title ->
                sources.tasks.createTask(Task(newLocalId(), title,
                    deadlineDate = monday.plusDays(index.toLong()).toString(), estimatedMinutes = 45 + index * 15))
            }
            sources.tasks.createTask(Task(newLocalId(), "补交计网 Wireshark 抓包分析",
                deadlineDate = monday.minusDays(8).toString(), estimatedMinutes = 60))
            tasks.mapIndexed { index, task ->
                val from = monday.plusDays(index.toLong()).atTime(10, 30).atZone(zone).toInstant().toEpochMilli()
                val slot = WorkSession(newLocalId(), task.id, from, from + 30 * 60_000L, isLocked = index == 1)
                sources.workSessions.createWorkSession(slot)
                task.id to slot.id
            }
        }
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-next-week")
        clickTag("schedule-next-week")
        awaitTag("schedule-entry-${ids.first().second}")
        compose.onNodeWithText("仅我", substring = true).assertDoesNotExist()
        captureScreenshot("09-week-saved")
        clickText("整周安排")
        chooseStart(monday)
        awaitReady()
        val (task, session) = ids.first()
        compose.onNodeWithTag("week-task-$task").assertIsOn().assertIsDisplayed()
        compose.onNodeWithTag("bar-$session").assert(!hasText("已有", substring = true))
        compose.onNodeWithTag("week-task-list").performScrollToNode(hasTestTag("week-task-${ids[3].first}"))
        compose.onNodeWithTag("week-task-${ids[3].first}").performMouseInput { click() }
        awaitReady()
        compose.onNodeWithTag("week-task-${ids[3].first}").assertIsOff()
        captureScreenshot("10-week-task-list")
        captureScreenshot("10a-week-drawer", "weekly-panel")
        compose.onNodeWithTag("week-focus-$task").performMouseInput { click() }
        compose.onNodeWithTag("week-task-$task").assertIsOn()
        compose.onNodeWithText("已排 30分").assertDoesNotExist()
        compose.onNodeWithText("草案 15分").assertDoesNotExist()
        captureScreenshot("11-week-task-detail")
        clickTag("week-focus-$task")
        compose.onNodeWithText("已排 30分").assertDoesNotExist()
        val longTask = ids[2].first
        val longCard = compose.onNodeWithTag("week-focus-$longTask")
        val height = longCard.fetchSemanticsNode().size.height
        longCard.performMouseInput { click() }
        longCard.assertTextContains("补充窄窗口", substring = true)
        assertTrue(longCard.fetchSemanticsNode().size.height == height)
        captureScreenshot("12-week-long-title")
        captureScreenshot("12a-week-drawer-detail", "weekly-panel")
        compose.onNodeWithTag("week-task-$longTask").assertIsOn()
        clickTag("week-focus-$longTask")
        compose.onNodeWithText("已选 4 / 5").assertExists()
        compose.onNodeWithTag("week-task-list").performScrollToNode(hasTestTag("week-expired"))
        compose.onNodeWithTag("week-expired").assertHasNoClickAction()
        compose.onNodeWithTag("week-task-list").performScrollToNode(hasText("补交计网 Wireshark 抓包分析"))
        compose.onNodeWithText("补交计网 Wireshark 抓包分析").assertHasNoClickAction()
        captureScreenshot("13-expired", "weekly-panel")
        compose.onNodeWithText("其他任务").assertDoesNotExist()
        compose.onNodeWithText("排期任务").assertDoesNotExist()
        compose.onNodeWithTag("week-task-list").performScrollToIndex(0)
        clickTag("bar-$session")
        awaitTag("slot-start")
        compose.onNodeWithTag("week-lock").assertDoesNotExist()
        compose.onNodeWithTag("week-remove").assertDoesNotExist()
        clickText("关闭")
        clickTag("bar-${ids[1].second}")
        awaitTag("week-lock")
        clickTag("week-lock")
        clickText("退出")
        assertTrue(runBlocking { sources.workSessions.listWorkSessions() }.single { it.id == ids[1].second }.isLocked)
    }

    @Test
    fun inlineWeeklyPlannerBulkSelectionFollowsVisibleOrder() {
        val monday = LocalDate.now(zone).with(java.time.DayOfWeek.MONDAY).plusWeeks(1)
        val (first, last) = runBlocking {
            sources.tasks.createTask(Task(newLocalId(), "过期任务", deadlineDate = monday.minusDays(12).toString()))
            val later = (1..50).map { index ->
                sources.tasks.createTask(Task(newLocalId(), "后续任务 $index",
                    deadlineDate = monday.plusDays(7L + index).toString(), estimatedMinutes = 30))
            }
            val current = sources.tasks.createTask(Task(newLocalId(), "本周汇报",
                deadlineDate = monday.plusDays(3).toString(), estimatedMinutes = 45))
            current.id to later.last().id
        }
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-next-week")
        clickTag("schedule-next-week")
        clickText("整周安排")
        chooseStart(monday)
        awaitReady()
        compose.onNodeWithText("已选 1 / 51").assertExists()
        clickText("清空")
        clickText("选前 50 项")
        awaitReady()
        compose.onNodeWithText("已选 50 / 51").assertExists()
        compose.onNodeWithTag("week-task-$first").assertIsDisplayed().assertIsOn()
        compose.onNodeWithTag("week-task-list").performScrollToNode(hasTestTag("week-task-$last"))
        compose.onNodeWithTag("week-task-$last").assertIsOff().assertIsNotEnabled()
        clickText("退出")
        assertTrue(runBlocking { sources.workSessions.listWorkSessions() }.isEmpty())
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

        // 独立空间可见来源绑定入口，登录账号后才能展开。
        clickTag("titlebar-settings")
        awaitTag("settings-screen")
        captureScreenshot("10-settings-unified")
        awaitTag("settings-sources")
        compose.onNodeWithTag("settings-sources").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("来源绑定").assertIsDisplayed()
        captureScreenshot("09-sources-unified")
    }

    @Test
    fun scheduleEditorDurationInputSupportsManualDecimalAndUnitSwitch() {
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-drawer-new-task")
        // 点击日程抽屉新建任务，验证新的可复用时长输入 + 悬浮单位下拉支持小数小时换算为分钟
        clickTag("schedule-drawer-new-task")
        awaitTag("schedule-editor-title")
        compose.onNodeWithTag("schedule-editor-title").performTextInput("编写设计文档")
        awaitTag("schedule-editor-estimate")
        awaitTag("schedule-editor-estimate-unit")
        compose.onNodeWithTag("schedule-editor-estimate-unit").assertTextContains("分钟")
        clickTag("schedule-editor-estimate-unit")
        awaitTag("schedule-editor-estimate-unit-HOURS")
        clickTag("schedule-editor-estimate-unit-HOURS")
        compose.onNodeWithTag("schedule-editor-estimate-unit").assertTextContains("小时")
        compose.onNodeWithTag("schedule-editor-estimate").performTextReplacement("1.5")
        compose.waitForIdle()
        clickTag("schedule-editor-estimate-unit")
        awaitTag("schedule-editor-estimate-unit-MINUTES")
        clickTag("schedule-editor-estimate-unit-MINUTES")
        compose.onNodeWithTag("schedule-editor-estimate").assertTextContains("90")
        clickTag("schedule-editor-save")
        compose.waitUntil(5_000) {
            runBlocking { sources.tasks.listTasks().any { it.title == "编写设计文档" && it.estimatedMinutes == 90 } }
        }
    }

    @Test
    fun weeklyPlannerSupportsMinBlockAutoJumpBodyIncludeAndDraftDelete() {
        val nextMonday = LocalDate.now(zone).with(java.time.DayOfWeek.MONDAY).plusWeeks(1)
        val (taskA, taskB) = runBlocking {
            val a = sources.tasks.createTask(
                Task(newLocalId(), "主排期任务", estimatedMinutes = 90, deadlineDate = nextMonday.plusDays(1).toString()),
            )
            val b = sources.tasks.createTask(
                Task(newLocalId(), "后续待加入任务", estimatedMinutes = 45, deadlineDate = nextMonday.plusDays(10).toString()),
            )
            a to b
        }
        startApp()
        clickTag("nav-schedule")
        awaitText("整周安排")
        clickText("整周安排")
        awaitTag("week-min-length")
        chooseStart(nextMonday)
        awaitReady()

        // 1. 每段下限默认 25 分钟，位于每段上限和休息间隔之间，且校验下限不能大于上限
        compose.onNodeWithTag("week-min-length").assertTextContains("25")
        val maxBounds = compose.onNodeWithTag("week-length").fetchSemanticsNode().boundsInRoot
        val minBounds = compose.onNodeWithTag("week-min-length").fetchSemanticsNode().boundsInRoot
        val restBounds = compose.onNodeWithTag("week-rest").fetchSemanticsNode().boundsInRoot
        assertTrue(maxBounds.left < minBounds.left && minBounds.left < restBounds.left)

        compose.onNodeWithTag("week-min-length").performTextReplacement("60")
        compose.waitForIdle()
        compose.onNodeWithText("每段下限不能大于每段上限。").assertIsDisplayed()
        compose.onNodeWithTag("week-review").assertIsNotEnabled()
        compose.onNodeWithTag("week-min-length").performTextReplacement("25")
        awaitReady()
        compose.onNodeWithTag("week-review").assertIsEnabled()

        // 2. 点击未勾选任务主体直接纳入安排（不虚化），再次点击已勾选任务主体才聚焦
        compose.onNodeWithTag("week-task-${taskB.id}").assertIsOff()
        compose.onNodeWithTag("week-focus-${taskB.id}").performMouseInput { click() }
        awaitReady()
        compose.onNodeWithTag("week-task-${taskB.id}").assertIsOn()
        compose.onNodeWithText("3 段 · 2小时15分").assertExists()

        // 3. 切到下一周后点击已勾选任务主体，日历应自动跳回该任务所在周
        clickTag("schedule-next-week")
        compose.waitForIdle()
        compose.onNodeWithTag("bar-draft-1").assertDoesNotExist()
        compose.onNodeWithTag("week-focus-${taskA.id}").performMouseInput { click() }
        awaitTag("bar-draft-1")
        compose.onNodeWithTag("week-task-${taskA.id}").assertIsOn()
        // 取消聚焦
        compose.onNodeWithTag("week-focus-${taskA.id}").performMouseInput { click() }
        compose.waitForIdle()

        // 4. 删除草稿时段后更新统计与缺口，删除任务最后一段自动取消勾选，核对保存正常落库
        clickTag("bar-draft-1")
        awaitTag("slot-delete")
        clickTag("slot-delete")
        compose.waitForIdle()
        compose.onNodeWithTag("bar-draft-1").assertDoesNotExist()
        compose.onNodeWithText("2 段 · 1小时30分").assertExists()
        compose.onNodeWithText("还差 45分").assertExists()

        // 删除剩余全部两段，最后一段删除后对应任务自动取消勾选
        clickTag("bar-draft-2")
        awaitTag("slot-delete")
        clickTag("slot-delete")
        compose.waitForIdle()
        clickTag("bar-draft-3")
        awaitTag("slot-delete")
        clickTag("slot-delete")
        compose.waitForIdle()
        compose.onNodeWithTag("week-task-${taskA.id}").assertIsOff()
        compose.onNodeWithTag("week-task-${taskB.id}").assertIsOff()
        compose.onNodeWithTag("week-review").assertIsNotEnabled()

        // 重新纳入 taskB 并删完后改为仅保留 taskB 的一段并保存，验证端到端数据互通
        compose.onNodeWithTag("week-focus-${taskA.id}").performMouseInput { click() }
        awaitReady()
        compose.onNodeWithText("2 段 · 1小时30分").assertExists()
        clickTag("bar-draft-1")
        awaitTag("slot-delete")
        clickTag("slot-delete")
        compose.waitForIdle()
        compose.onNodeWithText("1 段 · 45分").assertExists()
        clickTag("week-review")
        awaitTag("week-save")
        clickTag("week-save")
        awaitText("完成并返回日程")
        val saved = runBlocking { sources.workSessions.listWorkSessions() }
        assertTrue(saved.size == 1 && saved.single().taskId == taskA.id)
        assertTrue((saved.single().endsAt - saved.single().startsAt) == 45 * 60_000L)
    }

    @Test
    fun weeklyPlannerAllowsManualSlotOverlapWithRedWarning() {
        val nextMonday = LocalDate.now(zone).with(java.time.DayOfWeek.MONDAY).plusWeeks(1)
        val task = runBlocking {
            sources.tasks.createTask(
                Task(newLocalId(), "允许重叠任务", estimatedMinutes = 90, deadlineDate = nextMonday.toString()),
            )
        }
        startApp()
        clickTag("nav-schedule")
        awaitText("整周安排")
        clickText("整周安排")
        awaitTag("week-days")
        chooseStart(nextMonday)
        awaitReady()
        clickTag("week-days")
        clickTag("week-days-1")
        awaitReady()
        awaitTag("bar-draft-1")
        awaitTag("bar-draft-2")

        clickTag("bar-draft-2")
        awaitTag("slot-start")
        val targetStart = compose.onNodeWithTag("slot-start").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        val targetEnd = compose.onNodeWithTag("slot-end").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        clickText("关闭")

        clickTag("bar-draft-1")
        awaitTag("slot-start")
        compose.onNodeWithTag("slot-start").performTextReplacement(targetStart)
        compose.onNodeWithTag("slot-end").performTextReplacement(targetEnd)
        compose.waitForIdle()
        compose.onNodeWithTag("slot-feedback").assertTextContains("时段重叠")
        compose.onNodeWithTag("slot-apply").assertIsEnabled()
        clickTag("slot-apply")
        compose.waitForIdle()

        compose.onNodeWithText("查看 · 时段重叠").assertIsDisplayed()
        compose.onNodeWithTag("week-review").assertIsEnabled()
        clickTag("week-review")
        awaitTag("week-save")
        compose.onAllNodesWithText("时段重叠").onFirst().assertIsDisplayed()
        compose.onNodeWithTag("week-save").assertIsEnabled()
        clickTag("week-save")
        awaitText("完成并返回日程")
        val saved = runBlocking { sources.workSessions.listWorkSessions() }
        assertTrue(saved.size == 2 && saved.all { it.taskId == task.id && it.overlapConfirmed })
    }

    @Test
    fun weeklyDraftShowsStageOnGridAndOpensRightSidebarAndSessionSidebarSupportsInlineSmartAdjustAndStages() {
        val nextMonday = LocalDate.now(zone).with(java.time.DayOfWeek.MONDAY).plusWeeks(1)
        val stageA = TaskStage(newLocalId(), "领域建模", 30, TaskStatus.TODO)
        val stageB = TaskStage(newLocalId(), "接口设计", 45, TaskStatus.TODO)
        val (task, savedSession) = runBlocking {
            val createdTask = sources.tasks.createTask(
                Task(
                    id = newLocalId(),
                    title = "架构与原型",
                    estimatedMinutes = 120,
                    deadlineDate = nextMonday.plusDays(2).toString(),
                    stages = listOf(stageA, stageB),
                ),
            )
            val from = nextMonday.atTime(15, 0).atZone(zone).toInstant().toEpochMilli()
            val session = sources.workSessions.createWorkSession(
                WorkSession(newLocalId(), createdTask.id, from, from + 45 * 60_000L)
                    .withMilestones(listOf(stageA.ref)),
            )
            createdTask to session
        }

        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-next-week")
        clickTag("schedule-next-week")

        // 1. 点击已确定个人工作时段：右侧边栏直接明确显示全部阶段（无需再点「调整阶段」），且「智能调整」原地替换日期与起止时间
        val entry = "schedule-entry-${savedSession.id}"
        awaitTag(entry)
        clickTag(entry)
        awaitTag("schedule-drawer-editor")
        awaitTag("schedule-session-stage-${stageA.id}")
        awaitTag("schedule-session-stage-${stageB.id}")
        compose.onNodeWithTag("schedule-session-stage-${stageA.id}").assertIsSelected()
        compose.onNodeWithTag("schedule-session-stage-${stageB.id}").assertIsNotSelected()
        compose.onNodeWithText("调整阶段").assertDoesNotExist()
        compose.onNodeWithText("查看空档").assertDoesNotExist()
        compose.onNodeWithText("智能调整").assertIsDisplayed()

        // 点击「智能调整」原地替换日期与起止时间，同时直接勾选 stageB 并保存
        clickTag("session-manage-edit")
        awaitTag("session-smart-adjust-panel")
        awaitTag("plan-choice-0")
        clickTag("schedule-session-stage-${stageB.id}")
        compose.onNodeWithTag("schedule-session-stage-${stageB.id}").assertIsSelected()
        clickTag("schedule-editor-save")
        awaitTag("schedule-drawer-task-list")

        val updatedSession = requireNotNull(runBlocking { sources.workSessions.findWorkSessionById(savedSession.id) })
        assertTrue(updatedSession.milestones == listOf(stageA.ref, stageB.ref))

        // 2. 打开整周安排：时间轴草案块直接显示分配阶段，点击草案在右侧边栏打开而非浮起弹窗
        clickText("整周安排")
        chooseStart(nextMonday)
        awaitReady()
        awaitTag("bar-draft-1")
        compose.onNode(
            hasTestTag("bar-draft-1") and (hasText("领域建模", substring = true) or hasText("接口设计", substring = true)),
        ).assertExists()
        clickTag("bar-draft-1")
        awaitTag("weekly-draft-sidebar")
        awaitTag("weekly-draft-stage-${stageA.id}")
        awaitTag("weekly-draft-stage-${stageB.id}")
        assertTrue(compose.onAllNodes(isPopup()).fetchSemanticsNodes().isEmpty())
        clickText("关闭")
        awaitTag("week-config-card")
    }
}

private class InlinePlannerTestOwner : LifecycleOwner, ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    override val viewModelStore = ViewModelStore()
}
