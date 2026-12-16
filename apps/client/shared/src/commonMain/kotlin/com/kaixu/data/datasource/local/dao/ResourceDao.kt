package com.kaixu.data.datasource.local.dao

import com.kaixu.data.datasource.EventResources
import com.kaixu.data.datasource.local.entity.ResourceEventLink
import com.kaixu.data.datasource.local.entity.FixedEventEntity
import com.kaixu.data.datasource.local.entity.ResourceTaskLink
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.kaixu.data.datasource.local.entity.LOCAL_ACTOR_ID
import com.kaixu.data.datasource.local.entity.ResourceEntity
import com.kaixu.data.datasource.local.entity.WorkspaceEntity
import com.kaixu.data.datasource.local.entity.currentTimeMillis
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.resources.ResourceFile
import com.kaixu.domain.model.resources.isResourceHttpUrl
import com.kaixu.domain.model.workspaces.WorkspaceStatus

@Dao
abstract class ResourceDao {
    @Query("SELECT * FROM resources WHERE workspace_id = :workspaceId AND deleted_at IS NULL ORDER BY created_at DESC, id DESC")
    abstract suspend fun listByWorkspace(workspaceId: String): List<ResourceEntity>

    @Query("SELECT * FROM resources WHERE id = :id AND deleted_at IS NULL")
    abstract suspend fun findById(id: String): ResourceEntity?

    @Query("SELECT * FROM workspaces WHERE id = :id")
    protected abstract suspend fun findWorkspace(id: String): WorkspaceEntity?

    @Insert
    protected abstract suspend fun insertRow(value: ResourceEntity)

    @Update
    protected abstract suspend fun updateRow(value: ResourceEntity): Int

    @Query("""SELECT * FROM resources WHERE workspace_id = :workspaceId AND deleted_at IS NULL
        AND kind = 'FILE' AND file_name = :name AND file_sha256 = :hash LIMIT 1""")
    protected abstract suspend fun existingFile(workspaceId: String, name: String, hash: String): ResourceEntity?

    @Transaction
    open suspend fun registerFile(workspaceId: String, id: String, file: ResourceFile): ResourceEntity {
        requireWritableWorkspace(workspaceId)
        existingFile(workspaceId, file.originalName, file.sha256)?.let { return it }
        val value = ResourceEntity(
            id = id, workspaceId = workspaceId, name = file.originalName, kind = ResourceKind.FILE,
            fileName = file.originalName, fileBytes = file.byteCount, fileSha256 = file.sha256,
        )
        validate(value)
        insertRow(value)
        return value
    }

    @Transaction
    open suspend fun create(
        workspaceId: String, name: String, description: String?, kind: ResourceKind, url: String?, textContent: String?,
    ): ResourceEntity {
        requireWritableWorkspace(workspaceId)
        val value = ResourceEntity(workspaceId = workspaceId, name = name.trim(), description = description,
            kind = kind, url = url?.trim(), textContent = textContent)
        validate(value)
        insertRow(value)
        return value
    }

    @Transaction
    open suspend fun edit(
        id: String, name: String, description: String?, kind: ResourceKind,
        url: String?, textContent: String?, expectedRevision: Long,
    ): ResourceEntity {
        val old = checkNotNull(findById(id)) { "资料已不可用，请返回列表刷新。" }
        requireWritableWorkspace(old.workspaceId)
        require((kind == ResourceKind.FILE) == (old.kind == ResourceKind.FILE)) { "文件资料不能转换类型。" }
        check(old.localRevision == expectedRevision) { "资料已被修改，请取消编辑并刷新后重试。" }
        val edited = old.copy(name = name.trim(), description = description, kind = kind, url = url?.trim(), textContent = textContent)
        validate(edited)
        if (edited == old) return old
        val saved = edited.copy(updatedAt = currentTimeMillis(), updatedBy = LOCAL_ACTOR_ID, localRevision = old.localRevision + 1)
        check(updateRow(saved) == 1) { "资料已不可用，请返回列表刷新。" }
        return saved
    }

    @Query("SELECT resource_id FROM resource_task_link WHERE task_id = :taskId")
    abstract suspend fun linkedResourceIds(taskId: String): List<String>

    @Query("""SELECT t.title FROM tasks t JOIN resource_task_link l ON l.task_id = t.id
        WHERE l.resource_id = :resourceId ORDER BY t.title, t.id""")
    abstract suspend fun linkedTaskTitles(resourceId: String): List<String>

    @Query("SELECT workspace_id FROM tasks WHERE id = :taskId AND deleted_at IS NULL")
    protected abstract suspend fun taskWorkspace(taskId: String): String?

    @Query("DELETE FROM resource_task_link WHERE task_id = :taskId")
    protected abstract suspend fun clearLinks(taskId: String)

    @Insert
    protected abstract suspend fun insertLinks(links: List<ResourceTaskLink>)

    @Transaction
    open suspend fun replaceTaskLinks(taskId: String, resourceIds: Set<String>) {
        val workspaceId = requireNotNull(taskWorkspace(taskId)) { "请先将任务加入工作区。" }
        requireWritableWorkspace(workspaceId)
        val links = resourceIds.map { id ->
            require(findById(id)?.workspaceId == workspaceId) { "只能关联当前工作区内仍可用的资料。" }
            ResourceTaskLink(taskId, id)
        }
        clearLinks(taskId)
        if (links.isNotEmpty()) insertLinks(links)
    }

