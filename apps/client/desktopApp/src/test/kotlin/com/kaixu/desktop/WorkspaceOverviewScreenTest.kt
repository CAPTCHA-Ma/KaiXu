package com.kaixu.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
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
import androidx.room.execSQL
import androidx.room.useWriterConnection
import com.kaixu.app.di.AppGraph
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.entity.LOCAL_ACTOR_ID
import com.kaixu.data.datasource.local.entity.newLocalId
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.FixedEventTarget
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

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

    private fun awaitEnabledTag(tag: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitEnabled(text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitTagText(tag: String, text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag(tag) and hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun detailScrollPosition(): Float =
        compose.onNodeWithTag("workspace-detail-scroll").fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun screenshot(name: String) {
        val image = compose.onRoot().captureToImage()
        val output = File("build/reports/workspaces/$name.png")
        output.parentFile.mkdirs()
        Image.makeFromBitmap(image.asSkiaBitmap()).use {
            output.writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
    }

    private fun startApp() {
        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner) {
                    Box(Modifier.fillMaxSize()) {
                        DesktopApp(AppGraph(sources), localDataSources = sources)
                    }
                }
            }
        }
    }

    @Test
    fun weeklyOccurrencesOpenUnifiedEventDetailMoveAndCancelOnSelectedDateAndSurviveReopeningRoom() {
        val zone = ZoneId.of("Asia/Shanghai")
        val today = LocalDate.now(zone)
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
        val now = System.currentTimeMillis()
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
        val today = LocalDate.now(zone)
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
        val today = LocalDate.now(zone)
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
        val today = LocalDate.now(zone)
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
        val today = LocalDate.now(zone)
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
