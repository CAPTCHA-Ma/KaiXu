package com.kaixu.desktop

import java.time.Instant
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.execSQL
import androidx.room.useWriterConnection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.kaixu.app.di.AppGraph
import com.kaixu.core.platform.LocalZone
import com.kaixu.core.session.SpaceContext
import com.kaixu.desktop.presentation.ui.scheduling.SessionManagementDialog
import com.kaixu.desktop.presentation.ui.scheduling.SessionConflictDialog
import com.kaixu.domain.model.scheduling.WorkSessionDeadlineWarning
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.repository.SessionSyncStatus
import com.kaixu.domain.repository.SessionField
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionSaveResult
import com.kaixu.domain.repository.SessionVersion
import com.kaixu.domain.repository.WorkSessionSync
import kotlinx.coroutines.flow.MutableStateFlow
import com.kaixu.domain.model.scheduling.FixedEventTarget
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.entity.TaskEntity
import com.kaixu.data.datasource.local.entity.WorkspaceEntity
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.entity.LOCAL_ACTOR_ID
import com.kaixu.data.datasource.local.entity.newLocalId
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.app.LocalResourceDirectory
import com.kaixu.desktop.presentation.ui.resources.LocalFileClipboard
import com.kaixu.desktop.presentation.ui.resources.LocalFilePicker
import com.kaixu.desktop.presentation.ui.scheduling.formatEventEditTime
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.scheduling.FocusMode
import com.kaixu.domain.model.scheduling.FocusSegment
import com.kaixu.domain.model.scheduling.FocusSession
import com.kaixu.domain.model.scheduling.FocusSessionStatus
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.workspaces.WorkspaceKind
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId

class WorkspaceOverviewScreenTest {
    @get:Rule val compose = createComposeRule()
    private var owner = OverviewTestOwner()
    private val visible = mutableStateOf(true)
    private val directory = Files.createTempDirectory("kaixu-overview-ui").toFile()
    private var database = openDesktopDatabase(directory.resolve("test.db"))
    private var sources = LocalDataSources(database)

    @After
    fun close() {
        stopApp()
        database.close()
        directory.deleteRecursively()
    }

    private fun stopApp() {
        compose.runOnUiThread {
            visible.value = false
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            owner.viewModelStore.clear()
        }
        compose.waitForIdle()
    }

