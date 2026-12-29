package com.kaixu.desktop

import com.kaixu.desktop.presentation.ui.records.AiStageApplyMode
import com.kaixu.desktop.presentation.ui.records.AiStageDraft
import com.kaixu.desktop.presentation.ui.records.AiStepDraft
import com.kaixu.desktop.presentation.ui.records.mergeAiSuggestedStages
import com.kaixu.desktop.presentation.ui.records.toTaskStage
import com.kaixu.desktop.presentation.ui.scheduling.PlanPart
import com.kaixu.desktop.presentation.ui.scheduling.assignTargets
import com.kaixu.desktop.sync.*
import com.kaixu.domain.model.scheduling.ref
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.TaskStep
import java.net.URI
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class BreakdownTest {
    @Test
    fun mergeAiSuggestedStagesAppendsOrReplacesTodoAndCleansDanglingDependsOn() {
        val doneStage = TaskStage(id = "s-done", name = "立项", estimatedMinutes = 30, status = TaskStatus.COMPLETED)
        val todoOld = TaskStage(id = "s-todo-old", name = "旧待办", estimatedMinutes = 40, status = TaskStatus.TODO)
        val activeStage = TaskStage(
            id = "s-active",
            name = "进行中",
            estimatedMinutes = 60,
            status = TaskStatus.IN_PROGRESS,
            dependsOn = listOf("s-done", "s-todo-old"),
        )
        val existing = listOf(doneStage, todoOld, activeStage)
        val adopted = listOf(
            TaskStage(id = "s-ai-1", name = "新方案", estimatedMinutes = 45, status = TaskStatus.TODO),
            TaskStage(id = "s-ai-2", name = "新验证", estimatedMinutes = 50, status = TaskStatus.TODO),
        )

        val appended = mergeAiSuggestedStages(existing, adopted, AiStageApplyMode.APPEND)
        assertEquals(listOf("s-done", "s-todo-old", "s-active", "s-ai-1", "s-ai-2"), appended.map { it.id })
        assertEquals(listOf("s-done", "s-todo-old"), appended[2].dependsOn)

        val replaced = mergeAiSuggestedStages(existing, adopted, AiStageApplyMode.REPLACE_TODO)
        assertEquals(listOf("s-done", "s-active", "s-ai-1", "s-ai-2"), replaced.map { it.id })
        assertEquals(listOf("s-done"), replaced[1].dependsOn)
    }

    @Test
    fun mergeAiSuggestedStagesRejectsExceeding100Stages() {
        val existing = (1..98).map {
            TaskStage(id = "s-$it", name = "阶段 $it", estimatedMinutes = 10, status = TaskStatus.IN_PROGRESS)
        }
        val adopted = (1..3).map {
            TaskStage(id = "ai-$it", name = "建议 $it", estimatedMinutes = 10, status = TaskStatus.TODO)
        }
        assertThrows(IllegalArgumentException::class.java) {
            mergeAiSuggestedStages(existing, adopted, AiStageApplyMode.APPEND)
        }
        assertThrows(IllegalArgumentException::class.java) {
            mergeAiSuggestedStages(existing, adopted, AiStageApplyMode.REPLACE_TODO)
        }
    }

    @Test
    fun aiStageDraftConversionTrimsAndDropsBlankOrUnselectedSteps() {
        val draft = AiStageDraft(
            id = "s-1",
            name = "  核心开发  ",
            goal = "  完成接口联调  ",
            estimatedMinutes = 90,
            selected = true,
            steps = listOf(
                AiStepDraft("st-1", "  编写接口 ", selected = true),
                AiStepDraft("st-2", "   ", selected = true),
                AiStepDraft("st-3", "取消的步骤", selected = false),
            ),
        )
        val converted = draft.toTaskStage()
        assertEquals("核心开发", converted.name)
        assertEquals("完成接口联调", converted.goal)
        assertEquals(90, converted.estimatedMinutes)
        assertEquals(TaskStatus.TODO, converted.status)
        assertEquals(listOf("编写接口"), converted.steps.map { it.text })
    }
    @Test
    fun chronologicalStageAssignmentLinksStagesOnly() {
        val firstStage = TaskStage(
            id = "s1",
            name = "调研",
            estimatedMinutes = 30,
            status = TaskStatus.TODO,
            steps = listOf(TaskStep("st1", "访谈", false)),
        )
        val secondStage = TaskStage(
            id = "s2",
            name = "初稿",
            estimatedMinutes = 90,
            status = TaskStatus.TODO,
            steps = listOf(TaskStep("st2", "写作", false)),
        )
        val first = PlanPart(LocalDate.of(2027, 1, 1), "30").startAt("09:00")
        val second = PlanPart(first.date, "90").startAt("10:00")
        val assigned = listOf(second, first).assignTargets(Task(title = "报告", stages = listOf(firstStage, secondStage)))
        assertEquals(listOf(firstStage.ref), assigned.last().draft("t").milestones)
        assertEquals(listOf(secondStage.ref), assigned.first().draft("t").milestones)
    }

    @Test
    fun aiBreakdownSendsTaskContextWithUserPromptAndParsesStages() = runBlocking {
        val task = Task(title = "报告", description = "数据分析", sourceExcerpt = "群消息", blockedNote = "私人备注")
        val input = breakdownInput(task, null, listOf("选中摘要"), "重点细化访谈部分")
        val client = ChatCompletions(URI("https://example.org/chat/completions"), "model", "test") { _, body ->
            val content = body.getValue("messages").jsonArray.last().jsonObject.getValue("content").jsonPrimitive.content
            assertEquals(input.toString(), content)
            assertFalse("群消息" in content || "私人备注" in content)
            assertTrue("数据分析" in content)
            assertTrue("选中摘要" in content)
            assertTrue("重点细化访谈部分" in content)
            buildJsonObject {
                putJsonArray("choices") {
                    addJsonObject {
                        putJsonObject("message") {
                            put(
                                "content",
                                buildJsonObject {
                                    putJsonArray("stages") {
                                        addJsonObject {
                                            put("name", "调研")
                                            put("goal", "整理三份访谈纪要")
                                            put("estimatedMinutes", 30)
                                            putJsonArray("steps") { add(JsonPrimitive("访谈")) }
                                        }
                                    }
                                }.toString(),
                            )
                        }
                    }
                }
            }
        }
        val stages = client.breakdown(input)
        assertEquals(1, stages.size)
        assertEquals("调研", stages.single().name)
        assertEquals("整理三份访谈纪要", stages.single().goal)
        assertEquals(30, stages.single().estimatedMinutes)
        assertEquals("访谈", stages.single().steps.single().text)
    }
}
