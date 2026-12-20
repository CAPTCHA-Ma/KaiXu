package com.kaixu.desktop.presentation.ui.scheduling

import com.kaixu.domain.usecase.scheduling.*
import com.kaixu.domain.model.tasks.Task
import java.time.DayOfWeek
import java.time.LocalDate

internal data class WindowInput(val start: String, val end: String) {
    constructor(window: TimeWindow) : this(minuteToClock(window.from), endClock(window.until))

    fun value(): TimeWindow {
        fun minute(text: String) = if (text.replace('：', ':') == "24:00") 1440 else
            requireNotNull(clockMillis(text)) { "请输入完整时间" }.div(MINUTE_MS).toInt()
        return TimeWindow(minute(start), minute(end))
    }
}

internal fun List<WindowInput>.ordered(): List<TimeWindow> {
    val result = map { it.value() }.sortedBy { it.from }
    require(result.zipWithNext().all { (a, b) -> a.until <= b.from }) { "时段有重叠" }
    return result
}

// Prefer a useful free interval after the last one, then search earlier gaps.
internal fun List<TimeWindow>.nextWindow(): WindowInput? {
    val gaps = (listOf(0) + map { it.until }).zip(map { it.from } + 1440)
        .filter { (start, end) -> end > start }
    val (a, b) = gaps.firstOrNull { it.first >= (lastOrNull()?.until ?: 0) && it.second - it.first >= 60 }
        ?: gaps.maxByOrNull { it.second - it.first } ?: return null
    val start = when {
        a <= 540 && b >= 600 -> 540
        b - a >= 120 -> a + 60
        else -> a
    }
    return WindowInput(TimeWindow(start, minOf(b, start + 120)))
}

/** Drag in an empty gap to add a window, or pull the nearest end of an existing one. */
internal fun dragWindows(windows: List<TimeWindow>, anchor: Int, cursor: Int): List<TimeWindow> {
    val hit = windows.indexOfFirst { anchor in it.from..it.until }
    val left = windows.lastOrNull { it.until < anchor }?.until ?: 0
    val right = windows.firstOrNull { it.from > anchor }?.from ?: 1440
    val end = cursor.coerceIn(left, right)
    if (hit < 0) {
        if (anchor == end) return windows
        return (windows + TimeWindow(minOf(anchor, end), maxOf(anchor, end))).sortedBy { it.from }
    }
    val original = windows[hit]
    val previous = windows.getOrNull(hit - 1)?.until ?: 0
    val next = windows.getOrNull(hit + 1)?.from ?: 1440
    val adjusted = if (anchor - original.from < original.until - anchor)
        original.copy(from = cursor.coerceIn(previous, original.until - minOf(15, original.until - original.from)))
    else original.copy(until = cursor.coerceIn(original.from + minOf(15, original.until - original.from), next))
    return windows.toMutableList().also { it[hit] = adjusted }
}

// Half-open intervals let a session end exactly when a break begins (and vice versa).
private fun TimeWindow.availableWithin(base: TimeWindow, exclusions: List<TimeWindow>): List<TimeWindow> = buildList {
    var cursor = maxOf(from, base.from)
    val end = minOf(until, base.until)
    for (pause in exclusions) {
        if (pause.from >= end) break
        if (cursor < pause.from) add(TimeWindow(cursor, pause.from))
        cursor = maxOf(cursor, pause.until)
    }
    if (cursor < end) add(TimeWindow(cursor, end))
}

