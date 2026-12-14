package com.kaixu.desktop

import androidx.room.execSQL
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import com.kaixu.core.session.SpaceMode
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.DesktopSpace
import com.kaixu.desktop.app.DesktopSpaceState
import com.kaixu.domain.model.workspaces.WorkspaceKind.COURSE
import com.kaixu.domain.model.workspaces.WorkspaceKind.PROJECT
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

internal const val ACCOUNT_A = "d20523f7-bc61-4469-860c-5ab2dbb435a4"
internal const val ACCOUNT_B = "8cf8a740-0755-4e1a-b52a-7c6bd13f194a"

class DesktopSpaceTest {
    private val root = Files.createTempDirectory("kaixu-spaces").toFile()
    private val events = Channel<String?>()
    private val host = DesktopAppContainer(events.receiveAsFlow(), root)

    @After fun close() {
        runBlocking { host.shutdown() }
        assertTrue(root.deleteRecursively())
    }

    private suspend fun mounted(id: String?, after: Long = 0) =
        host.state.filterIsInstance<DesktopSpace>().first { it.context.accountId == id && it.context.generation > after }

    private suspend fun switch(id: String?): DesktopSpace {
        val generation = (host.state.value as? DesktopSpace)?.context?.generation ?: 0
        events.send(id)
        return mounted(id, generation)
    }

    private suspend fun rejected(call: suspend () -> Unit) {
        try {
            call()
            fail("旧挂载必须拒绝新调用")
        } catch (_: CancellationException) {
            // 过期空间
        }
    }

    @Test fun localAndAccountsKeepTheirOwnRecordsAcrossLogoutAndRebinding() = runBlocking {
        withTimeout(30_000) {
            val local = mounted(null)
            assertEquals(SpaceMode.LOCAL, local.context.mode)
            val course = local.sources.workspaces.createWorkspace(COURSE, "独立课程")
            val project = local.sources.workspaces.createWorkspace(PROJECT, "独立项目", linkedCourseId = course.id)
            assertTrue(root.resolve("local/kaixu.db").isFile)
            events.send(ACCOUNT_A.uppercase())
            val a = mounted(ACCOUNT_A)
            assertEquals(SpaceMode.ACCOUNT, a.context.mode)
            assertTrue(a.sources.workspaces.listWorkspaces(null).isEmpty())
            val own = a.sources.workspaces.createWorkspace(PROJECT, "甲的项目")
            assertEquals(ACCOUNT_A, own.ownerUserId)
            assertEquals(ACCOUNT_A, a.graph.taskRepository.ownerUserId)
            val b = switch(ACCOUNT_B)
            assertNull(b.sources.workspaces.findWorkspaceById(own.id))
            assertTrue(b.sources.workspaces.listWorkspaces(null).isEmpty())
            val theirs = b.sources.workspaces.createWorkspace(PROJECT, "乙的项目")
            assertEquals(ACCOUNT_B, theirs.ownerUserId)
            assertEquals(setOf(course, project), switch(null).sources.workspaces.listWorkspaces().toSet())
            val again = switch(ACCOUNT_A)
            assertEquals(listOf(own), again.sources.workspaces.listWorkspaces())
            val rebound = switch(ACCOUNT_A)
            assertTrue(rebound.context.generation > again.context.generation)
            rejected { again.sources.workspaces.archiveWorkspace(own.id) }
            assertEquals(own, rebound.sources.workspaces.findWorkspaceById(own.id))
            assertEquals(theirs, switch(ACCOUNT_B).sources.workspaces.listWorkspaces().single())
        }
    }

    @Test fun staleQueryAndSubscriptionCannotPublishEvenWhenCancellationIsIgnored() = runBlocking {
        withTimeout(30_000) {
            val a = switch(ACCOUNT_A)
            val messages = MutableSharedFlow<String>()
            val queryReady = CompletableDeferred<Unit>()
            val subscriptionReady = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val displayed = mutableListOf<String>()
            a.sources.workspaces.createWorkspace(PROJECT, "甲的迟到结果")
            val query = a.scope.launch {
                val result = a.sources.workspaces.listWorkspaces().single()
                withContext(NonCancellable) {
                    queryReady.complete(Unit)
                    release.await()
                    host.publishIfCurrent(a) { displayed += result.name }
                }
            }
            val subscription = a.scope.launch {
                messages.collect { result ->
                    withContext(NonCancellable) {
                        subscriptionReady.complete(Unit)
                        release.await()
                        host.publishIfCurrent(a) { displayed += result }
                    }
                }
            }
            try {
                messages.subscriptionCount.first { it == 1 }
                messages.emit("甲的迟到进度")
                subscriptionReady.await()
                queryReady.await()
                val b = switch(ACCOUNT_B)
                host.publishIfCurrent(b) { displayed += "乙" }
                rejected { a.sources.tasks.listTasks() }
                rejected { a.sources.workspaces.createWorkspace(PROJECT, "旧点击") }
                release.complete(Unit)
                query.join()
                subscription.join()
                assertTrue(query.isCancelled && subscription.isCancelled)
                assertEquals(0, messages.subscriptionCount.value)
                assertEquals(listOf("乙"), displayed)
                assertTrue(b.sources.workspaces.listWorkspaces().isEmpty())
            } finally {
                release.complete(Unit)
            }
        }
    }

