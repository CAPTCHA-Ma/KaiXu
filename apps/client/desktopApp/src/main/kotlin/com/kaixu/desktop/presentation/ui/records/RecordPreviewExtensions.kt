package com.kaixu.desktop.presentation.ui.records

import com.kaixu.domain.model.tasks.TaskStep
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.resources.isResourceHttpUrl
import com.kaixu.domain.model.scheduling.FixedEventNotes
import com.kaixu.domain.model.scheduling.WorkSessionNotes

internal data class LinkedResourceCard(
    val id: String,
    val realResourceId: String? = null,
    val name: String,
    val urlOrPreview: String,
    val isLink: Boolean,
)

internal fun Resource.asLinkedResource() = LinkedResourceCard(
    id = "real-$id", realResourceId = id, name = name, urlOrPreview = "", isLink = kind == ResourceKind.LINK,
)

// 编辑草稿。任务保存时将新笔记和链接登记为真实工作区资料。
internal data class RecordLinks(
    val custom: List<LinkedResourceCard> = emptyList(),
    val workspaceIds: Set<String> = emptySet(),
) {
    fun resolve(available: List<Resource>): List<LinkedResourceCard> =
        available.filter { it.id in workspaceIds }.map { it.asLinkedResource() } + custom

    fun forWorkspace(changed: Boolean) = if (changed) copy(workspaceIds = emptySet()) else this

    fun error(): String? = when {
        custom.any { it.name.isBlank() } -> "请填写资料名称"
        custom.any { it.isLink && !isResourceHttpUrl(it.urlOrPreview.trim()) } -> "请填写有效的 HTTP 或 HTTPS 链接"
        else -> null
    }

    fun normalized() = copy(custom = custom.map {
        it.copy(name = it.name.trim(), urlOrPreview = it.urlOrPreview.trim())
    })
}

internal data class EventExtensionState(
    val location: String,
    val steps: List<TaskStep>,
    val links: RecordLinks,
) {
    fun toNotes(previous: FixedEventNotes): FixedEventNotes {
        val byId = previous.steps.associateBy { it.id }
        return FixedEventNotes(
            location.trim(),
            steps.normalizedSteps().map {
                FixedEventNotes.Step(it.id, it.text, byId[it.id]?.completedOn.orEmpty())
            },
            links.normalized().custom.map { FixedEventNotes.Link(it.id, it.name, it.urlOrPreview, it.isLink) },
        )
    }
}

internal fun FixedEventNotes.toEditorState(date: String, workspaceIds: Set<String>) = EventExtensionState(
    location,
    steps.map { TaskStep(it.id, it.text, date in it.completedOn) },
    RecordLinks(
        custom = links.map { LinkedResourceCard(it.id, name = it.name, urlOrPreview = it.content, isLink = it.isLink) },
        workspaceIds = workspaceIds,
    ),
)

internal data class SessionExtensionState(
    val milestones: List<com.kaixu.domain.model.scheduling.MilestoneRef>,
    val steps: List<TaskStep>,
    val links: RecordLinks = RecordLinks(),
) {
    fun toNotes() = WorkSessionNotes(
        steps = steps.normalizedSteps(),
        links = links.normalized().custom.map { WorkSessionNotes.Link(it.id, it.name, it.urlOrPreview, it.isLink) },
        workspaceIds = links.workspaceIds,
    )
}

internal fun WorkSessionNotes.toEditorState(milestones: List<com.kaixu.domain.model.scheduling.MilestoneRef>) = SessionExtensionState(
    milestones, steps, RecordLinks(
        custom = links.map { LinkedResourceCard(it.id, name = it.name, urlOrPreview = it.content, isLink = it.isLink) },
        workspaceIds = workspaceIds,
    ),
)
