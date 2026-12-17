package com.kaixu.desktop

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.presentation.ui.sources.chatOriginal
import com.kaixu.desktop.presentation.viewmodel.sources.LocalSourceModel
import com.kaixu.desktop.sync.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ConfirmedMessageTest {
    private val config = SourceConfig(SourceType.WECHAT, "demo", "课程群", listOf("g1"), listOf("u1"))
    private val source = Source(UUID.randomUUID().toString(), config, false, "CONNECTED", "IDLE", null,
        null, null, false, false, false, emptyList())
    private val window = MessageFilter(source, "g1", setOf("u1"), 7)
    private val row = LocalMessage("m1", "demo", "g1", "u1", "示例成员", window.until.minusMinutes(1),
        "提交说明\r\n请查阅练习。", listOf(LocalFile("f1", "练习.txt", 3, FileState.AVAILABLE)))

    private fun record(draft: MessageDraft) =
        selectedBatch(source, window, listOf(row), mapOf(row.id to draft))["records"]!!.jsonArray.single().jsonObject

    @Test
    fun chatDetailsKeepLiteralMarkupWithoutLinksOrStyles() {
        val original = chatOriginal("<b>小组</b> &amp;\u2028https://example.test/file?verifier=PRIVATE", "标题")
        assertEquals("<b>小组</b> &amp;\nhttps://example.test/file", original.text)
        assertTrue(original.spanStyles.isEmpty())
        assertTrue(original.getStringAnnotations(0, original.length).isEmpty())
        assertEquals("标题", chatOriginal(null, "标题").text)
        assertEquals("标题", chatOriginal("\u2028", "标题").text)
    }

    @Test
    fun firstLineOrFilenameAndTitleLimitInUtf16() {
        assertEquals("提交说明", row.draft().title)
        assertEquals("首行", row.copy(text = "\r\n 首行  \u2028次行").draft().title)
        assertEquals("练习.txt", row.copy(text = "   ").draft().title)
        assertEquals("练习.txt", row.copy(text = "C:/private/file").draft().title)
        assertFalse(row.copy(text = "", files = emptyList()).draft().valid)
        assertEquals("字".repeat(119), row.copy(text = "字".repeat(119) + "🙂").draft().title)
        assertEquals("🙂".repeat(60), row.copy(text = "🙂".repeat(61)).draft().title)
        assertTrue(validTitle("🙂".repeat(60)))
        assertTrue(validTitle("字"))
        for (bad in listOf("", " ", "🙂".repeat(60) + "x", "x".repeat(121), "C:/private", "请看 /tmp/test",
            "Q\u2028Q", "标题\u0000", "token=EXAMPLE", "https://example.test", "<b>作业</b>", "\uD800")) {
            assertFalse(validTitle(bad))
            assertThrows(IllegalArgumentException::class.java) { record(MessageDraft(bad)) }
        }
    }

    @Test
    fun exactConfirmedWireContentOrOmissionForBlankAndOptOut() {
        val selected = record(row.draft())
        assertEquals("m1", selected.value("messageId"))
        assertEquals("提交说明\u2028请查阅练习。", selected.value("content"))
        assertFalse("sourceMessageId" in selected)
        val raw = "  第一行\r第二行\n\n最后一行  "
        assertEquals(raw.replace('\r', '\n'), record(MessageDraft("修改", raw)).value("content")!!.displayLines())
        for (body in listOf("", "  ", "\r\n", " ".repeat(4000))) {
            assertFalse("content" in record(MessageDraft("标题", body)))
        }
        val omitted = record(MessageDraft("自定义", "未授权正文", sendBody = false))
        assertFalse("content" in omitted || "未授权正文" in omitted.toString())
        assertEquals("自定义", omitted.value("title"))
        val linked = MessageDraft("通知", "请看 https://example.test/course?verifier=PRIVATE#anchor\n下一行")
        assertEquals("请看 https://example.test/course\u2028下一行", linked.content)
        assertEquals(linked.content, record(linked).value("content"))
    }

    @Test
    fun perRecordChoiceAndBatchByteLimit() {
        val other = row.copy(id = "m2", text = "仅在本机编辑")
        val batch = selectedBatch(source, window, listOf(row, other),
            mapOf(other.id to MessageDraft("附件", other.text, false), row.id to row.draft()))
        val records = batch.getValue("records").jsonArray
        assertEquals("m1", records[0].jsonObject.value("messageId"))
        assertEquals("提交说明\u2028请查阅练习。", records[0].jsonObject.value("content"))
        assertEquals("m2", records[1].jsonObject.value("messageId"))
        assertFalse("content" in records[1].jsonObject || other.text in batch.toString())
        val many = (1..200).map { row.copy(id = it.toString()) }
        val max = MessageDraft("标题", "🙂".repeat(4000))
        val failure = assertThrows(SyncProblem::class.java) {
            selectedBatch(source, window, many, many.associate { it.id to max })
        }
        assertEquals("SOURCE_LIMIT_EXCEEDED", failure.code)
    }

    @Test
    fun untrimmedCodePointsControlsPathsAndSecretsRejectedBeforeBlankFallback() {
        val exact = "🙂".repeat(4000)
        assertEquals(exact, record(MessageDraft("标题", exact)).value("content"))
        val unsafe = listOf(exact + " ", " ".repeat(4001), "\t", "\u0000文本", "尾部\u007F", "\u0085",
            "\u009F", "\uDFFF", "\u202E", "请看 C:\\home\\file", "请看D:/home/file", "\\\\host\\private",
            "//host/private", "/tmp/x", "位置：/home/file", "换行\n/Users/demo/file", "file:///C:/demo",
            "FILE:/private", "Bearer EXAMPLE", "请看 token=PRIVATE", "https://user:pw@example.test/file",
            "/", "~/private", "参见/Users/demo", "%43%3A%5Cprivate", "%252Ftmp%252Ffile", "&#47;etc/private",
            "%00", "&#x9;", "&lt;b&gt;test&lt;/b&gt;", "pat=PRIVATE", "sig%3DPRIVATE", "X-Amz-Signature=PRIVATE",
            "<img src='https://example.test'>", "[CQ:image,file=demo]")
        for (body in unsafe) {
            val draft = MessageDraft("标题", body)
            assertFalse(draft.valid)
            assertNull(draft.content)
            assertThrows(IllegalArgumentException::class.java) { record(draft) }
        }
        for (bad in listOf(row.copy(id = "m%2F1"), row.copy(senderId = "u1#private"),
            row.copy(senderName = "PAT=PRIVATE"), row.copy(files = listOf(row.files.single().copy(name = "%5Cfile"))))) {
            assertThrows(IllegalArgumentException::class.java) {
                selectedBatch(source, window, listOf(bad), mapOf(bad.id to row.draft()))
            }
        }
    }

    @Test
    fun twoStepsOnlyCheckedRowsRetryKeysAndDetachedAccount() = runBlocking {
        SourceFixture().use { server ->
            server.userReady = true
            val sent = mutableListOf<Pair<String, JsonObject>>()
            var current = true
            val api = SourceRepository(false, { current }, true, server.bridge, ingest = { path, json, key ->
                check(path == "/sources/" + source.id + ":ingest")
                sent += key to json
                throw SyncProblem(503, "SOURCE_UNAVAILABLE")
            }) { _, _, _ -> error("Unexpected request") }
            val model = LocalSourceModel(this, api, { emptySet() }) { _, _ -> error("No success") }
            suspend fun idle() = withTimeout(10_000) { while (model.state.value.busy) delay(10) }
            model.open(SourceType.WECHAT, source)
            idle()
            model.choose(model.state.value.groups!!.items.first())
            idle()
            model.preview()
            idle()
            val (first, second) = model.state.value.messages!!.items
            model.check(first)
            model.check(second)
            model.check(second)
            model.sync()
            model.confirm(true)
            model.confirm(false)
            model.sync()
            model.confirm(true)
            model.edit(first.id, MessageDraft("自定义", "含有\t控制字符"))
            model.sync()
            model.confirm(true)
            assertFalse(model.state.value.confirming)
            assertTrue(sent.isEmpty())
            suspend fun submit() {
                model.confirm(true)
                assertTrue(model.state.value.confirming)
                model.sync()
                model.sync()
                idle()
            }
            val draft = MessageDraft("自定义", "正文 A")
            model.edit(first.id, draft)
            submit()
            submit()
            assertEquals(2, sent.size)
            assertEquals(sent.first(), sent.last())
            model.confirm(true)
            model.edit(first.id, draft.copy(body = "正文 B"))
            assertFalse(model.state.value.confirming)
            submit()
            model.edit(first.id, draft.copy(sendBody = false))
            submit()
            assertEquals(3, sent.map { it.first }.distinct().size)
            val records = sent.map { (_, json) ->
                assertTrue(json["confirmed"] == JsonPrimitive(true))
                assertFalse(second.text in json.toString() || first.text.substringBefore('\n') in json.toString())
                json["records"]!!.jsonArray.single().jsonObject
            }
            assertEquals(listOf("正文 A", "正文 A", "正文 B", null), records.map { it.value("content") })
            model.confirm(true)
            current = false
            model.sync()
            yield()
            model.close()
            assertEquals(4, sent.size)
            assertTrue(model.state.value.checked.isEmpty())
            assertNull(model.state.value.messages)
            assertFalse(model.state.value.confirming)
        }
    }
}
