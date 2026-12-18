@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.kaixu.desktop

import com.kaixu.desktop.presentation.ui.workspaces.*
import com.kaixu.desktop.sync.*
import java.io.File
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Read the actual backend examples after integration, or the pinned archive supplied by verify.py. */
class WorkspaceFeedReplayTest {
    @Test fun observedVersionsUseTheSuccessfulJobIdNotCandidateAge() = runTest {
        val path = File(System.getenv("KAIXU_FEED_FIXTURE") ?: "../../../contracts/examples/120-workspace-source-feeds.json")
        assumeTrue("Waiting for the #120 backend contract", path.isFile)
        val canvas = Json.parseToJsonElement(path.readText()).jsonObject.getValue("canvas").jsonObject
        val sequence = canvas.getValue("fileObservationSequence").jsonArray.map { it.jsonObject }
        val base = canvas.getValue("success200").jsonObject
        val id = base.value("sourceId")!!
        val original = canvas.getValue("details").jsonArray.map { it.jsonObject }
        // The example's four-row page omits the course root. Include it as an additional page.
        val rootId = base.getValue("canvasObservation").jsonObject.getValue("candidateIds").jsonArray.single { raw ->
            original.none { it["candidateId"] == raw }
        }
        val course = JsonObject(original.first() + mapOf("candidateId" to rootId, "id" to rootId,
            "sourceRecordId" to JsonPrimitive("course:7")))
        val all = original + listOf(course, canvas.getValue("revisedFileDetail").jsonObject)
        var reply = base
        var row = sequence.first()
        var details = 0
        val repository = SourceRepository(false, { true }, true) { request, _, method ->
            when {
                method == "POST" -> {
                    check(request == "/sources/$id:retrieve")
                    val pending = JsonObject(reply + mapOf("jobStatus" to JsonPrimitive("RUNNING"),
                        "jobId" to row.getValue("queuedJobId")))
                    reply = JsonObject(base + mapOf("jobStatus" to row.getValue("jobStatus"),
                        "lastErrorCode" to row.getValue("lastErrorCode"), "retryable" to JsonPrimitive(true),
                        "lastSuccessAt" to JsonPrimitive("2026-12-18T16:00:0${sequence.indexOf(row)}+08:00"),
                        "canvasObservation" to row.getValue("canvasObservation")))
                    pending
                }
                request.endsWith("/status") -> reply
                request.startsWith("/candidates?") -> buildJsonObject {
                    val first = "cursor" !in request
                    put("items", JsonArray(if (first) original else all.drop(original.size)))
                    put("hasMore", first)
                    if (first) put("nextCursor", "page2")
                }
                else -> {
                    details++
                    all.single { request == "/candidates/${it.value("candidateId")}" }
                }
            }
        }
        val rule = FeedRule(UUID.randomUUID().toString(), "demo", FeedBinding(id, SourceType.CANVAS,
            "7", "课程", UUID.randomUUID().toString(), kinds = setOf(FeedKind.FILE)), OffsetDateTime.now(shanghai))
        var journal = FeedJournal()
        for ((index, sample) in sequence.withIndex()) {
            row = sample
            val start = repository.status(id)
            if (sample.value("expected") == "retain") {
                val failure = runCatching { repository.retrieveCanvas(start, false) }.exceptionOrNull()
                assertEquals("SOURCE_UNAVAILABLE", (failure as FeedUnavailable).code)
                assertEquals(sequence[index - 1].value("sourceVersion"), journal.records.values.single().entry.version)
                assertEquals(sequence[index - 1]["canvasObservation"], reply["canvasObservation"])
                continue
            }
            val source = if (index == 0) start else repository.retrieveCanvas(start, false)
            val batch = repository.canvasBatch(source, mapOf(rule to journal), {}) { true }
            val items = batch.rows.getValue(rule.id)
            journal = journal.merge(items, index.toLong(), index == 0)
            val entry = journal.records.values.single().entry
            assertEquals(sample.value("sourceVersion"), entry.version)
            assertEquals(sample.value("expected") == "updated", entry.unread)
            if (entry.unread) journal = journal.mark(entry.id, FeedMark.READ)
        }
        assertEquals(3, details)
        for (name in listOf("unobserved200", "legacyStatus200", "emptySuccess200")) {
            reply = canvas.getValue(name).jsonObject
            val result = repository.canvasBatch(repository.status(id), mapOf(rule to FeedJournal()), {}) { true }
            assertEquals(name != "emptySuccess200", result.historyOnly)
            if (!result.historyOnly) assertTrue(result.rows.getValue(rule.id).isEmpty())
        }
        reply = JsonObject(base + ("canvasObservation" to JsonObject(base.getValue("canvasObservation").jsonObject +
            ("candidateIds" to JsonArray(listOf(rootId))))))
        val roots = repository.canvasBatch(repository.status(id), mapOf(rule to FeedJournal()), {}) { true }
        assertFalse(roots.historyOnly)
        assertTrue(roots.rows.getValue(rule.id).isEmpty())
    }
}
