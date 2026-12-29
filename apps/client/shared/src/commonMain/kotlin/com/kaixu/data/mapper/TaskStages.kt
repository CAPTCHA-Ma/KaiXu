package com.kaixu.data.mapper

import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.TaskStep
import kotlinx.serialization.json.*

internal fun encodeTaskStages(stages: List<TaskStage>): String? =
    if (stages.isEmpty()) null else buildJsonArray {
        stages.forEach { stage ->
            addJsonObject {
                put("id", stage.id)
                put("name", stage.name)
                stage.goal?.let { put("goal", it) }
                if (stage.dependsOn.isNotEmpty()) put("dependsOn", JsonArray(stage.dependsOn.map(::JsonPrimitive)))
                put("estimatedMinutes", stage.estimatedMinutes)
                put("status", stage.status.name)
                putJsonArray("steps") {
                    stage.steps.forEach { step ->
                        addJsonObject {
                            put("id", step.id)
                            put("text", step.text)
                            put("done", step.done)
                        }
                    }
                }
            }
        }
    }.toString()

internal fun decodeTaskStages(raw: String?): List<TaskStage> =
    raw?.let { Json.parseToJsonElement(it).jsonArray }.orEmpty().map { element ->
        val row = element.jsonObject
        TaskStage(
            id = row.getValue("id").jsonPrimitive.content,
            goal = row["goal"]?.jsonPrimitive?.contentOrNull,
            dependsOn = row["dependsOn"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content },
            name = row.getValue("name").jsonPrimitive.content,
            estimatedMinutes = row["estimatedMinutes"]?.jsonPrimitive?.intOrNull,
            status = TaskStatus.valueOf(row.getValue("status").jsonPrimitive.content),
            steps = row["steps"]?.jsonArray.orEmpty().map {
                val step = it.jsonObject
                TaskStep(step.getValue("id").jsonPrimitive.content, step.getValue("text").jsonPrimitive.content,
                    step.getValue("done").jsonPrimitive.boolean)
            },
        )
    }
