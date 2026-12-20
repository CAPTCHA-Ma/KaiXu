package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.SyncOutboxEntity
import com.kaixu.domain.model.workspaces.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

enum class SyncResult { COMPLETE, NEED_LOGIN, UNAVAILABLE, FORBIDDEN, REVIEW, EVENT_CONFLICT, COMPLETION_CONFLICT, REVOKED }

/** 一次挂载一个串行调度器。失败、退出、进程中止均不依赖内存来判定命令是否已发送。 */
class AccountSync internal constructor(private val local: LocalDataSources, private val db: KaiXuDatabase) {
    private val account = requireNotNull(local.context.accountId)
    private val store = SyncStore(local, db)
    private val lock = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val revision = MutableStateFlow(0L)
    private val inFlight = MutableStateFlow(setOf<String>())
    private val permissions = MutableStateFlow(mapOf<String, Pair<WorkspaceStatus, Set<String>>>())
    private val revoked = MutableStateFlow(0L)
    val revocations = revoked.asStateFlow()
    val changes = revision.asStateFlow()
    private val resources = MutableStateFlow<Map<String, ResourceScope>>(emptyMap())
    val resourceScopes = resources.asStateFlow()
    internal fun clearResourceAccess() { resources.value = emptyMap() }
    private var personalLoaded = false
    val requests = wake.receiveAsFlow()
    fun request() { wake.trySend(Unit) }

    internal val sessions = AccountSessionSync(local, db, lock, changes, inFlight, ::request, ::changed)

    private fun changed() = revision.update { it + 1 }

    private val reviews = Reviews(local, db)

    suspend fun comparisons() = local.writeTransaction { reviews.list() }

    suspend fun resolve(review: Comparison, retry: Boolean) = lock.withLock {
        local.writeTransaction { reviews.resolve(review, retry) }
        changed()
        request()
    }

    suspend fun lastRefresh() = local.writeTransaction { db.syncDao().states().maxOfOrNull { it.updatedAt } }

    internal fun visible(space: Workspace) = space.visibility == "PERSONAL" || space.id in resources.value

    internal suspend fun visibleIds() = db.workspaceDao().list(null)
        .filter { it.visibility == "PERSONAL" || it.id in resources.value }.mapTo(mutableSetOf()) { it.id }

    data class Record(val kind: String, val id: String, val title: String, val state: SyncState)

    suspend fun records() = local.writeTransaction {
        val changes = db.syncDao().outstanding().groupBy { it.entityType to it.entityId }
        val spaces = local.workspaces.listWorkspaces(null)
        val ids = spaces.mapTo(mutableSetOf()) { it.id }
        val tasks = db.taskDao().list().filter { it.workspaceId == null || it.workspaceId in ids }
        buildList {
            spaces.forEach { add(Record("工作区", it.id, it.name, it.syncState)) }
            for (row in tasks + changes.keys.filter { it.first == "TASK" }
                .mapNotNull { db.syncDao().task(it.second)?.takeIf { t -> t.deletedAt != null &&
                    (t.workspaceId == null || t.workspaceId in ids) } }) {
                val ops = changes["TASK" to row.id].orEmpty()
                add(Record("任务", row.id, (if (row.deletedAt != null) "删除 · " else "") + row.title,
                    recordState(row.syncState, ops)))
            }
        }.sortedBy { it.state == SyncState.SYNCED }
    }

    private fun recordState(saved: SyncState, work: List<SyncOutboxEntity>): SyncState = when {
        work.any { it.status == "CONFLICT" } -> SyncState.CONFLICT
        work.any { it.status == "REJECTED" } -> SyncState.FAILED
        work.any { it.operationId in inFlight.value } -> SyncState.SYNCING
        work.any { it.lastErrorCode != null } -> SyncState.FAILED
        work.isNotEmpty() -> SyncState.PENDING
        else -> saved
    }

