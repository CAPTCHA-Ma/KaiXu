package com.kaixu.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import com.kaixu.data.datasource.local.entity.LOCAL_ACTOR_ID
import com.kaixu.data.datasource.local.entity.newLocalId
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.presentation.theme.KaiXuPaletteId
import com.kaixu.desktop.presentation.theme.KaiXuTheme
import com.kaixu.desktop.presentation.theme.KaiXuThemeStore
import com.kaixu.desktop.presentation.ui.scheduling.CalendarDayUiColumn
import com.kaixu.desktop.presentation.ui.scheduling.CalendarScopeMode
import com.kaixu.desktop.presentation.ui.scheduling.CalendarStreamPreview
import com.kaixu.desktop.preview.seedDesktopCalendarShowcase
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class LocalScheduleScreenTest {
    @get:Rule val compose = createComposeRule()
    private val owner = ScheduleTestOwner()
    private val visible = mutableStateOf(true)
    private val directory = Files.createTempDirectory("kaixu-schedule-ui").toFile()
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

    private fun clickTag(tag: String, scroll: Boolean = false) {
        val node = compose.onNodeWithTag(tag)
        if (scroll) node.performScrollTo()
        node.performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitTagGone(tag: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun startApp(fixedDesktopSize: Boolean = false) {
        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner) {
                    val modifier = if (fixedDesktopSize) {
                        Modifier.width(1180.dp).height(800.dp)
                    } else {
                        Modifier.fillMaxSize()
                    }
                    Box(modifier) {
                        DesktopApp(AppGraph(sources), localDataSources = sources)
                    }
                }
            }
        }
    }

    private fun screenshot(name: String, target: SemanticsNodeInteraction? = null) {
        val dir = System.getProperty("kaixu.screenshotDir")
            ?: System.getenv("KAIXU_SCREENSHOT_DIR")
            ?: return
        val bitmap = (target ?: compose.onAllNodes(isRoot()).onFirst()).captureToImage().asSkiaBitmap()
        val output = File(dir, "calendar-$name.png")
        output.parentFile.mkdirs()
        Image.makeFromBitmap(bitmap).use { output.writeBytes(requireNotNull(it.encodeToData()).bytes) }
    }

    private fun at(hour: Int): Long =
        LocalDate.now(zone).atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun openOccurrenceRecord(captureDrawer: Boolean = false) {
        awaitTag("schedule-drawer-editor")
        compose.onNodeWithTag("schedule-editor-date").assertExists()
        compose.onNodeWithTag("schedule-editor-repeat-until").assertExists()
        compose.onNodeWithTag("schedule-editor-save").assertIsNotEnabled()
        compose.onNodeWithTag("schedule-editor-save").assertExists()
        compose.onNodeWithText("重复课次").assertDoesNotExist()
        if (captureDrawer) screenshot("recurring-drawer")
        clickTag("schedule-editor-open-record")
        awaitTag("record-title")
    }

    @Test
    fun lifecycleCalendarMovesTheSameCardAndRejectsStaleEdits() {
        val original = runBlocking {
            val task = sources.tasks.createTask("整理实验结论")
            sources.workSessions.createWorkSession(WorkSession(newLocalId(), task.id, at(9), at(10), note = "核对图表"))
        }
        startApp()
        clickTag("nav-schedule")
        val entry = "schedule-entry-${original.id}"
        awaitTag(entry)
        clickTag(entry)
        awaitTag("schedule-drawer-editor")
        compose.onNodeWithTag("schedule-manage-session").assertDoesNotExist()
        awaitTag("session-lock")
        clickTag("session-lock")
        compose.waitUntil(5_000) {
            runBlocking { sources.workSessions.findWorkSessionById(original.id)?.isLocked == true }
        }
        clickTag("session-lock")
        compose.waitUntil(5_000) {
            runBlocking { sources.workSessions.findWorkSessionById(original.id)?.isLocked == false }
        }
        awaitTag("session-manage-edit")
        compose.onNodeWithText("智能调整").assertIsDisplayed()
        clickTag("session-manage-edit")
        awaitTag("session-smart-adjust-panel")
        awaitTag("plan-start")
        compose.onNodeWithTag("plan-start").performTextReplacement("2100")
        clickTag("schedule-editor-save")
        awaitTag("schedule-drawer-task-list")
        awaitTag(entry)
        compose.waitUntil(5_000) { compose.onNodeWithTag(entry).isDisplayed() }
        val moved = original.copy(startsAt = at(21), endsAt = at(22))
        assertEquals(moved, runBlocking { sources.workSessions.findWorkSessionById(original.id) })
        clickTag(entry)
        awaitTag("schedule-editor-description")
        compose.onNodeWithTag("schedule-editor-description").performTextReplacement("本地修改")
        val latest = moved.copy(note = "已从另一视图调整")
        runBlocking { sources.workSessions.updateWorkSession(latest) }
        clickTag("schedule-editor-save")
        awaitTag("schedule-editor-error")
        compose.onNodeWithTag("schedule-editor-description").assertTextContains("本地修改")
        assertEquals(latest, runBlocking { sources.workSessions.findWorkSessionById(original.id) })
        clickTag("schedule-editor-back")
        awaitTag("schedule-editor-discard")
        clickTag("schedule-editor-discard")
        awaitTag("schedule-drawer-task-list")
    }

    @Test
    fun archivedCalendarLetsMeMoveAndCancelExistingTimeWithoutChangingTheTask() {
        val (task, session) = runBlocking {
            val project = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "上学期课程设计")
            val task = sources.tasks.createTask(Task(title = "整理项目交接文档", workspaceId = project.id, estimatedMinutes = 120))
            val session = sources.workSessions.createWorkSession(WorkSession(newLocalId(), task.id, at(9), at(10)))
            assertTrue(sources.workspaces.archiveWorkspace(project.id))
            task to session
        }
        startApp()
        clickTag("nav-schedule")
        val entry = "schedule-entry-${session.id}"
        fun openSessionDrawer() {
            awaitTag(entry)
            clickTag(entry)
            awaitTag("schedule-drawer-editor")
            compose.onNodeWithTag("schedule-manage-session").assertDoesNotExist()
            awaitTag("session-manage-cancel")
        }
        openSessionDrawer()
        clickTag("session-manage-edit")
        awaitTag("session-smart-adjust-panel")
        awaitTag("plan-start")
        compose.onNodeWithTag("estimate-open").assertDoesNotExist()
        compose.onNodeWithTag("plan-start").performTextReplacement("11:00")
        clickTag("schedule-editor-save")
        awaitTag("schedule-drawer-task-list")
        assertEquals(at(11), runBlocking { sources.workSessions.findWorkSessionById(session.id)?.startsAt })
        openSessionDrawer()
        clickTag("session-manage-cancel")
        awaitTag("session-cancel-confirm")
        clickTag("session-cancel-confirm")
        awaitTagGone(entry)
        assertEquals(task, runBlocking { sources.tasks.findTaskById(task.id) })
    }

    @Test
    fun lifecycleCalendarUsesSameFutureDecisionAndClosesRetainedSession() {
        val (task, session) = runBlocking {
            val task = sources.tasks.createTask("完成课程汇报")
            task to sources.workSessions.createWorkSession(WorkSession(
                newLocalId(), task.id, at(10) + 86_400_000L, at(11) + 86_400_000L, note = "回顾课堂反馈",
            ))
        }
        startApp()
        clickTag("nav-schedule")
        val check = "schedule-task-check-${task.id}"
        awaitTag(check)
        clickTag(check)
        awaitTag("task-future-${session.id}")
        clickTag("task-complete-keep-future")
        awaitTagGone(check)
        assertEquals(session, runBlocking { sources.workSessions.findWorkSessionById(session.id) })
        if (LocalDate.now(zone).dayOfWeek.value == 7) clickTag("schedule-next-week")
        val entry = "schedule-entry-${session.id}"
        awaitTag(entry)
        clickTag(entry)
        awaitTag("schedule-drawer-editor")
        compose.onNodeWithTag("schedule-manage-session").assertDoesNotExist()
        awaitTag("session-manage-cancel")
        compose.onNodeWithTag("session-manage-edit").assertDoesNotExist()
        clickTag("session-manage-cancel")
        awaitTag("session-cancel-confirm")
        clickTag("session-cancel-confirm")
        awaitTagGone(entry)
        assertEquals(TaskStatus.COMPLETED, runBlocking { sources.tasks.findTaskById(task.id) }?.status)
    }

    @Test
    fun calendarSlotPreservesSelectedHourAndDoesNotOfferArchivedTasks() {
        val (active, archived) = runBlocking {
            val project = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "旧项目")
            val old = sources.tasks.createTask(Task(title = "旧任务", workspaceId = project.id))
            sources.workspaces.archiveWorkspace(project.id)
            sources.tasks.createTask(Task(title = "写实验报告")) to old
        }
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-task-${archived.id}")
        compose.onNodeWithTag("schedule-task-plan-${archived.id}").assertDoesNotExist()
        compose.onNodeWithTag("schedule-task-schedule-${archived.id}").assertDoesNotExist()
        val today = LocalDate.now(zone)
        val slot = "schedule-slot-$today-16"
        awaitTag(slot)
        clickTag(slot)
        awaitTag("schedule-editor-kind-session")
        clickTag("schedule-editor-kind-session")
        awaitTag("schedule-editor-task-${active.id}")
        compose.onNodeWithTag("schedule-editor-task-${archived.id}").assertDoesNotExist()
        clickTag("schedule-editor-task-${active.id}")
        compose.onNodeWithTag("schedule-editor-description").performTextReplacement("  写第一节  ")
        clickTag("schedule-editor-plan")
        awaitTag("plan-start")
        compose.onNodeWithTag("plan-start").assertTextContains("16:00")
        compose.onNodeWithTag("plan-end").assertTextContains("17:00")
        compose.onNodeWithTag("plan-note").assertTextContains("写第一节", substring = true)
        compose.onNodeWithTag("plan-duration").assertDoesNotExist()
        compose.onNodeWithTag("plan-today").assertDoesNotExist()
        compose.onNodeWithTag("plan-end").performTextReplacement("17:30")
        clickTag("plan-dismiss")
        clickTag("plan-discard")
        awaitTagGone("plan-dialog")
        compose.onNodeWithTag("schedule-editor-description").assertTextContains("写第一节", substring = true)
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
        clickTag("schedule-editor-plan")
        awaitTag("plan-start")
        compose.onNodeWithTag("plan-start").assertTextContains("16:00")
        compose.onNodeWithTag("plan-end").performTextReplacement("17:30")
        compose.onNodeWithTag("plan-end").assertTextContains("17:30")
        clickTag("plan-save")
        awaitTagGone("plan-dialog")
        val saved = runBlocking { sources.workSessions.listWorkSessions().single() }
        assertEquals("写第一节", saved.note)
        assertEquals(active.id, saved.taskId)
        assertEquals(at(16), saved.startsAt)
        assertEquals(at(17) + 30 * 60_000L, saved.endsAt)
        awaitTag("schedule-entry-${saved.id}")
        compose.onNodeWithTag("schedule-entry-${saved.id}").assertIsDisplayed()
        clickTag("schedule-entry-${saved.id}")
        awaitTag("schedule-editor-open-record")
        screenshot("planned-session")
        compose.onNodeWithTag("schedule-editor-description").assertTextContains("写第一节")
        compose.onNodeWithTag("schedule-editor-save").assertIsNotEnabled()
        clickTag("schedule-editor-open-record")
        awaitTag("session-open-task")
        compose.onNodeWithTag("record-title").assertTextEquals(active.title)
    }

    @Test
    fun batchCalendarSavesEverySlotOnceAfterExplicitConfirmation() {
        val task = runBlocking {
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "组会", at(14), at(15)))
            sources.tasks.createTask(Task(title = "逐条修订报告", estimatedMinutes = 120))
        }
        startApp()
        clickTag("nav-schedule")
        val today = LocalDate.now(zone)
        val action = "schedule-task-plan-${task.id}"
        awaitTag(action)
        clickTag(action)
        awaitTag("plan-start")
        compose.onNodeWithTag("plan-duration").assertDoesNotExist()
        compose.onNodeWithTag("plan-date-date-year").performTextReplacement(today.year.toString().padStart(4, '0'))
        compose.onNodeWithTag("plan-date-date-month").performTextReplacement(today.monthValue.toString().padStart(2, '0'))
        compose.onNodeWithTag("plan-date-date-day").performTextReplacement(today.dayOfMonth.toString().padStart(2, '0'))
        compose.onNodeWithTag("plan-start").performTextReplacement("1430")
        compose.onNodeWithTag("plan-end").performTextReplacement("1530")
        compose.onNodeWithTag("plan-note").performTextReplacement("核对修订意见")
        clickTag("plan-save")
        awaitTag("record-conflict-confirm")
        compose.onNode(hasAnyAncestor(hasTestTag("session-review")) and hasText("组会")).assertExists()
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
        clickTag("record-conflict-confirm")
        awaitTagGone("record-conflict-confirm")
        val rows = runBlocking { sources.workSessions.listWorkSessionsByTask(task.id) }
        assertEquals(1, rows.size)
        assertEquals(at(14) + 30 * 60_000L, rows.single().startsAt)
        assertEquals(at(15) + 30 * 60_000L, rows.single().endsAt)
        assertEquals("核对修订意见", rows.single().note)
        assertTrue(rows.single().overlapConfirmed)
        awaitTag("schedule-entry-${rows.single().id}")
        compose.onNodeWithTag("schedule-entry-${rows.single().id}").assertIsDisplayed()
        screenshot("planned-batch")
    }

    @Test
    fun schedulingFromTaskListKeepsInvalidDraftAndConfirmsOverlapAndDeadlineBeforeSaving() {
        val task = runBlocking {
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "课程", at(10), at(11)))
            sources.tasks.createTask(Task(title = "复习", deadlineAt = at(10), estimatedMinutes = 180))
        }
        startApp()
        clickTag("nav-schedule")
        val action = "schedule-task-plan-${task.id}"
        awaitTag(action)
        clickTag(action)
        awaitTag("plan-start")
        compose.onNodeWithTag("plan-choice-0").assertDoesNotExist()
        compose.onNodeWithTag("plan-start").performTextReplacement("10:00")
        compose.onNodeWithTag("plan-end").performTextReplacement("09:00")
        clickTag("plan-save")
        awaitTag("plan-error")
        compose.onNodeWithTag("plan-start").assertTextContains("10:00")
        compose.onNodeWithTag("plan-end").performTextReplacement("11:00")
        compose.onNodeWithTag("plan-summary").assertTextContains("与日程重叠，且晚于截止时间", substring = true)
        clickTag("plan-save")
        awaitTag("record-conflict-confirm")
        compose.onNodeWithText("固定事件重叠").assertExists()
        compose.onNodeWithText("晚于关联任务截止").assertExists()
        assertTrue(runBlocking { sources.workSessions.listWorkSessions() }.isEmpty())
        compose.onNodeWithText("返回微调").performClick()
        awaitTag("plan-end")
        compose.onNodeWithTag("plan-end").assertTextContains("11:00")
        clickTag("plan-save")
        awaitTag("record-conflict-confirm")
        clickTag("record-conflict-confirm")
        awaitTagGone("record-conflict-confirm")
        val saved = runBlocking { sources.workSessions.listWorkSessions().single() }
        assertEquals(task.id, saved.taskId)
        assertTrue(saved.overlapConfirmed)
        assertEquals(at(10), saved.startsAt)
        assertEquals(at(11), saved.endsAt)
        awaitTag("schedule-entry-${saved.id}")
    }

    @Test
    fun recurringOccurrenceEditsItsSelectedDateAndPreservesExceptionFields() {
        val today = LocalDate.now(zone)
        val first = today.minusWeeks(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val (series, exception) = runBlocking {
            val workspace = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "课程")
            val event = sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "系列课程", first, first + 3_600_000L,
                workspaceId = workspace.id, reminderOffsetMinutes = 5,
                repeatWeekdays = setOf(today.dayOfWeek.value), repeatUntil = today.plusWeeks(1).toString(),
            ))
            val override = sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "本次课程", at(10), at(11), description = "本次说明",
                workspaceId = workspace.id, reminderOffsetMinutes = 30,
                seriesId = event.id, originalDate = today.toString(), isOverride = true,
            ))
            event to override
        }
        startApp()
        clickTag("nav-schedule")
        val occurrenceTag = "schedule-entry-${exception.id}"
        awaitTag(occurrenceTag)
        clickTag(occurrenceTag)
        awaitTag("schedule-editor-title")
        compose.onNodeWithTag("schedule-editor-title").assertTextEquals("本次课程")
        compose.onNodeWithTag("schedule-editor-description").assertTextEquals("本次说明")
        compose.onNodeWithTag("schedule-editor-reminder-30").assertIsSelected()
        compose.onNodeWithTag("schedule-editor-weekday-${today.dayOfWeek.value}").assertIsSelected()
        compose.onNodeWithTag("schedule-editor-repeat-until").assertTextEquals(today.plusWeeks(1).toString())
        openOccurrenceRecord(captureDrawer = true)
        compose.onNodeWithText("提前 30 分钟").assertExists()
        clickTag("edit-record")
        awaitTag("event-edit-title")
        compose.onNodeWithTag("event-edit-title").assertTextContains("本次课程")
        compose.onNodeWithTag("event-edit-description").assertTextContains("本次说明")
        compose.onNodeWithTag("event-edit-date").assertTextEquals(today.toString())
        compose.onNodeWithTag("event-edit-start").assertTextEquals("10:00")
        compose.onNodeWithTag("event-edit-title").performTextReplacement("更新本次课程")
        clickTag("event-edit-save")
        awaitTag("event-scope-this")
        clickTag("event-scope-this")
        compose.waitUntil(5_000) {
            runBlocking { sources.fixedEvents.findEventById(exception.id)?.title == "更新本次课程" }
        }
        val saved = runBlocking { sources.fixedEvents.findEventById(exception.id) }
        assertEquals("本次说明", saved?.description)
        assertEquals(30, saved?.reminderOffsetMinutes)
        assertEquals("系列课程", runBlocking { sources.fixedEvents.findEventById(series.id)?.title })
    }

    @Test
    fun cancellingRecurringOccurrenceKeepsSeriesAndOtherDates() {
        val today = LocalDate.now(zone)
        val first = today.minusWeeks(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val series = runBlocking {
            sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "周课程", first, first + 3_600_000L,
                repeatWeekdays = setOf(today.dayOfWeek.value), repeatUntil = today.plusWeeks(1).toString(),
            ))
        }
        startApp()
        clickTag("nav-schedule")
        val tag = "schedule-entry-${series.id}"
        awaitTag(tag)
        clickTag("schedule-next-week")
        val following = today.plusWeeks(1)
        awaitTag("schedule-day-$following")
        awaitTag(tag)
        clickTag(tag)
        openOccurrenceRecord()
        clickTag("edit-record")
        awaitTag("event-edit-start")
        compose.onNodeWithTag("event-edit-date").assertTextEquals(following.toString())
        compose.onNodeWithTag("event-edit-start").assertTextEquals("09:00")
        clickTag("event-edit-cancel")
        clickTag("record-overflow-menu")
        clickTag("event-delete-action")
        awaitTag("event-scope-this")
        compose.onNodeWithTag("event-scope-future").assertExists()
        clickTag("event-scope-this")
        compose.waitUntil(5_000) {
            runBlocking { sources.fixedEvents.listOverridesIncludingDeleted().any {
                it.seriesId == series.id && it.originalDate == following.toString() && it.isCancelled
            } }
        }
        assertNotNull(runBlocking { sources.fixedEvents.findEventById(series.id) })
        awaitTag("schedule-create")
        awaitTag("schedule-day-$following")
        awaitTagGone(tag)
        clickTag("schedule-today")
        awaitTag(tag)
    }

    @Test
    fun archivedAndSharedRecurringOccurrencesRemainReadOnly() {
        val today = LocalDate.now(zone)
        val (archived, shared) = runBlocking {
            val workspace = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "只读课程")
            val archivedEvent = sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "归档重复课程", at(9), at(10), workspaceId = workspace.id,
                description = "课程地点：教室 A", reminderOffsetMinutes = 15,
                repeatWeekdays = setOf(today.dayOfWeek.value), repeatUntil = today.plusWeeks(1).toString(),
            ))
            sources.workspaces.archiveWorkspace(workspace.id)
            val active = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "共享项目")
            val sharedEvent = sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "共享重复课程", at(10), at(11), workspaceId = active.id, createdBy = "bob",
                repeatWeekdays = setOf(today.dayOfWeek.value), repeatUntil = today.plusWeeks(1).toString(),
            ))
            archivedEvent to sharedEvent
        }
        startApp()
        clickTag("nav-schedule")
        val archivedTag = "schedule-entry-${archived.id}"
        awaitTag(archivedTag)
        clickTag(archivedTag)
        awaitTag("schedule-editor-title")
        compose.onNodeWithTag("schedule-editor-title").assertTextEquals("归档重复课程")
        compose.onNodeWithTag("schedule-editor-title").assert(!hasSetTextAction())
        compose.onNodeWithTag("schedule-editor-reminder-15").assertHasNoClickAction()
        compose.onNodeWithTag("schedule-editor-save").assertDoesNotExist()
        screenshot("archived-drawer")
        clickTag("schedule-editor-open-record")
        awaitTag("record-title")
        compose.onNodeWithText("工作区已归档，事件只读").assertExists()
        compose.onNodeWithText("课程地点：教室 A").assertExists()
        compose.onNodeWithTag("record-workspace-chip").assertTextContains("只读课程")
        compose.onNodeWithText("提前 15 分钟").assertExists()
        compose.onNodeWithTag("edit-record").assertDoesNotExist()
        clickTag("record-back")
        val sharedTag = "schedule-entry-${shared.id}"
        awaitTag(sharedTag)
        clickTag(sharedTag)
        awaitTag("schedule-editor-title")
        compose.onNodeWithTag("schedule-editor-start").assert(!hasSetTextAction())
        compose.onNodeWithTag("schedule-editor-weekday-${today.dayOfWeek.value}").assertHasNoClickAction()
        compose.onNodeWithTag("schedule-editor-save").assertDoesNotExist()
        clickTag("schedule-editor-open-record")
        awaitTag("record-title")
        compose.onNodeWithText("只读 · 仅创建者可编辑").assertExists()
        compose.onNodeWithTag("edit-record").assertDoesNotExist()
    }

    @Test
    fun movedOccurrenceKeepsOriginalDateAcrossDrawerSaveAndDetails() {
        val today = LocalDate.now(zone)
        val original = today.minusDays(1)
        val first = original.minusWeeks(1).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        val (series, moved) = runBlocking {
            val ws = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "数据库系统原理")
            val series = sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "数据库系统原理 · B305", first, first + 3_600_000L,
                workspaceId = ws.id, repeatWeekdays = setOf(original.dayOfWeek.value),
                repeatUntil = today.plusWeeks(3).toString(), reminderOffsetMinutes = 15,
            ))
            val moved = sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "数据库系统原理 · B305", at(10), at(11), description = "索引优化",
                workspaceId = ws.id, seriesId = series.id, originalDate = original.toString(),
                isOverride = true, reminderOffsetMinutes = 30,
            ))
            series to moved
        }
        startApp()
        clickTag("nav-schedule")
        val tag = "schedule-entry-${moved.id}"
        awaitTag(tag)
        clickTag(tag)
        awaitTag("schedule-editor-title")
        compose.onNodeWithTag("schedule-editor-date").assertTextEquals(today.toString())
        compose.onNodeWithText("原定 $original").assertExists()
        compose.onNodeWithTag("schedule-editor-start").assertTextEquals("10:00")
        compose.onNodeWithTag("schedule-editor-weekday-${original.dayOfWeek.value}").assertIsSelected()
        compose.onNodeWithTag("schedule-editor-weekday-${today.dayOfWeek.value}").assertIsNotSelected()
        screenshot("moved-occurrence")
        compose.onNodeWithTag("schedule-editor-title").performTextReplacement("数据库实验")
        clickTag("schedule-editor-reminder-10")
        clickTag("schedule-editor-save")
        awaitTag("event-scope-this")
        compose.onNodeWithTag("event-scope-future").assertExists()
        clickTag("event-scope-this")
        awaitTag("schedule-drawer-task-list")
        assertEquals(moved.copy(title = "数据库实验", reminderOffsetMinutes = 10),
            runBlocking { sources.fixedEvents.findEventById(moved.id) })
        assertEquals(series, runBlocking { sources.fixedEvents.findEventById(series.id) })
        awaitTag(tag)
        clickTag(tag)
        openOccurrenceRecord()
        compose.onNodeWithTag("record-title").assertTextEquals("数据库实验")
        compose.onNodeWithText("提前 10 分钟").assertExists()
    }

    @Test
    fun drawerRuleChangeAppliesOnlyToSelectedAndFutureOccurrences() {
        val today = LocalDate.now(zone)
        val first = today.minusWeeks(1).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        val series = runBlocking {
            sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "周例会", first, first + 3_600_000L,
                repeatWeekdays = setOf(today.dayOfWeek.value), repeatUntil = today.plusWeeks(1).toString(),
            ))
        }
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-entry-${series.id}")
        clickTag("schedule-entry-${series.id}")
        awaitTag("schedule-editor-repeat-until")
        compose.onNodeWithTag("schedule-editor-title").performTextReplacement("新例会")
        compose.onNodeWithTag("schedule-editor-repeat-until").performTextReplacement(today.plusWeeks(4).toString())
        clickTag("schedule-editor-save")
        awaitTag("event-scope-future")
        compose.onNodeWithTag("event-scope-this").assertDoesNotExist()
        clickTag("event-scope-future")
        awaitTag("schedule-drawer-task-list")
        val events = runBlocking { sources.fixedEvents.listEvents() }
        assertEquals(today.minusDays(1).toString(), events.single { it.id == series.id }.repeatUntil)
        val next = events.single { it.title == "新例会" }
        assertEquals(at(9), next.startsAt)
        assertEquals(today.plusWeeks(4).toString(), next.repeatUntil)
    }

    @Test
    fun drawerRequiresConflictConfirmationAndRetainsInvalidDraft() {
        val original = runBlocking {
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "另一安排", at(11), at(12)))
            sources.fixedEvents.createEvent(FixedEvent(newLocalId(), "原安排", at(9), at(10)))
        }
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-entry-${original.id}")
        clickTag("schedule-entry-${original.id}")
        awaitTag("schedule-editor-end")
        val end = compose.onNodeWithTag("schedule-editor-end")
        end.performTextReplacement("08:00")
        clickTag("schedule-editor-save")
        awaitTag("schedule-editor-error")
        end.assertTextEquals("08:00")
        end.performTextReplacement("11:30")
        clickTag("schedule-editor-save")
        awaitTag("record-conflict-confirm")
        assertEquals(original, runBlocking { sources.fixedEvents.findEventById(original.id) })
        clickTag("record-conflict-confirm")
        awaitTag("schedule-drawer-task-list")
        assertEquals(at(11) + 1_800_000L, runBlocking { sources.fixedEvents.findEventById(original.id)?.endsAt })
    }

    @Test
    fun drawerSavesTaskAndSessionWithoutLosingOtherFields() {
        val (task, session) = runBlocking {
            val task = sources.tasks.createTask(Task(
                newLocalId(), "整理笔记", deadlineAt = at(18) + 1000L, blockedNote = "等待资料", estimatedMinutes = 75,
            ))
            val session = sources.workSessions.createWorkSession(WorkSession(
                newLocalId(), task.id, at(9), at(10), isLocked = true, focusTargetSeconds = 1800L,
            ))
            task to session
        }
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-task-${task.id}")
        clickTag("schedule-task-${task.id}")
        awaitTag("schedule-editor-deadline-time")
        compose.onNodeWithTag("schedule-editor-deadline-time").assertTextEquals("18:00")
        compose.onNodeWithTag("schedule-editor-title").performTextReplacement("提交笔记")
        clickTag("schedule-editor-save")
        awaitTag("schedule-drawer-task-list")
        assertEquals(task.copy(title = "提交笔记"), runBlocking { sources.tasks.findTaskById(task.id) })
        awaitTag("schedule-entry-${session.id}")
        clickTag("schedule-entry-${session.id}")
        awaitTag("schedule-editor-description")
        compose.onNodeWithTag("schedule-editor-description").performTextReplacement("复核图表")
        clickTag("schedule-editor-save")
        awaitTag("schedule-drawer-task-list")
        assertEquals(session.copy(note = "复核图表"), runBlocking { sources.workSessions.findWorkSessionById(session.id) })
    }

    @Test
    fun crossMidnightDrawerUsesFullIntervalAndDiscardDoesNotWrite() {
        val today = LocalDate.now(zone)
        val event = runBlocking {
            sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "夜间维护", at(23), at(23) + 2 * 3_600_000L,
            ))
        }
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-create")
        clickTag("schedule-mode-day")
        awaitTag("schedule-entry-${event.id}")
        clickTag("schedule-entry-${event.id}")
        awaitTag("schedule-editor-end-date")
        compose.onNodeWithTag("schedule-editor-start").assertTextEquals("23:00")
        compose.onNodeWithTag("schedule-editor-end-date").assertTextEquals(today.plusDays(1).toString())
        compose.onNodeWithTag("schedule-editor-end").assertTextEquals("01:00")
        compose.onNodeWithTag("schedule-editor-title").performTextReplacement("放弃的修改")
        clickTag("schedule-editor-open-record")
        awaitTag("schedule-editor-discard")
        clickTag("schedule-editor-discard")
        awaitTag("record-title")
        compose.onNodeWithTag("record-title").assertTextEquals(event.title)
        assertEquals(event, runBlocking { sources.fixedEvents.findEventById(event.id) })
    }

    @Test
    fun drawerRepeatRangeFollowsOnlyLaterStartsAndRejectsManualReversal() {
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-create")
        clickTag("schedule-create")
        compose.onNodeWithTag("schedule-editor-title").performTextReplacement("读书会")
        val start = compose.onNodeWithTag("schedule-editor-date")
        val until = compose.onNodeWithTag("schedule-editor-repeat-until")
        start.performTextReplacement("2027-12-27")
        clickTag("schedule-editor-repeat-true")
        until.performTextReplacement("2027-12-29")
        start.performTextReplacement("2027-12-28")
        until.assertTextEquals("2027-12-29")
        clickTag("schedule-editor-repeat-false")
        start.performTextReplacement("2027-12-30")
        clickTag("schedule-editor-repeat-true")
        until.assertTextEquals("2027-12-29")
        start.performTextReplacement("2027-12-31")
        until.assertTextEquals("2028-01-31")
        start.performTextReplacement("2028-01-31")
        until.assertTextEquals("2028-01-31")
        until.performTextReplacement("2028-01-30")
        clickTag("schedule-editor-save")
        compose.onNodeWithTag("schedule-editor-error").assertTextEquals("重复结束日期不能早于开始日期")
        until.assertTextEquals("2028-01-30")
        assertTrue(runBlocking { sources.fixedEvents.listEvents().isEmpty() })
        until.performScrollTo()
        screenshot("repeat-invalid")
        start.performTextReplacement("2028-01-")
        until.assertTextEquals("2028-01-30")
        start.performTextReplacement("2028-01-31")
        until.assertTextEquals("2028-02-29")
        compose.onNodeWithTag("schedule-editor-error").assertDoesNotExist()
        screenshot("repeat-adjusted")
        clickTag("schedule-editor-save")
        awaitTag("schedule-drawer-task-list")
        val saved = runBlocking { sources.fixedEvents.listEvents().single() }
        assertEquals("2028-02-29", saved.repeatUntil)
        assertEquals(setOf(1), saved.repeatWeekdays)
    }

    @Test
    fun occurrenceRepeatRangeStillAllowsMovingOnlyThisOccurrencePastSeriesEnd() {
        val today = LocalDate.now(zone)
        val series = runBlocking {
            sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "小组讨论", at(9), at(10),
                repeatWeekdays = setOf(today.dayOfWeek.value), repeatUntil = today.plusWeeks(1).toString(),
            ))
        }
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-entry-${series.id}")
        clickTag("schedule-entry-${series.id}")
        openOccurrenceRecord()
        clickTag("edit-record")
        awaitTag("event-edit-date")
        val moved = today.plusWeeks(2)
        compose.onNodeWithTag("event-edit-date").performTextReplacement(moved.toString())
        val until = compose.onNodeWithTag("event-edit-repeat-until")
        until.assertTextEquals(moved.plusMonths(1).toString())
        until.performTextReplacement(moved.minusDays(1).toString())
        clickTag("event-edit-save")
        compose.onNodeWithText("重复结束日期不能早于开始日期").assertExists()
        compose.onNodeWithTag("event-scope-future").assertDoesNotExist()
        clickTag("event-edit-cancel")
        clickTag("edit-record")
        awaitTag("event-edit-date")
        compose.onNodeWithTag("event-edit-date").performTextReplacement(moved.toString())
        clickTag("event-edit-save")
        awaitTag("event-scope-this")
        clickTag("event-scope-this")
        compose.waitUntil(8_000) { runBlocking { sources.fixedEvents.listOverridesIncludingDeleted().isNotEmpty() } }
        val override = runBlocking { sources.fixedEvents.listOverridesIncludingDeleted().single() }
        assertEquals(moved.atTime(9, 0).atZone(zone).toInstant().toEpochMilli(), override.startsAt)
        assertEquals(series, runBlocking { sources.fixedEvents.findEventById(series.id) })
    }

    @Test
    fun drawerDatesSupportTypingAndMonthNavigation() {
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-create")
        clickTag("schedule-create")
        val date = "schedule-editor-date"
        awaitTag(date)
        fun type(part: String, digits: String) {
            compose.onNodeWithTag("$date-date-$part").performTextReplacement(digits)
        }
        type("year", "2027-10-03")
        compose.onNodeWithTag(date).assertTextEquals("2027-10-03")
        type("year", "2028")
        type("month", "2")
        type("day", "29")
        compose.onNodeWithTag(date).assertTextEquals("2028-02-29")
        screenshot("event-date")
        clickTag("$date-calendar-toggle", scroll = true)
        awaitTag("$date-calendar-grid")
        compose.onNodeWithTag("$date-calendar-grid").assertIsDisplayed()
        screenshot("date-popup", compose.onNodeWithTag("$date-calendar-grid"))
        clickTag("$date-cal-next-month")
        clickTag("$date-cal-day-2028-03-05")
        awaitTagGone("$date-calendar-grid")
        compose.onNodeWithTag(date).assertTextEquals("2028-03-05")
    }

    @Test
    fun drawerCreatesRecurringEventTaskAndSessionThroughUseCases() {
        val today = LocalDate.now(zone)
        val until = today.plusWeeks(3).toString()
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-create")
        clickTag("schedule-create")
        compose.onNodeWithTag("schedule-editor-title").performTextReplacement("读书会")
        clickTag("schedule-editor-repeat-true")
        compose.onNodeWithTag("schedule-editor-repeat-until").performTextReplacement(until)
        clickTag("schedule-editor-save")
        awaitTag("schedule-drawer-task-list")
        val event = runBlocking { sources.fixedEvents.listEvents().single() }
        assertEquals(setOf(today.dayOfWeek.value), event.repeatWeekdays)
        assertEquals(until, event.repeatUntil)
        assertEquals("读书会", event.title)

        clickTag("schedule-drawer-new-task")
        compose.onNodeWithTag("schedule-editor-title").performTextReplacement("整理提纲")
        val due = "schedule-editor-deadline-date"
        clickTag("$due-calendar-toggle", scroll = true)
        clickTag("$due-cal-day-$today")
        compose.onNodeWithTag(due).assertTextEquals(today.toString())
        clickTag("$due-calendar-toggle")
        compose.onNodeWithText("清除日期").performClick()
        compose.onNodeWithTag(due).assertTextEquals("")
        clickTag("schedule-editor-save")
        awaitTag("schedule-drawer-task-list")
        val task = runBlocking { sources.tasks.listTasks().single() }
        assertEquals("整理提纲", task.title)
        awaitTag("schedule-task-plan-${task.id}")
        clickTag("schedule-task-plan-${task.id}")
        awaitTag("plan-start")
        compose.onNodeWithTag("plan-date-date-year").performTextReplacement(today.year.toString().padStart(4, '0'))
        compose.onNodeWithTag("plan-date-date-month").performTextReplacement(today.monthValue.toString().padStart(2, '0'))
        compose.onNodeWithTag("plan-date-date-day").performTextReplacement(today.dayOfMonth.toString().padStart(2, '0'))
        compose.onNodeWithTag("plan-start").performTextReplacement("19:00")
        compose.onNodeWithTag("plan-end").performTextReplacement("20:00")
        compose.onNodeWithTag("plan-note").performTextReplacement("选取案例")
        clickTag("plan-save")
        awaitTag("schedule-drawer-task-list")
        val session = runBlocking { sources.workSessions.listWorkSessionsByTask(task.id).single() }
        assertEquals("选取案例", session.note)
        assertEquals(at(19), session.startsAt)
    }

    @Test
    fun streamOccurrenceUsesSameEditorAndKeepsWeekdayAndWorkspaceAfterReturn() {
        val today = LocalDate.now(zone)
        val event = runBlocking {
            val ws = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "筛选项目")
            sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "项目周会", at(9), at(10), workspaceId = ws.id,
                repeatWeekdays = setOf(today.dayOfWeek.value), repeatUntil = today.plusWeeks(2).toString(),
            ))
        }
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-filter-${event.workspaceId}")
        clickTag("schedule-filter-${event.workspaceId}")
        clickTag("schedule-mode-day")
        clickTag("schedule-next-week")
        val next = today.plusWeeks(1)
        awaitTag("schedule-day-$next")
        clickTag("schedule-view-stream")
        awaitTag("schedule-entry-${event.id}")
        clickTag("schedule-entry-${event.id}")
        awaitTag("schedule-editor-date")
        compose.onNodeWithTag("schedule-editor-date").assertTextEquals(next.toString())
        openOccurrenceRecord()
        clickTag("record-back")
        awaitTag("schedule-stream-view")
        awaitTag("schedule-day-$next")
        compose.onNodeWithTag("schedule-filter-${event.workspaceId}").assertIsSelected()
        compose.onNodeWithTag("schedule-editor-title").assertDoesNotExist()
    }

    @Test
    fun drawerPreservesTaskFiltersAfterDetailsAndUpdatesCompletion() {
        val task = runBlocking { sources.tasks.createTask(Task(newLocalId(), "筛选回归")) }
        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-task-${task.id}")
        clickTag("schedule-task-filter-trigger")
        clickTag("schedule-task-due-no_deadline")
        clickTag("schedule-task-filter-done")
        clickTag("schedule-task-${task.id}")
        awaitTag("schedule-editor-open-record")
        clickTag("schedule-editor-open-record")
        awaitTag("record-title")
        clickTag("record-back")
        awaitTag("schedule-task-active-filters")
        awaitTag("schedule-task-check-${task.id}")
        clickTag("schedule-task-check-${task.id}")
        awaitTagGone("schedule-task-${task.id}")
        assertEquals(TaskStatus.COMPLETED, runBlocking { sources.tasks.findTaskById(task.id)?.status })
        clickTag("schedule-task-bucket-completed")
        awaitTag("schedule-task-check-${task.id}")
        clickTag("schedule-task-check-${task.id}")
        awaitTagGone("schedule-task-${task.id}")
        assertEquals(TaskStatus.TODO, runBlocking { sources.tasks.findTaskById(task.id)?.status })
    }

    @Test
    fun scheduleAggregatesTypesFiltersByWorkspaceAndOpensDetails() {
        val today = LocalDate.now(zone)
        val fixture = runBlocking {
            val active = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "进行中项目")
            val archived = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "归档课程")
            sources.workspaces.archiveWorkspace(archived.id)
            val deadlineTask = sources.tasks.createTask(Task(
                newLocalId(), "本周报告", workspaceId = active.id,
                deadlineDate = today.toString(),
            ))
            val noDeadlineTask = sources.tasks.createTask(Task(
                newLocalId(), "无截止构想", workspaceId = null,
            ))
            val completedTask = sources.tasks.createTask(Task(
                newLocalId(), "已完成回顾", workspaceId = active.id,
                status = TaskStatus.COMPLETED, completedAt = at(8),
            ))
            val ownEvent = sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "我的课程", at(9), at(10), workspaceId = active.id,
            ))
            val sharedEvent = sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "共享组会", at(10), at(11), workspaceId = active.id, createdBy = "bob",
            ))
            val archivedEvent = sources.fixedEvents.createEvent(FixedEvent(
                newLocalId(), "归档安排", at(11), at(12), workspaceId = archived.id, createdBy = "bob",
            ))
            val session = sources.workSessions.createWorkSession(WorkSession(
                newLocalId(), deadlineTask.id, at(12), at(13), ownerUserId = LOCAL_ACTOR_ID, note = "专注复习",
            ))
            ScheduleFixture(
                active.id, archived.id, deadlineTask, noDeadlineTask, completedTask,
                ownEvent, sharedEvent, archivedEvent, session,
            )
        }

        startApp()
        clickTag("nav-schedule")
        awaitTag("schedule-create")
        awaitTag("schedule-drawer-task-list")

        // 确认示例预览入口及重复控件已移除
        compose.onNodeWithTag("schedule-preview-toggle").assertDoesNotExist()
        compose.onNodeWithTag("schedule-drawer-close").assertDoesNotExist()
        compose.onNodeWithTag("schedule-task-quick-input").assertDoesNotExist()

        // 处于本周时，顶栏「回到今天」不显示；点击下方按周切换按钮后浮现，点击返回本周后消失
        compose.onNodeWithTag("schedule-today").assertDoesNotExist()
        val weekSubLeft = compose.onNodeWithTag("schedule-header-sub-date").fetchSemanticsNode().boundsInRoot.left
        clickTag("schedule-next-week")
        awaitTag("schedule-today")
        val nextWeekSubLeft = compose.onNodeWithTag("schedule-header-sub-date").fetchSemanticsNode().boundsInRoot.left
        assertEquals("切换周次后副日期左边界应保持固定", weekSubLeft, nextWeekSubLeft, .5f)
        clickTag("schedule-today")
        awaitTagGone("schedule-today")

        // 周视图主画布与右侧任务抽屉渲染验证
        compose.onNodeWithTag("schedule-entry-${fixture.ownEvent.id}").assertExists()
        compose.onNodeWithTag("schedule-entry-${fixture.sharedEvent.id}")
            .assertTextContains("共享", substring = true)
        compose.onNodeWithTag("schedule-entry-${fixture.session.id}")
            .assertIsDisplayed().assert(!hasText("仅我", substring = true))
        compose.onNodeWithTag("schedule-deadline-${fixture.deadlineTask.id}").assertExists()
        compose.onNodeWithTag("schedule-task-${fixture.deadlineTask.id}").assertExists()
        compose.onNodeWithTag("schedule-task-${fixture.completedTask.id}").assertDoesNotExist()

        // 范围切换：按日 ↔ 按周，且顶栏副日期槽位左边界保持一致
        clickTag("schedule-mode-day")
        awaitTag("schedule-quick-day-$today")
        val daySubLeft = compose.onNodeWithTag("schedule-header-sub-date").fetchSemanticsNode().boundsInRoot.left
        assertEquals("日周切换时副日期左边界应保持固定", weekSubLeft, daySubLeft, .5f)
        compose.onNodeWithTag("schedule-entry-${fixture.ownEvent.id}").assertExists()
        compose.onNodeWithTag("schedule-deadline-${fixture.deadlineTask.id}").assertExists()

        // 按日模式下依然支持按周步进，并触发「回到今天」
        clickTag("schedule-next-week")
        awaitTag("schedule-today")
        clickTag("schedule-today")
        awaitTagGone("schedule-today")
        clickTag("schedule-mode-week")
        awaitTag("schedule-day-$today")

        // 右侧任务清单：未完成 / 已完成 + 筛选下拉菜单叠加筛选
        clickTag("schedule-task-bucket-completed")
        awaitTag("schedule-task-${fixture.completedTask.id}")
        compose.onNodeWithTag("schedule-task-${fixture.deadlineTask.id}").assertDoesNotExist()
        clickTag("schedule-task-bucket-incomplete")
        awaitTag("schedule-task-${fixture.deadlineTask.id}")

        clickTag("schedule-task-filter-trigger")
        awaitTag("schedule-task-filter-popup")
        clickTag("schedule-task-due-no_deadline")
        clickTag("schedule-task-filter-done")
        awaitTag("schedule-task-${fixture.noDeadlineTask.id}")
        compose.onNodeWithTag("schedule-task-${fixture.deadlineTask.id}").assertDoesNotExist()

        clickTag("schedule-task-filter-trigger")
        awaitTag("schedule-task-filter-popup")
        clickTag("schedule-task-filter-reset")
        clickTag("schedule-task-filter-done")
        awaitTag("schedule-task-${fixture.deadlineTask.id}")

        // 呈现切换：日历 ↔ 平铺（切到平铺时右侧窄抽屉自动收起）
        clickTag("schedule-view-stream")
        awaitTag("schedule-stream-view")
        awaitTagGone("schedule-side-drawer")
        compose.onNodeWithTag("schedule-entry-${fixture.ownEvent.id}").assertExists()
        clickTag("schedule-view-calendar")
        awaitTag("schedule-drawer-task-list")

        // 抽屉折叠/展开
        clickTag("schedule-drawer-toggle")
        awaitTagGone("schedule-side-drawer")
        clickTag("schedule-drawer-toggle")
        awaitTag("schedule-drawer-task-list")

        // 新建切换为抽屉内联交互态，取消后回到任务列表
        clickTag("schedule-create")
        awaitTag("schedule-drawer-editor")
        compose.onNodeWithTag("schedule-editor-close").assertDoesNotExist()
        clickTag("schedule-editor-cancel")
        awaitTag("schedule-drawer-task-list")

        // 左侧日历工作区筛选
        clickTag("schedule-filter-${fixture.activeWorkspaceId}")
        awaitTag("schedule-entry-${fixture.ownEvent.id}")
        compose.onNodeWithTag("schedule-entry-${fixture.sharedEvent.id}").assertExists()
        compose.onNodeWithTag("schedule-entry-${fixture.archivedEvent.id}").assertDoesNotExist()
        compose.onNodeWithTag("schedule-deadline-${fixture.deadlineTask.id}").assertExists()

        clickTag("schedule-filter-${fixture.archivedWorkspaceId}")
        awaitTag("schedule-entry-${fixture.archivedEvent.id}")
        compose.onNodeWithTag("schedule-entry-${fixture.ownEvent.id}").assertDoesNotExist()
        compose.onNodeWithTag("schedule-deadline-${fixture.deadlineTask.id}").assertDoesNotExist()

        clickTag("schedule-filter-all")
        awaitTag("schedule-entry-${fixture.ownEvent.id}")

        // 点击日程块/截止项进入抽屉详情，并可从完整详情跳转原记录页返回
        clickTag("schedule-entry-${fixture.ownEvent.id}")
        awaitTag("schedule-drawer-editor")
        compose.onNodeWithTag("schedule-editor-title").assertTextEquals("我的课程")
        compose.onNodeWithTag("schedule-editor-repeat-false").assertIsSelected()
        compose.onNodeWithTag("schedule-editor-reminder-null").assertIsSelected()
        screenshot("single-drawer")
        clickTag("schedule-editor-open-record")
        awaitTag("record-title")
        compose.onNodeWithTag("record-title").assertTextEquals("我的课程")
        clickTag("record-back")
        awaitTag("schedule-create")

        clickTag("schedule-deadline-${fixture.deadlineTask.id}")
        awaitTag("schedule-drawer-editor")
        compose.onNodeWithTag("schedule-editor-title").assertTextEquals("本周报告")
        screenshot("task-drawer")
        clickTag("schedule-editor-open-record")
        awaitTag("record-title")
        compose.onNodeWithTag("record-title").assertTextEquals("本周报告")
        clickTag("record-back")
        awaitTag("schedule-create")

        clickTag("schedule-entry-${fixture.session.id}")
        awaitTag("schedule-drawer-editor")
        compose.onNodeWithTag("schedule-editor-description").assertTextEquals("专注复习")
        screenshot("session-drawer")
        clickTag("schedule-editor-open-record")
        awaitTag("record-title")
        compose.onNodeWithTag("record-title").assertTextEquals("本周报告")
    }

    @Test
    fun seededShowcaseSupportsWheelFilterScrollAndCapturesUpdatedUiStates() {
        runBlocking { seedDesktopCalendarShowcase(sources, System.currentTimeMillis()) }
        startApp(fixedDesktopSize = true)
        clickTag("nav-schedule")
        awaitTag("schedule-drawer-task-list")
        compose.waitForIdle()

        // 验证较多工作区时鼠标滚轮可横向滚动工作区筛选栏
        val beforeLeft = compose.onNodeWithTag("schedule-filter-all").fetchSemanticsNode().boundsInRoot.left
        compose.onNodeWithTag("schedule-workspace-filter-strip").performMouseInput {
            moveTo(center)
            scroll(2f)
        }
        compose.waitForIdle()
        val afterLeft = compose.onNodeWithTag("schedule-filter-all").fetchSemanticsNode().boundsInRoot.left
        assertTrue("滚轮滚动后工作区胶囊栏应向左平移：before=$beforeLeft after=$afterLeft", afterLeft < beforeLeft)

        // 滚回起点以截取默认态
        compose.onNodeWithTag("schedule-workspace-filter-strip").performMouseInput {
            moveTo(center)
            scroll(-4f)
        }
        compose.waitForIdle()
        screenshot("v2-01-week-today-with-drawer")

        // 切换至下一周：观察顶部固定槽位浮现「回到今天」胶囊
        clickTag("schedule-next-week")
        awaitTag("schedule-today")
        compose.waitForIdle()
        screenshot("v2-02-week-next-return-today")
        clickTag("schedule-today")
        awaitTagGone("schedule-today")

        // 按日视图 + 展开右侧任务「筛选」下拉菜单
        clickTag("schedule-mode-day")
        awaitTag("schedule-quick-day-${LocalDate.now(zone)}")
        clickTag("schedule-task-filter-trigger")
        awaitTag("schedule-task-filter-popup")
        compose.waitForIdle()
        screenshot("v2-03-day-with-filter-dropdown")
        clickTag("schedule-task-filter-done")

        // 按日视图 + 抽屉新建态
        clickTag("schedule-create")
        awaitTag("schedule-drawer-editor")
        compose.waitForIdle()
        screenshot("v2-04-day-with-editor")
        clickTag("schedule-editor-cancel")
        awaitTag("schedule-drawer-task-list")

        // 平铺视图
        clickTag("schedule-mode-week")
        clickTag("schedule-view-stream")
        awaitTag("schedule-stream-view")
        awaitTagGone("schedule-side-drawer")
        compose.waitForIdle()
        screenshot("v2-05-stream-view")
    }

    @Test
    fun settingsPaletteStudioSwitchesGlobalThemeAndCapturesComparisonScreenshots() {
        runBlocking { seedDesktopCalendarShowcase(sources, System.currentTimeMillis()) }
        startApp(fixedDesktopSize = true)
        awaitTag("home-screen")
        compose.waitForIdle()
        screenshot("palette-06-home-klein-cobalt")

        // 进入日程工作台，再打开设置页验证返回文案与配色菜单。
        clickTag("nav-schedule")
        awaitTag("schedule-drawer-task-list")
        clickTag("titlebar-settings")
        awaitTag("settings-screen")
        compose.onNodeWithTag("settings-live-preview").assertDoesNotExist()
        compose.onNodeWithTag("settings-palette-menu").assertExists()
        compose.waitForIdle()
        screenshot("palette-00-settings-studio")

        val captureOrder = listOf(
            KaiXuPaletteId.KLEIN_COBALT to "palette-01-klein-cobalt",
            KaiXuPaletteId.OBSIDIAN_VERMILION to "palette-02-obsidian-vermilion",
            KaiXuPaletteId.ULTRAVIOLET_STUDIO to "palette-03-ultraviolet-studio",
            KaiXuPaletteId.CRIMSON_EDITORIAL to "palette-04-crimson-editorial",
            KaiXuPaletteId.SAPPHIRE_AMBER to "palette-05-sapphire-amber",
        )
        for ((paletteId, shotName) in captureOrder) {
            clickTag("settings-palette-menu", scroll = true)
            for (id in KaiXuPaletteId.entries) {
                compose.onNodeWithTag("settings-palette-${id.name}").assertExists()
            }
            clickTag("settings-palette-${paletteId.name}")
            assertEquals(paletteId, KaiXuThemeStore.selectedId)
            clickTag("settings-back-btn")
            awaitTag("schedule-drawer-task-list")
            compose.waitForIdle()
            screenshot(shotName)
            clickTag("titlebar-settings")
            awaitTag("settings-screen")
        }

        // 切回默认克莱因蓝并截取指针悬停在日程卡片上的柔光上浮态
        clickTag("settings-palette-menu", scroll = true)
        clickTag("settings-palette-${KaiXuPaletteId.KLEIN_COBALT.name}")
        clickTag("settings-back-btn")
        awaitTag("schedule-drawer-task-list")
        compose.onAllNodes(hasText("操作系统实验", substring = true)).onFirst().performMouseInput {
            enter(center)
            moveTo(center)
        }
        compose.waitForIdle()
        screenshot("palette-07-hover-spotlight")
    }

    @Test
    fun streamWeekViewKeepsSundaySelectedWhenInitialLayoutAlsoShowsEarlierDays() {
        val sunday = LocalDate.of(2026, 12, 13)
        val columns = (6L downTo 0L).map { daysBeforeSunday ->
            val date = sunday.minusDays(daysBeforeSunday)
            CalendarDayUiColumn(
                date = date.toString(),
                dayStartMillis = date.atStartOfDay(zone).toInstant().toEpochMilli(),
                dayEndMillis = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                slices = emptyList(),
                deadlines = emptyList(),
            )
        }
        val anchor = mutableStateOf(sunday.toString())
        compose.setContent {
            KaiXuTheme {
                CalendarStreamPreview(
                    columns = columns,
                    scopeMode = CalendarScopeMode.WEEK,
                    anchorDate = anchor.value,
                    today = sunday.toString(),
                    selectedBlockKey = null,
                    onStepWeek = {},
                    onSelectDate = { anchor.value = it },
                    onClickBlock = {},
                    onClickDeadline = {},
                    modifier = Modifier.width(900.dp).height(400.dp),
                    onScrollFocusDate = { anchor.value = it },
                )
            }
        }

        compose.onNodeWithTag("schedule-day-${sunday.minusDays(1)}").assertIsDisplayed()
        compose.onNodeWithTag("schedule-quick-day-$sunday").assertIsSelected()
        compose.onNodeWithTag("schedule-day-$sunday").assertIsSelected()
    }

    @Test
    fun streamWeekViewFocusesClickedDayStaysInWeekModeAndSyncsOnManualScroll() {
        val today = LocalDate.now(zone)
        val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
        val sunday = monday.plusDays(6)

        runBlocking {
            // 为周一至周日填充多条日程，使按周平铺列表形成可滚动的纵向多日流
            for (dayOffset in 0L..6L) {
                val date = monday.plusDays(dayOffset)
                for (slot in 0..2) {
                    val startMs = date.atTime(9 + slot * 2, 0).atZone(zone).toInstant().toEpochMilli()
                    val endMs = date.atTime(10 + slot * 2, 0).atZone(zone).toInstant().toEpochMilli()
                    sources.fixedEvents.createEvent(
                        FixedEvent(
                            id = newLocalId(),
                            title = "安排-$dayOffset-$slot",
                            startsAt = startMs,
                            endsAt = endMs,
                        ),
                    )
                }
            }
        }

        startApp(fixedDesktopSize = true)
        clickTag("nav-schedule")
        awaitTag("schedule-create")
        clickTag("schedule-view-stream")
        awaitTag("schedule-stream-view")

        // 默认聚焦今天：上方今天胶囊与今天分区同时选中
        compose.onNodeWithTag("schedule-quick-day-$today").assertIsSelected()
        compose.onNodeWithTag("schedule-day-$today").assertIsSelected()

        // 点击周日胶囊：平滑滚动至周日并聚焦周日分区，且仍保持按周模式（再次点击已聚焦胶囊同样保持按周模式）
        clickTag("schedule-quick-day-$sunday")
        awaitTag("schedule-day-$sunday")
        compose.onNodeWithTag("schedule-quick-day-$sunday").assertIsSelected()
        compose.onNodeWithTag("schedule-day-$sunday").assertIsSelected()
        compose.onNodeWithTag("schedule-day-${sunday.minusDays(1)}").assertIsNotSelected()
        if (today != sunday) {
            compose.onNodeWithTag("schedule-quick-day-$today").assertIsNotSelected()
        }

        clickTag("schedule-quick-day-$sunday")
        compose.onNodeWithTag("schedule-quick-day-$sunday").assertIsSelected()
        compose.onNodeWithTag("schedule-day-$sunday").assertIsSelected()

        // 点击周一胶囊：列表滚回顶部，周一成为聚焦日，同时保持周视图（周二分区仍在列表中）
        clickTag("schedule-quick-day-$monday")
        awaitTag("schedule-day-$monday")
        compose.onNodeWithTag("schedule-quick-day-$monday").assertIsSelected()
        compose.onNodeWithTag("schedule-day-$monday").assertIsSelected()
        compose.onNodeWithTag("schedule-day-${monday.plusDays(1)}").assertExists()

        // 通过列表的滚动语义移动视口，避免依赖各平台的滚轮步长。
        compose.onNodeWithTag("schedule-stream-list").performScrollToIndex(2)
        compose.onNodeWithTag("schedule-quick-day-$monday").assertIsNotSelected()
        val focusedFollowUp = monday.plusDays(2)
        compose.onNodeWithTag("schedule-quick-day-$focusedFollowUp").assertIsSelected()
        compose.onNodeWithTag("schedule-day-$focusedFollowUp").assertIsSelected()

        // 点击「新建」默认填入当前聚焦日期
        clickTag("schedule-create")
        awaitTag("schedule-drawer-editor")
        compose.onNodeWithTag("schedule-editor-date").assertTextEquals(focusedFollowUp.toString())
    }
}

private data class ScheduleFixture(
    val activeWorkspaceId: String,
    val archivedWorkspaceId: String,
    val deadlineTask: Task,
    val noDeadlineTask: Task,
    val completedTask: Task,
    val ownEvent: FixedEvent,
    val sharedEvent: FixedEvent,
    val archivedEvent: FixedEvent,
    val session: WorkSession,
)

private class ScheduleTestOwner : LifecycleOwner, ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    override val viewModelStore = ViewModelStore()
}
