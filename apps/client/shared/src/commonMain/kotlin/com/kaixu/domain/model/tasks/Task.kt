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
)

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
