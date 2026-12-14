package com.kaixu.data.repository

import com.kaixu.data.datasource.WorkspaceDataSource
import com.kaixu.domain.model.workspaces.RelationAction
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceDetails
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.repository.DirectTransaction
import com.kaixu.domain.repository.LocalDataRevision
import com.kaixu.domain.repository.LocalDataRevisionTracker
import com.kaixu.domain.repository.LocalTransaction
import com.kaixu.domain.repository.WorkspaceRepository

class DefaultWorkspaceRepository(
    private val source: WorkspaceDataSource,
    private val transaction: LocalTransaction = DirectTransaction,
    private val revision: LocalDataRevision = LocalDataRevisionTracker(),
) : WorkspaceRepository {
    override val actorId get() = source.actorId
    override val account get() = source.account
    override val changes get() = source.changes
    override suspend fun list(status: WorkspaceStatus?) = source.listWorkspaces(status)

    private suspend fun commit(block: suspend () -> Workspace): Workspace =
        transaction.run(block).also { revision.notifyChanged() }

    override suspend fun create(
        kind: WorkspaceKind, name: String, description: String?, courseId: String?, details: WorkspaceDetails,
    ) = commit { source.createWorkspace(kind, name, description, courseId, details) }

    override suspend fun edit(
        original: Workspace, name: String, description: String?, relation: RelationAction,
        courseId: String?, correct: Boolean, details: WorkspaceDetails,
    ) = commit {
        check(source.editWorkspace(original, name, description, relation, courseId, correct, details)) {
            "工作区已归档或不可用，请关闭表单并刷新。"
        }
        checkNotNull(source.findWorkspaceById(original.id))
    }

    override suspend fun setArchived(id: String, archived: Boolean) = commit {
        val changed = if (archived) source.archiveWorkspace(id) else source.restoreWorkspace(id)
        check(changed) { "工作区状态已变化，请刷新后重试。" }
        checkNotNull(source.findWorkspaceById(id))
    }
}
