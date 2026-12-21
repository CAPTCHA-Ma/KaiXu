package com.kaixu.desktop.presentation.ui.workspaces

import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.workspaces.WorkspaceDetails
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.serialization.json.*

internal data class TongjiCourse(
    val name: String, val code: String?, val teacher: String?, val room: String?, val time: String,
) {
    val issue: String? get() = when {
        name.isBlank() -> "课程名称为空"
        name.length > 100 -> "课程名称超过 100 个字符"
        listOfNotNull(code, teacher, room).any { it.length > 100 } -> "课程编号、教师或教室超过 100 个字符"
        time.length > 2000 -> "上课时间过长"
        else -> null
    }
}

internal data class TongjiSlot(val day: Int, val first: Int, val last: Int, val weeks: Set<Int>)

internal class TongjiTimetable private constructor(val courses: Map<TongjiCourse, List<TongjiSlot>>) {
    val skipped = courses.filterValues { it.isEmpty() }.keys

    fun rows(monday: LocalDate, term: String): List<TimetableRow> {
        require(monday.dayOfWeek == DayOfWeek.MONDAY && monday.year in 1900..9998) { "请选择第一教学周的周一。" }
        require(term.isNotBlank()) { "请填写学期。" }
        val rows = linkedMapOf<String, TimetableRow>()
        courses.entries.forEachIndexed { i, (course, slots) ->
            if (slots.isEmpty()) return@forEachIndexed
            val details = WorkspaceDetails(code = course.code, teacher = course.teacher, classroom = course.room,
                term = term).normalized(WorkspaceKind.COURSE)
            val header = CourseHeader(course.name, details, null)
            for (slot in slots) for (week in slot.weeks) {
                val date = monday.plusDays((week - 1L) * 7 + slot.day - 1)
                fun stamp(time: LocalTime) = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
                val draft = FixedEventDraft(title = course.name, startsAt = stamp(starts[slot.first - 1]),
                    endsAt = stamp(starts[slot.last - 1].plusMinutes(45)), workspaceId = null)
                // Keep source identity stable across table sorting, classroom changes and repeated imports.
                val id = "tongji:$date:${slot.first}-${slot.last}:" +
                    JsonArray(listOf(details.term, course.code, course.name, course.teacher).map { JsonPrimitive(it) })
                val old = rows.putIfAbsent(id, TimetableRow(id, draft, header, i + 1))
                require(old == null || old.course == header) { "同一课次出现不同教室，请核对「${course.name}」。" }
                require(rows.size <= 500) { "超过 500 次课，请按学期提取。" }
            }
        }
        require(rows.isNotEmpty()) { "没有可导入的课次，请检查已选课程的上课时间和周次。" }
        return rows.values.toList()
    }

    companion object {
        private val zone = ZoneId.of("Asia/Shanghai")
        private val starts = listOf("08:00", "08:50", "10:00", "10:50", "13:30", "14:20",
            "15:30", "16:20", "18:30", "19:20", "20:10").map(LocalTime::parse)
        private val slotPattern = Regex("""(?:星期|周)([一二三四五六日天])第?(\d{1,2})(?:[-,](\d{1,2}))?节[:：]?(?:\[([^]]+)]|\(([^)]+)\))""")
        private val range = Regex("""(\d{1,2})(?:-(\d{1,2}))?([单双]?)""")

        // TongJi-Todo's selected-course format, e.g. 星期三 3-4节 [1-16],星期一 3-4节 [2-16双].
        // Reject an incomplete row as a whole instead of guessing every week.
        private fun slots(text: String): List<TongjiSlot> {
            val normalized = text.replace(Regex("""\s+"""), "").replace(Regex("[，、]"), ",")
                .replace(Regex("[~～至—–－]"), "-").replace('【','[').replace('】',']')
                .replace('（','(').replace('）',')')
            val leftover = slotPattern.replace(normalized, "").trim(',', ';', '；')
            if (leftover.isNotEmpty()) return emptyList()
            val result = mutableListOf<TongjiSlot>()
            for (match in slotPattern.findAll(normalized)) {
                val (day, from, to, square, round) = match.destructured
                val first = from.toInt()
                val last = to.toIntOrNull() ?: first
                if (first !in 1..last || last > starts.size) return emptyList()
                val weeks = sortedSetOf<Int>()
                val spec = square.ifEmpty { round }.replace("第", "").replace("周", "")
                    .replace("(单)", "单").replace("(双)", "双")
                for (part in spec.split(',')) {
                    val (a, b, parity) = range.matchEntire(part)?.destructured ?: return emptyList()
                    val low = a.toInt()
                    val high = b.toIntOrNull() ?: low
                    if (low !in 1..high || high > 53) return emptyList()
                    weeks += (low..high).filter { parity.isEmpty() || it % 2 == if (parity == "单") 1 else 0 }
                }
                if (weeks.isEmpty()) return emptyList()
                val weekday = "一二三四五六日".indexOf(day.replace('天', '日')) + 1
                result += TongjiSlot(weekday, first, last, weeks)
            }
            return result
        }

        fun parse(json: String): TongjiTimetable {
            val array = Json.parseToJsonElement(json).jsonArray
            require(array.size in 1..500) { "未找到有效课程列表，请重新选择学期。" }
            val courses = array.map { item ->
                fun field(key: String) = item.jsonObject[key]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
                TongjiCourse(field("name").orEmpty(), field("code"), field("teacher"), field("room"), field("time").orEmpty())
            }
            return TongjiTimetable(courses.associateWith {
                if (it.issue == null) slots(it.time) else emptyList()
            })
        }
    }
}