internal data class WeekForm(
    val day: LocalDate, val days: Int = 7,
    val common: WindowInput = WindowInput("09:00", "18:00"),
    val length: String = "45", val minLength: String = "25", val rest: String = "10", val pace: WeekPace = WeekPace.EVEN,
    val custom: Map<LocalDate, List<WindowInput>> = emptyMap(),
    val exclusions: List<TimeWindow> = emptyList(),
) {
    val dates get() = List(days) { day.plusDays(it.toLong()) }
    fun hours(date: LocalDate) = custom[date] ?: listOf(common)
    fun edit(date: LocalDate, windows: List<WindowInput>) = copy(custom = custom + (date to windows))
    fun weekendOff() = copy(custom = custom + dates.filter { it.dayOfWeek.value > 5 }
        .associateWith { emptyList<WindowInput>() })

    fun period(first: LocalDate, count: Int, routine: WeeklyRoutine?): WeekForm {
        val next = copy(day = first, days = count)
        // Keep exceptions on their actual dates. Only saved routines recur on future dates.
        return next.copy(custom = buildMap {
            putAll(custom)
            for (date in next.dates) {
                val hours = custom[date] ?: routine?.on(date.toString())?.map(::WindowInput)
                if (hours != null) put(date, hours)
            }
        })
    }

    fun rules(allowOutsideHours: Boolean = false): WeekRules {
        val base = common.value()
        val overrides = dates.filter { it in custom || exclusions.isNotEmpty() }.associate { date ->
            try {
                val windows = hours(date).ordered()
                date.toString() to if (allowOutsideHours || exclusions.isNotEmpty()) {
                    windows.flatMap { it.availableWithin(base, exclusions) }
                } else windows
            } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException("${date.monthValue}/${date.dayOfMonth}  ${error.message}", error)
            }
        }
        return WeekRules(
            date = day.toString(),
            days = days,
            from = base.from,
            until = base.until,
            block = length.toIntOrNull() ?: 0,
            rest = rest.toIntOrNull() ?: -1,
            pace = pace,
            availability = overrides,
            allowOutsideHours = allowOutsideHours,
            minBlock = minLength.toIntOrNull() ?: 0,
        )
    }

    fun asRoutine(): WeeklyRoutine {
        require(days == 7)
        val rules = rules()
        return WeeklyRoutine(dates.sortedBy { it.dayOfWeek }.map { rules.windows(it.toString()) })
    }
}

internal fun LocalDate.monday(): LocalDate = with(DayOfWeek.MONDAY)

internal fun WeeklyPlan.form() = WeekForm(
    LocalDate.parse(rules.date), rules.days, WindowInput(TimeWindow(rules.from, rules.until)),
    rules.block.toString(), rules.minBlock.toString(), rules.rest.toString(), rules.pace,
    rules.availability.entries.associate { (date, ranges) -> LocalDate.parse(date) to ranges.map(::WindowInput) },
)

internal enum class DueGroup(val label: String) {
    CURRENT("范围内截止"), OVERDUE("已逾期"), LATER("以后截止"), EARLIER("范围前截止"), NONE("无截止日期")
}

// A date-only deadline includes the whole local day. An exact deadline expires at the instant.
internal fun Task.weekCutoff(): Long? = deadlineAt ?: deadlineDate?.let { LocalDate.parse(it).plusDays(1).atMinute(0) }

internal fun Task.expiredForWeek(now: Long) = weekCutoff()?.let { it <= now } == true

internal fun Iterable<Task>.weekSelection(now: Long): Set<String> =
    asSequence().filterNot { it.expiredForWeek(now) }.take(50).map { it.id }.toSet()

internal fun Task.dueGroup(form: WeekForm, now: Long): DueGroup {
    val due = deadlineDate?.let(LocalDate::parse) ?: deadlineAt?.let(::dayOf) ?: return DueGroup.NONE
    return when {
        expiredForWeek(now) -> DueGroup.OVERDUE
        due < form.day -> DueGroup.EARLIER
        due >= form.day.plusDays(form.days.toLong()) -> DueGroup.LATER
        else -> DueGroup.CURRENT
    }
}

// Explicit choices survive changes to the suggested date range, including opt-outs.
internal fun WeekForm.suggest(
    rows: List<Task>, now: Long, workspace: String?, choices: Map<String, Boolean>,
): Set<String> {
    val included = rows.filter { choices[it.id] == true }.weekSelection(now).toMutableSet()
    val automatic = rows.asSequence().filter { it.id !in choices && (workspace == null || it.workspaceId == workspace) }
        .filter { it.dueGroup(this, now) == DueGroup.CURRENT }
    return automatic.take(50 - included.size).mapTo(included) { it.id }
}
