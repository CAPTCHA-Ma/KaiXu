package com.kaixu.data.datasource.local

import com.kaixu.data.datasource.FixedEventDataSource
import com.kaixu.data.datasource.local.dao.FixedEventDao
import com.kaixu.data.mapper.toDomain
import com.kaixu.data.mapper.toEntity
import com.kaixu.domain.model.scheduling.FixedEvent

class RoomFixedEventDataSource(
    private val dao: FixedEventDao,
    private val access: SpaceAccess = SpaceAccess(),
) : FixedEventDataSource {
    override suspend fun listEvents(): List<FixedEvent> =
        access.read { dao.list().map { it.toDomain() } }
    override suspend fun findEventById(id: String): FixedEvent? =
        access.read { dao.findById(id)?.toDomain() }

    //创建
    override suspend fun createEvent(value: FixedEvent): FixedEvent = access.write {
        val entity = value.toEntity()
        dao.insert(entity)
        entity.toDomain()
    }

    //更新
    override suspend fun updateEvent(value: FixedEvent): Boolean = access.write {
        val original = dao.findById(value.id) ?: return@write false
        dao.update(value.toEntity(original)) == 1
    }

    //通过id删除固定事件
    override suspend fun deleteEventById(id: String): Boolean =
        access.write { dao.deleteById(id) == 1 }

    //通过工作空间列出固定事件
    override suspend fun listEventsByWorkspace(workspaceId: String): List<FixedEvent> =
        access.read { dao.listByWorkspace(workspaceId).map { it.toDomain() } }

    //按顺序列出固定事件
    override suspend fun listEventsInRange(ownerId: String, start: Long, end: Long): List<FixedEvent> =
        access.read { dao.listInRange(ownerId, start, end).map { it.toDomain() } }

    override suspend fun listOverridesIncludingDeleted(): List<FixedEvent> =
        access.read { dao.listOverridesIncludingDeleted().map { it.toDomain() } }

    override suspend fun truncateSeriesUntil(id: String, until: String?): Boolean =
        access.write { dao.truncateSeries(id, until) == 1 }
}
