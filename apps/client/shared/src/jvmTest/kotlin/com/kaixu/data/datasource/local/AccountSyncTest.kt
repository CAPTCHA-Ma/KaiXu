package com.kaixu.data.datasource.local

import androidx.room.execSQL
import com.kaixu.app.di.AppGraph
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.local.entity.FocusSessionEntity
import com.kaixu.domain.model.scheduling.FocusSessionStatus
import com.kaixu.data.datasource.local.entity.SyncScopeStateEntity
import com.kaixu.domain.model.scheduling.EditScope
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.scheduling.FixedEventTarget
import com.kaixu.domain.usecase.scheduling.FixedEventSaveResult
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionDraft
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.scheduling.WorkSessionSaveResult
import com.kaixu.domain.model.scheduling.toEditDraft
import com.kaixu.domain.repository.SessionField
import com.kaixu.domain.repository.SessionVersion
import com.kaixu.domain.usecase.scheduling.TaskEstimateChange
import com.kaixu.domain.model.tasks.FutureSessionPolicy
import com.kaixu.domain.model.tasks.TaskDraft
import com.kaixu.domain.model.tasks.TaskDetails
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.TaskStep
import com.kaixu.domain.model.tasks.toDraft
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineWindow
import androidx.room.useWriterConnection
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.sync.*
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.workspaces.*
import com.kaixu.domain.model.workspaces.WorkspaceKind.*
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import kotlin.test.*

class AccountSyncTest {
    private val root = Files.createTempDirectory("kaixu-sync").toFile()
    private val file = root.resolve("account.db")
    private val account = "01a26820-7e58-7abd-b8b1-495641163c7f"
    private val other = "1b83b7ef-c61e-4104-8c72-2ee97627f509"
    private var db = openDesktopDatabase(file)
    private var local = LocalDataSources(db, SpaceContext.account(account, 1))
    private val spaces get() = local.workspaces
    private val sync get() = requireNotNull(local.sync)
    private val dao get() = db.syncDao()
    private val remote = FakeRemote()
    private val project = fixture("private-project").jsonObject
    private val id = project.string("id")
    private val key = workspaceKey(id)

