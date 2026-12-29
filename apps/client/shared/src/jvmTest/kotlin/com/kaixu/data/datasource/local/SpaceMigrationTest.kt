package com.kaixu.data.datasource.local

import androidx.room.execSQL
import androidx.room.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.domain.model.scheduling.FixedEventNotes
import com.kaixu.domain.model.scheduling.WorkSessionNotes
import com.kaixu.domain.model.workspaces.CourseRelationState
import com.kaixu.domain.model.workspaces.WorkspaceDetails
import com.kaixu.domain.model.workspaces.WorkspaceKind.PROJECT
import com.kaixu.domain.model.workspaces.WorkspaceStatus.ARCHIVED
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpaceMigrationTest {
    private val owner = "d8381063-7a25-406f-9253-fa3a45d1279c"

    private fun File.sqlite(block: SQLiteConnection.() -> Unit) {
        BundledSQLiteDriver().open(absolutePath).use {
            it.execSQL("PRAGMA foreign_keys = ON")
            it.block()
        }
    }

    private fun SQLiteConnection.createSchema(version: Int) {
        val schema = File("schemas/com.kaixu.data.datasource.local.database.KaiXuDatabase/$version.json")
        var table = ""
        for (line in schema.readLines()) {
            val text = line.trim()
            if (text.startsWith("\"tableName\":")) table = text.substringAfter(": \"").substringBefore('"')
            if (text.startsWith("\"createSql\":")) {
                val sql = text.substringAfter(": \"").substringBeforeLast('"').replace("\${TABLE_NAME}", table)
                check('\\' !in sql)
                execSQL(sql)
            }
        }
    }

    private fun File.createV6() = sqlite {
        createSchema(6)
        execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
        execSQL("INSERT INTO room_master_table VALUES (42, '6b529558034c895e2fe974e523b34af3')")
        execSQL("""
            INSERT INTO workspaces VALUES
            ('c','$owner','COURSE','PERSONAL','旧课程',NULL,NULL,'ARCHIVED',90,10,90,'$owner',NULL,3,'LOCAL_ONLY'),
            ('p','$owner','PROJECT','PERSONAL','旧项目','说明','c','ACTIVE',NULL,30,40,'$owner',5,2,'LOCAL_ONLY')
        """)
        execSQL("""
            INSERT INTO resources (id, workspace_id, created_by, name, kind, text_content,
                created_at, updated_at, updated_by, local_revision, sync_state)
            VALUES ('r','p','$owner','资料','TEXT','之前的正文',40,41,'$owner',1,'LOCAL_ONLY')
        """)
        execSQL("""
            INSERT INTO tasks (id, title, created_by, assignee_user_id, status, priority, estimated_minutes,
                created_at, updated_at, updated_by, local_revision, sync_state)
            VALUES ('t','旧任务','$owner','$owner','TODO','NORMAL',45,10,10,'$owner',1,'LOCAL_ONLY')
        """)
        execSQL("PRAGMA user_version = 6")
    }

    @Test
    fun versionSixteenBackfillsOnlyLiveStagesWithoutChangingSessionHistory() = runTest {
        val root = Files.createTempDirectory("session-v16").toFile()
        val file = root.resolve("kaixu.db")
        val notes = """{"workspaceIds":[],"links":[],"steps":[{"id":"n","text":"备忘","done":true}]}"""
        try {
            file.sqlite {
                createSchema(16)
                execSQL("""
                    INSERT INTO tasks (id,title,created_by,status,priority,created_at,updated_at,updated_by,local_revision,sync_state)
                    VALUES ('task','原任务','$owner','TODO','NORMAL',10,20,'$owner',0,'LOCAL_ONLY')
                """)
                for (id in listOf("done", "free", "removed")) {
                    execSQL("""
                        INSERT INTO work_sessions (id,task_id,stage_id,starts_at,ends_at,owner_user_id,status,is_locked,
                            overlap_confirmed,focus_target_seconds,created_at,updated_at,updated_by,local_revision,
                            sync_state,local_notes,deleted_at)
                        VALUES ('$id','task',CASE WHEN '$id'!='free' THEN 's' END,1000,2000,'$owner','COMPLETED',
                            1,0,1500,10,20,'$owner',1,'LOCAL_ONLY','$notes',CASE WHEN '$id'='removed' THEN 30 END)
                    """)
                }
                execSQL("PRAGMA user_version = 16")
            }
            val db = openDesktopDatabase(file)
            try {
                val row = db.workSessionMilestoneDao().milestonesByTask("task").single()
                assertEquals(listOf("done", "STAGE", "s"), listOf(row.sessionId, row.targetKind, row.targetId))
                assertEquals(20L, row.createdAt)
                val session = requireNotNull(db.workSessionDao().findById("done"))
                assertEquals(notes, session.localNotes)
                assertEquals(1500L, session.focusTargetSeconds)
                assertEquals("COMPLETED", session.status.name)
            } finally {
                db.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun versionFifteenKeepsSessionNoteAndFocusTargetWithoutSampleSteps() = runTest {
        val root = Files.createTempDirectory("session-v15").toFile()
        try {
            val file = root.resolve("kaixu.db")
            file.sqlite {
                createSchema(15)
                execSQL("""
                    INSERT INTO tasks (id,title,created_by,status,priority,created_at,updated_at,updated_by,local_revision,sync_state)
                    VALUES ('task','旧任务','$owner','TODO','NORMAL',10,20,'$owner',0,'LOCAL_ONLY')
                """)
                execSQL("""
                    INSERT INTO work_sessions (id,task_id,starts_at,ends_at,owner_user_id,note,status,is_locked,
                        overlap_confirmed,focus_target_seconds,created_at,updated_at,updated_by,local_revision,sync_state)
                    VALUES ('slot','task',1000,2000,'$owner','原备注','PLANNED',1,0,1500,10,20,'$owner',1,'LOCAL_ONLY')
                """)
                execSQL("PRAGMA user_version = 15")
            }
            val local = LocalDataSources(openDesktopDatabase(file))
            try {
                val slot = requireNotNull(local.workSessions.findWorkSessionById("slot"))
                assertEquals("原备注", slot.note)
                assertTrue(slot.isLocked)
                assertEquals(1500L, slot.focusTargetSeconds)
                assertEquals(WorkSessionNotes(), slot.localNotes)
            } finally {
                local.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun versionFourteenKeepsEventAndFileWithoutInventingNotes() = runTest {
        val root = Files.createTempDirectory("event-v14").toFile()
        try {
            val file = root.resolve("kaixu.db")
            file.sqlite {
                createSchema(14)
                execSQL("""
                    INSERT INTO fixed_events (id, title, starts_at, ends_at, created_by, is_override,
                        created_at, updated_at, updated_by, local_revision, sync_state)
                    VALUES ('event','旧课 · B305',1000,2000,'$owner',0,10,20,'$owner',2,'LOCAL_ONLY')
                """)
                execSQL("INSERT INTO resource_event_link VALUES ('event','file',NULL,'课件.pdf')")
                execSQL("PRAGMA user_version = 14")
            }
            val local = LocalDataSources(openDesktopDatabase(file))
            try {
                val event = requireNotNull(local.fixedEvents.findEventById("event"))
                assertEquals("旧课 · B305", event.title)
                assertEquals(FixedEventNotes(), event.localNotes)
                assertEquals(mapOf("file" to "课件.pdf"), local.resources.eventResources(event.id).privateFiles)
                val changed = event.copy(localNotes = FixedEventNotes(location = "C301"))
                assertTrue(local.fixedEvents.updateEvent(changed))
                assertEquals(changed, local.fixedEvents.findEventById(event.id))
            } finally {
                local.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun versionSixPreservesArchivedCourseLinkedProjectResourceAndMetadata() = runTest {
        val root = Files.createTempDirectory("space-v6").toFile()
        try {
            val file = root.resolve("kaixu.db")
            file.createV6()
            val db = openDesktopDatabase(file)
            try {
                val task = requireNotNull(db.taskDao().findById("t"))
                assertNull(task.stagesJson)
                assertEquals(owner, task.assigneeUserId)
                assertEquals(45, task.estimatedMinutes)
                val course = requireNotNull(db.workspaceDao().findById("c"))
                assertEquals(ARCHIVED, course.status)
                assertEquals(WorkspaceDetails(), course.details)
                assertEquals(90L, course.archivedAt)
                assertEquals(CourseRelationState.NONE, course.courseRelationState)
                val project = db.workspaceDao().listProjectsForCourse("c", null).single()
                assertEquals(CourseRelationState.ACCESSIBLE, project.courseRelationState)
                assertEquals("p", project.id)
                assertEquals(WorkspaceDetails(), project.details)
                assertEquals(owner, project.ownerUserId)
                assertEquals("说明", project.description)
                assertEquals(30L, project.createdAt)
                assertEquals(40L, project.updatedAt)
                assertEquals(5L, project.serverVersion)
                assertEquals(2L, project.localRevision)
                assertEquals("之前的正文", db.resourceDao().listByWorkspace("p").single().textContent)
                assertTrue(db.workspaceDao().restore("c", owner))
                assertTrue(db.workspaceDao().edit("p", "旧项目", "新说明", null, owner))
                assertEquals(CourseRelationState.NONE, db.workspaceDao().findById("p")?.courseRelationState)
            } finally {
                db.close()
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun freshAndUpgradedDatabasesEnforceTheSameNamespaceProjectionAndQueue() = runTest {
        val root = Files.createTempDirectory("space-v7").toFile()
        try {
            val schemas = listOf("new", "upgraded").map { name ->
                val file = root.resolve("$name.db")
                if (name == "upgraded") file.createV6()
                val db = openDesktopDatabase(file)
                val sources = LocalDataSources(db, SpaceContext.account(owner, 1))
                val source = sources.workspaces
                try {
                    val own = source.createWorkspace(PROJECT, "同名")
                    assertEquals(owner, own.ownerUserId)
                    assertTrue(source.archiveWorkspace(own.id))
                    assertFailsWith<IllegalArgumentException> { source.createWorkspace(PROJECT, "同名") }
                    db.useWriterConnection { writer ->
                        suspend fun shared(id: String, user: String) = writer.execSQL("""
                            INSERT INTO workspaces (id,owner_user_id,kind,visibility,name,status,created_at,
                                updated_at,updated_by,local_revision,sync_state,course_relation_state,server_version)
                            VALUES ('$id','$user','PROJECT','SHARED','同名','ACTIVE',1,1,'$user',0,'SYNCED','PRIVATE',1)
                        """)
                        assertFailsWith<SQLiteException> { shared("duplicate", owner) }
                        shared("shared", "other")
                        assertFailsWith<SQLiteException> {
                            writer.execSQL("UPDATE workspaces SET linked_course_id='${own.id}' WHERE id='shared'")
                        }
                        assertFailsWith<SQLiteException> {
                            writer.execSQL("UPDATE workspaces SET linked_course_id='missing',course_relation_state='ACCESSIBLE' WHERE id='shared'")
                        }
                        writer.execSQL("""
                            INSERT INTO sync_outbox (operation_id,scope_key,entity_type,entity_id,operation_type,
                                local_revision,payload_json,created_at,updated_at)
                            VALUES ('op','workspace:shared','WORKSPACE','seed','WORKSPACE_UPDATE',1,'{}',2,2)
                        """)
                        writer.execSQL("INSERT INTO sync_scope_state VALUES ('me','90071992547409930001',2)")
                    }
                    assertEquals(1, source.listWorkspaces(null).count { it.name == "同名" })
                    assertEquals(2, db.workspaceDao().list(null).count { it.name == "同名" })
                    val other = source.createWorkspace(PROJECT, "其他")
                    assertFailsWith<IllegalArgumentException> { source.updateWorkspace(other.id, "同名", null, null) }
                    assertNull(source.findWorkspaceById("shared"))
                    assertFailsWith<IllegalArgumentException> { source.updateWorkspace("shared", "同名", "普通修改", null) }
                    assertTrue(db.workspaceDao().edit("shared", "同名", "普通修改", null, owner))
                    val saved = requireNotNull(db.workspaceDao().findById("shared"))
                    assertNull(saved.linkedCourseId)
                    assertEquals(CourseRelationState.PRIVATE, saved.courseRelationState)
                    assertEquals(owner, db.workspaceDao().findById("shared")?.updatedBy)
                } finally {
                    sources.close()
                }
                val structure = mutableListOf<String>()
                file.sqlite {
                    prepare("PRAGMA foreign_key_check").use { assertTrue(!it.step()) }
                    prepare("PRAGMA user_version").use { assertTrue(it.step()); assertEquals(17L, it.getLong(0)) }
                    prepare("SELECT status, depends_on_json, revision FROM sync_outbox, sync_scope_state WHERE operation_id='op'").use {
                        assertTrue(it.step())
                        assertEquals("PENDING", it.getText(0))
                        assertEquals("[]", it.getText(1))
                        assertEquals("90071992547409930001", it.getText(2))
                    }
                    for (table in listOf("tasks", "work_session_milestones", "workspaces", "sync_scope_state", "sync_outbox", "weekly_routine_windows")) {
                        for (pragma in listOf("table_info", "index_list", "foreign_key_list")) {
                            prepare("PRAGMA $pragma($table)").use { rows ->
                                while (rows.step()) {
                                    val columns = if (pragma == "index_list") 1 else 0
                                    structure += (columns until rows.getColumnCount()).joinToString {
                                        if (rows.isNull(it)) "NULL" else rows.getText(it)
                                    }
                                }
                            }
                        }
                    }
                }
                structure.sorted()
            }
            assertEquals(schemas.first(), schemas.last())
        } finally {
            root.deleteRecursively()
        }
    }
}
