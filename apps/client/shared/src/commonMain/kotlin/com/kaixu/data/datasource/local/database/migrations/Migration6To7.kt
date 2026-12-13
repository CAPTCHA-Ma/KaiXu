package com.kaixu.data.datasource.local.database.migrations

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** 原地扩展工作区，保留课程自引用、资料外键及旧库所有业务记录。 */
object Migration6To7 : Migration(6, 7) {
    override fun migrate(connection: SQLiteConnection) = with(connection) {
        execSQL("ALTER TABLE workspaces ADD COLUMN course_relation_state TEXT NOT NULL DEFAULT 'NONE'")
        execSQL("UPDATE workspaces SET course_relation_state = 'ACCESSIBLE' WHERE linked_course_id IS NOT NULL")
        execSQL("DROP INDEX index_workspaces_kind_name")
        execSQL("CREATE UNIQUE INDEX index_workspaces_owner_user_id_kind_name ON workspaces(owner_user_id, kind, name)")
        execSQL("""
            CREATE TABLE sync_outbox (
                operation_id TEXT NOT NULL PRIMARY KEY, scope_key TEXT NOT NULL,
                entity_type TEXT NOT NULL, entity_id TEXT NOT NULL, operation_type TEXT NOT NULL,
                base_version INTEGER, local_revision INTEGER NOT NULL, payload_json TEXT NOT NULL,
                depends_on_json TEXT NOT NULL DEFAULT '[]', status TEXT NOT NULL DEFAULT 'PENDING',
                attempts INTEGER NOT NULL DEFAULT 0, last_error_code TEXT,
                base_payload_json TEXT, server_payload_json TEXT,
                created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL
            )
        """)
        execSQL("CREATE INDEX index_sync_outbox_status_created_at ON sync_outbox(status, created_at)")
        execSQL("CREATE INDEX index_sync_outbox_entity_type_entity_id ON sync_outbox(entity_type, entity_id)")
        execSQL("CREATE INDEX index_sync_outbox_scope_key ON sync_outbox(scope_key)")
        execSQL("""
            CREATE TABLE sync_scope_state (
                scope_key TEXT NOT NULL PRIMARY KEY, revision TEXT NOT NULL, updated_at INTEGER NOT NULL
            )
        """)
        installProjectionChecks(connection)
    }

    // Room 的实体注解不能表达跨列 CHECK。新建与升级使用相同约束，避免缓存私人课程 ID。
    internal fun installProjectionChecks(connection: SQLiteConnection) {
        for (action in listOf("INSERT", "UPDATE")) {
            connection.execSQL("""
                CREATE TRIGGER check_workspace_course_$action BEFORE $action ON workspaces
                WHEN NEW.course_relation_state NOT IN ('NONE', 'ACCESSIBLE', 'PRIVATE')
                    OR (NEW.course_relation_state = 'ACCESSIBLE') != (NEW.linked_course_id IS NOT NULL)
                    OR (NEW.kind <> 'PROJECT' AND NEW.course_relation_state <> 'NONE')
                BEGIN SELECT RAISE(ABORT, 'invalid course projection'); END
            """)
        }
    }
}
