package com.kaixu.domain.model.scheduling

import com.kaixu.domain.model.tasks.*

enum class MilestoneTargetKind { STAGE, STEP }

data class MilestoneRef(val kind: MilestoneTargetKind, val targetId: String)

val TaskStep.ref get() = MilestoneRef(MilestoneTargetKind.STEP, id)
val TaskStage.ref get() = MilestoneRef(MilestoneTargetKind.STAGE, id)
fun stageRefs(id: String?) = listOfNotNull(id?.let { MilestoneRef(MilestoneTargetKind.STAGE, it) })

data class ResolvedMilestone(
    val ref: MilestoneRef,
    val stage: TaskStage,
    val step: TaskStep? = null,
) {
    val title get() = step?.text ?: stage.name
    val done get() = step?.done ?: (stage.status == TaskStatus.COMPLETED)
}

fun Task.resolveMilestones(refs: List<MilestoneRef>): List<ResolvedMilestone> {
    if (refs.isEmpty()) return emptyList()
    val targets = buildMap {
        for (stage in stages) {
            put(stage.ref, ResolvedMilestone(stage.ref, stage))
            for (step in stage.steps) put(step.ref, ResolvedMilestone(step.ref, stage, step))
        }
    }
    return refs.mapNotNull(targets::get)
}

fun WorkSession.syncedStageIds(): List<String> =
    milestones
        .asSequence()
        .filter { it.kind == MilestoneTargetKind.STAGE }
        .map { it.targetId }
        .distinct()
        .toList()

fun WorkSession.withMilestones(refs: List<MilestoneRef>): WorkSession {
    val unique = refs.distinct()
    return copy(milestones = unique, stageId = unique.singleOrNull { it.kind == MilestoneTargetKind.STAGE }?.targetId)
}

fun WorkSession.milestoneSummary(task: Task?): String? {
    return task?.takeIf { it.id == taskId }?.resolveMilestones(milestones)?.summary()
}

fun List<ResolvedMilestone>.summary(): String? {
    if (isEmpty()) return null
    if (all { it.step == null }) {
        if (size == 1) {
            val stage = first().stage
            if (stage.status == TaskStatus.COMPLETED) return "${stage.name} · 已完成"
            val steps = stage.steps
            return if (steps.isEmpty()) stage.name else "${stage.name}（${steps.count { it.done }}/${steps.size}）"
        }
        val pending = firstOrNull { !it.done }
        return if (pending == null) "已关联 $size 个阶段 · 全部完成"
        else "${pending.stage.name} 等 $size 个阶段"
    }
    val next = firstOrNull { !it.done }
    return "目标 · ${next?.title ?: "全部达成"}（${count { it.done }}/$size）"
}
