package com.kaixu.data.remote

import com.kaixu.domain.model.resources.ResourceFile
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineWindow
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.json.*

fun currentWorkspaceWindow(): WorkspaceDeadlineWindow {
    val now = Instant.now()
    val today = now.atZone(ZoneId.of("Asia/Shanghai")).toLocalDate()
    val end = today.plusDays(7)
    return WorkspaceDeadlineWindow(
        todayDate = today.toString(),
        nowMillis = now.toEpochMilli(),
        upcomingEndDateExclusive = end.toString(),
        upcomingEndMillisExclusive = end.atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(),
    )
}

suspend fun workspaceMembers(workspaceId: String, get: suspend (String) -> JsonObject): JsonObject {
    val path = "/workspaces/$workspaceId/members"
    val members = mutableListOf<JsonElement>()
    val seen = mutableSetOf<String>()
    var query = ""
    while (true) {
        val page = get(path + query)
        members.addAll(page.getValue("items").jsonArray)
        val cursor = page["nextCursor"]?.jsonPrimitive?.contentOrNull ?: break
        check(seen.add(cursor)) { "项目成员列表分页异常，请刷新后重试" }
        query = "?cursor=${URLEncoder.encode(cursor, "UTF-8")}"
    }
    return buildJsonObject { put("items", JsonArray(members)) }
}

const val MAX_RESOURCE_BYTES = 20 * 1024 * 1024

data class AccountAttachmentVersion(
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
fun JsonObject.parseAttachment() = AccountAttachmentVersion(
    id("attachmentId"), getValue("versionNo").jsonPrimitive.int.also { require(it > 0) },
    ResourceFile(string("fileName"), getValue("sizeBytes").jsonPrimitive.long.also {
        require(it in 1L..MAX_RESOURCE_BYTES.toLong())
    }, string("sha256")), id("uploadedByUserId"), string("uploadedByDisplayName"),
    OffsetDateTime.parse(string("createdAt")), getValue("isCurrent").jsonPrimitive.boolean,
    restoredFromVersionNo = this["restoredFromVersionNo"]?.takeUnless { it == JsonNull }
        ?.jsonPrimitive?.int?.also { require(it > 0) },
)

fun JsonObject.attachmentHistory(): List<AccountAttachmentVersion> {
    val items = getValue("items").jsonArray.map { it.jsonObject.parseAttachment() }
    val current = getValue("currentAttachmentId").jsonPrimitive.contentOrNull
    require(items.map { it.id }.distinct().size == items.size && items.map { it.version }.distinct().size == items.size)
    require(items.filter { it.current }.map { it.id } == listOfNotNull(current))
    return items
}

fun attachmentPath(root: String, id: String, signedPath: String): String {
    val path = "/attachments/${UUID.fromString(id)}/content"
    val ticket = signedPath.substringAfter("?ticket=", "")
    require(ticket.matches(Regex("[a-zA-Z0-9._-]+")) &&
        signedPath == URI(root).rawPath + path + "?ticket=" + ticket)
    return "$path?ticket=$ticket"
}

fun resourceDigest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

fun reviewKey(path: String, body: JsonObject): UUID =
    UUID.nameUUIDFromBytes("k06:$path:$body".toByteArray())

fun acceptance(version: Long, kind: String, workspaceId: String?, fields: JsonObject) = buildJsonObject {
    put("targetType", kind)
    workspaceId?.let { put("workspaceId", UUID.fromString(it).toString()) }
    put("candidateVersion", version)
    put("fields", fields)
}
