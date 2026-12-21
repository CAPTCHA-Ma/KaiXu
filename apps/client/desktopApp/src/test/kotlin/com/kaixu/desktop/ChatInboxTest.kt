package com.kaixu.desktop

import com.kaixu.desktop.sync.*
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatInboxTest {
    @get:Rule val temp = TemporaryFolder()
    private val workspace = UUID.randomUUID().toString()
    private val source = UUID.randomUUID().toString()
    private val target = UUID.randomUUID().toString()
    private val candidate = UUID.randomUUID().toString()
    private val watch = ChatWatch(workspace, source, SourceType.WECHAT, "account", "g", setOf("teacher"))
    private var now = OffsetDateTime.parse("2026-12-17T10:00:00+08:00")
    private val row = LocalMessage("m", "account", "g", "teacher", "李老师", now,
        "提交报告，原消息", listOf(LocalFile("f", "报告.pdf", 123, FileState.AVAILABLE),
            LocalFile("other", "无关.pdf", 100, FileState.AVAILABLE)))
    private var rows = listOf(row)
    private var active = true
    private var sourceStatus = "CONNECTED"
    private var current = true
    private var refreshed = 0
    private val locations = mutableMapOf<String, String>()
    private var committed = false
    private var loseResponse = false
    private var failModel = false
    private val inputs = mutableListOf<String>()
    private val writes = mutableListOf<Triple<String, JsonObject, String>>()
    private val draft = AgendaDraft(AgendaKind.TASK, "报告", "完成报告")
    private val bridge = object : LocalBridge {
        override suspend fun status() = "account"
        override suspend fun groups(account: String, cursor: String?, query: String) = error("unexpected")
        override suspend fun members(account: String, groupId: String, query: String, cursor: String?) =
            error("unexpected")
        override suspend fun messages(filter: MessageFilter, cursor: String?): Page<LocalMessage> {
            check(filter.members == setOf("teacher"))
            return if (cursor == null) Page(rows.take(1), "next") else Page(rows.drop(1))
        }
        override suspend fun receive(filter: MessageFilter, row: LocalMessage, file: LocalFile, auto: Boolean) =
            error("no file bytes")
    }

    private val repo = SourceRepository(false, { current }, true, bridge, ingest = { path, body, key ->
        writes += Triple(path, body, key)
        when (path) {
            "/sources/$source:ingest" -> buildJsonObject { putJsonArray("candidateIds") { add(candidate) } }
            "/candidates/$candidate:accept" -> {
                check(!committed)
                committed = true
                if (loseResponse) error("dropped")
                buildJsonObject { putJsonObject(body.value("targetType")!!.lowercase()) { put("id", target) } }
            }
            else -> error(path)
        }
    }) { path, _, method ->
        check(method == "GET")
        buildJsonObject {
            put("sourceId", source)
            put("sourceType", "WECHAT")
            when (path) {
                "/sources/$source/status" -> {
                    put("displayName", "班级")
                    put("externalAccountId", "account")
                    put("status", sourceStatus)
                    putJsonObject("scope") {
                        putJsonArray("groupIds") { add("g") }
                        putJsonArray("memberIds") { add("teacher"); add("classmate") }
                    }
                }
                "/candidates/$candidate" -> {
                    put("candidateId", candidate)
                    put("candidateVersion", 1)
                    put("title", "报告")
                    put("sourceMessageId", "m")
                    put("groupId", "g")
                    put("senderId", "teacher")
                    put("type", "NEW")
                    put("status", if (committed) "ACCEPTED" else "PENDING")
                    if (committed) put("targetTaskId", target)
                }
                else -> error(path)
            }
        }
    }

    private fun inbox(enabledSince: OffsetDateTime? = null) = ChatInbox(temp.root, ChatSettings(listOf(watch), ChatExtractor { text, _, names ->
        inputs += text
        check(!failModel)
        if (text == "闲聊") null else ChatSuggestion(draft, names.indices.take(1).toSet())
    }, enabledSince), repo, { it == workspace && active }, { refreshed++ }, { now },
        saveLocation = { id, location -> locations[id] = location })

    @Test fun retiredWatchReadsOnlyItsExistingJournalAndDoesNotAffectWeChat() = runBlocking {
        val legacy = watch.copy(workspaceId = UUID.randomUUID().toString(), sourceId = UUID.randomUUID().toString(),
            type = SourceType.QQ)
        val parsed = parseWatches(Json.parseToJsonElement("""[{"workspaceId":"${legacy.workspaceId}",
            "sourceId":"${legacy.sourceId}","sourceType":"QQ","externalAccountId":"account",
            "groupId":"g","memberIds":["teacher"]}]""").jsonArray).single()
        assertEquals(legacy, parsed)
        val prefs = ChatPreferences(temp.root, workspace)
        assertTrue(runCatching { prefs.bind(legacy.workspaceId, parsed) }.isFailure)
        val store = ChatInboxStore(temp.root, parsed)
        store.open(now.minusDays(90))
        val old = HomeSuggestion("old", parsed, row.copy(at = now.minusDays(60)), draft)
        store.save(old)
        val log = temp.root.resolve(parsed.key + ".json")
        val bytes = log.readBytes()
        val settings = ChatSettings(listOf(parsed, watch), ChatExtractor { text, _, _ ->
            inputs += text
            ChatSuggestion(draft, emptySet())
        })
        val mixed = ChatInbox(temp.root, settings, repo, { active }, {}, { now })
        repeat(2) { mixed.poll() }
        assertTrue(mixed.problems.value.isEmpty())
        assertEquals(listOf(row.text), inputs)
        assertEquals(setOf(watch, parsed), mixed.suggestions.value.map { it.watch }.toSet())
        assertEquals(old, mixed.suggestions.value.single { it.watch == parsed })
        assertTrue(runCatching { mixed.confirm(old.id, draft) }.isFailure)
        assertTrue(runCatching { mixed.ignore(old.id) }.isFailure)
        assertTrue(writes.isEmpty())
        assertArrayEquals(bytes, log.readBytes())
        active = false
        mixed.poll()
        assertTrue(mixed.suggestions.value.isEmpty())
    }

    @Test fun enablingAgainSkipsDisabledIntervalButKeepsPendingAndNormalOfflineMessages() = runBlocking {
        fun prefs() = ChatPreferences(temp.root, workspace) { now }
        val settings = prefs()
        val url = "https://example.invalid/v1/chat/completions"
        settings.bind(workspace, watch)
        settings.configure(true, url, "demo", "test-key")
        inbox(settings.settings.value!!.enabledSince).poll()
        now = now.plusMinutes(1)
        settings.configure(false, url, "demo", "")
        assertNull(settings.settings.value)
        rows = rows + row.copy(id = "disabled", at = now.plusSeconds(10), text = "停用期间")
        now = now.plusMinutes(2)
        val resumed = prefs()
        resumed.load()
        resumed.configure(true, url, "demo", "test-key")
        val start = now
        rows = rows + row.copy(id = "new", at = now.plusSeconds(10), text = "重新启用后")
        now = now.plusMinutes(1)
        resumed.configure(true, url, "updated", "")
        val restored = prefs()
        restored.load()
        assertEquals(start, restored.profile.value.enabledSince)
        val next = inbox(restored.profile.value.enabledSince)
        next.poll()
        next.poll()
        assertEquals(listOf(row.text, "重新启用后"), inputs)
        assertEquals(setOf("m", "new"), next.suggestions.value.map { it.message.id }.toSet())
    }

    @Test fun filtersBeforeModelAndRestoresOnlyActionableMessages() = runBlocking {
        rows = listOf(row.copy(id = "old", at = now.minusSeconds(1)), row.copy(id = "x", account = "other"),
            row.copy(id = "y", groupId = "other"), row.copy(id = "s", senderId = "classmate"),
            row.copy(id = "secret", text = "password=example"), row.copy(id = "n", text = "闲聊"), row, row)
        val first = inbox()
        coroutineScope { repeat(2) { launch { first.poll() } } }
        assertEquals(listOf("闲聊", row.text), inputs)
        val item = first.suggestions.value.single()
        assertEquals("f", item.message.files.single().id)
        val reopened = inbox()
        reopened.poll()
        assertEquals(item, reopened.suggestions.value.single())
        reopened.ignore(item.id)
        reopened.poll()
        assertTrue(reopened.suggestions.value.isEmpty())
        assertEquals(2, inputs.size)
        assertTrue(writes.isEmpty())
    }

    @Test fun errorsCanRetryAndRevocationHidesPending() = runBlocking {
        val inbox = inbox()
        failModel = true
        inbox.poll()
        assertEquals(WatchProblem.EXTRACTION, inbox.problems.value[source])
        failModel = false
        inbox.poll()
        val item = inbox.suggestions.value.single()
        sourceStatus = "PAUSED"
        assertTrue(runCatching { inbox.confirm(item.id, draft) }.isFailure)
        inbox.poll()
        assertTrue(inbox.suggestions.value.isEmpty())
        sourceStatus = "CONNECTED"
        active = false
        inbox.poll()
        assertTrue(inbox.suggestions.value.isEmpty())
        assertTrue(writes.isEmpty())
    }

    @Test fun newMessagesAppearOnNextPollAndOldLoginCannotConfirm() = runBlocking {
        val inbox = inbox()
        rows = emptyList()
        inbox.poll()
        now = now.plusMinutes(1)
        rows = listOf(row.copy(at = now))
        inbox.poll()
        val item = inbox.suggestions.value.single()
        current = false
        assertTrue(runCatching { inbox.confirm(item.id, draft) }.exceptionOrNull() is CancellationException)
        assertTrue(writes.isEmpty())
    }

    @Test fun settingsPinAccountAndRequireExplicitSecureEndpoint() {
        val env = mapOf("KAIXU_AI_ACCOUNT" to "mine", "KAIXU_AI_ENABLED" to "true",
            "KAIXU_AI_MODEL" to "synthetic", "KAIXU_AI_API_KEY" to "synthetic",
            "KAIXU_AI_ENDPOINT" to "https://example.invalid/v1/chat/completions",
            "KAIXU_AI_WATCHES" to """[{"workspaceId":"$workspace","sourceId":"$source","sourceType":"WECHAT",
                "externalAccountId":"account","groupId":"g","memberIds":["teacher"]}]""")
        assertEquals(watch, ChatSettings.configured("mine", env::get)!!.watches.single())
        val invalid = env + ("KAIXU_AI_ENDPOINT" to "http://example.invalid")
        assertTrue(runCatching { ChatSettings.configured("mine", invalid::get) }.isFailure)
    }

    @Test fun modelRequestOnlyIncludesMessageTimeAndFileNames() = runBlocking {
        val model = ChatCompletions(java.net.URI("https://example.invalid/v1/chat/completions"),
            "sample", "synthetic-key") { request, body ->
            assertEquals("Bearer synthetic-key", request.headers().firstValue("Authorization").get())
            assertFalse(body.toString().contains("synthetic-key"))
            val payload = body.getValue("messages").jsonArray.last().jsonObject
            val input = Json.parseToJsonElement(payload.getValue("content").jsonPrimitive.content).jsonObject
            assertEquals(setOf("text", "sentAt", "files"), input.keys)
            assertEquals("请交报告", input.value("text"))
            assertEquals("报告.pdf", input.getValue("files").jsonArray.single().jsonPrimitive.content)
            val output = """{"kind":"TASK","title":"报告","description":"提交报告","deadlineDate":"2026-12-18",
                "needsDateReview":false,"fileIndexes":[0]}"""
            buildJsonObject {
                putJsonArray("choices") {
                    addJsonObject { putJsonObject("message") { put("content", output) } }
                }
            }
        }
        val suggestion = requireNotNull(model.extract("请交报告", now, listOf("报告.pdf")))
        assertEquals(setOf(0), suggestion.fileIndexes)
        assertEquals("2026-12-18", suggestion.draft.fields(true).value("deadlineDate"))
    }

    @Test fun missingModelLocationCanBeRecoveredFromMessage() {
        val event = draft.copy(kind = AgendaKind.EVENT)
        assertEquals("嘉定校区 博楼 B111", event.withMessageLocation("明天讨论，地点：嘉定校区 博楼 B111。").location)
        assertEquals("实验室", event.withMessageLocation("下午三点在实验室集合").location)
        assertEquals("", event.withMessageLocation("地点待定").location)
    }

    @Test fun eventLocationSurvivesReloadButIsNotSentInAcceptance() {
        val output = """{"kind":"EVENT","title":"讨论","location":" 嘉定校区 博楼 B111 ","needsDateReview":true}"""
        val proposal = requireNotNull(ChatCompletions.parse(output, 0)).draft
        val store = ChatInboxStore(temp.root, watch)
        store.open(now)
        store.save(HomeSuggestion("pending", watch, row, proposal))
        val reopened = ChatInboxStore(temp.root, watch)
        reopened.open(now)
        assertEquals("嘉定校区 博楼 B111", reopened.pending().single().draft.location)
    }

    @Test fun uncertainTimeRequiresReviewAndEventIsCreatedOnlyAfterConfirmation() = runBlocking {
        val inbox = inbox()
        inbox.poll()
        val id = inbox.suggestions.value.single().id
        assertTrue(runCatching { inbox.confirm(id, draft.copy(needsDateReview = true)) }.isFailure)
        val event = draft.copy(kind = AgendaKind.EVENT, startsAt = now, endsAt = now.minusHours(1), location = "博楼 B111")
        assertTrue(runCatching { inbox.confirm(id, event) }.isFailure)
        assertTrue(writes.isEmpty())
        assertTrue(locations.isEmpty())
        val result = inbox.confirm(id, event.copy(title = "报告会", endsAt = now.plusHours(1)))
        assertEquals(mapOf(target to "博楼 B111"), locations)
        assertFalse(writes.toString().contains("博楼 B111"))
        assertEquals(ConfirmedAgenda(AgendaKind.EVENT, target), result)
        assertEquals(2, writes.size)
        assertFalse(writes.toString().contains("原消息"))
        assertFalse(writes.toString().contains("无关.pdf"))
        val body = writes.last().second
        assertEquals(workspace, body.value("workspaceId"))
        assertEquals("报告会", body.getValue("fields").jsonObject.value("title"))
        assertEquals(1, refreshed)
        assertTrue(inbox.suggestions.value.isEmpty())
    }

    @Test fun lostResponseAfterTaskCommitReconcilesAcrossRestart() = runBlocking {
        val inbox = inbox()
        inbox.poll()
        val id = inbox.suggestions.value.single().id
        loseResponse = true
        assertTrue(runCatching { inbox.confirm(id, draft) }.isFailure)
        val reopened = inbox()
        reopened.poll()
        assertEquals(ConfirmedAgenda(AgendaKind.TASK, target), reopened.confirm(id, draft))
        assertEquals(writes.first(), writes.last())
        assertEquals(1, writes.count { it.first.endsWith(":accept") })
        assertEquals(1, refreshed)
    }

    @Test fun disabledOrForeignAccountNeverLoadsKeyAndModelCannotInventFiles() {
        for (account in listOf("another", null)) {
            assertNull(ChatSettings.configured("mine") {
                when (it) {
                    "KAIXU_AI_ENABLED" -> if (account == null) "false" else "true"
                    "KAIXU_AI_ACCOUNT" -> account
                    else -> error("unexpected key access")
                }
            })
        }
        assertNull(ChatCompletions.parse("""{"kind":"NONE"}""", 0))
        val json = """{"kind":"EVENT","title":"讨论","fileIndexes":[1],"needsDateReview":false}"""
        assertTrue(runCatching { ChatCompletions.parse(json, 1) }.isFailure)
        assertTrue(ChatCompletions.parse(json, 2)!!.draft.needsDateReview)
    }
}
