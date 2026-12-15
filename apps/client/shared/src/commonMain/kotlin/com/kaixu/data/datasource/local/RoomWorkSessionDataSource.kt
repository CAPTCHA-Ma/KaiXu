package com.kaixu.data.datasource.local

import com.kaixu.data.datasource.WorkSessionDataSource
import com.kaixu.data.datasource.local.dao.WorkSessionDao
import com.kaixu.data.mapper.toDomain
import com.kaixu.data.mapper.toEntity
import com.kaixu.domain.model.scheduling.WorkSession

class RoomWorkSessionDataSource(
    private val dao: WorkSessionDao,
    private val access: SpaceAccess = SpaceAccess(),
) : WorkSessionDataSource {
    override suspend fun listWorkSessions(): List<WorkSession> =
        access.read { dao.list().map { it.toDomain() } }

    override suspend fun listWorkSessionsByOwnerAndTasks(ownerId: String, taskIds: Set<String>) = access.read {
        // 给 SQLite 的绑定参数留出余量，避免大工作区触发单条查询上限。
        taskIds.chunked(900).flatMap { dao.listByOwnerAndTasks(ownerId, it) }.map { it.toDomain() }
    }

    override suspend fun findWorkSessionById(id: String): WorkSession? =
        access.read { dao.findById(id)?.toDomain() }

    override suspend fun createWorkSession(value: WorkSession): WorkSession = access.write {
        val entity = value.toEntity()
        dao.insert(entity)
        entity.toDomain()
    }

    override suspend fun updateWorkSession(value: WorkSession): Boolean = access.write {
        val original = dao.findById(value.id) ?: return@write false
        dao.update(value.toEntity(original)) == 1
    }

    override suspend fun createWorkSessions(values: List<WorkSession>): List<WorkSession> = access.write {
        val entities = values.map { it.toEntity() }
        dao.insertAll(entities)
        entities.map { it.toDomain() }
    }

    override suspend fun deleteWorkSessionById(id: String): Boolean =
        access.write { dao.deleteById(id) == 1 }
    override suspend fun listWorkSessionsByTask(taskId: String): List<WorkSession> =
        access.read { dao.listByTask(taskId).map { it.toDomain() } }
    override suspend fun listWorkSessionsByOwnerAndTask(ownerId: String, taskId: String): List<WorkSession> =
        access.read { dao.listByOwnerAndTask(ownerId, taskId).map { it.toDomain() } }
    override suspend fun listWorkSessionsInRange(ownerId: String, start: Long, end: Long): List<WorkSession> =
        access.read { dao.listInRange(ownerId, start, end).map { it.toDomain() } }
}
