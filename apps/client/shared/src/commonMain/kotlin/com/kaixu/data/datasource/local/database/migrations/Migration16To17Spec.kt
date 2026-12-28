package com.kaixu.data.datasource.local.database.migrations

import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

class Migration16To17Spec : AutoMigrationSpec {
    override fun onPostMigrate(connection: SQLiteConnection) {
        connection.execSQL("""
            INSERT OR IGNORE INTO work_session_milestones
                (session_id, task_id, target_kind, target_id, sort_order, created_at)
            SELECT s.id, s.task_id, 'STAGE', s.stage_id, 0, s.updated_at
            FROM work_sessions s JOIN tasks t ON t.id = s.task_id
            WHERE t.deleted_at IS NULL AND s.deleted_at IS NULL AND length(trim(s.stage_id)) > 0
        """.trimIndent())
    }
}
