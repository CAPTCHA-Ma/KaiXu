package com.kaixu.domain.model.workspaces

enum class ProfileField(
    val label: String, val read: (WorkspaceDetails) -> Any?,
    val take: (WorkspaceDetails, WorkspaceDetails) -> WorkspaceDetails,
) {
    CODE("课程编号", { it.code }, { to, from -> to.copy(code = from.code) }),
    TEACHER("教师", { it.teacher }, { to, from -> to.copy(teacher = from.teacher) }),
    CREDITS("学分", { it.credits }, { to, from -> to.copy(credits = from.credits) }),
    TERM("学期", { it.term }, { to, from -> to.copy(term = from.term) }),
    CLASSROOM("上课地点", { it.classroom }, { to, from -> to.copy(classroom = from.classroom) }),
    ASSESSMENT("考核方式", { it.assessment }, { to, from -> to.copy(assessment = from.assessment) }),
    LEAD("负责人", { it.lead }, { to, from -> to.copy(lead = from.lead) }),
    PHASE("项目阶段", { it.phase }, { to, from -> to.copy(phase = from.phase) }),
    DELIVERABLE("交付成果", { it.deliverable }, { to, from -> to.copy(deliverable = from.deliverable) }),
    START("开始日期", { it.start }, { to, from -> to.copy(start = from.start) }),
    DEADLINE("目标日期", { it.deadline }, { to, from -> to.copy(deadline = from.deadline) }),
}

data class ProfileReview(
    val remote: WorkspaceDetails, val merged: WorkspaceDetails, val conflicts: Set<ProfileField>,
) {
    companion object {
        fun compare(base: WorkspaceDetails?, local: WorkspaceDetails, remote: WorkspaceDetails): ProfileReview {
            var merged = local
            val conflicts = mutableSetOf<ProfileField>()
            for (field in ProfileField.entries) {
                if (field.read(local) == field.read(remote)) continue
                when {
                    base == null -> conflicts += field
                    field.read(local) == field.read(base) -> merged = field.take(merged, remote)
                    field.read(remote) != field.read(base) -> conflicts += field
                }
            }
            return ProfileReview(remote, merged, conflicts)
        }
    }
}
