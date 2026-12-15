package com.kaixu.domain.repository

import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.Task

data class WorkspaceRecords(
    val tasks: List<Task>,
    val events: List<FixedEvent>,
    val visibleEvents: List<FixedEvent>,
    val overrides: List<FixedEvent>,
    val sessions: List<WorkSession>,
    val focusMillisBySession: Map<String, Long> = emptyMap(),
)

interface WorkspaceOverviewRepository {
    suspend fun load(workspaceId: String, ownerUserId: String): WorkspaceRecords
}
