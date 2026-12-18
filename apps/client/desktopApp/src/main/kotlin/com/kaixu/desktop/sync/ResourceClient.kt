package com.kaixu.desktop.sync

import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.sync.*
import com.kaixu.desktop.app.WorkspaceFiles
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceFile
import com.kaixu.domain.model.resources.ResourceKind
import java.io.File
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal const val MAX_RESOURCE_BYTES = 20 * 1024 * 1024
internal class ResourceFileError(message: String) : Exception(message)

internal data class AccountAttachmentVersion(
    val id: String,
    val version: Int,
    val file: ResourceFile,
    val uploaderId: String,
    val uploader: String,
    val createdAt: OffsetDateTime,
    val current: Boolean,
    val restoredFromVersionNo: Int? = null,
)

private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content
private fun JsonObject.id(key: String) = UUID.fromString(string(key)).toString()
internal fun JsonObject.attachment() = AccountAttachmentVersion(
    id("attachmentId"), getValue("versionNo").jsonPrimitive.int.also { require(it > 0) },
    ResourceFile(string("fileName"), getValue("sizeBytes").jsonPrimitive.long.also {
        require(it in 1L..MAX_RESOURCE_BYTES.toLong())
    }, string("sha256")), id("uploadedByUserId"), string("uploadedByDisplayName"),
    OffsetDateTime.parse(string("createdAt")), getValue("isCurrent").jsonPrimitive.boolean,
    restoredFromVersionNo = this["restoredFromVersionNo"]?.takeUnless { it == JsonNull }
        ?.jsonPrimitive?.int?.also { require(it > 0) },
)

private val types = mapOf(
    "txt" to "text/plain", "pdf" to "application/pdf", "png" to "image/png",
    "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "csv" to "text/csv", "md" to "text/markdown",
    "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
)

private fun newId() = UUID.randomUUID().toString()

/** 一次点击对应一个对象。断线、超时或丢失确认时复用两次申请的原键，绝不保存票据。 */
internal class Upload(val file: File, existing: String? = null, val expectedHash: String? = null) {
    val create = existing == null
    val id = existing ?: newId()
    val createKey = newId()
    val key = newId()
}

internal class Restore(val historical: AccountAttachmentVersion, val key: String = newId())

