package com.kaixu.data.datasource.local.dao

import androidx.room.*
import com.kaixu.data.datasource.local.entity.WorkSessionMilestoneEntity
import com.kaixu.data.datasource.local.entity.TaskEntity
import com.kaixu.data.mapper.decodeTaskStages

interface MilestoneCleanup {
    @Query("DELETE FROM work_session_milestones WHERE task_id = :taskId")
    suspend fun deleteByTask(taskId: String)

    @Query("""DELETE FROM work_session_milestones WHERE task_id = :taskId AND
        ((target_kind = 'STAGE' AND target_id NOT IN (:stages)) OR
         (target_kind = 'STEP' AND target_id NOT IN (:steps)))""")
    suspend fun deleteMissingTargets(taskId: String, stages: List<String>, steps: List<String>)

    @Query("""UPDATE work_sessions SET stage_id = (
        SELECT CASE WHEN COUNT(*) = 1 THEN MIN(target_id) END
        FROM work_session_milestones WHERE session_id = work_sessions.id AND target_kind = 'STAGE'
    ) WHERE task_id = :taskId AND deleted_at IS NULL""")
    suspend fun refreshStageProjection(taskId: String)

    suspend fun pruneMilestones(task: TaskEntity) {
        val stages = decodeTaskStages(task.stagesJson)
        val ids = stages.map { it.id }
        deleteMissingTargets(task.id, ids, stages.flatMap { stage -> stage.steps.map { it.id } })
        refreshStageProjection(task.id)
    }
}

@Dao
interface WorkSessionMilestoneDao : MilestoneCleanup {
    @Query("SELECT * FROM work_session_milestones WHERE session_id = :id ORDER BY sort_order")
    suspend fun listBySession(id: String): List<WorkSessionMilestoneEntity>

    @Query("SELECT * FROM work_session_milestones WHERE session_id IN (:ids) ORDER BY session_id, sort_order")
    suspend fun listBySessions(ids: List<String>): List<WorkSessionMilestoneEntity>

    @Query("SELECT * FROM work_session_milestones WHERE task_id = :taskId ORDER BY session_id, sort_order")
    suspend fun milestonesByTask(taskId: String): List<WorkSessionMilestoneEntity>

    @Query("DELETE FROM work_session_milestones WHERE session_id = :id")
    suspend fun deleteBySession(id: String)

    @Insert
    suspend fun insertTargets(items: List<WorkSessionMilestoneEntity>)

    @Transaction
    suspend fun replaceForSession(id: String, taskId: String?, items: List<WorkSessionMilestoneEntity>) {
        require(items.all { it.sessionId == id && it.taskId == taskId })
        deleteBySession(id)
        if (items.isNotEmpty()) insertTargets(items)
    }
}
