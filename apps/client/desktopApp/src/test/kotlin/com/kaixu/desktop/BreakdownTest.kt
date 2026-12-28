package com.kaixu.desktop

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
