package com.kaixu.data.datasource

import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceFile
import com.kaixu.domain.model.resources.ResourceKind

data class EventResources(
    val workspaceIds: Set<String> = emptySet(),
    val privateFiles: Map<String, String> = emptyMap(),
)

interface ResourceDataSource {
    suspend fun eventResources(eventId: String): EventResources = EventResources()
    suspend fun replaceEventLinks(eventId: String, links: EventResources): Unit = error("当前空间不支持关联事件资料")
    suspend fun linkedEventTitles(resourceId: String): List<String> = emptyList()
    suspend fun hasPrivateFile(id: String): Boolean = false

    suspend fun deleteResource(id: String, expectedRevision: Long): Unit = error("当前空间不支持删除资料")

    suspend fun listResourcesByWorkspace(workspaceId: String): List<Resource>
    suspend fun findResourceById(id: String): Resource?
    /** 副本写完后登记；同工作区已有同名同内容的文件时返回原记录。 */
    suspend fun registerFile(workspaceId: String, id: String, file: ResourceFile): Resource
    suspend fun createResource(
        workspaceId: String, name: String, description: String?, kind: ResourceKind,
        url: String? = null, textContent: String? = null,
    ): Resource
    suspend fun updateResource(
        id: String, name: String, description: String?, kind: ResourceKind,
        url: String?, textContent: String?, expectedRevision: Long,
    ): Resource

    suspend fun linkedResourceIds(taskId: String): Set<String> = emptySet()
    suspend fun linkedTaskTitles(resourceId: String): List<String> = error("当前空间不支持查询引用")
    suspend fun replaceTaskLinks(taskId: String, resourceIds: Set<String>): Unit = error("当前空间不支持关联资料")
}
