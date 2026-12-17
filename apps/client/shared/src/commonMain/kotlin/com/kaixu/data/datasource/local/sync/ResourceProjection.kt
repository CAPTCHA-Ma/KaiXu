@file:OptIn(kotlin.time.ExperimentalTime::class, kotlin.uuid.ExperimentalUuidApi::class)

package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.local.entity.ResourceEntity
import com.kaixu.data.datasource.local.toDomain
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.serialization.json.*

/** 引用及附件指针只在已获授权的完整快照内有效，绝不作为离线文件路径。 */
data class ConfirmedResource(
    val resource: Resource,
    val version: Long,
    val currentAttachmentId: String?,
    val linkedTaskIds: Set<String>,
    val deleteRejected: Boolean = false,
    val hasUnresolvedLinks: Boolean = false,
)

data class TaskEdit(val actor: String, val at: Long, val version: Long, val deadlineChanged: Boolean)

data class ResourceScope(
    val workspace: Workspace,
    val revision: String,
    val records: Map<String, ConfirmedResource>,
    val taskTitles: Map<String, String>,
    val taskEdits: Map<String, TaskEdit> = emptyMap(),
) {
    val writable: Boolean get() = workspace.status == WorkspaceStatus.ACTIVE &&
        "UPDATE" in workspace.allowedActions.orEmpty()
}

internal fun JsonObject.linkIds(): Set<String> = array("linkedTaskIds").map {
    require(it.jsonPrimitive.isString)
    Uuid.parseHexDash(it.jsonPrimitive.content).toString()
}.toSet()

internal fun JsonObject.resourceProjection(key: String): ResourceProjection {
    val space = uuid("workspaceId")
    require(workspaceKey(space) == key)
    val creator = uuid("createdBy")
    require(creator != Uuid.NIL.toString())
    val kind = when (val raw = string("kind")) {
        "ATTACHMENT" -> ResourceKind.FILE
        "TEXT", "LINK" -> ResourceKind.valueOf(raw)
        else -> error("未知资料类型")
    }
    val current = optional("currentAttachmentId")?.let { uuid("currentAttachmentId") }
    require(current == null || kind == ResourceKind.FILE)
    val row = ResourceEntity(uuid("id"), space, createdBy = creator,
        name = string("name"), description = optional("description"), kind = kind,
        url = optional("url"), textContent = optional("textContent"),
        createdAt = Instant.parse(string("createdAt")).toEpochMilliseconds(),
        updatedAt = Instant.parse(string("updatedAt")).toEpochMilliseconds(),
        serverVersion = version("version"), syncState = SyncState.SYNCED)
    return ResourceProjection(row, current, linkIds())
}

internal fun Snapshot.resourceScope(rejected: Set<String>): ResourceScope {
    val projection = requireNotNull(space)
    val workspace = projection.row.toDomain().copy(allowedActions = projection.actions)
    val titles = tasks.filter { it.workspaceId == workspace.id }.associate { it.id to it.title }
    return ResourceScope(workspace, revision, resources.associate { (row, current, links) ->
        row.id to ConfirmedResource(row.toDomain(), requireNotNull(row.serverVersion), current,
            links.intersect(titles.keys), row.id in rejected, !titles.keys.containsAll(links))
    }, titles)
}
