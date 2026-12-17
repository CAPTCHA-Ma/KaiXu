package com.kaixu.domain.usecase.tasks

import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.repository.TaskWriteScope
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
internal fun currentEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()

internal fun isVisibleTask(
    task: Task,
    ownerUserId: String,
    accessibleWorkspaceIds: Set<String>,
): Boolean =
    task.createdBy == ownerUserId ||
        task.assigneeUserId == ownerUserId ||
        (task.workspaceId != null && task.workspaceId in accessibleWorkspaceIds)

internal fun canEditTask(
    task: Task,
    ownerUserId: String,
    workspace: Workspace?,
): Boolean =
    if (task.workspaceId == null) task.createdBy == ownerUserId
    else workspace != null && workspace.id == task.workspaceId &&
        workspace.status == WorkspaceStatus.ACTIVE &&
        (workspace.visibility == "SHARED" && "CREATE_TASK" in workspace.allowedActions.orEmpty() ||
        workspace.ownerUserId == ownerUserId &&
        (task.createdBy == ownerUserId ||
            task.createdBy == UNKNOWN_TASK_AUTHOR && "CREATE_TASK" in workspace.allowedActions.orEmpty()))

// Workspace snapshots omit the original author. Never infer authorship from the current account.
internal const val UNKNOWN_TASK_AUTHOR = "00000000-0000-0000-0000-000000000000"

internal suspend fun TaskWriteScope.requireEditableTask(task: Task) {
    val workspace = task.workspaceId?.let { findWorkspaceById(it) }
    require(canEditTask(task, ownerUserId, workspace)) {
        "所属工作区已归档或不可用，任务只读"
    }
}

internal suspend fun TaskWriteScope.requireActiveTargetWorkspace(workspaceId: String?, creating: Boolean = false) {
    if (workspaceId == null) return
    val workspace = findWorkspaceById(workspaceId)
    val mayCreate = creating && workspace?.allowedActions?.contains("CREATE_TASK") == true
    require(workspace != null && (workspace.ownerUserId == ownerUserId || mayCreate) && workspace.status == WorkspaceStatus.ACTIVE) {
        "只能关联有权写入且进行中的工作区"
    }
}
