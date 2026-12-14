package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.LocalZone

enum class SessionPace { COMPACT, BALANCED }

const val MAX_PREVIEW_PARTS = 50

/** 缺口始终相对原始目标计算。部分方案只供预览，调用方必须另行取得确认。 */
data class SessionAllocation(
    val requestedMinutes: Int,
    val slots: List<WorkSessionSlot>,
    val truncated: Boolean,
    val balancedFallback: Boolean,
) {
    val allocatedMinutes = slots.sumOf { it.minutes }.toInt()
    val missingMinutes = requestedMinutes - allocatedMinutes
}

internal fun List<WorkSessionSlot>.allocateSessions(
    minutes: Int,
    maxMinutes: Int,
    breakMinutes: Int,
    pace: SessionPace,
    zone: LocalZone,
): SessionAllocation {
    val compact = planUpTo(minutes, maxMinutes, breakMinutes)
    val target = compact.sumOf { it.minutes }.toInt()
    val distribute = pace == SessionPace.BALANCED && target >= 2 * minOf(15, maxMinutes)
    val spread = if (distribute) acrossDays(target, maxMinutes, breakMinutes, zone) else null
    // 跨午夜休息可能挤占下一天的额度。分天方案不得损失原本能安排的工时。
    val usableSpread = spread?.takeIf { it.size <= MAX_PREVIEW_PARTS }
    val chosen = usableSpread ?: compact
    return SessionAllocation(minutes, chosen.take(MAX_PREVIEW_PARTS), chosen.size > MAX_PREVIEW_PARTS,
        balancedFallback = distribute && usableSpread == null)
}

/** 先满足空闲较少的日期，再把剩余分钟均分；余数给更早的日期。 */
private fun List<WorkSessionSlot>.acrossDays(
    target: Int,
    maxMinutes: Int,
    breakMinutes: Int,
    zone: LocalZone,
): List<WorkSessionSlot>? {
    val days = groupBy { zone.localDateOf(it.startsAt) }.values.toList()
    if (days.size < 2) return null
    val capacity = days.map { day ->
        day.planUpTo(target, maxMinutes, breakMinutes).sumOf { it.minutes }.toInt()
    }
    // 时间充足时优先保留有意义的专注块。只有不够排满时才启用更短的日期。
    val minimum = minOf(15, maxMinutes)
    val preferred = days.indices.filter { capacity[it] >= minimum }
    val countByDuration = (target / minimum).coerceAtLeast(1)
    val selected = preferred.take(countByDuration).takeIf { indices -> indices.sumOf { capacity[it] } >= target }
        ?: days.indices.toList()
    if (selected.size < 2) return null
    val quotas = IntArray(days.size)
    var remaining = target
    val order = selected.sortedBy { capacity[it] }
    for ((index, day) in order.withIndex()) {
        val count = order.size - index
        val share = remaining / count
        if (capacity[day] > share) {
            order.drop(index).sorted().forEachIndexed { rank, i ->
                quotas[i] = share + if (rank < remaining % count) 1 else 0
            }
            break
        }
        quotas[day] = capacity[day]
        remaining -= capacity[day]
    }
    val result = mutableListOf<WorkSessionSlot>()
    for ((i, day) in days.withIndex()) {
        if (quotas[i] == 0) continue
        val ready = result.lastOrNull()?.let { it.endsAt + breakMinutes * MINUTE } ?: day.first().startsAt
        val available = day.mapNotNull {
            if (ready < it.endsAt) it.copy(startsAt = maxOf(ready, it.startsAt)) else null
        }
        val pieces = available.splitSession(quotas[i], maxMinutes, breakMinutes)
        if (pieces.isEmpty()) return null
        result += pieces
    }
    return result
}

/** 保留原来的整段拆分契约，无法完整安排时不返回部分结果。 */
fun List<WorkSessionSlot>.splitSession(
    minutes: Int,
    maxMinutes: Int,
    breakMinutes: Int,
): List<WorkSessionSlot> = planUpTo(minutes, maxMinutes, breakMinutes)
    .takeIf { slots -> slots.sumOf { it.minutes } == minutes.toLong() }.orEmpty()