    @Test fun resourceLinksProtectDeletesAndRejectedDeleteRecoversBeforeNextPull() = runBlocking {
        val resourceId = "89cd143a-0426-41ce-8dc5-1ab31eebd733"
        val taskId = "c3471936-83fd-4b9a-b1ce-bfaa3e060e96"
        var linked = true
        fun snapshot(revision: String): JsonObject {
            val task = project.with(
                "id" to JsonPrimitive(taskId), "workspaceId" to JsonPrimitive(id),
                "title" to JsonPrimitive("答辩"), "priority" to JsonPrimitive("MEDIUM"),
                "status" to JsonPrimitive("TODO"), "deadlineDate" to JsonNull, "deadlineAt" to JsonNull,
            )
            val resource = project.with(
                "id" to JsonPrimitive(resourceId), "workspaceId" to JsonPrimitive(id),
                "createdBy" to JsonPrimitive(other), "currentAttachmentId" to JsonNull,
                "kind" to JsonPrimitive("TEXT"), "url" to JsonNull, "textContent" to JsonPrimitive("正文"),
                "linkedTaskIds" to buildJsonArray { if (linked) add(taskId) },
            )
            return page(key, revision, project).with("items" to buildJsonArray {
                addJsonObject { put("entityType", "WORKSPACE"); put("record", project) }
                addJsonObject { put("entityType", "TASK"); put("record", task) }
                addJsonObject { put("entityType", "RESOURCE"); put("record", resource) }
            })
        }
        suspend fun refresh(version: String, expected: SyncResult = SyncResult.COMPLETE) {
            remote.scopes = mapOf(key to version)
            remote.pull = { _, revision, _, _ -> snapshot(revision) }
            assertEquals(expected, sync.synchronize(remote))
        }
        suspend fun delete() {
            val row = assertNotNull(local.resources.findResourceById(resourceId))
            local.resources.deleteResource(resourceId, row.localRevision)
        }

        refresh("1")
        assertEquals(listOf("答辩"), local.resources.linkedTaskTitles(resourceId))
        assertFailsWith<IllegalStateException> { delete() }
        assertTrue(dao.outstanding().isEmpty())
        linked = false
        refresh("2")
        delete()
        assertNull(local.resources.findResourceById(resourceId))
        // 另一成员在删除提交前重新关联，随后下载中断。
        linked = true
        remote.reply = { listOf(failure(it.single(), "REJECTED", "RESOURCE_IN_USE")
            .with("linkedTaskIds" to buildJsonArray { add(taskId) })) }
        remote.pull = { _, _, _, _ -> throw IOException("interrupted") }
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote))
        reopen()
        assertNull(local.resources.findResourceById(resourceId)) // 重新联网授权前隐藏共享资料。
        assertNull(assertNotNull(dao.resource(resourceId)).deletedAt)
        assertTrue(local.resources.linkedTaskTitles(resourceId).isEmpty())
        assertTrue(local.resources.linkedResourceIds(taskId).isEmpty())
        refresh("3", SyncResult.REVIEW)
        assertTrue(sync.resourceScopes.value.getValue(id).records.getValue(resourceId).deleteRejected)
        assertEquals("正文", local.resources.findResourceById(resourceId)?.textContent)
        assertEquals(setOf(resourceId), local.resources.linkedResourceIds(taskId))
        assertFailsWith<IllegalStateException> { delete() }
        linked = false
        refresh("4")
        delete()
        assertEquals("RESOURCE_DELETE", dao.outstanding().single().operationType)
    }

    @Test fun sharedTaskSnapshotRefreshesStepsAndMemberEditsOnlyChangedFields() = runBlocking {
        val taskId = "c3471936-83fd-4b9a-b1ce-bfaa3e060e96"
        suspend fun refresh(version: Int) {
            val stages = buildJsonArray {
                addJsonObject {
                    put("name", "校对")
                    put("id", other)
                    put("estimatedMinutes", 20)
                    put("status", "IN_PROGRESS")
                    putJsonArray("steps") {
                        addJsonObject { put("id", id); put("text", "确认名单"); put("done", version == 2) }
                    }
                }
            }
            val task = project.with(
                "id" to JsonPrimitive(taskId), "workspaceId" to JsonPrimitive(id),
                "title" to JsonPrimitive("归档"), "priority" to JsonPrimitive("MEDIUM"),
                "deadlineDate" to JsonNull, "deadlineAt" to JsonNull,
                "status" to JsonPrimitive("TODO"), "version" to JsonPrimitive(version),
                "assigneeUserId" to JsonPrimitive(account), "stages" to stages,
            )
            remote.scopes = mapOf(key to version.toString())
            remote.pull = { _, revision, _, _ ->
                page(key, revision, project).with("items" to buildJsonArray {
                    addJsonObject { put("entityType", "WORKSPACE"); put("record", project) }
                    addJsonObject { put("entityType", "TASK"); put("record", task) }
                })
            }
            assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        }
        refresh(1)
        assertFalse(assertNotNull(local.tasks.findTaskById(taskId)).stages.single().steps.single().done)
        refresh(2)
        val cases = AppGraph(local).taskUseCases
        val detail = assertNotNull(cases.getDetail(taskId))
        assertTrue(detail.canEdit)
        assertTrue(detail.task.stages.single().steps.single().done)
        assertEquals(account, detail.task.assigneeUserId)
        cases.updateFromDraft(taskId, detail.task.toDraft().copy(blockedNote = "缺少附件"),
            expectedOriginal = detail.task)
        val op = dao.outstanding().single()
        assertEquals(2L, op.baseVersion)
        assertEquals(setOf("blockedNote"), op.envelope().getValue("payload").jsonObject.keys)
    }

    @Test fun taskDetailsSurviveRestartAndExplicitClearing() = runBlocking<Unit> {
        val tasks = AppGraph(local).taskUseCases
        val task = tasks.createFromDraft(TaskDraft("复核"))
        val stage = TaskStage(other, "审阅", 25, TaskStatus.IN_PROGRESS, listOf(TaskStep(id, "核对附件", true)))
        val draft = task.toDraft().copy(details = TaskDetails(account, listOf(stage)))
        tasks.updateFromDraft(task.id, draft, expectedOriginal = task)
        val pending = dao.outstanding().last { it.entityType == "TASK" }.envelope()["payload"]!!.jsonObject
        assertEquals(account, pending["assigneeUserId"]!!.jsonPrimitive.content)
        assertEquals("审阅", pending["stages"]!!.jsonArray.single().jsonObject["name"]!!.jsonPrimitive.content)
        reopen()
        val restored = assertNotNull(local.tasks.findTaskById(task.id))
        assertEquals(listOf(stage), restored.stages)
        assertEquals(account, restored.assigneeUserId)
        val updated = AppGraph(local).taskUseCases
        updated.updateFromDraft(task.id, restored.toDraft().copy(details = TaskDetails(null, emptyList())))
        val cleared = assertNotNull(local.tasks.findTaskById(task.id))
        assertNull(cleared.assigneeUserId)
        assertTrue(cleared.stages.isEmpty())
        assertFailsWith<IllegalArgumentException> {
            updated.updateFromDraft(task.id, draft.copy(details = TaskDetails(account, listOf(stage.copy(name = "冲突")))),
                expectedOriginal = restored)
        }
    }

    @Test fun accountPlannerQueuesEstimateAndKeepsSessionsPrivate() = runBlocking {
        val graph = AppGraph(local)
        val workspace = spaces.createWorkspace(PROJECT, "课程项目")
        val task = graph.taskUseCases.createFromDraft(TaskDraft("准备答辩", workspaceId = workspace.id))
        val plans = graph.workSessionUseCases
        val start = 1_900_000_000_000L
        val draft = WorkSessionDraft(task.id, start, start + 30 * 60_000L)
        val change = TaskEstimateChange(task.id, null, 45)
        assertTrue(plans.suggestSlots(task.id, start).canEditEstimate)
        plans.saveEstimate(change)
        assertEquals(45, local.tasks.findTaskById(task.id)?.estimatedMinutes)
        val result = plans.create(listOf(draft))
        val session = assertIs<WorkSessionSaveResult.Saved>(result).sessions.single()
        val edit = session.toEditDraft().copy(note = "练习演示")
        assertIs<WorkSessionSaveResult.Saved>(plans.update(session.id, edit, session))
        reopen()
        assertEquals(edit.note, local.workSessions.findWorkSessionById(session.id)?.note)
        val rows = dao.outstanding()
        assertEquals(listOf("TASK_UPDATE", "WORK_SESSION_CREATE", "WORK_SESSION_UPDATE"),
            rows.takeLast(3).map { it.operationType })
        assertTrue(rows.takeLast(2).all { it.scopeKey == "me" })
        assertEquals(listOf(rows[2].operationId), rows[3].dependencies)
        assertTrue(rows.filter { it.scopeKey != "me" }.none { "练习演示" in it.payloadJson })
    }

    @Test fun privateLifecycleQueuesLockCompletionAndRemovalAcrossRestart() = runBlocking {
        val graph = AppGraph(local)
        val task = local.tasks.createTask("论文复核")
        val plans = graph.workSessionUseCases
        val start = 1_900_000_000_000L
        val drafts = (0L..1L).map {
            WorkSessionDraft(task.id, start + it * 3600000, start + it * 3600000 + 1800000)
        }
        val (first, second) = assertIs<WorkSessionSaveResult.Saved>(plans.create(drafts)).sessions
        val locked = assertIs<WorkSessionSaveResult.Saved>(
            plans.update(first.id, first.toEditDraft().copy(isLocked = true), first)
        ).session
        plans.changeStatus(locked.id, WorkSessionStatus.COMPLETED, locked)
        plans.changeStatus(second.id, WorkSessionStatus.CANCELLED, second)
        assertTrue(plans.delete(second.id))
        reopen()
        val actions = dao.outstanding().filter { it.entityType == "WORK_SESSION" }
        assertTrue(actions.all { it.scopeKey == "me" })
        assertEquals(6, actions.size)
        assertEquals("true", Json.parseToJsonElement(actions[2].payloadJson).jsonObject["isLocked"].toString())
        assertEquals("COMPLETE", Json.parseToJsonElement(actions[3].payloadJson).jsonObject.string("action"))
        assertEquals("WORK_SESSION_DELETE", actions[4].operationType)
        assertEquals("REMOVE", Json.parseToJsonElement(actions[5].payloadJson).jsonObject.string("action"))
        assertTrue(actions[4].operationId in actions[5].dependencies)
        assertEquals(WorkSessionStatus.COMPLETED, local.workSessions.findWorkSessionById(first.id)?.status)
        assertNull(local.workSessions.findWorkSessionById(second.id))
    }

    @Test fun sessionQueueFailureRollsBackEntireBatchAndStaleLockWrites() = runBlocking {
        val plans = AppGraph(local).workSessionUseCases
        val task = local.tasks.createTask("离线安排")
        val first = WorkSessionDraft(task.id, 1900000000000, 1900000900000)
        val second = WorkSessionDraft(task.id, 1900001000000, 1900001900000)
        db.useWriterConnection { it.execSQL(
            """CREATE TRIGGER reject_second BEFORE INSERT ON sync_outbox
               WHEN NEW.entity_type='WORK_SESSION' AND
               (SELECT COUNT(*) FROM sync_outbox WHERE entity_type='WORK_SESSION')=1
               BEGIN SELECT RAISE(ABORT,'outbox'); END"""
        ) }
        assertFails { plans.create(listOf(first, second)) }
        assertTrue(plans.listByTask(task.id).isEmpty())
        assertTrue(dao.outstanding().none { it.entityType == "WORK_SESSION" })
        val session = assertIs<WorkSessionSaveResult.Saved>(plans.create(listOf(first))).session
        assertFails { plans.setLocked(session, true) }
        assertEquals(session, plans.findById(session.id))
        db.useWriterConnection { it.execSQL("DROP TRIGGER reject_second") }
        plans.setLocked(session, true)
        assertFailsWith<IllegalArgumentException> { plans.setLocked(session, false) }
        assertEquals(2, dao.sessionChanges(session.id).size)
    }

    @Test fun unknownPrivateEditRecoversOnceAndCompletionInterruptsRunningTimer() = runBlocking {
        val task = local.tasks.createTask("复核")
        val row = local.workSessions.createWorkSession(WorkSession(
            id, task.id, 1900000000000, 1900000900000, account, focusTargetSeconds = 500
        ))
        val store = SyncStore(local, db)
        val initial = dao.outstanding()
        store.markSending(initial)
        initial.forEach { store.result(it, applied(it.envelope())) }
        val focus = FocusSessionEntity(workSessionId = id, startedAt = 100, ownerUserId = account)
        db.focusSessionDao().insert(focus)
        val edit = row.copy(note = "第一次")
        assertTrue(local.workSessions.updateWorkSession(edit))
        val op = dao.sessionChanges(id).single()
        store.markSending(listOf(op))
        store.failed(listOf(op), "UNKNOWN_RESULT")
        assertEquals(SyncState.FAILED, sync.sessions.observe(id).first().state)
        assertTrue(local.workSessions.updateWorkSession(edit.copy(note = "第二次")))
        reopen()
        val recovered = SyncStore(local, db)
        repeat(2) { recovered.result(op, applied(op.envelope()), receipt = true) }
        assertEquals(SyncState.PENDING, sync.sessions.observe(id).first().state)
        val next = dao.sessionChanges(id).single()
        assertEquals(2L, next.baseVersion)
        recovered.markSending(listOf(next))
        recovered.result(next, applied(next.envelope()))
        assertEquals(SyncState.SYNCED, sync.sessions.observe(id).first().state)
        val server = requireNotNull(dao.session(id)).copy(status = WorkSessionStatus.COMPLETED,
            serverVersion = 4, focusTargetSeconds = null)
        recovered.merge(listOf(Snapshot("me", "4", null, listOf(requireNotNull(dao.task(task.id))),
            sessions = listOf(SessionProjection(server, null)))))
        assertEquals(FocusSessionStatus.INTERRUPTED, db.focusSessionDao().findById(focus.id)?.status)
        assertEquals(500L, local.workSessions.findWorkSessionById(id)?.focusTargetSeconds)
        assertTrue(dao.sessionChanges(id).isEmpty())
    }

    @Test fun disjointEditsRebaseAfterRestartAndPushOnlyLocalFields() = runBlocking {
        remote.pull = { k, v, _, _ ->
            val row = project.with("id" to JsonPrimitive(other), "workspaceId" to JsonNull,
                "title" to JsonPrimitive(if (v == "3") "本机新版" else "原始"),
                "priority" to JsonPrimitive(if (v == "1") "MEDIUM" else "HIGH"),
                "status" to JsonPrimitive("TODO"), "version" to JsonPrimitive(v.toLong()),
                "deadlineDate" to JsonNull, "deadlineAt" to JsonNull)
            page(k, v, project).with("items" to buildJsonArray {
                addJsonObject { put("entityType", "TASK"); put("record", row) }
            })
        }
        remote.scopes = mapOf("me" to "1")
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        val task = local.tasks.listTasks().single()
        local.tasks.updateTask(task.copy(title = "本机草稿"))
        local.tasks.updateTask(local.tasks.listTasks().single().copy(title = "本机新版"))
        reopen()
        remote.scopes = mapOf("me" to "2")
        remote.reply = { ops ->
            if (ops.size == 2) listOf(failure(ops.first(), "CONFLICT", "VERSION_CONFLICT"),
                failure(ops.last(), "SKIPPED", "DEPENDENCY_UNSATISFIED"))
            else {
                val retry = ops.single()
                assertEquals(2L, retry.getValue("baseVersion").jsonPrimitive.long)
                assertEquals(buildJsonObject { put("title", "本机新版") }, retry.getValue("payload"))
                assertTrue(remote.sent.first().none { it["operationId"] == retry["operationId"] })
                remote.scopes = mapOf("me" to "3")
                listOf(applied(retry))
            }
        }
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        assertEquals(2, remote.sent.size)
        assertTrue(dao.outstanding().isEmpty())
        assertEquals("HIGH", local.tasks.listTasks().single().priority.name)
        assertEquals("本机新版", local.tasks.listTasks().single().title)
    }

    @Test fun singleEventUsesServerTitleAndOfflineTimeInRetry() = runBlocking {
        val start = 1800000000000L
        remote.pull = { k, v, _, _ ->
            val time = if (v == "3") start + 60000 else start
            val event = project.with("id" to JsonPrimitive(other), "ownerUserId" to JsonPrimitive(account),
                "workspaceId" to JsonNull, "title" to JsonPrimitive(if (v == "1") "原始" else "远端会议"),
                "reminderOffsetMinutes" to JsonNull, "startsAt" to JsonPrimitive(timestamp(time)),
                "endsAt" to JsonPrimitive(timestamp(start + 3600000)), "version" to JsonPrimitive(v.toLong()))
            page(k, v, project).with("items" to buildJsonArray {
                addJsonObject { put("entityType", "FIXED_EVENT"); put("record", event) }
            })
        }
        remote.scopes = mapOf("me" to "1")
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        val event = local.fixedEvents.listEvents().single()
        assertTrue(local.fixedEvents.updateEvent(event.copy(startsAt = start + 60000)))
        remote.scopes = mapOf("me" to "2")
        remote.reply = { ops ->
            val op = ops.single()
            if (remote.sent.size == 1) listOf(failure(op, "CONFLICT", "VERSION_CONFLICT"))
            else {
                val payload = op.getValue("payload").jsonObject
                assertEquals("远端会议", payload.string("title"))
                assertEquals(timestamp(start + 60000), payload.string("startsAt"))
                remote.scopes = mapOf("me" to "3")
                listOf(applied(op))
            }
        }
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        assertEquals(2, remote.sent.size)
        assertTrue(dao.outstanding().isEmpty())
    }

    @Test fun threeWayMergeProtectsDeadlineAndTimeRangeAndAcceptsIdenticalValues() {
        val initial = com.kaixu.data.datasource.local.entity.TaskEntity(title = "原始", description = "说明")
        val draft = initial.copy(title = "相同", description = null)
        val remote = initial.copy(title = "相同", estimatedMinutes = 45)
        val combined = requireNotNull(mergeTask(initial.baseline(), draft, remote))
        assertNull(combined.description)
        assertEquals(45, combined.estimatedMinutes)
        assertNull(mergeTask(initial.baseline(), draft, remote.copy(title = "不同")))
        assertNull(mergeTask(initial.baseline(), draft.copy(deadlineDate = "2026-12-20"), remote.copy(deadlineAt = 5000)))
        val event = com.kaixu.data.datasource.local.entity.FixedEventEntity(title = "课程", startsAt = 2000, endsAt = 5000)
        val moved = event.copy(startsAt = 3000)
        assertNull(mergeEvent(event.eventFields(), moved, event.copy(endsAt = 6000)))
        val merged = requireNotNull(mergeEvent(event.eventFields(), moved, event.copy(title = "新标题")))
        assertEquals("新标题", merged.title)
        assertEquals(3000L, merged.startsAt)
    }

    private fun fixture(name: String) = Json.parseToJsonElement(
        requireNotNull(javaClass.getResource("/workspace-sync/$name.json")).readText()
    )

    @AfterTest fun close() {
        runBlocking { local.close() }
        assertTrue(root.deleteRecursively())
    }

    private suspend fun reopen() {
        local.close()
        db = openDesktopDatabase(file)
        local = LocalDataSources(db, SpaceContext.account(account, 2))
    }

    private fun JsonObject.with(vararg pairs: Pair<String, JsonElement>) = JsonObject(this + pairs)
    private fun applied(op: JsonObject) = buildJsonObject {
        put("operationId", op.getValue("operationId"))
        put("entityId", op.getValue("entityId"))
        put("status", "APPLIED")
        put("entityVersion", (op["baseVersion"]?.jsonPrimitive?.long ?: 0) + 1)
    }

    private fun failure(op: JsonObject, status: String, code: String) = buildJsonObject {
        put("operationId", op.getValue("operationId"))
        put("status", status)
        put("code", code)
    }

    private fun page(key: String, version: String, record: JsonObject) = buildJsonObject {
        put("scopeKey", key)
        put("revision", version)
        put("complete", true)
        put("nextCursor", JsonNull)
        putJsonArray("items") {
            addJsonObject { put("entityType", "WORKSPACE"); put("record", record) }
        }
    }

    private inner class FakeRemote : SyncRemote {
        var user = account
        var scopes = mapOf<String, String>()
        var lost = listOf<String>()
        var record: JsonObject? = null
        val calls = mutableListOf<String>()
        val sent = mutableListOf<List<JsonObject>>()
        var check: () -> Unit = {}
        var receipt: suspend (String) -> JsonObject = { throw SyncProblem(404, "OPERATION_NOT_FOUND") }
        var reply: suspend (List<JsonObject>) -> List<JsonObject> = { it.map(::applied) }
        var pull: suspend (String, String, Int, String?) -> JsonObject = { k, v, _, _ -> page(k, v, requireNotNull(record)) }

        override suspend fun verify(): String { calls += "verify"; return user }
        override suspend fun scopes(known: List<String>): JsonObject {
            calls += "scopes"
            check()
            return buildJsonObject {
                putJsonArray("scopes") {
                    scopes.forEach { (k, v) -> addJsonObject { put("scopeKey", k); put("revision", v) } }
                }
                put("revokedScopeKeys", JsonArray(lost.map(::JsonPrimitive)))
            }
        }
        override suspend fun receipt(operationId: String): JsonObject {
            calls += "receipt"
            return receipt.invoke(operationId)
        }
        override suspend fun workspace(id: String) = requireNotNull(record)
        override suspend fun push(operations: List<JsonObject>): JsonObject {
            calls += "push"
            sent += operations
            return buildJsonObject { put("results", JsonArray(reply(operations))) }
        }
        override suspend fun pull(key: String, revision: String, limit: Int, cursor: String?): JsonObject {
            calls += "pull"
            return pull.invoke(key, revision, limit, cursor)
        }
    }

    @Test fun restoredLegacyResourcesRequireCompleteSameRevisionPages() = runBlocking {
        val resourceId = "58b0931f-31e6-4941-bc92-c7fd81de0eb1"
        val attachment = "e6d2638a-d9f9-4b1e-b450-2ac3ee3d2d30"
        val legacy = "00000000-0000-0000-0000-000000000000"
        seed()
        dao.merge(com.kaixu.data.datasource.local.entity.ResourceEntity(resourceId, id, createdBy = legacy,
            name = "旧资料", kind = com.kaixu.domain.model.resources.ResourceKind.FILE,
            serverVersion = 1, syncState = SyncState.SYNCED))
        reopen()
        assertNull(local.resources.findResourceById(resourceId))
        var interrupted = true
        val cursors = mutableListOf<String?>()
        remote.pull = { scope, revision, _, cursor ->
            cursors += cursor
            val page = page(scope, revision, project)
            if (cursor == null) page.with("nextCursor" to JsonPrimitive("page-2"), "complete" to JsonPrimitive(false))
            else page.with("revision" to JsonPrimitive(if (interrupted) "2" else revision),
                "items" to buildJsonArray {
                    addJsonObject {
                        put("entityType", "RESOURCE")
                        putJsonObject("record") {
                            put("id", resourceId)
                            put("workspaceId", id)
                            put("createdBy", other)
                            put("kind", "ATTACHMENT")
                            put("name", "课程文档")
                            for (field in listOf("description", "url", "textContent")) put(field, JsonNull)
                            put("currentAttachmentId", attachment)
                            putJsonArray("linkedTaskIds") { add(other) } // 当前快照无权读取的任务
                            put("createdAt", project.getValue("createdAt"))
                            put("updatedAt", project.getValue("updatedAt"))
                            put("version", 1)
                        }
                    }
                })
        }
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote, 1))
        assertEquals(legacy, dao.resource(resourceId)?.createdBy)
        assertTrue(sync.resourceScopes.value.isEmpty())
        interrupted = false
        repeat(2) { assertEquals(SyncResult.COMPLETE, sync.synchronize(remote, 1)) }
        assertEquals(listOf(null, "page-2", null, "page-2"), cursors)
        val record = sync.resourceScopes.value.getValue(id).records.getValue(resourceId)
        assertEquals(attachment, record.currentAttachmentId)
        assertEquals(other, record.resource.createdBy)
        assertTrue(record.linkedTaskIds.isEmpty())
        assertEquals(other, dao.resource(resourceId)?.createdBy)
        remote.lost = listOf(key)
        remote.scopes = emptyMap()
        assertEquals(SyncResult.REVOKED, sync.synchronize(remote))
        assertTrue(sync.resourceScopes.value.isEmpty())
        assertNull(dao.resource(resourceId))
    }

    private suspend fun seed(record: JsonObject = project) {
        remote.record = record
        remote.scopes = mapOf(key to "1")
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        remote.calls.clear()
    }

    @Test fun offlineChainSurvivesReopenAndUsesOriginalIdsInOrder() = runBlocking {
        val c = spaces.createWorkspace(COURSE, "课程")
        val p = spaces.createWorkspace(PROJECT, "项目", "说明", c.id)
        assertTrue(spaces.updateWorkspace(p.id, "改名", null, c.id))
        assertTrue(spaces.archiveWorkspace(p.id))
        assertTrue(spaces.restoreWorkspace(p.id))
        val task = local.tasks.createTask(Task(title = "提交", workspaceId = p.id, estimatedMinutes = 80, sourceExcerpt = "私有"))
        val ops = dao.outstanding()
        assertEquals(listOf(null, null, 1L, 2L, 3L, null), ops.map { it.baseVersion })
        assertEquals(listOf(1L, 1L, 2L, 3L, 4L, 1L), ops.map { it.localRevision })
        ops.zipWithNext().forEach { (a, b) -> assertEquals(listOf(a.operationId), b.dependencies) }
        assertEquals(c.id, ops[1].envelope()["payload"]!!.jsonObject.string("linkedCourseId"))
        assertEquals(JsonNull, ops[2].envelope()["payload"]!!.jsonObject["description"])
        assertEquals(setOf("priority", "workspaceId", "title", "estimatedMinutes"), ops.last().envelope()["payload"]!!.jsonObject.keys)
        reopen()
        assertEquals(ops, dao.outstanding())
        assertEquals(c.id, spaces.findWorkspaceById(p.id)?.linkedCourseId)
        assertEquals(SyncState.PENDING, spaces.findWorkspaceById(p.id)?.syncState)
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        assertEquals(ops.map { it.envelope() }, remote.sent.single())
        assertEquals(4L, spaces.findWorkspaceById(p.id)?.serverVersion)
        assertEquals(SyncState.SYNCED, dao.task(task.id)?.syncState)
        assertTrue(dao.outstanding().isEmpty())
    }

    @Test fun outboxAbortRollsBackEditAndCreation() = runBlocking {
        val c = spaces.createWorkspace(COURSE, "甲")
        val p = spaces.createWorkspace(PROJECT, "原名")
        val pending = dao.outstanding()
        db.useWriterConnection { it.execSQL(
            "CREATE TRIGGER abort_command BEFORE INSERT ON sync_outbox BEGIN SELECT RAISE(ABORT,'test'); END"
        ) }
        assertFails { spaces.updateWorkspace(p.id, "新名", "草稿", c.id) }
        assertFails { spaces.createWorkspace(COURSE, "乙") }
        assertFails { spaces.archiveWorkspace(p.id) }
        assertFails { local.tasks.createTask(Task(title = "未提交", workspaceId = p.id)) }
        assertEquals(pending, dao.outstanding())
        assertEquals(2, spaces.listWorkspaces().size)
        assertEquals("原名", spaces.findWorkspaceById(p.id)?.name)
        assertNull(spaces.findWorkspaceById(p.id)?.linkedCourseId)
        assertTrue(local.tasks.listTasks().isEmpty())
    }

    @Test fun unknownCommitCheckedBeforeReplayAndOldReceiptDoesNotConfirmLaterEdit() = runBlocking {
        seed(project.with("visibility" to JsonPrimitive("PERSONAL"), "ownerUserId" to JsonPrimitive(account)))
        spaces.updateWorkspace(id, "第一次", "初始说明", null)
        val first = dao.outstanding().single()
        remote.reply = { throw IOException() }
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote))
        assertEquals("UNKNOWN", dao.operation(first.operationId)?.status)
        spaces.updateWorkspace(id, "第二次", "本地", null)
        reopen()
        remote.calls.clear()
        remote.receipt = { assertEquals(first.operationId, it); applied(first.envelope()) }
        remote.reply = { ops ->
            assertEquals("第二次", spaces.findWorkspaceById(id)?.name)
            assertEquals(SyncState.SYNCING, spaces.findWorkspaceById(id)?.syncState)
            assertEquals(2L, spaces.findWorkspaceById(id)?.serverVersion)
            assertEquals(listOf(first.operationId), ops.single().array("dependsOn").map { it.jsonPrimitive.content })
            throw IOException()
        }
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote))
        assertEquals(listOf("verify", "scopes", "receipt", "push"), remote.calls)
        val second = remote.sent.last()
        remote.receipt = { throw SyncProblem(404, "OPERATION_NOT_FOUND") }
        remote.reply = { it.map(::applied) }
        remote.record = project.with("version" to JsonPrimitive(3), "name" to JsonPrimitive("第二次"))
        remote.scopes = mapOf(key to "3")
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        assertEquals(second, remote.sent.last())
        assertEquals(SyncState.SYNCED, spaces.findWorkspaceById(id)?.syncState)
    }

    @Test fun privateOwnerCanClearAndSetButMemberOnlyKeepsAndLongNameIsOmitted() = runBlocking {
        val long = "𠀀".repeat(120)
        seed(project.with("name" to JsonPrimitive(long)))
        val member = requireNotNull(spaces.findWorkspaceById(id))
        assertEquals(long, member.name)
        assertEquals(CourseRelationState.PRIVATE, member.courseRelationState)
        assertNull(member.linkedCourseId)
        val course = spaces.createWorkspace(COURSE, "可用")
        assertFails { spaces.editWorkspace(member, long, null, RelationAction.CLEAR, null) }
        assertFails { spaces.editWorkspace(member, long, null, RelationAction.SET, course.id) }
        assertFalse(spaces.archiveWorkspace(id))
        assertTrue(spaces.editWorkspace(member, long, null, RelationAction.KEEP, null))
        val payload = Json.parseToJsonElement(dao.outstanding().last().payloadJson).jsonObject
        assertEquals(setOf("description", "courseRelation"), payload.keys)
        assertEquals(JsonNull, payload["description"])
        assertEquals("KEEP", payload.getValue("courseRelation").jsonObject.string("action"))
        assertEquals(CourseRelationState.PRIVATE, db.workspaceDao().findById(id)?.courseRelationState)
        remote.record = project.with("ownerUserId" to JsonPrimitive(account), "version" to JsonPrimitive(2))
        remote.scopes = mapOf(key to "2")
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        val owner = requireNotNull(spaces.findWorkspaceById(id))
        assertTrue(spaces.editWorkspace(owner, owner.name, owner.description, RelationAction.CLEAR, null))
        assertEquals(CourseRelationState.NONE, db.workspaceDao().findById(id)?.courseRelationState)
        val clear = dao.outstanding().single().envelope().getValue("payload").jsonObject
        assertEquals(setOf("courseRelation"), clear.keys)
        assertEquals("CLEAR", clear.getValue("courseRelation").jsonObject.string("action"))
        val cleared = requireNotNull(spaces.findWorkspaceById(id))
        assertTrue(spaces.editWorkspace(cleared, cleared.name, null, RelationAction.SET, course.id))
        assertEquals(course.id, db.workspaceDao().findById(id)?.linkedCourseId)
        assertEquals(course.id, dao.outstanding().last().envelope().getValue("payload").jsonObject
            .getValue("courseRelation").jsonObject.string("courseId"))
        assertFails { spaces.createWorkspace(COURSE, "名".repeat(101)) }
        Unit
    }

    @Test fun mixedResultsBlockOnlyDependentsAndAllowExplicitCorrection() = runBlocking {
        seed()
        spaces.updateWorkspace(id, "本地", null, null)
        spaces.updateWorkspace(id, "本地新版", null, null)
        val c = spaces.createWorkspace(COURSE, "成功")
        val p = spaces.createWorkspace(PROJECT, "需重试")
        remote.reply = {
            listOf(failure(it[0], "CONFLICT", "VERSION_CONFLICT").with("currentVersion" to JsonPrimitive(2)),
                failure(it[1], "SKIPPED", "DEPENDENCY_UNSATISFIED"), applied(it[2]),
                failure(it[3], "RETRYABLE", "TEMPORARY_FAILURE"))
        }
        remote.record = project.with("version" to JsonPrimitive(2), "name" to JsonPrimitive("远端"))
        remote.scopes = mapOf(key to "2")
        assertEquals(SyncResult.REVIEW, sync.synchronize(remote))
        val row = requireNotNull(spaces.findWorkspaceById(id))
        assertEquals(SyncState.CONFLICT, row.syncState)
        assertEquals("本地新版", row.name)
        assertEquals("远端", row.issue?.serverName)
        assertEquals(2L, row.issue?.version)
        assertEquals(SyncState.SYNCED, spaces.findWorkspaceById(c.id)?.syncState)
        assertEquals(SyncState.FAILED, spaces.findWorkspaceById(p.id)?.syncState)
        val retry = remote.sent.single().last()
        remote.reply = { it.map(::applied) }
        assertEquals(SyncResult.REVIEW, sync.synchronize(remote))
        assertEquals(listOf(retry), remote.sent.last())
        assertTrue(spaces.editWorkspace(row, "人工修正", null, RelationAction.KEEP, null, correct = true))
        assertEquals(2L, dao.outstanding().single().baseVersion)
        assertNotEquals(remote.sent.first().first().string("operationId"), dao.outstanding().single().operationId)
    }

    @Test fun sharingInventoryUsesAllPagesOfOneServerRevision() = runBlocking {
        val own = project.with("visibility" to JsonPrimitive("PERSONAL"), "ownerUserId" to JsonPrimitive(account))
        remote.scopes = mapOf(key to "18")
        remote.pull = { k, v, _, cursor ->
            if (cursor == null) page(k, v, own).with("complete" to JsonPrimitive(false), "nextCursor" to JsonPrimitive("next"))
            else page(k, v, own).with("items" to buildJsonArray {
                addJsonObject {
                    put("entityType", "TASK")
                    put("record", project.with("id" to JsonPrimitive(other), "workspaceId" to JsonPrimitive(id),
                        "title" to JsonPrimitive("任务"), "priority" to JsonPrimitive("MEDIUM"),
                        "status" to JsonPrimitive("TODO"), "deadlineDate" to JsonNull, "deadlineAt" to JsonNull))
                }
                addJsonObject {
                    put("entityType", "FIXED_EVENT")
                    put("record", project.with("id" to JsonPrimitive(account), "workspaceId" to JsonPrimitive(id),
                        "title" to JsonPrimitive("演示"), "startsAt" to JsonPrimitive(timestamp(1800000000000L)),
                        "endsAt" to JsonPrimitive(timestamp(1800003600000L))))
                }
                addJsonObject {
                    put("entityType", "RESOURCE")
                    put("record", project.with("id" to JsonPrimitive("89cd143a-0426-41ce-8dc5-1ab31eebd733"),
                        "workspaceId" to JsonPrimitive(id), "name" to JsonPrimitive("资料"),
                        "createdBy" to JsonPrimitive(account), "currentAttachmentId" to JsonNull,
                        "kind" to JsonPrimitive("TEXT"), "url" to JsonNull, "textContent" to JsonPrimitive("正文"),
                        "linkedTaskIds" to buildJsonArray {}))
                }
            })
        }
        val preview = sync.inventory(remote, id)
        assertEquals("18", preview.revision)
        assertEquals(listOf("任务"), preview.tasks)
        assertTrue(preview.events.single().contains("演示"))
        assertEquals(listOf("资料"), preview.resources)
        assertTrue(remote.sent.isEmpty())
    }

    @Test fun sharedCalendarConflictAndDeadlineRefreshRespectMembership() = runBlocking {
        val eventId = "c3471936-83fd-4b9a-b1ce-bfaa3e060e96"
        val start = 1800000000000L
        remote.pull = { k, v, _, _ ->
            val task = project.with("id" to JsonPrimitive(other), "workspaceId" to JsonPrimitive(id),
                "title" to JsonPrimitive("汇报"), "priority" to JsonPrimitive("MEDIUM"),
                "status" to JsonPrimitive("TODO"), "version" to JsonPrimitive(v.toLong()),
                "lastModifiedBy" to JsonPrimitive(other), "deadlineDate" to JsonPrimitive("2027-01-0$v"),
                "deadlineAt" to JsonNull)
            val event = project.with("id" to JsonPrimitive(eventId), "workspaceId" to JsonPrimitive(id),
                "title" to JsonPrimitive("会议$v"), "startsAt" to JsonPrimitive(timestamp(start)),
                "endsAt" to JsonPrimitive(timestamp(start + 3600000)), "version" to JsonPrimitive(v.toLong()))
            page(k, v, project).with("items" to buildJsonArray {
                addJsonObject { put("entityType", "WORKSPACE"); put("record", project) }
                addJsonObject { put("entityType", "TASK"); put("record", task) }
                addJsonObject { put("entityType", "FIXED_EVENT"); put("record", event) }
            })
        }
        seed()
        val events = AppGraph(local).fixedEventUseCases
        assertEquals("会议1", events.workspaceOccurrences(id, start, start + 3600000).single().title)
        val target = FixedEventTarget.SingleOrSeries(eventId)
        val draft = FixedEventDraft("本机会议", start, start + 3600000, workspaceId = id)
        assertIs<FixedEventSaveResult.Saved>(events.update(target, draft))
        remote.reply = { listOf(failure(it.single(), "CONFLICT", "VERSION_CONFLICT")) }
        remote.scopes = mapOf(key to "2")
        assertEquals(SyncResult.REVIEW, sync.synchronize(remote))
        val change = sync.resourceScopes.value.getValue(id).taskEdits.getValue(other)
        assertTrue(change.deadlineChanged && change.actor == other)
        val review = sync.comparisons().single()
        assertTrue("本机会议" in review.localText && "会议2" in review.serverText)
        sync.resolve(review, true)
        assertEquals(2L, dao.outstanding().single().baseVersion)
        remote.lost = listOf(key)
        remote.scopes = emptyMap()
        assertEquals(SyncResult.REVOKED, sync.synchronize(remote))
        assertNull(events.findById(eventId))
        assertTrue(dao.outstanding().isEmpty())
        assertTrue(sync.resourceScopes.value.isEmpty())
    }

    @Test fun independentTaskLifecycleDoesNotReviveAfterLateReceipt() = runBlocking {
        val task = local.tasks.createTask("独立任务")
        val store = SyncStore(local, db)
        val first = dao.outstanding().single()
        store.markSending(listOf(first))
        val estimated = task.copy(estimatedMinutes = 35)
        local.tasks.updateTask(estimated)
        local.tasks.updateTask(estimated.copy(status = com.kaixu.domain.model.tasks.TaskStatus.COMPLETED, completedAt = 1800000000000L))
        local.tasks.updateTask(estimated)
        local.tasks.deleteTaskById(task.id)
        reopen()
        val resumed = SyncStore(local, db)
        resumed.result(first, applied(first.envelope()), receipt = true)
        assertNull(local.tasks.findTaskById(task.id))
        assertEquals(SyncState.PENDING, dao.task(task.id)?.syncState)
        val pending = dao.outstanding()
        assertEquals(listOf("TASK_UPDATE", "TASK_COMPLETE", "TASK_REOPEN", "TASK_DELETE"), pending.map { it.operationType })
        assertEquals(listOf(1L, 2L, 3L, 4L), pending.map { it.baseVersion })
        assertTrue(pending.all { it.scopeKey == "me" })
        resumed.markSending(pending)
        pending.forEach { resumed.result(it, applied(it.envelope())) }
        assertNull(local.tasks.findTaskById(task.id))
        assertEquals(SyncState.SYNCED, dao.task(task.id)?.syncState)
    }

    @Test fun offlineTaskAndConcurrentServerTaskMergeOnceAcrossRestart() = runBlocking {
        val mine = local.tasks.createTask("手机离线新增")
        reopen()
        assertEquals(mine.id, local.tasks.listTasks().single().id)
        remote.scopes = mapOf("me" to "1")
        remote.reply = { ops ->
            val op = ops.single()
            assertEquals(mine.id, op.string("entityId"))
            assertEquals("TASK_CREATE", op.string("type"))
            remote.scopes = mapOf("me" to "2")
            listOf(applied(op))
        }
        remote.pull = { k, v, _, _ ->
            val records = mapOf(other to "桌面同时新增", mine.id to mine.title)
            page(k, v, project).with("items" to buildJsonArray {
                for ((taskId, title) in records) {
                    val task = project.with(
                        "id" to JsonPrimitive(taskId), "workspaceId" to JsonNull,
                        "title" to JsonPrimitive(title), "priority" to JsonPrimitive("MEDIUM"),
                        "status" to JsonPrimitive("TODO"), "version" to JsonPrimitive(1),
                        "deadlineDate" to JsonNull, "deadlineAt" to JsonNull,
                    )
                    addJsonObject { put("entityType", "TASK"); put("record", task) }
                }
            })
        }
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        reopen()
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        assertEquals(1, remote.sent.size)
        assertTrue(dao.outstanding().isEmpty())
        assertEquals(mapOf(other to "桌面同时新增", mine.id to mine.title),
            local.tasks.listTasks().associate { it.id to it.title })
    }

    @Test fun taskConflictRetainsDraftAndRequiresFreshConsent() = runBlocking {
        remote.pull = { k, v, _, _ ->
            val task = project.with("id" to JsonPrimitive(other), "workspaceId" to JsonNull,
                "title" to JsonPrimitive("远端$v"), "priority" to JsonPrimitive("MEDIUM"),
                "status" to JsonPrimitive("TODO"), "version" to JsonPrimitive(v.toLong()),
                "deadlineDate" to JsonNull, "deadlineAt" to JsonNull)
            page(k, v, project).with("items" to buildJsonArray {
                addJsonObject { put("entityType", "TASK"); put("record", task) }
            })
        }
        remote.scopes = mapOf("me" to "1")
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        val task = local.tasks.listTasks().single()
        local.tasks.updateTask(task.copy(title = "草稿"))
        local.tasks.updateTask(task.copy(title = "最终输入", estimatedMinutes = 25))
        remote.reply = { ops -> ops.mapIndexed { i, op ->
            if (i == 0) failure(op, "CONFLICT", "VERSION_CONFLICT")
            else failure(op, "SKIPPED", "DEPENDENCY_UNSATISFIED")
        } }
        remote.scopes = mapOf("me" to "2")
        assertEquals(SyncResult.REVIEW, sync.synchronize(remote))
        val first = sync.comparisons().single()
        assertTrue("最终输入" in first.localText && "远端2" in first.serverText)
        reopen()
        remote.scopes = mapOf("me" to "3")
        assertEquals(SyncResult.REVIEW, sync.synchronize(remote))
        assertFails { sync.resolve(first, true) }
        sync.resolve(sync.comparisons().single(), true)
        assertEquals(3L, dao.outstanding().single().baseVersion)
        assertEquals(25, local.tasks.listTasks().single().estimatedMinutes)
        remote.scopes = mapOf("me" to "4")
        assertEquals(SyncResult.REVIEW, sync.synchronize(remote))
        sync.resolve(sync.comparisons().single(), false)
        assertEquals("远端4", local.tasks.listTasks().single().title)
        assertTrue(dao.outstanding().isEmpty())
    }

    @Test fun offlineRestartHidesSharedRowsAndKeepsPersonalPendingInput() = runBlocking {
        seed()
        val shared = local.tasks.createTask(Task(title = "成员任务", workspaceId = id))
        val mine = local.tasks.createTask("私人草稿")
        reopen()
        assertNotNull(sync.lastRefresh())
        assertNull(spaces.findWorkspaceById(id))
        assertNull(local.tasks.findTaskById(shared.id))
        assertEquals(mine, local.tasks.listTasks().single())
        assertEquals(SyncState.PENDING, sync.records().single().state)
    }

    @Test fun noPurgeOnTimeoutAuthFailureForbiddenMissingDirectoryOrBatchRevocation() = runBlocking {
        seed()
        spaces.updateWorkspace(id, "草稿", null, null)
        val op = dao.outstanding().single()
        for (error in listOf(IOException(), java.net.SocketTimeoutException(), SyncProblem(401, "UNAUTHENTICATED"),
            SyncProblem(503, "TEMPORARY_FAILURE"), SyncProblem(403, "FORBIDDEN"), SyncProblem(404, "NOT_FOUND"))) {
            remote.check = { throw error }
            assertNotEquals(SyncResult.COMPLETE, sync.synchronize(remote))
            assertEquals(op, dao.outstanding().single())
        }
        remote.check = {}
        remote.scopes = emptyMap()
        assertEquals(SyncResult.REVIEW, sync.synchronize(remote))
        assertTrue(remote.sent.isEmpty())
        remote.scopes = mapOf(key to "1")
        remote.reply = { listOf(failure(it.single(), "REJECTED", "MEMBERSHIP_REVOKED").with("scopeKey" to JsonPrimitive(key))) }
        assertEquals(SyncResult.REVIEW, sync.synchronize(remote))
        assertEquals("草稿", spaces.findWorkspaceById(id)?.name)
        assertEquals(op.payloadJson, dao.outstanding().single().payloadJson)
        assertTrue(remote.calls.lastIndexOf("scopes") > remote.calls.lastIndexOf("push"))
        remote.lost = listOf(key)
        remote.scopes = emptyMap()
        remote.user = other
        assertEquals(SyncResult.NEED_LOGIN, sync.synchronize(remote))
        assertNull(spaces.findWorkspaceById(id))
        assertNotNull(db.workspaceDao().findById(id))
        remote.user = account
        assertEquals(SyncResult.REVOKED, sync.synchronize(remote))
        assertNull(spaces.findWorkspaceById(id))
        assertTrue(dao.outstanding().isEmpty())
        assertTrue(dao.states().isEmpty())
    }

    @Test fun ordinaryForbiddenWithoutScopeAndItemRejectionRetainAccessibleRecordAndCommand() = runBlocking {
        seed()
        spaces.updateWorkspace(id, "表单修改", "说明", null)
        val op = dao.outstanding().single()
        remote.reply = { throw SyncProblem(403, "FORBIDDEN") }
        assertEquals(SyncResult.FORBIDDEN, sync.synchronize(remote))
        remote.reply = { listOf(failure(it.single(), "REJECTED", "FORBIDDEN")) }
        assertEquals(SyncResult.REVIEW, sync.synchronize(remote))
        assertEquals(SyncState.FAILED, spaces.findWorkspaceById(id)?.syncState)
        assertEquals("说明", spaces.findWorkspaceById(id)?.description)
        assertEquals(op.payloadJson, dao.operation(op.operationId)?.payloadJson)
        assertEquals("FORBIDDEN", dao.operation(op.operationId)?.lastErrorCode)
        assertEquals(1L, spaces.findWorkspaceById(id)?.serverVersion)
    }

    @Test fun revocationStopsHiddenSessionCreatesAndDeletesBeforeUpload() = runBlocking<Unit> {
        seed()
        val task = local.tasks.createTask(Task(title = "项目排期", workspaceId = id))
        val session = local.workSessions.createWorkSession(
            WorkSession(other, task.id, 1900000000000, 1900000900000, account, note = "不可上传")
        )
        assertTrue(local.workSessions.deleteWorkSessionById(session.id))
        assertEquals(2, dao.sessionChanges(session.id).size)
        remote.scopes = emptyMap()
        remote.lost = listOf(key)
        assertEquals(SyncResult.REVOKED, sync.synchronize(remote))
        assertTrue(remote.sent.isEmpty())
        assertTrue(dao.sessionChanges(session.id).isEmpty())
        assertNull(dao.session(session.id)?.taskId)
        assertNotNull(dao.session(session.id)?.deletedAt)
    }

    @Test fun onlyMatchingRevocationOnReceiptPurgesScopeBeforeOtherPushes() = runBlocking {
        seed()
        spaces.updateWorkspace(id, "未知结果", null, null)
        remote.reply = { throw IOException() }
        sync.synchronize(remote)
        val c = spaces.createWorkspace(COURSE, "本人保留")
        remote.receipt = { throw SyncProblem(403, "MEMBERSHIP_REVOKED", workspaceKey(other)) }
        assertEquals(SyncResult.FORBIDDEN, sync.synchronize(remote))
        assertNull(spaces.findWorkspaceById(id))
        assertNotNull(db.workspaceDao().findById(id))
        remote.receipt = {
            remote.scopes = emptyMap()
            throw SyncProblem(403, "MEMBERSHIP_REVOKED", key)
        }
        remote.reply = { assertNull(db.workspaceDao().findById(id)); it.map(::applied) }
        assertEquals(SyncResult.REVOKED, sync.synchronize(remote))
        assertEquals(SyncState.SYNCED, spaces.findWorkspaceById(c.id)?.syncState)
        assertTrue(dao.outstanding().isEmpty())
    }

    @Test fun offlineEventCancellationUsesOneExplicitOverrideAndAtomicSplitRollsBackOnQueueFailure() = runBlocking {
        val zone = LocalZone.of("Asia/Shanghai")
        val start = zone.atLocalDateTimeMillis("2027-01-04", 9 * 3_600_000L)
        val course = spaces.createWorkspace(COURSE, "示例课程")
        val events = AppGraph(local).fixedEventUseCases
        val draft = FixedEventDraft("研讨", start, start + 3_600_000L, workspaceId = course.id,
            repeatWeekdays = setOf(1), repeatUntil = "2027-02-01", reminderOffsetMinutes = 15)
        val series = assertIs<FixedEventSaveResult.Saved>(events.create(draft, zone = zone)).event
        val target = FixedEventTarget.Occurrence(series.id, "2027-01-11")
        assertFailsWith<IllegalArgumentException> {
            events.update(target, draft.copy(workspaceId = null), zone = zone)
        }
        assertTrue(events.delete(target, zone = zone))
        val pending = dao.outstanding()
        assertEquals(3, pending.size)
        val cancel = pending.last()
        assertEquals("FIXED_EVENT_CREATE", cancel.operationType)
        assertContains(cancel.dependencies, pending[1].operationId)
        val fields = Json.parseToJsonElement(cancel.payloadJson).jsonObject
        assertEquals(course.id, fields.string("workspaceId"))
        assertEquals(series.id, fields.string("seriesId"))
        assertEquals("2027-01-11", fields.string("originalDate"))
        assertEquals(1L, fields.version("seriesVersion"))
        assertEquals(JsonPrimitive(true), fields["isCancelled"])
        assertEquals(JsonPrimitive(true), fields["isOverride"])
        val before = dao.scopedEvents(course.id)
        db.useWriterConnection { it.execSQL(
            "CREATE TRIGGER fail_event BEFORE INSERT ON sync_outbox BEGIN SELECT RAISE(ABORT,'test'); END"
        ) }
        val split = zone.atLocalDateTimeMillis("2027-01-18", 10 * 3_600_000L)
        assertFailsWith<androidx.sqlite.SQLiteException> {
            events.update(FixedEventTarget.Occurrence(series.id, "2027-01-18"),
                draft.copy(startsAt = split, endsAt = split + 3_600_000L), EditScope.THIS_AND_FUTURE, zone = zone)
        }
        assertEquals(before, dao.scopedEvents(course.id))
        assertEquals(pending, dao.outstanding())
        reopen()
        assertNull(AppGraph(local).fixedEventUseCases.getDetail(target, zone))
    }

    @Test fun reopenReloadsUnchangedPersonalRevisionUntilCompleteThenSkipsRepeatDownload() = runBlocking {
        val starts = mutableListOf<String?>()
        remote.scopes = mapOf("me" to "17")
        remote.pull = { key, revision, _, cursor ->
            starts += cursor
            if (starts.size == 2) throw IOException("interrupted first refresh")
            buildJsonObject {
                put("scopeKey", key)
                put("revision", revision)
                put("items", JsonArray(emptyList()))
                put("complete", cursor != null)
                put("nextCursor", if (cursor == null) JsonPrimitive("p2") else JsonNull)
            }
        }
        // 原库只有旧读取器完成的范围版本，即使服务端版本未变也不能沿用。
        dao.advance(SyncScopeStateEntity("me", "17"))
        reopen()
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote))
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        assertEquals(listOf(null, "p2", null, "p2"), starts)
    }

    private suspend fun sessionConflict(): Pair<WorkSession, SessionVersion> {
        val task = local.tasks.createTask("整理访谈")
        val slot = WorkSession(other, task.id, 1900000000000, 1900003600000, account, focusTargetSeconds = 900)
        local.workSessions.createWorkSession(slot)
        val store = SyncStore(local, db)
        val initial = dao.outstanding()
        store.markSending(initial)
        initial.forEach { store.result(it, applied(it.envelope())) }
        val peer = requireNotNull(dao.session(slot.id)).copy(serverVersion = 2L, isLocked = true,
            startsAt = slot.startsAt + 7200000, endsAt = slot.endsAt + 7200000,
            note = "另一端", focusTargetSeconds = null)
        val draft = slot.copy(note = "逐字稿已校对")
        check(local.workSessions.updateWorkSession(draft))
        val op = dao.sessionChanges(slot.id).single()
        store.markSending(listOf(op))
        store.result(op, failure(op.envelope(), "CONFLICT", "VERSION_CONFLICT"))
        sync.sessions.review(listOf(SessionProjection(peer, null)), dao.sessionChanges(slot.id))
        return draft to requireNotNull(sync.sessions.observe(slot.id).first().remote)
    }

    @Test fun combinePrivateNoteWithPeerTimeAndLockSurvivesRestart() = runBlocking {
        val (draft, peer) = sessionConflict()
        val saved = assertIs<WorkSessionSaveResult.Saved>(
            sync.sessions.resolve(draft, peer, setOf(SessionField.NOTE))
        ).session
        assertEquals(peer.session.copy(note = draft.note, focusTargetSeconds = 900), saved)
        val pending = dao.sessionChanges(draft.id).single()
        assertEquals(2L, pending.baseVersion)
        assertEquals("WORK_SESSION_UPDATE", pending.operationType)
        assertEquals(buildJsonObject { put("note", draft.note) }, Json.parseToJsonElement(pending.payloadJson))
        assertEquals("me", pending.scopeKey)
        assertTrue(pending.dependencies.isEmpty())
        assertFailsWith<IllegalArgumentException> { sync.sessions.resolve(draft, peer, setOf(SessionField.NOTE)) }
        reopen()
        assertEquals(saved, local.workSessions.findWorkSessionById(draft.id))
        assertEquals(pending, dao.sessionChanges(draft.id).single())
        assertEquals(SyncState.PENDING, sync.sessions.observe(draft.id).first().state)
    }

    @Test fun conflictResolutionRechecksOverlapsBeforeReplacingQueue() = runBlocking {
        val (draft, peer) = sessionConflict()
        val pending = dao.sessionChanges(draft.id)
        val keep = setOf(SessionField.TIME)
        suspend fun overlap(id: String) = local.workSessions.createWorkSession(
            WorkSession(id, draft.taskId, draft.startsAt, draft.endsAt, account))
        overlap(id)
        val review = assertIs<WorkSessionSaveResult.NeedsConfirmation>(
            sync.sessions.resolve(draft, peer, keep)).confirmation
        assertEquals(1, review.conflicts.size)
        overlap(java.util.UUID.randomUUID().toString())
        val changed = assertIs<WorkSessionSaveResult.NeedsConfirmation>(
            sync.sessions.resolve(draft, peer, keep, review)).confirmation
        assertEquals(2, changed.conflicts.size)
        assertEquals(pending, dao.sessionChanges(draft.id))
        assertEquals(draft, local.workSessions.findWorkSessionById(draft.id))
        val saved = assertIs<WorkSessionSaveResult.Saved>(
            sync.sessions.resolve(draft, peer, keep, changed)).session
        assertTrue(saved.overlapConfirmed && saved.isLocked)
        assertEquals(peer.session.note, saved.note)
        assertEquals(draft.startsAt, saved.startsAt)
    }

    @Test fun conflictResolutionBindsDeadlineAndKeepsOriginalTask() = runBlocking {
        val (draft, peer) = sessionConflict()
        val task = requireNotNull(dao.task(requireNotNull(draft.taskId)))
        val pending = dao.sessionChanges(draft.id)
        val deadline = draft.endsAt - 60_000
        dao.merge(task.copy(deadlineAt = deadline))
        val keep = setOf(SessionField.TIME, SessionField.NOTE)
        val warning = assertIs<WorkSessionSaveResult.NeedsConfirmation>(
            sync.sessions.resolve(draft, peer, keep)).confirmation
        assertEquals(draft.id, warning.deadlineWarnings.single().sessionId)
        assertEquals(pending, dao.sessionChanges(draft.id))
        assertEquals(draft, local.workSessions.findWorkSessionById(draft.id))
        val next = deadline - 60_000
        dao.merge(task.copy(deadlineAt = next))
        val updated = assertIs<WorkSessionSaveResult.NeedsConfirmation>(
            sync.sessions.resolve(draft, peer, keep, warning)).confirmation
        assertIs<WorkSessionSaveResult.Saved>(sync.sessions.resolve(draft, peer, keep, updated))
        assertEquals(next, dao.task(task.id)?.deadlineAt)
    }

    @Test fun conflictResolutionCannotReviveAnEndedSessionOrUseAnotherOwnersVersion() = runBlocking {
        val (draft, peer) = sessionConflict()
        val pending = dao.sessionChanges(draft.id)
        val row = requireNotNull(dao.session(draft.id)).copy(serverVersion = peer.version + 1)
        for (ended in listOf(row.copy(status = WorkSessionStatus.CANCELLED),
            row.copy(status = WorkSessionStatus.COMPLETED), row.copy(deletedAt = draft.startsAt),
            row.copy(taskId = null, detachedAt = draft.startsAt, detachReason = "TASK_UNAVAILABLE"))) {
            sync.sessions.review(listOf(SessionProjection(ended, null)), pending)
            val review = requireNotNull(sync.sessions.observe(draft.id).first().remote)
            assertFalse(review.canCombine(draft))
            assertFailsWith<IllegalArgumentException> {
                sync.sessions.resolve(draft, review, setOf(SessionField.LOCK))
            }
        }
        sync.sessions.review(listOf(SessionProjection(row.copy(ownerUserId = id), null)), pending)
        assertNull(sync.sessions.observe(draft.id).first().remote)
        assertFailsWith<IllegalArgumentException> { sync.sessions.resolve(draft, peer, setOf(SessionField.NOTE)) }
        assertEquals(draft, local.workSessions.findWorkSessionById(draft.id))
        assertEquals(pending, dao.sessionChanges(draft.id))
    }

    @Test fun conflictResolutionRejectsStaleInputAndRollsBackFailedEnqueue() = runBlocking {
        val (draft, peer) = sessionConflict()
        val pending = dao.sessionChanges(draft.id)
        val keep = setOf(SessionField.NOTE)
        assertFailsWith<IllegalArgumentException> { sync.sessions.resolve(draft, peer.copy(version = 1), keep) }
        assertFailsWith<IllegalArgumentException> { sync.sessions.resolve(draft.copy(note = null), peer, keep) }
        db.useWriterConnection { it.execSQL(
            """CREATE TRIGGER reject_resolution BEFORE INSERT ON sync_outbox
               WHEN NEW.operation_type='WORK_SESSION_UPDATE' BEGIN SELECT RAISE(ABORT,'abort'); END"""
        ) }
        assertFails { sync.sessions.resolve(draft, peer, keep) }
        assertEquals(draft, local.workSessions.findWorkSessionById(draft.id))
        assertEquals(pending, dao.sessionChanges(draft.id))
        assertEquals(peer, sync.sessions.observe(draft.id).first().remote)
    }

    @Test fun fixedPagesKeepCursorAndRollbackIncompleteOrChangedSnapshot() = runBlocking {
        val pages = fixture("pages").jsonArray.map { it.jsonObject }
        val k = pages.first().string("scopeKey")
        val revision = pages.first().string("revision")
        val token = pages.first().string("nextCursor")
        remote.scopes = mapOf(k to revision)
        remote.pull = { scope, rev, limit, cursor ->
            assertEquals(k, scope)
            assertEquals(revision, rev)
            assertEquals(1, limit)
            if (cursor == null) pages.first() else { assertEquals(token, cursor); throw IOException() }
        }
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote, 1))
        assertTrue(dao.states().isEmpty())
        assertTrue(spaces.listWorkspaces().isEmpty())
        val pending = spaces.createWorkspace(COURSE, "待上传")
        remote.reply = { listOf(failure(it.single(), "RETRYABLE", "TEMPORARY_FAILURE")) }
        var changed = true
        remote.pull = { _, _, _, cursor ->
            if (cursor == null) pages.first() else {
                assertEquals(token, cursor)
                if (changed) {
                    changed = false
                    throw SyncProblem(409, "SNAPSHOT_CHANGED", k)
                }
                pages.last()
            }
        }
        assertEquals(SyncResult.REVIEW, sync.synchronize(remote, 1))
        assertEquals(listOf("pull", "pull", "scopes", "pull", "pull"), remote.calls.takeLast(5))
        assertEquals(revision, dao.states().single().revision)
        assertEquals("分页任务", local.tasks.listTasks().single().title)
        assertEquals("待上传", spaces.findWorkspaceById(pending.id)?.name)
        remote.scopes = mapOf(k to "3")
        remote.pull = { _, _, _, _ -> throw SyncProblem(403, "MEMBERSHIP_REVOKED", k) }
        assertEquals(SyncResult.REVOKED, sync.synchronize(remote, 1))
        assertTrue(local.tasks.listTasks().isEmpty())
        assertEquals(pending.id, spaces.listWorkspaces().single().id)
    }
    @Test fun correctedRejectedCourseRebuildsOnlyBlockedDependenciesWithNewIds() = runBlocking {
        val graph = AppGraph(local)
        val useCases = requireNotNull(graph.workspaceUseCases)
        val course = useCases.create(COURSE, "重名")
        val p = useCases.create(PROJECT, "项目", courseId = course.id)
        graph.taskUseCases.createFromDraft(TaskDraft("任务", workspaceId = p.id))
        remote.reply = { batch -> batch.mapIndexed { index, op ->
            if (index == 0) failure(op, "REJECTED", "WORKSPACE_NAME_CONFLICT")
            else failure(op, "SKIPPED", "DEPENDENCY_UNSATISFIED")
        } }
        assertEquals(SyncResult.REVIEW, sync.synchronize(remote))
        val failed = dao.outstanding()
        val original = useCases.directory().single { it.id == course.id }
        useCases.edit(original, "新名称", null, correct = true)
        val retry = dao.outstanding()
        assertEquals(failed.map { it.entityId }, retry.map { it.entityId })
        assertTrue(retry.none { op -> failed.any { it.operationId == op.operationId } })
        retry.zipWithNext().forEach { (a, b) -> assertEquals(listOf(a.operationId), b.dependencies) }
        for (op in failed) {
            assertEquals(op.copy(status = "SUPERSEDED"), dao.operation(op.operationId))
        }
        reopen()
        remote.reply = { it.map(::applied) }
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        assertEquals(retry.map { it.envelope() }, remote.sent.last())
    }

    @Test fun concurrentEditorsAndRetriesCommitOnlyOncePerRevision() = runBlocking {
        val graph = AppGraph(local)
        val cases = requireNotNull(graph.workspaceUseCases)
        val p = cases.create(PROJECT, "原名")
        val writes = (1..8).map { n ->
            async(Dispatchers.Default) { runCatching { cases.edit(p, "版本$n", null) } }
        }.awaitAll()
        val saved = writes.single { it.isSuccess }.getOrThrow()
        assertEquals(2L, saved.localRevision)
        assertEquals(2L, graph.localRevision.version.value)
        assertEquals(2, dao.outstanding().size)
        assertEquals(saved, cases.edit(saved, saved.name, null))
        assertEquals(2, dao.outstanding().size)
        val first = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        remote.reply = { ops -> first.complete(Unit); release.await(); ops.map(::applied) }
        val a = async { sync.synchronize(remote) }
        withTimeout(10000) { first.await() }
        val b = async { sync.synchronize(remote) }
        release.complete(Unit)
        assertEquals(listOf(SyncResult.COMPLETE, SyncResult.COMPLETE), awaitAll(a, b))
        assertEquals(1, remote.sent.size)
        assertEquals(2, remote.sent.single().size)
        assertEquals(saved.name, cases.directory().single().name)
    }

    @Test fun unknownLocalChainWithoutAnyRemoteScopeRetriesIdenticalEnvelopesAfterReopen() = runBlocking {
        val c = spaces.createWorkspace(COURSE, "离线")
        val p = spaces.createWorkspace(PROJECT, "关联", linkedCourseId = c.id)
        assertTrue(spaces.updateWorkspace(p.id, "编辑", null, c.id))
        remote.reply = { throw IOException() }
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote))
        reopen()
        remote.reply = { it.map(::applied) }
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        assertEquals(3, remote.calls.count { it == "receipt" })
        assertEquals(remote.sent.first(), remote.sent.last())
    }

    @Test fun completionQueuesOneReviewedCommandAfterPrivateChangesAndSurvivesRestart() = runBlocking {
        val task = local.tasks.createTask("完成项目")
        val plans = AppGraph(local).taskUseCases
        val slot = WorkSession(other, task.id, 1900000000000, 1900003600000, account, note = "仅自己可见")
        local.workSessions.createWorkSession(slot)
        local.workSessions.updateWorkSession(slot.copy(isLocked = true))
        val pending = dao.outstanding()
        plans.complete(task.id, nowMillis = slot.startsAt - 1, policy = FutureSessionPolicy.CANCEL_FUTURE)
        reopen()
        val op = dao.outstanding().drop(pending.size).single()
        assertEquals("TASK_COMPLETE", op.operationType)
        assertTrue(pending.last().operationId in op.dependencies)
        val payload = Json.parseToJsonElement(op.payloadJson).jsonObject
        assertEquals("CANCEL_FUTURE", payload.string("sessionPolicy"))
        assertEquals(2, payload.getValue("reviewedSessions").jsonObject.getValue(slot.id).jsonPrimitive.int)
        assertFalse("仅自己可见" in op.payloadJson)
        assertEquals(WorkSessionStatus.CANCELLED, local.workSessions.findWorkSessionById(slot.id)?.status)
        remote.scopes = mapOf("me" to "1")
        remote.pull = { _, _, _, _ -> throw IOException("回执后断网") }
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote))
        assertTrue(dao.outstanding().isEmpty())
        assertEquals(3L, dao.session(slot.id)?.serverVersion)
        assertEquals(SyncState.SYNCED, dao.session(slot.id)?.syncState)
        AppGraph(local).taskUseCases.reopen(task.id)
        assertEquals(WorkSessionStatus.CANCELLED, local.workSessions.findWorkSessionById(slot.id)?.status)
    }

    @Test fun missedCompletionReceiptRecoversOnceAfterRestart() = runBlocking {
        val task = local.tasks.createTask("回执恢复")
        val slot = WorkSession(other, task.id, 1900000000000, 1900003600000, account)
        local.workSessions.createWorkSession(slot)
        remote.scopes = mapOf("me" to "1")
        remote.pull = { _, _, _, _ -> throw IOException() }
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote))
        AppGraph(local).taskUseCases.complete(task.id, slot.startsAt - 1, FutureSessionPolicy.CANCEL_FUTURE)
        remote.reply = { throw IOException() }
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote))
        val sent = remote.sent.last().single()
        reopen()
        remote.receipt = { id ->
            assertEquals(sent.string("operationId"), id)
            applied(sent)
        }
        val pushes = remote.sent.size
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote))
        assertEquals(pushes, remote.sent.size)
        assertTrue(dao.outstanding().isEmpty())
        assertEquals(2L, dao.session(slot.id)?.serverVersion)
        assertEquals(WorkSessionStatus.CANCELLED, dao.session(slot.id)?.status)
    }

    @Test fun staleSessionEditReleasesBlockedCompletionWithoutLosingDraft() = runBlocking {
        val task = local.tasks.createTask("改期后完成")
        val slot = WorkSession(other, task.id, 1900000000000, 1900003600000, account)
        local.workSessions.createWorkSession(slot)
        remote.scopes = mapOf("me" to "1")
        remote.pull = { _, _, _, _ -> throw IOException() }
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote))
        val draft = slot.copy(note = "本人离线修改")
        local.workSessions.updateWorkSession(draft)
        AppGraph(local).taskUseCases.complete(task.id, slot.startsAt - 1, FutureSessionPolicy.CANCEL_FUTURE)
        remote.reply = { ops ->
            listOf(failure(ops.first(), "CONFLICT", "VERSION_CONFLICT"),
                failure(ops.last(), "SKIPPED", "DEPENDENCY_UNSATISFIED"))
        }
        assertEquals(SyncResult.UNAVAILABLE, sync.synchronize(remote))
        reopen()
        assertEquals(TaskStatus.TODO, local.tasks.findTaskById(task.id)?.status)
        assertEquals(draft, local.workSessions.findWorkSessionById(slot.id))
        assertEquals("WORK_SESSION_UPDATE", dao.outstanding().single().operationType)
        assertEquals(SyncState.CONFLICT, dao.session(slot.id)?.syncState)
    }

    @Test fun failedCompletionInsertRollsBackTaskAndSession() = runBlocking {
        val task = local.tasks.createTask("待确认")
        val slot = WorkSession(other, task.id, 1900000000000, 1900003600000, account)
        local.workSessions.createWorkSession(slot)
        val pending = dao.outstanding()
        db.useWriterConnection { it.execSQL(
            """CREATE TRIGGER reject_complete BEFORE INSERT ON sync_outbox
               WHEN NEW.operation_type='TASK_COMPLETE' BEGIN SELECT RAISE(ABORT,'abort'); END"""
        ) }
        assertFails { AppGraph(local).taskUseCases.complete(task.id, slot.startsAt - 1, FutureSessionPolicy.CANCEL_FUTURE) }
        assertEquals(TaskStatus.TODO, local.tasks.findTaskById(task.id)?.status)
        assertEquals(slot, local.workSessions.findWorkSessionById(slot.id))
        assertEquals(pending, dao.outstanding())
    }

    @Test fun personalRemainingSurvivesRestartWithoutDoubleCountingHistoryOrChangingTask() = runBlocking {
        seed()
        val graph = AppGraph(local)
        val task = graph.taskUseCases.createFromDraft(TaskDraft("访谈汇总", workspaceId = id, estimatedMinutes = 180))
        val plans = graph.workSessionUseCases
        val now = 1_900_000_000_000L
        val done = WorkSession(other, task.id, now - 3_600_000, now, account)
        local.workSessions.createWorkSession(done)
        plans.changeStatus(done.id, WorkSessionStatus.COMPLETED, done)
        local.workSessions.createWorkSession(WorkSession("held", task.id, now, now + 1_800_000, account))
        assertEquals(90, plans.suggestSlots(task.id, now).durationMinutes)
        plans.savePersonalEstimate(task, 90)
        assertFailsWith<IllegalArgumentException> { plans.savePersonalEstimate(task, 50) }
        assertEquals(180, dao.task(task.id)?.estimatedMinutes)
        assertEquals("me", dao.outstanding().single { it.entityType == "TASK_USER_STATE" }.scopeKey)
        assertFalse(dao.outstanding().single { it.entityType == "TASK" }.payloadJson.contains("remainingMinutes"))
        reopen()
        val restored = AppGraph(local).workSessionUseCases
        assertNull(local.tasks.findTaskById(task.id))
        assertFailsWith<IllegalArgumentException> { restored.suggestSlots(task.id, now) }
        sync.refreshResources(remote)
        val data = restored.suggestSlots(task.id, now)
        assertEquals(60, data.durationMinutes)
        assertEquals(90, data.workload(emptyList()).requiredMinutes)
        assertEquals(60L, data.workload(emptyList()).completedMinutes)
        restored.savePersonalEstimate(data.task, 0)
        val zero = restored.suggestSlots(task.id, now)
        assertTrue(zero.slots.isEmpty())
        assertEquals(180, zero.workload().estimateMinutes)
        assertEquals(0, zero.workload().planningTarget)
        assertEquals(0, zero.workload(emptyList()).remainingMinutes)
        assertEquals(30L, zero.workload(emptyList()).excessMinutes)
        restored.savePersonalEstimate(zero.task, null)
        assertEquals(90, restored.suggestSlots(task.id, now).durationMinutes)
        assertEquals(2, restored.listByTask(task.id).size)
        remote.lost = listOf(key)
        remote.scopes = emptyMap()
        assertEquals(SyncResult.REVOKED, sync.synchronize(remote))
        assertNull(dao.estimate(account, task.id))
        assertTrue(dao.outstanding().isEmpty())
    }

    @Test fun memberEditsSharedTaskPlansPrivatelyAndLosesAccessOnRevocation() = runBlocking {
        seed()
        val graph = AppGraph(local)
        val task = graph.taskUseCases.createFromDraft(TaskDraft("访谈复盘", workspaceId = id, estimatedMinutes = 90))
        val plans = graph.workSessionUseCases
        val start = 1_900_000_000_000L
        assertTrue(graph.taskUseCases.getDetail(task.id)!!.canEdit)
        assertTrue(plans.queryByTask(task.id).canScheduleMore)
        assertTrue(graph.taskUseCases.queryTasks().items.single().canPlan)
        assertTrue(graph.taskUseCases.queryTasks().items.single().canEdit)
        assertTrue(plans.suggestSlots(task.id, start).canEditEstimate)
        plans.saveEstimate(TaskEstimateChange(task.id, 90, 60))
        assertEquals(60, local.tasks.findTaskById(task.id)?.estimatedMinutes)
        val draft = WorkSessionDraft(task.id, start, start + 1_800_000, note = "私人提纲")
        val (first, second) = assertIs<WorkSessionSaveResult.Saved>(
            plans.create(listOf(draft, draft.copy(id = other, startsAt = draft.endsAt, endsAt = start + 3_600_000)))
        ).sessions
        assertTrue(plans.getDetail(first.id)!!.canReschedule)
        assertTrue(plans.getDetail(first.id)!!.canStartFocus)
        val shifted = assertIs<WorkSessionSaveResult.Saved>(
            plans.reschedule(second.id, start + 4_000_000, start + 6_000_000, second)
        ).session
        plans.setLocked(shifted, true)
        plans.changeStatus(first.id, WorkSessionStatus.COMPLETED, first)
        assertEquals(1, plans.queryByTask(task.id).completedCount)
        assertEquals(listOf("TASK_CREATE", "TASK_UPDATE"),
            dao.outstanding().filter { it.entityType == "TASK" }.map { it.operationType })
        assertTrue(dao.outstanding().filter { it.entityType == "WORK_SESSION" }.all { it.scopeKey == "me" })
        reopen()
        val restored = AppGraph(local).workSessionUseCases
        // 重启只恢复私人时段，关联的共享任务要等本次挂载重新核验成员权限。
        assertNull(local.tasks.findTaskById(task.id))
        val offline = assertNotNull(restored.getDetail(second.id))
        assertTrue(offline.session.isLocked)
        assertNull(offline.task)
        assertNull(offline.workspace)
        assertFalse(offline.canEdit)
        assertFalse(offline.canStartFocus)
        assertFailsWith<IllegalArgumentException> { AppGraph(local).focusUseCases.start(second.id, start) }

        // 只刷新授权快照，保留未上传的草稿，继续验证撤权时的清理。
        sync.refreshResources(remote)
        val authorized = assertNotNull(restored.getDetail(second.id))
        assertEquals(task.id, authorized.task?.id)
        assertTrue(authorized.session.isLocked)
        assertTrue(authorized.canEdit)
        assertTrue(authorized.canStartFocus)
        val timer = AppGraph(local).focusUseCases.start(second.id, start)
        remote.lost = listOf(key)
        remote.scopes = emptyMap()
        assertEquals(SyncResult.REVOKED, sync.synchronize(remote))
        assertEquals(FocusSessionStatus.INTERRUPTED, db.focusSessionDao().findById(timer.id)?.status)
        assertFalse(restored.queryByTask(task.id).canScheduleMore)
        assertFailsWith<IllegalArgumentException> { restored.create(listOf(draft)) }
        assertFailsWith<IllegalArgumentException> { restored.setLocked(shifted, false) }
        assertNull(restored.findById(first.id)?.taskId)
        assertEquals("私人提纲", restored.findById(first.id)?.note)
        assertTrue(restored.delete(first.id))
        assertNull(restored.findById(first.id))
        assertTrue(dao.outstanding().isEmpty())
    }

    @Test fun accountSessionReadsNeverReturnAnotherOwnersRows() = runBlocking {
        seed()
        val task = local.tasks.createTask(Task(title = "研究计划", workspaceId = id))
        val row = com.kaixu.data.datasource.local.entity.WorkSessionEntity(
            taskId = task.id, startsAt = 60_000, endsAt = 120_000, ownerUserId = other, note = "私人记录",
        )
        dao.merge(row)
        val source = local.workSessions
        assertNull(source.findWorkSessionById(row.id))
        assertTrue(source.listWorkSessions().isEmpty())
        assertTrue(source.listWorkSessionsByTask(task.id).isEmpty())
        assertTrue(source.listWorkSessionsByOwnerAndTask(other, task.id).isEmpty())
        assertTrue(source.listWorkSessionsByOwnerAndTasks(other, setOf(task.id)).isEmpty())
        assertTrue(source.listWorkSessionsInRange(other, 0, 180_000).isEmpty())
        assertFailsWith<IllegalArgumentException> { source.deleteWorkSessionById(row.id) }
        assertEquals(row, dao.session(row.id))
    }

    @Test fun disappearingTaskKeepsUnsentSessionAsPrivateHistoryWithoutADeadUpload() = runBlocking {
        seed()
        val task = com.kaixu.data.datasource.local.entity.TaskEntity(
            title = "项目复盘", workspaceId = id, createdBy = other, syncState = SyncState.SYNCED, serverVersion = 1,
        )
        dao.merge(task)
        val session = WorkSession("offline", task.id, 60_000, 120_000, ownerUserId = account, note = "离线备注")
        local.workSessions.createWorkSession(session)
        remote.scopes = mapOf(key to "2")
        remote.reply = { listOf(failure(it.single(), "REJECTED", "TASK_NOT_FOUND")) }
        assertTrue(dao.outstanding().isNotEmpty())
        assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
        assertNull(local.tasks.findTaskById(task.id))
        val history = requireNotNull(local.workSessions.findWorkSessionById(session.id))
        assertNull(history.taskId)
        assertEquals("离线备注", history.note)
        assertFailsWith<IllegalArgumentException> { local.workSessions.updateWorkSession(history.copy(note = "新备注")) }
        assertTrue(dao.outstanding().isEmpty())
    }

    @Test fun memberOverviewAndGlobalTaskUseTheSameRecordsAndOnlyOwnTime() = runBlocking {
        seed()
        val graph = AppGraph(local)
        val task = graph.taskUseCases.createFromDraft(TaskDraft("共享任务", workspaceId = id, estimatedMinutes = 45))
        val window = WorkspaceDeadlineWindow("2026-11-08", 1_794_099_600_000L, "2026-11-15", 1_794_672_000_000L)
        val start = window.nowMillis
        val session = WorkSession("mine", task.id, start, start + 3_600_000L, ownerUserId = account)
        local.workSessions.createWorkSession(session)
        assertFailsWith<IllegalArgumentException> {
            local.workSessions.createWorkSession(session.copy(id = "other", ownerUserId = other))
        }
        assertNull(local.workSessions.findWorkSessionById("other"))
        val overview = requireNotNull(graph.workspaceOverview)
        val result = overview(id, account, window)
        assertEquals(task, result.tasks.single())
        assertEquals(listOf(session), result.workSessions)
        val detail = requireNotNull(graph.taskUseCases.getDetail(task.id))
        assertEquals(id, detail.workspace?.id)
        assertEquals(result.tasks.single(), detail.task)
        assertEquals(listOf(session), detail.workSessions)
        assertTrue(detail.canEdit)
        assertEquals(setOf("workspaceId", "title", "priority", "estimatedMinutes"),
            dao.outstanding().single { it.entityType == "TASK" }.envelope().getValue("payload").jsonObject.keys)
        assertFailsWith<IllegalArgumentException> { overview(id, project.string("ownerUserId"), window) }
        remote.scopes = emptyMap()
        remote.lost = listOf(key)
        assertEquals(SyncResult.REVOKED, sync.synchronize(remote))
        assertNull(graph.taskUseCases.getDetail(task.id))
        assertNull(local.workSessions.findWorkSessionById("mine")?.taskId)
        assertTrue(dao.outstanding().isEmpty())
    }

    @Test fun ownerTransferBeforeUploadRejectsExplicitSetWithoutDisclosingCourse() = runBlocking {
        seed(project.with("ownerUserId" to JsonPrimitive(account)))
        val c = spaces.createWorkspace(COURSE, "本人可见")
        val p = requireNotNull(spaces.findWorkspaceById(id))
        spaces.editWorkspace(p, p.name, p.description, RelationAction.SET, c.id)
        remote.record = project.with("version" to JsonPrimitive(2))
        remote.scopes = mapOf(key to "2")
        assertEquals(SyncResult.REVIEW, sync.synchronize(remote))
        assertEquals(listOf(c.id), remote.sent.flatten().map { it.string("entityId") })
        val refreshed = requireNotNull(spaces.findWorkspaceById(id))
        assertEquals("FORBIDDEN", refreshed.issue?.code)
        assertNull(refreshed.linkedCourseId)
        assertEquals(CourseRelationState.PRIVATE, refreshed.courseRelationState)
        assertEquals(1, dao.outstanding().size)
    }
}