    @Test fun logoutDrainsTransactionBeforeCloseAndKeepsPendingRowInOriginalAccount() = runBlocking {
        withTimeout(30_000) {
            val file = root.resolve("accounts/$ACCOUNT_A/kaixu.db")
            val seed = openDesktopDatabase(file)
            try {
                seed.useWriterConnection {
                    it.execSQL("""
                        INSERT INTO sync_outbox (operation_id,scope_key,entity_type,entity_id,operation_type,
                            local_revision,payload_json,created_at,updated_at)
                        VALUES ('op-a','workspace:p','WORKSPACE','p','WORKSPACE_UPDATE',1,'{}',1,1)
                    """)
                }
            } finally {
                seed.close()
            }
            val a = switch(ACCOUNT_A)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val transaction = a.scope.launch(Dispatchers.Default) {
                a.sources.writeTransaction {
                    val course = a.sources.workspaces.createWorkspace(COURSE, "退出前")
                    entered.complete(Unit)
                    release.await()
                    a.sources.workspaces.createWorkspace(PROJECT, "退出时", linkedCourseId = course.id)
                }
            }
            try {
                entered.await()
                events.send(null)
                host.state.first { it == DesktopSpaceState.Switching }
                rejected { a.sources.workspaces.listWorkspaces() }
                rejected { a.sources.writeTransaction { error("不应进入新事务") } }
                assertFalse(transaction.isCompleted)
                assertEquals(DesktopSpaceState.Switching, host.state.value)
            } finally {
                release.complete(Unit)
            }
            transaction.join()
            assertTrue(mounted(null).sources.workspaces.listWorkspaces().isEmpty())
            assertTrue(switch(ACCOUNT_B).sources.workspaces.listWorkspaces().isEmpty())
            val restored = switch(ACCOUNT_A).sources.workspaces.listWorkspaces()
            assertEquals(setOf("退出前", "退出时"), restored.map { it.name }.toSet())
            assertEquals(restored.single { it.kind == COURSE }.id, restored.single { it.kind == PROJECT }.linkedCourseId)
            host.shutdown()
            assertEquals(3, pending(file).size)
            assertTrue("op-a" in pending(file))
            assertTrue(pending(root.resolve("accounts/$ACCOUNT_B/kaixu.db")).isEmpty())
            assertTrue(pending(root.resolve("local/kaixu.db")).isEmpty())
        }
    }

    private suspend fun pending(file: File): List<String> {
        val db = openDesktopDatabase(file)
        return try {
            db.useReaderConnection { connection ->
                connection.usePrepared("SELECT operation_id FROM sync_outbox WHERE status='PENDING'") { rows ->
                    buildList { while (rows.step()) add(rows.getText(0)) }
                }
            }
        } finally {
            db.close()
        }
    }

    @Test fun shutdownDuringDrainDiscardsQueuedLoginAndWaitsForTheWriter() = runBlocking {
        withTimeout(30_000) {
            val a = switch(ACCOUNT_A)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val writer = a.scope.launch(Dispatchers.Default) {
                a.sources.writeTransaction {
                    entered.complete(Unit)
                    release.await()
                    a.sources.workspaces.createWorkspace(PROJECT, "关闭时保存")
                }
            }
            try {
                entered.await()
                events.send(ACCOUNT_B)
                host.state.first { it == DesktopSpaceState.Switching }
                val close = async { host.shutdown() }
                host.state.first { it == DesktopSpaceState.Closed }
                assertFalse(close.isCompleted)
                release.complete(Unit)
                close.await()
            } finally {
                release.complete(Unit)
            }
            writer.join()
            assertFalse(root.resolve("accounts/$ACCOUNT_B/kaixu.db").exists())
            val db = openDesktopDatabase(root.resolve("accounts/$ACCOUNT_A/kaixu.db"))
            try {
                assertEquals("关闭时保存", db.workspaceDao().list(null).single().name)
            } finally {
                db.close()
            }
        }
    }

    @Test fun invalidIdentityAndFailedOpenStayLockedAndClosedHostRejectsLateEvents() = runBlocking {
        withTimeout(30_000) {
            val a = switch(ACCOUNT_A)
            events.send("../local")
            host.state.first { it == DesktopSpaceState.Failed }
            rejected { a.sources.workspaces.listWorkspaces() }
            val blocker = root.resolve("accounts/$ACCOUNT_B")
            blocker.writeText("不可作为目录")
            events.send(ACCOUNT_B)
            withContext(Dispatchers.Main) { }
            host.state.first { it == DesktopSpaceState.Failed }
            assertTrue(blocker.delete())
            withContext(Dispatchers.Main) { host.retry() }
            val b = mounted(ACCOUNT_B)
            host.shutdown()
            assertEquals(DesktopSpaceState.Closed, host.state.value)
            assertFalse(events.trySend(ACCOUNT_A).isSuccess)
            rejected { b.sources.workspaces.listWorkspaces() }
        }
    }
}
