package com.kaixu.desktop.presentation.ui.records

import com.kaixu.core.platform.CalendarDate
import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.validation.tasks.TaskInput

internal val RecordZone: LocalZone = LocalZone.of("Asia/Shanghai")

internal data class DeadlineDisplay(
    val label: String,
    val hint: String?,
    val isOverdue: Boolean,
)

/** 事项详情页共用的时间、时长与截止展示/解析工具，统一委托 shared 领域日期与时区规则。 */
internal object RecordTimeFormatter {
    private val WeekdayNames = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    private val ShortWeekdayChars = listOf("一", "二", "三", "四", "五", "六", "日")

    fun weekdayLabel(date: String): String =
        WeekdayNames.getOrElse(CalendarDate.isoWeekday(date) - 1) { "" }

    fun weekdayShortChar(isoDay: Int): String =
        ShortWeekdayChars.getOrElse(isoDay - 1) { "" }

    fun formatMonthDay(date: String): String {
        if (date.length < 10) return date
        val month = date.substring(5, 7).toIntOrNull() ?: return date
        val day = date.substring(8, 10).toIntOrNull() ?: return date
        return "${month}月${day}日"
    }

    fun formatFullDateWithWeekday(date: String): String {
        if (date.length < 10) return date
        val year = date.substring(0, 4)
        return "${year}年${formatMonthDay(date)} ${weekdayLabel(date)}"
    }

    fun formatDateWithWeekday(date: String, today: String): String = when (date) {
        today -> "今天 · ${formatMonthDay(date)}"
        CalendarDate.plusDays(today, 1) -> "明天 · ${formatMonthDay(date)}"
        CalendarDate.plusDays(today, -1) -> "昨天 · ${formatMonthDay(date)}"
        else -> "${formatMonthDay(date)} ${weekdayLabel(date)}"
    }

    fun formatClock(epochMillis: Long, zone: LocalZone = RecordZone): String {
        val timeOfDayMinutes = (zone.localTimeOfDayMillis(epochMillis) / 60_000L).toInt().coerceIn(0, 23 * 60 + 59)
        val h = timeOfDayMinutes / 60
        val m = timeOfDayMinutes % 60
        return "${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}"
    }

    fun formatDateTimeCompact(epochMillis: Long, zone: LocalZone = RecordZone): String {
        val date = zone.localDateOf(epochMillis)
        return "${formatMonthDay(date)} ${formatClock(epochMillis, zone)}"
    }

    fun formatClockRange(startsAt: Long, endsAt: Long, zone: LocalZone = RecordZone): String =
        "${formatClock(startsAt, zone)} – ${formatClock(endsAt, zone)}"

    fun formatDurationMinutes(totalMinutes: Int, compact: Boolean = true): String {
        val clamped = totalMinutes.coerceAtLeast(0)
        val hours = clamped / 60
        val mins = clamped % 60
        return when {
            hours > 0 && mins > 0 -> if (compact) "${hours}h ${mins}m" else "$hours 小时 $mins 分钟"
            hours > 0 -> "$hours 小时"
            else -> "$mins 分钟"
        }
    }

    fun formatDurationMillis(millis: Long, compact: Boolean = true): String {
        val totalMinutes = (millis / 60_000L).toInt().coerceAtLeast(0)
        return if (totalMinutes == 0 && millis > 0L) "< 1 分钟" else formatDurationMinutes(totalMinutes, compact)
    }

    fun formatCompactMinutes(millis: Long): String = "${(millis / 60_000L).coerceAtLeast(0L)}m"

    fun formatTimerClock(millis: Long): String {
        val totalSec = (millis / 1_000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return "${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
    }

    fun formatRepeatWeekdays(days: Set<Int>): String =
        "每周" + days.sorted().joinToString("、") { weekdayShortChar(it) }

    fun formatDeadline(
        deadline: TaskDeadline,
        isCompleted: Boolean,
        nowMillis: Long,
        zone: LocalZone = RecordZone,
    ): DeadlineDisplay? {
        val today = zone.localDateOf(nowMillis)
        return when (deadline) {
            TaskDeadline.None -> null
            is TaskDeadline.DateOnly -> {
                val deltaDays = CalendarDate.daysBetween(today, deadline.date)
                val overdue = !isCompleted && deltaDays < 0
                val hint = when {
                    isCompleted -> null
                    deltaDays < 0 -> "已逾期 ${-deltaDays} 天"
                    deltaDays == 0L -> "今天截止"
                    deltaDays == 1L -> "明天截止"
                    else -> "剩 $deltaDays 天"
                }
                DeadlineDisplay(
                    label = "${formatMonthDay(deadline.date)} 截止",
                    hint = hint,
                    isOverdue = overdue,
                )
            }
            is TaskDeadline.ExactTime -> {
                val date = zone.localDateOf(deadline.epochMillis)
                val clock = formatClock(deadline.epochMillis, zone)
                val diffMillis = deadline.epochMillis - nowMillis
                val overdue = !isCompleted && diffMillis < 0L
                val hint = when {
                    isCompleted -> null
                    overdue -> {
                        val overHours = (-diffMillis + 3_599_999L) / 3_600_000L
                        if (overHours >= 24L) "已逾期 ${overHours / 24L} 天" else "已逾期 $overHours 小时"
                    }
                    diffMillis < 3_600_000L -> "剩 ${((diffMillis + 59_999L) / 60_000L).coerceAtLeast(1L)} 分钟"
                    diffMillis < 86_400_000L -> "剩 ${diffMillis / 3_600_000L} 小时"
                    else -> "剩 ${diffMillis / 86_400_000L} 天"
                }
                DeadlineDisplay(
                    label = "${formatMonthDay(date)} $clock 截止",
                    hint = hint,
                    isOverdue = overdue,
                )
            }
        }
    }

    fun parseClockToMillisOfDay(clock: String): Long? {
        val trimmed = clock.trim()
        val match = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(trimmed) ?: return null
        val h = match.groupValues[1].toIntOrNull() ?: return null
        val m = match.groupValues[2].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return (h * 60L + m) * 60_000L
    }

    fun parseDateAndClock(date: String, clock: String, zone: LocalZone = RecordZone): Long? {
        val cleanDate = date.trim()
        if (!TaskInput.isValidDate(cleanDate)) return null
        val millisOfDay = parseClockToMillisOfDay(clock) ?: return null
        return zone.atLocalDateTimeMillis(cleanDate, millisOfDay)
    }

    fun shiftClock(clock: String, addMinutes: Int): String {
        val currentMs = parseClockToMillisOfDay(clock) ?: return clock
        val totalMin = ((currentMs / 60_000L).toInt() + addMinutes).coerceIn(0, 23 * 60 + 55)
        val h = totalMin / 60
        val m = totalMin % 60
        return "${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}"
    }
}
