package com.kaixu.data.datasource

import com.kaixu.domain.model.workspaces.RelationAction
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceDetails
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.data.datasource.local.entity.LOCAL_ACTOR_ID

/** 绑定当前空间。目录默认展示进行中，传 null 同时包含已归档记录。 */
interface WorkspaceDataSource {
    val account: Boolean get() = false
    val changes: Flow<Long> get() = emptyFlow()
    val actorId: String get() = LOCAL_ACTOR_ID

    suspend fun listWorkspaces(status: WorkspaceStatus? = WorkspaceStatus.ACTIVE): List<Workspace>
    suspend fun findWorkspaceById(id: String): Workspace?
    suspend fun listProjectsForCourse(courseId: String, status: WorkspaceStatus? = WorkspaceStatus.ACTIVE): List<Workspace>

    suspend fun createWorkspace(
        kind: WorkspaceKind,
        name: String,
        description: String? = null,
        linkedCourseId: String? = null,
        details: WorkspaceDetails = WorkspaceDetails(),
    ): Workspace

    /** null 可解除可见关联，PRIVATE 的空 ID 只保留投影。工作区不存在或已归档时返回 false。 */
    suspend fun updateWorkspace(id: String, name: String, description: String?, linkedCourseId: String?): Boolean
    suspend fun editWorkspace(
        original: Workspace, name: String, description: String?, relation: RelationAction,
        courseId: String?, correct: Boolean = false, details: WorkspaceDetails = original.details,
    ): Boolean = updateWorkspace(original.id, name, description, when (relation) {
        RelationAction.KEEP -> original.linkedCourseId
        RelationAction.SET -> requireNotNull(courseId)
        RelationAction.CLEAR -> null
    })

    suspend fun archiveWorkspace(id: String): Boolean
    suspend fun restoreWorkspace(id: String): Boolean
}
