package com.kaixu.domain.model.tasks

import com.kaixu.domain.model.workspaces.SyncState

/** 供仓储/业务层使用；不包含 Room 或同步存储字段。时间使用 UTC 毫秒。 */
data class Task(
    val id: String = newTaskId(),
    val title: String,
    val description: String? = null,
    val workspaceId: String? = null,
    val createdBy: String = "00000000-0000-0000-0000-000000000001",
    val assigneeUserId: String? = null,
    val status: TaskStatus = TaskStatus.TODO,
    val priority: TaskPriority = TaskPriority.NORMAL,
    val deadlineDate: String? = null,
    val deadlineAt: Long? = null,
    val estimatedMinutes: Int? = null,
    val blockedNote: String? = null,
    val completedAt: Long? = null,
    val sourceExcerpt: String? = null,
    val sourceUrl: String? = null,
    /** 只读的本人视图，不进入 TaskEntity 或共享任务的网络载荷。 */
    val personalEstimate: PersonalEstimate = PersonalEstimate(),
    val stages: List<TaskStage> = emptyList(),
)

data class TaskStep(val id: String, val text: String, val done: Boolean)

data class TaskStage(
    val id: String,
    val name: String,
    val estimatedMinutes: Int?,
    val status: TaskStatus,
    val steps: List<TaskStep> = emptyList(),
    val goal: String? = null,
    val dependsOn: List<String> = emptyList(),
)

/**
 * 按前置优先顺序返回每个阶段的传递依赖。校验时遍历全部阶段，排程时已完成阶段直接视作满足。
 * 无依赖时保持原有顺序。
 */
fun List<TaskStage>.prerequisites(skipCompleted: Boolean = false): Map<String, Set<String>> {
    val byId = associateBy { it.id }
    require(byId.size == size) { "阶段编号不能重复" }
    val result = linkedMapOf<String, Set<String>>()
    val visiting = mutableSetOf<String>()
    fun visit(id: String): Set<String> {
        result[id]?.let { return it }
        val stage = requireNotNull(byId[id]) { "前置阶段不存在" }
        if (skipCompleted && stage.status == TaskStatus.COMPLETED) return emptySet()
        require(visiting.add(id)) { "阶段依赖不能形成循环" }
        val prior = buildSet {
            for (dep in stage.dependsOn) {
                addAll(visit(dep))
                if (dep in result) add(dep)
            }
        }
        visiting.remove(id)
        result[id] = prior
        return prior
    }
    forEach { visit(it.id) }
    return result
}

data class PersonalEstimate(
    val minutes: Int? = null,
    val revision: Long = 0,
    val state: SyncState = SyncState.LOCAL_ONLY,
    val remoteMinutes: Int? = null,
    val remoteVersion: Long? = null,
)

enum class TaskStatus { TODO, IN_PROGRESS, COMPLETED }
enum class TaskPriority { LOW, NORMAL, HIGH, URGENT }

@OptIn(kotlin.uuid.ExperimentalUuidApi::class)
private fun newTaskId(): String = kotlin.uuid.Uuid.random().toString()