    private fun click(text: String) {
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick) { it() }
    }

    private fun clickTag(tag: String, scroll: Boolean = false) {
        val node = compose.onNodeWithTag(tag)
        if (scroll) node.performScrollTo()
        node.performSemanticsAction(SemanticsActions.OnClick) { it() }
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitEnabled(text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitTagText(tag: String, text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag(tag) and hasText(text)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun detailScrollPosition(): Float =
        compose.onNodeWithTag("workspace-detail-scroll").fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun screenshot(name: String, node: SemanticsNodeInteraction = compose.onRoot()) {
        val image = node.captureToImage()
        val output = File("build/reports/workspaces/$name.png")
        output.parentFile.mkdirs()
        Image.makeFromBitmap(image.asSkiaBitmap()).use {
            output.writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
    }

    private lateinit var graph: AppGraph

    private fun startApp(picked: List<File> = emptyList(), pasted: List<File> = emptyList()) {
        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner,
                    LocalResourceDirectory provides directory.resolve("copies"),
                    LocalFilePicker provides { picked }, LocalFileClipboard provides { FileSelection(pasted) },
                ) {
                    Box(Modifier.fillMaxSize()) {
                        val currentGraph = androidx.compose.runtime.remember(sources) {
                            AppGraph(sources).also { graph = it }
                        }
                        DesktopApp(currentGraph, localDataSources = sources)
                    }
                }
            }
        }
    }

    private fun awaitEnabledTag(tag: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun executionShowsPrivateProgressAndFollowsThroughWithoutLosingTaskFilters() {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.now(zone)
        fun at(offset: Long, hour: Int, minute: Int = 0) =
            today.plusDays(offset).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        val project = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "用户研究与原型设计") }
        suspend fun task(title: String, estimate: Int?, due: Long?, complete: Boolean = false) =
            sources.tasks.createTask(Task(title = title, workspaceId = project.id, estimatedMinutes = estimate,
                deadlineDate = due?.let { today.plusDays(it).toString() },
                status = if (complete) TaskStatus.COMPLETED else TaskStatus.TODO,
                completedAt = if (complete) at(-1, 17) else null))
        suspend fun book(task: Task, start: Long, end: Long, note: String) =
            sources.workSessions.createWorkSession(WorkSession(newLocalId(), task.id, start, end, note = note))
        suspend fun focus(session: WorkSession, minutes: Long) {
            val end = session.startsAt + minutes * 60_000
            val log = sources.focus.createFocusSession(FocusSession(newLocalId(), session.id, session.startsAt,
                status = FocusSessionStatus.ENDED, endedAt = end))
            sources.focus.appendFocusSegment(FocusSegment(newLocalId(), log.id, newLocalId(),
                session.startsAt, end, FocusMode.FOREGROUND))
        }
        val (report, missed, third) = runBlocking {
            val report = task("整理访谈记录，提炼高频需求", 180, 2)
            val proposal = task("完成可用性测试方案", 90, 3)
            val prototype = task("制作交互原型与演示动线", 120, 5)
            val summary = task("整理评审意见", 45, 6)
            task("联系访谈对象", null, null)
            val closed = task("确定用户研究范围", 60, -1, true)
            task("完成问卷设计", 30, -2, true)
            val one = book(closed, at(-2, 10), at(-2, 11), "确定招募条件")
            val two = book(report, at(-1, 9), at(-1, 10), "核对第一轮访谈")
            focus(one, 42)
            focus(two, 50)
            listOf(one, two).forEach { sources.workSessions.updateWorkSession(it.copy(status = WorkSessionStatus.COMPLETED)) }
            val missed = book(report, at(-1, 16), at(-1, 16, 30), "标注核心引文")
            book(report, at(1, 9), at(1, 9, 45), "归纳共性需求")
            book(proposal, at(1, 10), at(1, 10, 30), "整理测试脚本")
            book(prototype, at(1, 14), at(1, 15), "串联关键页面")
            book(summary, at(3, 9), at(3, 9, 45), "确认优先级")
            book(proposal, at(4, 10), at(4, 10, 30), "收集反馈")
            sources.workSessions.createWorkSession(WorkSession(newLocalId(), report.id, at(1, 12), at(1, 13),
                ownerUserId = newLocalId(), note = "不应显示的个人备注"))
            Triple(report, missed, summary)
        }
        startApp()
        clickTag("nav-workspaces")
        awaitTag("workspace-card-${project.id}")
        clickTag("workspace-card-${project.id}")
        awaitTag("execution-panel")
        compose.onNodeWithTag("execution-panel").performScrollTo()
        compose.onNodeWithTag("execution-open-FOCUS").assertTextContains("1 小时 32 分")
        compose.onNodeWithTag("execution-open-WORKLOAD").assertTextContains("3 小时 15 分")
        compose.onNodeWithTag("execution-open-SESSIONS").assertTextContains("2 / 8 段")
        compose.onNodeWithTag("execution-open-WEEK").assertTextContains("3 小时 30 分")
        screenshot("execution-overview")
        screenshot("execution-panel", compose.onNodeWithTag("execution-panel"))
        clickTag("overview-status-COMPLETED", scroll = true)
        awaitTag("overview-deadline-ALL")
        compose.onNodeWithTag("overview-task-${report.id}").assertDoesNotExist()
        compose.onNodeWithTag("execution-open-WORKLOAD").assertTextContains("3 小时 15 分")
        clickTag("execution-details", scroll = true)
        awaitTag("execution-manage-${missed.id}")
        compose.onNodeWithTag("workspace-detail-scaffold").assertDoesNotExist()
        compose.onNodeWithTag("execution-sessions-REVIEW").assertIsSelected()
        compose.onNodeWithTag("execution-sessions-UPCOMING").assertTextContains("4")
        screenshot("execution-review", compose.onNodeWithTag("execution-dialog"))
        clickTag("execution-page-WEEK")
        clickTag("execution-day-${today.plusDays(1)}")
        compose.onNodeWithText("不应显示的个人备注").assertDoesNotExist()
        screenshot("execution-week", compose.onNodeWithTag("execution-dialog"))
        clickTag("execution-day-${today.plusDays(3)}")
        compose.onNodeWithTag("execution-dialog").assertExists()
        compose.onNode(hasText(third.title) and hasAnyAncestor(hasTestTag("execution-dialog"))).assertIsDisplayed()
        clickTag("execution-day-${today.plusDays(2)}")
        compose.onNodeWithTag("execution-empty").assertIsDisplayed()
        clickTag("execution-page-FOCUS")
        compose.onNodeWithTag("execution-headline").assertTextContains("1小时32分")
        screenshot("execution-focus", compose.onNodeWithTag("execution-dialog"))
        clickTag("execution-focus-${report.id}")
        compose.onNodeWithText("专注 50 分钟").assertIsDisplayed()
        screenshot("execution-focus-expanded", compose.onNodeWithTag("execution-dialog"))
        clickTag("execution-page-WEEK")
        compose.onNodeWithTag("execution-day-${today.plusDays(2)}").assertIsSelected()
        clickTag("execution-page-FOCUS")
        compose.onNodeWithText("专注 50 分钟").assertIsDisplayed()
        clickTag("execution-focus-${report.id}")
        compose.onNodeWithText("专注 50 分钟").assertDoesNotExist()
        compose.onNodeWithTag("execution-focus-${report.id}").assertIsDisplayed()
        clickTag("execution-page-WORKLOAD")
        compose.onNodeWithTag("execution-gap-${report.id}").assertTextContains("75")
        screenshot("execution-workload", compose.onNodeWithTag("execution-dialog"))
        clickTag("execution-plan-UNKNOWN")
        compose.onNode(hasText("联系访谈对象") and hasAnyAncestor(hasTestTag("execution-dialog"))).assertIsDisplayed()
        clickTag("execution-plan-COVERED")
        compose.onNodeWithTag("execution-gap-${third.id}").assertTextContains("已覆盖")
        clickTag("execution-page-SESSIONS")
        clickTag("execution-resolve-${missed.id}")
        awaitTag("session-complete-confirm")
        clickTag("session-action-back")
        gone("session-action-card")
        compose.onNodeWithTag("execution-resolve-${missed.id}").assertIsDisplayed()
        clickTag("execution-resolve-${missed.id}")
        awaitTag("session-complete-confirm")
        clickTag("session-complete-confirm")
        awaitTagText("execution-headline", "3 / 8 段")
        compose.onNodeWithTag("execution-manage-${missed.id}").assertDoesNotExist()
        clickTag("execution-page-WORKLOAD")
        compose.onNodeWithTag("execution-plan-COVERED").assertIsSelected()
        clickTag("execution-plan-GAP")
        compose.onNodeWithTag("execution-gap-${report.id}").assertTextContains("45")
        clickTag("execution-schedule-${report.id}")
        awaitTag("plan-duration")
        compose.onNodeWithTag("execution-dialog").assertDoesNotExist()
        compose.onNodeWithTag("plan-duration").assertTextContains("45")
        clickTag("plan-day-${today.plusDays(1)}")
        compose.onNodeWithTag("plan-start").performTextReplacement("1600")
        clickTag("plan-save")
        gone("plan-dialog")
        awaitTagText("execution-headline", "2 小时")
        compose.onNodeWithTag("execution-plan-GAP").assertTextContains("2")
        clickTag("execution-close")
        compose.onNodeWithTag("overview-status-COMPLETED").assertIsSelected()
        compose.onNodeWithTag("execution-open-WORKLOAD").assertTextContains("2 小时")
        assertEquals(TaskStatus.TODO, runBlocking { sources.tasks.findTaskById(report.id)?.status })
    }

    @Test
    fun executionChangingOnlyEstimateAndCancellingAnOvernightSessionUpdatesEveryEntry() {
        val zone = ZoneId.of("Asia/Shanghai")
        val first = LocalDate.now(zone).plusDays(1)
        val second = first.plusDays(1)
        val (space, task, session) = runBlocking {
            val space = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "作品集整理")
            val task = sources.tasks.createTask(Task(title = "整理原型并导出作品集", workspaceId = space.id,
                estimatedMinutes = 120, deadlineDate = second.toString()))
            val session = sources.workSessions.createWorkSession(WorkSession(newLocalId(), task.id,
                first.atTime(23, 40).atZone(zone).toInstant().toEpochMilli(),
                second.atTime(0, 40).atZone(zone).toInstant().toEpochMilli()))
            Triple(space, task, session)
        }
        startApp()
        clickTag("nav-workspaces")
        awaitTag("workspace-card-${space.id}")
        clickTag("workspace-card-${space.id}")
        awaitTagText("execution-details", "去补齐")
        clickTag("execution-details", scroll = true)
        compose.onNodeWithTag("execution-gap-${task.id}").assertTextContains("60")
        clickTag("execution-schedule-${task.id}")
        awaitTag("estimate-open")
        clickTag("estimate-open")
        clickTag("estimate-60")
        clickTag("estimate-apply")
        clickTag("estimate-only")
        clickTag("estimate-confirm-only")
        gone("plan-dialog")
        awaitTagText("execution-headline", "已覆盖")
        compose.onNodeWithTag("execution-gap-${task.id}").assertTextContains("已覆盖")
        clickTag("execution-close")
        awaitTagText("execution-details", "查看安排")
        compose.onNodeWithTag("execution-panel").performScrollTo()
        screenshot("execution-covered", compose.onNodeWithTag("execution-panel"))
        assertEquals(listOf(session), runBlocking { sources.workSessions.listWorkSessions() })
        clickTag("execution-details")
        compose.onNodeWithTag("execution-day-$first").assertIsSelected()
        compose.onNodeWithTag("execution-session-${session.id}").assertTextContains("23:40 – 24:00")
        clickTag("execution-day-$second")
        compose.onNodeWithTag("execution-session-${session.id}").assertTextContains("00:00 – 00:40")
        compose.onNodeWithTag("execution-session-${session.id}").assertTextContains("完整时段 1 小时", substring = true)
        screenshot("execution-overnight", compose.onNodeWithTag("execution-dialog"))
        clickTag("execution-manage-${session.id}")
        awaitTag("session-manage-cancel")
        clickTag("session-manage-cancel")
        clickTag("session-cancel-confirm")
        awaitTag("execution-empty")
        clickTag("execution-close")
        awaitTagText("execution-details", "去补齐")
        compose.onNodeWithTag("execution-open-WEEK").assertTextContains("未安排")
        compose.onNodeWithTag("execution-open-WORKLOAD").assertTextContains("1 小时")
        compose.onNodeWithTag("overview-task-${task.id}").assertTextContains("待排 60 分钟")
        screenshot("execution-after-cancel", compose.onNodeWithTag("execution-panel"))
        clickTag("execution-open-SESSIONS")
        compose.onNodeWithTag("execution-sessions-CANCELLED").assertIsSelected()
    }

    @Test
    fun executionRescheduleFromReviewRecomputesGapsAndAgendaForTheSameSession() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.now(zone).plusDays(1)
        fun at(hour: Int) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        val (space, task, session) = runBlocking {
            val project = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "需求评审")
            val task = sources.tasks.createTask(Task(title = "整理评审意见", workspaceId = project.id,
                estimatedMinutes = 90, deadlineAt = at(12)))
            val session = sources.workSessions.createWorkSession(WorkSession(newLocalId(), task.id,
                at(14), at(15), note = "补充访谈样本"))
            Triple(project, task, session)
        }
        startApp()
        clickTag("nav-workspaces")
        awaitTag("workspace-card-${space.id}")
        clickTag("workspace-card-${space.id}")
        awaitTagText("execution-open-WORKLOAD", "1 小时 30 分")
        clickTag("execution-details", scroll = true)
        clickTag("execution-resolve-${session.id}")
        awaitTag("plan-edit-summary")
        compose.onNodeWithTag("plan-start").performTextReplacement("0900")
        clickTag("plan-save")
        gone("plan-dialog")
        awaitTagText("execution-sessions-REVIEW", "0")
        compose.onNodeWithTag("execution-sessions-UPCOMING").assertTextContains("1")
        clickTag("execution-page-WEEK")
        compose.onNodeWithTag("execution-session-${session.id}").assertTextContains("09:00 – 10:00")
        clickTag("execution-page-WORKLOAD")
        compose.onNodeWithTag("execution-gap-${task.id}").assertTextContains("30")
        clickTag("execution-close")
        awaitTagText("execution-open-WORKLOAD", "30 分钟")
        compose.onNodeWithTag("execution-open-WEEK").assertTextContains("1 小时")
        val saved = runBlocking { sources.workSessions.listWorkSessions().single() }
        assertEquals(session.id, saved.id)
        assertEquals(session.note, saved.note)
        assertEquals(at(9), saved.startsAt)
    }

    @Test
    fun executionOverdueGapLinksToTaskInsteadOfSuggestingAnImpossibleSlot() {
        val yesterday = LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(1)
        val (space, task) = runBlocking {
            val project = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "产品设计")
            project to sources.tasks.createTask(Task(title = "提交设计图", workspaceId = project.id,
                estimatedMinutes = 90, deadlineDate = yesterday.toString()))
        }
        startApp()
        clickTag("nav-workspaces")
        awaitTag("workspace-card-${space.id}")
        clickTag("workspace-card-${space.id}")
        awaitTagText("execution-details", "查看工时")
        clickTag("execution-details", scroll = true)
        compose.onNodeWithTag("execution-schedule-${task.id}").assertDoesNotExist()
        clickTag("execution-deadline-${task.id}")
        awaitTagText("record-title", task.title)
        assertTrue(runBlocking { sources.workSessions.listWorkSessions() }.isEmpty())
    }

    @Test
    fun executionArchivedWorkspaceAllowsInspectionButNoChanges() {
        val (space, task, session) = runBlocking {
            val space = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "已结题项目")
            val task = sources.tasks.createTask(Task(title = "交接资料", workspaceId = space.id, estimatedMinutes = 90))
            val session = sources.workSessions.createWorkSession(WorkSession(newLocalId(), task.id, 60_000L, 180_000L))
            sources.workspaces.archiveWorkspace(space.id)
            Triple(space, task, session)
        }
        startApp()
        clickTag("nav-workspaces")
        awaitEnabled("已归档 (1)")
        clickTag("workspace-status-ARCHIVED")
        awaitTag("workspace-card-${space.id}")
        clickTag("workspace-card-${space.id}")
        awaitTag("execution-panel")
        clickTag("execution-open-WORKLOAD", scroll = true)
        compose.onNodeWithTag("execution-task-${task.id}").assertIsDisplayed()
        compose.onNodeWithTag("execution-schedule-${task.id}").assertDoesNotExist()
        clickTag("execution-page-SESSIONS")
        compose.onNodeWithTag("execution-session-${session.id}").assertIsDisplayed()
        compose.onNodeWithTag("execution-manage-${session.id}").assertDoesNotExist()
    }

    @Test
    fun workspaceSchedulesSuggestedTimeOnlyAfterSaveAndKeepsTaskAndFilter() {
        val (space, task) = runBlocking {
            val project = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "用户研究与需求分析")
            val zone = ZoneId.of("Asia/Shanghai")
            val today = LocalDate.now(zone)
            fun at(hour: Int, minute: Int = 0) = today.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "需求分析课", at(9), at(10, 30)))
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "小组例会", at(13), at(14)))
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "访谈回访", at(17), at(18)))
            val task = sources.tasks.createTask(Task(title = "整理访谈，提炼用户需求", workspaceId = project.id,
                estimatedMinutes = 45, deadlineDate = today.plusDays(2).toString()))
            sources.workSessions.createWorkSession(WorkSession(
                newLocalId(), task.id, 1L, 60_001L, ownerUserId = newLocalId(),
            ))
            project to task
        }
        startApp()
        clickTag("nav-workspaces")
        awaitTag("workspace-card-${space.id}")
        clickTag("workspace-card-${space.id}")
        awaitTag("overview-status-TODO")
        clickTag("overview-status-TODO")
        val action = "overview-plan-${task.id}"
        awaitTag(action)
        compose.onNodeWithTag("overview-task-${task.id}").assertTextContains("未排期")
        clickTag(action, scroll = true)
        awaitTag("plan-choice-0")
        compose.onNodeWithTag("plan-choice-0").assertIsSelected()
        compose.onNodeWithTag("plan-start").performTextReplacement("0900")
        compose.onNodeWithTag("plan-timeline").performMouseInput { click(center) }
        compose.onNodeWithTag("plan-start").assertTextContains("15:00", substring = true)
        compose.onNodeWithTag("plan-end").assertTextContains("15:45", substring = true)
        compose.onNodeWithTag("plan-note").performTextReplacement("这条会被放弃")
        clickTag("plan-dismiss")
        clickTag("plan-discard")
        assertTrue(runBlocking { sources.workSessions.listWorkSessionsByOwnerAndTask(LOCAL_ACTOR_ID, task.id) }.isEmpty())

        clickTag(action)
        awaitTag("plan-choice-0")
        clickTag("plan-choice-0")
        screenshot("plan-time", compose.onNodeWithTag("plan-dialog"))
        clickTag("plan-save")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("overview-task-${task.id}") and hasText("已排 1 段", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        val saved = runBlocking { sources.workSessions.listWorkSessionsByOwnerAndTask(LOCAL_ACTOR_ID, task.id).single() }
        assertEquals(45 * 60_000L, saved.endsAt - saved.startsAt)
        assertTrue(runBlocking { sources.fixedEvents.listEvents() }.none { saved.startsAt < it.endsAt && it.startsAt < saved.endsAt })
        assertEquals(listOf(saved), runBlocking {
            val ids = (1..1_000).mapTo(linkedSetOf()) { "other-$it" } + task.id
            sources.workSessions.listWorkSessionsByOwnerAndTasks(LOCAL_ACTOR_ID, ids)
        })
        assertEquals(task, runBlocking { sources.tasks.findTaskById(task.id) })
        compose.onNodeWithTag("overview-status-TODO").assertIsSelected()
        awaitTag("overview-session-${saved.id}")
        compose.onNodeWithTag("overview-session-${saved.id}").performScrollTo()
        screenshot("planned-task")
        clickTag("overview-session-${saved.id}")
        awaitTag("session-open-task")
        compose.onNodeWithTag("record-title").assertTextEquals(task.title)
        clickTag("record-back")
        awaitTag(action)
        clickTag(action)
        awaitTag("plan-duration")
        compose.onNodeWithTag("plan-duration").performTextReplacement("30")
        clickTag("plan-choice-0")
        clickTag("plan-save")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("overview-task-${task.id}") and hasText("已排 2 段", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        val planned = runBlocking { sources.workSessions.listWorkSessionsByOwnerAndTask(LOCAL_ACTOR_ID, task.id) }
        val second = planned.single { it.id != saved.id }
        assertEquals(30 * 60_000L, second.endsAt - second.startsAt)
        assertTrue(second.startsAt >= saved.endsAt || second.endsAt <= saved.startsAt)
        stopApp()
        database.close()
        database = openDesktopDatabase(directory.resolve("test.db"))
        sources = LocalDataSources(database)
        assertEquals(planned, runBlocking { sources.workSessions.listWorkSessionsByOwnerAndTask(LOCAL_ACTOR_ID, task.id) })
    }

    private fun openPlanner(title: String, minutes: Int, date: LocalDate, deadlineAt: Long? = null): Task {
        val (space, task) = runBlocking {
            val space = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "用户研究与需求分析")
            space to sources.tasks.createTask(Task(title = title, workspaceId = space.id,
                estimatedMinutes = minutes, deadlineAt = deadlineAt,
                deadlineDate = if (deadlineAt == null) date.plusDays(3).toString() else null))
        }
        startApp()
        clickTag("nav-workspaces")
        awaitTag("workspace-card-${space.id}")
        clickTag("workspace-card-${space.id}")
        awaitTag("overview-plan-${task.id}")
        clickTag("overview-plan-${task.id}", scroll = true)
        awaitTag("plan-start")
        clickTag("plan-day-$date")
        return task
    }

    @Test
    fun batchSplitsAroundMeetingsPreservesNotesAndCommitsAllPartsTogether() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.now(zone).plusDays(1)
        fun at(hour: Int, minute: Int) = day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        runBlocking {
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "研究例会", at(9, 50), at(10, 30)))
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "午间课程", at(12, 10), at(13, 30)))
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "导师答疑", at(16, 0), at(17, 0)))
        }
        val task = openPlanner("整理用户访谈，提炼核心需求", 135, day)
        compose.onNodeWithTag("plan-start").performTextReplacement("0900")
        compose.onNodeWithTag("plan-note").performTextReplacement("整理录音与逐字稿")
        clickTag("plan-split")
        awaitTag("plan-split-limit")
        clickTag("plan-split-from-true")
        compose.onNodeWithTag("plan-split-from-true").assertIsSelected()
        clickTag("plan-split-from-false")
        compose.onNodeWithTag("plan-split-limit").performTextReplacement("0")
        compose.onNodeWithTag("plan-split-apply").assertIsNotEnabled()
        compose.onNodeWithTag("plan-split-limit").performTextReplacement("45")
        awaitTag("plan-preview-2")
        screenshot("plan-split", compose.onNodeWithTag("plan-studio"))
        clickTag("plan-split-apply")
        awaitTag("plan-part-2")
        compose.onNodeWithTag("plan-total").assertTextContains("135 分钟")
        clickTag("plan-part-1")
        compose.onNodeWithTag("plan-start").assertTextContains("10:30")
        compose.onNodeWithTag("plan-note").performTextReplacement("归纳高频问题")
        clickTag("plan-part-2")
        compose.onNodeWithTag("plan-note").performTextReplacement("提炼需求并标注优先级")
        clickTag("plan-part-1")
        screenshot("plan-batch", compose.onNodeWithTag("plan-dialog"))
        clickTag("plan-remove-1")
        compose.onNodeWithTag("plan-total").assertTextContains("90 分钟")
        clickTag("plan-undo")
        compose.onNodeWithTag("plan-note").assertTextContains("归纳高频问题")
        compose.onNodeWithTag("plan-duration").performTextReplacement("37")
        compose.onNodeWithTag("plan-end").assertTextContains("11:07")
        compose.onNodeWithTag("plan-total").assertTextContains("127 分钟")
        compose.onNodeWithTag("plan-budget").assertTextContains("还可安排 8 分钟")
        screenshot("plan-adjusted", compose.onNodeWithTag("plan-dialog"))
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
        clickTag("plan-save")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("overview-task-${task.id}") and hasText("已排 3 段", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        val saved = runBlocking { sources.workSessions.listWorkSessionsByOwnerAndTask(LOCAL_ACTOR_ID, task.id) }
        assertEquals(listOf(at(9, 0), at(10, 30), at(11, 25)), saved.map { it.startsAt })
        assertEquals(listOf(45L, 37L, 45L), saved.map { (it.endsAt - it.startsAt) / 60_000L })
        assertEquals(listOf("整理录音与逐字稿", "归纳高频问题", "提炼需求并标注优先级"), saved.map { it.note })
        compose.onNodeWithTag("overview-session-${saved.last().id}").performScrollTo()
        screenshot("planned-batch")
        clickTag("overview-plan-${task.id}", scroll = true)
        awaitTag("plan-duration")
        compose.onNodeWithTag("plan-duration").assertTextContains("8")
        clickTag("plan-dismiss")
        clickTag("nav-schedule")
        awaitTag("schedule-mode-day")
        clickTag("schedule-mode-day")
        if (day.dayOfWeek.value == 1) clickTag("schedule-next-week")
        awaitTag("schedule-quick-day-$day")
        clickTag("schedule-quick-day-$day")
        saved.forEach { awaitTag("schedule-entry-${it.id}") }
        compose.onNodeWithTag("schedule-entry-${saved[1].id}").assertIsDisplayed()
            .assertTextContains("10:30–11:07", substring = true).assertTextContains("仅我", substring = true)
        screenshot("plan-in-calendar")
        stopApp()
        database.close()
        database = openDesktopDatabase(directory.resolve("test.db"))
        sources = LocalDataSources(database)
        assertEquals(saved, runBlocking { sources.workSessions.listWorkSessionsByOwnerAndTask(LOCAL_ACTOR_ID, task.id) })
    }

    @Test
    fun smartDistributesAcrossDaysFiltersPreviewAndRestoresTheOriginalDraft() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.now(zone).plusDays(1)
        fun at(h: Int, m: Int) = day.plusDays(1).atTime(h, m).atZone(zone).toInstant().toEpochMilli()
        runBlocking {
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "校外调研", at(8, 35), at(22, 0)))
        }
        val task = openPlanner("整理访谈记录，完成用户研究报告", 285, day)
        compose.onNodeWithTag("plan-start").performTextReplacement("0900")
        compose.onNodeWithTag("plan-note").performTextReplacement("先核对录音和问卷")
        clickTag("plan-split")
        compose.onNodeWithTag("plan-dialog").assertDoesNotExist()
        clickTag("plan-pace-BALANCED")
        clickTag("plan-preset-60")
        compose.onNodeWithTag("plan-allocated").assertTextContains("285 分钟")
        val limited = "plan-load-${day.plusDays(1)}"
        compose.onNodeWithTag(limited).assertContentDescriptionContains("${day.plusDays(1)}，35 分钟")
        compose.onNodeWithTag("plan-preview-6").assertIsDisplayed()
        screenshot("smart-balanced", compose.onNodeWithTag("plan-studio"))
        clickTag(limited)
        compose.onNodeWithTag(limited).assertIsSelected()
        compose.onNodeWithTag("plan-preview-1").assertDoesNotExist()
        clickTag("plan-show-all")
        clickTag("plan-split-apply")
        awaitTag("plan-part-1")
        compose.onNodeWithTag("plan-studio").assertDoesNotExist()
        compose.onNodeWithTag("plan-note").assertTextContains("先核对录音和问卷")
        compose.onNodeWithTag("plan-total").assertTextContains("285 分钟")
        clickTag("plan-undo")
        compose.onNodeWithTag("plan-part-1").assertDoesNotExist()
        compose.onNodeWithTag("plan-start").assertTextContains("09:00")
        compose.onNodeWithTag("plan-duration").assertTextContains("285")
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
        clickTag("plan-split")
        clickTag("plan-pace-BALANCED")
        clickTag("plan-split-apply")
        clickTag("plan-save")
        gone("plan-dialog")
        val saved = runBlocking { sources.workSessions.listWorkSessionsByOwnerAndTask(LOCAL_ACTOR_ID, task.id) }
        assertEquals(285L, saved.sumOf { (it.endsAt - it.startsAt) / 60_000L })
        assertEquals(4, saved.map { formatEventEditTime(it.startsAt).take(10) }.distinct().size)
        assertEquals(1, saved.count { it.note != null })
    }

    @Test
    fun smartFillAppendsOnlyMissingMinutesAndKeepsManualWork() {
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1)
        val task = openPlanner("完成可用性测试与复盘", 180, day)
        compose.onNodeWithTag("plan-start").performTextReplacement("0900")
        compose.onNodeWithTag("plan-duration").performTextReplacement("45")
        compose.onNodeWithTag("plan-note").performTextReplacement("先整理测试记录")
        compose.onNodeWithTag("plan-budget").assertTextContains("还可安排 135 分钟")
        screenshot("smart-remaining", compose.onNodeWithTag("plan-dialog"))
        clickTag("plan-fill")
        compose.onNodeWithTag("plan-allocated").assertTextContains("135 分钟")
        compose.onNodeWithTag("plan-projection").assertTextContains("180 / 180")
        compose.onNodeWithText("保留").assertIsDisplayed()
        screenshot("smart-fill", compose.onNodeWithTag("plan-studio"))
        clickTag("plan-split-back")
        compose.onNodeWithTag("plan-total").assertTextContains("45 分钟")
        clickTag("plan-fill")
        clickTag("plan-split-apply")
        compose.onNodeWithTag("plan-total").assertTextContains("180 分钟")
        compose.onNodeWithTag("plan-fill").assertDoesNotExist()
        clickTag("plan-undo")
        compose.onNodeWithTag("plan-note").assertTextContains("先整理测试记录")
        clickTag("plan-fill")
        clickTag("plan-split-apply")
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
        clickTag("plan-save")
        gone("plan-dialog")
        val saved = runBlocking { sources.workSessions.listWorkSessionsByOwnerAndTask(LOCAL_ACTOR_ID, task.id) }
        assertEquals(4, saved.size)
        assertEquals("先整理测试记录", saved.first().note)
        assertEquals("$day 09:00", formatEventEditTime(saved.first().startsAt))
        assertEquals("$day 09:55", formatEventEditTime(saved[1].startsAt))
        assertTrue(saved.drop(1).all { it.note == null })
    }

    @Test
    fun smartShortfallCanBeRecoveredOrExplicitlyAppliedWithoutSavingTheRemainder() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.now(zone).plusDays(1)
        val deadline = day.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val task = openPlanner("提交研究报告与演示文稿", 180, day, deadline)
        compose.onNodeWithTag("plan-start").performTextReplacement("0800")
        compose.onNodeWithTag("plan-duration").performTextReplacement("180")
        clickTag("plan-split")
        compose.onNodeWithTag("plan-shortage").assertTextContains("截止前还差 80 分钟")
        compose.onNodeWithTag("plan-split-apply").assertTextContains("先安排 100 分钟")
        screenshot("smart-shortage", compose.onNodeWithTag("plan-studio"))
        clickTag("plan-recover")
        compose.onNodeWithTag("plan-allocated").assertTextContains("180 分钟")
        compose.onNodeWithTag("plan-improvement").assertTextContains("缺口 80 → 0 分钟", substring = true)
        screenshot("smart-recovered", compose.onNodeWithTag("plan-studio"))
        clickTag("plan-recover-undo")
        compose.onNodeWithTag("plan-shortage").assertTextContains("截止前还差 80 分钟")
        clickTag("plan-split-back")
        clickTag("plan-split")
        clickTag("plan-split-apply")
        compose.onNodeWithTag("plan-total").assertTextContains("100 分钟")
        compose.onNodeWithTag("plan-budget").assertTextContains("还可安排 80 分钟")
        clickTag("plan-undo")
        compose.onNodeWithTag("plan-duration").assertTextContains("180")
        clickTag("plan-split")
        clickTag("plan-split-apply")
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
        clickTag("plan-save")
        gone("plan-dialog")
        awaitTagText("overview-task-${task.id}", "待排 80 分钟")
        compose.onNodeWithTag("overview-task-${task.id}").performScrollTo()
        screenshot("smart-resume")
        clickTag("overview-plan-${task.id}", scroll = true)
        awaitTag("plan-duration")
        compose.onNodeWithTag("plan-duration").assertTextContains("80")
        val saved = runBlocking { sources.workSessions.listWorkSessionsByOwnerAndTask(LOCAL_ACTOR_ID, task.id) }
        assertEquals(100L, saved.sumOf { (it.endsAt - it.startsAt) / 60_000 })
        assertEquals(deadline, saved.last().endsAt)
    }

    @Test
    fun smartEstimateCanBeRevisedUndoneFilledAndPersistedWithThePlan() {
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1)
        val task = openPlanner("完成访谈整理与原型评审", 90, day)
        fun estimate() = runBlocking { sources.tasks.findTaskById(task.id)?.estimatedMinutes }
        compose.onNodeWithTag("plan-start").performTextReplacement("0900")
        compose.onNodeWithTag("plan-note").performTextReplacement("先核对访谈原文")
        clickTag("estimate-open")
        clickTag("estimate-180")
        compose.onNodeWithTag("estimate-impact").assertTextContains("还需安排 90 分钟")
        screenshot("smart-estimate", compose.onNodeWithTag("estimate-editor").onParent().onParent())
        clickTag("estimate-apply")
        compose.onNodeWithTag("estimate-value").assertTextContains("180 分钟")
        compose.onNodeWithTag("plan-duration").assertTextContains("90")
        assertEquals(90, estimate())
        clickTag("plan-undo")
        compose.onNodeWithTag("estimate-value").assertTextContains("90 分钟")
        clickTag("estimate-open")
        clickTag("estimate-30")
        compose.onNodeWithTag("estimate-impact").assertTextContains("超出预估 60 分钟")
        clickTag("estimate-resize")
        compose.onNodeWithTag("estimate-impact").assertTextContains("已覆盖全部预估")
        clickTag("estimate-apply")
        compose.onNodeWithTag("plan-end").assertTextContains("09:30")
        clickTag("plan-undo")
        compose.onNodeWithTag("plan-end").assertTextContains("10:30")
        clickTag("estimate-open")
        compose.onNodeWithTag("estimate-input").performTextReplacement("0")
        compose.onNodeWithTag("estimate-apply").assertIsNotEnabled()
        compose.onNodeWithTag("estimate-input").performTextReplacement("175")
        clickTag("estimate-apply")
        clickTag("plan-fill")
        compose.onNodeWithTag("plan-allocated").assertTextContains("85 分钟")
        compose.onNodeWithTag("plan-hours-end").performTextReplacement("0800")
        compose.onNodeWithTag("plan-split-apply").assertIsNotEnabled()
        compose.onNodeWithTag("plan-hours-end").performTextReplacement("1700")
        clickTag("plan-split-apply")
        compose.onNodeWithTag("plan-total").assertTextContains("175 分钟")
        clickTag("estimate-open")
        clickTag("estimate-60")
        clickTag("estimate-resize")
        compose.onNodeWithTag("estimate-trim").assertTextContains("移除 2 段", substring = true)
        screenshot("smart-trim", compose.onNodeWithTag("estimate-editor").onParent().onParent())
        clickTag("estimate-apply")
        compose.onNodeWithTag("plan-total").assertTextContains("60 分钟")
        compose.onNodeWithTag("plan-note").assertTextContains("先核对访谈原文")
        compose.onNodeWithTag("plan-end").assertTextContains("10:00")
        clickTag("plan-undo")
        compose.onNodeWithTag("estimate-value").assertTextContains("175 分钟")
        compose.onNodeWithTag("plan-total").assertTextContains("175 分钟")
        assertEquals(90, estimate())
        clickTag("plan-save")
        gone("plan-dialog")
        awaitTagText("overview-task-${task.id}", "已排满")
        stopApp()
        database.close()
        database = openDesktopDatabase(directory.resolve("test.db"))
        sources = LocalDataSources(database)
        assertEquals(175, estimate())
        val saved = runBlocking { sources.workSessions.listWorkSessionsByOwnerAndTask(LOCAL_ACTOR_ID, task.id) }
        assertEquals(175L, saved.sumOf { (it.endsAt - it.startsAt) / 60_000L })
        assertEquals("先核对访谈原文", saved.first().note)
    }

    @Test
    fun smartEstimateOnlyLeavesSessionsAloneAndReopeningUsesTheNewValue() {
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1)
        val task = openPlanner("排练报告", 90, day)
        clickTag("estimate-open")
        clickTag("estimate-clear")
        clickTag("estimate-apply")
        compose.onNodeWithTag("plan-fill").assertDoesNotExist()
        clickTag("estimate-only")
        clickTag("estimate-confirm-only")
        gone("plan-dialog")
        assertEquals(null, runBlocking { sources.tasks.findTaskById(task.id)?.estimatedMinutes })
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
        clickTag("overview-plan-${task.id}", scroll = true)
        awaitTag("estimate-value")
        compose.onNodeWithTag("estimate-value").assertTextContains("未设置")
        clickTag("estimate-open")
        clickTag("estimate-120")
        clickTag("estimate-apply")
        clickTag("plan-dismiss")
        clickTag("plan-discard")
        assertEquals(null, runBlocking { sources.tasks.findTaskById(task.id)?.estimatedMinutes })
    }

    @Test
    fun changedConflictCanJumpToSecondDraftWithoutLosingNotes() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.now(zone).plusDays(1)
        fun at(hour: Int, minute: Int) = day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        val meeting = runBlocking {
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "小组讨论", at(14, 30), at(15, 10)))
        }
        val task = openPlanner("整理访谈，提交研究提纲", 120, day, at(15, 30))
        compose.onNodeWithTag("plan-start").performTextReplacement("1400")
        compose.onNodeWithTag("plan-duration").performTextReplacement("60")
        clickTag("plan-add")
        awaitTag("plan-part-1")
        compose.onNodeWithTag("plan-day-$day").assertIsSelected()
        compose.onNodeWithTag("plan-start").performTextReplacement("1500")
        compose.onNodeWithTag("plan-duration").performTextReplacement("60")
        compose.onNodeWithTag("plan-note").performTextReplacement("补齐关键引文")
        clickTag("plan-save")
        awaitTag("record-conflict-confirm")
        compose.onNodeWithText("小组讨论").assertExists()
        runBlocking { assertTrue(sources.fixedEvents.updateEvent(meeting.copy(title = "项目中期评审"))) }
        clickTag("record-conflict-confirm")
        awaitTagText("record-conflict-confirm", "重新确认 2 段")
        compose.onNodeWithText("项目中期评审").assertExists()
        compose.onNodeWithText("晚于关联任务截止").assertExists()
        screenshot("review-changed", compose.onNodeWithTag("session-review"))
        clickTag("review-edit-1")
        awaitTag("plan-part-1")
        compose.onNodeWithTag("plan-part-1").assertIsSelected()
        compose.onNodeWithTag("plan-note").assertTextContains("补齐关键引文")
        compose.onNodeWithTag("plan-start").performTextReplacement("13:00")
        screenshot("review-corrected", compose.onNodeWithTag("plan-dialog"))
        clickTag("plan-save")
        awaitTag("record-conflict-confirm")
        compose.onNodeWithText("晚于关联任务截止").assertDoesNotExist()
        compose.onNodeWithTag("review-edit-1").assertDoesNotExist()
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
        clickTag("record-conflict-confirm")
        awaitTag("overview-plan-${task.id}")
        val saved = runBlocking { sources.workSessions.listWorkSessions() }
        assertEquals(2, saved.size)
        assertEquals(at(14, 0), saved.single { it.overlapConfirmed }.startsAt)
        assertEquals("补齐关键引文", saved.single { it.startsAt == at(13, 0) }.note)
    }

    @Test
    fun refreshAfterNewMeetingRechecksAvailabilityWithoutMovingDraft() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.now(zone).plusDays(1)
        fun at(hour: Int) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        openPlanner("准备用户访谈", 60, day)
        compose.onNodeWithTag("plan-start").performTextReplacement("0900")
        compose.onNodeWithTag("plan-note").performTextReplacement("先确认提纲")
        runBlocking { graph.fixedEventUseCases.create(FixedEventDraft("项目例会", at(9), at(10))) }
        awaitTag("plan-refresh")
        clickTag("plan-refresh")
        awaitTagText("plan-summary", "与已有日程重叠")
        compose.onNodeWithTag("plan-refresh").assertDoesNotExist()
        compose.onNodeWithTag("plan-start").assertTextContains("09:00")
        compose.onNodeWithTag("plan-note").assertTextContains("先确认提纲")
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
    }

    @Test
    fun concurrentEstimateChangeKeepsDraftAndRequiresExplicitChoiceBeforeRetry() {
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1)
        val task = openPlanner("梳理访谈结果", 90, day)
        compose.onNodeWithTag("plan-start").performTextReplacement("0900")
        compose.onNodeWithTag("plan-note").performTextReplacement("核对原始录音")
        clickTag("estimate-open")
        clickTag("estimate-180")
        clickTag("estimate-apply")
        runBlocking { assertTrue(sources.tasks.updateTask(task.copy(estimatedMinutes = 120))) }
        clickTag("plan-save")
        awaitTag("estimate-use-latest")
        screenshot("review-estimate", compose.onNodeWithTag("estimate-review"))
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
        clickTag("estimate-keep-draft")
        awaitTag("plan-start")
        compose.onNodeWithTag("estimate-value").assertTextContains("180 分钟")
        assertEquals(120, runBlocking { sources.tasks.findTaskById(task.id)?.estimatedMinutes })
        runBlocking { assertTrue(sources.tasks.updateTask(task.copy(estimatedMinutes = 150))) }
        clickTag("plan-save")
        awaitTag("estimate-use-latest")
        clickTag("estimate-use-latest")
        awaitTag("plan-start")
        compose.onNodeWithTag("estimate-value").assertTextContains("150 分钟")
        compose.onNodeWithTag("plan-undo").assertDoesNotExist()
        compose.onNodeWithTag("plan-start").assertTextContains("09:00")
        compose.onNodeWithTag("plan-note").assertTextContains("核对原始录音")
        clickTag("plan-save")
        awaitTag("overview-plan-${task.id}")
        assertEquals(150, runBlocking { sources.tasks.findTaskById(task.id)?.estimatedMinutes })
        assertEquals("核对原始录音", runBlocking { sources.workSessions.listWorkSessions().single().note })
    }

    @Test
    fun batchOverlapCanBeCorrectedWithoutPartialWritesAndCancellationDiscardsAll() {
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1)
        val task = openPlanner("阅读案例", 60, day)
        compose.onNodeWithTag("plan-start").performTextReplacement("1400")
        compose.onNodeWithTag("plan-duration").performTextReplacement("37")
        clickTag("plan-add")
        awaitTag("plan-part-1")
        compose.onNodeWithTag("plan-duration").assertTextContains("23")
        compose.onNodeWithTag("plan-start").performTextReplacement("1415")
        clickTag("plan-save")
        awaitTag("record-conflict-confirm")
        compose.onNodeWithText("新排时段重叠").assertExists()
        compose.onNodeWithText("第 1、2 段", substring = true).assertExists()
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
        compose.onNodeWithText("返回微调").performClick()
        awaitTag("plan-part-0")
        clickTag("plan-part-1")
        compose.onNodeWithTag("plan-end").performTextReplacement("13:00")
        clickTag("plan-part-0")
        clickTag("plan-save")
        awaitTag("plan-error")
        compose.onNodeWithTag("plan-error").assertTextContains("第 2 段", substring = true)
        compose.onNodeWithTag("plan-part-1").assertIsSelected()
        clickTag("plan-dismiss")
        clickTag("plan-discard")
        awaitTag("overview-plan-${task.id}")
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
    }

    @Test
    fun batchUsesDragMonthPickerAndOvernightWithoutTypingDates() {
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1)
        val task = openPlanner("跨日排期", 0, day)
        // 默认草稿会随当前时间变化。先让它落在晚间窗口外，验证切换偏好后的首个空档。
        val start = compose.onNodeWithTag("plan-start")
        start.performTextReplacement("0900")
        compose.onNodeWithTag("plan-more").assertIsEnabled()
        clickTag("plan-more")
        clickTag("plan-period-EVENING")
        val firstChoice = compose.onNodeWithTag("plan-choice-0")
        firstChoice.assertTextContains("18:00", substring = true).assertIsNotSelected()
        // 已选时段完全落在空档内时，推荐卡应保留用户选定的时间。
        start.performTextReplacement("1818")
        firstChoice.assertTextContains("18:18", substring = true).assertIsSelected()
        clickTag("plan-period-CUSTOM")
        compose.onNodeWithTag("plan-window-start").performTextReplacement("0617")
        compose.onNodeWithTag("plan-window-end").performTextReplacement("0600")
        compose.onNodeWithTag("plan-window-apply").assertIsNotEnabled()
        compose.onNodeWithTag("plan-window-end").performTextReplacement("0717")
        clickTag("plan-window-apply")
        compose.onNodeWithTag("plan-choice-0").assertTextContains("06:17", substring = true)
        clickTag("plan-period-USUAL")
        start.performTextReplacement("0900")
        compose.onNodeWithTag("plan-timeline").performMouseInput { moveTo(center) }
        compose.onNodeWithTag("plan-timeline-hint").assertTextContains("15:00", substring = true)
        compose.onNodeWithTag("plan-timeline").performMouseInput {
            dragAndDrop(center.copy(x = width * .25f), center.copy(x = width * .5f))
        }
        compose.onNodeWithTag("plan-end").assertTextContains("15:00")
        clickTag("plan-month")
        clickTag("plan-cal-day-$day")
        compose.onNodeWithTag("plan-start").performTextReplacement("2350")
        compose.onNodeWithTag("plan-duration").performTextReplacement("37")
        compose.onNodeWithTag("plan-overnight").assertTextContains("次日")
        compose.onNodeWithTag("plan-end").assertTextContains("00:27")
        clickTag("plan-save")
        awaitTag("overview-plan-${task.id}")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("plan-dialog").fetchSemanticsNodes().isEmpty() }
        val session = runBlocking { sources.workSessions.listWorkSessions().single() }
        assertEquals(37 * 60_000L, session.endsAt - session.startsAt)
        assertEquals("$day 23:50", formatEventEditTime(session.startsAt))
        assertEquals("${day.plusDays(1)} 00:27", formatEventEditTime(session.endsAt))
    }

    @Test
    fun batchTaskDetailEntryKeepsTheSingleSessionEditorAndRefreshesAllRows() {
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1)
        val task = openPlanner("复盘访谈", 90, day)
        compose.onNodeWithTag("plan-note").performTextReplacement("临时草稿")
        clickTag("plan-dismiss")
        clickTag("plan-discard")
        clickTag("overview-task-${task.id}", scroll = true)
        awaitTag("task-plan-batch")
        compose.onNodeWithTag("task-schedule-session").assertExists()
        clickTag("task-plan-batch")
        awaitTag("plan-start")
        clickTag("plan-day-$day")
        compose.onNodeWithTag("plan-start").performTextReplacement("1000")
        compose.onNodeWithTag("plan-duration").performTextReplacement("45")
        clickTag("plan-add")
        clickTag("plan-save")
        compose.waitUntil(5_000) { runBlocking { sources.workSessions.listWorkSessionsByTask(task.id).size == 2 } }
        val rows = runBlocking { sources.workSessions.listWorkSessionsByTask(task.id) }
        rows.forEach { awaitTag("task-session-row-${it.id}") }
    }

    private data class SessionFixture(val task: Task, val first: WorkSession, val next: WorkSession, val last: WorkSession)

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun personalEstimateExplainsGapKeepsDraftAndRecomputesAfterReset() {
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1)
        val task = openPlanner("整理访谈记录，提炼核心需求", 180, day)
        compose.onNodeWithTag("plan-start").performTextReplacement("1000")
        compose.onNodeWithTag("plan-duration").performTextReplacement("45")
        compose.onNodeWithTag("plan-note").performTextReplacement("核对录音和访谈笔记")
        clickTag("plan-save")
        gone("plan-dialog")
        awaitTagText("overview-task-${task.id}", "待排 135 分钟")
        clickTag("overview-task-${task.id}", scroll = true)
        awaitTag("personal-open")
        clickTag("personal-open")
        compose.onNodeWithTag("personal-auto").assertIsOn()
        compose.onNodeWithTag("personal-input").performTextReplacement("100001")
        compose.onNodeWithTag("personal-save").assertIsNotEnabled()
        compose.onNodeWithTag("personal-input").performTextReplacement("45")
        awaitTagText("personal-gap", "已排满")
        compose.onNodeWithTag("personal-input").performKeyInput { pressKey(Key.DirectionUp) }
        awaitTagText("personal-gap", "还需安排 1 分钟")
        compose.onNodeWithTag("personal-input").performKeyInput { pressKey(Key.DirectionDown) }
        clickTag("personal-input-up")
        awaitTagText("personal-gap", "还需安排 5 分钟")
        clickTag("personal-auto")
        compose.onNodeWithTag("personal-input").assertTextContains("180")
        clickTag("personal-auto")
        compose.onNodeWithTag("personal-input").assertTextContains("50")
        clickTag("personal-120")
        compose.onNodeWithTag("personal-auto").assertIsOff()
        awaitTagText("personal-gap", "还需安排 75 分钟")
        screenshot("personal-estimate", compose.onNodeWithTag("personal-editor"))
        clickTag("personal-save")
        gone("personal-editor")
        awaitTagText("personal-open", "还需 120 分钟  ·  手动")
        clickTag("task-plan-batch")
        awaitTag("plan-duration")
        compose.onNodeWithTag("plan-duration").assertTextContains("75")
        clickTag("plan-day-$day")
        compose.onNodeWithTag("plan-start").performTextReplacement("1500")
        compose.onNodeWithTag("plan-duration").performTextReplacement("30")
        compose.onNodeWithTag("plan-note").performTextReplacement("整理三条高频反馈")
        awaitTagText("plan-budget", "还可安排 45 分钟")
        screenshot("personal-plan", compose.onNodeWithTag("plan-dialog"))
        clickTag("plan-personal-open")
        awaitTagText("personal-gap", "还需安排 45 分钟")
        screenshot("personal-draft", compose.onNodeWithTag("personal-editor"))
        clickTag("personal-0")
        awaitTagText("personal-gap", "超出预估 75 分钟")
        clickTag("personal-save")
        awaitTagText("plan-budget", "超出预估 75 分钟")
        compose.onNodeWithTag("plan-note").assertTextContains("整理三条高频反馈")
        clickTag("plan-personal-open")
        clickTag("personal-auto")
        awaitTagText("personal-gap", "还需安排 105 分钟")
        screenshot("personal-auto", compose.onNodeWithTag("personal-editor"))
        clickTag("personal-save")
        awaitTagText("plan-budget", "还可安排 105 分钟")
        assertEquals(1, runBlocking { sources.workSessions.listWorkSessionsByTask(task.id).size })
        assertEquals(180, runBlocking { sources.tasks.findTaskById(task.id)?.estimatedMinutes })
    }

    private fun sharedTask(): TaskEntity = runBlocking {
        sources = LocalDataSources(database, SpaceContext.account(newLocalId(), 1))
        val project = WorkspaceEntity(
            ownerUserId = newLocalId(), kind = WorkspaceKind.PROJECT, visibility = "SHARED",
            name = "用户研究小组", serverVersion = 2, syncState = SyncState.SYNCED,
        )
        val task = TaskEntity(
            workspaceId = project.id, createdBy = project.ownerUserId, title = "整理访谈记录，提炼核心需求",
            estimatedMinutes = 90, serverVersion = 1, syncState = SyncState.SYNCED,
        )
        database.authorizeSharedProject(sources, project, task)
        requireNotNull(database.syncDao().task(task.id))
    }

    @Test
    fun personalEstimateConflictRequiresExplicitChoiceAndKeepsPublicEstimate() {
        val task = sharedTask()
        val dao = database.syncDao()
        runBlocking {
            dao.merge(com.kaixu.data.datasource.local.entity.PersonalEstimateEntity(
                sources.actorId, task.id, 35, 2, SyncState.CONFLICT, version = 1,
                remoteMinutes = 55, remoteVersion = 2,
            ))
        }
        startApp()
        clickTag("nav-workspaces")
        awaitTag("workspace-card-${task.workspaceId}")
        clickTag("workspace-card-${task.workspaceId}")
        awaitTag("overview-plan-${task.id}")
        clickTag("overview-plan-${task.id}", scroll = true)
        awaitTagText("plan-personal-open", "还需 35 分钟  ·  核对估时")
        clickTag("plan-personal-open")
        awaitTag("personal-remote")
        awaitTagText("personal-remote-value", "账号估时已更新为 55 分钟")
        screenshot("personal-conflict", compose.onNodeWithTag("personal-editor"))
        clickTag("personal-close")
        gone("personal-editor")
        assertEquals(35, runBlocking { dao.estimate(sources.actorId, task.id)?.minutes })
        awaitTag("plan-personal-open")
        clickTag("plan-personal-open")
        awaitTag("personal-remote")
        clickTag("personal-remote")
        awaitTagText("plan-personal-open", "还需 55 分钟  ·  手动")
        compose.onNodeWithTag("plan-duration").assertTextContains("55")
        assertEquals(task, runBlocking { dao.task(task.id) })
    }

    @Test
    fun memberCanPlanFromCalendarWithoutEditingSharedTask() {
        val task = sharedTask()
        startApp()
        clickTag("nav-schedule")
        val plan = "schedule-task-plan-${task.id}"
        awaitTag(plan)
        compose.onNodeWithTag("schedule-task-schedule-${task.id}").assertDoesNotExist()
        clickTag(plan)
        awaitTag("plan-start")
        compose.onNodeWithTag("estimate-open").assertIsEnabled()
        compose.onNodeWithTag("estimate-unit-trigger").assertIsEnabled()
        clickTag("plan-dismiss")
        awaitTag(plan)
    }

    @Test
    fun memberPlansTwoPrivateSlotsInWorkspaceAndReopensThemInSharedTask() {
        val task = sharedTask()
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(1)
        startApp()
        clickTag("nav-workspaces")
        awaitTag("workspace-card-${task.workspaceId}")
        clickTag("workspace-card-${task.workspaceId}")
        awaitTag("overview-plan-${task.id}")
        // 授权成员可维护共享任务，新增私人排期仍须保持任务原值。
        compose.onNodeWithTag("overview-toggle-task-${task.id}").assertIsEnabled()
        clickTag("overview-plan-${task.id}", scroll = true)
        awaitTag("plan-start")
        compose.onNodeWithTag("estimate-open").assertIsEnabled()
        clickTag("plan-day-$day")
        compose.onNodeWithTag("plan-start").performTextReplacement("1000")
        compose.onNodeWithTag("plan-duration").performTextReplacement("45")
        compose.onNodeWithTag("plan-note").performTextReplacement("核对原始录音")
        clickTag("plan-add")
        compose.onNodeWithTag("plan-note").performTextReplacement("标出三条高频反馈")
        compose.onNodeWithTag("plan-summary").assertTextContains("时段和备注仅自己可见", substring = true)
        screenshot("member-personal-plan", compose.onNodeWithTag("plan-dialog"))
        clickTag("plan-save")
        gone("plan-dialog")
        awaitTagText("overview-task-${task.id}", "已排 2 段")
        screenshot("member-workspace", compose.onNodeWithTag("workspace-detail-scaffold"))
        clickTag("overview-task-${task.id}", scroll = true)
        awaitTag("task-plan-batch")
        compose.onNodeWithTag("edit-record").assertIsEnabled()
        compose.onNodeWithTag("task-schedule-session").assertExists()
        val rows = runBlocking { sources.workSessions.listWorkSessionsByTask(task.id) }
        assertEquals(2, rows.size)
        rows.forEach {
            assertEquals(sources.actorId, it.ownerUserId)
            awaitTag("task-session-row-${it.id}")
        }
        assertEquals(task, runBlocking { database.syncDao().task(task.id) })
    }

    private fun createAccountSlot(): WorkSession = runBlocking {
        sources = LocalDataSources(database, SpaceContext.account(newLocalId(), 1))
        val task = sources.tasks.createTask("整理用户访谈，提炼核心需求")
        val start = Instant.parse("2026-12-18T01:30:00Z").toEpochMilli()
        sources.workSessions.createWorkSession(WorkSession(newLocalId(), task.id, start, start + 45 * 60_000,
            sources.actorId, note = "复核访谈记录，标出三条高频反馈"))
    }

    @Test
    fun accountSessionLockAndPendingStatusSurviveDismissal() {
        val session = createAccountSlot()
        val cases = AppGraph(sources).workSessionUseCases
        compose.setContent {
            if (visible.value) SessionManagementDialog(SessionRequest(session), cases,
                onDismiss = { visible.value = false }) { _, _ -> error("锁定不应关闭管理界面") }
        }
        awaitTagText("session-sync-label", "已存本机，待同步")
        clickTag("session-lock")
        awaitTagText("session-lock", "已锁定")
        awaitTagText("session-sync-label", "已存本机，待同步")
        compose.waitForIdle()
        screenshot("session-sync-pending", compose.onNodeWithTag("session-manager"))
        clickTag("session-manage-close")
        compose.waitForIdle()
        assertTrue(stored(session)!!.isLocked)
        assertEquals(2, runBlocking { database.syncDao().sessionChanges(session.id).size })
    }

    @Test
    fun accountSessionConflictRequiresExplicitConfirmation() = reviewSessionVersions(false)

    @Test
    fun combineLocalNoteAndRemoteTimeInOneStep() = reviewSessionVersions(true)

    private fun reviewSessionVersions(merge: Boolean) {
        val local = createAccountSlot()
        val remote = SessionVersion(local.copy(startsAt = local.startsAt + 3600000, endsAt = local.endsAt + 3600000,
            isLocked = true, note = "先对照访谈录音，再汇总小组反馈"), 2, false)
        val status = MutableStateFlow(SessionSyncStatus(SyncState.FAILED))
        var accepted = false
        var resolved: WorkSession? = null
        val sync = object : WorkSessionSync {
            override fun observe(id: String) = status
            override fun request() { status.value = SessionSyncStatus(SyncState.CONFLICT, true, remote) }
            override suspend fun acceptServer(expected: WorkSession, reviewed: SessionVersion) {
                assertEquals(local, expected)
                assertEquals(remote, reviewed)
                accepted = true
            }
            override suspend fun resolve(expected: WorkSession, reviewed: SessionVersion,
                fromLocal: Set<SessionField>, confirmed: WorkSessionConfirmation?,
                zone: LocalZone): WorkSessionSaveResult {
                assertEquals(setOf(SessionField.NOTE), fromLocal)
                val saved = reviewed.combine(expected, fromLocal)
                resolved = saved
                return WorkSessionSaveResult.Saved(listOf(saved))
            }
        }
        val cases = AppGraph(sources.tasks, sources.fixedEvents, workSessions = sources.workSessions,
            ownerUserId = sources.actorId, transaction = sources.transaction, sessionSync = sync).workSessionUseCases
        compose.setContent {
            if (visible.value) SessionManagementDialog(SessionRequest(local), cases, onDismiss = {}) { _, _ ->
                visible.value = false
            }
        }
        awaitTagText("session-sync-label", "同步失败，本机已保存")
        clickTag("session-sync-action")
        awaitTag("session-sync-adopt")
        compose.waitForIdle()
        screenshot("session-sync-review", compose.onNodeWithTag("session-manager"))
        if (merge) {
            clickTag("session-local-TIME")
            clickTag("session-lock-choice")
            clickTag("session-remote-TIME")
            clickTag("session-lock-choice")
            clickTag("session-local-NOTE")
            awaitTagText("session-sync-adopt", "保存合并")
            compose.waitForIdle()
            screenshot("session-merge-selection", compose.onNodeWithTag("session-manager"))
            assertTrue(!accepted && resolved == null)
            clickTag("session-sync-adopt")
            compose.waitUntil(5_000) { !visible.value }
            assertEquals(remote.session.copy(note = local.note), resolved)
            assertTrue(!accepted)
            return
        }
        clickTag("session-sync-adopt")
        awaitTagText("session-sync-adopt", "确认采用")
        compose.waitForIdle()
        screenshot("session-merge-adopt", compose.onNodeWithTag("session-manager"))
        assertTrue(!accepted)
        click("返回")
        clickTag("session-sync-adopt")
        clickTag("session-sync-adopt")
        compose.waitUntil(5_000) { !visible.value }
        assertTrue(accepted)
    }

    @Test
    fun refreshedAccountVersionResetsChoicesAndDeadlineCanBeDeclined() {
        val local = createAccountSlot()
        val title = "整理用户访谈，提炼核心需求"
        val peer = mutableStateOf(SessionVersion(local.copy(note = "校对已完成"), 2, false))
        var submitted = false
        compose.setContent {
            SessionConflictDialog(local, peer.value, title, false, null, false, {}) { fields, confirmed, warn ->
                if (confirmed != null) submitted = true
                val candidate = peer.value.combine(local, fields)
                val deadline = TaskDeadline.ExactTime(local.endsAt - 15 * 60_000)
                warn(WorkSessionConfirmation("deadline", listOf(candidate), emptyList(), listOf(
                    WorkSessionDeadlineWarning(local.id, requireNotNull(local.taskId), title, deadline, candidate.endsAt)
                )))
            }
        }
        clickTag("session-local-NOTE")
        awaitTagText("session-sync-adopt", "同步本机版本")
        compose.runOnIdle { peer.value = SessionVersion(local.copy(note = "补充时间戳"), 3, false) }
        awaitTagText("session-sync-adopt", "采用账号版本")
        clickTag("session-sync-adopt")
        awaitTagText("session-sync-adopt", "确认采用")
        click("返回")
        clickTag("session-local-NOTE")
        clickTag("session-sync-adopt")
        awaitTag("record-conflict-confirm")
        awaitTagText("session-deadline-risk", "10:00 截止，超出 15 分钟")
        compose.waitForIdle()
        screenshot("session-merge-deadline", compose.onNodeWithTag("session-review"))
        click("返回选择")
        awaitTagText("session-sync-adopt", "同步本机版本")
        assertTrue(!submitted)
    }

    @Test
    fun crossDayReviewKeepsBothDatesAndOneLongNoteReadable() {
        val local = createAccountSlot().copy(note = "核对访谈录音，把三位同学提到的相同问题放在一起，保留各自的原话。")
        val start = Instant.parse("2026-12-19T15:30:00Z").toEpochMilli()
        val peer = SessionVersion(local.copy(startsAt = start, endsAt = start + 3600000, note = null), 3, false)
        var saved: Set<SessionField>? = null
        compose.setContent {
            SessionConflictDialog(local, peer, "整理用户访谈，提炼核心需求", false, null, false, {}) { fields, _, _ ->
                saved = fields
            }
        }
        clickTag("session-local-NOTE")
        compose.waitForIdle()
        screenshot("session-merge-cross-day", compose.onNodeWithTag("session-manager"))
        clickTag("session-sync-adopt")
        compose.waitForIdle()
        assertEquals(setOf(SessionField.NOTE), saved)
    }

    @Test
    fun lockOnlyConflictShowsOneSwitchAndSavesTheChosenState() {
        val local = createAccountSlot()
        val peer = SessionVersion(local.copy(isLocked = true), 2, false)
        var saved: WorkSession? = null
        compose.setContent {
            SessionConflictDialog(local, peer, "整理用户访谈，提炼核心需求", false, null, false, {}) { fields, _, _ ->
                saved = peer.combine(local, fields)
            }
        }
        compose.onNodeWithTag("session-lock-choice").assertIsOn()
        clickTag("session-lock-choice")
        compose.onNodeWithTag("session-lock-choice").assertIsOff()
        awaitTagText("session-sync-adopt", "同步本机版本")
        compose.waitForIdle()
        screenshot("session-merge-lock", compose.onNodeWithTag("session-manager"))
        clickTag("session-sync-adopt")
        compose.waitForIdle()
        assertEquals(local, saved)
    }

    @Test
    fun cancelledPeerOnlyShowsStatusAndRequiresExplicitAdoption() {
        val local = createAccountSlot()
        val peer = SessionVersion(local.copy(status = WorkSessionStatus.CANCELLED), 2, false)
        val status = MutableStateFlow(SessionSyncStatus(SyncState.CONFLICT, true, peer))
        var adopted = false
        val sync = object : WorkSessionSync {
            override fun observe(id: String) = status
            override fun request() = Unit
            override suspend fun acceptServer(expected: WorkSession, reviewed: SessionVersion) { adopted = true }
            override suspend fun resolve(expected: WorkSession, reviewed: SessionVersion, fromLocal: Set<SessionField>,
                confirmed: WorkSessionConfirmation?, zone: LocalZone): WorkSessionSaveResult = error("不可恢复已取消时段")
        }
        val cases = AppGraph(sources.tasks, sources.fixedEvents, workSessions = sources.workSessions,
            ownerUserId = sources.actorId, transaction = sources.transaction, sessionSync = sync).workSessionUseCases
        compose.setContent {
            SessionManagementDialog(SessionRequest(local), cases, onDismiss = {}) { _, _ -> }
        }
        awaitTag("session-sync-adopt")
        compose.onAllNodesWithText(requireNotNull(local.note)).assertCountEquals(1)
        compose.waitForIdle()
        screenshot("session-merge-cancelled", compose.onNodeWithTag("session-manager"))
        clickTag("session-sync-adopt")
        awaitTagText("session-sync-adopt", "确认采用")
        assertTrue(!adopted)
        clickTag("session-sync-adopt")
        compose.waitUntil(5_000) { adopted }
    }

    private fun openSessionProject(): SessionFixture {
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.now(zone).plusDays(1)
        fun at(h: Int, m: Int = 0, offset: Long = 0) =
            day.plusDays(offset).atTime(h, m).atZone(zone).toInstant().toEpochMilli()
        val fixture = runBlocking {
            val space = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "用户研究与需求分析")
            val task = sources.tasks.createTask(Task(title = "整理用户访谈，提炼核心需求", workspaceId = space.id,
                estimatedMinutes = 135, deadlineDate = day.plusDays(3).toString()))
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "研究例会", at(9, 50), at(10, 30)))
            val first = sources.workSessions.createWorkSession(WorkSession(newLocalId(), task.id, at(9), at(9, 45),
                note = "整理录音与逐字稿", isLocked = true, focusTargetSeconds = 1500))
            val next = sources.workSessions.createWorkSession(WorkSession(newLocalId(), task.id, at(11, 25), at(12, 10),
                note = "归纳高频问题"))
            val last = sources.workSessions.createWorkSession(WorkSession(newLocalId(), task.id, at(23, 45, 1), at(0, 30, 2),
                note = "提炼需求并标注优先级"))
            SessionFixture(task, first, next, last)
        }
        startApp()
        clickTag("nav-workspaces")
        awaitTag("workspace-card-${fixture.task.workspaceId}")
        clickTag("workspace-card-${fixture.task.workspaceId}")
        awaitTag("overview-manage-${fixture.first.id}")
        return fixture
    }

    private fun manage(session: WorkSession) {
        val tag = "overview-manage-${session.id}"
        awaitTag(tag)
        clickTag(tag, scroll = true)
        awaitTag("session-action-card")
    }

    private fun gone(tag: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }
    }

    private fun stored(row: WorkSession) = runBlocking { sources.workSessions.findWorkSessionById(row.id) }

    @Test
    fun lifecycleDragsBothHandlesMovesExactMinutesAndDrawsBackwardsWithoutSaving() {
        val (_, first) = openSessionProject()
        manage(first)
        clickTag("session-manage-edit")
        awaitTag("plan-timeline")
        val axis = compose.onNodeWithTag("plan-timeline")
        val start = compose.onNodeWithTag("plan-start")
        val end = compose.onNodeWithTag("plan-end")
        start.performTextReplacement("0907")
        fun drag(from: Int, to: Int) {
            axis.performMouseInput {
                dragAndDrop(center.copy(x = width * from / 840f), center.copy(x = width * to / 840f))
            }
        }
        // 08:00 为刻度原点，平移时保留键盘输入的非整五分钟。
        drag(90, 120)
        start.assertTextContains("09:37")
        end.assertTextContains("10:22")
        drag(97, 82)
        start.assertTextContains("09:22")
        end.assertTextContains("10:22")
        drag(142, 162)
        start.assertTextContains("09:22")
        end.assertTextContains("10:42")
        axis.performMouseInput {
            moveTo(center.copy(x = width * .5f))
            press()
            moveTo(center.copy(x = width * 5 / 14f))
        }
        compose.onNodeWithTag("plan-timeline-hint").assertTextContains("120 分钟", substring = true)
        start.assertTextContains("13:00")
        end.assertTextContains("15:00")
        compose.onNodeWithTag("plan-edit-summary").assertTextContains("延长 75 分钟")
        compose.onNodeWithTag("plan-summary").assertTextContains("上海时间", substring = true)
        assertEquals(first, stored(first))
        screenshot("lifecycle-drag", compose.onNodeWithTag("plan-dialog"))
        axis.performMouseInput { release() }
        start.assertTextContains("13:00")
        end.assertTextContains("15:00")
        clickTag("plan-edit-reset")
        start.assertTextContains("09:00")
        compose.onNodeWithTag("plan-save").assertIsNotEnabled()
        assertEquals(first, stored(first))
    }

    @Test
    fun lifecycleZoomKeepsShortSlotsEditableAtMinutePrecisionAndExitsOutsideTheWindow() {
        val (_, first) = openSessionProject()
        manage(first)
        clickTag("session-manage-edit")
        awaitTag("plan-timeline")
        val start = compose.onNodeWithTag("plan-start")
        val end = compose.onNodeWithTag("plan-end")
        start.performTextReplacement("2350")
        compose.onNodeWithTag("plan-duration").performTextReplacement("8")
        clickTag("plan-zoom")
        compose.onNodeWithTag("plan-timeline-hint").assertTextContains("1 分钟", substring = true)
        compose.onNodeWithTag("plan-timeline").performMouseInput {
            dragAndDrop(center.copy(x = width * 230 / 240f), center.copy(x = width * 227 / 240f))
        }
        start.assertTextContains("23:47")
        end.assertTextContains("23:58")
        compose.onNodeWithTag("plan-duration").assertTextContains("11")
        start.performTextReplacement("1000")
        compose.onNodeWithTag("plan-zoom").assertTextContains("放大")
        end.assertTextContains("10:11")
        assertEquals(first, stored(first))
    }

    @Test
    fun lifecycleAdjustsOnlyTheChosenSessionAfterConflictAndPreservesMetadataOnReopen() {
        val (task, first, next, last) = openSessionProject()
        compose.onNodeWithTag("overview-session-${last.id}").performScrollTo().assertTextContains("次日")
        screenshot("lifecycle-overview")
        manage(first)
        screenshot("lifecycle-manage", compose.onNodeWithText("管理工作时段").onParent().onParent())
        clickTag("session-manage-edit")
        awaitTag("plan-edit-summary")
        compose.onNodeWithTag("plan-save").assertIsNotEnabled()
        compose.onNodeWithTag("plan-add").assertDoesNotExist()
        clickTag("plan-start-up")
        clickTag("plan-edit-reset")
        compose.onNodeWithTag("plan-save").assertIsNotEnabled()
        compose.onNodeWithTag("plan-start").assertTextContains("09:00")
        compose.onNodeWithTag("plan-start").performTextReplacement("1000")
        compose.onNodeWithTag("plan-note").performTextReplacement("整理录音，补充关键引文")
        clickTag("plan-save")
        awaitTag("record-conflict-confirm")
        assertEquals(first, stored(first))
        compose.onNodeWithText("返回微调").performClick()
        awaitTag("plan-start")
        compose.onNodeWithTag("plan-start").performTextReplacement("1030")
        compose.onNodeWithTag("plan-duration").performTextReplacement("50")
        compose.onNodeWithTag("plan-edit-summary").assertTextContains("延长 5 分钟")
        compose.onNodeWithTag("plan-duration").performTextReplacement("40")
        compose.onNodeWithTag("plan-edit-remaining").assertTextContains("调整后还需安排 5 分钟")
        compose.onNodeWithTag("plan-duration").performTextReplacement("50")
        compose.onNodeWithTag("plan-edit-remaining").assertDoesNotExist()
        screenshot("lifecycle-edit", compose.onNodeWithTag("plan-dialog"))
        clickTag("plan-zoom")
        screenshot("lifecycle-zoom", compose.onNodeWithTag("plan-dialog"))
        clickTag("plan-zoom")
        compose.onNodeWithTag("plan-end").assertTextContains("11:20")
        clickTag("plan-save")
        gone("plan-dialog")
        val edited = first.copy(startsAt = first.startsAt + 90 * 60_000,
            endsAt = first.endsAt + 95 * 60_000, note = "整理录音，补充关键引文")
        assertEquals(edited, stored(first))
        assertEquals(next, stored(next))
        assertEquals(last, stored(last))
        assertEquals(3, runBlocking { sources.workSessions.listWorkSessionsByTask(task.id) }.size)
        stopApp()
        database.close()
        database = openDesktopDatabase(directory.resolve("test.db"))
        sources = LocalDataSources(database)
        assertEquals(edited, stored(first))
    }

    @Test
    fun lifecycleCompleteCancelDeleteRemainIndependentFromTheTaskAndEachOther() {
        val (task, first, next, last) = openSessionProject()
        manage(first)
        clickTag("session-manage-complete")
        clickTag("session-complete-confirm")
        gone("session-action-card")
        assertEquals(WorkSessionStatus.COMPLETED, stored(first)?.status)
        manage(next)
        clickTag("session-manage-cancel")
        clickTag("session-action-back")
        assertEquals(next, stored(next))
        clickTag("session-manage-cancel")
        clickTag("session-cancel-confirm")
        gone("overview-session-${next.id}")
        awaitTag("overview-toggle-cancelled")
        clickTag("overview-toggle-cancelled", scroll = true)
        manage(next)
        compose.onNodeWithTag("session-manage-edit").assertDoesNotExist()
        clickTag("session-manage-delete")
        clickTag("session-action-back")
        assertEquals(WorkSessionStatus.CANCELLED, stored(next)?.status)
        clickTag("session-manage-delete")
        clickTag("session-delete-confirm")
        gone("overview-session-${next.id}")
        stopApp()
        database.close()
        database = openDesktopDatabase(directory.resolve("test.db"))
        sources = LocalDataSources(database)
        assertEquals(null, stored(next))
        assertEquals(WorkSessionStatus.COMPLETED, stored(first)?.status)
        assertEquals(last, stored(last))
        assertEquals(TaskStatus.TODO, runBlocking { sources.tasks.findTaskById(task.id) }?.status)
    }

    @Test
    fun lifecycleFocusStartedDuringReviewRequiresAnotherDecision() {
        val (task, first) = openSessionProject()
        clickTag("overview-toggle-task-${task.id}", scroll = true)
        awaitTag("task-future-summary")
        clickTag("future-release")
        val timer = runBlocking { graph.focusUseCases.start(first.id, System.currentTimeMillis()) }
        clickTag("task-complete-cancel-future")
        awaitTag("task-decision-refreshed")
        compose.onNodeWithTag("future-retain").assertIsSelected()
        compose.onNodeWithTag("future-impact").assertTextContains("当前专注将继续计时", substring = true)
        clickTag("future-release")
        compose.onNodeWithTag("future-impact").assertTextContains("当前专注将中断", substring = true)
        compose.onNodeWithText("正在专注").assertExists()
        screenshot("completion-focus", compose.onNodeWithTag("completion-dialog"))
        clickTag("task-complete-cancel-future")
        gone("overview-plan-${task.id}")
        assertEquals(FocusSessionStatus.INTERRUPTED,
            runBlocking { graph.focusUseCases.findSessionById(timer.id)?.status })
    }

    @Test
    fun lifecycleCompletionRechecksThePreviewAndReopeningDoesNotReviveCancelledTime() {
        val (task, first, next, last) = openSessionProject()
        val toggle = "overview-toggle-task-${task.id}"
        clickTag(toggle, scroll = true)
        awaitTag("task-future-summary")
        compose.onNodeWithTag("future-retain").assertIsSelected()
        screenshot("lifecycle-future", compose.onNodeWithTag("completion-dialog"))
        clickTag("task-complete-dismiss")
        assertEquals(task, runBlocking { sources.tasks.findTaskById(task.id) })
        clickTag(toggle)
        awaitTag("task-future-summary")
        clickTag("future-release")
        compose.onNodeWithTag("future-impact").assertTextContains("1 段已锁定", substring = true)
        screenshot("completion-release", compose.onNodeWithTag("completion-dialog"))
        runBlocking { sources.workSessions.updateWorkSession(next.copy(note = "更新后的安排")) }
        clickTag("task-complete-cancel-future")
        awaitTag("task-decision-refreshed")
        compose.onNodeWithTag("future-retain").assertIsSelected()
        compose.onNodeWithTag("task-complete-cancel-future").assertDoesNotExist()
        clickTag("future-release")
        compose.onNodeWithText("更新后的安排").assertExists()
        assertEquals(first, stored(first))
        assertEquals(task, runBlocking { sources.tasks.findTaskById(task.id) })
        clickTag("task-complete-cancel-future")
        gone("overview-plan-${task.id}")
        listOf(first, next, last).forEach { assertEquals(WorkSessionStatus.CANCELLED, stored(it)?.status) }
        clickTag(toggle, scroll = true)
        awaitTag("overview-plan-${task.id}")
        assertEquals(WorkSessionStatus.CANCELLED, stored(last)?.status)
    }

    @Test
    fun lifecycleOvernightDetailKeepsDatesAndWarnsBeforeInterruptingFocus() {
        val (_, first, _, last) = openSessionProject()
        clickTag("overview-session-${last.id}", scroll = true)
        awaitTag("edit-record")
        clickTag("edit-record")
        awaitTag("session-edit-days-1")
        compose.onNodeWithTag("session-edit-days-1").assertIsSelected()
        compose.onNodeWithTag("session-edit-note").performTextReplacement("核对访谈记录")
        clickTag("session-edit-save")
        gone("session-edit-save")
        assertEquals(last.copy(note = "核对访谈记录"), stored(last))
        clickTag("session-focus-start")
        awaitTag("session-focus-pause")
        clickTag("session-complete-button")
        awaitTag("session-focus-warning")
        clickTag("session-action-back")
        awaitTag("session-focus-pause")
        clickTag("session-complete-button")
        awaitTag("session-complete-confirm")
        clickTag("session-complete-confirm")
        gone("session-action-card")
        assertEquals(FocusSessionStatus.INTERRUPTED, runBlocking {
            sources.focus.listFocusSessions(LOCAL_ACTOR_ID, last.id).single().status
        })
        assertEquals(first, stored(first))
    }

    @Test
    fun lifecycleTaskDetailKeepsFutureSessionsAndAllowsClosingOneLater() {
        val (task, first, next) = openSessionProject()
        clickTag("overview-task-${task.id}", scroll = true)
        awaitTag("task-complete-button")
        clickTag("task-complete-button")
        awaitTag("task-complete-keep-future")
        clickTag("task-complete-keep-future")
        gone("task-future-summary")
        assertEquals(TaskStatus.COMPLETED, runBlocking { sources.tasks.findTaskById(task.id) }?.status)
        assertEquals(first, stored(first))
        awaitTag("task-session-cancel-${first.id}")
        clickTag("task-session-cancel-${first.id}")
        awaitTag("session-cancel-confirm")
        assertEquals(first, stored(first))
        clickTag("session-cancel-confirm")
        gone("session-action-card")
        assertEquals(WorkSessionStatus.CANCELLED, stored(first)?.status)
        assertEquals(next, stored(next))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun fileImportFromPickerAndClipboardPreservesFiltersAndOpensOriginalRecord() {
        val course = runBlocking {
            val course = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "系统分析与设计")
            sources.resources.createResource(course.id, "第六周 · 访谈记录", "需求分析与范围确认", ResourceKind.TEXT, textContent = "笔记")
            sources.resources.createResource(course.id, "课程主页", null, ResourceKind.LINK, url = "https://example.org/course")
            course
        }
        val pdf = directory.resolve("第六讲 · 数据建模.pdf").apply { writeText("lecture") }
        val sheet = directory.resolve("项目分工.xlsx").apply { writeText("sample") }
        val notes = directory.resolve("研讨记录.txt").apply { writeText("notes") }
        startApp(picked = listOf(pdf, sheet), pasted = listOf(sheet, notes, directory))
        clickTag("nav-workspaces")
        awaitTag("workspace-card-${course.id}")
        clickTag("workspace-card-${course.id}")
        awaitTagText("resource-count", "资料 · 2")
        click("全部资料")
        awaitTag("resource-browse")
        compose.onNodeWithTag("resource-drop-zone").assertIsFocused()
        clickTag("resource-browse")
        awaitTagText("resource-count", "资料 · 4")
        clickTag("resource-paste")
        awaitTagText("resource-count", "资料 · 5")
        compose.onNodeWithTag("resource-import-status").assertTextContains("跳过 1 个重复文件", substring = true)
            .assertTextContains("1 个失败", substring = true)
        click("收起")
        screenshot("workspace-files")
        compose.onNodeWithTag("resource-drop-zone").performKeyInput {
            keyDown(Key.CtrlLeft)
            pressKey(Key.V)
            keyUp(Key.CtrlLeft)
        }
        awaitTagText("resource-import-status", "已添加 0 个文件  ·  跳过 2 个重复文件  ·  1 个失败")
        click("收起")
        clickTag("resource-filter-FILE")
        compose.onNodeWithText("课程主页").assertDoesNotExist()
        compose.onNodeWithTag("resource-search").performTextInput("第六讲")
        val saved = runBlocking { sources.resources.listResourcesByWorkspace(course.id).single { it.name == pdf.name } }
        clickTag("resource-${saved.id}", scroll = true)
        awaitTagText("resource-record-title", pdf.name)
        compose.onNodeWithTag("resource-file-name").assertDoesNotExist()
        compose.onNodeWithTag("resource-file-open").assertExists()
        screenshot("workspace-file-detail")
        clickTag("resource-edit")
        compose.onNodeWithTag("resource-kind-LINK").assertDoesNotExist()
        compose.onNodeWithTag("resource-name").performTextReplacement("第六讲 · 讲义")
        clickTag("resource-save")
        awaitTagText("resource-record-title", "第六讲 · 讲义")
        awaitTagText("resource-file-name", pdf.name)
        clickTag("resource-back")
        awaitTagText("resource-${saved.id}", "第六讲 · 讲义")
        compose.onNodeWithTag("resource-search").assertTextContains("第六讲")
        compose.onNodeWithTag("resource-search").performTextReplacement("数据建模.pdf")
        awaitTagText("resource-${saved.id}", "第六讲 · 讲义")
        assertEquals("lecture", pdf.readText())
    }

    @Test
    fun weeklyOccurrencesOpenUnifiedEventDetailMoveAndCancelOnSelectedDateAndSurviveReopeningRoom() {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.now(zone).plusDays(1)
        val first = today.minusWeeks(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val (course, project, series) = runBlocking {
            val course = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "示例课程")
            val project = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "示例项目")
            val weekly = FixedEvent(
                newLocalId(), "每周研讨", first, first + 3_600_000L, workspaceId = course.id,
                repeatWeekdays = setOf(today.dayOfWeek.value), repeatUntil = today.plusWeeks(1).toString(),
            )
            val moved = sources.fixedEvents.createEvent(weekly)
            val cancelled = sources.fixedEvents.createEvent(
                weekly.copy(
                    id = newLocalId(),
                    title = "每周讨论",
                    startsAt = first + 7_200_000L,
                    endsAt = first + 10_800_000L,
                ),
            )
            Triple(course, project, moved to cancelled)
        }
        val movedTag = "overview-event-${series.first.id}@$today"
        val cancelledTag = "overview-event-${series.second.id}@$today"
        fun openWorkspace(id: String) {
            awaitTag("workspace-card-$id")
            clickTag("workspace-card-$id")
            awaitEnabledTag("workspace-refresh")
        }

        startApp()
        clickTag("nav-workspaces")
        openWorkspace(course.id)
        awaitTag(movedTag)
        compose.onNodeWithTag(movedTag).performScrollTo()
        screenshot("recurring-week")

        // 点击重复事件课次统一跳入事项详情卡（EventRecord）进行单次改名与迁移工作区
        clickTag(movedTag)
        awaitTag("edit-record")
        clickTag("edit-record")
        awaitTag("event-edit-title")
        compose.onNodeWithTag("event-edit-title").performTextReplacement("本次联合研讨")
        click("示例项目")
        clickTag("event-edit-save")
        awaitTag("event-scope-this")
        clickTag("event-scope-this")
        awaitTagText("record-title", "本次联合研讨")
        clickTag("record-back")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(movedTag).fetchSemanticsNodes().isEmpty() }

        // 删除另一条序列的当次课次
        awaitTag(cancelledTag)
        clickTag(cancelledTag, scroll = true)
        awaitTag("record-overflow-menu")
        clickTag("record-overflow-menu")
        awaitTag("event-delete-action")
        clickTag("event-delete-action")
        awaitTag("event-scope-this")
        clickTag("event-scope-this")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("暂无相关日程").fetchSemanticsNodes().isNotEmpty() }

        stopApp()
        database.close()
        database = openDesktopDatabase(directory.resolve("test.db"))
        sources = LocalDataSources(database)
        owner = OverviewTestOwner()
        compose.runOnUiThread { visible.value = true }
        awaitTag("nav-workspaces")
        clickTag("nav-workspaces")
        openWorkspace(course.id)
        compose.onNodeWithText("暂无相关日程").assertExists()
        clickTag("workspace-back")
        openWorkspace(project.id)
        awaitTag(movedTag)
        compose.onNodeWithTag(movedTag).assertTextContains("本次联合研讨", substring = true).performScrollTo()
        screenshot("recurring-moved-after-reopen")

        val following = today.plusWeeks(1).toString()
        runBlocking {
            val events = AppGraph(sources).fixedEventUseCases
            for (original in listOf(series.first, series.second)) {
                val next = requireNotNull(
                    events.getDetail(
                        FixedEventTarget.Occurrence(original.id, following),
                        LocalZone.of("Asia/Shanghai"),
                    ),
                )
                assertEquals(original.title, next.record.title)
                assertEquals(course.id, next.record.workspaceId)
            }
        }
    }

    @Test
    fun upcomingTimelineFiltersStartedItemsAndFoldsMixedSchedule() {
        val space = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "近期日程筛选") }
        val now = System.currentTimeMillis()
        val hour = 3_600_000L
        val events = runBlocking {
            val task = sources.tasks.createTask(Task(title = "准备报告", workspaceId = space.id))
            for (offset in listOf(-3, 2)) {
                val start = now + offset * hour
                sources.workSessions.createWorkSession(WorkSession(newLocalId(), task.id, start, start + hour))
            }
            listOf(-2, 0, 5, 4, 1, 3).associateWith { offset ->
                val start = now + offset * hour
                sources.fixedEvents.createEvent(
                    FixedEvent(newLocalId(), "活动 $offset", start, start + hour, workspaceId = space.id),
                )
            }
        }
        startApp()
        clickTag("nav-workspaces")
        awaitTag("workspace-card-${space.id}")
        clickTag("workspace-card-${space.id}")
        awaitTag("overview-toggle-schedule")
        fun event(offset: Int) = compose.onNodeWithTag("overview-event-${events.getValue(offset).id}")
        event(4).assertExists()
        event(5).assertDoesNotExist()
        compose.onNodeWithTag("overview-toggle-schedule").assertTextContains("展开剩余 1 条日程")
        clickTag("overview-toggle-schedule", scroll = true)
        event(5).assertExists()
        event(-2).assertDoesNotExist()
        event(0).assertDoesNotExist()
        clickTag("overview-toggle-schedule", scroll = true)
        event(5).assertDoesNotExist()
    }

    @Test
    fun emptyOverviewRetriesAFailedRoomReadAndDisplaysThePersistedEvent() {
        val workspace = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "读取复验") }
        startApp()
        clickTag("nav-workspaces")
        awaitTag("workspace-card-${workspace.id}")
        clickTag("workspace-card-${workspace.id}")
        awaitEnabledTag("workspace-refresh")
        compose.onNodeWithText("暂无相关日程").assertExists()

        runBlocking { database.useWriterConnection { it.execSQL("ALTER TABLE fixed_events RENAME TO unavailable_events") } }
        try {
            clickTag("workspace-refresh")
            awaitEnabled("重试概览")
            compose.onNodeWithText("读取概览失败，请重试。").assertExists()
        } finally {
            runBlocking { database.useWriterConnection { it.execSQL("ALTER TABLE unavailable_events RENAME TO fixed_events") } }
        }
        val now = System.currentTimeMillis() + 3_600_000L
        val event = runBlocking {
            sources.fixedEvents.createEvent(
                FixedEvent(newLocalId(), "重读后的安排", now, now + 3_600_000L, workspaceId = workspace.id),
            )
        }
        click("重试概览")
        awaitTag("overview-event-${event.id}")
        compose.onNodeWithTag("overview-event-${event.id}").assertTextContains(event.title, substring = true)
        compose.onNodeWithText("重试概览").assertDoesNotExist()
    }

    @Test
    fun archivedWorkspaceRecurringOccurrenceCanBeViewedButNotEdited() {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.now(zone).plusDays(1)
        val first = today.minusWeeks(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val (course, event) = runBlocking {
            val workspace = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "已归档的重复课程")
            val series = sources.fixedEvents.createEvent(
                FixedEvent(
                    newLocalId(), "归档的每周课程", first, first + 3_600_000L,
                    workspaceId = workspace.id, repeatWeekdays = setOf(today.dayOfWeek.value),
                    repeatUntil = today.plusWeeks(1).toString(),
                ),
            )
            sources.workspaces.archiveWorkspace(workspace.id)
            workspace to series
        }
        startApp()
        clickTag("nav-workspaces")
        awaitEnabledTag("workspace-create-btn")
        clickTag("workspace-status-ARCHIVED")
        awaitTag("workspace-card-${course.id}")
        clickTag("workspace-card-${course.id}")
        val occurrenceTag = "overview-event-${event.id}@$today"
        awaitTag(occurrenceTag)
        compose.onNodeWithTag(occurrenceTag).assertTextContains("归档的每周课程", substring = true)
        clickTag(occurrenceTag, scroll = true)
        awaitTag("record-readonly-banner")
        compose.onNodeWithTag("edit-record").assertDoesNotExist()
        assertEquals(event, runBlocking { sources.fixedEvents.findEventById(event.id) })
    }

    @Test
    fun sharedRecurringOccurrenceInOwnedWorkspaceIsVisibleAndReadOnly() {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.now(zone).plusDays(1)
        val first = today.minusWeeks(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val (course, series) = runBlocking {
            val workspace = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "共享课程工作区")
            val event = sources.fixedEvents.createEvent(
                FixedEvent(
                    newLocalId(), "共享每周课", first, first + 3_600_000L,
                    workspaceId = workspace.id, createdBy = "other-user",
                    repeatWeekdays = setOf(today.dayOfWeek.value), repeatUntil = today.plusWeeks(1).toString(),
                ),
            )
            workspace to event
        }
        startApp()
        clickTag("nav-workspaces")
        awaitEnabledTag("workspace-create-btn")
        clickTag("workspace-card-${course.id}")
        val occurrenceTag = "overview-event-${series.id}@$today"
        awaitTag(occurrenceTag)
        compose.onNodeWithTag(occurrenceTag).assertTextContains("共享每周课", substring = true)
        clickTag(occurrenceTag, scroll = true)
        awaitTag("record-readonly-banner")
        compose.onNodeWithTag("edit-record").assertDoesNotExist()
        assertEquals(series, runBlocking { sources.fixedEvents.findEventById(series.id) })
    }

    @Test
    fun occurrenceMovedFromActiveSeriesToArchivedWorkspaceIsReadOnly() {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.now(zone).plusDays(1)
        val first = today.minusWeeks(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val movedStart = today.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val (archived, series, moved) = runBlocking {
            val activeWorkspace = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "进行中的原课程")
            val targetWorkspace = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "已归档的目标课程")
            val original = sources.fixedEvents.createEvent(
                FixedEvent(
                    newLocalId(), "原系列课程", first, first + 3_600_000L,
                    workspaceId = activeWorkspace.id, repeatWeekdays = setOf(today.dayOfWeek.value),
                    repeatUntil = today.plusWeeks(1).toString(),
                ),
            )
            val exception = sources.fixedEvents.createEvent(
                FixedEvent(
                    newLocalId(), "移动后的课次", movedStart, movedStart + 3_600_000L,
                    workspaceId = targetWorkspace.id, seriesId = original.id,
                    originalDate = today.toString(), isOverride = true,
                ),
            )
            sources.workspaces.archiveWorkspace(targetWorkspace.id)
            Triple(targetWorkspace, original, exception)
        }
        startApp()
        clickTag("nav-workspaces")
        awaitEnabledTag("workspace-status-ARCHIVED")
        clickTag("workspace-status-ARCHIVED")
        awaitTag("workspace-card-${archived.id}")
        clickTag("workspace-card-${archived.id}")
        val occurrenceTag = "overview-event-${series.id}@$today"
        awaitTag(occurrenceTag)
        compose.onNodeWithTag(occurrenceTag).assertTextContains("移动后的课次", substring = true)
        clickTag(occurrenceTag, scroll = true)
        awaitTag("record-readonly-banner")
        compose.onNodeWithTag("edit-record").assertDoesNotExist()
        assertEquals(series, runBlocking { sources.fixedEvents.findEventById(series.id) })
        assertEquals(moved, runBlocking { sources.fixedEvents.findEventById(moved.id) })
    }

    @Test
    fun editingAnExistingOccurrencePreservesItsOwnReminder() {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.now(zone).plusDays(1)
        val first = today.minusWeeks(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val changedStart = today.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val (course, series, exception) = runBlocking {
            val workspace = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "例外课程")
            val original = sources.fixedEvents.createEvent(
                FixedEvent(
                    newLocalId(), "系列课程", first, first + 3_600_000L, workspaceId = workspace.id,
                    reminderOffsetMinutes = 5, repeatWeekdays = setOf(today.dayOfWeek.value), repeatUntil = today.plusWeeks(1).toString(),
                ),
            )
            val occurrence = sources.fixedEvents.createEvent(
                FixedEvent(
                    newLocalId(), "本次课程", changedStart, changedStart + 3_600_000L,
                    workspaceId = workspace.id, reminderOffsetMinutes = 30, seriesId = original.id,
                    originalDate = today.toString(), isOverride = true,
                ),
            )
            Triple(workspace, original, occurrence)
        }
        startApp()
        clickTag("nav-workspaces")
        awaitEnabledTag("workspace-create-btn")
        clickTag("workspace-card-${course.id}")
        val tag = "overview-event-${series.id}@$today"
        awaitTag(tag)
        clickTag(tag, scroll = true)
        awaitTag("edit-record")
        compose.onNodeWithText("提前 30 分钟").assertExists()
        clickTag("edit-record")
        awaitTag("event-edit-title")
        compose.onNodeWithTag("event-edit-title").performTextReplacement("已修改本次")
        clickTag("event-edit-save")
        awaitTag("event-scope-this")
        clickTag("event-scope-this")
        compose.waitUntil(5_000) {
            runBlocking { sources.fixedEvents.findEventById(exception.id)?.title == "已修改本次" }
        }
        assertEquals(30, runBlocking { sources.fixedEvents.findEventById(exception.id)?.reminderOffsetMinutes })
        assertEquals(5, runBlocking { sources.fixedEvents.findEventById(series.id)?.reminderOffsetMinutes })
    }

    @Test
    fun overviewKanbanScheduleJumpAndGlobalEntryReadOriginalRecordsAndKeepScrollAfterReturning() {
        val fixture = runBlocking {
            val course = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "数据库")
            val project = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "其他项目")
            val task = sources.tasks.createTask(
                Task(newLocalId(), "同一任务", description = "原记录说明", workspaceId = course.id),
            )
            val datedTask = sources.tasks.createTask(
                Task(
                    newLocalId(), "有截止任务", workspaceId = course.id,
                    deadlineDate = LocalDate.now(ZoneId.of("Asia/Shanghai")).plusDays(2).toString(),
                ),
            )
            val otherTask = sources.tasks.createTask(Task(newLocalId(), "其他项目任务", workspaceId = project.id))
            val independentTask = sources.tasks.createTask(Task(newLocalId(), "独立任务"))
            val start = Instant.now().toEpochMilli() + 60_000
            val event = sources.fixedEvents.createEvent(
                FixedEvent(
                    newLocalId(), "数据库研讨", start, start + 3_600_000,
                    description = "教室 A", workspaceId = course.id,
                ),
            )
            // 增加多条固定事件使右栏产生真实可滚动距离，严格复验返回后像素级滚动还原
            repeat(8) { idx ->
                sources.fixedEvents.createEvent(
                    FixedEvent(
                        newLocalId(), "研讨安排 ${idx + 1}", start + (idx + 2) * 3_600_000L, start + (idx + 3) * 3_600_000L,
                        workspaceId = course.id,
                    ),
                )
            }
            val otherEvent = sources.fixedEvents.createEvent(
                FixedEvent(newLocalId(), "其他项目日程", start, start + 60_000, workspaceId = project.id),
            )
            val independentEvent = sources.fixedEvents.createEvent(
                FixedEvent(newLocalId(), "独立日程", start, start + 60_000),
            )
            val ownSession = sources.workSessions.createWorkSession(
                WorkSession(
                    newLocalId(), task.id, start + 40_000_000L, start + 43_600_000L,
                    ownerUserId = LOCAL_ACTOR_ID, note = "我的复习计划",
                ),
            )
            val anotherOwnersSession = sources.workSessions.createWorkSession(
                WorkSession(newLocalId(), task.id, start, start + 60_000, ownerUserId = newLocalId(), note = "其他人的私人记录"),
            )
            val otherWorkspaceSession = sources.workSessions.createWorkSession(
                WorkSession(newLocalId(), otherTask.id, start, start + 60_000),
            )
            val independentSession = sources.workSessions.createWorkSession(
                WorkSession(newLocalId(), independentTask.id, start, start + 60_000),
            )
            OverviewFixture(
                course.id, task, datedTask.id, otherTask.id, independentTask.id, event, ownSession,
                listOf(anotherOwnersSession.id, otherWorkspaceSession.id, independentSession.id),
                listOf(otherEvent.id, independentEvent.id),
            )
        }
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-task-${fixture.task.id}")
        clickTag("schedule-task-${fixture.task.id}")
        awaitTag("schedule-drawer-editor")
        clickTag("schedule-editor-open-record")
        awaitTag("record-title")
        compose.onNodeWithTag("record-title").assertTextEquals(fixture.task.title)
        compose.onNodeWithText("原记录说明").assertExists()
        compose.onNodeWithText("数据库").assertExists()
        clickTag("record-back")

        clickTag("nav-workspaces")
        awaitEnabledTag("workspace-create-btn")
        compose.onNodeWithTag("workspace-search").performTextInput("数据库")
        clickTag("workspace-card-${fixture.courseId}")
        awaitTag("overview-task-${fixture.task.id}")
        compose.onNodeWithTag("overview-task-${fixture.otherTaskId}").assertDoesNotExist()
        compose.onNodeWithTag("overview-task-${fixture.independentTaskId}").assertDoesNotExist()
        fixture.hiddenEventIds.forEach { compose.onNodeWithTag("overview-event-$it").assertDoesNotExist() }
        fixture.hiddenSessionIds.forEach { compose.onNodeWithTag("overview-session-$it").assertDoesNotExist() }

        // 验证切换至「看板」模式时自动收起右栏并渲染三列看板，切回「列表」恢复双栏
        clickTag("overview-task-mode-KANBAN")
        awaitTag("workspace-kanban-board")
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("workspace-context-panel").fetchSemanticsNodes().isEmpty() }
        compose.waitForIdle()
        compose.onNodeWithTag("overview-plan-${fixture.task.id}").assertIsEnabled()
        compose.onNodeWithTag("overview-toggle-task-${fixture.task.id}").assertIsEnabled()
        screenshot("workspace-kanban")
        clickTag("overview-task-mode-LIST")
        awaitTag("workspace-context-panel")

        clickTag("overview-status-TODO")
        awaitTag("overview-deadline-NO_DEADLINE")
        clickTag("overview-deadline-NO_DEADLINE")
        awaitTag("overview-task-${fixture.task.id}")
        compose.onNodeWithTag("overview-task-${fixture.datedTaskId}").assertDoesNotExist()
        clickTag("overview-task-${fixture.task.id}")
        awaitTag("record-title")
        compose.onNodeWithTag("record-title").assertTextEquals(fixture.task.title)
        clickTag("edit-record")
        compose.onNodeWithTag("task-edit-title").performTextReplacement("已更新同一任务")
        compose.onNodeWithTag("task-edit-description").performTextReplacement("更新后的原记录说明")
        clickTag("task-edit-save")
        awaitTagText("record-title", "已更新同一任务")
        clickTag("record-back")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("overview-task-${fixture.task.id}") and hasText("已更新同一任务", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("overview-status-TODO").assertIsSelected()
        compose.onNodeWithTag("overview-deadline-NO_DEADLINE").assertIsSelected()
        compose.onNodeWithTag("overview-task-${fixture.datedTaskId}").assertDoesNotExist()
        screenshot("overview")

        clickTag("overview-event-${fixture.event.id}", scroll = true)
        awaitTag("record-title")
        compose.onNodeWithTag("record-title").assertTextEquals("数据库研讨")
        compose.onNodeWithText("教室 A").assertExists()
        compose.onNodeWithTag("edit-record").assertExists()
        clickTag("record-back")

        awaitTag("overview-toggle-schedule")
        compose.onNodeWithTag("overview-session-${fixture.ownSession.id}").assertDoesNotExist()
        clickTag("overview-toggle-schedule", scroll = true)
        awaitTag("overview-session-${fixture.ownSession.id}")
        awaitEnabledTag("workspace-refresh")
        compose.onNodeWithTag("overview-session-${fixture.ownSession.id}").performScrollTo()
        compose.waitForIdle()
        // 工作时段条目应显示真实关联任务标题而非笼统文字
        compose.onNodeWithTag("overview-session-${fixture.ownSession.id}")
            .assertTextContains("已更新同一任务", substring = true)
        val scheduleScrollPosition = detailScrollPosition()
        assertTrue("右栏日程区域应处于向下滚动后的位置", scheduleScrollPosition > 0f)
        screenshot("overview-schedule")

        clickTag("overview-session-${fixture.ownSession.id}")
        awaitTag("record-title")
        compose.onNodeWithTag("record-title").assertTextEquals("已更新同一任务")
        compose.onNodeWithText("我的复习计划").assertExists()
        compose.onNodeWithTag("session-open-task").assertExists()
        compose.onNodeWithText("其他人的私人记录").assertDoesNotExist()
        clickTag("record-back")
        awaitTag("overview-task-${fixture.task.id}")
        awaitEnabledTag("workspace-refresh")
        compose.waitForIdle()
        assertEquals(
            "从工作时段详情返回后保留右栏滚动位置",
            scheduleScrollPosition.toDouble(),
            detailScrollPosition().toDouble(),
            1.0,
        )
        compose.onNodeWithTag("overview-status-TODO").assertIsSelected()
        compose.onNodeWithTag("overview-deadline-NO_DEADLINE").assertIsSelected()

        // 验证点击「日程 ↗」跳转全局日程工作台并自动聚焦当前工作区筛选
        compose.onNodeWithTag("overview-open-schedule").performScrollTo()
        clickTag("overview-open-schedule")
        awaitTag("schedule-filter-${fixture.courseId}")
        compose.onNodeWithTag("schedule-filter-${fixture.courseId}").assertIsSelected()
        clickTag("titlebar-back")

        awaitTag("workspace-back")
        clickTag("workspace-back")
        compose.onNodeWithTag("workspace-search").assertTextContains("数据库")

        clickTag("nav-schedule")
        awaitTag("schedule-task-${fixture.task.id}")
        compose.onNodeWithText(fixture.task.title).assertDoesNotExist()
        clickTag("schedule-task-${fixture.task.id}")
        awaitTag("schedule-drawer-editor")
        clickTag("schedule-editor-open-record")
        awaitTag("record-title")
        compose.onNodeWithTag("record-title").assertTextEquals("已更新同一任务")
        compose.onNodeWithText("更新后的原记录说明").assertExists()
        compose.onNodeWithText("数据库").assertExists()
        assertEquals(4, runBlocking { sources.tasks.listTasks().size })
        assertEquals(fixture.courseId, runBlocking { sources.tasks.findTaskById(fixture.task.id)?.workspaceId })
        assertEquals("已更新同一任务", runBlocking { sources.tasks.findTaskById(fixture.task.id)?.title })
        assertEquals(null, runBlocking { sources.tasks.findTaskById(fixture.independentTaskId)?.workspaceId })

        val reopened = openDesktopDatabase(directory.resolve("test.db"))
        try {
            val persisted = LocalDataSources(reopened)
            assertEquals(
                fixture.event,
                runBlocking { persisted.fixedEvents.findEventById(fixture.event.id) },
            )
            assertEquals(
                fixture.task.copy(title = "已更新同一任务", description = "更新后的原记录说明"),
                runBlocking { persisted.tasks.findTaskById(fixture.task.id) },
            )
        } finally {
            reopened.close()
        }
    }

    @Test
    fun workspaceResourcesDrillDownSaveOriginalRecordsAndKeepListContext() {
        val course = runBlocking {
            val local = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "资料课程")
            val other = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "其他工作区")
            repeat(3) { index ->
                sources.resources.createResource(local.id, "原有资料 ${index + 1}", null, ResourceKind.TEXT, textContent = "正文")
            }
            sources.resources.createResource(other.id, "其他工作区资料", null, ResourceKind.TEXT, textContent = "隔离")
            local
        }
        startApp()
        clickTag("nav-workspaces")
        awaitEnabledTag("workspace-create-btn")
        clickTag("workspace-card-${course.id}")
        awaitEnabledTag("workspace-refresh")
        awaitTagText("resource-count", "资料 · 3")
        compose.onNodeWithTag("resource-open-all").performScrollTo()
        clickTag("resource-open-all")

        // 右栏平滑切入「全部资料」二级视图，左栏任务面板保持同时可见
        awaitTag("resource-search")
        compose.onNodeWithTag("workspace-tasks-panel").assertExists()
        compose.onNodeWithTag("resource-search").performTextInput("复验")
        clickTag("resource-create")
        compose.onNodeWithTag("resource-name").performTextInput("复验资料")
        compose.onNodeWithTag("resource-url").performTextInput("file:///local.txt")
        clickTag("resource-save")
        awaitTag("resource-save-error")
        assertEquals(3, runBlocking { sources.resources.listResourcesByWorkspace(course.id).size })
        compose.onNodeWithTag("resource-url").performTextReplacement("https://example.org/notes")
        clickTag("resource-save")
        awaitTag("resource-record-url")
        compose.onNodeWithTag("resource-record-url").assertTextEquals("https://example.org/notes")
        // 资料详情页零噪音验证：移除旧版“已保存到本地”与浏览器说教提示
        compose.onNodeWithText("已保存到本地", substring = true).assertDoesNotExist()
        val saved = runBlocking { sources.resources.listResourcesByWorkspace(course.id).single { it.name == "复验资料" } }

        clickTag("resource-edit")
        clickTag("resource-kind-TEXT")
        compose.onNodeWithTag("resource-name").performTextReplacement("复验资料已更新")
        compose.onNodeWithTag("resource-text").performTextInput("编辑后的资料正文")
        clickTag("resource-save")
        awaitTag("resource-record-text")
        compose.onNodeWithTag("resource-record-text").assertTextEquals("编辑后的资料正文")

        clickTag("resource-back")
        awaitTagText("resource-${saved.id}", "复验资料已更新")
        compose.onNodeWithTag("resource-search").assertTextContains("复验")
        val linked = runBlocking {
            val task = sources.tasks.createTask(Task(title = "需先解除的任务", workspaceId = course.id))
            sources.resources.replaceTaskLinks(task.id, setOf(saved.id))
            task
        }
        clickTag("resource-delete-${saved.id}", scroll = true)
        awaitTag("resource-delete-cancel")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("需先解除的任务", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("resource-delete-confirm").assertDoesNotExist()
        screenshot("resource-delete-linked")
        clickTag("resource-delete-cancel")
        runBlocking { sources.resources.replaceTaskLinks(linked.id, emptySet()) }
        compose.onNodeWithText("其他工作区资料").assertDoesNotExist()

        // 从右栏二级视图返回概览态，摘要最多展示最近 3 条
        clickTag("workspace-resources-back")
        awaitTagText("resource-count", "资料 · 4")
        val records = runBlocking { sources.resources.listResourcesByWorkspace(course.id) }
        assertEquals(4, records.size)
        compose.onNodeWithTag("resource-count").assertTextEquals("资料 · 4")
        compose.onNodeWithTag("resource-${records.last().id}").assertDoesNotExist()
        clickTag("resource-${saved.id}", scroll = true)
        awaitTag("resource-record-text")
        compose.onNodeWithTag("resource-record-title").assertTextEquals("复验资料已更新")
        screenshot("overview-resource")

        val reopened = openDesktopDatabase(directory.resolve("test.db"))
        try {
            assertEquals(
                records.single { it.id == saved.id },
                runBlocking { LocalDataSources(reopened).resources.findResourceById(saved.id) },
            )
        } finally {
            reopened.close()
        }
        clickTag("resource-delete")
        awaitTag("resource-delete-confirm")
        screenshot("resource-delete-confirm")
        clickTag("resource-delete-confirm")
        awaitTagText("resource-count", "资料 · 3")
        assertEquals(null, runBlocking { sources.resources.findResourceById(saved.id) })
    }
}

private data class OverviewFixture(
    val courseId: String,
    val task: Task,
    val datedTaskId: String,
    val otherTaskId: String,
    val independentTaskId: String,
    val event: FixedEvent,
    val ownSession: WorkSession,
    val hiddenSessionIds: List<String>,
    val hiddenEventIds: List<String>,
)

private class OverviewTestOwner : LifecycleOwner, ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    override val viewModelStore = ViewModelStore()
}
