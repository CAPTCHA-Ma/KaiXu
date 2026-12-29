package com.kaixu.data.datasource.local.sync

import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.*
import com.kaixu.data.mapper.decodeTaskStages
import com.kaixu.data.mapper.toDomain
import com.kaixu.data.repository.DefaultWorkSessionRepository
import com.kaixu.domain.model.scheduling.MilestoneRef
import com.kaixu.domain.model.scheduling.MilestoneTargetKind
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionSaveResult
import com.kaixu.domain.model.scheduling.withMilestones
import com.kaixu.domain.repository.SessionField
import com.kaixu.domain.repository.SessionSyncStatus
import com.kaixu.domain.repository.SessionVersion
import com.kaixu.domain.repository.WorkSessionSync
import com.kaixu.domain.usecase.scheduling.WorkSessionConflictChecker
import com.kaixu.domain.validation.scheduling.SchedulingInput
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
    private val conflicts = MutableStateFlow<Map<String, SessionProjection>>(emptyMap())

    // 仅缓存本次挂载已核验的私人冲突版本。重新登录后需先拉取，不凭旧回执覆盖草稿。
    fun review(rows: List<SessionProjection>, failures: List<SyncOutboxEntity>) {
        val ids = failures.filter { it.entityType == "WORK_SESSION" && it.operationType != "WORK_SESSION_CREATE" }
            .mapTo(mutableSetOf()) { it.entityId }
        conflicts.value = rows.filter { it.row.id in ids && it.row.ownerUserId == local.actorId }
            .associateBy { it.row.id }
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
                stored = plans.findById(id) ?: row.toDomain(), removed = row.deletedAt != null,
            )
        }
    }.distinctUntilChanged()

    // 账号同步先于各数据源初始化。复用正常改期的权限、重复课次及截止时间校验。
    private val plans by lazy {
        DefaultWorkSessionRepository(local.workSessions, local.tasks, local.fixedEvents, local.workspaces,
            local.actorId, local.transaction, focus = local.focus)
    }

    override suspend fun acceptServer(expected: WorkSession, reviewed: SessionVersion) {
        applyDecision(expected, reviewed, emptySet(), null, LocalZone.systemDefault())
    }

    override suspend fun resolve(
        expected: WorkSession, reviewed: SessionVersion, fromLocal: Set<SessionField>,
        confirmed: WorkSessionConfirmation?, zone: LocalZone,
    ): WorkSessionSaveResult {
        require(fromLocal.isNotEmpty()) { "请先选择要保留的本机内容。" }
        return applyDecision(expected, reviewed, fromLocal.toSet(), confirmed, zone)
    }

    private suspend fun applyDecision(
        expected: WorkSession, reviewed: SessionVersion, fromLocal: Set<SessionField>,
        confirmed: WorkSessionConfirmation?, zone: LocalZone,
    ): WorkSessionSaveResult = lock.withLock {
        val projection = conflicts.value[expected.id]
        require(projection != null && projection.version() == reviewed) { "账号版本已更新，请重新核对。" }
        val row = projection.row
        val result = plans.writeTransaction {
            val old = requireNotNull(queue.session(row.id))
            require(old.ownerUserId == local.actorId && findById(row.id) == expected && old.deletedAt == null) {
                "本机时段已变化，请重新打开后核对。"
            }
            val work = queue.sessionChanges(row.id)
            require(work.any { it.status in terminalErrors } && work.none { it.status == "UNKNOWN" }) {
                "仍有操作等待确认，请刷新同步状态。"
            }
            require(reviewed.version >= (old.serverVersion ?: 0))
            val candidate = if (fromLocal.isEmpty()) null else {
                val proposed = SchedulingInput.workSession(reviewed.combine(expected, fromLocal))
                val review = WorkSessionConflictChecker.review(
                    this, listOf(proposed), editing = expected, targetKey = "resolve:${row.id}:${reviewed.version}",
                    zone = zone,
                )
                if (review.requiresConfirmation && confirmed != review) {
                    return@writeTransaction WorkSessionSaveResult.NeedsConfirmation(review)
                }
                WorkSessionConflictChecker.accepted(review).single()
            }
            // 同一事务内切换基线并排入一条新命令。写入失败时，原草稿和冲突队列一起保留。
            for (op in work) check(queue.update(op.copy(status = "SUPERSEDED")) == 1)
            mergeSession(db, projection, old, accepting = true)
            if (candidate != null) check(replaceSession(candidate))
            WorkSessionSaveResult.Saved(listOf(candidate ?: findById(row.id) ?: row.toDomain()))
        }
        if (result is WorkSessionSaveResult.Saved) {
            conflicts.update { it - row.id }
            changed()
            request()
        }
        result
    }

    private fun SessionProjection.version(): SessionVersion {
        val base = row.toDomain()
        val withStages = if (stageIds != null && row.taskId != null && row.deletedAt == null) {
            base.withMilestones(stageIds.map { MilestoneRef(MilestoneTargetKind.STAGE, it) })
        } else {
            base
        }
        return SessionVersion(withStages, requireNotNull(row.serverVersion), row.deletedAt != null)
    }
}

