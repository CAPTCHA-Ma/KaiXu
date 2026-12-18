package com.kaixu.desktop

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.presentation.ui.workspaces.*
import com.kaixu.desktop.presentation.viewmodel.sources.FeedSourcePicker
import com.kaixu.desktop.sync.*
import java.io.File
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Run only from the isolated Python harness. Both services bind fresh, OS-assigned loopback ports. */
class WorkspaceFeedLiveTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun fixedBackendAndBridge() {
        assumeTrue(System.getenv("KAIXU_FEED_LIVE") == "true")
        val apiPort = System.getenv("KAIXU_ISOLATED_API_PORT").toInt()
        val bridgePort = System.getenv("KAIXU_ISOLATED_BRIDGE_PORT").toInt()
        require(apiPort in 1024..65535 && bridgePort in 1024..65535 && bridgePort != 17881)
        val bridge = LoopbackBridge(System.getenv("KAIXU_BRIDGE_TOKEN"), bridgePort)
        val api = DesktopApi("http://127.0.0.1:$apiPort/api/v1", bridge, syntheticSources = true)
        fun id() = UUID.randomUUID().toString()
        suspend fun register() = DesktopSession(api, api.send("/auth/register", buildJsonObject {
            put("email", "feed-${id()}@example.test")
            put("password", id())
            put("deviceId", id())
            put("displayName", "合成用户")
        }))
        runBlocking {
            val user = register()
            val outsider = register()
            val repo = user.sourceRepository { true }
            val second = outsider.sourceRepository { true }
            val chat = repo.save(SourceConfig(SourceType.WECHAT, "10001", "课程群", listOf("20001"),
                listOf("30001")), null)
            assertEquals(64, bridge.snapshot().version!!.length)
            val all = FeedRule(id(), "10001", FeedBinding(chat.id, SourceType.WECHAT, "20002", "第二群",
                id(), allMembers = true), OffsetDateTime.now(shanghai).minusHours(1))
            val filter = all.filter(chat, OffsetDateTime.now(shanghai), 7)
            val row = repo.readMessages(filter, all.since) { true }.single()
            assertEquals("30001", row.senderId)
            assertTrue(runCatching { selectedBatch(filter.source, filter, listOf(row),
                mapOf(row.id to MessageDraft("已核对"))) }.isFailure)
            assertEquals(FileState.VERIFIED, bridge.receipt(filter, row, row.files.single()).state)
            val fixture = Json.parseToJsonElement(File(System.getenv("KAIXU_FEED_FIXTURE")).readText()).jsonObject
            val negative = fixture.getValue("wechat").jsonObject.getValue("confirmedIngestDenied").jsonObject
                .getValue("request").jsonObject
            val record = negative.getValue("records").jsonArray.single().jsonObject
            val payload = JsonObject(negative + ("records" to JsonArray(listOf(JsonObject(record +
                ("occurredAt" to JsonPrimitive(row.at.toString())))))))
            val denied = runCatching {
                user.authed("/sources/${chat.id}:ingest", payload, "POST", id())
            }.exceptionOrNull() as SyncProblem
            assertEquals(403, denied.status)
            assertEquals("SOURCE_SCOPE_MISMATCH", denied.code)
            assertTrue(repo.candidates(chat.id, null).items.isEmpty())

            val connected = repo.save(SourceConfig(SourceType.CANVAS, "school", "课程", listOf("7")), null, id())
            val source = repo.retrieveCanvas(connected, false)
            val picker = FeedSourcePicker(repo)
            val selected = picker.connected().single { it.id == source.id }
            var labels = emptyMap<String, String>()
            picker.courseNames(selected, refresh = false) { labels = it }
            assertEquals(mapOf("7" to "合成课程"), labels)
            assertTrue(FeedSourcePicker(second).connected().isEmpty())
            val rule = FeedRule(id(), "school", FeedBinding(source.id, SourceType.CANVAS, "7", "课程",
                id(), kinds = setOf(FeedKind.FILE, FeedKind.ASSIGNMENT)), OffsetDateTime.now(shanghai))
            val first = repo.canvasBatch(source, mapOf(rule to FeedJournal()), {}) { true }
            check(!first.historyOnly)
            val initial = FeedJournal().merge(first.rows.getValue(rule.id), 1, true)
            assertEquals(2, initial.records.size)
            assertTrue(initial.records.values.none { it.entry.unread })
            val item = initial.records.values.single { it.entry.kind == FeedKind.FILE }
            val target = temp.root.resolve("saved.pdf")
            val saved = FeedFiles(repo, { _, _, _ -> error("unexpected upload") }, { _, _, _ -> target })
                .transfer(rule, item, "42", false, OffsetDateTime.now(shanghai)) { true }
            assertEquals("已保存 · saved.pdf", saved?.label)
            assertEquals("test", target.readText())
            val repeat = repo.retrieveCanvas(source, false)
            assertTrue(repo.canvasBatch(repeat, mapOf(rule to initial), {}) { true }.rows.getValue(rule.id).isEmpty())
            assertTrue(runCatching { second.status(source.id) }.isFailure)
            assertTrue(second.sources(null).items.isEmpty())
            user.logout()
            outsider.logout()
        }
    }
}
