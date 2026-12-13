package com.kaixu.domain.model.workspaces

/** 当前空间中获准读取的工作区。时间为 UTC 毫秒。 */
data class Workspace(
    val id: String,
    val ownerUserId: String,
    val kind: WorkspaceKind,
    val name: String,
    val description: String?,
    val linkedCourseId: String?,
    val status: WorkspaceStatus,
    val createdAt: Long,
    val updatedAt: Long,
    val archivedAt: Long?,
    val courseRelationState: CourseRelationState = CourseRelationState.forLink(linkedCourseId),
    val visibility: String = "PERSONAL",
)

enum class CourseRelationState {
    NONE, ACCESSIBLE, PRIVATE;

    companion object {
        fun forLink(id: String?) = if (id == null) NONE else ACCESSIBLE
    }
}

enum class WorkspaceKind { COURSE, PROJECT }
enum class WorkspaceStatus { ACTIVE, ARCHIVED }
