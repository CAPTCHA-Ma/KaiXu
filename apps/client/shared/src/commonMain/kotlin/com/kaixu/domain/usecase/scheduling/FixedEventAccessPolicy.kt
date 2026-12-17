package com.kaixu.domain.usecase.scheduling

import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.repository.FixedEventWriteScope

internal fun isVisibleFixedEvent(
    event: FixedEvent,
    ownerUserId: String,
    accessibleWorkspaceIds: Set<String>,
): Boolean =
    event.createdBy == ownerUserId ||
        (event.workspaceId != null && event.workspaceId in accessibleWorkspaceIds)

internal fun Workspace.sharedWriter() =
    visibility == "SHARED" && "UPDATE" in allowedActions.orEmpty()

internal fun Workspace.eventWriter(user: String) =
    status == WorkspaceStatus.ACTIVE && (sharedWriter() || ownerUserId == user && visibility == "PERSONAL")

internal fun canEditFixedEvent(event: FixedEvent, ownerUserId: String, workspace: Workspace?): Boolean =
    if (event.workspaceId == null) event.createdBy == ownerUserId
    else workspace != null && workspace.id == event.workspaceId && workspace.eventWriter(ownerUserId) &&
        (event.createdBy == ownerUserId || workspace.sharedWriter())

internal suspend fun FixedEventWriteScope.requireEditableEvent(event: FixedEvent) {
    require(canEditFixedEvent(event, ownerUserId, event.workspaceId?.let { findWorkspaceById(it) })) {
        "事件只读，请检查所属工作区与成员权限。"
    }
}

internal suspend fun FixedEventWriteScope.requireActiveTargetWorkspace(workspaceId: String?) {
    if (workspaceId == null) return
    require(findWorkspaceById(workspaceId)?.eventWriter(ownerUserId) == true) { "请选择有编辑权限的活动工作区。" }
}
