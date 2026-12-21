package com.kaixu.desktop.sync

import java.net.URLEncoder
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

internal const val DEMO_ACCOUNT = "kaixu-test:demo"
internal val demoScenarios = listOf("ok", "updated", "slow", "unauthorized", "unavailable")
internal val courseId = Regex("[1-9][0-9]{0,19}")

internal enum class SourceType(val label: String, val scopeKey: String) {
    CANVAS("Canvas", "courseIds"), WECHAT("微信", "groupIds"), QQ("QQ", "groupIds"),
    TIMETABLE("课表", "calendarIds");

    // 保留旧来源与本机绑定的枚举值，仅用于回读。
    val retired get() = this == QQ
}

internal fun validCanvasOrigin(value: String): Boolean {
    if (!value.startsWith("https://") || value.length > 256) return false
    val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return false
    return uri.host != null && uri.rawAuthority == uri.host + (if (uri.port == -1) "" else ":${uri.port}") &&
        (uri.port == -1 || uri.port in 1..65535) && uri.rawPath.isEmpty() &&
        uri.rawQuery == null && uri.rawFragment == null
}

internal data class SourceConfig(
    val type: SourceType,
    val account: String,
    val name: String,
    val range: List<String>,
    val memberIds: List<String> = emptyList(),
    val days: Int = 7,
    val canvasUrl: String? = null,
) {
    val workspaceChat get() = local && range.isEmpty() && memberIds.isEmpty()
    val local get() = type == SourceType.WECHAT
    val demo get() = account.startsWith("kaixu-test:")
    val scopeKey get() = if (demo) "scenario" else type.scopeKey

    fun valid(allowTest: Boolean, discovering: Boolean = false): Boolean {
        if (name.isBlank() || name.length > 120 || account.isBlank() || account.length > 256) return false
        if (canvasUrl != null && (type != SourceType.CANVAS || !validCanvasOrigin(canvasUrl))) return false
        if (demo) return allowTest && account == DEMO_ACCOUNT && type == SourceType.CANVAS &&
            range.singleOrNull() in demoScenarios
        if (type == SourceType.CANVAS) return (discovering && range.isEmpty()) ||
            (range.size in 1..20 && range.distinct() == range && range.all(courseId::matches))
        if (workspaceChat) return safeIdentifier(account) && days == 7
        if (!local || range.isEmpty() || range.any(String::isBlank)) return false
        // Legacy gateway identifiers are opaque. Only bridge scopes carry memberIds and days.
        if (memberIds.isEmpty()) return true
        return safeIdentifier(account) && range.size == 1 && safeIdentifier(range.single()) && days in 1..90 &&
            memberIds.size <= 200 && memberIds.all(::safeIdentifier) && memberIds.distinct() == memberIds
    }
}

internal data class CanvasObservation(val jobId: String, val candidateIds: Set<String>)

internal data class Source(
    val id: String,
    val config: SourceConfig,
    val isTest: Boolean,
    val status: String,
    val jobStatus: String,
    val jobId: String?,
    val lastSuccessAt: OffsetDateTime?,
    val lastErrorCode: String?,
    val retryable: Boolean,
    val hasOtherScope: Boolean,
    val hasCredential: Boolean?,
    val warnings: List<String>,
    val retryAfterSeconds: Long? = null,
    val observation: CanvasObservation? = null,
) {
    val running get() = !config.type.retired && jobStatus == "RUNNING"
    val paused get() = status == "PAUSED"
    val revoked get() = status == "REVOKED"
    val canRetrieve get() = !config.type.retired && !running && status in setOf("CONNECTED", "ERROR") &&
        (config.type != SourceType.CANVAS || isTest || (config.valid(false) && hasCredential != false)) &&
        (lastErrorCode == null || retryable)
}

internal data class Attachment(val name: String, val type: String?, val bytes: Long?, val sourceId: String?)
internal data class CandidateChange(val field: String, val before: JsonElement?, val after: JsonElement?)

