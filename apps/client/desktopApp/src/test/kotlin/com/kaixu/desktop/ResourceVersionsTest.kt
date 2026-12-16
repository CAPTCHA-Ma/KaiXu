package com.kaixu.desktop

import com.kaixu.app.di.AppGraph
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.sync.*
import com.kaixu.desktop.app.WorkspaceFiles
import com.kaixu.desktop.sync.*
import com.kaixu.domain.model.resources.*
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

private fun id80() = UUID.randomUUID().toString()

internal suspend fun testSession(name: String, port: Int): DesktopSession {
    val api = DesktopApi("http://127.0.0.1:$port/api/v1") { id80() }
    val email = id80() + "@example.test"
    val password = "Ab9!" + id80()
    api.send("/auth/register", buildJsonObject {
        put("email", email)
        put("password", password)
        put("displayName", name)
        put("deviceId", id80())
    })
    return api.login(email, password)
}

internal suspend fun share(owner: DesktopSession, member: DesktopSession, scope: ResourceScope) {
    val workspace = scope.workspace
    owner.confirmSharing(workspace.id, requireNotNull(workspace.serverVersion), scope.revision)
    member.acceptInvitation(owner.createInvitation(workspace.id).getValue("token").jsonPrimitive.content)
}

internal suspend fun removeMember(owner: DesktopSession, member: DesktopSession, workspace: String) {
    val members = owner.listMembers(workspace).getValue("items").jsonArray
    val membership = members.single { it.jsonObject["userId"] == JsonPrimitive(member.account) }
    owner.removeMember(workspace, member.account, membership.jsonObject.getValue("membershipId").jsonPrimitive.content)
}

private suspend fun expectProblem(status: Int, code: String, block: suspend () -> Unit): SyncProblem {
    try {
        block()
        error("Expected server rejection")
    } catch (e: SyncProblem) {
        assertEquals(status, e.status)
        assertEquals(code, e.code)
        return e
    }
}

