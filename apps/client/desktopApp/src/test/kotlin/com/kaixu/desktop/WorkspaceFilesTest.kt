package com.kaixu.desktop

import androidx.room.execSQL
import androidx.room.useWriterConnection
import com.kaixu.core.session.SpaceContext
import com.kaixu.app.di.AppGraph
import com.kaixu.data.datasource.EventResources
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.FixedEventNotes
import com.kaixu.domain.model.scheduling.FixedEventTarget
import com.kaixu.domain.model.scheduling.toDraft
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.desktop.app.ImportResult
import com.kaixu.desktop.app.PendingImports
import com.kaixu.desktop.app.WorkspaceFiles
import com.kaixu.desktop.presentation.ui.resources.filesFrom
import com.kaixu.desktop.presentation.ui.resources.filesFromDrop
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.dnd.DnDConstants.*
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

internal class FileSelection(private val files: List<File>) : Transferable {
    override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
    override fun getTransferData(flavor: DataFlavor): Any = files
}

class WorkspaceFilesTest {
    private val root = Files.createTempDirectory("kaixu-file-test").toFile()
    private val originals = root.resolve("originals").apply { mkdir() }
    private val copies = root.resolve("resources")
    private val file = root.resolve("test.db")
    private val database = openDesktopDatabase(file)
    private val sources = LocalDataSources(database)
    private val library = WorkspaceFiles(sources, copies)

    @After
    fun close() {
        database.close()
        root.deleteRecursively()
    }

    @Test
    fun deleteProtectsReferencesRollsBackOnMoveFailureAndRecoversInterruptedDeletes() = runBlocking {
        val id = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "共享资料").id
        val input = originals.resolve("资料.txt").apply { writeText("原文件") }
        library.importFile(id, input)
        val record = sources.resources.listResourcesByWorkspace(id).single()
        val copy = library.location(record)
        val staged = copies.resolve(".kaixu-delete-${record.id}").toPath()
        val task = sources.tasks.createTask(com.kaixu.domain.model.tasks.Task(title = "阅读", workspaceId = id))
        sources.resources.replaceTaskLinks(task.id, setOf(record.id))
        assertTrue(runCatching { library.delete(record) }.exceptionOrNull() is IllegalStateException)
        assertEquals(setOf(record.id), sources.resources.linkedResourceIds(task.id))
        assertEquals("原文件", Files.readString(copy))
        sources.resources.replaceTaskLinks(task.id, emptySet())

        Files.createDirectory(staged)
        assertTrue(runCatching { library.delete(record) }.exceptionOrNull() is java.io.IOException)
        assertEquals(record, sources.resources.findResourceById(record.id))
        assertEquals("原文件", Files.readString(copy))
        Files.delete(staged)

