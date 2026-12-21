package com.kaixu.desktop.presentation.ui.workspaces

import com.kaixu.core.platform.CalendarDate
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.workspaces.*
import com.kaixu.domain.validation.scheduling.FixedEventForm
import java.util.UUID

internal data class CourseGroup(
    val header: CourseHeader, val rows: List<TimetableRow>, val newName: String,
    val target: String?, val reason: String, val chosenByUser: Boolean = false,
)

internal const val NEW_COURSE = "new"
internal const val SKIP_COURSE = "skip"

internal data class CourseReview(
    val courses: List<Workspace>, val events: List<FixedEvent>,
    val meetings: List<ScheduleOccurrence>, val sessions: List<WorkSession>,
    val deleted: Set<String>,
) {
    fun group(rows: List<TimetableRow>): List<CourseGroup> {
        val names = courses.mapTo(mutableSetOf()) { it.name }
        val knownLessons = events.mapTo(mutableSetOf()) { it.id } + deleted
        return rows.groupBy { row ->
            val h = row.course
            when {
                h.workspaceId != null -> listOf("id", h.workspaceId)
                h.details.code != null -> listOf("code", h.details.code, h.details.term)
                else -> listOf("name", h.name, h.details.teacher, h.details.term)
            }
        }.values.map { items ->
            val h = items.first().course
            val d = h.details
            items.forEach {
                require(it.course.copy(details = it.course.details.copy(classroom = null)) ==
                    h.copy(details = d.copy(classroom = null))) {
                    "第 ${it.line} 行与第 ${items.first().line} 行课程资料不一致，请核对编号、教师和学期。"
                }
            }
            fun numberedName(number: Int): String {
                val suffix = " · " + listOfNotNull(d.term, d.teacher, d.code, number.toString()).joinToString(" ").takeLast(65)
                return h.name.take(100 - suffix.length) + suffix
            }
            val exact = courses.filter {
                if (h.workspaceId != null) it.id == h.workspaceId
                else if (d.code != null) d.code == it.details.code && d.term == it.details.term
                else {
                    // A generated suffix is not identity. Require a source record from this course
                    // before matching a renamed import, even when the subject and term agree.
                    val metadataMatches = d.teacher == it.details.teacher && d.term == it.details.term
                    val original = h.name == it.name && d == it.details
                    val suffixIndex = it.name.substringAfterLast(' ').toIntOrNull()
                    val sameName = it.name == h.name || suffixIndex != null && it.name == numberedName(suffixIndex)
                    original || metadataMatches && sameName && items.any { row -> lessonId(it.id, row.recordId) in knownLessons }
                }
            }
            val similar = courses.filter { it.name == h.name || d.code != null && it.details.code == d.code }
                .sortedByDescending { it.details.teacher == d.teacher && it.details.term == d.term }
            val match = exact.singleOrNull()
            val (target, reason) = when {
                match?.status == WorkspaceStatus.ARCHIVED -> null to "已归档，请恢复或另建"
                match != null -> match.id to "已匹配"
                h.workspaceId != null -> null to "未找到指定工作区"
                exact.size > 1 || similar.isNotEmpty() -> null to "同名或同编号，请核对"
                else -> NEW_COURSE to "新课程"
            }
            var name = h.name
            var next = 1
            while (!names.add(name)) name = numberedName(next++)
            CourseGroup(h, items.sortedBy { it.draft.startsAt }, name, target, reason)
        }
    }

    // Deselecting a meeting must never opt the user into another row for the same time.
    fun omit(entry: MeetingReview, reviews: List<MeetingReview>): Set<String> = reviews.filter {
        val sameTarget = if (entry.group.target == NEW_COURSE) it.group == entry.group
            else it.group.target == entry.group.target
        val left = it.row.draft
        val right = entry.row.draft
        sameTarget && left.title == right.title && left.startsAt == right.startsAt && left.endsAt == right.endsAt
    }.mapTo(mutableSetOf()) { it.row.recordId }

    fun check(groups: List<CourseGroup>, excluded: Set<String>): List<MeetingReview> {
        val seen = mutableMapOf<List<Any>, TimetableRow>()
        val byId = events.associateBy { it.id }
        val rows = groups.flatMap { group -> group.rows.map { group to it } }
        val preliminary = rows.map { (group, row) ->
            val target = group.target
            val d = row.draft
            val id = lessonId(target.orEmpty(), row.recordId)
            val source = byId[id]
            val fillLocation = source != null && source.workspaceId == target && source.title == d.title &&
                source.startsAt == d.startsAt && source.endsAt == d.endsAt && source.localNotes.location.isBlank() &&
                !row.course.details.classroom.isNullOrBlank() && row.recordId.startsWith("tongji:")
            val same = meetings.any { it.workspaceId == target && it.title == d.title &&
                it.startsAt == d.startsAt && it.endsAt == d.endsAt }
            val key = listOf(if (target == NEW_COURSE) group.newName else target.orEmpty(), d.title, d.startsAt, d.endsAt)
            val blocked = when {
                target == null -> "待选课程"
                target == SKIP_COURSE -> "已跳过"
                id in deleted -> "已删除，保留删除状态"
                fillLocation -> null
                source != null && (source.title != d.title || source.startsAt != d.startsAt ||
                    source.endsAt != d.endsAt || source.description != row.lessonNote()) -> "来源已变，保留原课次"
                same || source != null -> "重复"
                row.recordId in excluded -> null
                key in seen && seen.getValue(key).lessonNote() != row.lessonNote() ->
                    "地点或备注不同，取消第 ${seen.getValue(key).line} 行可改选"
                key in seen -> "重复"
                else -> null
            }
            if (blocked == null && row.recordId !in excluded) seen[key] = row
            MeetingReview(group, row, blocked, blocked == null && row.recordId !in excluded,
                fillLocation = fillLocation)
        }
        return preliminary.map { entry ->
            if (!entry.selected || entry.fillLocation) return@map entry
            val d = entry.row.draft
            fun overlaps(from: Long, to: Long) = from < d.endsAt && to > d.startsAt
            val other = preliminary.find { it !== entry && it.selected && overlaps(it.row.draft.startsAt, it.row.draft.endsAt) }
            val event = meetings.find { overlaps(it.startsAt, it.endsAt) }
            when {
                other != null -> entry.copy(clash = "与第 ${other.row.line} 行重叠", internal = true)
                event != null -> entry.copy(clash = "与「${event.title}」冲突")
                sessions.any { overlaps(it.startsAt, it.endsAt) } -> entry.copy(clash = "与个人时段冲突")
                else -> entry
            }
        }
    }
}

