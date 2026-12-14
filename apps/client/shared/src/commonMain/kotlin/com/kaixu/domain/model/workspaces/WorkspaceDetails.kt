package com.kaixu.domain.model.workspaces

import com.kaixu.core.platform.CalendarDate

enum class Assessment { EXAM, COURSEWORK, OTHER }
enum class ProjectPhase { PLANNING, DEVELOPING, REVIEW, DELIVERED }

/** 仅保存工作区档案。真实上课时间由关联的固定事件和重复规则提供。 */
data class WorkspaceDetails(
    val code: String? = null,
    val teacher: String? = null,
    val credits: String? = null,
    val term: String? = null,
    val classroom: String? = null,
    val assessment: Assessment? = null,
    val lead: String? = null,
    val phase: ProjectPhase? = null,
    val deliverable: String? = null,
    val start: String? = null,
    val deadline: String? = null,
) {
    fun normalized(kind: WorkspaceKind): WorkspaceDetails {
        fun String?.field(label: String, limit: Int = 100): String? =
            this?.trim()?.takeIf { it.isNotEmpty() }?.also {
                require(it.length <= limit) { "${label}最多 $limit 个字符" }
            }
        return when (kind) {
            WorkspaceKind.COURSE -> WorkspaceDetails(
                code = code.field("课程编号"), teacher = teacher.field("任课教师"),
                term = term.field("学期"), classroom = classroom.field("上课地点"),
                assessment = assessment,
                credits = credits.field("学分")?.also {
                    require(creditFormat.matches(it)) { "学分请填写非负数字，最多保留两位小数" }
                },
            )
            WorkspaceKind.PROJECT -> {
                val from = start.field("开始日期")
                val to = deadline.field("目标日期")
                require(from == null || CalendarDate.isValidDate(from)) { "请检查开始日期，格式为 YYYY-MM-DD" }
                require(to == null || CalendarDate.isValidDate(to)) { "请检查目标日期，格式为 YYYY-MM-DD" }
                require(from == null || to == null || from <= to) { "目标日期不能早于开始日期" }
                WorkspaceDetails(lead = lead.field("负责人"), phase = phase,
                    deliverable = deliverable.field("交付成果", 240), start = from, deadline = to)
            }
        }
    }

    fun matches(query: String): Boolean =
        listOfNotNull(code, teacher, term, classroom, lead, deliverable).any { it.contains(query, ignoreCase = true) }

    private companion object {
        val creditFormat = Regex("[0-9]+(?:[.][0-9]{1,2})?")
    }
}
