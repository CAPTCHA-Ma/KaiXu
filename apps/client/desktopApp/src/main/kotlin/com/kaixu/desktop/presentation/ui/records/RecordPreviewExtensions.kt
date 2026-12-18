package com.kaixu.desktop.presentation.ui.records

import androidx.compose.runtime.mutableStateMapOf
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.resources.isResourceHttpUrl
import java.util.WeakHashMap

internal typealias PreviewTaskStage = com.kaixu.domain.model.tasks.TaskStage
internal typealias PreviewChecklistItem = com.kaixu.domain.model.tasks.TaskStep

internal data class PreviewLinkedResource(
    val id: String,
    val realResourceId: String? = null,
    val name: String,
    val urlOrPreview: String,
    val isLink: Boolean,
)

// 编辑草稿。任务保存时将新笔记和链接登记为真实工作区资料。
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

internal class RecordExtensionStore private constructor(private val revision: Long) {
    companion object {
        // 各挂载独立。撤权通知不含记录 ID，丢弃该挂载的临时缓存，避免复用已撤权的数据。
        private val stores = WeakHashMap<LocalDataSources, RecordExtensionStore>()

        @Synchronized
        fun forSources(sources: LocalDataSources): RecordExtensionStore {
            val revision = sources.sync?.revocations?.value ?: 0L
            return stores[sources]?.takeIf { it.revision == revision }
                ?: RecordExtensionStore(revision).also { stores[sources] = it }
        }
    }

    private val eventStates = mutableStateMapOf<String, EventExtensionState>()
    // 重复事件的步骤名称随序列保存，勾选进度只属于当日。
    private val eventProgress = mutableStateMapOf<Pair<String, String>, Set<String>>()
    private val sessionStates = mutableStateMapOf<String, SessionExtensionState>()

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
