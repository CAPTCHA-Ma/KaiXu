package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.runtime.staticCompositionLocalOf
import com.kaixu.desktop.sync.SourceType
import kotlinx.coroutines.flow.StateFlow

/** One instance per mounted account. An absent workspace is inaccessible, including during account switches. */
internal interface WorkspaceFeeds {
    val state: StateFlow<WorkspaceFeedState>
    fun dismissNotice(id: String)
    suspend fun setCourses(workspaceId: String, sourceId: String, courses: List<com.kaixu.desktop.sync.Course>) {
        val old = state.value.workspaces[workspaceId]?.bindings.orEmpty().filter { it.sourceId == sourceId }
        for (course in courses) if (old.none { it.targetId == course.id }) {
            save(workspaceId, FeedBinding(sourceId, SourceType.CANVAS, course.id, course.name,
                kinds = FeedKind.entries.toSet() - FeedKind.MESSAGE))
        }
        for (binding in old) if (courses.none { it.id == binding.targetId }) remove(workspaceId, binding.bindingId)
    }
    suspend fun save(workspaceId: String, binding: FeedBinding)
    suspend fun remove(workspaceId: String, bindingId: String)
    suspend fun refresh(workspaceId: String, days: Int? = null)
    suspend fun resume(workspaceId: String, sourceId: String)
    suspend fun frequencies(wechatMinutes: Int, canvasMinutes: Int)
    fun mark(workspaceId: String, entryId: String, action: FeedMark, version: String? = null)

    /** Recheck access at the point of use. Only a confirmed resource copy may upload bytes. */
    suspend fun attachment(
        workspaceId: String, entryId: String, fileId: String, saveToWorkspace: Boolean, version: String? = null,
    )
}

internal val LocalWorkspaceFeeds = staticCompositionLocalOf<WorkspaceFeeds?> { null }

internal data class WorkspaceFeedState(
    val workspaces: Map<String, WorkspaceFeed> = emptyMap(),
    val notice: FeedNotice? = null,
    val wechatMinutes: Int = 5,
    val canvasMinutes: Int = 15,
    val aiEnabled: Boolean = false,
)

internal data class FeedNotice(
    val id: String,
    val workspaceId: String,
    val workspaceName: String,
    val sourceLabel: String,
    val count: Int,
)

internal data class WorkspaceFeed(
    val bindings: List<FeedBinding> = emptyList(),
    val entries: List<FeedEntry> = emptyList(),
    val lastUpdatedAt: Long? = null,
    val loading: Boolean = false,
    val message: String? = null,
    val canWrite: Boolean = false,
    val canUpload: Boolean = false,
) {
    val unreadCount get() = entries.count { it.unread }
}

internal enum class FeedMark { READ, IGNORE, TASK, EVENT }
internal enum class FeedKind(val label: String) {
    MESSAGE("群消息"), ANNOUNCEMENT("通知"), ASSIGNMENT("作业"), QUIZ("测验"), FILE("课程文件")
}

internal data class FeedBinding(
    val sourceId: String,
    val type: SourceType,
    val targetId: String,
    val name: String,
    val bindingId: String = "",
    val enabled: Boolean = true,
    val members: Set<String> = emptySet(),
    val allMembers: Boolean = false,
    val ai: Boolean = false,
    val kinds: Set<FeedKind> = emptySet(),
    val status: String? = null,
    val needsResume: Boolean = false,
)

/** Epoch milliseconds. deadlineAt is the verified Canvas deadline, never the retrieval time. */
internal data class FeedEntry(
    val id: String,
    val bindingId: String,
    val kind: FeedKind,
    val title: String,
    val body: String,
    val at: Long?,
    val unread: Boolean = true,
    val updated: Boolean = false,
    val deadlineAt: Long? = null,
    val attachments: List<FeedAttachment> = emptyList(),
    val result: String? = null,
    val version: String? = null,
    val senderName: String? = null,
)

internal data class FeedAttachment(
    val id: String,
    val name: String,
    val bytes: Long? = null,
    val available: Boolean = true,
    val status: String? = null,
    val download: DownloadFeedback? = null,
)

internal data class DownloadFeedback(val label: String, val failed: Boolean = false)
