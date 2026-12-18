package com.kaixu.data.datasource

import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.Task

/** 任务持久化访问边界。查询排除软删除；更新/删除返回是否命中活动记录。 */
interface TaskDataSource {
    /** 账号空间将整次决定编码为单条命令；其他数据源使用仓储内的本地事务。 */
    val atomicCompletion: (suspend (Task, List<WorkSession>) -> Unit)? get() = null

    suspend fun savePersonalEstimate(expected: Task, minutes: Int?, acceptRemote: Boolean) {
        error("当前空间不支持个人估时")
    }

    /** 仅在当前空间能完整保存任务预估时开放排期中的预估编辑。 */
    val supportsEstimateUpdates: Boolean get() = false

    suspend fun listTasks(): List<Task>
    suspend fun planningVersion(id: String): Pair<Long, Long?>? = null
    suspend fun createTask(title: String): Task
    suspend fun findTaskById(id: String): Task?
    suspend fun createTask(value: Task): Task
    suspend fun updateTask(value: Task): Boolean
    suspend fun deleteTaskById(id: String): Boolean
    suspend fun listTasksByWorkspace(workspaceId: String): List<Task>
}

