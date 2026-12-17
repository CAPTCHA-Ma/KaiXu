package com.kaixu.data.datasource.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import com.kaixu.data.datasource.local.entity.*

@Dao
interface SyncDao {
    @Insert suspend fun enqueue(row: SyncOutboxEntity)
    @Update suspend fun update(row: SyncOutboxEntity): Int
    @Upsert suspend fun merge(row: WorkspaceEntity)
    @Upsert suspend fun merge(row: TaskEntity)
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

    // 待同步的删除已从日历隐藏，但撤权时仍须一并停止上传。
    @Query("""SELECT s.id FROM work_sessions s JOIN tasks t ON s.task_id = t.id
        WHERE t.workspace_id = :workspaceId""")
    suspend fun scopedSessionIds(workspaceId: String): List<String>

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
