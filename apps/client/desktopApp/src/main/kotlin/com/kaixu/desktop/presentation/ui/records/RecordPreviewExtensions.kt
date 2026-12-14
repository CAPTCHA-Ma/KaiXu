package com.kaixu.desktop.presentation.ui.records

import androidx.compose.runtime.mutableStateMapOf
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.resources.isResourceHttpUrl
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import java.util.WeakHashMap

internal data class PreviewTaskStage(
    val id: String,
    val name: String,
    val estimatedMinutes: Int,
    val status: TaskStatus,
)

internal data class PreviewCollaborator(
    val id: String,
    val name: String,
)

internal data class PreviewLinkedResource(
    val id: String,
    val realResourceId: String? = null,
    val name: String,
    val urlOrPreview: String,
    val isLink: Boolean,
)

// 临时关联只存工作区资料的 ID，预览笔记和链接随事项保存在内存中，不改动资料原件。
internal data class RecordLinks(
    val custom: List<PreviewLinkedResource> = emptyList(),
    val workspaceIds: Set<String> = emptySet(),
) {
    fun resolve(available: List<Resource>): List<PreviewLinkedResource> =
        available.filter { it.id in workspaceIds }.map { res ->
            PreviewLinkedResource(
                id = "real-${res.id}",
                realResourceId = res.id,
                name = res.name,
                urlOrPreview = "",
                isLink = res.kind == ResourceKind.LINK,
            )
        } + custom

    fun forWorkspace(changed: Boolean) = if (changed) copy(workspaceIds = emptySet()) else this

    fun error(): String? = when {
        custom.any { it.name.isBlank() } -> "请填写资料名称"
        custom.any { it.isLink && !isResourceHttpUrl(it.urlOrPreview.trim()) } -> "请填写有效的 HTTP 或 HTTPS 链接"
        else -> null
    }

    fun normalized() = copy(custom = custom.map {
        it.copy(name = it.name.trim(), urlOrPreview = it.urlOrPreview.trim())
    })
}

internal data class PreviewChecklistItem(
    val id: String,
    val text: String,
    val done: Boolean,
)

internal data class PreviewAiSuggestion(
    val id: String,
    val category: String,
    val title: String,
    val selected: Boolean = true,
)

internal data class TaskExtensionState(
    val stages: List<PreviewTaskStage>,
    val personalRemainingMinutes: Int,
    val assignee: PreviewCollaborator,
    val links: RecordLinks,
) {
    fun toggleStage(stageId: String): TaskExtensionState {
        val updated = stages.map { stage ->
            if (stage.id != stageId) return@map stage
            val next = when (stage.status) {
                TaskStatus.TODO -> TaskStatus.IN_PROGRESS
                TaskStatus.IN_PROGRESS -> TaskStatus.COMPLETED
                TaskStatus.COMPLETED -> TaskStatus.TODO
            }
            stage.copy(status = next)
        }
        return copy(stages = updated, personalRemainingMinutes = updated.remainingMinutes())
    }

    // 临时建议只更新预览数据。重复采纳不会新增同一阶段或资料。
    fun adoptSuggestions(taskId: String, chosen: Set<String>): TaskExtensionState {
        val stageId = "$taskId-stg-ai"
        val resourceId = "ai-res-$taskId"
        val nextStages = if ("ai-stage" in chosen && stages.none { it.id == stageId }) {
            stages + PreviewTaskStage(stageId, "边界联调与同行评审", 25, TaskStatus.TODO)
        } else stages
        val nextLinks = if ("ai-resource" in chosen && links.custom.none { it.id == resourceId }) {
            val resource = PreviewLinkedResource(
                id = resourceId,
                name = "模块接口契约与走查清单",
                urlOrPreview = "AI 检索匹配的同工作区接口契约核对规范与评审检查项。",
                isLink = false,
            )
            links.copy(custom = links.custom + resource)
        } else links
        return copy(
            stages = nextStages,
            links = nextLinks,
            personalRemainingMinutes = if ("ai-estimate" in chosen) nextStages.remainingMinutes() else personalRemainingMinutes,
        )
    }
}

internal fun List<PreviewTaskStage>.remainingMinutes() =
    sumOf { if (it.status == TaskStatus.COMPLETED) 0 else it.estimatedMinutes }

internal data class EventExtensionState(
    val location: String,
    val steps: List<PreviewChecklistItem>,
    val links: RecordLinks,
)

internal data class SessionExtensionState(
    val selectedStageId: String? = null,
    val steps: List<PreviewChecklistItem>,
    val links: RecordLinks = RecordLinks(),
)

/**
 * 临时预览数据。阶段、负责人、剩余估时、地点、步骤、资料关联尚无持久化接口。
 * 仅在本次运行中跨路由保留，正式接入时用领域数据替换示例和内存状态。
 */
internal class RecordExtensionStore private constructor(private val revision: Long) {
    companion object {
        val Collaborators = listOf(
            PreviewCollaborator("local-self", "本人"),
            PreviewCollaborator("member-chen", "陈楠"),
            PreviewCollaborator("member-zou", "邹世豪"),
            PreviewCollaborator("member-lin", "林知夏"),
        )

        // 各挂载独立。撤权通知不含记录 ID，丢弃该挂载的临时缓存，避免复用已撤权的数据。
        private val stores = WeakHashMap<LocalDataSources, RecordExtensionStore>()

        @Synchronized
        fun forSources(sources: LocalDataSources): RecordExtensionStore {
            val revision = sources.sync?.revocations?.value ?: 0L
            return stores[sources]?.takeIf { it.revision == revision }
                ?: RecordExtensionStore(revision).also { stores[sources] = it }
        }
    }