internal data class MeetingReview(
    val group: CourseGroup, val row: TimetableRow, val blocked: String?, val selected: Boolean,
    val clash: String? = null, val internal: Boolean = false,
    val fillLocation: Boolean = false,
)

private fun TimetableRow.lessonNote() =
    listOfNotNull(course.details.classroom, draft.description).joinToString(" · ").ifBlank { null }

private fun lessonId(course: String, record: String) =
    UUID.nameUUIDFromBytes("kaixu:timetable:$course:$record".toByteArray()).toString()

internal suspend fun LocalDataSources.reviewCourses(rows: List<TimetableRow>): CourseReview = writeTransaction {
    val from = rows.minOf { it.draft.startsAt }
    val until = rows.maxOf { it.draft.endsAt }
    require(CalendarDate.daysBetween(RecordZone.localDateOf(from), RecordZone.localDateOf(until)) <= 3660) {
        "课次跨度过大，请按学期拆分。"
    }
    val events = fixedEvents.listEvents().filter { it.createdBy == actorId }.sortedBy { it.id }
    CourseReview(
        workspaces.listWorkspaces(null).filter { it.kind == WorkspaceKind.COURSE && it.ownerUserId == actorId }
            .sortedBy { it.id },
        events,
        Recurrence.expand(events, fixedEvents.listOverridesIncludingDeleted(), from, until, RecordZone),
        workSessions.listWorkSessionsInRange(actorId, from, until)
            .filter { it.status != WorkSessionStatus.CANCELLED }.sortedBy { it.id },
        deletedEventIds(),
    )
}

internal suspend fun LocalDataSources.importCourses(
    preview: CourseReview, groups: List<CourseGroup>, excluded: Set<String>, acceptConflicts: Boolean,
): List<Workspace> = writeTransaction {
    val current = reviewCourses(groups.flatMap { it.rows })
    require(current == preview) { "课程或日程已变更，请重新核对课表。" }
    require(groups.none { it.target == null }) { "请为每门课选择导入位置或跳过。" }
    val selected = current.check(groups, excluded).filter { it.selected }
    require(selected.isNotEmpty() && selected.none { it.internal || it.clash != null && !acceptConflicts }) {
        "请先处理冲突或选择有效课次。"
    }
    selected.groupBy { it.group }.map { (group, rows) ->
        val course = if (group.target == NEW_COURSE) {
            workspaces.createWorkspace(WorkspaceKind.COURSE, group.newName, details = group.header.details)
        } else current.courses.single { it.id == group.target && it.status == WorkspaceStatus.ACTIVE }
        rows.forEach { entry ->
            val row = entry.row
            val id = lessonId(course.id, row.recordId)
            if (entry.fillLocation) {
                val existing = current.events.single { it.id == id }
                val notes = existing.localNotes.copy(location = requireNotNull(row.course.details.classroom))
                check(fixedEvents.updateEvent(existing.copy(localNotes = notes)))
                return@forEach
            }
            val draft = FixedEventForm.normalizedDraft(row.draft.copy(workspaceId = course.id), RecordZone)
            fixedEvents.createEvent(FixedEvent(id, draft.title,
                draft.startsAt, draft.endsAt, row.lessonNote(), course.id, actorId,
                localNotes = FixedEventNotes(location = row.course.details.classroom.orEmpty())))
        }
        course
    }.distinctBy { it.id }
}
