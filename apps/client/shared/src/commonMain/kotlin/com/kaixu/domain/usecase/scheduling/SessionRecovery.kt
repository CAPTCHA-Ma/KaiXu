package com.kaixu.domain.usecase.scheduling

data class AllocationSettings(
    val minutes: Int,
    val maxMinutes: Int,
    val breakMinutes: Int,
    val pace: SessionPace,
    val window: DailyWorkWindow,
    val start: Long,
)

data class AllocationAlternative(val settings: AllocationSettings, val plan: SessionAllocation)
data class AllocationPreview(val plan: SessionAllocation, val alternatives: List<AllocationAlternative>)

/** 对同一份空档和保留草稿试排，每个备选都可以按原参数重放。放宽范围只在预览时生效。 */
fun WorkSessionSuggestions.preview(
    settings: AllocationSettings,
    reserved: List<WorkSessionSlot> = emptyList(),
): AllocationPreview {
    fun plan(s: AllocationSettings) =
        allocate(s.minutes, s.maxMinutes, s.breakMinutes, s.pace, s.window, reserved, s.start)

    val base = plan(settings)
    if (base.missingMinutes == 0 || base.truncated || deadlineMillis?.let { it <= nowMillis } == true) {
        return AllocationPreview(base, emptyList())
    }
    val options = mutableListOf<AllocationAlternative>()
    fun consider(candidate: AllocationSettings) {
        if (candidate == settings) return
        var result = plan(candidate)
        if (result.truncated || result.allocatedMinutes <= base.allocatedMinutes) return
        var adjusted = candidate
        if (candidate.start < settings.start) {
            // 以分钟为单位反查能保留相同工时的最晚起点，避免把整份方案直接推到清晨或前一天。
            var early = result.slots.first().startsAt / MINUTE
            var late = minOf(settings.start, pageEndMillis) / MINUTE
            while (early < late) {
                val mid = early + (late - early + 1) / 2
                val next = plan(candidate.copy(start = mid * MINUTE))
                if (!next.truncated && next.allocatedMinutes >= result.allocatedMinutes) {
                    early = mid
                    result = next
                } else late = mid - 1
            }
            adjusted = candidate.copy(start = early * MINUTE)
            result = plan(adjusted)
        }
        if (result.allocatedMinutes > base.allocatedMinutes) options += AllocationAlternative(adjusted, result)
    }

    if (settings.start > nowMillis) consider(settings.copy(start = nowMillis))
    if (settings.breakMinutes > 5) consider(settings.copy(breakMinutes = 5))
    // 只建议扩到白天和晚间，通宵必须由用户显式选择。
    val wider = DailyWorkWindow(minOf(360, settings.window.startMinute), maxOf(1380, settings.window.endMinute))
    if (wider != settings.window) {
        consider(settings.copy(window = wider))
        if (settings.start > nowMillis) consider(settings.copy(window = wider, start = nowMillis))
    }
    val ranked = options.sortedWith(compareBy<AllocationAlternative> { it.plan.missingMinutes }
        .thenBy { it.settings.window != settings.window }
        .thenBy { it.settings.breakMinutes != settings.breakMinutes }
        .thenByDescending { it.settings.start })
        .distinctBy { it.plan.slots }.take(2)
    return AllocationPreview(base, ranked)
}