class ResourceVersionsTest {
    @Test fun boundaryAndSafeDestination() = runBlocking {
        val root = Files.createTempDirectory("attachment-files").toFile()
        try {
            val file = root.resolve("source.txt")
            file.writeBytes(ByteArray(MAX_RESOURCE_BYTES))
            assertEquals(MAX_RESOURCE_BYTES, WorkspaceFiles.readUpload(file).size)
            file.appendBytes(byteArrayOf(1))
            assertTrue(runCatching { WorkspaceFiles.readUpload(file) }.exceptionOrNull() is ResourceFileError)
            file.writeText("source")
            val data = "result".toByteArray()
            val metadata = ResourceFile("result.txt", data.size.toLong(), WorkspaceFiles.digest(data))
            val path = root.resolve("result.txt")
            assertTrue(runCatching { WorkspaceFiles.saveDownload(file, metadata, data) }.isFailure)
            assertEquals("source", file.readText())
            assertTrue(runCatching { WorkspaceFiles.saveDownload(path, metadata, file.readBytes()) }.isFailure)
            assertFalse(path.exists())
            WorkspaceFiles.saveDownload(path, metadata, data)
            assertArrayEquals(data, path.readBytes())
            assertEquals(2, root.listFiles()!!.size)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun signedPathsCannotRedirectBearer() = runBlocking {
        val api = DesktopApi("http://127.0.0.1:1/api/v1")
        val id = id80()
        for (prefix in listOf("https://invalid.example", "//invalid.example", "/api/v1/..", "/unrelated")) {
            val error = runCatching {
                api.transfer(id, "$prefix/attachments/$id/content?ticket=example", "example", null)
            }.exceptionOrNull()
            assertEquals("附件传输未完成", error?.message)
        }
    }

    @Test fun twoAccountsTwoReplicas() {
        assumeTrue(System.getenv("KAIXU_RESOURCE_TEST") == "1")
        runBlocking {
            val owner = testSession("林老师", 58280)
            val member = testSession("陈同学", 58281)
            val root = Files.createTempDirectory("k11").toFile()
            val dbA = openDesktopDatabase(root.resolve("owner/kaixu.db"))
            val dbB = openDesktopDatabase(root.resolve("member/kaixu.db"))
            val a = LocalDataSources(dbA, SpaceContext.account(owner.account, 1))
            val b = LocalDataSources(dbB, SpaceContext.account(member.account, 2))
            val aa = ResourceClient(a, owner) { true }
            val bb = ResourceClient(b, member) { true }
            val sa = aa.sync
            val sb = bb.sync
            try {
                val graph = AppGraph(a)
                val space = a.workspaces.createWorkspace(WorkspaceKind.PROJECT, "协作资料")
                val personal = a.workspaces.createWorkspace(WorkspaceKind.PROJECT, "个人项目")
                val note = a.resources.createResource(personal.id, "个人笔记", null, ResourceKind.TEXT, textContent = "私人内容")
                val wid = space.id
                val t1 = graph.taskUseCases.create(Task(title = "审阅", workspaceId = wid))
                val t2 = graph.taskUseCases.create(Task(title = "排版", workspaceId = wid))
                assertEquals(SyncResult.COMPLETE, sa.synchronize(owner, 1))
                share(owner, member, sa.resourceScopes.value.getValue(wid))
                aa.refresh()
                bb.refresh()
                assertFalse(personal.id in sb.resourceScopes.value)
                assertNull(b.resources.findResourceById(note.id))
                assertTrue(runCatching { ResourceClient(a, member) { true } }.isFailure)
                val sharedNote = aa.save(wid, null, "协作笔记", null, ResourceKind.TEXT, null, "初稿")
                bb.refresh()
                val draft = sb.resourceScopes.value.getValue(wid).records.getValue(sharedNote.id)
                bb.save(wid, draft, "协作笔记", null, ResourceKind.TEXT, null, "第二稿")
                aa.refresh()
                assertEquals("第二稿", a.resources.findResourceById(sharedNote.id)?.textContent)
                assertEquals(owner.account, a.resources.findResourceById(sharedNote.id)?.createdBy)

                val first = root.resolve("文稿.txt").apply { writeText("v1") }
                val initial = Upload(first)
                val id = initial.id
                fun record(sync: AccountSync) = sync.resourceScopes.value.getValue(wid).records.getValue(id)
                aa.upload(wid, initial)
                aa.upload(wid, initial)
                assertEquals(SyncResult.COMPLETE, sb.synchronize(member, 1))
                val one = bb.history(record(sb)).single()
                assertEquals(owner.account, record(sb).resource.createdBy)
                assertEquals(owner.account, one.uploaderId)
                assertEquals("林老师", one.uploader)
                assertEquals(one.id, record(sb).currentAttachmentId)
                assertEquals(1, one.version)

                val second = root.resolve("排版.txt").apply { writeBytes(ByteArray(MAX_RESOURCE_BYTES) { 42 }) }
                val attempt = Upload(second, id)
                val path = "/resources/$id/attachments"
                val body = buildJsonObject {
                    put("fileName", second.name)
                    put("contentType", "text/plain")
                    put("sizeBytes", second.length())
                    put("sha256", WorkspaceFiles.digest(second.readBytes()))
                }
                val slot = member.authed("$path:presign", body, "POST", attempt.key)
                val allocated = slot.getValue("attachmentId").jsonPrimitive.content
                expectProblem(409, "CHECKSUM_MISMATCH") {
                    member.transfer(allocated, slot.getValue("uploadUrl").jsonPrimitive.content, byteArrayOf(42))
                }
                second.appendBytes(byteArrayOf(42))
                assertTrue(runCatching { bb.upload(wid, attempt) }.exceptionOrNull() is ResourceFileError)
                second.writeText("changed")
                expectProblem(409, "OPERATION_ID_REUSED") { bb.upload(wid, attempt) }
                assertEquals(one, bb.history(record(sb)).single())
                second.writeBytes(ByteArray(MAX_RESOURCE_BYTES) { 42 })
                bb.upload(wid, attempt)
                bb.upload(wid, attempt)
                aa.refresh()
                val two = aa.history(record(sa)).first()
                assertEquals(allocated, two.id)
                assertEquals(member.account, two.uploaderId)
                assertEquals("陈同学", two.uploader)
                assertEquals(2, two.version)
                assertEquals(MAX_RESOURCE_BYTES.toLong(), two.file.byteCount)
                assertEquals(two.id, record(sa).currentAttachmentId)

                // 成员离线排队删除后，另一账号新增引用，服务端拒删并恢复本地记录。
                val row = requireNotNull(b.resources.findResourceById(id))
                b.resources.deleteResource(id, row.localRevision)
                aa.link(record(sa), t1.id, true)
                aa.link(record(sa), t1.id, true)
                assertEquals(SyncResult.REVIEW, sb.synchronize(member, 1))
                assertTrue(record(sb).deleteRejected)
                assertEquals(setOf(t1.id), record(sb).linkedTaskIds)
                assertNotNull(b.resources.findResourceById(id))
                assertEquals(two.id, record(sb).currentAttachmentId)

                bb.link(record(sb), t2.id, true)
                assertEquals(setOf(t1.id, t2.id), record(sb).linkedTaskIds)
                val linked = requireNotNull(b.resources.findResourceById(id))
                assertTrue(runCatching { b.resources.deleteResource(id, linked.localRevision) }
                    .exceptionOrNull() is IllegalStateException)
                val denied = expectProblem(409, "RESOURCE_IN_USE") { bb.delete(record(sb)) }
                assertEquals(record(sb).linkedTaskIds, denied.linkedTaskIds)
                bb.link(record(sb), t1.id, false)
                assertEquals(setOf(t2.id), record(sb).linkedTaskIds)
                assertEquals(2, bb.history(record(sb)).size)

                val restore = Restore(one)
                bb.restore(record(sb), restore)
                bb.restore(record(sb), restore)
                assertEquals(SyncResult.COMPLETE, sa.synchronize(owner, 1))
                val history = aa.history(record(sa))
                assertEquals(listOf(3, 2, 1), history.map { it.version })
                assertEquals(record(sa).currentAttachmentId, history.single { it.current }.id)
                assertEquals(member.account, history.first().uploaderId)
                assertEquals(one.file, history.first().file)
                for (version in history) {
                    val dest = root.resolve("download-${version.version}.txt")
                    aa.download(record(sa), version, dest)
                    assertEquals(-1L, Files.mismatch(if (version.version == 2) second.toPath() else first.toPath(), dest.toPath()))
                }

                val offline = object : SyncRemote by owner {
                    override suspend fun verify(): String = throw SocketTimeoutException()
                }
                assertEquals(SyncResult.UNAVAILABLE, sa.synchronize(offline))
                assertNull(a.resources.findResourceById(id))
                assertEquals("个人笔记", a.resources.findResourceById(note.id)?.name)
                assertNull(a.resources.findResourceById(note.id)?.textContent)
                assertNotNull(dbA.syncDao().resource(id))
                assertEquals(SyncResult.NEED_LOGIN, sa.synchronize(member))
                aa.refresh()
                assertEquals(setOf(t2.id), record(sa).linkedTaskIds)
                expectProblem(403, "FORBIDDEN") { sa.resourceRequest(owner, wid) { throw SyncProblem(403, "FORBIDDEN") } }
                assertNotNull(dbA.syncDao().resource(id))
                aa.refresh()
                val held = record(sb)
                removeMember(owner, member, wid)
                val target = root.resolve("refused.txt")
                expectProblem(403, "MEMBERSHIP_REVOKED") { bb.download(held, one, target) }
                assertFalse(target.exists())
                assertNull(dbB.syncDao().resource(id))
                assertNull(b.workspaces.findWorkspaceById(wid))
                expectProblem(403, "MEMBERSHIP_REVOKED") { bb.history(held) }
                expectProblem(403, "MEMBERSHIP_REVOKED") {
                    member.authed("/resources/$id?baseVersion=${held.version}", method = "DELETE", idempotencyKey = id80())
                }
                expectProblem(403, "MEMBERSHIP_REVOKED") {
                    member.authed("$path/1:restore", method = "POST", idempotencyKey = restore.key)
                }
                aa.refresh()
                assertEquals(history, aa.history(record(sa)))
                aa.download(record(sa), one, root.resolve("owner-retained.txt"))
                aa.link(record(sa), t2.id, false)
                aa.delete(record(sa))
                assertNull(a.resources.findResourceById(id))
                assertEquals("v1", first.readText())
            } finally {
                a.close()
                b.close()
                root.deleteRecursively()
            }
        }
    }
}