/** 一个客户端只属于一次登录。所有资料均以已授权的同一轮快照为准。 */
internal class ResourceClient(
    sources: LocalDataSources,
    private val session: DesktopSession,
    private val mounted: () -> Boolean,
) {
    val sync = requireNotNull(sources.sync)
    init { require(session.account == sources.actorId) }

    private fun checkMount() {
        if (!mounted()) throw CancellationException("已切换账号")
    }

    suspend fun refresh() {
        checkMount()
        sync.refreshResources(session)
        checkMount()
    }

    private suspend fun <T> request(space: String, block: suspend () -> T): T {
        checkMount()
        return sync.resourceRequest(session, space) {
            checkMount()
            block().also { checkMount() }
        }
    }

    private suspend fun change(space: String, block: suspend () -> Unit) {
        try {
            request(space) {
                if (sync.resourceScopes.value[space]?.writable != true) throw SyncProblem(403, "FORBIDDEN")
                block()
            }
        } catch (error: SyncProblem) {
            if (error.status == 409) refresh()
            throw error
        } finally {
            sync.request()
        }
        refresh()
    }

    suspend fun save(space: String, original: ConfirmedResource?, name: String, description: String?,
                     kind: ResourceKind, url: String?, text: String?): Resource {
        val id = original?.resource?.id ?: newId()
        change(space) {
            val body = buildJsonObject {
                if (original == null) {
                    put("id", id)
                    put("kind", kind.name)
                } else put("baseVersion", original.version)
                put("name", name.trim())
                put("description", description)
                url?.let { put("url", it) }
                text?.let { put("textContent", it) }
            }
            if (original == null) session.authed("/workspaces/$space/resources", body, "POST", newId())
            else session.authed("/resources/$id", body, "PATCH", newId())
        }
        return requireNotNull(sync.resourceScopes.value[space]?.records?.get(id)).resource
    }

    suspend fun delete(row: ConfirmedResource) = change(row.resource.workspaceId) {
        session.authed("/resources/${row.resource.id}?baseVersion=${row.version}",
            method = "DELETE", idempotencyKey = newId())
    }

    suspend fun link(row: ConfirmedResource, task: String, attach: Boolean) = change(row.resource.workspaceId) {
        val scope = requireNotNull(sync.resourceScopes.value[row.resource.workspaceId])
        val now = requireNotNull(scope.records[row.resource.id])
        require(task in scope.taskTitles)
        if ((task in now.linkedTaskIds) == attach) return@change
        val path = "/resources/${row.resource.id}/links"
        if (attach) session.authed(path, buildJsonObject { put("taskId", task) })
        else session.authed("$path/$task", method = "DELETE")
    }

    suspend fun history(row: ConfirmedResource): List<AccountAttachmentVersion> {
        val data = request(row.resource.workspaceId) { session.authed("/resources/${row.resource.id}/attachments") }
        val items = data.getValue("items").jsonArray.map { it.jsonObject.attachment() }
        val current = data.getValue("currentAttachmentId").jsonPrimitive.contentOrNull
        require(items.map { it.id }.distinct().size == items.size && items.map { it.version }.distinct().size == items.size)
        require(items.filter { it.current }.map { it.id } == listOfNotNull(current))
        if (current != row.currentAttachmentId) {
            refresh()
            throw ResourceFileError("当前版本刚刚变化，正在重新读取。")
        }
        return items
    }

    suspend fun upload(space: String, attempt: Upload) {
        val file = attempt.file
        val type = types[file.extension.lowercase()] ?: throw ResourceFileError(
            "支持 TXT、PDF、PNG、JPG、CSV、MD、DOCX、XLSX 和 PPTX。")
        val bytes = WorkspaceFiles.readUpload(file)
        val hash = withContext(Dispatchers.Default) { WorkspaceFiles.digest(bytes) }
        require(attempt.expectedHash == null || attempt.expectedHash == hash)
        change(space) {
            if (attempt.create) {
                session.authed("/workspaces/$space/resources", buildJsonObject {
                    put("id", attempt.id)
                    put("kind", "ATTACHMENT")
                    put("name", file.name.take(200))
                }, "POST", attempt.createKey)
            }
            val path = "/resources/${attempt.id}/attachments"
            checkMount()
            val slot = session.authed("$path:presign", buildJsonObject {
                put("fileName", file.name)
                put("contentType", type)
                put("sizeBytes", bytes.size)
                put("sha256", hash)
            }, "POST", attempt.key)
            val id = slot.id("attachmentId")
            val version = slot.getValue("versionNo").jsonPrimitive.int
            require(version > 0 && slot.string("method") == "PUT")
            checkMount()
            session.transfer(id, slot.string("uploadUrl"), bytes)
            checkMount()
            val done = session.authed("$path/$version:complete", buildJsonObject {
                put("attachmentId", id)
                put("sha256", hash)
            }).attachment()
            require(done.id == id && done.version == version && done.file.sha256 == hash &&
                done.file.byteCount == bytes.size.toLong() && done.uploaderId == session.account)
        }
    }

    suspend fun restore(row: ConfirmedResource, attempt: Restore) = change(row.resource.workspaceId) {
        val old = attempt.historical
        val done = session.authed("/resources/${row.resource.id}/attachments/${old.version}:restore",
            method = "POST", idempotencyKey = attempt.key).attachment()
        require(done.version > old.version && done.id != old.id && done.file == old.file && done.uploaderId == session.account)
    }

    suspend fun download(row: ConfirmedResource, version: AccountAttachmentVersion, destination: File) {
        val bytes = request(row.resource.workspaceId) {
            val ticket = session.authed("/attachments/${version.id}/download-url")
            checkMount()
            session.transfer(version.id, ticket.string("downloadUrl"))
        }
        checkMount()
        WorkspaceFiles.saveDownload(destination, version.file, bytes)
    }
}
