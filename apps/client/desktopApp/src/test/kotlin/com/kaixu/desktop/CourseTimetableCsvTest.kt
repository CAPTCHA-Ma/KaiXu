package com.kaixu.desktop

import com.kaixu.desktop.presentation.ui.workspaces.CourseTimetableCsv
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class CourseTimetableCsvTest {
    private val header = "recordId,title,startsAt,endsAt"
    private val start = "2026-09-07T08:00:00+08:00"
    private val end = "2026-09-07T09:40:00+08:00"
    private val row = "1,系统分析,$start,$end"

    @Test fun quotedSpreadsheetWithBomAndMultilineNoteKeepsLocalTime() {
        val csv = "\uFEFF$header,description\r\n1,\"设计,实验\",$start,$end,\"A\"\"301\r\n实验课\"\r\n"
        val draft = CourseTimetableCsv.parse(csv, "course").single().draft
        assertEquals("设计,实验", draft.title)
        assertEquals("A\"301\r\n实验课", draft.description)
        assertEquals("course", draft.workspaceId)
        assertEquals(Instant.parse("2026-09-07T00:00:00Z").toEpochMilli(), draft.startsAt)
    }

    @Test fun lineNumbersIncludeBlankLinesAndQuotedNewlines() {
        val csv = "$header,description\r\n\r\n$row,\"a\nb\"\n$row,duplicate"
        assertTrue(assertThrows(IllegalArgumentException::class.java) { CourseTimetableCsv.parse(csv) }
            .message!!.contains("第 5 行"))
    }

    @Test fun sameTitleAcrossTermsNeedsDirectoryReview() {
        val csv = "$header,term\n$row,秋季\n2,系统分析,$start,$end,春季"
        assertTrue(assertThrows(IllegalArgumentException::class.java) {
            CourseTimetableCsv.parse(csv, "course")
        }.message!!.contains("工作区目录"))
        assertEquals(2, CourseTimetableCsv.parse(csv).map { it.course.details.term }.distinct().size)
    }

    @Test fun brokenOrAmbiguousFilesFailAsAWhole() {
        listOf(
            "", header, "$header\n$row\n$row", "$header\n$row\n2,漏列",
            "$header\n1,\"未闭合,$start,$end", "$header\n1,无效,$end,$start",
            "$header\n1,无时区,2026-09-07T08:00:00,$end", "$header,workspaceId\n$row,other",
            "$header,title\n$row,重复列", "$header\n1,\"x\"extra,$start,$end",
            "$header\n" + (1..501).joinToString("\n") { "$it,课程,$start,$end" },
        ).forEach { csv ->
            assertThrows(IllegalArgumentException::class.java) { CourseTimetableCsv.parse(csv, "course") }
        }
    }
}
