package com.kaixu.data.datasource.local

import com.kaixu.data.datasource.ResourceDataSource
import com.kaixu.data.datasource.local.dao.ResourceDao
import com.kaixu.data.datasource.local.entity.ResourceEntity
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceFile
import com.kaixu.domain.model.resources.ResourceKind

class RoomResourceDataSource(
    private val dao: ResourceDao,
    private val access: SpaceAccess = SpaceAccess(),
) : ResourceDataSource {
    override suspend fun listResourcesByWorkspace(workspaceId: String): List<Resource> =
        access.read { dao.listByWorkspace(workspaceId).map { it.toDomain() } }
    override suspend fun findResourceById(id: String): Resource? =
        access.read { dao.findById(id)?.toDomain() }
    override suspend fun registerFile(workspaceId: String, id: String, file: ResourceFile): Resource =
        access.write { dao.registerFile(workspaceId, id, file).toDomain() }
    override suspend fun createResource(workspaceId: String, name: String, description: String?, kind: ResourceKind, url: String?, textContent: String?): Resource =
        access.write { dao.create(workspaceId, name, description, kind, url, textContent).toDomain() }
    override suspend fun updateResource(id: String, name: String, description: String?, kind: ResourceKind, url: String?, textContent: String?, expectedRevision: Long): Resource =
        access.write { dao.edit(id, name, description, kind, url, textContent, expectedRevision).toDomain() }
}

internal fun ResourceEntity.toDomain() = Resource(
    id, workspaceId, createdBy, name, description, kind, url, textContent, createdAt, updatedAt, localRevision,
    file = fileName?.let { ResourceFile(it, requireNotNull(fileBytes), requireNotNull(fileSha256)) },
)
