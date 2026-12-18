package com.kaixu.data.datasource.local.sync

import com.kaixu.data.datasource.TaskDataSource
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.data.datasource.local.entity.PersonalEstimateEntity
import com.kaixu.domain.model.tasks.PersonalEstimate
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.usecase.scheduling.requirePlannableTaskContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 只在当前用户的读取边界合并个人估时，任务本身和项目快照始终不携带私人数据。 */
internal class PersonalEstimates(
    private val local: LocalDataSources,
    private val db: KaiXuDatabase,
    private val source: TaskDataSource,
) : TaskDataSource by source {
    private val dao = db.syncDao()
    private val actor = local.actorId

    private suspend fun attach(tasks: List<Task>): List<Task> {
        val values = tasks.map { it.id }.chunked(900).flatMap { dao.estimates(actor, it) }.associateBy { it.taskId }
        return tasks.map { task -> values[task.id]?.let { task.copy(personalEstimate = it.view()) } ?: task }
    }

    override suspend fun listTasks() = local.writeTransaction { attach(source.listTasks()) }
    override suspend fun listTasksByWorkspace(workspaceId: String) =
        local.writeTransaction { attach(source.listTasksByWorkspace(workspaceId)) }

    override suspend fun findTaskById(id: String) = local.writeTransaction {
        source.findTaskById(id)?.let { task ->
            dao.estimate(actor, id)?.let { task.copy(personalEstimate = it.view()) } ?: task
        }
    }

    override suspend fun deleteTaskById(id: String) = local.writeTransaction {
        source.deleteTaskById(id).also { if (it) discardCommands(id) }
    }

    private suspend fun discardCommands(id: String) {
        dao.outstanding().filter { it.entityType == "TASK_USER_STATE" && it.entityId == id }
            .forEach { dao.update(it.copy(status = "SUPERSEDED")) }
    }

    override suspend fun savePersonalEstimate(expected: Task, minutes: Int?, acceptRemote: Boolean) {
        require(minutes == null || minutes in 0..100_000)
        local.writeTransaction {
            val id = expected.id
            requirePlannableTaskContext(actor, id, source::findTaskById, local.workspaces::findWorkspaceById)
            val old = dao.estimate(actor, id)
            val current = old?.view() ?: PersonalEstimate()
            require(current == expected.personalEstimate) { "个人估时已更新，请重新打开并核对。" }
            val revision = current.revision + 1
            val resolving = current.state == SyncState.CONFLICT || current.state == SyncState.FAILED
            val version = if (resolving) {
                requireNotNull(current.remoteVersion) { "请先同步账号最新估时，再核对修改。" }
            } else old?.version
            if (resolving) discardCommands(id)
            if (acceptRemote) {
                require(resolving)
                dao.merge(PersonalEstimateEntity(actor, id, current.remoteMinutes, revision, SyncState.SYNCED, version))
                return@writeTransaction
            }
            if (!resolving && current.minutes == minutes) return@writeTransaction
            val state = if (local.sync == null) SyncState.LOCAL_ONLY else SyncState.PENDING
            dao.merge(PersonalEstimateEntity(actor, id, minutes, revision, state, version))
            if (local.sync != null) {
                val create = (version ?: 0) == 0L && (old == null || resolving)
                db.enqueueChange("TASK_USER_STATE", id, if (create) "CREATE" else "UPDATE", "me",
                    version, revision, buildJsonObject { put("remainingMinutes", minutes) }, id)
            }
        }
        local.sync?.request()
    }
}
