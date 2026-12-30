package com.kaixu.desktop

import com.kaixu.domain.model.scheduling.ref
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.onRoot
import org.jetbrains.skia.Image
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.entity.LOCAL_ACTOR_ID
import com.kaixu.data.datasource.local.entity.newLocalId
import com.kaixu.data.datasource.local.sync.SyncRemote
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.desktop.app.LocalResourceDirectory
import com.kaixu.desktop.app.WorkspaceFiles
import com.kaixu.desktop.presentation.ui.resources.LocalFilePicker
import com.kaixu.desktop.presentation.theme.KaiXuTheme
import com.kaixu.desktop.presentation.ui.records.AiBreakdownDialog
import com.kaixu.desktop.presentation.ui.records.LocalRecordRoute
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.scheduling.SessionConflictDialog
import com.kaixu.desktop.presentation.ui.scheduling.WeekInspector
import com.kaixu.desktop.sync.ChatPreferences
import com.kaixu.desktop.sync.ChatProfile
import com.kaixu.domain.model.scheduling.withMilestones
import com.kaixu.domain.repository.SessionField
import com.kaixu.domain.repository.SessionVersion
import com.kaixu.domain.usecase.scheduling.WeekInput
import com.kaixu.domain.usecase.scheduling.WeekRules
import com.kaixu.domain.usecase.scheduling.WeeklyPlan
import com.kaixu.desktop.presentation.viewmodel.records.RecordActionOutcome
import com.kaixu.desktop.presentation.viewmodel.records.RecordDetailContent
import com.kaixu.desktop.presentation.viewmodel.records.RecordDetailViewModel
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.scheduling.EditScope
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.FixedEventNotes
import com.kaixu.domain.model.scheduling.FixedEventTarget
import com.kaixu.domain.model.scheduling.toDraft
import com.kaixu.domain.model.scheduling.FocusSessionStatus
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStageChange
import com.kaixu.domain.model.scheduling.WorkSessionNotes
import com.kaixu.domain.model.scheduling.toEditDraft
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStep
import com.kaixu.domain.model.scheduling.WorkSessionDraft
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.FutureSessionPolicy
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.toDraft
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.WorkspaceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files

private class RecordDetailTestOwner : LifecycleOwner, ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    override val viewModelStore = ViewModelStore()
}

class RecordCardDetailTest {
    @get:Rule val compose = createComposeRule()
    private val owner = RecordDetailTestOwner()
    private val visible = mutableStateOf(true)
    private val directory = Files.createTempDirectory("kaixu-record-card").toFile()
    private val database = openDesktopDatabase(directory.resolve("test.db"))
    private val sources = LocalDataSources(database)
    private val zone = LocalZone.of("Asia/Shanghai")

    @After
    fun tearDown() {
        compose.runOnUiThread {
            visible.value = false
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            owner.viewModelStore.clear()
        }
        compose.waitForIdle()
        database.close()
        directory.deleteRecursively()
    }

    private fun at(date: String, hour: Int, minute: Int = 0): Long =
        zone.atLocalDateTimeMillis(date, (hour * 60L + minute) * 60_000L)

    private fun clickTag(tag: String) {
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
    }

