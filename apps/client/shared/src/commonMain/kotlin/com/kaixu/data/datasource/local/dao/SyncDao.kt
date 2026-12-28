package com.kaixu.data.datasource.local.dao

import androidx.room.Transaction
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.kaixu.data.datasource.local.entity.*

@Dao
interface SyncDao : MilestoneCleanup {
    @Upsert suspend fun merge(row: PersonalEstimateEntity)

    @Query("SELECT * FROM personal_estimates WHERE owner_id = :owner AND task_id = :id")
    suspend fun estimate(owner: String, id: String): PersonalEstimateEntity?

    @Query("SELECT * FROM personal_estimates WHERE owner_id = :owner AND task_id IN (:ids)")
    suspend fun estimates(owner: String, ids: List<String>): List<PersonalEstimateEntity>

    @Query("DELETE FROM personal_estimates WHERE task_id = :id")
    suspend fun forgetEstimate(id: String)

    @Insert suspend fun enqueue(row: SyncOutboxEntity)
    @Update suspend fun update(row: SyncOutboxEntity): Int
    @Upsert suspend fun merge(row: WorkspaceEntity)
    @Upsert suspend fun mergeTask(row: TaskEntity)

    @Transaction
    suspend fun merge(row: TaskEntity) {
        val old = task(row.id)
        if (row.deletedAt != null) deleteByTask(row.id)
        else if (old != null && old.stagesJson != row.stagesJson) pruneMilestones(row)
        mergeTask(row)
    }

    @Upsert suspend fun advance(state: SyncScopeStateEntity)

    @Query("SELECT * FROM sync_scope_state")
    suspend fun states(): List<SyncScopeStateEntity>

    @Query("SELECT * FROM sync_outbox WHERE status NOT IN ('APPLIED','SUPERSEDED') ORDER BY rowid")
    suspend fun outstanding(): List<SyncOutboxEntity>

    @Query("SELECT * FROM sync_outbox WHERE operation_id = :id")
    suspend fun operation(id: String): SyncOutboxEntity?

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun task(id: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE workspace_id IS :workspaceId")
    suspend fun scopedTasks(workspaceId: String?): List<TaskEntity>

    @Query("DELETE FROM sync_outbox WHERE scope_key = :scope")
    suspend fun forgetCommands(scope: String)

    @Query("DELETE FROM sync_scope_state WHERE scope_key = :scope")
    suspend fun forgetRevision(scope: String)

    @Query("UPDATE workspaces SET linked_course_id = NULL, course_relation_state = 'PRIVATE' WHERE linked_course_id = :id")
    suspend fun hideCourse(id: String)

    @Query("DELETE FROM resources WHERE workspace_id = :id")
    suspend fun removeResources(id: String)

    @Query("DELETE FROM fixed_events WHERE workspace_id = :id")
    suspend fun removeEvents(id: String)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun removeTask(id: String)

    @Query("DELETE FROM workspaces WHERE id = :id")
    suspend fun removeWorkspace(id: String)

    @Upsert suspend fun merge(row: FixedEventEntity)
    @Upsert suspend fun merge(row: WorkSessionEntity)
    @Upsert suspend fun merge(row: ResourceEntity)

    @Query("SELECT * FROM fixed_events WHERE id = :id")
    suspend fun event(id: String): FixedEventEntity?

    @Query("SELECT * FROM fixed_events WHERE workspace_id IS :workspaceId")
    suspend fun scopedEvents(workspaceId: String?): List<FixedEventEntity>

    @Query("SELECT * FROM work_sessions WHERE id = :id")
    suspend fun session(id: String): WorkSessionEntity?

    @Query("""SELECT * FROM sync_outbox WHERE entity_type = 'WORK_SESSION' AND entity_id = :id
        AND status NOT IN ('APPLIED','SUPERSEDED') ORDER BY rowid""")
    suspend fun sessionChanges(id: String): List<SyncOutboxEntity>

    @Query("SELECT * FROM resources WHERE id = :id")
    suspend fun resource(id: String): ResourceEntity?

    @Query("DELETE FROM fixed_events WHERE id = :id")
    suspend fun removeEvent(id: String)

    @Query("DELETE FROM resources WHERE id = :id")
    suspend fun removeResource(id: String)
}