    private val taskStates = mutableStateMapOf<String, TaskExtensionState>()
    private val eventStates = mutableStateMapOf<String, EventExtensionState>()
    // 重复事件的步骤名称随序列保存，勾选进度只属于当日。
    private val eventProgress = mutableStateMapOf<Pair<String, String>, Set<String>>()
    private val sessionStates = mutableStateMapOf<String, SessionExtensionState>()

    fun taskStateFor(task: Task, focusedMinutes: Int = 0): TaskExtensionState {
        return taskStates[task.id] ?: run {
            val totalEst = task.estimatedMinutes ?: 120
            val s1 = (totalEst * .25f).toInt().coerceAtLeast(20)
            val s2 = (totalEst * .45f).toInt().coerceAtLeast(35)
            val s3 = (totalEst - s1 - s2).coerceAtLeast(25)
            val doneAll = task.status == TaskStatus.COMPLETED
            val defaultRemaining = if (doneAll) 0 else (totalEst - focusedMinutes).coerceAtLeast(0)
            val initialAssignee = Collaborators.firstOrNull { it.id == task.assigneeUserId } ?: Collaborators.first()
            TaskExtensionState(
                stages = listOf(
                    PreviewTaskStage(
                        id = "${task.id}-stg-1",
                        name = "需求梳理与前置资料核对",
                        estimatedMinutes = s1,
                        status = TaskStatus.COMPLETED,
                    ),
                    PreviewTaskStage(
                        id = "${task.id}-stg-2",
                        name = "核心方案推进与主体产出",
                        estimatedMinutes = s2,
                        status = if (doneAll) TaskStatus.COMPLETED else TaskStatus.IN_PROGRESS,
                    ),
                    PreviewTaskStage(
                        id = "${task.id}-stg-3",
                        name = "细节走查与最终定稿归档",
                        estimatedMinutes = s3,
                        status = if (doneAll) TaskStatus.COMPLETED else TaskStatus.TODO,
                    ),
                ),
                personalRemainingMinutes = defaultRemaining,
                assignee = initialAssignee,
                links = RecordLinks(
                    custom = listOf(
                        PreviewLinkedResource(
                            id = "demo-res-spec-${task.id}",
                            name = "${task.title} · 参考笔记",
                            urlOrPreview = "核对任务要求和交付时间。",
                            isLink = false,
                        ),
                    ),
                ),
            )
        }
    }

    fun updateTaskState(taskId: String, current: TaskExtensionState, transform: (TaskExtensionState) -> TaskExtensionState) {
        taskStates[taskId] = transform(taskStates[taskId] ?: current)
    }

    // 临时固定建议，仅用于演示采纳流程，不调用 AI 服务。
    fun buildAiSuggestions(): List<PreviewAiSuggestion> = listOf(
        PreviewAiSuggestion(
            id = "ai-stage",
            category = "阶段细化",
            title = "补充「边界联调与同行评审」检查阶段（25 分钟）",
        ),
        PreviewAiSuggestion(
            id = "ai-resource",
            category = "资料推荐",
            title = "关联《模块接口契约与走查清单》参考资料",
        ),
        PreviewAiSuggestion(
            id = "ai-estimate",
            category = "剩余估时校准",
            title = "根据未完成阶段重新校准个人剩余估时",
        ),
    )

    fun eventStateFor(eventId: String, title: String, date: String): EventExtensionState {
        val state = eventStates.getOrPut(eventId) {
            EventExtensionState(
                // 临时兼容示例数据中以「 · B305」结尾的教室编号，其他事件不预填地点。
                location = title.substringAfterLast(" · ", "").takeIf { it.matches(Regex("[A-Z][0-9]{3,4}")) }.orEmpty(),
                steps = listOf(
                    PreviewChecklistItem("$eventId-ag-1", "查看相关资料", done = true),
                    PreviewChecklistItem("$eventId-ag-2", "记录要点", done = false),
                    PreviewChecklistItem("$eventId-ag-3", "整理后续事项", done = false),
                ),
                links = RecordLinks(
                    custom = listOf(
                        PreviewLinkedResource(
                            id = "evt-res-1-$eventId",
                            name = "${title.substringBefore(" · ")} · 提纲",
                            urlOrPreview = "记录本次安排的重点和待确认事项。",
                            isLink = false,
                        ),
                    ),
                ),
            )
        }
        val done = eventProgress[eventId to date] ?: return state
        return state.copy(steps = state.steps.map { it.copy(done = it.id in done) })
    }

    fun saveEventProgress(eventId: String, date: String, steps: List<PreviewChecklistItem>) {
        eventProgress[eventId to date] = steps.filter { it.done }.map { it.id }.toSet()
    }

    fun saveEventState(eventId: String, date: String, state: EventExtensionState) {
        eventStates[eventId] = state.copy(steps = state.steps.map { it.copy(done = false) })
        saveEventProgress(eventId, date, state.steps)
    }

    fun sessionStateFor(sessionId: String): SessionExtensionState {
        return sessionStates.getOrPut(sessionId) {
            SessionExtensionState(
                steps = listOf(
                    PreviewChecklistItem("$sessionId-mc-1", "准备资料", done = true),
                    PreviewChecklistItem("$sessionId-mc-2", "推进当前目标", done = false),
                    PreviewChecklistItem("$sessionId-mc-3", "记录进展", done = false),
                ),
            )
        }
    }

    fun updateSessionState(sessionId: String, current: SessionExtensionState, transform: (SessionExtensionState) -> SessionExtensionState) {
        sessionStates[sessionId] = transform(sessionStates[sessionId] ?: current)
    }
}
