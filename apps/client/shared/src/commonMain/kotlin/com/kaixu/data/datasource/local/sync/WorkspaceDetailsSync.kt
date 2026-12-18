package com.kaixu.data.datasource.local.sync

import com.kaixu.domain.model.workspaces.*
import kotlinx.serialization.json.*

private fun WorkspaceDetails.values() = mapOf(
    "code" to code, "teacher" to teacher, "credits" to credits, "term" to term,
    "classroom" to classroom, "assessment" to assessment?.name,
    "lead" to lead, "phase" to phase?.name, "deliverable" to deliverable,
    "start" to start, "deadline" to deadline,
)

// Omission keeps a field, explicit null clears it, including on offline replay.
internal fun WorkspaceDetails.changesFrom(previous: WorkspaceDetails): JsonObject {
    val before = previous.values()
    return JsonObject(values().filter { (key, value) -> before[key] != value }
        .mapValues { JsonPrimitive(it.value) })
}

internal fun JsonObject.workspaceDetails(kind: WorkspaceKind): WorkspaceDetails {
    val data = get("details")?.takeUnless { it == JsonNull }?.jsonObject ?: return WorkspaceDetails()
    fun read(key: String) = if (key in data) data.optional(key) else null
    val details = WorkspaceDetails(
        code = read("code"), teacher = read("teacher"), credits = read("credits"),
        term = read("term"), classroom = read("classroom"), assessment = read("assessment")?.let(Assessment::valueOf),
        lead = read("lead"), phase = read("phase")?.let(ProjectPhase::valueOf),
        deliverable = read("deliverable"), start = read("start"), deadline = read("deadline"),
    )
    require(details.normalized(kind) == details)
    return details
}
