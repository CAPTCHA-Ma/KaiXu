package com.kaixu.data.datasource.local

import com.kaixu.data.datasource.TaskDataSource
import com.kaixu.data.datasource.local.entity.LOCAL_ACTOR_ID
import com.kaixu.data.datasource.local.dao.TaskDao
import com.kaixu.data.mapper.toDomain
import com.kaixu.data.mapper.toEntity
import com.kaixu.domain.model.tasks.Task
import com.kaixu.data.datasource.local.entity.TaskEntity

class RoomTaskDataSource(
    private val dao: TaskDao,
    private val access: SpaceAccess = SpaceAccess(),
    private val actorId: String = LOCAL_ACTOR_ID,
) : TaskDataSource {
    override val supportsEstimateUpdates = true
    override suspend fun planningVersion(id: String) =
        access.read { dao.findById(id)?.let { it.localRevision to it.serverVersion } }

    override suspend fun listTasks(): List<Task> =
        access.read { dao.list().map { it.toDomain() } }
    override suspend fun findTaskById(id: String): Task? =
        access.read { dao.findById(id)?.toDomain() }

    override suspend fun createTask(title: String): Task = access.write {
        val entity = TaskEntity(title = title, createdBy = actorId)
        dao.insert(entity)
        entity.toDomain()
    }

    override suspend fun createTask(value: Task): Task = access.write {
        val entity = value.toEntity()
        dao.insert(entity)
        entity.toDomain()
    }

    override suspend fun updateTask(value: Task): Boolean = access.write {
        val original = dao.findById(value.id) ?: return@write false
        dao.update(value.toEntity(original)) == 1
    }

    override suspend fun deleteTaskById(id: String): Boolean =
        access.write { dao.deleteById(id) == 1 }
    override suspend fun listTasksByWorkspace(workspaceId: String): List<Task> =
        access.read { dao.listByWorkspace(workspaceId).map { it.toDomain() } }
}
