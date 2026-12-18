package com.kaixu.domain.usecase.workspaces

import com.kaixu.domain.model.workspaces.RelationAction
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceDetails
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.repository.WorkspaceRepository

/** 表单预检只提供提示，提交时由 Room 在同一事务中重新检查当前记录和关联目标。 */
class WorkspaceUseCases(private val repository: WorkspaceRepository) {
    val account get() = repository.account
    val changes get() = repository.changes

    suspend fun directory(status: WorkspaceStatus? = WorkspaceStatus.ACTIVE) = repository.list(status)

    fun canChangeCourse(record: Workspace?) = record == null || record.status == WorkspaceStatus.ACTIVE &&
        (!account || record.ownerUserId == repository.actorId && record.allowedActions?.contains("UPDATE") != false)

    fun nameError(name: String, kind: WorkspaceKind, original: Workspace?, directory: List<Workspace>): String? {
        if (name.isBlank()) return "请输入工作区名称"
        if (account && name == original?.name) return null
        val trimmed = name.trim()
        val pairs = (1 until trimmed.length).count { trimmed[it - 1].isHighSurrogate() && trimmed[it].isLowSurrogate() }
        if (trimmed.length - pairs > 100) return "工作区名称最多 100 个字符"
        val owner = original?.ownerUserId ?: repository.actorId
        return if (directory.any { it.ownerUserId == owner && it.kind == kind && it.id != original?.id && it.name == trimmed })
            "该类型的工作区已使用这个名称" else null
    }

    suspend fun create(
        kind: WorkspaceKind, name: String, description: String? = null, courseId: String? = null,
        details: WorkspaceDetails = WorkspaceDetails(),
    ): Workspace {
        require(courseId == null || kind == WorkspaceKind.PROJECT)
        return repository.create(kind, name.trim(), description, courseId, details.normalized(kind))
    }

    suspend fun edit(
        original: Workspace, name: String, description: String?, relation: RelationAction = RelationAction.KEEP,
        courseId: String? = null, correct: Boolean = false, details: WorkspaceDetails? = null,
    ): Workspace {
        require(original.status == WorkspaceStatus.ACTIVE && original.allowedActions?.contains("UPDATE") != false)
        if (relation != RelationAction.KEEP) require(original.kind == WorkspaceKind.PROJECT && canChangeCourse(original))
        val target = when (relation) {
            RelationAction.KEEP -> original.linkedCourseId
            RelationAction.SET -> requireNotNull(courseId)
            RelationAction.CLEAR -> null
        }
        val normalized = if (account && original.name == name) name else name.trim()
        val profile = original.issue?.profile?.takeIf { correct }
        require(details != null || profile?.conflicts.isNullOrEmpty()) { "请选择要保留的档案字段。" }
        val resolved = details ?: profile?.merged ?: original.details
        return repository.edit(original, normalized, description, relation, target, correct, resolved.normalized(original.kind))
    }

    suspend fun archive(id: String) = repository.setArchived(id, true)
    suspend fun restore(id: String) = repository.setArchived(id, false)
}
