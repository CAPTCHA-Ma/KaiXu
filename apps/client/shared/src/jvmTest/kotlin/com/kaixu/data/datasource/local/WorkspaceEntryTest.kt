package com.kaixu.data.datasource.local

import com.kaixu.app.di.AppGraph
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.model.tasks.TaskDraft
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.RelationAction
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.model.workspaces.WorkspaceKind.COURSE
import com.kaixu.domain.model.workspaces.WorkspaceKind.PROJECT
import com.kaixu.domain.model.workspaces.WorkspaceStatus.ARCHIVED
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineFilter
import com.kaixu.domain.usecase.workspaces.WorkspaceDeadlineWindow
import com.kaixu.domain.validation.scheduling.ShanghaiTime
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class WorkspaceEntryTest {
    @Test fun localDirectoryOverviewAndResourcesKeepTheOriginalIdsAcrossReopen() = runBlocking {
        val root = Files.createTempDirectory("workspace-entry").toFile()
        val file = root.resolve("local.db")
        var database = openDesktopDatabase(file)
        var local = LocalDataSources(database)
        try {
            val graph = AppGraph(local)
            val cases = requireNotNull(graph.workspaceUseCases)
            val c = cases.create(COURSE, " 算法 ")
            val second = cases.create(COURSE, "离散")
            val p = cases.create(PROJECT, "算法", "初稿", c.id)
            val edited = cases.edit(p, "新名称", null, RelationAction.SET, second.id)
            assertFailsWith<IllegalStateException> { cases.edit(p, "过期", null) }
            assertEquals(p.id, local.workspaces.listProjectsForCourse(second.id).single().id)
            assertTrue(local.workspaces.listProjectsForCourse(c.id).isEmpty())
            val cleared = cases.edit(edited, edited.name, "独立", RelationAction.CLEAR)
            assertNull(cleared.linkedCourseId)
            val linked = cases.edit(cleared, cleared.name, "重新关联", RelationAction.SET, c.id)
            cases.archive(c.id)
            assertFailsWith<IllegalArgumentException> { cases.edit(linked, "改名", null, RelationAction.SET, c.id) }
            val kept = cases.edit(linked, linked.name, "保留原关联")
            assertEquals(c.id, kept.linkedCourseId)
            assertEquals(SyncState.LOCAL_ONLY, kept.syncState)
            val task = graph.taskUseCases.createFromDraft(TaskDraft("提交", workspaceId = p.id,
                deadline = TaskDeadline.DateOnly("2026-11-14")))
            graph.taskUseCases.createFromDraft(TaskDraft("窗口外", workspaceId = p.id,
                deadline = TaskDeadline.DateOnly("2026-11-15")))
            graph.taskUseCases.createFromDraft(TaskDraft("其他项目", workspaceId = second.id))
            val start = ShanghaiTime.atLocalDate("2026-11-02", 9 * 3_600_000L)
            val series = local.fixedEvents.createEvent(FixedEvent("recurring", "讨论", start, start + 3_600_000L,
                workspaceId = p.id, repeatWeekdays = setOf(1), repeatUntil = "2026-11-30"))
            val resource = local.resources.createResource(p.id, "笔记", null, ResourceKind.TEXT, textContent = "链接原文")
            val archived = cases.archive(p.id)
            assertEquals(listOf(second.id), cases.directory().map { it.id })
            assertEquals(setOf(c.id, p.id), cases.directory(ARCHIVED).map { it.id }.toSet())
            assertFails { cases.edit(archived, "不可编辑", null) }
            assertFails { cases.create(PROJECT, " 新名称 ") }
            assertFails { graph.taskUseCases.createFromDraft(TaskDraft("只读", workspaceId = p.id)) }
            assertFails { local.resources.createResource(p.id, "只读", null, ResourceKind.TEXT, textContent = "拒绝") }
            local.close()
            database = openDesktopDatabase(file)
            local = LocalDataSources(database)
            val reopened = AppGraph(local)
            val restored = requireNotNull(reopened.workspaceUseCases).restore(p.id)
            assertEquals(p.createdAt, restored.createdAt)
            assertEquals(c.id, restored.linkedCourseId)
            assertNull(restored.archivedAt)
            val window = WorkspaceDeadlineWindow("2026-11-08", 1_794_099_600_000L, "2026-11-15", 1_794_672_000_000L)
            val overview = requireNotNull(reopened.workspaceOverview)(
                restored.id, local.actorId, window, TaskStatus.TODO, WorkspaceDeadlineFilter.NEXT_SEVEN_DAYS,
            )
            assertEquals(2, overview.allTaskCount)
            assertEquals(task.id, overview.tasks.single().id)
            assertEquals(task.id, reopened.taskUseCases.getDetail(task.id)?.task?.id)
            assertEquals(series.id, overview.fixedEvents.single().id)
            assertEquals("2026-11-09", overview.recurringOccurrences.single().originalDate)
            assertEquals(resource, local.resources.listResourcesByWorkspace(p.id).single())
            assertEquals(resource, local.resources.findResourceById(resource.id))
            assertTrue(database.syncDao().outstanding().isEmpty())
            assertNull(local.sync)
        } finally {
            local.close()
            root.deleteRecursively()
        }
    }
}
