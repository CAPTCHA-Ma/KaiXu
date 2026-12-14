package com.kaixu.domain.usecase.scheduling

import com.kaixu.core.platform.CalendarDate
import com.kaixu.core.platform.LocalZone
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.scheduling.Recurrence
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.repository.FixedEventRepository
import com.kaixu.domain.validation.scheduling.FixedEventForm

sealed interface TimetableResult {
    data class Saved(val count: Int, val skipped: Int) : TimetableResult
    data class Review(val confirmation: FixedEventConfirmation) : TimetableResult
}

/** 导入明确选中的单次课。先在同一事务中核对整批，冲突确认期间不持有数据库锁。 */
class ImportCourseTimetable(
    private val repository: FixedEventRepository,
    private val defaultZone: LocalZone,
) {
    suspend operator fun invoke(
        courseId: String, rows: List<FixedEventDraft>, confirmed: FixedEventConfirmation? = null,
        zone: LocalZone = defaultZone,
    ): TimetableResult {
        require(rows.size in 1..500) { "请选中 1 至 500 条课次。" }
        val drafts = rows.map { row ->
            require(row.workspaceId == courseId && row.repeatWeekdays == null && row.repeatUntil == null) {
                "课次须属于当前课程，且不含重复规则。"
            }
            FixedEventForm.normalizedDraft(row, zone)
        }.sortedBy { it.startsAt }
        val start = drafts.first().startsAt
        val end = drafts.maxOf { it.endsAt }
        require(CalendarDate.daysBetween(zone.localDateOf(start), zone.localDateOf(end)) <= 3660) {
            "所选课次跨度过大，请分学期导入。"
        }
        return repository.writeTransaction {
            requireActiveTargetWorkspace(courseId)
            require(findWorkspaceById(courseId)?.kind == WorkspaceKind.COURSE) { "请从课程工作区导入课表。" }
            val existing = Recurrence.expand(
                listAllEvents().filter { it.createdBy == ownerUserId },
                listOverridesIncludingDeleted(), start, end, zone,
            ).filter { it.workspaceId == courseId && it.createdBy == ownerUserId }
                .mapTo(mutableSetOf()) { Triple(it.title, it.startsAt, it.endsAt) }
            val fresh = drafts.filter { existing.add(Triple(it.title, it.startsAt, it.endsAt)) }
            if (fresh.isEmpty()) return@writeTransaction TimetableResult.Saved(0, rows.size)
            require(fresh.zipWithNext().none { (a, b) -> a.endsAt > b.startsAt }) {
                "所选课次之间时间重叠，请取消勾选重复或冲突的行。"
            }
            val conflicts = findOwnerConflicts(ranges = fresh.map { it.startsAt to it.endsAt }, zone = zone)
            if (conflicts.isNotEmpty()) {
                val key = buildString {
                    append("course/").append(courseId)
                    fresh.forEach {
                        append('/').append(it.startsAt).append('/').append(it.endsAt)
                        append('/').append(it.title.length).append(':').append(it.title)
                        val note = it.description.orEmpty()
                        append('/').append(note.length).append(':').append(note)
                        append('/').append(it.reminderOffsetMinutes)
                    }
                }
                val expected = FixedEventConfirmation(key, conflicts)
                if (confirmed != expected) return@writeTransaction TimetableResult.Review(expected)
            }
            fresh.forEach { draft ->
                insertEvent(FixedEvent(
                    id = newSchedulingId(), title = draft.title, startsAt = draft.startsAt, endsAt = draft.endsAt,
                    description = draft.description, workspaceId = courseId, createdBy = ownerUserId,
                    reminderOffsetMinutes = draft.reminderOffsetMinutes,
                ))
            }
            TimetableResult.Saved(fresh.size, rows.size - fresh.size)
        }
    }
}