/** 在少量整段中平均分配，避免长段之后只剩几分钟。 */
private fun List<WorkSessionSlot>.evenPieces(
    minutes: Int,
    maxMinutes: Int,
    breakMinutes: Int,
): List<WorkSessionSlot> {
    val result = mutableListOf<WorkSessionSlot>()
    var remaining = minutes
    var ready = first().startsAt
    for (window in this) {
        var cursor = maxOf(ready, window.startsAt)
        while (remaining > 0) {
            val parts = (remaining - 1) / maxMinutes + 1
            val length = (remaining - 1) / parts + 1
            val end = cursor + length * MINUTE
            if (end > window.endsAt) break
            result += WorkSessionSlot(cursor, end)
            remaining -= length
            if (remaining == 0) return result
            ready = end + breakMinutes * MINUTE
            cursor = ready
        }
    }

    return emptyList()
}

/** 输入为 freeTime 返回的一周空档。优先均分，无法均分时再利用零碎时间。 */
private fun List<WorkSessionSlot>.planUpTo(
    minutes: Int,
    maxMinutes: Int,
    breakMinutes: Int,
): List<WorkSessionSlot> {
    require(minutes > 0 && maxMinutes > 0 && breakMinutes >= 0)
    if (isEmpty()) return emptyList()
    if (sumOf { it.minutes } >= minutes) {
        val even = evenPieces(minutes, maxMinutes, breakMinutes)
        if (even.isNotEmpty()) return even
    }
    // 休息可能跨过日程，抢占下个空档。按分钟反推每个起点之后最多还能排多久。
    val origin = first().startsAt
    val span = (last().endsAt - origin) / MINUTE
    require(span in 1L..8 * 1440L) { "请在当前周内拆分" }
    val room = IntArray(span.toInt())
    for (window in this) {
        val start = ((window.startsAt - origin) / MINUTE).toInt()
        val end = ((window.endsAt - origin) / MINUTE).toInt()
        for (i in start until end) room[i] = minOf(end - i, maxMinutes)
    }
    val best = IntArray(room.size + 1)
    fun after(i: Int, length: Int) = minOf(span, i + length + breakMinutes.toLong()).toInt()
    for (i in room.indices.reversed()) {
        val length = room[i]
        // 延长一段 n 分钟，后续可排时长最多减少 n 分钟，因此只需比较尽量排满和跳过。
        best[i] = if (length == 0) best[i + 1] else maxOf(best[i + 1], length + best[after(i, length)])
    }
    var remaining = minOf(minutes, best[0])
    if (remaining in 1 until minutes) {
        val partial = evenPieces(remaining, maxMinutes, breakMinutes)
        if (partial.isNotEmpty()) return partial
    }
    val result = mutableListOf<WorkSessionSlot>()
    var i = 0
    while (remaining > 0) {
        val length = minOf(remaining, room[i])
        if (length == 0 || length + best[after(i, length)] < remaining) {
            i++
            continue
        }
        result += WorkSessionSlot(origin + i * MINUTE, origin + (i + length) * MINUTE)
        remaining -= length
        i = after(i, length)
    }
    // 容量最优解可能在某个空档留下很短的尾段。只在同一连续空档内重新均分，保持两端和休息不动。
    var next = 0
    for (window in this) {
        val first = next
        while (next < result.size && result[next].startsAt < window.endsAt) next++
        if (next - first < 2) continue
        var cursor = result[first].startsAt
        var work = result.subList(first, next).sumOf { it.minutes }
        for (part in first until next) {
            val length = (work - 1) / (next - part) + 1
            result[part] = WorkSessionSlot(cursor, cursor + length * MINUTE)
            work -= length
            cursor = result[part].endsAt + breakMinutes * MINUTE
        }
    }
    return result
}
