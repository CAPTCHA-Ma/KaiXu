package com.kaixu.desktop.presentation.ui.workspaces

import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.validation.scheduling.FixedEventForm
import com.kaixu.domain.model.workspaces.WorkspaceDetails
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.io.File
import java.time.DateTimeException
import java.time.OffsetDateTime

internal data class CourseHeader(val name: String, val details: WorkspaceDetails, val workspaceId: String?)
internal data class TimetableRow(val recordId: String, val draft: FixedEventDraft, val course: CourseHeader, val line: Int)

internal object CourseTimetableCsv {
    private const val MAX_BYTES = 2 * 1024 * 1024
    private val required = setOf("recordId", "title", "startsAt", "endsAt")

    fun read(file: File, courseId: String? = null): List<TimetableRow> {
        val bytes = file.inputStream().use { it.readNBytes(MAX_BYTES + 1) }
        require(bytes.size <= MAX_BYTES) { "课表超过 2 MB，请按学期拆分。" }
        return parse(bytes.decodeToString(throwOnInvalidSequence = true), courseId)
    }

    fun parse(text: String, courseId: String? = null): List<TimetableRow> {
        require(text.length <= MAX_BYTES) { "请按学期拆分课表。" }
        val rows = records(text.removePrefix("\uFEFF"))
        val header = rows.firstOrNull()?.second?.map(String::trim).orEmpty()
        require(header.containsAll(required) && header.size == header.distinct().size) {
            "缺少必要列或有重名列，请检查 recordId、title、startsAt、endsAt。"
        }
        require(rows.size > 1) { "课表中没有课次。" }
        val seen = mutableSetOf<String>()
        return rows.drop(1).map { (line, fields) ->
            val label = "第 ${line} 行"
            require(fields.size == header.size) { "${label}列数与表头不一致。" }
            val row = header.zip(fields).toMap()
            val id = row.getValue("recordId").trim()
            require(id.isNotEmpty() && seen.add(id)) { "${label}编号为空或重复。" }
            val linked = row["workspaceId"]?.trim()
            require(courseId == null || linked.isNullOrEmpty() || linked == courseId) { "${label}已指定其他工作区，请核对后再导入。" }
            fun timestamp(column: String): Long = try {
                val instant = OffsetDateTime.parse(row.getValue(column).trim()).toInstant()
                require(instant.atZone(java.time.ZoneId.of("Asia/Shanghai")).year in 1..9999) { "${label}年份无效。" }
                instant.toEpochMilli()
            } catch (_: DateTimeException) {
                throw IllegalArgumentException("${label}请使用带时区的时间，如 2026-09-07T08:00:00+08:00。")
            }
            val draft = FixedEventDraft(
                title = row.getValue("title").trim(), description = row["description"]?.trim()?.ifEmpty { null },
                startsAt = timestamp("startsAt"), endsAt = timestamp("endsAt"), workspaceId = courseId,
            )
            FixedEventForm.errorOrNull(draft, RecordZone)?.let { throw IllegalArgumentException("$label · $it") }
            fun field(key: String) = row[key]?.trim()?.ifBlank { null }
            if (courseId != null && listOf("courseName", "courseCode", "code", "term", "teacher", "classroom", "location")
                    .any { field(it) != null }) {
                throw IllegalArgumentException("这份课表带有课程资料，请从工作区目录的「导入课表」核对课程和学期。")
            }
            val name = field("courseName") ?: draft.title
            require(courseId != null || name.length <= 100) { "$label · 课程名最多 100 个字符，请填写 courseName。" }
            val details = try {
                WorkspaceDetails(code = field("courseCode") ?: field("code"), term = field("term"),
                    teacher = field("teacher"), classroom = field("classroom") ?: field("location"))
                    .normalized(WorkspaceKind.COURSE)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("$label · ${e.message}", e)
            }
            TimetableRow(id, draft, CourseHeader(name, details, field("workspaceId")), line)
        }
    }

    // 按字段读取，支持 Excel 导出的引号、双引号转义、逗号及跨行备注。
    private fun records(text: String): List<Pair<Int, List<String>>> {
        val rows = mutableListOf<Pair<Int, List<String>>>()
        var line = 1
        var startLine = 1
        val row = mutableListOf<String>()
        val value = StringBuilder()
        var quoted = false
        var closed = false
        var i = 0
        fun field() {
            require(row.size < 64) { "课表列数过多，请检查 CSV。" }
            row.add(value.toString())
            value.clear()
            closed = false
        }
        while (i <= text.length) {
            val eof = i == text.length
            val c = if (eof) '\n' else text[i]
            i++
            when {
                quoted && c == '"' && text.getOrNull(i) == '"' -> { value.append('"'); i++ }
                quoted && c == '"' -> { quoted = false; closed = true }
                quoted -> {
                    if (c == '\n' || c == '\r' && text.getOrNull(i) != '\n') line++
                    value.append(c)
                }
                c == ',' -> field()
                c == '\r' || c == '\n' -> {
                    if (c == '\r' && text.getOrNull(i) == '\n') i++
                    if (row.isNotEmpty() || value.isNotBlank() || closed) {
                        field()
                        require(rows.size <= 500) { "最多导入 500 条课次。" }
                        rows.add(startLine to row.toList())
                        row.clear()
                    }
                    value.clear()
                    startLine = ++line
                }
                closed -> throw IllegalArgumentException("第 $line 行 CSV 引号后存在多余字符。")
                c == '"' -> {
                    require(value.isEmpty()) { "第 $line 行 CSV 引号位置无效。" }
                    quoted = true
                }
                else -> value.append(c)
            }
        }
        require(!quoted) { "第 $startLine 行 CSV 中有未闭合的引号。" }
        return rows
    }
}
