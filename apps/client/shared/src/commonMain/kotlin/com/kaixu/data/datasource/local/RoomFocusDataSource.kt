package com.kaixu.data.datasource.local

import com.kaixu.data.datasource.FocusDataSource
import com.kaixu.data.datasource.local.dao.FocusSessionDao
import com.kaixu.data.datasource.local.dao.FocusSegmentDao
import com.kaixu.data.mapper.toDomain
import com.kaixu.data.mapper.toEntity
import com.kaixu.domain.model.scheduling.*

class RoomFocusDataSource(
    private val sessions: FocusSessionDao,
    private val segments: FocusSegmentDao,
    private val access: SpaceAccess = SpaceAccess(),
) : FocusDataSource {
    override suspend fun openFocus(ownerId: String): FocusSession? =
        access.read { sessions.openFocus(ownerId)?.toDomain() }

    override suspend fun createFocusSession(value: FocusSession): FocusSession = access.write {
        val entity = value.toEntity()
        sessions.insert(entity)
        entity.toDomain()
    }

    override suspend fun findFocusSessionById(id: String): FocusSession? =
        access.read { sessions.findById(id)?.toDomain() }

    override suspend fun updateFocusSession(value: FocusSession): Boolean = access.write {
        val old = sessions.findById(value.id) ?: return@write false
        sessions.update(value.toEntity(old)) == 1
    }

    override suspend fun listFocusSessions(ownerId: String, workSessionId: String): List<FocusSession> =
        access.read { sessions.listByWorkSession(ownerId, workSessionId).map { it.toDomain() } }

    override suspend fun appendFocusSegment(value: FocusSegment): FocusSegment =
        access.write { segments.append(value.toEntity()).toDomain() }

    override suspend fun listFocusSegments(sessionId: String): List<FocusSegment> =
        access.read { segments.listBySession(sessionId).map { it.toDomain() } }

    override suspend fun focusMillisBySession(ownerId: String, sessionIds: Set<String>) = access.read {
        sessionIds.chunked(900).flatMap { segments.totalsByWorkSession(ownerId, it) }
            .associate { it.workSessionId to it.millis }
    }

    override suspend fun getFocusDuration(ownerId: String, workSessionId: String): FocusDuration = access.read {
        val all = segments.listByWorkSession(ownerId, workSessionId)
        FocusDuration(
            foregroundMillis = all.filter { it.mode == FocusMode.FOREGROUND }.sumOf { it.endsAt - it.startsAt },
            backgroundMillis = all.filter { it.mode == FocusMode.BACKGROUND }.sumOf { it.endsAt - it.startsAt },
        )
    }
}
