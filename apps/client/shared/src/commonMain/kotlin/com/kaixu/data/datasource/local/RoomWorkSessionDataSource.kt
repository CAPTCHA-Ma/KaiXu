package com.kaixu.data.datasource.local

import com.kaixu.data.datasource.local.entity.WorkSessionEntity
import com.kaixu.data.datasource.local.entity.WorkSessionMilestoneEntity
import com.kaixu.domain.model.scheduling.MilestoneTargetKind
import com.kaixu.domain.model.scheduling.MilestoneRef
import com.kaixu.data.datasource.WorkSessionDataSource
import com.kaixu.data.datasource.local.dao.WorkSessionDao
import com.kaixu.data.mapper.toDomain
import com.kaixu.data.mapper.toEntity
import com.kaixu.domain.model.scheduling.WorkSession

class RoomWorkSessionDataSource(
    private val dao: WorkSessionDao,
    private val access: SpaceAccess = SpaceAccess(),
) : WorkSessionDataSource {
    private suspend fun List<WorkSessionEntity>.withTargets(): List<WorkSession> {
        val grouped = map { it.id }.chunked(900).flatMap { dao.listBySessions(it) }.groupBy { it.sessionId }
        return map { row ->
            val refs = grouped[row.id].orEmpty().filter { it.taskId == row.taskId }
                .map { MilestoneRef(MilestoneTargetKind.valueOf(it.targetKind), it.targetId) }
            row.toDomain().let { if (refs.isEmpty()) it else it.copy(milestones = refs) }
        }
    }

    private fun WorkSession.targets() = milestones.mapIndexed { index, ref ->
        WorkSessionMilestoneEntity(id, requireNotNull(taskId), ref.kind.name, ref.targetId, index)
    }

    override suspend fun listWorkSessions(): List<WorkSession> =
        access.read { dao.list().withTargets() }

    override suspend fun listWorkSessionsByOwnerAndTasks(ownerId: String, taskIds: Set<String>) = access.read {
        // 给 SQLite 的绑定参数留出余量，避免大工作区触发单条查询上限。
        taskIds.chunked(900).flatMap { dao.listByOwnerAndTasks(ownerId, it) }.withTargets()
    }

    override suspend fun findWorkSessionById(id: String): WorkSession? =
        access.read { listOfNotNull(dao.findById(id)).withTargets().singleOrNull() }

    override suspend fun createWorkSession(value: WorkSession): WorkSession = access.write {
        val entity = value.toEntity()
        dao.insertWithTargets(listOf(entity), value.targets())
        value
    }

    override suspend fun updateWorkSession(value: WorkSession): Boolean = access.write {
        val original = dao.findById(value.id) ?: return@write false
        dao.updateWithTargets(value.toEntity(original), value.targets())
    }

    override suspend fun createWorkSessions(values: List<WorkSession>): List<WorkSession> = access.write {
        val entities = values.map { it.toEntity() }
        dao.insertWithTargets(entities, values.flatMap { it.targets() })
        values
    }

    override suspend fun deleteWorkSessionById(id: String): Boolean =
        access.write { dao.deleteById(id) == 1 }
    override suspend fun listWorkSessionsByTask(taskId: String): List<WorkSession> =
        access.read { dao.listByTask(taskId).withTargets() }
    override suspend fun listWorkSessionsByOwnerAndTask(ownerId: String, taskId: String): List<WorkSession> =
        access.read { dao.listByOwnerAndTask(ownerId, taskId).withTargets() }
    override suspend fun listWorkSessionsInRange(ownerId: String, start: Long, end: Long): List<WorkSession> =
        access.read { dao.listInRange(ownerId, start, end).withTargets() }
}
