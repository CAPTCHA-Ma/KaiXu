@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.kaixu.data.datasource.local

import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.sync.*
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.repository.SessionField
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*

class WorkSessionStageSyncTest {
    private val account = "00000000-0000-4000-8000-0000000000aa"
    private val start = Instant.parse("2026-12-22T09:00:00+08:00").toEpochMilliseconds()
    private val end = Instant.parse("2026-12-22T10:00:00+08:00").toEpochMilliseconds()

    private fun openAccount(): Triple<java.io.File, com.kaixu.data.datasource.local.database.KaiXuDatabase, LocalDataSources> {
        val dir = Files.createTempDirectory("kaixu-stage-sync").toFile()
        val db = openDesktopDatabase(dir.resolve("account.db"))
        val sources = LocalDataSources(db, SpaceContext.account(account, 1L))
        return Triple(dir, db, sources)
    }

    private fun applied(op: JsonObject, version: Long = (op["baseVersion"]?.jsonPrimitive?.long ?: 0L) + 1L) =
        buildJsonObject {
            put("operationId", op.getValue("operationId").jsonPrimitive.content)
            put("status", "APPLIED")
            put("entityId", op.getValue("entityId").jsonPrimitive.content)
            put("entityVersion", version)
        }

    private fun taskSnapshotJson(task: Task, version: Long): JsonObject = buildJsonObject {
        put("id", task.id)
        put("workspaceId", JsonNull)
        put("title", task.title)
        put("description", JsonNull)
        put("status", task.status.name)
        put("priority", "MEDIUM")
        put("deadlineDate", JsonNull)
        put("deadlineAt", JsonNull)
        put("estimatedMinutes", JsonNull)
        put("blockedNote", JsonNull)
        put("assigneeUserId", JsonNull)
        put("completedAt", JsonNull)
        put("version", version)
        put("createdAt", timestamp(start))
        put("updatedAt", timestamp(start))
        putJsonArray("stages") {
            task.stages.forEach { st ->
                addJsonObject {
                    put("id", st.id)
                    put("name", st.name)
                    put("status", st.status.name)
                    st.estimatedMinutes?.let { put("estimatedMinutes", it) }
                    st.goal?.let { put("goal", it) }
                    putJsonArray("steps") {}
                }
            }
        }
    }

    private fun sessionSnapshotJson(
        id: String,
        taskId: String,
        startsAt: Long,
        endsAt: Long,
        version: Long,
        note: String? = null,
        stageIds: List<String>? = emptyList(),
        includeStageIdsKey: Boolean = true,
    ): JsonObject = buildJsonObject {
        put("id", id)
        put("taskId", taskId)
        put("startsAt", timestamp(startsAt))
        put("endsAt", timestamp(endsAt))
        put("note", note?.let(::JsonPrimitive) ?: JsonNull)
        if (includeStageIdsKey && stageIds != null) {
            putJsonArray("stageIds") { stageIds.forEach { add(JsonPrimitive(it)) } }
        }
        put("overlapConfirmed", false)
        put("isLocked", false)
        put("completedAt", JsonNull)
        put("deletedAt", JsonNull)
        put("cancelledAt", JsonNull)
        put("detachedAt", JsonNull)
        put("version", version)
        put("createdAt", timestamp(start))
        put("updatedAt", timestamp(start))
    }

