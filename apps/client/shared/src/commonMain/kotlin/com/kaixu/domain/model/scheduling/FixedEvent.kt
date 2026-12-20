package com.kaixu.domain.model.scheduling

/** 供仓储/业务层使用；不包含 Room 或同步存储字段。时间使用 UTC 毫秒。 */
data class FixedEvent(
    val id: String,
    val title: String,
    val startsAt: Long,
    val endsAt: Long,
    val description: String? = null,
    val workspaceId: String? = null,
    val createdBy: String = "00000000-0000-0000-0000-000000000001",
    val reminderOffsetMinutes: Int? = null,
    /** 每周重复的 ISO 星期序号（周一=1…周日=7）；null 表示一次性事件。 */
    val repeatWeekdays: Set<Int>? = null,
    /** 每周重复的结束日期（含当天，"YYYY-MM-DD"）；与 repeatWeekdays 同时为空或同时非空。 */
    val repeatUntil: String? = null,
    val seriesId: String? = null,
    val originalDate: String? = null,
    val isOverride: Boolean = false,
    /** 已取消的例外课次：保留占位以隐藏序列中的该次。 */
    val isCancelled: Boolean = false,
    val localNotes: FixedEventNotes = FixedEventNotes(),
) {
    val isRecurring: Boolean get() = repeatWeekdays != null
    val isOccurrenceOverride: Boolean get() = seriesId != null && originalDate != null
}

/** 新建/编辑固定事件的业务输入；时间使用 UTC 毫秒。 */
data class FixedEventDraft(
    val title: String,
    val startsAt: Long,
    val endsAt: Long,
    val description: String? = null,
    val workspaceId: String? = null,
    val repeatWeekdays: Set<Int>? = null,
    val repeatUntil: String? = null,
    val reminderOffsetMinutes: Int? = null,
    /** 仅详情编辑器提交。其他入口改期时沿用原记录。 */
    val localNotes: FixedEventNotes? = null,
)

/** 随本机事件保存。单次事件用空键，重复事件按课次日期记录进度。 */
data class FixedEventNotes(
    val location: String = "",
    val steps: List<Step> = emptyList(),
    val links: List<Link> = emptyList(),
) {
    data class Step(val id: String, val text: String, val completedOn: Set<String> = emptySet())
    data class Link(val id: String, val name: String, val content: String, val isLink: Boolean)

    /** 仅本次转成独立行；拆分序列时，首课进度跟随改期，其他课次仍按日期隔离。 */
    internal fun rescheduled(from: String, to: String): FixedEventNotes {
        if (from == to) return this
        return copy(steps = steps.map { step ->
            val keep = if (to.isEmpty()) emptySet() else step.completedOn.filter { it > to && it != from }.toSet()
            step.copy(completedOn = if (from in step.completedOn) keep + to else keep)
        })
    }
}

/** 编辑重复事件时的影响范围。 */
enum class EditScope { THIS_OCCURRENCE, THIS_AND_FUTURE }

/** 日/周视图中展开后的一条日程。 */
data class ScheduleOccurrence(
    val key: String,
    val eventId: String,
    val title: String,
    val startsAt: Long,
    val endsAt: Long,
    val description: String? = null,
    val workspaceId: String? = null,
    val createdBy: String,
    val reminderOffsetMinutes: Int? = null,
    val seriesId: String? = null,
    val originalDate: String? = null,
    val repeatWeekdays: Set<Int>? = null,
    val repeatUntil: String? = null,
) {
    val isRecurring: Boolean get() = seriesId != null || repeatWeekdays != null
}