        Files.move(copy, staged)
        library.recoverPendingDeletes()
        assertEquals("原文件", Files.readString(copy))
        library.delete(record)
        assertFalse(Files.exists(copy))
        assertFalse(Files.exists(staged))
        assertNull(sources.resources.findResourceById(record.id))
        assertEquals("原文件", input.readText())
        Files.copy(input.toPath(), staged)
        library.recoverPendingDeletes()
        assertFalse(Files.exists(staged))
    }

    @Test
    fun failedEventBatchRollsBackFilesAndEdit() = runBlocking {
        val workspace = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "活动")
        val event = sources.fixedEvents.createEvent(
            FixedEvent(UUID.randomUUID().toString(), "原事件", 1_800_000_000_000, 1_800_003_600_000, workspaceId = workspace.id),
        )
        val input = originals.resolve("已选择.txt").apply { writeText("原件") }
        val result = runCatching {
            AppGraph(sources).fixedEventUseCases.update(
                FixedEventTarget.SingleOrSeries(event.id),
                event.toDraft().copy(title = "修改后", localNotes = FixedEventNotes(location = "C301")),
            ) { saved ->
                library.saveEventResources(saved.id, saved.workspaceId, EventResources(), listOf(input, originals.resolve("丢失.txt")))
            }
        }
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("丢失.txt"))
        library.recoverPendingImports()
        assertEquals(event, sources.fixedEvents.findEventById(event.id))
        assertEquals(EventResources(), sources.resources.eventResources(event.id))
        assertTrue(sources.resources.listResourcesByWorkspace(workspace.id).isEmpty())
        assertTrue(copies.listFiles()!!.isEmpty())
        assertEquals("原件", input.readText())
    }

    @Test
    fun importsCopiesAndPreservesIdentityWhenRenamedAndReopened() = runBlocking {
        val id = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "期末展示").id
        val input = originals.resolve("第 3 讲.pdf").apply { writeBytes(ByteArray(350_000) { it.toByte() }) }
        val expected = input.readBytes()
        assertEquals(ImportResult.ADDED, library.importFile(id, input))
        assertArrayEquals(expected, input.readBytes())
        val record = sources.resources.listResourcesByWorkspace(id).single()
        assertEquals(ResourceKind.FILE, record.kind)
        assertNull(record.url)
        assertNull(record.textContent)
        assertEquals(input.length(), record.file?.byteCount)
        assertEquals(input.name, record.file?.originalName)
        val updated = sources.resources.updateResource(record.id, "课堂讲义", "复习", ResourceKind.FILE,
            null, null, record.localRevision)
        assertEquals(ImportResult.DUPLICATE, library.importFile(id, input))
        assertEquals(1, copies.listFiles()!!.size)
        input.writeText("新版本")
        assertEquals(ImportResult.ADDED, library.importFile(id, input))
        input.delete()
        database.close()
        val reopened = openDesktopDatabase(file)
        try {
            val local = LocalDataSources(reopened)
            val rows = local.resources.listResourcesByWorkspace(id)
            val files = WorkspaceFiles(local, copies)
            assertEquals(2, rows.size)
            assertEquals(updated, rows.single { it.id == record.id })
            assertArrayEquals(expected, files.location(updated).toFile().readBytes())
            assertEquals("新版本", files.location(rows.single { it.id != record.id }).toFile().readText())
        } finally {
            reopened.close()
        }
    }

    @Test
    fun sameFileInTwoWorkspacesIsIndependentAndMissingCopyCanBeRestored() = runBlocking<Unit> {
        val a = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "算法").id
        val b = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "数据库").id
        val input = originals.resolve("笔记.txt").apply { writeText("原文") }
        for (id in listOf(a, b)) assertEquals(ImportResult.ADDED, library.importFile(id, input))
        val first = sources.resources.listResourcesByWorkspace(a).single()
        val second = sources.resources.listResourcesByWorkspace(b).single()
        assertNotEquals(first.id, second.id)
        Files.delete(library.location(first))
        assertEquals("原文", library.location(second).toFile().readText())
        assertEquals(ImportResult.RESTORED, library.importFile(a, input))
        assertEquals(first, sources.resources.listResourcesByWorkspace(a).single())
        assertEquals("原文", library.location(first).toFile().readText())
        assertThrows(IllegalArgumentException::class.java) {
            library.location(first.copy(id = "../outside"))
        }
    }

    @Test
    fun reimportingAfterAnExternalEditPreservesBothFiles() = runBlocking {
        val id = sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "论文").id
        val input = originals.resolve("摘要.txt").apply { writeText("初稿") }
        assertEquals(ImportResult.ADDED, library.importFile(id, input))
        val record = sources.resources.listResourcesByWorkspace(id).single()
        val copy = library.location(record).toFile().apply { writeText("改稿") }
        assertEquals(ImportResult.MODIFIED_COPY, library.importFile(id, input))
        assertEquals("初稿", input.readText())
        assertEquals("改稿", copy.readText())
        assertEquals(1, copies.listFiles()!!.size)
        assertEquals(record, sources.resources.listResourcesByWorkspace(id).single())
    }

    @Test
    fun rejectsFoldersArchivesAndInvalidFileRecordsAndCleansUpFailedWrites() = runBlocking {
        val id = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "课程").id
        val input = originals.resolve("实验.csv").apply { writeText("a,b") }
        assertTrue(runCatching { library.importFile(id, originals) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching {
            sources.resources.createResource(id, "伪造", null, ResourceKind.FILE)
        }.exceptionOrNull() is IllegalArgumentException)
        sources.workspaces.archiveWorkspace(id)
        assertTrue(runCatching { library.importFile(id, input) }.exceptionOrNull() is IllegalStateException)
        sources.workspaces.restoreWorkspace(id)
        database.useWriterConnection {
            it.execSQL("CREATE TRIGGER reject_file BEFORE INSERT ON resources BEGIN SELECT RAISE(ABORT, 'blocked'); END")
        }
        assertTrue(runCatching { library.importFile(id, input) }.isFailure)
        assertEquals(0, copies.listFiles().orEmpty().size)
        assertEquals("a,b", input.readText())
        assertTrue(sources.resources.listResourcesByWorkspace(id).isEmpty())
    }

    @Test
    fun switchingSpaceBeforeRegistrationDiscardsOnlyThePendingCopy() = runBlocking {
        val id = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "课程").id
        val input = originals.resolve("作业.txt").apply { writeText("草稿") }
        sources.invalidate()
        val result = runCatching { library.importFile(id, input) }
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertTrue(copies.listFiles().orEmpty().isEmpty())
        assertEquals("草稿", input.readText())
        assertTrue(database.resourceDao().listByWorkspace(id).isEmpty())
    }

    @Test
    fun reopeningCleansOnlyInterruptedImportsAndKeepsCommittedCopies() = runBlocking<Unit> {
        val local = root.resolve("local").apply { mkdir() }
        val resources = local.resolve("resources")
        val first = LocalDataSources(openDesktopDatabase(local.resolve("kaixu.db")))
        val workspace = first.workspaces.createWorkspace(WorkspaceKind.COURSE, "计算机网络")
        val source = originals.resolve("实验.pdf").apply { writeText("原件") }
        val files = WorkspaceFiles(first, resources)
        files.importFile(workspace.id, source)
        val saved = first.resources.listResourcesByWorkspace(workspace.id).single()
        first.close()

        val pending = PendingImports(resources.toPath())
        val orphan = UUID.randomUUID().toString()
        val partial = resources.resolve(orphan).resolve(source.name)
        val unrelated = resources.resolve(UUID.randomUUID().toString()).apply { mkdir() }
            .resolve("个人笔记").apply { writeText("保留") }
        // 模拟复制中止，以及 Room 已提交、进程尚未来得及移除标记的两种磁盘状态。
        for (id in listOf(orphan, saved.id)) {
            val interrupted = runCatching {
                pending.track<Unit>(id, source.name) {
                    if (id == orphan) {
                        partial.parentFile.mkdir()
                        partial.writeText("未完成")
                    }
                    error("模拟进程中断")
                }
            }
            assertEquals("模拟进程中断", interrupted.exceptionOrNull()?.message)
        }
        val host = DesktopAppContainer(root = root)
        try {
            val space = withTimeout(10000) { host.state.filterIsInstance<DesktopSpace>().first() }
            assertFalse(partial.parentFile.exists())
            assertEquals("原件", files.location(saved).toFile().readText())
            assertEquals("原件", source.readText())
            assertEquals("保留", unrelated.readText())
            assertEquals(saved, space.sources.resources.findResourceById(saved.id))
            assertEquals(2, resources.listFiles()!!.size)
        } finally {
            host.shutdown()
        }
    }

    @Test
    fun recoverySkipsActiveImportsAndFailsClosedWhenDatabaseIsUnavailable() = runBlocking<Unit> {
        copies.mkdir()
        val pending = PendingImports(copies.toPath())
        val id = UUID.randomUUID().toString()
        val part = copies.resolve(id).resolve("资料.txt")
        val stopped = runCatching {
            pending.track<Unit>(id, part.name) {
                part.parentFile.mkdir()
                part.writeText("正在导入")
                library.recoverPendingImports()
                assertEquals("正在导入", part.readText())
                error("模拟中断")
            }
        }
        assertEquals("模拟中断", stopped.exceptionOrNull()?.message)
        pending.recover { error("数据库不可读") }
        assertEquals("正在导入", part.readText())
        library.recoverPendingImports()
        library.recoverPendingImports()
        assertTrue(copies.listFiles()!!.isEmpty())
    }

    @Test
    fun dropNegotiatesCopyBeforeReadingAndIgnoresMoveOnlySources() {
        val files = listOf(originals.resolve("作业.pdf"), originals.resolve("代码.zip"))
        var action = ACTION_NONE
        val result = filesFromDrop(ACTION_COPY_OR_MOVE, { action = it }) {
            assertEquals(ACTION_COPY, action)
            FileSelection(files)
        }
        assertEquals(files, result)
        assertTrue(filesFromDrop(ACTION_MOVE, { error("不能接受移动") }) {
            error("不能读取只支持移动的来源")
        }.isEmpty())
    }

    @Test
    fun refusesAccountSpaceAndOnlyAcceptsFileListTransfers() {
        val account = LocalDataSources(database, SpaceContext.account("91f6f017-2877-44ae-9161-ca107b037815", 1))
        assertThrows(IllegalArgumentException::class.java) { WorkspaceFiles(account, copies) }
        assertTrue(filesFrom(StringSelection("C:/file.txt")).isEmpty())
        val files = listOf(originals.resolve("a.pdf"), originals.resolve("b.txt"))
        assertEquals(files, filesFrom(FileSelection(files)))
    }
}
