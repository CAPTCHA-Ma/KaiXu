package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.app.ImportResult
import com.kaixu.desktop.app.LocalResourceDirectory
import com.kaixu.desktop.app.WorkspaceFiles
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPanelSurface
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private data class ResourceListState(
    val records: List<Resource> = emptyList(), val loaded: Boolean = false,
    val loading: Boolean = false, val error: String? = null, val query: String = "",
    val filter: ResourceKind? = null,
    val importing: Boolean = false,
    val notice: String? = null,
    val failures: List<String> = emptyList(),
)

private class ResourceListViewModel(private val sources: LocalDataSources) : ViewModel() {
    private val state = MutableStateFlow(ResourceListState())
    val uiState = state.asStateFlow()
    private var job: Job? = null
    private var generation = 0L

    fun search(query: String) { state.update { it.copy(query = query) } }
    fun filter(kind: ResourceKind?) { state.update { it.copy(filter = kind) } }
    fun clearNotice() { state.update { it.copy(notice = null, failures = emptyList()) } }

    fun importFiles(workspaceId: String, library: WorkspaceFiles, files: List<File>) {
        if (state.value.importing || files.isEmpty()) return
        state.update { it.copy(importing = true, failures = emptyList(), notice = "正在准备文件…") }
        viewModelScope.launch {
            val failures = mutableListOf<String>()
            var added = 0
            var skipped = 0
            var restored = 0
            files.forEachIndexed { index, file ->
                state.update { it.copy(notice = "正在复制 ${index + 1} / ${files.size} · ${file.name}") }
                try {
                    when (library.importFile(workspaceId, file)) {
                        ImportResult.ADDED -> added++
                        ImportResult.DUPLICATE -> skipped++
                        ImportResult.RESTORED -> restored++
                        ImportResult.MODIFIED_COPY -> failures += "${file.name} · 工作区副本已修改，未覆盖。请用不同文件名导入。"
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    val reason = when (failure) {
                        is IllegalArgumentException -> "请选择普通文件，文件夹和符号链接无法导入"
                        is IllegalStateException -> "请检查工作区是否仍可编辑"
                        else -> "请检查文件访问权限和磁盘空间"
                    }
                    failures += "${file.name} · $reason"
                }
            }
            val notice = listOfNotNull(
                "已添加 $added 个文件",
                if (restored > 0) "已恢复 $restored 个副本" else null,
                if (skipped > 0) "跳过 $skipped 个重复文件" else null,
                if (failures.isNotEmpty()) "${failures.size} 个失败" else null,
            ).joinToString("  ·  ")
            state.update { it.copy(importing = false, notice = notice, failures = failures) }
            refresh(workspaceId)
        }
    }

    fun refresh(workspaceId: String) {
        val requested = ++generation
        job?.cancel()
        state.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            try {
                val records = sources.resources.listResourcesByWorkspace(workspaceId)
                if (requested == generation) state.update { it.copy(records = records, loaded = true, loading = false) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requested == generation) state.update { it.copy(loading = false, error = "读取资料失败，请重试。") }
            }
        }
    }
}

/** 同一导航条目保留上次列表和搜索，详情返回时重读原记录，不在加载中清空滚动内容。 */
@Composable
fun WorkspaceResourcesSection(
    workspace: Workspace,
    sources: LocalDataSources,
    onOpenResource: (String) -> Unit,
    onOpenAll: () -> Unit,
    summary: Boolean,
) {
    val model = viewModel<ResourceListViewModel>(key = "workspace-resources-${workspace.id}") { ResourceListViewModel(sources) }
    val state by model.uiState.collectAsState()
    var creating by remember(workspace.id) { mutableStateOf(false) }
    LaunchedEffect(workspace.id) { model.refresh(workspace.id) }
    val directory = LocalResourceDirectory.current
    val library = remember(sources, directory) { WorkspaceFiles(sources, directory) }
    val editable = workspace.status == WorkspaceStatus.ACTIVE
    val shown = remember(state.records, state.filter, state.query, summary) {
        if (summary) state.records.take(3) else state.records.filter {
            (state.filter == null || state.filter == it.kind) &&
                (it.name.contains(state.query.trim(), ignoreCase = true) ||
                    it.file?.originalName?.contains(state.query.trim(), ignoreCase = true) == true)
        }
    }
    val palette = currentKaiXuPalette
    DesktopPanelSurface(Modifier.fillMaxWidth().testTag("workspace-resources"), fillMaxSize = false) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (state.loaded) "资料 · ${state.records.size}" else "资料",
                    style = MaterialTheme.typography.titleMedium, color = palette.ink,
                    modifier = Modifier.weight(1f).testTag("resource-count"))
                DesktopPillButton("刷新资料", { model.refresh(workspace.id) },
                    enabled = !state.loading && !state.importing, tone = DesktopPillTone.GHOST)
                if (summary) DesktopPillButton("全部资料", onOpenAll, tone = DesktopPillTone.SOFT)
                else if (editable) DesktopPillButton("＋ 链接或文本", { creating = true },
                    modifier = Modifier.testTag("resource-create"), tone = DesktopPillTone.SOFT)
            }
            if (!summary) {
                if (editable) {
                    ResourceImportBar(!state.importing) { model.importFiles(workspace.id, library, it) }
                } else Text("工作区已归档，资料只读。", color = palette.muted)
                state.notice?.let { notice ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(notice, Modifier.weight(1f).testTag("resource-import-status"), color = palette.ink,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        if (!state.importing) DesktopPillButton("收起", model::clearNotice, tone = DesktopPillTone.GHOST)
                    }
                    state.failures.forEach { Text(it, color = palette.liveAccent, style = MaterialTheme.typography.bodySmall) }
                }
                ResourceFilters(state.query, state.filter, model::search, model::filter)
            }
            if (state.loading || state.importing) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                if (state.loaded) Text("以下为上次读取的资料。", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { model.refresh(workspace.id) }) { Text("重试资料") }
            }
            if (state.loaded && !state.loading && state.error == null && shown.isEmpty()) {
                val empty = state.records.isEmpty()
                Text(when {
                    !empty -> "没有匹配的资料"
                    !editable -> "暂无资料"
                    summary -> "暂无资料，进入全部资料即可添加文件、链接或文本。"
                    else -> "添加的资料会按时间从新到旧排列。"
                }, style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                if (!empty) DesktopPillButton("清除筛选", { model.search(""); model.filter(null) })
            }
            Column {
                shown.forEachIndexed { index, resource ->
                    key(resource.id) {
                        if (index > 0) DesktopHairlineDivider()
                        ResourceRow(resource, onOpen = { onOpenResource(resource.id) })
                    }
                }
            }
        }
    }
    if (creating) ResourceEditorDialog(workspace, sources, original = null, onCancel = { creating = false }) { saved ->
        creating = false
        model.refresh(workspace.id)
        onOpenResource(saved.id)
    }
}
