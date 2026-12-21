package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.WorkSession

/** Rank feasible slots without introducing artificial busy time or changing the user's hours. */
internal class WeeklyPlacement(
    private val rules: WeekRules,
    zone: LocalZone,
    demandMinutes: Long,
) {
    private class Day(val start: Long, val noon: Long, val afternoon: Long, val end: Long) {
        val tasks = mutableSetOf<String>()
        var morningLoad = 0L
        var afternoonLoad = 0L
        val total get() = morningLoad + afternoonLoad
    }

    private val days = rules.dates.map { date ->
        Day(zone.startOfDayMillis(date), zone.atLocalDateTimeMillis(date, 720 * MINUTE),
            zone.atLocalDateTimeMillis(date, 780 * MINUTE), zone.startOfNextDayMillis(date))
    }
    private val windows = days.zip(rules.dates).flatMap { (day, date) ->
        rules.windows(date).map { day to it.range(date, zone) }
    }

    // Aim to share longer jobs across at least two days when feasible. Round to whole
    // blocks, and never split a long focus block just to satisfy a soft preference.
    private val block = rules.block.toLong()
    private val dailyCapMinutes = if (rules.pace == WeekPace.EARLY) 480L else 300L
    private val dailyTarget = (((demandMinutes + 2 * block - 1) / (2 * block)) * block)
        .coerceIn(90L, dailyCapMinutes).coerceAtLeast(block) * MINUTE
    private val halfTarget = maxOf(maxOf(90L, block) * MINUTE, dailyTarget / 2)

    // Count overlapping commitments once, without the rest buffers used for conflict checks.
    fun includeExisting(events: List<WeekRange>, sessions: List<WorkSession>) {
        val ranges = events + sessions.map { WeekRange(it.startsAt, it.endsAt) }
        var coveredUntil = Long.MIN_VALUE
        for (range in ranges.sortedBy { it.start }) {
            val start = maxOf(range.start, coveredUntil)
            if (start >= range.end) continue
            addLoad(start, range.end)
            coveredUntil = range.end
        }
        sessions.forEach { rememberTask(it) }
    }

    fun include(slot: WorkSession) {
        rememberTask(slot)
        addLoad(slot.startsAt, slot.endsAt)
    }

    private fun rememberTask(slot: WorkSession) {
        val taskId = slot.taskId ?: return
        for (day in days) {
            if (slot.endsAt > day.start && slot.startsAt < day.end) day.tasks.add(taskId)
        }
    }

    private fun addLoad(start: Long, end: Long) {
        for (day in days) {
            if (end <= day.start || start >= day.end) continue
            day.morningLoad += (minOf(end, day.noon) - maxOf(start, day.start)).coerceAtLeast(0)
            day.afternoonLoad += (minOf(end, day.end) - maxOf(start, day.noon)).coerceAtLeast(0)
        }
    }

    private data class Option(
        val range: WeekRange, val short: Boolean, val overflow: Long, val dayRank: Long,
        val day: Long, val continues: Boolean, val halfLoad: Long, val weekLoad: Long, val lunchOverlap: Long,
    )

    private val preference = compareBy<Option> { it.short }
        .thenBy { it.overflow }
        .thenBy { it.dayRank }
        .thenBy { it.day }
        .thenByDescending { it.continues }
        .thenBy { it.halfLoad }
        .thenBy { it.weekLoad }
        .thenBy { it.lunchOverlap }
        .thenBy { it.range.start }

    /** Busy ranges include mandatory rest. Noon is a candidate boundary, never a hard cut. */
    fun choose(
        busy: List<WeekRange>, earliest: Long, latest: Long, quota: Int,
        taskId: String, previousEnd: Long?, compact: Boolean,
    ): WeekRange? {
        val rawFull = minOf(quota, rules.block)
        val target = if (!compact && quota > rules.block && quota >= 2 * rules.minBlock && quota - rules.block < rules.minBlock) {
            quota - rules.minBlock
        } else {
            rawFull
        }
        val full = target * MINUTE
        val minimum = if (rules.pace == WeekPace.FOCUS) full else minOf(rawFull, rules.minBlock) * MINUTE
        val even = rules.pace == WeekPace.EVEN
        val morningTotal = days.sumOf { it.morningLoad }
        val afternoonTotal = days.sumOf { it.afternoonLoad }
        var best: Option? = null
        fun consider(day: Day, start: Long, end: Long) {
            val duration = minOf(full, (end - start) / MINUTE * MINUTE)
            if (duration < minimum) return
            val morning = start < day.noon
            val half = if (morning) day.morningLoad else day.afternoonLoad
            val total = if (morning) morningTotal else afternoonTotal
            val extra = maxOf(0L, day.total + duration - dailyTarget, half + duration - halfTarget)
            val continues = rules.pace == WeekPace.FOCUS && previousEnd != null &&
                start == previousEnd + rules.rest * MINUTE && half + duration <= minOf(halfTarget, dailyTarget / 2)
            val dayRank = when (rules.pace) {
                WeekPace.EVEN -> day.total
                WeekPace.EARLY -> 0L // Earliest day within the load target.
                WeekPace.FOCUS -> when {
                    taskId in day.tasks -> 0L
                    day.total == 0L -> 1L
                    else -> 2L // Share a day with other work only after checking empty days.
                }
            }
            val lunch = (minOf(day.afternoon, start + duration) - maxOf(day.noon, start)).coerceAtLeast(0)
            val option = Option(WeekRange(start, start + duration), duration < full,
                if (even) 0 else extra, dayRank, day.start, continues, half, if (even) total else 0, lunch)
            val prior = best
            if (prior == null || preference.compare(option, prior) < 0) best = option
        }

        fun gap(day: Day, start: Long, end: Long) {
            if (end - start < minimum) return
            if (compact) {
                consider(day, start, end)
                return
            }
            // Prefer an afternoon start after lunch when it still fits the same block.
            val afterLunch = maxOf(day.afternoon, start)
            if (start < day.noon || afterLunch + full > end) consider(day, start, end)
            if (afterLunch + full <= end) consider(day, afterLunch, end)
            else if (start < day.noon) consider(day, day.noon, end)
        }

        for ((day, window) in windows) {
            var start = maxOf(earliest, window.start)
            val end = minOf(latest, window.end)
            if (end - start < minimum) continue
            for (block in busy) {
                if (block.end <= start) continue
                if (block.start >= end || start >= end) break
                gap(day, start, block.start)
                if (compact && best != null) return best?.range
                start = ((block.end + MINUTE - 1) / MINUTE) * MINUTE
            }
            gap(day, start, end)
            if (compact && best != null) return best?.range
        }
        return best?.range
    }
}
