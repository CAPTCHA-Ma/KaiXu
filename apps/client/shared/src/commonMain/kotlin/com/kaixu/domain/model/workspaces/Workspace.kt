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
    val syncState: SyncState = SyncState.LOCAL_ONLY,
    val localRevision: Long = 0,
    val serverVersion: Long? = null,
    val allowedActions: Set<String>? = null,
    val issue: SyncIssue? = null,
    val details: WorkspaceDetails = WorkspaceDetails(),
    /** 仅在当前账号已获准读取的共享项目快照中赋值，不写入共享请求或本机工作区表。 */
    val sharedWithUserId: String? = null,
) {
    fun allowsPersonalSchedule(actorId: String): Boolean =
        ownerUserId == actorId || (kind == WorkspaceKind.PROJECT && visibility == "SHARED" &&
            sharedWithUserId == actorId && serverVersion != null)
}

enum class SyncState { LOCAL_ONLY, PENDING, SYNCING, SYNCED, CONFLICT, FAILED }
enum class RelationAction { KEEP, CLEAR, SET }

data class SyncIssue(
    val code: String?,
    val version: Long?,
    val serverName: String?,
    val serverDescription: String?,
    val canCorrect: Boolean,
    val profile: ProfileReview? = null,
)

enum class CourseRelationState {
    NONE, ACCESSIBLE, PRIVATE;

    companion object {
        fun forLink(id: String?) = if (id == null) NONE else ACCESSIBLE
    }
}

enum class WorkspaceKind { COURSE, PROJECT }
enum class WorkspaceStatus { ACTIVE, ARCHIVED }