    internal fun allowed(workspace: Workspace, action: String): Boolean {
        if (!visible(workspace)) return false
        val projected = permissions.value[workspace.id]
        if (projected?.first == workspace.status && action !in projected.second) return false
        // 离线新建、刚归档/恢复或重开时按 #41 的角色和业务状态判断。
        val owner = account == workspace.ownerUserId
        return when (action) {
            "RESTORE" -> owner && workspace.status == WorkspaceStatus.ARCHIVED
            "ARCHIVE" -> owner && workspace.status == WorkspaceStatus.ACTIVE
            "UPDATE", "CREATE_TASK" -> workspace.status == WorkspaceStatus.ACTIVE &&
                (owner || workspace.visibility == "SHARED" && workspace.kind == WorkspaceKind.PROJECT)
            else -> false
        }
    }

    internal fun present(row: Workspace, work: List<SyncOutboxEntity>): Workspace {
        val issue = work.firstOrNull { it.status in terminalErrors } ?: work.firstOrNull { it.lastErrorCode != null }
        val state = recordState(row.syncState, work)
        val actions = setOf("UPDATE", "ARCHIVE", "RESTORE", "CREATE_TASK").filterTo(mutableSetOf()) { allowed(row, it) }
        val detail = issue?.let {
            val server = it.serverRecord()
            val version = it.serverPayloadJson?.let { data -> Json.parseToJsonElement(data).jsonObject.version("version") }
            SyncIssue(it.lastErrorCode, version, server?.name, server?.description,
                it.status in terminalErrors && it.lastErrorCode != "MEMBERSHIP_REVOKED" &&
                    (it.operationType == "WORKSPACE_CREATE" ||
                        it.operationType == "WORKSPACE_UPDATE" && server?.status == WorkspaceStatus.ACTIVE),
                profile = if (server != null && it.operationType == "WORKSPACE_UPDATE") {
                    val base = it.basePayloadJson?.let { raw ->
                        Json.parseToJsonElement(raw).jsonObject.workspaceDetails(row.kind)
                    }
                    ProfileReview.compare(base, row.details, server.details)
                } else null)
        }
        return row.copy(syncState = state, allowedActions = actions, issue = detail,
            sharedWithUserId = account.takeIf {
                row.kind == WorkspaceKind.PROJECT && row.visibility == "SHARED" &&
                    row.serverVersion != null && row.ownerUserId != account
            })
    }

    private suspend fun revoke(keys: Set<String>) {
        if (keys.isEmpty()) return
        resources.update { map -> map.filterKeys { workspaceKey(it) !in keys } }
        store.revoke(keys)
        permissions.update { map -> map.filterKeys { workspaceKey(it) !in keys } }
        revoked.update { it + 1 }
        changed()
    }

    private suspend fun reconcile(remote: SyncRemote): Map<String, String> {
        val known = store.known()
        val reply = remote.scopes(known.toList())
        val scopes = mutableMapOf<String, String>()
        for (item in reply.array("scopes")) {
            val key = item.jsonObject.string("scopeKey").validKey()
            val version = item.jsonObject.string("revision")
            require(version.matches(Regex("0|[1-9][0-9]*")) && scopes.put(key, version) == null)
        }
        val lost = reply.array("revokedScopeKeys").map { it.jsonPrimitive.content.validKey() }.toSet()
        require("me" !in lost && lost.none { it in scopes })
        revoke(lost.intersect(known))
        return scopes
    }

    private fun SyncProblem.revokes(key: String) =
        status == 403 && code == "MEMBERSHIP_REVOKED" && scope == key && key != "me"