    @Query("""DELETE FROM resource_task_link WHERE resource_id IN
        (SELECT id FROM resources WHERE workspace_id = :workspaceId)""")
    protected abstract suspend fun clearWorkspaceLinks(workspaceId: String)

    /** 仅在账号完整快照合并时调用。只接收同一范围内可见且未删除的任务。 */
    @Transaction
    open suspend fun applySnapshotLinks(workspaceId: String, links: Map<String, Set<String>>) {
        clearWorkspaceLinks(workspaceId)
        val rows = links.flatMap { (resourceId, tasks) ->
            if (tasks.isEmpty() || findById(resourceId)?.workspaceId != workspaceId) emptyList()
            else tasks.filter { taskWorkspace(it) == workspaceId }.map { ResourceTaskLink(it, resourceId) }
        }
        if (rows.isNotEmpty()) insertLinks(rows)
    }

    @Query("SELECT * FROM resource_event_link WHERE event_id = :eventId")
    abstract suspend fun eventLinks(eventId: String): List<ResourceEventLink>

    @Query("SELECT EXISTS(SELECT 1 FROM resource_event_link WHERE file_id = :id AND private_name IS NOT NULL)")
    abstract suspend fun hasPrivateFile(id: String): Boolean

    @Query("""SELECT e.title FROM fixed_events e JOIN resource_event_link l ON l.event_id = e.id
        WHERE l.resource_id = :resourceId AND e.deleted_at IS NULL ORDER BY e.title, e.id""")
    abstract suspend fun linkedEventTitles(resourceId: String): List<String>

    @Query("SELECT * FROM fixed_events WHERE id = :id AND deleted_at IS NULL")
    protected abstract suspend fun findEvent(id: String): FixedEventEntity?

    @Query("DELETE FROM resource_event_link WHERE event_id = :id")
    protected abstract suspend fun clearEventLinks(id: String)

    @Insert
    protected abstract suspend fun insertEventLinks(links: List<ResourceEventLink>)

    @Transaction
    open suspend fun replaceEventLinks(eventId: String, links: EventResources) {
        val event = checkNotNull(findEvent(eventId)) { "事件已不可用。" }
        check(event.createdBy == LOCAL_ACTOR_ID) { "当前事件只读。" }
        event.workspaceId?.let { requireWritableWorkspace(it) }
        val rows = links.workspaceIds.map { id ->
            require(event.workspaceId != null && findById(id)?.workspaceId == event.workspaceId) {
                "只能关联当前工作区内仍可用的资料。"
            }
            ResourceEventLink(eventId, id, id, null)
        } + links.privateFiles.map { (id, name) ->
            require(event.workspaceId == null && name.isNotBlank())
            ResourceEventLink(eventId, id, null, name)
        }
        clearEventLinks(eventId)
        if (rows.isNotEmpty()) insertEventLinks(rows)
    }

    @Query("SELECT deleted_at IS NOT NULL FROM resources WHERE id = :id AND kind = 'FILE'")
    abstract suspend fun fileDeleted(id: String): Boolean?

    @Transaction
    open suspend fun deleteResource(id: String, expectedRevision: Long, stagedFileName: String? = null) {
        val row = checkNotNull(findById(id)) { "资料已不可用，请刷新列表。" }
        requireWritableWorkspace(row.workspaceId)
        check(row.fileName == stagedFileName) { "请先核对资料副本。" }
        check(row.localRevision == expectedRevision) { "资料已被修改，请刷新后重试。" }
        check(linkedEventTitles(id).isEmpty()) { "仍有事件引用此资料，请先解除关联。" }
        check(linkedTaskTitles(id).isEmpty()) { "仍有任务引用此资料，请先解除关联。" }
        val now = currentTimeMillis()
        check(updateRow(row.copy(deletedAt = now, updatedAt = now, localRevision = expectedRevision + 1)) == 1)
    }

    private suspend fun requireWritableWorkspace(id: String) {
        val workspace = checkNotNull(findWorkspace(id)) { "工作区已不可用，请返回列表刷新。" }
        check(workspace.ownerUserId == LOCAL_ACTOR_ID && workspace.visibility == "PERSONAL") { "当前仅支持独立本地资料。" }
        check(workspace.status == WorkspaceStatus.ACTIVE) { "工作区已归档，资料只读。" }
    }

    private fun validate(value: ResourceEntity) {
        require(value.name.isNotBlank()) { "资料名称不能为空。" }
        when (value.kind) {
            ResourceKind.FILE -> require(value.fileName != null && value.fileBytes != null &&
                value.fileSha256 != null && value.url == null && value.textContent == null) { "请先导入文件。" }
            ResourceKind.LINK -> {
                require(value.url != null && isResourceHttpUrl(value.url)) { "请输入有效的 http:// 或 https:// 链接。" }
                require(value.textContent == null) { "链接资料不能同时保存文本正文。" }
            }
            ResourceKind.TEXT -> {
                require(!value.textContent.isNullOrBlank()) { "文本内容不能为空。" }
                require(value.url == null) { "文本资料不能同时保存链接。" }
            }
        }
    }
}
