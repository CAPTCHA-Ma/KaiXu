package com.kaixu.desktop

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.presentation.viewmodel.sources.fileMessage
import com.kaixu.desktop.sync.*
import java.io.File
import java.net.http.HttpClient
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CandidateFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private val target get() = File(folder.root, "saved.txt")
    private fun noFiles() = assertTrue(folder.root.listFiles()!!.isEmpty())

    private suspend fun CandidateFileServer.fetch(item: Candidate = candidate, path: File = target) =
        repo.transferCandidateFile(item, item.attachments.first(), if (platform == "CANVAS") path else null)

    @Test
    fun unsupportedHardLinksFailClosedAndRemoveTemporaryFiles() = runBlocking {
        CandidateFileServer().use { server ->
            val request = server.fileRequest()
            HttpClient.newHttpClient().use { client ->
                for (exception in listOf(UnsupportedOperationException(), FileSystemException("PRIVATE"))) {
                    val failure = runCatching {
                        saveCanvasDownload(client, request, target, { true }) { _, temp ->
                            check(temp.toFile().length() == 3L)
                            throw exception
                        }
                    }.exceptionOrNull()
                    assertTrue(failure?.javaClass?.simpleName, failure is CanvasPublishFailed)
                    assertTrue("硬链接" in (failure as CanvasPublishFailed).fileMessage(true))
                    noFiles()
                }
            }
        }
        assertTrue("硬链接" in SyncProblem(503, "SOURCE_BLOCKED").fileMessage(false))
    }

    @Test
    fun exactLimitWithAndWithoutLengthAndStaleDisplaySize() = runBlocking {
        CandidateFileServer().use { server ->
            assertFalse(server.candidate.toString().contains("PRIVATE"))
            for (length in listOf(0L, MAX_RESOURCE_BYTES.toLong())) {
                server.download = { binary(MAX_RESOURCE_BYTES, length) }
                assertNull(server.fetch())
                assertEquals(MAX_RESOURCE_BYTES.toLong(), target.length())
                assertEquals(listOf(target), folder.root.listFiles()!!.toList())
                assertTrue(target.delete())
            }
            assertEquals(listOf(server.filePath, server.filePath), server.calls)
        }
    }

    @Test
    fun overflowShortReadWrongMediaAndRedirectCannotPublishOrFollow() = runBlocking {
        CandidateFileServer().use { server ->
            for (length in listOf(0L, MAX_RESOURCE_BYTES + 1L)) {
                server.download = { binary(MAX_RESOURCE_BYTES + 1, length) }
                val failure = runCatching { server.fetch() }.exceptionOrNull() as SyncProblem
                assertEquals(413, failure.status)
                noFiles()
            }
            server.download = { binary(12, 13) }
            assertTrue(runCatching { server.fetch() }.isFailure)
            noFiles()
            server.download = { json("""{"detail":"PRIVATE"}""") }
            assertTrue(runCatching { server.fetch() }.isFailure)
            noFiles()
            server.download = {
                responseHeaders.add("Location", server.base + "/sources")
                sendResponseHeaders(302, -1)
            }
            val redirected = runCatching { server.fetch() }.exceptionOrNull() as SyncProblem
            assertEquals(302, redirected.status)
            noFiles()
            assertEquals(List(5) { server.filePath }, server.calls)
        }
    }

    @Test
    fun onlyExpectedRootCanonicalSourceAndPositiveFileIdReachNetwork() = runBlocking {
        CandidateFileServer().use { server ->
            for (base in listOf(server.base + "/x", server.base + "?x", server.base + "#x",
                server.base.replace("://", "://x@"), server.base.replace("/api", "/x/../api"))) {
                val api = DesktopApi(base, syntheticSources = true)
                assertTrue(runCatching {
                    api.downloadCanvas(server.sourceId, "42", target, "synthetic") { true }
                }.isFailure)
            }
            assertTrue(runCatching {
                DesktopApi(server.base).downloadCanvas(server.sourceId, "42", target, "synthetic") { true }
            }.isFailure)
            val item = server.candidate
            val poisoned = Json.parseToJsonElement(server.detail.toString()
                .replace("\"42\"", "\"42?verifier=PRIVATE\"")
                .replace("text/plain", "text/plain?verifier=PRIVATE")).jsonObject.candidate(null)
            assertFalse(poisoned.toString().contains("PRIVATE"))
            assertTrue(runCatching { server.fetch(poisoned) }.isFailure)
            for (id in listOf("0", "01", "1".repeat(21), "42?verifier=PRIVATE", "%2f", "../", "１２", "#", null)) {
                val file = item.attachments.single().copy(sourceId = id)
                assertTrue(runCatching { server.fetch(item.copy(attachments = listOf(file))) }.isFailure)
            }
            for (source in listOf(null, "1-2-3-4-5", "bad", server.sourceId + "/x")) {
                assertTrue(runCatching { server.fetch(item.copy(sourceId = source)) }.isFailure)
            }
            for (name in listOf("CON.txt", "a:stream", "../private.txt", "test.", "a?verifier=PRIVATE")) {
                val file = item.attachments.single().copy(name = name)
                assertTrue(runCatching { server.fetch(item.copy(attachments = listOf(file))) }.isFailure)
            }
            assertTrue(server.calls.isEmpty())
            noFiles()
        }
    }

    @Test
    fun existingFileAndFileCreatedDuringStreamAreNotReplaced() = runBlocking {
        CandidateFileServer().use { server ->
            target.writeText("original")
            assertTrue(runCatching { server.fetch() }.exceptionOrNull() is FileAlreadyExistsException)
            assertTrue(server.calls.isEmpty())
            assertEquals("original", target.readText())
            assertTrue(target.delete())
            server.download = {
                target.writeText("other")
                binary(3)
            }
            assertTrue(runCatching { server.fetch() }.exceptionOrNull() is FileAlreadyExistsException)
            assertEquals("other", target.readText())
            assertEquals(listOf(target), folder.root.listFiles()!!.toList())
        }
    }

    @Test
    fun cancellingBlockedReadOrLosingSessionCleansTemporaryFile() = runBlocking {
        for (loseMount in listOf(false, true)) CandidateFileServer().use { server ->
            val release = CountDownLatch(1)
            server.download = {
                responseHeaders.add("Content-Type", "application/octet-stream")
                sendResponseHeaders(200, 0)
                responseBody.write(7)
                responseBody.flush()
                release.await(10, TimeUnit.SECONDS)
            }
            val job = launch { server.fetch() }
            try {
                withTimeout(5_000) {
                    while (folder.root.listFiles()!!.none { it.extension == "part" && it.length() > 0 }) delay(20)
                }
                if (loseMount) {
                    server.current = false
                    release.countDown()
                } else job.cancel()
                withTimeout(4_000) { job.join() }
                assertTrue(job.isCancelled)
                noFiles()
            } finally {
                release.countDown()
            }
        }
    }

    @Test
    fun problemCodesAreReadableWithoutUntrustedMessagesOrFiles() = runBlocking {
        CandidateFileServer().use { server ->
            for ((http, code, hint) in listOf(
                Triple(400, "VALIDATION_FAILED", "核对"), Triple(401, "UNAUTHENTICATED", "登录"),
                Triple(403, "FORBIDDEN", "权限"), Triple(404, "NOT_FOUND", "不可用"),
                Triple(409, "SOURCE_REVOKED", "撤销"), Triple(409, "SOURCE_PAUSED", "暂停"),
                Triple(409, "JOB_CHANGED", "刷新"), Triple(413, "SOURCE_LIMIT_EXCEEDED", "20 MiB"),
                Triple(503, "SOURCE_NOT_CONFIGURED", "配置"), Triple(503, "SOURCE_AUTH_FAILED", "重新授权"),
                Triple(503, "SOURCE_UNAVAILABLE", "连接"), Triple(503, "INVALID_SOURCE_DATA", "无效"),
            )) {
                server.download = { json("""{"code":"$code","detail":"PRIVATE"}""", http) }
                val error = runCatching { server.fetch() }.exceptionOrNull() as SyncProblem
                assertEquals(code, error.code)
                assertTrue(code, error.fileMessage(true).contains(hint))
                assertFalse(error.fileMessage(true).contains("PRIVATE"))
                noFiles()
            }
        }
    }

    @Test
    fun weChatUsesOnlyTheSenderAndFourOriginalIdentifiers() = runBlocking {
        CandidateFileServer("WECHAT").use { server ->
            assertEquals(FileState.VERIFIED, server.fetch())
            assertEquals(listOf("/api/v1/sources/${server.sourceId}/status", "/v1/WECHAT/status",
                "/v1/WECHAT/receive"), server.calls)
            val body = JsonObject(server.receipts.single() - "requestId")
            assertEquals(Json.parseToJsonElement("""
                {"accountId":"example","groupId":"g1","memberIds":["u1"],"days":7,
                 "messageId":"m1","sourceAttachmentId":"f1","allowUiDownload":false}
            """), body)
            noFiles()
        }
    }

    @Test
    fun retiredFilesAreMetadataOnlyEvenWithCompleteLocatorsOrDeletedSource() = runBlocking {
        CandidateFileServer("QQ").use { server ->
            val candidate = server.candidate
            val file = candidate.attachments.single()
            for (item in listOf(candidate, candidate.copy(sourceId = null))) {
                assertEquals("练习.txt", file.name)
                assertEquals(FileRestriction.RETIRED, item.fileRestriction(file, null))
                val error = runCatching { server.fetch(item) }.exceptionOrNull() as RestrictedFile
                assertEquals(FileRestriction.RETIRED, error.reason)
            }
            assertTrue(server.calls.isEmpty())
            noFiles()
        }
    }

    @Test
    fun deletedAndLegacyCandidatesRemainVisibleButCannotInitiateRequests() = runBlocking {
        CandidateFileServer("WECHAT").use { server ->
            val current = server.candidate
            val file = current.attachments.single()
            for (field in listOf("sourceMessageId", "senderId", "groupId", "occurredAt")) {
                val old = JsonObject(server.detail - field).candidate(null)
                assertEquals("练习.txt", old.attachments.single().name)
                assertEquals(FileRestriction.HISTORY, old.fileRestriction(file, null))
                assertTrue(runCatching { server.fetch(old) }.isFailure)
            }
            val detached = JsonObject(server.detail + ("sourceId" to JsonNull)).candidate(null)
            assertEquals(FileRestriction.DETACHED, detached.fileRestriction(file, null))
            for (item in listOf(detached, current.copy(isTest = true),
                current.copy(attachments = listOf(file.copy(sourceId = null))),
                current.copy(attachments = listOf(file.copy(bytes = null))),
                current.copy(attachments = listOf(file, file)))) {
                assertTrue(runCatching { server.fetch(item) }.isFailure)
            }
            assertTrue(server.calls.isEmpty())
        }
    }

    @Test
    fun liveRangeAccountAndTimeMustMatchWithoutWidening() = runBlocking {
        CandidateFileServer("WECHAT").use { server ->
            suspend fun refused(reason: FileRestriction, item: Candidate = server.candidate) {
                val error = runCatching { server.fetch(item) }.exceptionOrNull() as RestrictedFile
                assertEquals(reason, error.reason)
                assertTrue(server.receipts.isEmpty())
            }
            server.status = "PAUSED"
            refused(FileRestriction.PAUSED)
            server.status = "REVOKED"
            refused(FileRestriction.REVOKED)
            server.status = "CONNECTED"
            server.activeType = "QQ"
            refused(FileRestriction.SCOPE)
            server.activeType = "WECHAT"
            server.scopeGroup = "other"
            refused(FileRestriction.SCOPE)
            server.scopeGroup = "g1"
            server.members = listOf("u2")
            refused(FileRestriction.SCOPE)
            server.members = listOf("u1", "u2")
            val old = server.candidate.copy(occurredAt = OffsetDateTime.now(shanghai).minusDays(8))
            refused(FileRestriction.WINDOW, old)
            refused(FileRestriction.WINDOW, old.copy(occurredAt = OffsetDateTime.now(shanghai).plusHours(1)))
            assertTrue(server.calls.all { it.endsWith("/${server.sourceId}/status") })
            server.account = "other"
            refused(FileRestriction.SCOPE)
            server.account = "example"
            server.days = 10
            assertEquals(FileState.VERIFIED, server.fetch(old))
            assertEquals("10", server.receipts.single().value("days"))
        }
    }

    @Test
    fun unverifiedReceiptsFailuresAndPermissionErrorsNeverReportSuccess() = runBlocking {
        CandidateFileServer("WECHAT").use { server ->
            val valid = server.receipt
            for (bad in listOf(valid.replace("练习.txt", "别名"), valid.replace(":3", ":4"),
                valid.replace(":3", ":\"3\""), valid.replace("ba7816", "???"),
                valid.replace("VERIFIED", "EXISTS"), """{"status":"VERIFIED"}""")) {
                server.receipt = bad
                assertEquals(FileState.INVALID, server.fetch())
            }
            server.receiptStatus = 409
            for ((code, state) in mapOf("FILE_EXISTS" to FileState.EXISTS, "FILE_INVALID" to FileState.INVALID,
                "FILE_EXPIRED" to FileState.EXPIRED, "FILE_AMBIGUOUS" to FileState.AMBIGUOUS,
                "FILE_MISSING" to FileState.MISSING)) {
                server.receipt = """{"code":"$code","detail":"PRIVATE"}"""
                assertEquals(state, server.fetch())
            }
            for (http in listOf(401, 403, 503)) {
                server.bridgeStatus = http
                val error = runCatching { server.fetch() }.exceptionOrNull() as SyncProblem
                assertEquals(http, error.status)
                assertFalse(error.fileMessage(false).contains("PRIVATE"))
            }
            noFiles()
        }
    }
}
