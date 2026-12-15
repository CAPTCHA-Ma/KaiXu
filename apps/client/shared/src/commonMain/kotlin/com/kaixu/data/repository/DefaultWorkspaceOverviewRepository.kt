package com.kaixu.data.repository

import com.kaixu.data.datasource.FixedEventDataSource
import com.kaixu.data.datasource.FocusDataSource
import com.kaixu.data.datasource.TaskDataSource
import com.kaixu.data.datasource.WorkSessionDataSource
import com.kaixu.data.datasource.WorkspaceDataSource
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.repository.DirectTransaction
import com.kaixu.domain.repository.LocalTransaction
import com.kaixu.domain.repository.WorkspaceOverviewRepository
import com.kaixu.domain.repository.WorkspaceRecords

internal fun WorkspaceDataSource.canRead(row: Workspace, user: String): Boolean =
    if (account) actorId == user && (row.ownerUserId == user ||
        row.kind == WorkspaceKind.PROJECT && row.visibility == "SHARED")
    else row.ownerUserId == user

/** 在同一快照中核对当前账号、工作区和所有关联记录。筛选和课次展开在事务外完成。 */
class DefaultWorkspaceOverviewRepository(
    private val tasks: TaskDataSource,
    private val events: FixedEventDataSource,
    private val sessions: WorkSessionDataSource,
    private val workspaces: WorkspaceDataSource,
    private val transaction: LocalTransaction = DirectTransaction,
    private val focus: FocusDataSource? = null,
    private val actorId: String = workspaces.actorId,
) : WorkspaceOverviewRepository {
    override suspend fun load(workspaceId: String, ownerUserId: String) = transaction.run {
        require(ownerUserId == actorId) { "当前用户已切换，请重新打开工作区。" }
        val accessible = workspaces.listWorkspaces(null)
            .filter { workspaces.canRead(it, ownerUserId) }
            .mapTo(mutableSetOf()) { it.id }
        require(workspaceId in accessible) { "工作区不可用。" }
        val scoped = tasks.listTasksByWorkspace(workspaceId).filter { it.workspaceId == workspaceId }
        val ids = scoped.mapTo(mutableSetOf()) { it.id }
        val personal = sessions.listWorkSessionsByOwnerAndTasks(ownerUserId, ids)
            .filter { it.ownerUserId == ownerUserId && it.taskId in ids && it.detachedAt == null }
        WorkspaceRecords(
            tasks = scoped,
            events = events.listEventsByWorkspace(workspaceId).filter { it.workspaceId == workspaceId },
            visibleEvents = events.listEvents().filter {
                it.createdBy == ownerUserId || it.workspaceId != null && it.workspaceId in accessible
            },
            overrides = events.listOverridesIncludingDeleted(),
            sessions = personal,
            focusMillisBySession = focus?.focusMillisBySession(ownerUserId, personal.mapTo(mutableSetOf()) { it.id }).orEmpty(),
        )
    }
}
