package com.kaixu.domain.repository

import com.kaixu.domain.model.workspaces.RelationAction
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceDetails
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import kotlinx.coroutines.flow.Flow

/** 返回提交后的同一条记录，调用者无需猜测版本、归档时间或同步状态。 */
interface WorkspaceRepository {
    val actorId: String
    val account: Boolean
    val changes: Flow<Long>
    suspend fun list(status: WorkspaceStatus?): List<Workspace>
    suspend fun create(
        kind: WorkspaceKind, name: String, description: String?, courseId: String?,
        details: WorkspaceDetails = WorkspaceDetails(),
    ): Workspace
    suspend fun edit(
        original: Workspace, name: String, description: String?, relation: RelationAction,
        courseId: String?, correct: Boolean, details: WorkspaceDetails = original.details,
    ): Workspace
    suspend fun setArchived(id: String, archived: Boolean): Workspace
}
