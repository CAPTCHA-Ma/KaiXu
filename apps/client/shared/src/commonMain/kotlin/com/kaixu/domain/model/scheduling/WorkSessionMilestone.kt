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

fun WorkSession.linkedStageIds(): List<String> {
    val fromMilestones = syncedStageIds()
    return if (fromMilestones.isNotEmpty()) fromMilestones else listOfNotNull(stageId)
}

fun WorkSession.isEffectiveForStage(taskId: String, nowMillis: Long): Boolean =
    this.taskId == taskId && status != WorkSessionStatus.CANCELLED &&
        (status == WorkSessionStatus.COMPLETED || endsAt > nowMillis)

/**
 * 将单个时段的时长折算到其关联的有效阶段上：
 * - 单阶段全额计入；
 * - 多阶段且均设置有效估时时，按估时权重使用最大余数法精确分摊；
 * - 多阶段且存在未设估时的阶段时，在有效阶段间均匀平摊。
 */
fun WorkSession.allocatedStageMinutes(stagesById: Map<String, TaskStage>): Map<String, Int> {
    val duration = ((endsAt - startsAt) / 60_000L).toInt().coerceAtLeast(0)
    if (duration == 0) return emptyMap()
    val linked = linkedStageIds().mapNotNull(stagesById::get)
    if (linked.isEmpty()) return emptyMap()
    if (linked.size == 1) return mapOf(linked.first().id to duration)
    val allEstimated = linked.all { (it.estimatedMinutes ?: 0) > 0 }
    if (!allEstimated) {
        val base = duration / linked.size
        val rem = duration % linked.size
        return buildMap(linked.size) {
            linked.forEachIndexed { index, stage ->
                put(stage.id, base + if (index < rem) 1 else 0)
            }
        }
    }
    val weights = linked.map { requireNotNull(it.estimatedMinutes).toLong() }
    val totalWeight = weights.sum()
    val bases = IntArray(linked.size)
    val remainders = LongArray(linked.size)
    var allocated = 0
    for (i in linked.indices) {
        val numerator = duration.toLong() * weights[i]
        val share = (numerator / totalWeight).toInt()
        bases[i] = share
        remainders[i] = numerator % totalWeight
        allocated += share
    }
    val leftover = duration - allocated
    if (leftover > 0) {
        linked.indices
            .sortedByDescending { remainders[it] }
            .take(leftover)
            .forEach { bases[it] += 1 }
    }
    return buildMap(linked.size) {
        linked.forEachIndexed { index, stage ->
            put(stage.id, bases[index])
        }
    }
}

fun Task.bookedStageMinutes(sessions: List<WorkSession>, nowMillis: Long): Map<String, Int> {
    if (stages.isEmpty() || sessions.isEmpty()) return emptyMap()
    val byId = stages.associateBy { it.id }
    val totals = LinkedHashMap<String, Int>(stages.size)
    for (session in sessions) {
        if (!session.isEffectiveForStage(id, nowMillis)) continue
        for ((stageId, minutes) in session.allocatedStageMinutes(byId)) {
            totals[stageId] = (totals[stageId] ?: 0) + minutes
        }
    }
    return totals
}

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