    private fun awaitTag(tag: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun mountRecord(
        graph: AppGraph,
        target: LocalRecordTarget,
        onBack: () -> Unit = {},
        onOpenRecord: (LocalRecordTarget) -> Unit = {},
        onOpenWorkspace: (String) -> Unit = {},
        onOpenResource: (String) -> Unit = {},
        onLocateInSchedule: (String) -> Unit = {},
        width: Dp = 1080.dp,
        dataSources: LocalDataSources = sources,
        pickedFiles: List<java.io.File> = emptyList(),
    ) {
        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner,
                    LocalResourceDirectory provides directory.resolve("resources"),
                    LocalFilePicker provides { pickedFiles },
                ) {
                    KaiXuTheme {
                        Box(Modifier.width(width).height(760.dp)) {
                            LocalRecordRoute(
                                target = target,
                                sources = dataSources,
                                onBack = onBack,
                                taskUseCases = graph.taskUseCases,
                                fixedEventUseCases = graph.fixedEventUseCases,
                                workSessionUseCases = graph.workSessionUseCases,
                                focusUseCases = graph.focusUseCases,
                                onOpenRecord = onOpenRecord,
                                onOpenWorkspace = onOpenWorkspace,
                                onOpenResource = onOpenResource,
                                onLocateInSchedule = onLocateInSchedule,
                            )
                        }
                    }
                }
            }
        }
    }

    private suspend fun awaitContent(vm: RecordDetailViewModel): RecordDetailContent {
        repeat(60) {
            vm.uiState.value.content?.let { return it }
            delay(25)
        }
        error("RecordDetailViewModel did not load content in time")
    }

    @Test
    fun taskViewModelSupportsStatusToggleScheduleConflictUc11AndReopen() = runBlocking {
        val graph = AppGraph(sources)
        var now = at("2026-12-10", 9, 0)
        val workspace = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "软件工程")
        val task = sources.tasks.createTask(
            Task(
                id = newLocalId(),
                title = "高保真原型",
                description = "输出三块面板规范",
                workspaceId = workspace.id,
                priority = TaskPriority.HIGH,
                deadlineDate = "2026-12-12",
                estimatedMinutes = 120,
            ),
        )
        sources.fixedEvents.createEvent(
            FixedEvent(
                id = newLocalId(),
                title = "冲突例会",
                startsAt = at("2026-12-11", 14, 0),
                endsAt = at("2026-12-11", 15, 0),
                workspaceId = workspace.id,
            ),
        )

        val store = ViewModelStore()
        val vm = RecordDetailViewModel(
            target = LocalRecordTarget(RecordKind.TASK, task.id),
            taskUseCases = graph.taskUseCases,
            fixedEventUseCases = graph.fixedEventUseCases,
            workSessionUseCases = graph.workSessionUseCases,
            focusUseCases = graph.focusUseCases,
            workspaceSource = sources.workspaces,
            resourceSource = sources.resources,
            zone = zone,
            clock = { now },
        )
        store.put("record-task", vm)
        try {
            val loaded = awaitContent(vm) as RecordDetailContent.TaskContent
            assertEquals("高保真原型", loaded.detail.task.title)
            assertEquals(TaskStatus.TODO, loaded.detail.task.status)

            // 保存过程中资料失效时，标题和本次新增的笔记也应回滚。
            val before = sources.resources.listResourcesByWorkspace(workspace.id)
            val failed = vm.saveTaskDraft(
                task.toDraft().copy(title = "不应保存"),
                selectedIds = setOf(newLocalId()),
                additions = listOf(RecordDetailViewModel.NewResource("笔记", "未提交", false)),
            )
            assertTrue(failed is RecordActionOutcome.Failed)
            assertEquals(task.title, sources.tasks.findTaskById(task.id)?.title)
            assertEquals(before, sources.resources.listResourcesByWorkspace(workspace.id))

            val toggled = vm.toggleTaskTodoInProgress()
            assertTrue(toggled is RecordActionOutcome.Success)
            assertEquals(TaskStatus.IN_PROGRESS, sources.tasks.findTaskById(task.id)?.status)

            val overlappingDraft = WorkSessionDraft(
                taskId = task.id,
                startsAt = at("2026-12-11", 14, 30),
                endsAt = at("2026-12-11", 15, 30),
                note = "梳理交互状态",
            )
            val needsConfirm = vm.scheduleWorkSessionForTask(overlappingDraft)
            assertTrue(needsConfirm is RecordActionOutcome.NeedsWorkSessionConfirmation)
            val confirmation = (needsConfirm as RecordActionOutcome.NeedsWorkSessionConfirmation).confirmation
            assertTrue(confirmation.hasConflicts)

            val savedSession = vm.scheduleWorkSessionForTask(overlappingDraft, confirmed = confirmation)
            assertTrue(savedSession is RecordActionOutcome.Success)

            val needsDecision = vm.completeTask(policy = null)
            assertTrue(needsDecision is RecordActionOutcome.NeedsFutureSessionDecision)
            assertEquals(1, (needsDecision as RecordActionOutcome.NeedsFutureSessionDecision).futureSessions.size)

            val completed = vm.completeTask(policy = FutureSessionPolicy.CANCEL_FUTURE)
            assertTrue(completed is RecordActionOutcome.Success)
            assertEquals(TaskStatus.COMPLETED, sources.tasks.findTaskById(task.id)?.status)
            assertEquals(
                WorkSessionStatus.CANCELLED,
                sources.workSessions.listWorkSessionsByTask(task.id).single().status,
            )

            val reopened = vm.reopenTask(TaskStatus.IN_PROGRESS)
            assertTrue(reopened is RecordActionOutcome.Success)
            assertEquals(TaskStatus.IN_PROGRESS, sources.tasks.findTaskById(task.id)?.status)
        } finally {
            withContext(Dispatchers.Main) { store.clear() }
        }
    }

    @Test
    fun sessionViewModelRunsFocusLifecycleAndPreservesTaskStatus() = runBlocking {
        val graph = AppGraph(sources)
        var now = at("2026-12-10", 14, 0)
        val task = sources.tasks.createTask(
            Task(
                id = newLocalId(),
                title = "专注核心任务",
                status = TaskStatus.IN_PROGRESS,
            ),
        )
        val session = sources.workSessions.createWorkSession(
            WorkSession(
                id = newLocalId(),
                taskId = task.id,
                startsAt = at("2026-12-10", 14, 0),
                endsAt = at("2026-12-10", 15, 0),
                ownerUserId = LOCAL_ACTOR_ID,
                note = "第一轮专注",
            ),
        )
        val store = ViewModelStore()
        val vm = RecordDetailViewModel(
            target = LocalRecordTarget(RecordKind.SESSION, session.id),
            taskUseCases = graph.taskUseCases,
            fixedEventUseCases = graph.fixedEventUseCases,
            workSessionUseCases = graph.workSessionUseCases,
            focusUseCases = graph.focusUseCases,
            workspaceSource = sources.workspaces,
            zone = zone,
            clock = { now },
        )
        store.put("record-session", vm)
        try {
            awaitContent(vm)
            assertTrue(vm.startOrResumeFocus() is RecordActionOutcome.Success)
            now += 10 * 60_000L
            vm.tick()
            assertTrue(vm.pauseFocus() is RecordActionOutcome.Success)
            now += 5 * 60_000L
            assertTrue(vm.startOrResumeFocus() is RecordActionOutcome.Success)
            now += 15 * 60_000L
            assertTrue(vm.finishFocus("完成全部交互梳理") is RecordActionOutcome.Success)

            val duration = graph.focusUseCases.getDuration(session.id)
            assertEquals(25 * 60_000L, duration.foregroundMillis)
            val focusRecord = graph.focusUseCases.listSessions(session.id).single()
            assertEquals(FocusSessionStatus.ENDED, focusRecord.status)
            assertEquals("完成全部交互梳理", focusRecord.feedback)

            assertTrue(vm.changeCurrentWorkSessionStatus(WorkSessionStatus.COMPLETED) is RecordActionOutcome.Success)
            assertEquals(WorkSessionStatus.COMPLETED, sources.workSessions.findWorkSessionById(session.id)?.status)
            assertEquals(TaskStatus.IN_PROGRESS, sources.tasks.findTaskById(task.id)?.status)
        } finally {
            withContext(Dispatchers.Main) { store.clear() }
        }
    }

    @Test
    fun recurringEventViewModelSupportsOccurrenceScopeEdit() = runBlocking {
        val graph = AppGraph(sources)
        val series = sources.fixedEvents.createEvent(
            FixedEvent(
                id = newLocalId(),
                title = "每周系统设计课",
                startsAt = at("2026-12-07", 10, 0),
                endsAt = at("2026-12-07", 11, 30),
                repeatWeekdays = setOf(1, 3),
                repeatUntil = "2026-12-30",
                reminderOffsetMinutes = 15,
            ),
        )
        val store = ViewModelStore()
        val vm = RecordDetailViewModel(
            target = LocalRecordTarget(RecordKind.EVENT, series.id, occurrenceDate = "2026-12-09"),
            taskUseCases = graph.taskUseCases,
            fixedEventUseCases = graph.fixedEventUseCases,
            workSessionUseCases = graph.workSessionUseCases,
            focusUseCases = graph.focusUseCases,
            workspaceSource = sources.workspaces,
            resourceSource = sources.resources,
            zone = zone,
        )
        store.put("record-event", vm)
        try {
            val loaded = awaitContent(vm) as RecordDetailContent.EventContent
            assertTrue(loaded.detail.supportsScopeSelection)
            val updatedDraft = loaded.detail.initialDraft.copy(title = "周三专题研讨")
            val library = WorkspaceFiles(sources, directory.resolve("resources"))
            val input = directory.resolve("课件.pdf").apply { writeText("资料") }
            val res = vm.saveFixedEvent(updatedDraft, scope = EditScope.THIS_OCCURRENCE) { saved ->
                library.saveEventResources(saved.id, saved.workspaceId, loaded.eventResources, listOf(input))
            }
            assertTrue(res is RecordActionOutcome.Success)
            assertEquals("每周系统设计课", sources.fixedEvents.findEventById(series.id)?.title)
            val overrides = sources.fixedEvents.listEvents().filter { it.seriesId == series.id }
            assertEquals(1, overrides.size)
            assertEquals("周三专题研讨", overrides.single().title)
            val after = awaitContent(vm) as RecordDetailContent.EventContent
            assertEquals(overrides.single().id, after.detail.record.id)
            assertEquals("周三专题研讨", after.detail.record.title)
            assertEquals(listOf(input.name), after.eventResources.privateFiles.values.toList())
            assertTrue(sources.resources.eventResources(series.id).privateFiles.isEmpty())
        } finally {
            withContext(Dispatchers.Main) { store.clear() }
        }
    }

    @Test
    fun existingWorkspaceResourceCanBeOpenedAndUnlinkedWithoutDeletingIt() {
        val (task, note) = runBlocking {
            val ws = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "参考资料")
            val task = sources.tasks.createTask(Task(title = "复习", workspaceId = ws.id))
            val note = sources.resources.createResource(
                ws.id, "复习提纲", null, com.kaixu.domain.model.resources.ResourceKind.TEXT, textContent = "重点",
            )
            task to note
        }
        var opened: String? = null
        mountRecord(AppGraph(sources), LocalRecordTarget(RecordKind.TASK, task.id), onOpenResource = { opened = it })
        awaitTag("edit-record")
        val select = "task-resources-workspace-${note.id}"
        val card = "task-resources-card-real-${note.id}"
        clickTag("edit-record")
        awaitTag(select)
        clickTag(select)
        clickTag("task-edit-save")
        awaitTag(card)
        clickTag(card)
        assertEquals(note.id, opened)
        clickTag("edit-record")
        awaitTag(select)
        clickTag(select)
        clickTag("task-edit-save")
        awaitTag("edit-record")
        compose.onNodeWithTag(card).assertDoesNotExist()
        runBlocking {
            assertEquals(emptySet<String>(), sources.resources.linkedResourceIds(task.id))
            assertEquals(note, sources.resources.findResourceById(note.id))
        }
    }

    private fun captureDetail(name: String, tag: String? = null) {
        val root = System.getenv("KAIXU_SCREENSHOT_DIR") ?: return
        val output = java.io.File(root, "$name.png")
        output.parentFile.mkdirs()
        compose.waitForIdle()
        val node = if (tag == null) compose.onRoot() else compose.onNodeWithTag(tag)
        Image.makeFromBitmap(node.captureToImage().asSkiaBitmap()).use {
            output.writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
    }

    @Test
    fun narrowTaskUsesSingleColumnForLinkedCards() {
        val (task, ids) = runBlocking {
            val workspace = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "资料整理")
            val task = sources.tasks.createTask(Task(newLocalId(), "核对资料", workspaceId = workspace.id))
            val ids = listOf("访谈提纲", "问卷结果").map {
                sources.resources.createResource(workspace.id, it, null, ResourceKind.TEXT, textContent = it).id
            }
            sources.resources.replaceTaskLinks(task.id, ids.toSet())
            task to ids
        }
        mountRecord(AppGraph(sources), LocalRecordTarget(RecordKind.TASK, task.id), width = 360.dp)
        awaitTag("task-stage-create")
        compose.onNodeWithTag("task-stage-suggest").assertDoesNotExist()
        val cards = ids.map { compose.onNodeWithTag("task-resources-card-real-$it") }
        cards.last().performScrollTo().assertIsDisplayed()
        assertTrue(cards[0].fetchSemanticsNode().positionInRoot.y != cards[1].fetchSemanticsNode().positionInRoot.y)
        captureDetail("narrow")
    }

    @Test
    fun sessionGoalsWriteThroughAndUnfinishedStepsMoveOnConfirmation() {
        val graph = AppGraph(sources)
        val a = TaskStep(newLocalId(), "核对数字", false)
        val b = TaskStep(newLocalId(), "提交表格", false)
        val stage = TaskStage(newLocalId(), "检查", 30, TaskStatus.TODO, listOf(a, b))
        val task = runBlocking { sources.tasks.createTask(Task(title = "统计报告", stages = listOf(stage))) }
        val now = System.currentTimeMillis()
        val first = WorkSession(newLocalId(), task.id, now - 60000, now, milestones = listOf(a.ref, b.ref))
        val next = WorkSession(newLocalId(), task.id, now + 3600000, now + 7200000)
        runBlocking { sources.workSessions.createWorkSessions(listOf(first, next)) }
        mountRecord(graph, LocalRecordTarget(RecordKind.SESSION, first.id))
        awaitTag("manage-targets")
        captureDetail("session-goals")
        clickTag("milestone-${stage.id}-item-${a.id}")
        compose.waitUntil(5_000) {
            runBlocking { sources.tasks.findTaskById(task.id)!!.stages.single().steps.first().done }
        }
        clickTag("session-complete-button")
        awaitTag("settle-next")
        captureDetail("settlement", "session-manager")
        clickTag("settle-next")
        compose.waitUntil(5_000) {
            runBlocking { sources.workSessions.findWorkSessionById(next.id)?.milestones == listOf(b.ref) }
        }
        assertEquals(WorkSessionStatus.COMPLETED, runBlocking { sources.workSessions.findWorkSessionById(first.id)?.status })
    }

    @Test
    fun focusSettlementBooksSuggestedContinuationAndKeepsFeedback() {
        val graph = AppGraph(sources)
        val stage = TaskStage(newLocalId(), "初稿", 30, TaskStatus.TODO)
        val task = runBlocking { sources.tasks.createTask(Task(title = "写报告", stages = listOf(stage))) }
        val now = System.currentTimeMillis()
        val first = WorkSession(newLocalId(), task.id, now - 60000, now + 60000, stageId = stage.id)
        runBlocking { sources.workSessions.createWorkSession(first) }
        mountRecord(graph, LocalRecordTarget(RecordKind.SESSION, first.id))
        awaitTag("session-focus-start")
        clickTag("session-focus-start")
        awaitTag("session-focus-finish")
        clickTag("session-focus-finish")
        awaitTag("settle-slot-0")
        compose.onNodeWithTag("session-focus-feedback-input").performTextReplacement("还差结论")
        clickTag("settle-slot-0")
        compose.waitUntil(5_000) {
            runBlocking { graph.workSessionUseCases.listByTask(task.id).size == 2 }
        }
        val detail = runBlocking { graph.workSessionUseCases.getDetail(first.id)!! }
        assertEquals(WorkSessionStatus.COMPLETED, detail.session.status)
        assertEquals("还差结论", detail.focusSessions.single().feedback)
        val added = runBlocking { graph.workSessionUseCases.listByTask(task.id).last() }
        assertTrue(added.startsAt >= first.endsAt)
        assertEquals(listOf(stage.ref), added.milestones)
    }

    @Test
    fun createInlineStageAndBindStageToSessionWithoutOpeningPropertiesForm() {
        val task = runBlocking { sources.tasks.createTask(Task(title = "调研报告")) }
        val session = WorkSession(newLocalId(), task.id, at("2027-01-03", 14), at("2027-01-03", 15))
        runBlocking { sources.workSessions.createWorkSession(session) }
        mountRecord(AppGraph(sources), LocalRecordTarget(RecordKind.TASK, task.id))
        awaitTag("task-stage-create")
        // 未启用 AI 时不显示 AI 建议与已移除的大纲入口
        compose.onNodeWithTag("task-stage-suggest").assertDoesNotExist()
        compose.onNodeWithTag("task-outline").assertDoesNotExist()
        clickTag("task-stage-create")
        compose.onNodeWithTag("inline-stage").performTextReplacement("访谈")
        clickTag("inline-stage-add")
        awaitTag("inline-step-open-0")
        clickTag("inline-step-open-0")
        awaitTag("inline-step-0")
        compose.onNodeWithTag("inline-step-0").performTextReplacement("预约受访者")
        clickTag("inline-step-add-0")
        compose.waitUntil(5_000) {
            runBlocking { sources.tasks.findTaskById(task.id)?.stages?.firstOrNull()?.steps?.size == 1 }
        }
        val stage = runBlocking { sources.tasks.findTaskById(task.id)!!.stages.single() }
        val step = stage.steps.single()
        // 仅阶段可关联时段，步骤本身不提供关联时段按钮
        compose.onNodeWithTag("anchor-${step.id}").assertDoesNotExist()
        awaitTag("anchor-${stage.id}")
        clickTag("anchor-${stage.id}")
        clickTag("anchor-${stage.id}-${session.id}")
        compose.waitUntil(5_000) {
            runBlocking { sources.workSessions.findWorkSessionById(session.id)?.milestones == listOf(stage.ref) }
        }
        compose.onNodeWithTag("task-stage-row-1").performScrollTo()
        captureDetail("anchor-options")
        clickTag("anchor-${stage.id}")
        captureDetail("anchored-task")
        clickTag("anchor-${stage.id}")
        clickTag("anchor-${stage.id}-${session.id}")
        compose.waitUntil(5_000) {
            runBlocking { sources.workSessions.findWorkSessionById(session.id)?.milestones?.isEmpty() == true }
        }
    }

    @Test
    fun stageEstimateSyncUpdatesTaskEstimateAndSessionShowsStageChecklist() {
        val stepA = TaskStep(newLocalId(), "收集资料", false)
        val stage1 = TaskStage(newLocalId(), "调研", 30, TaskStatus.TODO, listOf(stepA))
        val stage2 = TaskStage(newLocalId(), "编写", 90, TaskStatus.TODO)
        val task = runBlocking {
            sources.tasks.createTask(
                Task(newLocalId(), "交付报告", estimatedMinutes = 65, stages = listOf(stage1, stage2)),
            )
        }
        val session = WorkSession(
            newLocalId(),
            task.id,
            at("2027-01-03", 14),
            at("2027-01-03", 15),
            milestones = listOf(stage1.ref),
        )
        runBlocking { sources.workSessions.createWorkSession(session) }
        val graph = AppGraph(sources)
        mountRecord(graph, LocalRecordTarget(RecordKind.TASK, task.id))
        awaitTag("sync-stage-total")
        clickTag("sync-stage-total")
        compose.waitUntil(5_000) { runBlocking { sources.tasks.findTaskById(task.id)?.estimatedMinutes == 120 } }
        // 打开已关联阶段的个人时段，自动展示该阶段下的可勾选步骤清单并回写任务
        mountRecord(graph, LocalRecordTarget(RecordKind.SESSION, session.id))
        awaitTag("milestone-${stage1.id}-item-${stepA.id}")
        clickTag("milestone-${stage1.id}-item-${stepA.id}")
        compose.waitUntil(5_000) {
            runBlocking { sources.tasks.findTaskById(task.id)!!.stages.first().steps.single().done }
        }
    }

    @Test
    fun taskCardUiShowsThreePanelsWithoutNoiseAndSupportsDrillDownScheduling() {
        val graph = AppGraph(sources)
        val (workspaceId, task) = runBlocking {
            val ws = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "开序桌面端")
            val t = sources.tasks.createTask(
                Task(
                    id = newLocalId(),
                    title = "事项详情卡片重写",
                    description = "三块浮动白板 + 右栏二级钻取",
                    workspaceId = ws.id,
                    priority = TaskPriority.HIGH,
                    deadlineDate = "2026-12-20",
                    estimatedMinutes = 180,
                    blockedNote = "等待样式走查",
                    sourceExcerpt = "原始事项要求",
                ),
            )
            ws.id to t
        }
        var openedWorkspaceId: String? = null
        mountRecord(
            graph = graph,
            target = LocalRecordTarget(RecordKind.TASK, task.id),
            onOpenWorkspace = { openedWorkspaceId = it },
        )

        awaitTag("record-title")
        compose.onNodeWithTag("record-banner-panel").assertIsDisplayed()
        compose.onNodeWithTag("record-left-panel").assertIsDisplayed()
        compose.onNodeWithTag("record-right-panel").assertIsDisplayed()
        compose.onNodeWithTag("record-title").assertTextEquals("事项详情卡片重写")
        compose.onNodeWithTag("task-blocked-strip").assertExists()

        // 克制性核验：不渲染「仅我」「未同步」等冗余标签
        compose.onNodeWithText("仅我", substring = true).assertDoesNotExist()
        compose.onNodeWithText("未同步", substring = true).assertDoesNotExist()

        // 扩展模块展示与交互核验：阶段拆分、个人剩余估时、协作负责人、关联资料、来源原文
        compose.onNodeWithTag("task-stage-row-1").assertDoesNotExist()
        compose.onNodeWithTag("task-remaining-metric").assertExists()
        compose.onNodeWithTag("task-assignee-metric").assertExists()
        clickTag("task-source-toggle-excerpt")
        awaitTag("task-source-excerpt-card")
        compose.onNodeWithText("原始事项要求").assertExists()
        compose.onNodeWithText("本地已保存", substring = true).assertDoesNotExist()
        clickTag("edit-record")
        clickTag("task-add-stage-btn")
        compose.onNodeWithTag("task-stage-name-0").performTextReplacement("不保存的改动")
        clickTag("task-edit-cancel")
        awaitTag("task-assignee-metric")
        compose.onNodeWithTag("task-stage-row-1").assertDoesNotExist()
        clickTag("edit-record")
        clickTag("task-assignee-${sources.actorId}")
        clickTag("task-add-stage-btn")
        clickTag("task-steps-0-add")
        compose.onNodeWithTag("task-steps-0-text-0").performTextReplacement("对照验收项")
        compose.onNodeWithTag("task-stage-name-0").performTextReplacement("核对交付清单")
        compose.onNodeWithTag("task-edit-remaining").performTextReplacement("45")
        clickTag("task-resources-add-note")
        compose.onNodeWithTag("task-resources-name-0").performTextReplacement("任务参考笔记")
        clickTag("task-edit-save")
        awaitTag("task-assignee-metric")
        val saved = runBlocking { requireNotNull(sources.tasks.findTaskById(task.id)) }
        assertEquals(sources.actorId, saved.assigneeUserId)
        val stage = saved.stages.single()
        assertEquals("对照验收项", stage.steps.single().text)
        compose.onNodeWithText("核对交付清单").assertExists()
        compose.onNodeWithText("任务参考笔记").assertExists()
        captureDetail("stage-linked")
        clickTag("task-steps-0-item-${stage.steps.single().id}")
        compose.waitUntil(5_000) {
            runBlocking { sources.tasks.findTaskById(task.id)?.stages?.single()?.steps?.single()?.done == true }
        }

        // 顶部三个点精致悬浮菜单核验
        clickTag("record-overflow-menu")
        awaitTag("record-overflow-popover")
        compose.onNodeWithTag("task-delete-action").assertExists()
        // 再次点击触发器收起悬浮菜单
        clickTag("record-overflow-menu")

        // 点击工作区胶囊直达工作区概览
        clickTag("record-workspace-chip")
        assertEquals(workspaceId, openedWorkspaceId)

        // 一键切换状态：待办 → 进行中
        clickTag("task-status-pill")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("task-status-pill") and hasText("进行中"))
                .fetchSemanticsNodes().isNotEmpty()
        }

        // 右栏二级钻取：安排新时段
        clickTag("task-schedule-session")
        awaitTag("task-new-session-panel")
        compose.onNodeWithTag("new-session-date").performTextReplacement("2026-12-18")
        compose.onNodeWithTag("new-session-start").performTextReplacement("19:00")
        compose.onNodeWithTag("new-session-end").performTextReplacement("20:30")
        clickTag("new-session-stage-${stage.id}")
        compose.onNodeWithTag("new-session-note").assertTextEquals("核对交付清单")
        compose.onNodeWithTag("new-session-note").performTextReplacement("完成 UI 联调")
        clickTag("task-new-session-save")

        compose.waitUntil(5_000) {
            runBlocking { sources.workSessions.listWorkSessionsByTask(task.id).size == 1 }
        }
        val createdSession = runBlocking { sources.workSessions.listWorkSessionsByTask(task.id).single() }
        awaitTag("task-session-row-${createdSession.id}")
        assertEquals(stage.id, createdSession.stageId)
        assertEquals("完成 UI 联调", createdSession.note)
    }

    @Test
    fun sessionCardUiLinksToTaskAndSupportsFocus() {
        val account = LocalDataSources(database, SpaceContext.account(newLocalId(), 1))
        val graph = AppGraph(account)
        val (task, session) = runBlocking {
            val ws = account.workspaces.createWorkspace(WorkspaceKind.COURSE, "系统分析")
            val t = account.tasks.createTask(
                Task(id = newLocalId(), title = "完成架构文档", workspaceId = ws.id, priority = TaskPriority.HIGH),
            )
            val s = account.workSessions.createWorkSession(
                WorkSession(
                    id = newLocalId(),
                    taskId = t.id,
                    startsAt = at("2026-12-15", 14, 0),
                    endsAt = at("2026-12-15", 15, 30),
                    ownerUserId = account.actorId,
                    note = "整理核心模块交互图",
                ),
            )
            t to s
        }
        var openedTarget: LocalRecordTarget? = null
        var locatedDate: String? = null
        mountRecord(
            graph = graph,
            target = LocalRecordTarget(RecordKind.SESSION, session.id),
            onOpenRecord = { openedTarget = it },
            onLocateInSchedule = { locatedDate = it },
            dataSources = account,
        )

        awaitTag("record-title")
        compose.onNodeWithTag("record-title").assertTextEquals("完成架构文档")
        compose.onNodeWithText("仅我", substring = true).assertDoesNotExist()
        compose.onNodeWithText("日期").assertExists()
        compose.onNodeWithText("计划时长").assertExists()
        compose.onNodeWithTag("session-sync-label").assertDoesNotExist()
        compose.onNodeWithText("已同步到个人账号").assertDoesNotExist()
        compose.onNodeWithText("排程").assertDoesNotExist()
        compose.onNodeWithText("专注目标").assertDoesNotExist()
        compose.onNodeWithTag("session-choose-slot").assertDoesNotExist()
        compose.onNodeWithTag("session-shift-30m").assertDoesNotExist()
        compose.onNodeWithTag("session-shift-tomorrow").assertDoesNotExist()

        // 点击关联任务卡跳转任务详情
        clickTag("session-open-task")
        assertEquals(LocalRecordTarget(RecordKind.TASK, task.id), openedTarget)

        // 点击在日程视图中定位
        clickTag("session-locate-schedule")
        assertEquals("2026-12-15", locatedDate)

        compose.onNodeWithTag("session-custom-reschedule").assertDoesNotExist()
        compose.onNodeWithText("专注流水实时保存").assertDoesNotExist()

        // 启动专注并进入结束记录二级面板
        clickTag("session-focus-start")
        awaitTag("session-focus-pause")
        clickTag("session-focus-finish")
        awaitTag("session-finish-focus-panel")
        compose.onNodeWithTag("session-focus-feedback-input").performTextReplacement("模块图已收尾")
        clickTag("session-focus-confirm-finish")

        compose.waitUntil(5_000) {
            runBlocking { graph.focusUseCases.listSessions(session.id).singleOrNull()?.status == FocusSessionStatus.ENDED }
        }
        awaitTag("session-open-focus-history")
        assertNotNull(runBlocking { graph.focusUseCases.listSessions(session.id).singleOrNull()?.feedback })
    }

    @Test
    fun revokedAccountWorkspaceClosesUrgentTaskEditorAndDiscardsPreview() {
        val account = LocalDataSources(database, SpaceContext.account(newLocalId(), 1))
        val graph = AppGraph(account)
        val (workspace, task) = runBlocking {
            val workspace = account.workspaces.createWorkspace(WorkspaceKind.PROJECT, "账号工作区")
            val task = account.tasks.createTask(
                Task(newLocalId(), "紧急事项", workspaceId = workspace.id, priority = TaskPriority.URGENT),
            )
            workspace to task
        }
        val revision = requireNotNull(account.sync).revocations.value
        mountRecord(graph, LocalRecordTarget(RecordKind.TASK, task.id), dataSources = account)
        awaitTag("record-title")
        compose.onNodeWithText("紧急").assertExists()
        clickTag("edit-record")
        awaitTag("task-edit-priority-URGENT")
        compose.onNode(hasText(workspace.name) and !hasTestTag("record-workspace-chip")).assertExists()
        compose.onNodeWithTag("task-edit-title").performTextReplacement("待保存的草稿")

        val remote = object : SyncRemote {
            override suspend fun verify() = account.actorId
            override suspend fun scopes(known: List<String>) = buildJsonObject {
                putJsonArray("scopes") {}
                putJsonArray("revokedScopeKeys") { add("workspace:${workspace.id}") }
            }
            override suspend fun receipt(operationId: String): JsonObject = error("unexpected receipt")
            override suspend fun push(operations: List<JsonObject>): JsonObject = error("unexpected push")
            override suspend fun pull(key: String, revision: String, limit: Int, cursor: String?): JsonObject = error("unexpected pull")
            override suspend fun workspace(id: String): JsonObject = error("unexpected workspace")
        }
        assertEquals(SyncResult.REVOKED, runBlocking { requireNotNull(account.sync).synchronize(remote) })
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("记录已不可用，请返回上一页刷新。")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("task-edit-title").assertDoesNotExist()
        compose.onNodeWithText("紧急事项").assertDoesNotExist()
        assertTrue(requireNotNull(account.sync).revocations.value > revision)
    }

    @Test
    fun recurringEventStepProgressIsLocalToEachDate() = runBlocking {
        val first = "2026-12-07"
        val second = "2026-12-14"
        val notes = FixedEventNotes("B305", listOf(
            FixedEventNotes.Step("a", "查看资料"), FixedEventNotes.Step("b", "发言"),
        ))
        val series = sources.fixedEvents.createEvent(FixedEvent(
            newLocalId(), "每周例会", at(first, 10), at(first, 11),
            repeatWeekdays = setOf(1), repeatUntil = "2026-12-28", localNotes = notes,
        ))
        val useCases = AppGraph(sources).fixedEventUseCases
        useCases.setStepDone(series, first, "a", true)
        useCases.setStepDone(requireNotNull(useCases.findById(series.id)), second, "b", true)
        database.close()
        val reopened = LocalDataSources(openDesktopDatabase(directory.resolve("test.db")))
        try {
            val events = AppGraph(reopened).fixedEventUseCases
            val restored = requireNotNull(events.findById(series.id))
            assertEquals(listOf(setOf(first), setOf(second)), restored.localNotes.steps.map { it.completedOn })
            val target = FixedEventTarget.Occurrence(series.id, second)
            val draft = requireNotNull(events.getDetail(target, zone)).initialDraft
            events.update(target, draft.copy(title = "单次例会"), zone = zone)
            val single = requireNotNull(events.getDetail(target, zone)).record
            assertEquals("B305", single.localNotes.location)
            assertEquals(listOf(emptySet<String>(), setOf("")), single.localNotes.steps.map { it.completedOn })
            assertEquals(restored, events.findById(series.id))
        } finally {
            reopened.close()
        }
    }

    @Test
    fun movingFutureSeriesKeepsSelectedProgressAndLeavesEarlierDatesAlone() = runBlocking {
        val first = "2026-12-07"
        val selected = "2026-12-14"
        val moved = "2026-12-15"
        val series = sources.fixedEvents.createEvent(FixedEvent(
            newLocalId(), "例会", at(first, 10), at(first, 11), repeatWeekdays = setOf(1),
            repeatUntil = "2026-12-28", localNotes = FixedEventNotes("B305", listOf(
                FixedEventNotes.Step("a", "查看资料", setOf(first)),
                FixedEventNotes.Step("b", "发言", setOf(selected)),
            )),
        ))
        val events = AppGraph(sources).fixedEventUseCases
        val target = FixedEventTarget.Occurrence(series.id, selected)
        val draft = requireNotNull(events.getDetail(target, zone)).initialDraft.copy(
            startsAt = at(moved, 10), endsAt = at(moved, 11), repeatWeekdays = setOf(2),
            localNotes = series.localNotes.copy(location = "C301"),
        )
        events.update(target, draft, EditScope.THIS_AND_FUTURE, zone = zone)
        val earlier = requireNotNull(events.findById(series.id))
        assertEquals(series.localNotes, earlier.localNotes)
        val next = sources.fixedEvents.listEvents().single { it.id != series.id }
        assertEquals("C301", next.localNotes.location)
        assertEquals(listOf(emptySet<String>(), setOf(moved)), next.localNotes.steps.map { it.completedOn })
    }

    @Test
    fun sharedFixedEventCardDisplaysReadOnlyBannerAndHidesEditAction() {
        val graph = AppGraph(sources)
        val sharedEvent = runBlocking {
            val ws = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "协作项目")
            sources.fixedEvents.createEvent(
                FixedEvent(
                    id = newLocalId(),
                    title = "团队共享评审",
                    localNotes = FixedEventNotes(steps = listOf(FixedEventNotes.Step("readonly", "评审"))),
                    startsAt = at("2026-12-16", 10, 0),
                    endsAt = at("2026-12-16", 11, 0),
                    description = "共享只读议程",
                    workspaceId = ws.id,
                    createdBy = "other-member",
                ),
            )
        }
        var locatedDate: String? = null
        mountRecord(
            graph = graph,
            target = LocalRecordTarget(RecordKind.EVENT, sharedEvent.id),
            onLocateInSchedule = { locatedDate = it },
        )

        awaitTag("record-title")
        compose.onNodeWithTag("record-title").assertTextEquals("团队共享评审")
        compose.onNodeWithTag("record-readonly-banner").assertExists()
        compose.onNodeWithTag("edit-record").assertDoesNotExist()
        compose.onNodeWithTag("event-steps-item-readonly").assertHasNoClickAction()
        compose.onNodeWithTag("event-resources-add-note").assertDoesNotExist()
        clickTag("event-locate-schedule")
        assertEquals("2026-12-16", locatedDate)
    }

    @Test
    fun singleColumnEventEditorScrollsWithPageAndValidatesTimes() {
        val event = runBlocking {
            sources.fixedEvents.createEvent(
                FixedEvent(
                    id = newLocalId(), title = "小组研讨",
                    startsAt = at("2026-12-16", 14), endsAt = at("2026-12-16", 15),
                ),
            )
        }
        mountRecord(AppGraph(sources), LocalRecordTarget(RecordKind.EVENT, event.id), width = 760.dp)
        awaitTag("edit-record")
        clickTag("edit-record")
        val end = compose.onNodeWithTag("event-edit-end")
        end.performScrollTo().assertIsDisplayed()
        end.performTextReplacement("14:00")
        clickTag("event-edit-save")
        compose.onNodeWithText("请输入有效日期，且结束时间需晚于开始时间").assertExists()
        end.performTextReplacement("16:00")
        compose.onNodeWithText("请输入有效日期，且结束时间需晚于开始时间").assertDoesNotExist()
        clickTag("event-edit-cancel")
        assertEquals(event.endsAt, runBlocking { sources.fixedEvents.findEventById(event.id)?.endsAt })
    }

    @Test
    fun eventUploadCommitsToWorkspaceOnlyOnSaveAndReusesExistingCopy() {
        val input = directory.resolve("课程讲义.pdf").apply { writeText("原文") }
        val workspace = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "高数") }
        val event = runBlocking {
            sources.fixedEvents.createEvent(FixedEvent(
                id = newLocalId(), title = "复习", startsAt = at("2026-12-16", 10), endsAt = at("2026-12-16", 11), workspaceId = workspace.id,
            ))
        }
        var opened: String? = null
        mountRecord(AppGraph(sources), LocalRecordTarget(RecordKind.EVENT, event.id),
            onOpenResource = { opened = it }, pickedFiles = listOf(input))
        fun pick() {
            awaitTag("edit-record")
            clickTag("edit-record")
            clickTag("event-resources-add-file")
            awaitTag("resource-browse")
            clickTag("resource-browse")
            awaitTag("event-pending-0-remove")
        }
        pick()
        compose.onNodeWithTag("event-pending-0-remove").performScrollTo()
        compose.waitForIdle()
        val output = java.io.File("build/reports/workspaces/event-file-editor.png")
        output.parentFile.mkdirs()
        Image.makeFromBitmap(compose.onRoot().captureToImage().asSkiaBitmap()).use {
            output.writeBytes(requireNotNull(it.encodeToData()).bytes)
        }
        clickTag("event-edit-cancel")
        assertTrue(runBlocking { sources.resources.listResourcesByWorkspace(workspace.id).isEmpty() })
        assertTrue(!directory.resolve("resources").exists())
        repeat(2) {
            pick()
            clickTag("event-edit-save")
            awaitTag("edit-record")
            val saved = runBlocking { sources.resources.listResourcesByWorkspace(workspace.id).single() }
            clickTag("event-resources-card-real-${saved.id}")
            assertEquals(saved.id, opened)
            assertEquals("原文", WorkspaceFiles(sources, directory.resolve("resources")).location(saved).toFile().readText())
        }
        val reopened = openDesktopDatabase(directory.resolve("test.db"))
        try {
            runBlocking {
                val data = LocalDataSources(reopened).resources
                assertEquals(setOf(opened), data.eventResources(event.id).workspaceIds)
                assertEquals(listOf(event.title), data.linkedEventTitles(requireNotNull(opened)))
                assertTrue(runCatching { data.deleteResource(requireNotNull(opened), 0) }.isFailure)
            }
        } finally {
            reopened.close()
        }
    }

    @Test
    fun independentEventKeepsPrivateCopyUntilUnlinked() {
        val input = directory.resolve("备忘.txt").apply { writeText("附件内容") }
        val event = runBlocking {
            sources.fixedEvents.createEvent(FixedEvent(
                id = newLocalId(), title = "独立事件", startsAt = at("2026-12-16", 10), endsAt = at("2026-12-16", 11),
            ))
        }
        mountRecord(AppGraph(sources), LocalRecordTarget(RecordKind.EVENT, event.id), pickedFiles = listOf(input))
        awaitTag("edit-record")
        clickTag("edit-record")
        clickTag("event-resources-add-file")
        clickTag("resource-browse")
        clickTag("event-edit-save")
        awaitTag("edit-record")
        val links = runBlocking { sources.resources.eventResources(event.id) }
        assertTrue(links.workspaceIds.isEmpty())
        val (id, name) = links.privateFiles.entries.single()
        awaitTag("event-resources-card-file-$id")
        val library = WorkspaceFiles(sources, directory.resolve("resources"))
        runBlocking { library.recoverPendingImports() }
        val copy = library.location(id, name).toFile()
        assertEquals("附件内容", copy.readText())
        clickTag("edit-record")
        clickTag("event-file-$id-remove")
        clickTag("event-edit-save")
        awaitTag("edit-record")
        compose.waitUntil(5_000) { !copy.exists() }
        assertEquals("附件内容", input.readText())
    }

    @Test
    fun fixedEventUnifiedEditActivatesBannerLeftAndRightTimeEditorTogether() {
        val graph = AppGraph(sources)
        val event = runBlocking {
            val ws = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "软件架构")
            sources.fixedEvents.createEvent(
                FixedEvent(
                    id = newLocalId(),
                    title = "架构研讨课",
                    startsAt = at("2026-12-16", 14, 0),
                    endsAt = at("2026-12-16", 15, 30),
                    description = "原教室 B204",
                    workspaceId = ws.id,
                    reminderOffsetMinutes = 15,
                ),
            )
        }
        val resource = runBlocking {
            sources.resources.createResource(
                requireNotNull(event.workspaceId), "课程大纲", null, ResourceKind.TEXT, textContent = "课程内容",
            )
        }
        var openedResource: String? = null
        mountRecord(
            graph = graph,
            target = LocalRecordTarget(RecordKind.EVENT, event.id),
            onOpenResource = { openedResource = it },
        )

        awaitTag("record-title")
        compose.onNodeWithTag("record-title").assertTextEquals("架构研讨课")
        compose.onNodeWithTag("record-editing-badge").assertDoesNotExist()
        compose.onNodeWithTag("event-right-editor").assertDoesNotExist()

        // 核验已移除重复的「调整时间与重复」按钮，且标题更新为「时间」并显示扩展模块
        compose.onNodeWithTag("event-adjust-time").assertDoesNotExist()
        compose.onNodeWithText("调整时间与重复").assertDoesNotExist()
        compose.onNodeWithText("时间与节奏").assertDoesNotExist()
        compose.onNodeWithText("时间").assertExists()
        compose.onNodeWithText("步骤").assertDoesNotExist()
        compose.onNodeWithText("架构研讨课 · 提纲").assertDoesNotExist()
        compose.onNodeWithText("重复时间").assertExists()
        listOf("本地日程已保护", "议程与准备要点", "线下固定空间", "议程资料", "标准课表", "日程轴联动").forEach {
            compose.onNodeWithText(it, substring = true).assertDoesNotExist()
        }
        compose.onNodeWithText("调整").assertDoesNotExist()
        compose.onNodeWithText("设置").assertDoesNotExist()
        val resourceCard = "event-resources-card-real-${resource.id}"
        compose.onNodeWithTag(resourceCard).assertDoesNotExist()
        clickTag("record-overflow-menu")
        awaitTag("event-copy-summary")
        compose.onNodeWithText("修改地点与空间").assertDoesNotExist()
        compose.onNodeWithText("从本地日程轴", substring = true).assertDoesNotExist()
        clickTag("record-overflow-menu")

        clickTag("edit-record")
        clickTag("event-steps-add")
        compose.onNodeWithTag("event-steps-text-0").performTextReplacement("放弃这一步")
        clickTag("event-resources-add-note")
        compose.onNodeWithTag("event-resources-name-0").performTextReplacement("放弃这条笔记")
        clickTag("event-edit-cancel")
        compose.onNodeWithText("放弃这一步").assertDoesNotExist()
        compose.onNodeWithText("放弃这条笔记").assertDoesNotExist()

        // 点击顶栏唯一编辑入口「编辑事件」统一激活顶栏、左栏与右栏时间重复面板
        clickTag("edit-record")
        awaitTag("record-editing-badge")
        awaitTag("event-edit-title")
        awaitTag("event-edit-description")
        awaitTag("event-right-editor")

        compose.onNodeWithTag("event-edit-title").performTextReplacement("架构评审课")
        compose.onNodeWithTag("event-edit-description").performTextReplacement("改至教研楼 C301")
        compose.onNodeWithTag("event-edit-start").performTextReplacement("15:00")
        compose.onNodeWithTag("event-edit-end").performTextReplacement("16:30")
        compose.onNodeWithTag("event-edit-location").performTextReplacement("C301")
        clickTag("event-steps-add")
        compose.onNodeWithTag("event-steps-text-0").performTextReplacement("核对版本")
        clickTag("event-steps-add")
        clickTag("event-steps-remove-1")
        clickTag("event-steps-add")
        compose.onNodeWithTag("event-steps-text-1").performTextReplacement("整理笔记")
        awaitTag("event-resources-workspace-${resource.id}")
        clickTag("event-resources-workspace-${resource.id}")
        clickTag("event-resources-add-note")
        compose.onNodeWithTag("event-resources-name-0").performTextReplacement("我的笔记")
        compose.onNodeWithTag("event-resources-content-0").performTextReplacement("补充说明")
        clickTag("event-resources-add-link")
        compose.onNodeWithTag("event-resources-name-1").performTextReplacement("参考链接")
        compose.onNodeWithTag("event-resources-content-1").performTextReplacement("invalid")
        clickTag("event-edit-save")
        compose.onNodeWithTag("record-editing-badge").assertExists()
        assertEquals("架构研讨课", runBlocking { sources.fixedEvents.findEventById(event.id)?.title })
        compose.onNodeWithTag("event-resources-content-1").performTextReplacement("https://example.org")
        clickTag("event-edit-save")

        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("record-title") and hasText("架构评审课"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("record-editing-badge").assertDoesNotExist()
        compose.onNodeWithTag("event-right-editor").assertDoesNotExist()
        val updated = requireNotNull(runBlocking { sources.fixedEvents.findEventById(event.id) })
        assertEquals("架构评审课", updated.title)
        assertEquals("改至教研楼 C301", updated.description)
        assertEquals(at("2026-12-16", 15, 0), updated.startsAt)
        assertEquals(at("2026-12-16", 16, 30), updated.endsAt)
        listOf("核对版本", "整理笔记", "C301", "参考链接").forEach { compose.onNodeWithText(it).assertExists() }
        clickTag("event-steps-item-${updated.localNotes.steps.first().id}")
        compose.waitUntil(5_000) {
            runBlocking { sources.fixedEvents.findEventById(event.id)?.localNotes?.steps?.first()?.completedOn == setOf("") }
        }
        clickTag(resourceCard)
        assertEquals(resource.id, openedResource)
        clickTag("edit-record")
        awaitTag("event-resources-workspace-${resource.id}")
        clickTag("event-resources-workspace-${resource.id}")
        clickTag("event-edit-save")
        awaitTag("edit-record")
        compose.onNodeWithTag(resourceCard).assertDoesNotExist()
        assertNotNull(runBlocking { sources.resources.findResourceById(resource.id) })

        compose.runOnUiThread { visible.value = false }
        compose.waitForIdle()
        database.close()
        runBlocking {
            val file = directory.resolve("test.db")
            val reopened = LocalDataSources(openDesktopDatabase(file))
            try {
                val events = AppGraph(reopened).fixedEventUseCases
                val restored = requireNotNull(events.findById(event.id))
                val notes = restored.localNotes
                assertEquals("C301", notes.location)
                assertEquals(listOf("核对版本", "整理笔记"), notes.steps.map { it.text })
                assertEquals(listOf(setOf(""), emptySet()), notes.steps.map { it.completedOn })
                assertEquals(listOf("我的笔记", "参考链接"), notes.links.map { it.name })
                assertEquals(listOf("补充说明", "https://example.org"), notes.links.map { it.content })
                assertEquals(listOf(false, true), notes.links.map { it.isLink })
                events.update(FixedEventTarget.SingleOrSeries(event.id),
                    restored.toDraft().copy(localNotes = FixedEventNotes()), zone = zone)
            } finally {
                reopened.close()
            }
            val cleared = LocalDataSources(openDesktopDatabase(file))
            try {
                assertEquals(FixedEventNotes(), cleared.fixedEvents.findEventById(event.id)?.localNotes)
            } finally {
                cleared.close()
            }
        }
    }

    @Test
    fun sessionStepHoverStaysBetweenRestingAndHoveredBackgrounds() {
        val session = runBlocking {
            val task = sources.tasks.createTask(Task(id = newLocalId(), title = "核对步骤"))
            sources.workSessions.createWorkSession(
                WorkSession(
                    id = newLocalId(), taskId = task.id, ownerUserId = LOCAL_ACTOR_ID,
                    startsAt = at("2026-12-17", 10), endsAt = at("2026-12-17", 11),
                    localNotes = WorkSessionNotes(steps = listOf(TaskStep("hover", "核对步骤", false))),
                ),
            )
        }
        mountRecord(AppGraph(sources), LocalRecordTarget(RecordKind.SESSION, session.id))
        val tag = "session-steps-item-hover"
        awaitTag(tag)
        compose.waitForIdle()
        val step = compose.onNodeWithTag(tag)
        // 在步骤右侧的空白处逐帧采样，避免文字和勾选图标干扰。
        fun backgroundRed(): Float {
            val pixels = step.captureToImage().toPixelMap()
            return pixels[pixels.width * 3 / 4, pixels.height / 2].red
        }
        fun frames() = List(12) {
            compose.mainClock.advanceTimeByFrame()
            backgroundRed()
        }
        val resting = backgroundRed()
        compose.mainClock.autoAdvance = false
        try {
            step.performMouseInput { moveTo(center) }
            val enter = frames()
            compose.onNodeWithTag("session-status-pill").performMouseInput { moveTo(center) }
            val exit = frames()
            val hovered = enter.last()
            assertTrue("悬停应有浅色反馈", hovered < resting)
            assertEquals(resting, exit.last(), .005f)
            assertTrue("过渡中出现深色闪烁 $enter $exit", (enter + exit).all { it >= hovered - .005f })
        } finally {
            compose.mainClock.autoAdvance = true
        }
        clickTag(tag)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("1 / 1")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun workSessionUnifiedEditUpdatesTimeNoteAndTargetInOneSave() {
        val graph = AppGraph(sources)
        val session = runBlocking {
            val ws = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "时段资料验证")
            val t = sources.tasks.createTask(Task(id = newLocalId(), title = "统一编辑验证任务", workspaceId = ws.id,
                stages = listOf(TaskStage(newLocalId(), "准备材料", 20, TaskStatus.TODO),
                    TaskStage(newLocalId(), "编写初稿", 40, TaskStatus.TODO))))
            sources.workSessions.createWorkSession(
                WorkSession(
                    id = newLocalId(),
                    taskId = t.id,
                    startsAt = at("2026-12-17", 10, 0),
                    endsAt = at("2026-12-17", 11, 0),
                    ownerUserId = LOCAL_ACTOR_ID,
                    stageId = t.stages.first().id,
                    note = "初始备注",
                ),
            )
        }
        val taskId = requireNotNull(session.taskId)
        val resource = runBlocking {
            val workspaceId = requireNotNull(sources.tasks.findTaskById(taskId)?.workspaceId)
            val file = sources.resources.createResource(workspaceId, "任务资料", null, ResourceKind.TEXT, textContent = "原文")
            sources.resources.replaceTaskLinks(taskId, setOf(file.id))
            file
        }
        val other = runBlocking {
            sources.workSessions.createWorkSession(session.copy(id = newLocalId(),
                startsAt = at("2026-12-17", 13), endsAt = at("2026-12-17", 14),
                localNotes = WorkSessionNotes(steps = listOf(TaskStep("other", "另一时段", false)))))
        }
        mountRecord(graph, LocalRecordTarget(RecordKind.SESSION, session.id))
        awaitTag("record-title")
        compose.onNodeWithText("准备材料").assertExists()
        val nextStage = runBlocking { requireNotNull(sources.tasks.findTaskById(taskId)).stages.last() }
        compose.onNodeWithText("准备资料").assertDoesNotExist()
        clickTag("edit-record")
        clickTag("session-steps-add")
        compose.onNodeWithTag("session-steps-text-0").performTextReplacement("取消输入")
        clickTag("session-edit-cancel")
        assertEquals(session, runBlocking { sources.workSessions.findWorkSessionById(session.id) })
        clickTag("edit-record")
        awaitTag("record-editing-badge")
        awaitTag("session-edit-note")
        awaitTag("session-edit-start")
        awaitTag("session-edit-target")

        clickTag("session-stage-${session.stageId}")
        clickTag("session-stage-${nextStage.id}")
        compose.onNodeWithTag("session-edit-note").performTextReplacement("更新后的时段目标")
        compose.onNodeWithTag("session-edit-start").performTextReplacement("10:30")
        compose.onNodeWithTag("session-edit-end").performTextReplacement("12:00")
        clickTag("session-steps-add")
        compose.onNodeWithTag("session-steps-text-0").performTextReplacement("准备时段资料")
        clickTag("session-steps-add")
        compose.onNodeWithTag("session-steps-text-1").performTextReplacement("撰写摘要")
        clickTag("session-resources-workspace-${resource.id}")
        clickTag("session-resources-add-note")
        compose.onNodeWithTag("session-resources-name-0").performTextReplacement("时段资料")
        compose.onNodeWithTag("session-resources-content-0").performTextReplacement("笔记正文")
        clickTag("session-resources-add-link")
        compose.onNodeWithTag("session-resources-name-1").performTextReplacement("参考链接")
        compose.onNodeWithTag("session-resources-content-1").performTextReplacement("invalid")
        clickTag("session-edit-save")
        compose.onNodeWithTag("session-resources-content-0").assertTextEquals("笔记正文")
        assertEquals(session, runBlocking { sources.workSessions.findWorkSessionById(session.id) })
        compose.onNodeWithTag("session-resources-content-1").performTextReplacement("https://example.org")
        clickTag("session-target-preset-25")
        compose.onNodeWithTag("session-edit-target").assertTextEquals("25")
        compose.onNodeWithTag("session-edit-target").performTextReplacement("75")
        clickTag("session-edit-save")

        compose.waitUntil(5_000) {
            runBlocking { sources.workSessions.findWorkSessionById(session.id)?.note == "更新后的时段目标" }
        }
        awaitTag("edit-record")
        compose.onNodeWithText("准备时段资料").assertExists()
        compose.onNodeWithText("时段资料").assertExists()
        val updated = requireNotNull(runBlocking { sources.workSessions.findWorkSessionById(session.id) })
        assertEquals(at("2026-12-17", 10, 30), updated.startsAt)
        assertEquals(at("2026-12-17", 12, 0), updated.endsAt)
        assertEquals(75 * 60L, updated.focusTargetSeconds)
        clickTag("session-steps-item-${updated.localNotes.steps.first().id}")
        compose.waitUntil(5_000) {
            runBlocking { sources.workSessions.findWorkSessionById(session.id)?.localNotes?.steps?.first()?.done == true }
        }
        compose.runOnUiThread { visible.value = false }
        compose.waitForIdle()
        database.close()
        runBlocking {
            val file = directory.resolve("test.db")
            val reopened = LocalDataSources(openDesktopDatabase(file))
            try {
                val sessions = AppGraph(reopened).workSessionUseCases
                val restored = requireNotNull(sessions.findById(session.id))
                assertEquals(nextStage.id, restored.stageId)
                val notes = restored.localNotes
                assertEquals(updated, restored.copy(localNotes = updated.localNotes))
                assertEquals(listOf("准备时段资料", "撰写摘要"), notes.steps.map { it.text })
                assertEquals(listOf(true, false), notes.steps.map { it.done })
                assertEquals(listOf("时段资料", "参考链接"), notes.links.map { it.name })
                assertEquals(listOf("笔记正文", "https://example.org"), notes.links.map { it.content })
                assertEquals(listOf(false, true), notes.links.map { it.isLink })
                assertEquals(setOf(resource.id), notes.workspaceIds)
                sessions.update(session.id, restored.toEditDraft().copy(
                    localNotes = WorkSessionNotes(),
                    stageChange = WorkSessionStageChange(null),
                ), restored)
            } finally {
                reopened.close()
            }
            val cleared = LocalDataSources(openDesktopDatabase(file))
            try {
                val clearedSession = requireNotNull(cleared.workSessions.findWorkSessionById(session.id))
                assertEquals(WorkSessionNotes(), clearedSession.localNotes)
                assertEquals(null, clearedSession.stageId)
                assertEquals(other, cleared.workSessions.findWorkSessionById(other.id))
                assertEquals(setOf(resource.id), cleared.resources.linkedResourceIds(taskId))
                assertEquals("原文", cleared.resources.findResourceById(resource.id)?.textContent)
            } finally {
                cleared.close()
            }
        }
    }

    @Test
    fun aiBreakdownDialogSupportsInlineEditAndReplaceTodoWithSessionWarning() {
        val activeStage = TaskStage("stage-active", "进行中阶段", 40, TaskStatus.IN_PROGRESS)
        val todoStage = TaskStage("stage-todo", "旧未开始阶段", 30, TaskStatus.TODO)
        val task = Task(
            id = newLocalId(),
            title = "AI 拆解测试任务",
            stages = listOf(activeStage, todoStage),
        )
        val preferences = ChatPreferences(directory, LOCAL_ACTOR_ID)
        val profile = ChatProfile(enabled = true, endpoint = "https://example.invalid/v1/chat/completions", model = "demo", hasKey = true)
        var applied: List<TaskStage>? = null

        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner) {
                    KaiXuTheme {
                        AiBreakdownDialog(
                            task = task,
                            stage = null,
                            preferences = preferences,
                            profile = profile,
                            resources = emptyList(),
                            linkedSessionCountByStageId = mapOf(todoStage.id to 1),
                            onDismiss = {},
                            onApply = { applied = it },
                            breakdown = {
                                listOf(
                                    TaskStage(
                                        id = "ai-stage-1",
                                        name = "AI 原阶段",
                                        estimatedMinutes = 45,
                                        status = TaskStatus.TODO,
                                        goal = "原交付目标",
                                        steps = listOf(
                                            TaskStep("ai-step-1", "步骤一", false),
                                            TaskStep("ai-step-2", "步骤二", false),
                                        ),
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        }

        awaitTag("ai-breakdown-send")
        clickTag("ai-breakdown-send")
        awaitTag("ai-stage-name-0")

        compose.onNodeWithTag("ai-stage-name-0").performTextReplacement("调整后阶段")
        compose.onNodeWithTag("ai-stage-duration-0").performTextReplacement("75")
        compose.onNodeWithTag("ai-stage-goal-0").performTextReplacement("新交付目标")
        compose.onNodeWithTag("ai-stage-0-step-0").performTextReplacement("修改后的步骤一")
        clickTag("ai-stage-0-step-remove-1")
        clickTag("ai-stage-0-step-add")
        awaitTag("ai-stage-0-step-1")
        compose.onNodeWithTag("ai-stage-0-step-1").performTextReplacement("新增步骤二")

        clickTag("ai-apply-mode-replace-todo")
        awaitTag("ai-replace-todo-notice")
        compose.onNodeWithText("其中 1 个未开始阶段已关联计划时段，替换后将自动解除这些时段的阶段关联。").assertIsDisplayed()

        clickTag("ai-breakdown-adopt")
        compose.waitUntil(5_000) { applied != null }

        val result = requireNotNull(applied)
        assertEquals(listOf("stage-active", "ai-stage-1"), result.map { it.id })
        val adopted = result[1]
        assertEquals("调整后阶段", adopted.name)
        assertEquals(75, adopted.estimatedMinutes)
        assertEquals("新交付目标", adopted.goal)
        assertEquals(listOf("修改后的步骤一", "新增步骤二"), adopted.steps.map { it.text })
    }

    @Test
    fun sessionConflictDialogDisplaysAndSelectsStageBindings() {
        val stageA = TaskStage("st-a", "方案设计", 30, TaskStatus.TODO)
        val stageB = TaskStage("st-b", "接口联调", 45, TaskStatus.TODO)
        val local = WorkSession(
            id = "sess-1",
            taskId = "task-1",
            startsAt = at("2026-12-22", 9, 0),
            endsAt = at("2026-12-22", 10, 0),
            ownerUserId = LOCAL_ACTOR_ID,
        ).withMilestones(listOf(stageA.ref))
        val remote = local.withMilestones(listOf(stageB.ref))
        val peer = SessionVersion(remote, version = 2, deleted = false)
        var submitted: Set<SessionField>? = null

        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner) {
                    KaiXuTheme {
                        SessionConflictDialog(
                            local = local,
                            peer = peer,
                            task = "同步冲突任务",
                            busy = false,
                            error = null,
                            fullScreen = true,
                            close = {},
                            stages = listOf(stageA, stageB),
                            submit = { fields, _, _ -> submitted = fields },
                        )
                    }
                }
            }
        }

        awaitTag("session-local-STAGES")
        compose.onNodeWithText("阶段：方案设计").assertIsDisplayed()
        compose.onNodeWithText("阶段：接口联调").assertIsDisplayed()
        clickTag("session-local-STAGES")
        clickTag("session-sync-adopt")
        assertEquals(setOf(SessionField.STAGES), submitted)
    }

    @Test
    fun weekInspectorDisplaysMultiStageSummaryForMultiStageSlot() {
        val stageA = TaskStage("st-a", "方案设计", 30, TaskStatus.TODO)
        val stageB = TaskStage("st-b", "接口联调", 45, TaskStatus.TODO)
        val task = Task(id = "task-multi", title = "多阶段周排程任务", estimatedMinutes = 75, stages = listOf(stageA, stageB))
        val slot = WorkSession(
            id = "sess-multi",
            taskId = task.id,
            startsAt = at("2031-05-05", 9, 0),
            endsAt = at("2031-05-05", 10, 0),
            ownerUserId = LOCAL_ACTOR_ID,
        ).withMilestones(listOf(stageA.ref, stageB.ref))
        assertEquals(null, slot.stageId)
        val plan = WeeklyPlan(
            WeekInput(LOCAL_ACTOR_ID, listOf(task), emptyMap(), listOf(slot), emptyList(), at("2031-05-05", 8, 0)),
            WeekRules("2031-05-05"),
            zone,
        )

        compose.setContent {
            if (visible.value) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner) {
                    KaiXuTheme {
                        WeekInspector(
                            plan = plan,
                            slot = slot,
                            tasks = listOf(task),
                            problem = null,
                            busy = false,
                            edit = { _, _ -> },
                            editTime = {},
                            close = {},
                        )
                    }
                }
            }
        }

        compose.onNodeWithText("方案设计 等 2 个阶段", substring = true).assertIsDisplayed()
    }

    @Test
    fun stageCardQuickSchedulePrefillsStageBudgetInheritsAddedSegmentAndShowsLinkedChips() {
        val graph = AppGraph(sources)
        val stageDone = TaskStage(newLocalId(), "已完成阶段", 30, TaskStatus.COMPLETED)
        val stageTodo = TaskStage(newLocalId(), "核心开发", 90, TaskStatus.TODO)
        val task = runBlocking {
            sources.tasks.createTask(
                Task(
                    id = newLocalId(),
                    title = "单阶段就地排期任务",
                    estimatedMinutes = 120,
                    stages = listOf(stageDone, stageTodo),
                ),
            )
        }
        mountRecord(graph, LocalRecordTarget(RecordKind.TASK, task.id))
        awaitTag("record-title")

        // 任务尚无任何时段时，未完成阶段可见「排期」，已完成阶段不显示「排期」
        awaitTag("stage-schedule-${stageTodo.id}")
        compose.onNodeWithTag("stage-schedule-${stageTodo.id}").assertIsDisplayed()
        compose.onNodeWithTag("stage-schedule-${stageDone.id}").assertDoesNotExist()

        // 预先为 stageTodo 安排 30m 未来时段 -> 再次点击「排期」时应预填剩余 60m 并提示估时 90m · 已排 30m
        val futureBase = System.currentTimeMillis() + 2 * 86_400_000L
        val futureDate = zone.localDateOf(futureBase)
        runBlocking {
            sources.workSessions.createWorkSession(
                WorkSession(
                    id = newLocalId(),
                    taskId = task.id,
                    startsAt = zone.atLocalDateTimeMillis(futureDate, 9 * 60 * 60_000L),
                    endsAt = zone.atLocalDateTimeMillis(futureDate, 9 * 60 * 60_000L + 30 * 60_000L),
                    ownerUserId = LOCAL_ACTOR_ID,
                ).withMilestones(listOf(stageTodo.ref)),
            )
        }
        // 触发详情页刷新后点击阶段卡片「排期」
        clickTag("stage-schedule-${stageTodo.id}")
        awaitTag("plan-dialog")
        awaitTag("plan-stage-context")
        compose.onNodeWithText("正在为阶段「核心开发」排期").assertIsDisplayed()
        compose.onNodeWithText("估时 90m · 已排 30m").assertIsDisplayed()
        compose.onNodeWithTag("plan-total").assertTextEquals("60 分钟")
        compose.onNode(
            hasAnyAncestor(hasTestTag("plan-part-0")) and hasText("核心开发", substring = true),
        ).assertIsDisplayed().assertIsSelected()

        // 追加一段并保存 -> 两段均自动继承 stageTodo 绑定
        clickTag("plan-add")
        awaitTag("plan-part-1")
        compose.onNode(
            hasAnyAncestor(hasTestTag("plan-part-1")) and hasText("核心开发", substring = true),
        ).assertIsDisplayed().assertIsSelected()
        clickTag("plan-save")

        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("plan-dialog").fetchSemanticsNodes().isEmpty()
        }
        val saved = runBlocking { sources.workSessions.listWorkSessionsByTask(task.id) }
        assertEquals(3, saved.size)
        assertTrue(saved.all { it.milestones == listOf(stageTodo.ref) && it.stageId == stageTodo.id })
        // 返回详情页后阶段卡片下方立即可见关联时段胶囊
        awaitTag("anchor-${stageTodo.id}")
        compose.onNodeWithText("调整时段").assertIsDisplayed()
    }
}
