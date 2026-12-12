package com.kaixu.data.datasource.local

import com.kaixu.data.datasource.WorkspaceDataSource
import com.kaixu.data.datasource.local.dao.WorkspaceDao
import com.kaixu.data.datasource.local.entity.WorkspaceEntity
import com.kaixu.data.datasource.local.entity.LOCAL_ACTOR_ID
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus

class RoomWorkspaceDataSource(
    private val dao: WorkspaceDao,
    override val actorId: String = LOCAL_ACTOR_ID,
    private val access: SpaceAccess = SpaceAccess(),
) : WorkspaceDataSource {
    override suspend fun listWorkspaces(status: WorkspaceStatus?): List<Workspace> =
        access.read { dao.list(status).map { it.toDomain() } }

    override suspend fun findWorkspaceById(id: String): Workspace? = access.read { dao.findById(id)?.toDomain() }

    override suspend fun listProjectsForCourse(courseId: String, status: WorkspaceStatus?): List<Workspace> =
        access.read { dao.listProjectsForCourse(courseId, status).map { it.toDomain() } }

    override suspend fun createWorkspace(
        kind: WorkspaceKind,
        name: String,
        description: String?,
        linkedCourseId: String?,
    ): Workspace = access.write { dao.create(kind, name, description, linkedCourseId, actorId).toDomain() }

    override suspend fun updateWorkspace(id: String, name: String, description: String?, linkedCourseId: String?): Boolean =
        access.write { dao.edit(id, name, description, linkedCourseId, actorId) }

    override suspend fun archiveWorkspace(id: String): Boolean = access.write { dao.archive(id, actorId) }
    override suspend fun restoreWorkspace(id: String): Boolean = access.write { dao.restore(id, actorId) }
}

private fun WorkspaceEntity.toDomain(): Workspace = Workspace(
    id = id,
    ownerUserId = ownerUserId,
    kind = kind,
    name = name,
    description = description,
    linkedCourseId = linkedCourseId,
    courseRelationState = courseRelationState,
    visibility = visibility,
    status = status,
    createdAt = createdAt,
    updatedAt = updatedAt,
    archivedAt = archivedAt,
)