internal data class Candidate(
    val id: String,
    val version: Long,
    val sourceId: String?,
    val sourceType: String,
    val recordKey: String?,
    val recordId: String?,
    val sourceVersion: String?,
    val title: String,
    val isTest: Boolean,
    val type: String,
    val status: String,
    val occurredAt: OffsetDateTime?,
    val occurredDate: LocalDate?,
    val text: String?,
    val attachments: List<Attachment>,
    val senderId: String?,
    val senderName: String?,
    val groupId: String?,
    val sourceMessageId: String? = null,
    val target: ConfirmedAgenda? = null,
    val fields: JsonObject = buildJsonObject {},
    val changes: List<CandidateChange> = emptyList(),
) {
    // 删除来源后 sourceId 为空，仍须按候选自身的来源类型判断。
    val retired get() = sourceType == SourceType.QQ.name
}

internal data class Page<T>(val items: List<T>, val next: String? = null)
internal enum class SourceAction(val path: String) {
    RETRIEVE("retrieve"), CANCEL("cancel"), PAUSE("pause"), RESUME("resume")
}

/** 只接收展示所需字段。忽略服务端错误正文、凭据、下载地址及任意扩展字段。 */
internal fun JsonObject.value(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull
private fun JsonObject.uuid(name: String, alias: String? = null): String {
    val raw = requireNotNull(value(name) ?: alias?.let { value(it) })
    return UUID.fromString(raw).toString().also { require(it.equals(raw, ignoreCase = true)) }
}

private fun JsonObject.identifier(name: String) =
    (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(::safeIdentifier)

internal fun JsonObject.source(): Source {
    val type = SourceType.valueOf(getValue("sourceType").jsonPrimitive.content)
    val account = requireNotNull(value("externalAccountId"))
    val config = SourceConfig(type, account, requireNotNull(value("displayName")), emptyList())
    val scope = get("scope")?.jsonObject.orEmpty()
    fun values(key: String) = scope[key]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    val range = values(config.scopeKey)
    val jobId = value("jobId")?.let { uuid("jobId") }
    val error = value("lastErrorCode")
    return Source(
        id = uuid("sourceId", "id"), config = config.copy(range = range, canvasUrl = value("canvasUrl"),
            memberIds = values("memberIds"), days = values("days").singleOrNull()?.toIntOrNull() ?: 7),
        isTest = value("isTest") == "true" || config.demo, status = requireNotNull(value("status")),
        jobStatus = value("jobStatus") ?: when {
            jobId != null -> "RUNNING"
            error != null -> "FAILED"
            else -> "IDLE"
        },
        jobId = jobId, lastSuccessAt = value("lastSuccessAt")?.let(OffsetDateTime::parse),
        lastErrorCode = error, retryable = value("retryable")?.toBooleanStrictOrNull() ?: (error != "SOURCE_BLOCKED"),
        hasOtherScope = scope.keys.any { it != config.scopeKey && !(config.local && (it in setOf("memberIds", "days") || it == "workspaceSelection" && values(it) == listOf("confirmed"))) } ||
            ("days" in scope && values("days").singleOrNull()?.toIntOrNull() !in 1..90),
        hasCredential = value("hasCredential")?.toBooleanStrictOrNull(),
        retryAfterSeconds = value("retryAfterSeconds")?.toLongOrNull()?.coerceIn(0, 86400),
        observation = (get("canvasObservation") as? JsonObject)?.let { observation ->
            val ids = observation.getValue("candidateIds").jsonArray.map {
                val raw = it.jsonPrimitive.content
                UUID.fromString(raw).toString().also { id -> require(id == raw) }
            }
            require(ids.size <= 500 && ids.distinct().size == ids.size)
            CanvasObservation(observation.uuid("jobId"), ids.toSet())
        },
        warnings = (get("warnings") as? JsonArray).orEmpty().mapNotNull {
            val item = it as? JsonObject ?: return@mapNotNull null
            val label = when (item.value("resource")) {
                "quizzes" -> "测验"
                "announcements" -> "公告"
                "files" -> "课程文件"
                else -> return@mapNotNull null
            }
            val status = item.value("status")?.toIntOrNull()?.takeIf { it == 403 || it == 404 } ?: return@mapNotNull null
            val count = item.value("count")?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            "已跳过$label（$status）× $count"
        },
    )
}

internal fun JsonObject.candidate(expectedSource: String?): Candidate {
    val sourceId = if (getValue("sourceId") == JsonNull) null else uuid("sourceId")
    val sourceType = requireNotNull(value("sourceType"))
    require(expectedSource == null || sourceId == expectedSource)
    val at = value("occurredAt")?.let(OffsetDateTime::parse)
    val date = value("occurredDate")?.let(LocalDate::parse)
    require(at == null || date == null)
    return Candidate(
        id = uuid("candidateId", "id"), version = requireNotNull(value("candidateVersion") ?: value("version")).toLong(),
        sourceId = sourceId, sourceType = sourceType,
        recordKey = value("sourceRecordKey"), recordId = value("sourceRecordId"), sourceVersion = value("sourceVersion"),
        title = requireNotNull(value("title")), isTest = value("isTest") == "true",
        type = requireNotNull(value("type")), status = requireNotNull(value("status")),
        occurredAt = at, occurredDate = date, text = value("originalText"),
        senderId = identifier("senderId"), senderName = value("senderName"), groupId = identifier("groupId"),
        sourceMessageId = identifier("sourceMessageId"),
        fields = get("fields")?.jsonObject ?: buildJsonObject {},
        changes = get("fieldChanges")?.jsonArray.orEmpty().map {
            val change = it.jsonObject
            CandidateChange(requireNotNull(change.value("field")), change["before"], change["after"])
        },
        target = when {
            value("targetTaskId") != null -> ConfirmedAgenda(AgendaKind.TASK, uuid("targetTaskId"))
            value("targetEventId") != null -> ConfirmedAgenda(AgendaKind.EVENT, uuid("targetEventId"))
            else -> null
        },
        attachments = get("attachments")?.jsonArray.orEmpty().map { item ->
            with(item.jsonObject) {
                val id = identifier("sourceAttachmentId")?.takeIf { sourceType != "CANVAS" || courseId.matches(it) }
                val bytes = (get("sizeBytes") as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
                Attachment(requireNotNull(value("fileName")), value("contentType")?.takeIf(attachmentMime::matches),
                    bytes?.takeIf { it >= 0 }, id)
            }
        },
    )
}

private val attachmentMime = Regex("[\\w.+-]+/[\\w.+-]+")

internal class SourceRepository(
    val allowTest: Boolean,
    internal val isCurrent: () -> Boolean,
    val secureSources: Boolean = false,
    private val bridge: LocalBridge? = null,
    private val ingest: (suspend (String, JsonObject, String) -> JsonObject)? = null,
    internal val canvasDownload: (suspend (String, String, java.io.File) -> Unit)? = null,
    internal val courseCache: CanvasCourseCache = CanvasCourseCache(),
    private val send: suspend (String, JsonObject?, String) -> JsonObject,
) {
    internal var sourceEdited: (String, Source?, Boolean) -> Unit = { _, _, _ -> }
    // 挂载身份和协程都要核对，覆盖同一账号重新登录以及不响应取消的迟到回包。
    private suspend fun ensureCurrent() {
        currentCoroutineContext().ensureActive()
        if (!isCurrent()) throw CancellationException()
    }

    internal suspend fun <T> guarded(block: suspend () -> T): T {
        ensureCurrent()
        return try {
            block()
        } finally {
            ensureCurrent()
        }
    }

    private suspend fun request(path: String, body: JsonObject? = null, method: String = "GET") =
        guarded { send(path, body, method) }

    suspend fun <T> local(block: suspend LocalBridge.() -> T): T = guarded {
        (bridge ?: throw com.kaixu.data.datasource.local.sync.SyncProblem(503, "SOURCE_NOT_CONFIGURED")).block()
    }

    private suspend fun <T> page(path: String, cursor: String?, parse: (JsonObject) -> T): Page<T> {
        val query = cursor?.let { "&cursor=" + URLEncoder.encode(it, Charsets.UTF_8) }.orEmpty()
        val result = request(path + query)
        val next = if (result.value("hasMore") == "true") {
            requireNotNull(result.value("nextCursor")).also { require(it.isNotBlank() && it != cursor) }
        } else null
        return Page(result.getValue("items").jsonArray.map { parse(it.jsonObject) }, next)
    }

    suspend fun sources(cursor: String?) = page("/sources?limit=20", cursor) { it.source() }

    suspend fun delete(source: Source) {
        request("/sources/${source.id}", method = "DELETE")
        sourceEdited(source.id, null, false)
    }

    suspend fun status(id: String) = request("/sources/$id/status").source().also { require(it.id == id) }

    fun enabled(source: Source) = !source.config.type.retired && !source.revoked && (!source.isTest ||
        allowTest && source.config.type == SourceType.CANVAS && source.config.account == DEMO_ACCOUNT)

    fun canStart(source: Source) = enabled(source) && source.canRetrieve && !source.config.local

    suspend fun courses(source: Source): List<Course> {
        require(secureSources && !source.isTest && !source.revoked && source.config.type == SourceType.CANVAS)
        return page("/sources/${source.id}/courses", null) {
            Course(requireNotNull(it.value("id")).also { id -> require(courseId.matches(id)) },
                requireNotNull(it.value("name")))
        }.items.distinctBy { it.id }
    }

    suspend fun syncSelected(source: Source, filter: MessageFilter, rows: List<LocalMessage>,
                             checked: Map<String, MessageDraft>, key: UUID): List<String> {
        require(secureSources && enabled(source) && !source.isTest && !source.paused && !source.running)
        val batch = selectedBatch(source, filter, rows, checked)
        return guarded {
            val result = requireNotNull(ingest)("/sources/${source.id}:ingest", batch, key.toString())
            result.getValue("candidateIds").jsonArray.map { UUID.fromString(it.jsonPrimitive.content).toString() }
                .also { require(it.size == rows.size) }
        }
    }

    suspend fun save(config: SourceConfig, previous: Source?, credential: String? = null): Source {
        if (config.local && (config.workspaceChat || config.memberIds.isNotEmpty())) require(secureSources)
        if (credential != null) {
            require(secureSources && config.type == SourceType.CANVAS && !config.demo && previous?.isTest != true)
            require(credential.isNotBlank() && credential.none(Char::isWhitespace))
        }
        require(config.valid(allowTest, discovering = credential != null || previous != null))
        if (previous != null) {
            require(enabled(previous) && !previous.hasOtherScope)
            require(previous.config.type == config.type && previous.config.account == config.account)
        }
        val body = buildJsonObject {
            if (previous == null) {
                put("sourceType", config.type.name)
                put("externalAccountId", config.account)
                config.canvasUrl?.let { put("canvasUrl", it) }
            }
            if (credential != null) put("credential", credential)
            if (credential == null || previous == null) {
                put("displayName", config.name)
                putJsonObject("scope") {
                    put(config.scopeKey, JsonArray(config.range.map(::JsonPrimitive)))
                    if (config.workspaceChat) {
                        put("memberIds", JsonArray(emptyList()))
                        put("workspaceSelection", JsonArray(listOf(JsonPrimitive("confirmed"))))
                    }
                    if (config.local && config.memberIds.isNotEmpty()) {
                        put("memberIds", JsonArray(config.memberIds.map(::JsonPrimitive)))
                        put("days", JsonArray(listOf(JsonPrimitive(config.days.toString()))))
                    }
                }
            }
        }
        val result = if (previous == null) request("/sources", body, "POST")
            else request("/sources/${previous.id}", body, "PATCH")
        return result.source().also {
            require(previous == null || it.id == previous.id)
            if (credential != null || config.memberIds.isNotEmpty()) {
                require(it.config.type == config.type && it.config.account == config.account &&
                    it.config.canvasUrl == config.canvasUrl)
            }
            sourceEdited(it.id, it, credential != null)
        }
    }

    suspend fun act(source: Source, action: SourceAction): Source {
        require(enabled(source))
        when (action) {
            SourceAction.CANCEL -> require(source.running)
            SourceAction.RETRIEVE -> require(canStart(source))
            SourceAction.RESUME -> require(source.paused)
            SourceAction.PAUSE -> require(!source.paused)
        }
        val body = if (action == SourceAction.CANCEL) buildJsonObject {
            put("jobId", requireNotNull(source.jobId))
        } else null
        val result = request("/sources/${source.id}:${action.path}", body, "POST")
        if (action == SourceAction.CANCEL) require(result.uuid("cancelledJobId") == source.jobId)
        return result.source().also {
            require(it.id == source.id)
            if (action == SourceAction.RETRIEVE) require(it.running && it.jobId != null)
            if (action == SourceAction.PAUSE || action == SourceAction.RESUME) sourceEdited(it.id, it, false)
        }
    }

    suspend fun candidates(id: String?, cursor: String?): Page<Candidate> {
        val query = if (id == null) "limit=20" else "sourceId=$id&limit=20"
        return page("/candidates?$query", cursor) { it.candidate(id) }
    }

    suspend fun feedCandidates(id: String, cursor: String?) =
        page("/candidates?sourceId=$id&limit=100", cursor) { it.candidate(id) }

    suspend fun courseRoots(source: Source, cursor: String?) =
        page("/candidates?sourceId=${source.id}&limit=100", cursor) {
            val account = it.value("externalAccountId")
            if (it.value("sourceId") != source.id || it.value("sourceType") != "CANVAS" ||
                it.value("isTest") == "true" || account != null && account != source.config.account) return@page null
            val record = it.value("sourceRecordId") ?: return@page null
            val course = record.removePrefix("course:")
            if (course !in source.config.range || record != "course:$course") return@page null
            val name = it.value("title")?.courseLabel() ?: return@page null
            CourseRoot(course, it.uuid("candidateId", "id"), name,
                it.value("receivedAt")?.let(OffsetDateTime::parse)?.toInstant())
        }

    suspend fun detail(item: Candidate) = request("/candidates/${item.id}").candidate(item.sourceId)
        .also { require(it.id == item.id && it.sourceId == item.sourceId && it.sourceType == item.sourceType) }

    suspend fun reviewTarget(id: String, sourceId: String) =
        request("/candidates/${UUID.fromString(id)}").candidate(sourceId).also { require(it.id == id) }

    private suspend fun review(item: Candidate, action: String, body: JsonObject): JsonObject = guarded {
        require(secureSources && !item.retired)
        val path = "/candidates/${UUID.fromString(item.id)}$action"
        val key = com.kaixu.data.remote.reviewKey(path, body)
        requireNotNull(ingest)(path, body, key.toString())
    }

    suspend fun accept(item: Candidate, workspaceId: String?, draft: AgendaDraft): ConfirmedAgenda {
        require(item.type != "FIELD_CHANGE" && item.status in setOf("PENDING", "NEEDS_REVIEW"))
        val result = review(item, ":accept", com.kaixu.data.remote.acceptance(
            item.version, draft.kind.name, workspaceId, draft.fields(review = true)))
        return ConfirmedAgenda(draft.kind, result.getValue(draft.kind.name.lowercase()).jsonObject.uuid("id"))
    }

    suspend fun ignore(item: Candidate) = review(item, ":ignore", buildJsonObject {
        put("candidateVersion", item.version)
    }).candidate(item.sourceId)

    suspend fun decide(item: Candidate, targetVersion: Long, choices: Map<String, Boolean>): Candidate {
        require(item.type == "FIELD_CHANGE" && item.target != null && targetVersion > 0)
        require(choices.isNotEmpty() && choices.keys == item.changes.map { it.field }.toSet())
        return review(item, "/field-decisions", buildJsonObject {
            put("candidateVersion", item.version)
            put("targetVersion", targetVersion)
            putJsonObject("decisions") {
                choices.toSortedMap().forEach { (field, accept) -> put(field, if (accept) "ACCEPT" else "REJECT") }
            }
        }).candidate(item.sourceId)
    }
}