    private suspend fun recover(remote: SyncRemote, scopes: Map<String, String>): Set<String> {
        val paused = mutableSetOf<String>()
        val outstanding = store.outstanding()
        val creating = outstanding.filter { it.operationType == "WORKSPACE_CREATE" }.mapTo(mutableSetOf()) { it.scopeKey }
        for (op in outstanding.filter { it.status == "UNKNOWN" }) {
            if (op.scopeKey in paused || op.scopeKey !in scopes && op.scopeKey !in creating) continue
            inFlight.value = setOf(op.operationId)
            changed()
            try {
                val result = remote.receipt(op.operationId)
                store.result(op, result, receipt = true)
                if (result["code"]?.jsonPrimitive?.content == "MEMBERSHIP_REVOKED") paused.add(op.scopeKey)
            } catch (error: SyncProblem) {
                when {
                    error.revokes(op.scopeKey) -> {
                        revoke(setOf(op.scopeKey))
                        paused.add(op.scopeKey)
                    }
                    error.status == 404 && error.code == "OPERATION_NOT_FOUND" -> store.retry(op)
                    else -> throw error
                }
            }
        }
        inFlight.value = emptySet()
        changed()
        return paused
    }

    /** 只发本轮已获准的范围和本地新建链。终态失败会挡住依赖，独立范围仍能推进。 */
    private suspend fun submit(remote: SyncRemote, scopes: Map<String, String>, initiallyPaused: Set<String>) {
        val paused = initiallyPaused.toMutableSet()
        val outstanding = store.outstanding()
        val remaining = outstanding.mapTo(mutableSetOf()) { it.operationId }
        val creating = mutableSetOf<String>()
        val batch = mutableListOf<SyncOutboxEntity>()
        var bytes = 0
        suspend fun flush() {
            if (batch.isEmpty()) return
            store.markSending(batch)
            inFlight.value = batch.mapTo(mutableSetOf()) { it.operationId }
            changed()
            try {
                val results = remote.push(batch.map { it.envelope() }).array("results")
                require(results.size == batch.size)
                batch.zip(results).forEach { (op, result) ->
                    store.result(op, result.jsonObject)
                    if (result.jsonObject["code"]?.jsonPrimitive?.content == "MEMBERSHIP_REVOKED") {
                        paused.add(op.scopeKey)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                store.failed(batch, if ((error as? SyncProblem)?.status == 403) "FORBIDDEN" else "UNKNOWN_RESULT")
                throw error
            }
            inFlight.value = emptySet()
            changed()
            remaining.addAll(store.outstanding().map { it.operationId })
            batch.clear()
            bytes = 0
        }

        for (op in outstanding) {
            if (op.status in terminalErrors || op.status == "UNKNOWN" || op.scopeKey in paused) continue
            // 以实际 UTF-8 JSON 计数。换批后必须再核对依赖，前一批可能返回部分失败。
            val size = op.envelope().toString().encodeToByteArray().size + 1
            if (bytes + size + 17 > 1_048_576) flush()
            if (op.scopeKey in paused || op.dependencies.any { it in remaining }) continue
            if (size + 17 > 1_048_576) {
                store.deny(op, "REQUEST_TOO_LARGE")
                continue
            }
            if (op.operationType == "WORKSPACE_CREATE") creating.add(op.scopeKey)
            if (op.scopeKey !in scopes && op.scopeKey !in creating) continue
            val payload = Json.parseToJsonElement(op.payloadJson).jsonObject
            val relation = payload["courseRelation"]?.jsonObject
            if (relation?.string("action") in setOf("CLEAR", "SET") && op.scopeKey !in creating) {
                // #45 所有权可能已移交，#41 的 UPDATE 不构成改绑授权。
                val projection = remote.workspace(op.entityId).workspaceProjection()
                require(projection.row.id == op.entityId)
                if (projection.row.ownerUserId != account || "UPDATE" !in projection.actions) {
                    store.deny(op)
                    continue
                }
            }
            val course = relation?.get("courseId") ?: payload["linkedCourseId"]
            if (course != null && workspaceKey(course.jsonPrimitive.content) !in scopes &&
                workspaceKey(course.jsonPrimitive.content) !in creating) continue
            bytes += size
            batch.add(op)
            remaining.remove(op.operationId)
            if (batch.size == 100) flush()
        }
        flush()
    }

    private suspend fun download(remote: SyncRemote, initial: Map<String, String>, limit: Int, allowRetry: Boolean): SyncStore.MergeResult {
        var scopes = initial
        repeat(3) { attempt ->
            val localVersions = store.revisions()
            val failures = store.outstanding().filter { it.status in terminalErrors }
            val errors = failures.map { it.scopeKey }.toSet()
            val complete = mutableListOf<Snapshot>()
            for ((key, version) in scopes) {
                if (version == localVersions[key] && key !in errors &&
                    (key == "me" && personalLoaded ||
                        resources.value[key.removePrefix("workspace:")]?.revision == version)) continue
                try {
                    complete += remote.snapshot(account, key, version, limit)
                } catch (error: SyncProblem) {
                    when {
                        error.revokes(key) -> revoke(setOf(key))
                        error.status == 409 && error.code == "SNAPSHOT_CHANGED" && error.scope == key && attempt < 2 -> {
                            scopes = reconcile(remote)
                            return@repeat
                        }
                        else -> throw error
                    }
                }
            }
            // 只比较已确认的两个版本，避免把本地草稿当成成员改期。
            val edits = local.writeTransaction {
                complete.filter { it.space?.row?.visibility == "SHARED" }.associate { snapshot ->
                    val id = requireNotNull(snapshot.space).row.id
                    id to snapshot.tasks.mapNotNull { task ->
                        val data = snapshot.records["TASK" to task.id] ?: return@mapNotNull null
                        if (data["lastModifiedBy"] == null || data["lastModifiedBy"] == JsonNull) return@mapNotNull null
                        val actor = data.uuid("lastModifiedBy")
                        val previous = db.syncDao().task(task.id)
                        val version = requireNotNull(task.serverVersion)
                        val changedDeadline = actor != account && previous?.syncState == SyncState.SYNCED &&
                            (previous.serverVersion ?: 0) < version &&
                            (previous.deadlineDate != task.deadlineDate || previous.deadlineAt != task.deadlineAt)
                        val prior = resources.value[id]?.taskEdits?.get(task.id)
                        task.id to TaskEdit(actor, task.updatedAt, version, changedDeadline ||
                            (prior?.version == version && prior.deadlineChanged))
                    }.toMap()
                }
            }
            val merged = store.merge(complete, allowRetry)
            complete.firstOrNull { it.key == "me" }?.let {
                sessions.review(it.sessions, failures)
                personalLoaded = true
            }
            // 每次挂载（含旧全零创建者库）或断线重连都从空游标拉全。
            // 仅在 Room 连同 revision 原子提交后发布同一批次的任务名、引用及当前指针。
            val refused = failures.filter { it.operationType == "RESOURCE_DELETE" &&
                it.lastErrorCode == "RESOURCE_IN_USE" }.mapTo(mutableSetOf()) { it.entityId }
            val updated = complete.filter { it.space != null }.map {
                val view = it.resourceScope(refused)
                view.copy(taskEdits = edits[view.workspace.id].orEmpty())
            }
            resources.update { before ->
                before.filter { (id, view) -> scopes[workspaceKey(id)] == view.revision } +
                    updated.associateBy { it.workspace.id }
            }
            permissions.update { before ->
                before + complete.mapNotNull { it.space }.associate { it.row.id to (it.row.status to it.actions) }
            }
            // 未变化的个人快照也已向服务器核对过版本。
            if ("me" in scopes && complete.none { it.key == "me" }) local.writeTransaction {
                db.syncDao().advance(com.kaixu.data.datasource.local.entity.SyncScopeStateEntity("me", scopes.getValue("me")))
            }
            return merged
        }
        error("快照发生变化，请重新同步")
    }

    /** 与后台同步共用身份核验、串行锁和撤权事务。普通拒绝不抹掉用户数据。 */
    suspend fun <T> resourceRequest(
        remote: SyncRemote, workspaceId: String?, action: suspend () -> T,
    ): T = lock.withLock {
        try {
            if (remote.verify() != account) throw SyncProblem(401, "UNAUTHENTICATED")
            action()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: SyncProblem) {
            if (workspaceId != null && error.revokes(workspaceKey(workspaceId))) {
                revoke(setOf(workspaceKey(workspaceId)))
                request()
            } else if (error.status == 401 || workspaceId == null) resources.value = emptyMap()
            else if (error.status in setOf(403, 404)) resources.update { it - workspaceId }
            throw error
        } catch (error: Exception) {
            resources.value = emptyMap()
            throw error
        }
    }

    data class Inventory(val version: Long, val revision: String, val tasks: List<String>,
        val events: List<String>, val resources: List<String>, val files: List<String>)

    suspend fun inventory(remote: SyncRemote, id: String) = resourceRequest(remote, id) {
        val key = workspaceKey(id)
        check(store.outstanding().none { it.scopeKey == key }) { "请先同步所有项目修改。" }
        val revision = requireNotNull(reconcile(remote)[key])
        val snapshot = remote.snapshot(account, key, revision, 100)
        val row = requireNotNull(snapshot.space).row
        require(row.ownerUserId == account && row.visibility == "PERSONAL" &&
            row.kind == WorkspaceKind.PROJECT && row.status == WorkspaceStatus.ACTIVE)
        Inventory(requireNotNull(row.serverVersion), revision, snapshot.tasks.map { it.title },
            snapshot.events.map { (event) ->
                event.title + " · " + timestamp(event.startsAt) + " – " + timestamp(event.endsAt) +
                    (event.repeatUntil?.let { " · 重复至 $it" } ?: "") + if (event.deletedAt != null) "（取消）" else ""
            }, snapshot.resources.map { it.row.name },
            snapshot.resources.filter { it.row.kind == com.kaixu.domain.model.resources.ResourceKind.FILE }.map { it.row.id })
    }

    suspend fun refreshResources(remote: SyncRemote) = resourceRequest(remote, null) {
        download(remote, reconcile(remote), 50, allowRetry = false).eventConflict
    }

    suspend fun synchronize(remote: SyncRemote, limit: Int = 50): SyncResult = lock.withLock {
        require(limit in 1..200)
        val before = revoked.value
        try {
            if (remote.verify() != account) throw SyncProblem(401, "UNAUTHENTICATED")
            val scopes = reconcile(remote)
            val paused = recover(remote, scopes)
            store.releaseBlockedCompletions()
            submit(remote, scopes, paused)
            store.releaseBlockedCompletions()
            // 重新对账获得新建范围及写入后的 revision；批内拒绝本身绝不清库。
            val merged = download(remote, reconcile(remote), limit, allowRetry = true)
            // 仅追加一次上传和核对，避免另一台设备持续写入时陷入循环。
            var eventConflict = merged.eventConflict
            if (merged.retry) {
                submit(remote, reconcile(remote), paused)
                val final = download(remote, reconcile(remote), limit, allowRetry = false)
                eventConflict = eventConflict || final.eventConflict
            }
            when {
                revoked.value != before -> SyncResult.REVOKED
                eventConflict -> SyncResult.EVENT_CONFLICT
                store.takeCompletionReview() -> SyncResult.COMPLETION_CONFLICT
                store.outstanding().isNotEmpty() -> SyncResult.REVIEW
                resources.value.values.any { scope -> scope.records.values.any { it.deleteRejected } } -> SyncResult.REVIEW
                else -> SyncResult.COMPLETE
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: SyncProblem) {
            resources.value = emptyMap()
            when (error.status) {
                401 -> SyncResult.NEED_LOGIN
                403 -> SyncResult.FORBIDDEN
                else -> SyncResult.UNAVAILABLE
            }
        } catch (_: Exception) {
            resources.value = emptyMap()
            SyncResult.UNAVAILABLE
        } finally {
            inFlight.value = emptySet()
            changed()
        }
    }
}