    @Test
    fun stageOnlyUpdateEnqueuesStageIdsAndOmitsEmptyOnCreate() = runBlocking {
        val (dir, db, local) = openAccount()
        try {
            val s1 = UUID.randomUUID().toString()
            val s2 = UUID.randomUUID().toString()
            val task = local.tasks.createTask(
                Task(
                    id = UUID.randomUUID().toString(),
                    title = "阶段同步任务",
                    stages = listOf(
                        TaskStage(s1, "阶段一", 30, TaskStatus.TODO),
                        TaskStage(s2, "阶段二", 45, TaskStatus.TODO),
                    ),
                ),
            )
            val session = local.workSessions.createWorkSession(
                WorkSession(UUID.randomUUID().toString(), task.id, start, end, ownerUserId = account),
            )
            val dao = db.syncDao()
            val createOp = dao.sessionChanges(session.id).single()
            val createPayload = Json.parseToJsonElement(createOp.payloadJson).jsonObject
            assertFalse("stageIds" in createPayload)

            val store = SyncStore(local, db)
            val initial = dao.outstanding()
            store.markSending(initial)
            initial.forEach { store.result(it, applied(it.envelope())) }

            // 仅修改阶段绑定，不改时间与备注
            val bound = session.withMilestones(listOf(MilestoneRef(MilestoneTargetKind.STAGE, s1), MilestoneRef(MilestoneTargetKind.STAGE, s2)))
            assertTrue(local.workSessions.updateWorkSession(bound))
            val updateOp = dao.sessionChanges(session.id).single()
            assertEquals("WORK_SESSION_UPDATE", updateOp.operationType)
            assertEquals(
                buildJsonObject { putJsonArray("stageIds") { add(s1); add(s2) } },
                Json.parseToJsonElement(updateOp.payloadJson),
            )

            // 清空阶段绑定时显式提交 stageIds: []
            store.markSending(listOf(updateOp))
            store.result(updateOp, applied(updateOp.envelope()))
            val cleared = bound.withMilestones(emptyList())
            assertTrue(local.workSessions.updateWorkSession(cleared))
            val clearOp = dao.sessionChanges(session.id).single()
            assertEquals(
                buildJsonObject { putJsonArray("stageIds") {} },
                Json.parseToJsonElement(clearOp.payloadJson),
            )
        } finally {
            db.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun remoteSnapshotSyncsStageMilestonesAndPreservesOnLegacyServer() = runBlocking {
        val (dir, db, local) = openAccount()
        try {
            val s1 = UUID.randomUUID().toString()
            val s2 = UUID.randomUUID().toString()
            val task = Task(
                id = UUID.randomUUID().toString(),
                title = "双端同步任务",
                stages = listOf(
                    TaskStage(s1, "方案设计", 30, TaskStatus.TODO),
                    TaskStage(s2, "联调验证", 60, TaskStatus.TODO),
                ),
            )
            val sessionId = UUID.randomUUID().toString()
            var rev = "1"
            var sessionRecord = sessionSnapshotJson(sessionId, task.id, start, end, version = 1, stageIds = listOf(s1, s2))

            val remote = object : SyncRemote {
                override suspend fun verify() = account
                override suspend fun scopes(known: List<String>) = buildJsonObject {
                    putJsonArray("scopes") {
                        addJsonObject { put("scopeKey", "me"); put("revision", rev) }
                    }
                    putJsonArray("revokedScopeKeys") {}
                }
                override suspend fun receipt(operationId: String) = error("unused")
                override suspend fun push(operations: List<JsonObject>) = buildJsonObject { putJsonArray("results") {} }
                override suspend fun pull(key: String, revision: String, limit: Int, cursor: String?) = buildJsonObject {
                    put("scopeKey", key)
                    put("revision", revision)
                    put("complete", true)
                    put("nextCursor", JsonNull)
                    putJsonArray("items") {
                        addJsonObject { put("entityType", "TASK"); put("record", taskSnapshotJson(task, 1)) }
                        addJsonObject { put("entityType", "WORK_SESSION"); put("record", sessionRecord) }
                    }
                }
                override suspend fun workspace(id: String) = error("unused")
            }

            val sync = requireNotNull(local.sync)
            assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
            val synced = requireNotNull(local.workSessions.findWorkSessionById(sessionId))
            assertEquals(listOf(s1, s2), synced.syncedStageIds())
            assertEquals(null, synced.stageId)

            // 模拟旧服务端（未返回 stageIds 字段）在更高版本更新备注 -> 不误删本机已有绑定
            rev = "2"
            sessionRecord = sessionSnapshotJson(
                sessionId, task.id, start, end, version = 2, note = "旧服务端备注", includeStageIdsKey = false,
            )
            assertEquals(SyncResult.COMPLETE, sync.synchronize(remote))
            val afterLegacy = requireNotNull(local.workSessions.findWorkSessionById(sessionId))
            assertEquals("旧服务端备注", afterLegacy.note)
            assertEquals(listOf(s1, s2), afterLegacy.syncedStageIds())
        } finally {
            db.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun conflictResolutionMergesLocalTimeWithRemoteStages() = runBlocking {
        val (dir, db, local) = openAccount()
        try {
            val s1 = UUID.randomUUID().toString()
            val s2 = UUID.randomUUID().toString()
            val task = local.tasks.createTask(
                Task(
                    id = UUID.randomUUID().toString(),
                    title = "冲突合并任务",
                    stages = listOf(
                        TaskStage(s1, "阶段一", 30, TaskStatus.TODO),
                        TaskStage(s2, "阶段二", 30, TaskStatus.TODO),
                    ),
                ),
            )
            val base = local.workSessions.createWorkSession(
                WorkSession(UUID.randomUUID().toString(), task.id, start, end, ownerUserId = account)
                    .withMilestones(listOf(MilestoneRef(MilestoneTargetKind.STAGE, s1))),
            )
            val dao = db.syncDao()
            val store = SyncStore(local, db)
            val initOps = dao.outstanding()
            store.markSending(initOps)
            initOps.forEach { store.result(it, applied(it.envelope())) }

            // 本机改时间，远端改阶段为 [s2]
            val localDraft = base.copy(startsAt = start + 3_600_000L, endsAt = end + 3_600_000L)
            assertTrue(local.workSessions.updateWorkSession(localDraft))
            val op = dao.sessionChanges(base.id).single()
            store.markSending(listOf(op))
            store.result(
                op,
                buildJsonObject {
                    put("operationId", op.operationId)
                    put("status", "CONFLICT")
                    put("code", "VERSION_CONFLICT")
                    put("currentVersion", 2)
                },
            )
            val remoteRow = requireNotNull(dao.session(base.id)).copy(serverVersion = 2L, startsAt = start, endsAt = end)
            val sync = requireNotNull(local.sync)
            sync.sessions.review(listOf(SessionProjection(remoteRow, listOf(s2))), dao.sessionChanges(base.id))

            val peer = requireNotNull(sync.sessions.observe(base.id).first().remote)
            assertEquals(setOf(SessionField.TIME, SessionField.STAGES), peer.differences(localDraft))

            val saved = assertIs<WorkSessionSaveResult.Saved>(
                sync.sessions.resolve(localDraft, peer, setOf(SessionField.TIME)),
            ).session
            assertEquals(localDraft.startsAt, saved.startsAt)
            assertEquals(listOf(s2), saved.syncedStageIds())
            assertEquals(s2, saved.stageId)
            assertEquals(SyncState.PENDING, sync.sessions.observe(base.id).first().state)
        } finally {
            db.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun deletedRemoteStagePrunesOrphansAndRebasesRejectedSessionUpdate() = runBlocking {
        val (dir, db, local) = openAccount()
        try {
            val s1 = UUID.randomUUID().toString()
            val s2 = UUID.randomUUID().toString()
            val task = local.tasks.createTask(
                Task(
                    id = UUID.randomUUID().toString(),
                    title = "共享阶段删减",
                    stages = listOf(
                        TaskStage(s1, "将被删除的阶段", 30, TaskStatus.TODO),
                        TaskStage(s2, "保留阶段", 30, TaskStatus.TODO),
                    ),
                ),
            )
            val session = local.workSessions.createWorkSession(
                WorkSession(UUID.randomUUID().toString(), task.id, start, end, ownerUserId = account),
            )
            val dao = db.syncDao()
            val store = SyncStore(local, db)
            val initOps = dao.outstanding()
            store.markSending(initOps)
            initOps.forEach { store.result(it, applied(it.envelope())) }

            // 本机绑定 [s1, s2]，服务端因 s1 已被删返回 REJECTED VALIDATION_FAILED
            assertTrue(
                local.workSessions.updateWorkSession(
                    session.withMilestones(
                        listOf(
                            MilestoneRef(MilestoneTargetKind.STAGE, s1),
                            MilestoneRef(MilestoneTargetKind.STAGE, s2),
                        ),
                    ),
                ),
            )
            val rejectedOp = dao.sessionChanges(session.id).single()
            store.markSending(listOf(rejectedOp))
            store.result(
                rejectedOp,
                buildJsonObject {
                    put("operationId", rejectedOp.operationId)
                    put("status", "REJECTED")
                    put("code", "VALIDATION_FAILED")
                },
            )

            // 拉取到最新任务快照（只剩 s2）-> 自动清理孤儿并重排不含 s1 的新命令
            val updatedTask = task.copy(stages = listOf(TaskStage(s2, "保留阶段", 30, TaskStatus.TODO)))
            val taskRow = taskSnapshotJson(updatedTask, version = 2).taskProjection(account)
            val merged = store.merge(
                listOf(Snapshot("me", "2", null, listOf(taskRow))),
                allowRetry = true,
            )
            assertTrue(merged.retry)
            assertEquals(listOf(s2), local.workSessions.findWorkSessionById(session.id)?.syncedStageIds())
            val rebased = dao.sessionChanges(session.id).single()
            assertNotEquals(rejectedOp.operationId, rebased.operationId)
            assertEquals("PENDING", rebased.status)
            assertEquals(
                buildJsonObject { putJsonArray("stageIds") { add(s2) } },
                Json.parseToJsonElement(rebased.payloadJson),
            )
        } finally {
            db.close()
            dir.deleteRecursively()
        }
    }
}
