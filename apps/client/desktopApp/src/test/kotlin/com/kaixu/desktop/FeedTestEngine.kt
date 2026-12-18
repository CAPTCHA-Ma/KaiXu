package com.kaixu.desktop

import com.kaixu.desktop.presentation.ui.workspaces.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Pure UI seam. No scheduler, account lookup, network, disk writes or automatic ingestion. */
internal open class FeedTestEngine(initial: Map<String, WorkspaceFeed>) : WorkspaceFeeds {
    override val state = MutableStateFlow(WorkspaceFeedState(initial))
    val operations = mutableListOf<String>()
    var fail = false
    private var next = 0

    fun replace(id: String, change: (WorkspaceFeed) -> WorkspaceFeed) {
        state.update { it.copy(workspaces = it.workspaces + (id to change(it.workspaces.getValue(id)))) }
    }

    override fun dismissNotice(id: String) {
        state.update { it.copy(notice = null) }
    }

    override suspend fun save(workspaceId: String, binding: FeedBinding) {
        val saved = binding.copy(bindingId = binding.bindingId.ifEmpty { "new-${next++}" })
        replace(workspaceId) { feed ->
            feed.copy(bindings = feed.bindings.filterNot { it.bindingId == saved.bindingId } + saved)
        }
    }

    override suspend fun remove(workspaceId: String, bindingId: String) = replace(workspaceId) { feed ->
        feed.copy(bindings = feed.bindings.filterNot { it.bindingId == bindingId })
    }

    override suspend fun refresh(workspaceId: String, days: Int?) {
        operations += "refresh:$workspaceId:$days"
        check(!fail) { "private-error" }
    }

    override suspend fun resume(workspaceId: String, sourceId: String) {
        operations += "resume:$workspaceId:$sourceId"
    }

    override suspend fun frequencies(wechatMinutes: Int, canvasMinutes: Int) {
        state.update { it.copy(wechatMinutes = wechatMinutes, canvasMinutes = canvasMinutes) }
    }

    override fun mark(workspaceId: String, entryId: String, action: FeedMark, version: String?) {
        operations += "$action:$workspaceId:$entryId:$version"
        replace(workspaceId) { feed ->
            feed.copy(entries = feed.entries.mapNotNull {
                when {
                    it.id != entryId -> it
                    action == FeedMark.IGNORE -> null
                    else -> it.copy(unread = false)
                }
            })
        }
    }

    override suspend fun attachment(
        workspaceId: String, entryId: String, fileId: String, saveToWorkspace: Boolean, version: String?,
    ) {
        operations += "file:$workspaceId:$entryId:$fileId:$saveToWorkspace:$version"
        check(!fail) { "private-error" }
    }
}
