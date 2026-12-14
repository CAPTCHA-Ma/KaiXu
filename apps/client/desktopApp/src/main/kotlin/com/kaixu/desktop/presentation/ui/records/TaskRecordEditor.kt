package com.kaixu.desktop.presentation.ui.records

import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.entity.LOCAL_ACTOR_ID
import com.kaixu.data.repository.DefaultTaskRepository
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.toDraft
import com.kaixu.domain.usecase.tasks.TaskUseCases

internal fun localTaskUseCases(sources: LocalDataSources): TaskUseCases = TaskUseCases(
    DefaultTaskRepository(
        source = sources.tasks,
        workspaces = sources.workspaces,
        workSessions = sources.workSessions,
        ownerUserId = LOCAL_ACTOR_ID,
        transaction = sources.transaction,
    ),
)

/** 经由 TaskUseCases 执行字段级冲突合并，完成后由 UC11 处理未来时段。 */
internal suspend fun saveLocalTaskRecordEdit(
    original: Task,
    draftTitle: String,
    draftDescription: String,
    draftStatus: TaskStatus,
    sources: LocalDataSources,
    taskUseCases: TaskUseCases = localTaskUseCases(sources),
) {
    val draft = original.toDraft().copy(
        title = draftTitle,
        description = draftDescription,
    )
    taskUseCases.updateFromDraft(
        taskId = original.id,
        draft = draft,
        nextStatus = draftStatus,
        expectedOriginal = original,
    )
}
