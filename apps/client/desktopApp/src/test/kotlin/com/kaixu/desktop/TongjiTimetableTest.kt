package com.kaixu.desktop

import com.kaixu.desktop.presentation.ui.workspaces.TongjiTimetable
import java.time.LocalDate
import java.time.OffsetDateTime
import org.junit.Assert.*
import org.junit.Test

class TongjiTimetableTest {
    private val monday = LocalDate.parse("2026-02-23")

    @Test fun expandsMultipleSlotsAndSkipsIncompleteRowsWithoutGuessingWeeks() {
        val table = TongjiTimetable.parse("""[
            {"name":"计算机网络","code":"42034402","teacher":"教师甲","room":"博楼B111",
             "time":"星期三 3-4节 [1-16],星期一 3-4节 [2-16双]"},
            {"name":"实验","time":"周日 第9～11节 【1,3,5-9单周】"},
            {"name":"未排课","time":"星期一 3-4节"},
            {"name":"节次错误","time":"星期三 1-2节 [1-8], 星期四 12节 [2]"}
        ]""")
        assertEquals(2, table.skipped.size)
        val rows = table.rows(monday, "春")
        assertEquals(29, rows.size)
        val first = rows.first()
        assertEquals("博楼B111", first.course.details.classroom)
        assertEquals("42034402", first.course.details.code)
        fun stamp(time: String) = OffsetDateTime.parse(time + "+08:00").toInstant().toEpochMilli()
        assertEquals(stamp("2026-02-25T10:00"), first.draft.startsAt)
        assertEquals(stamp("2026-02-25T11:35"), first.draft.endsAt)
        assertEquals(stamp("2026-03-02T10:00"), rows[16].draft.startsAt)
        assertEquals(stamp("2026-03-01T20:55"), rows[24].draft.endsAt)
    }

    @Test fun oversizedMetadataIsReportedWithoutBlockingOtherCourses() {
        val table = TongjiTimetable.parse("""[
            {"name":"实验","room":"${"A".repeat(101)}","time":"周二 1-2节 [1-3]"},
            {"name":"编译原理","time":"周一 3-4节 [1-3]"}
        ]""")
        assertNotNull(table.skipped.single().issue)
        assertEquals(3, table.rows(monday, "春").size)
    }

    @Test fun overlappingWeekSegmentsAndRepeatedRowsHaveStableIds() {
        val item = """{"name":"微积分","time":"周二 1-2节 [1-4], 周二 1-2节 [3,4,5]"}"""
        val table = TongjiTimetable.parse("[$item,$item]")
        val rows = table.rows(monday, "春")
        assertEquals(5, rows.size)
        assertEquals(rows, TongjiTimetable.parse("[$item]").rows(monday, "春"))
        assertThrows(IllegalArgumentException::class.java) { table.rows(monday.plusDays(1), "春") }
        assertThrows(IllegalArgumentException::class.java) { table.rows(monday, " ") }
    }
}