internal suspend fun mergeSession(
    db: KaiXuDatabase, projection: SessionProjection, old: WorkSessionEntity?, accepting: Boolean = false,
) {
    val row = projection.row
    val task = row.taskId?.let { db.taskDao().findById(it) }
    val missing = row.taskId != null && task == null
    val detached = if (missing) row.copy(taskId = null, detachedAt = row.updatedAt,
        detachReason = "TASK_UNAVAILABLE") else row
    if (old?.status == WorkSessionStatus.PLANNED && old.deletedAt == null &&
        (detached.taskId == null || row.deletedAt != null || row.status != WorkSessionStatus.PLANNED)) {
        db.workSessionDao().interruptFocusSessions(row.id, currentTimeMillis())
    }
    val keepTargets = detached.taskId != null && row.deletedAt == null && old?.deletedAt == null &&
        (old == null || detached.taskId == old.taskId)
    val shouldApplyRemoteStages = keepTargets && projection.stageIds != null &&
        (accepting || old == null || requireNotNull(row.serverVersion) > (old.serverVersion ?: 0L))
    val validStageIds = if (shouldApplyRemoteStages && task != null) {
        val existingIds = decodeTaskStages(task.stagesJson).mapTo(mutableSetOf()) { it.id }
        projection.stageIds.filter { it in existingIds }
    } else null
    val resolvedStageId = when {
        !keepTargets -> null
        validStageIds != null -> validStageIds.singleOrNull()
        else -> old?.stageId
    }
    db.syncDao().merge(detached.copy(
        localRevision = old?.localRevision ?: 0,
        // 升级前已在本机锁定的时段没有单独的锁定回执。同一版本保留本机选择，新版本以账号为准。
        isLocked = row.isLocked || (!accepting && old?.isLocked == true && old.serverVersion == row.serverVersion),
        focusTargetSeconds = old?.focusTargetSeconds, deletedAt = row.deletedAt ?: old?.deletedAt,
        localNotes = old?.localNotes,
        stageId = resolvedStageId,
        status = if (!accepting && old?.status == WorkSessionStatus.COMPLETED &&
            old.serverVersion == row.serverVersion && row.status == WorkSessionStatus.PLANNED)
            old.status else row.status,
    ))
    if (!keepTargets) {
        db.workSessionMilestoneDao().deleteBySession(row.id)
    } else if (validStageIds != null) {
        val taskId = requireNotNull(detached.taskId)
        val entities = validStageIds.mapIndexed { index, stageId ->
            WorkSessionMilestoneEntity(
                sessionId = row.id,
                taskId = taskId,
                targetKind = MilestoneTargetKind.STAGE.name,
                targetId = stageId,
                sortOrder = index,
            )
        }
        db.workSessionMilestoneDao().replaceForSession(row.id, taskId, entities)
    }
}
