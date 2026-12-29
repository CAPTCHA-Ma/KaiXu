package com.kaixu.domain.repository

import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionSaveResult
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.scheduling.syncedStageIds
import com.kaixu.domain.model.workspaces.SyncState
import kotlinx.coroutines.flow.Flow

/** 同步回执独立于排期内容，收到回执不会使已打开的编辑草稿失效。 */
data class SessionSyncStatus(
    val state: SyncState,
    val blocked: Boolean = false,
    val remote: SessionVersion? = null,
    val stored: WorkSession? = null,
    val removed: Boolean = false,
)

/** 起止时间作为一个整体选择，避免拼出不存在的时段。 */
enum class SessionField { TIME, NOTE, LOCK, STAGES }

data class SessionVersion(val session: WorkSession, val version: Long, val deleted: Boolean) {
    fun differences(local: WorkSession): Set<SessionField> = buildSet {
        if (local.startsAt != session.startsAt || local.endsAt != session.endsAt) add(SessionField.TIME)
        if (local.note != session.note) add(SessionField.NOTE)
        if (local.isLocked != session.isLocked) add(SessionField.LOCK)
        if (local.syncedStageIds() != session.syncedStageIds()) add(SessionField.STAGES)
    }

    fun canCombine(local: WorkSession): Boolean =
        !deleted && session.id == local.id && session.ownerUserId == local.ownerUserId &&
            session.taskId != null && session.taskId == local.taskId &&
            session.detachedAt == null && local.detachedAt == null &&
            session.status == WorkSessionStatus.PLANNED && local.status == WorkSessionStatus.PLANNED

    fun combine(local: WorkSession, fromLocal: Set<SessionField>): WorkSession {
        require(canCombine(local) && differences(local).containsAll(fromLocal)) { "时段已变化，请重新核对。" }
        val keepLocalStages = SessionField.STAGES in fromLocal
        return local.copy(
            startsAt = if (SessionField.TIME in fromLocal) local.startsAt else session.startsAt,
            endsAt = if (SessionField.TIME in fromLocal) local.endsAt else session.endsAt,
            note = if (SessionField.NOTE in fromLocal) local.note else session.note,
            isLocked = if (SessionField.LOCK in fromLocal) local.isLocked else session.isLocked,
            milestones = if (keepLocalStages) local.milestones else session.milestones,
            stageId = if (keepLocalStages) local.stageId else session.stageId,
            overlapConfirmed = false,
        )
    }
}

interface WorkSessionSync {
    fun observe(id: String): Flow<SessionSyncStatus>
    fun request()
    suspend fun acceptServer(expected: WorkSession, reviewed: SessionVersion)
    suspend fun resolve(
        expected: WorkSession,
        reviewed: SessionVersion,
        fromLocal: Set<SessionField>,
        confirmed: WorkSessionConfirmation? = null,
        zone: LocalZone = LocalZone.systemDefault(),
    ): WorkSessionSaveResult
}
