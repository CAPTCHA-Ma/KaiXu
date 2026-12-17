package com.kaixu.domain.repository

import com.kaixu.domain.model.scheduling.WorkSession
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

data class SessionVersion(val session: WorkSession, val version: Long, val deleted: Boolean)

interface WorkSessionSync {
    fun observe(id: String): Flow<SessionSyncStatus>
    fun request()
    suspend fun acceptServer(expected: WorkSession, reviewed: SessionVersion)
}
