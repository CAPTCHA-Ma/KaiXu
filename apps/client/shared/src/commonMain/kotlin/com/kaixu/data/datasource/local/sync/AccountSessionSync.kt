package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.*
import com.kaixu.data.mapper.toDomain
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.repository.SessionSyncStatus
import com.kaixu.domain.repository.SessionVersion
import com.kaixu.domain.repository.WorkSessionSync
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class AccountSessionSync(
    private val local: LocalDataSources,
    private val db: KaiXuDatabase,
    private val lock: Mutex,
    private val changes: StateFlow<Long>,
    private val inFlight: StateFlow<Set<String>>,
    private val retry: () -> Unit,
    private val changed: () -> Unit,
) : WorkSessionSync {
    private val queue = db.syncDao()
    private val conflicts = MutableStateFlow<Map<String, WorkSessionEntity>>(emptyMap())

    // 仅缓存本次挂载已核验的私人冲突版本。重新登录后需先拉取，不凭旧回执覆盖草稿。
    fun review(rows: List<WorkSessionEntity>, failures: List<SyncOutboxEntity>) {
        val ids = failures.filter { it.entityType == "WORK_SESSION" && it.operationType != "WORK_SESSION_CREATE" }
            .mapTo(mutableSetOf()) { it.entityId }
        conflicts.value = rows.filter { it.id in ids && it.ownerUserId == local.actorId }.associateBy { it.id }
    }

    override fun request() = retry()

    override fun observe(id: String) = changes.map {
        local.writeTransaction {
            val row = requireNotNull(queue.session(id))
            require(row.ownerUserId == local.actorId)
            val work = queue.sessionChanges(id)
            val terminal = work.firstOrNull { it.status in terminalErrors }
            val state = when {
                terminal?.status == "CONFLICT" -> SyncState.CONFLICT
                terminal != null -> SyncState.FAILED
                work.any { it.operationId in inFlight.value } -> SyncState.SYNCING
                work.any { it.lastErrorCode != null } -> SyncState.FAILED
                else -> row.syncState
            }
            SessionSyncStatus(
                state = state, blocked = terminal != null,
                remote = conflicts.value[id]?.version()?.takeIf { terminal != null },
                stored = row.toDomain(), removed = row.deletedAt != null,
            )
        }
    }.distinctUntilChanged()

    override suspend fun acceptServer(expected: WorkSession, reviewed: SessionVersion) = lock.withLock {
        val row = conflicts.value[expected.id]
        require(row != null && row.version() == reviewed) { "账号版本已更新，请重新核对。" }
        local.writeTransaction {
            val old = requireNotNull(queue.session(row.id))
            require(old.ownerUserId == local.actorId && old.toDomain() == expected && old.deletedAt == null) {
                "本机时段已变化，请重新打开后核对。"
            }
            val work = queue.sessionChanges(row.id)
            require(work.any { it.status in terminalErrors } && work.none { it.status == "UNKNOWN" }) {
                "仍有操作等待确认，请刷新同步状态。"
            }
            require(reviewed.version >= (old.serverVersion ?: 0))
            for (op in work) check(queue.update(op.copy(status = "SUPERSEDED")) == 1)
            mergeSession(db, row, old, accepting = true)
        }
        conflicts.update { it - row.id }
        changed()
        request()
    }

    private fun WorkSessionEntity.version() = SessionVersion(toDomain(), requireNotNull(serverVersion), deletedAt != null)
}

internal suspend fun mergeSession(
    db: KaiXuDatabase, row: WorkSessionEntity, old: WorkSessionEntity?, accepting: Boolean = false,
) {
    val missing = row.taskId != null && db.taskDao().findById(row.taskId) == null
    val detached = if (missing) row.copy(taskId = null, detachedAt = row.updatedAt,
        detachReason = "TASK_UNAVAILABLE") else row
    if (old?.status == WorkSessionStatus.PLANNED && old.deletedAt == null &&
        (detached.taskId == null || row.deletedAt != null || row.status != WorkSessionStatus.PLANNED)) {
        db.workSessionDao().interruptFocusSessions(row.id, currentTimeMillis())
    }
    db.syncDao().merge(detached.copy(
        localRevision = old?.localRevision ?: 0,
        // 升级前已在本机锁定的时段没有单独的锁定回执。同一版本保留本机选择，新版本以账号为准。
        isLocked = row.isLocked || (!accepting && old?.isLocked == true && old.serverVersion == row.serverVersion),
        focusTargetSeconds = old?.focusTargetSeconds, deletedAt = row.deletedAt ?: old?.deletedAt,
        stageId = old?.stageId?.takeIf { detached.taskId != null },
        status = if (!accepting && old?.status == WorkSessionStatus.COMPLETED &&
            old.serverVersion == row.serverVersion && row.status == WorkSessionStatus.PLANNED)
            old.status else row.status,
    ))
}
