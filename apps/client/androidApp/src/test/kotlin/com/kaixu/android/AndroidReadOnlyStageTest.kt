package com.kaixu.android

import com.kaixu.android.presentation.components.formatSliceMilestoneMarker
import com.kaixu.android.presentation.components.formatStageDuration
import com.kaixu.android.presentation.components.resolveFocusStages
import com.kaixu.android.presentation.ui.scheduling.sliceMarkers
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.remote.WorkspaceReads
import com.kaixu.domain.model.scheduling.CalendarBlockKind
import com.kaixu.domain.model.scheduling.CalendarDaySlice
import com.kaixu.domain.model.scheduling.CalendarEventBlock
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.TaskStep
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*

class AndroidReadOnlyStageTest {
    @Test
    fun workspaceReadsParsesReadTaskStagesAndSteps() = runTest {
        val accountId = UUID.randomUUID().toString()
        val workspaceId = UUID.randomUUID().toString()
        val taskId = UUID.randomUUID().toString()
        val stageId = UUID.randomUUID().toString()
        val stepId = UUID.randomUUID().toString()

        val reads = WorkspaceReads(SpaceContext.account(accountId, 1L)) { _ ->
            buildJsonObject {
                put("id", taskId)
                put("workspaceId", workspaceId)
                put("title", "在线阶段任务")
                put("description", "测试阶段读取")
                put("status", "IN_PROGRESS")
                put("priority", "HIGH")
                put("deadlineDate", JsonNull)
                put("deadlineAt", JsonNull)
                put("estimatedMinutes", 90)
                put("blockedNote", JsonNull)
                put("assigneeUserId", JsonNull)
                put("completedAt", JsonNull)
                put("version", 3)
                put("createdAt", "2026-12-20T09:00:00+08:00")
                put("updatedAt", "2026-12-20T10:00:00+08:00")
                putJsonArray("stages") {
                    addJsonObject {
                        put("id", stageId)
                        put("name", "实验验证")
                        put("goal", "完成基准测试")
                        put("estimatedMinutes", 60)
                        put("status", "IN_PROGRESS")
                        putJsonArray("steps") {
                            addJsonObject {
                                put("id", stepId)
                                put("text", "准备测试数据集")
                                put("done", true)
                            }
                        }
                    }
                }
            }
        }

        val task = reads.task(workspaceId, taskId)
        assertEquals(1, task.stages.size)
        val stage = task.stages.single()
        assertEquals(stageId, stage.id)
        assertEquals("实验验证", stage.name)
        assertEquals("完成基准测试", stage.goal)
        assertEquals(60, stage.estimatedMinutes)
        assertEquals(TaskStatus.IN_PROGRESS, stage.status)
        assertEquals(listOf(TaskStep(stepId, "准备测试数据集", true)), stage.steps)
    }

    @Test
    fun sliceMarkersAndFormattingHelpersProduceReadableStageLabels() {
        assertEquals("45m", formatStageDuration(45))
        assertEquals("2h", formatStageDuration(120))
        assertEquals("1.5h", formatStageDuration(90))
        assertEquals("阶段 · 方案设计（1/2）", formatSliceMilestoneMarker("方案设计（1/2）"))
        assertEquals("阶段 · 实验验证", formatSliceMilestoneMarker("阶段 · 实验验证"))
        assertEquals(null, formatSliceMilestoneMarker("   "))

        val slice = CalendarDaySlice(
            sliceKey = "s1",
            date = "2026-12-22",
            block = CalendarEventBlock(
                key = "b1",
                kind = CalendarBlockKind.WORK_SESSION,
                recordId = "r1",
                title = "开发工作时段",
                startsAt = 1000L,
                endsAt = 2000L,
                workspaceName = "毕业设计",
                milestoneSummary = "接口联调（1/3）",
            ),
            sliceStartMillis = 1000L,
            sliceEndMillis = 2000L,
            startMinuteOfDay = 540,
            endMinuteOfDay = 600,
            continuesFromPreviousDay = false,
            continuesToNextDay = false,
        )
        assertEquals("个人时段 · 阶段 · 接口联调（1/3） · 毕业设计", sliceMarkers(slice))
    }

    @Test
    fun resolveFocusStagesPrefersSessionStagesAndFallsBackToActiveOrFirstTodo() {
        val done = TaskStage("s1", "立项", 20, TaskStatus.COMPLETED)
        val active = TaskStage("s2", "开发", 60, TaskStatus.IN_PROGRESS)
        val todo = TaskStage("s3", "测试", 30, TaskStatus.TODO)

        assertEquals(listOf(todo), resolveFocusStages(listOf(todo), listOf(done, active, todo)))
        assertEquals(listOf(active), resolveFocusStages(emptyList(), listOf(done, active, todo)))
        assertEquals(listOf(todo), resolveFocusStages(emptyList(), listOf(done, todo)))
        assertEquals(emptyList(), resolveFocusStages(emptyList(), listOf(done)))
    }
}
