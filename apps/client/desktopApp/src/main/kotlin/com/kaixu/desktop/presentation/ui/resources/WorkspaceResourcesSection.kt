package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.app.ImportResult
import com.kaixu.desktop.app.LocalResourceDirectory
import com.kaixu.desktop.app.WorkspaceFiles
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceAlertBanner
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceIconKind
import com.kaixu.desktop.presentation.ui.workspaces.WorkspacePorcelainCard
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSectionEmptyHint
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSlimLoadingBar
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceTintedIconBadge
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceVectorIcon
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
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
    val records: List<Resource> = emptyList(),
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    val query: String = "",
    val filter: ResourceKind? = null,
    val importing: Boolean = false,
    val notice: String? = null,
    val failures: List<String> = emptyList(),
    val creating: Boolean = false,
)

private class ResourceListViewModel(private val sources: LocalDataSources) : ViewModel() {
    private val state = MutableStateFlow(ResourceListState())
    val uiState = state.asStateFlow()
    private var job: Job? = null
    private var generation = 0L

    fun search(query: String) { state.update { it.copy(query = query) } }
    fun filter(kind: ResourceKind?) { state.update { it.copy(filter = kind) } }
    fun clearNotice() { state.update { it.copy(notice = null, failures = emptyList()) } }
    fun setCreating(creating: Boolean) { state.update { it.copy(creating = creating) } }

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

/**
 * 工作区资料区块（概览摘要态 & 右栏二级全部资料态共用同一 ViewModel）：
 * 资料条目全面采用与事件详情关联资料一致的白瓷追光卡片，新建资料采用页内展开卡片，零模态弹窗。
 */
@Composable
fun WorkspaceResourcesSection(
    workspace: Workspace,
    sources: LocalDataSources,
    onOpenResource: (String) -> Unit,
    onOpenAll: () -> Unit,
    summary: Boolean,
    refreshSignal: Int = 0,
) {
    val model = viewModel<ResourceListViewModel>(key = "workspace-resources-${workspace.id}") {
        ResourceListViewModel(sources)
    }
    val state by model.uiState.collectAsState()
    if (sources.sync != null) {
        AccountResourcesSection(workspace, sources, summary, refreshSignal, onOpenAll, onOpenResource,
            state.creating, model::setCreating)
        return
    }
    val palette = currentKaiXuPalette
    val active = workspace.status == WorkspaceStatus.ACTIVE

    LaunchedEffect(workspace.id, refreshSignal) {
        model.refresh(workspace.id)
    }

    val directory = LocalResourceDirectory.current
    val library = remember(sources, directory) { WorkspaceFiles(sources, directory) }
    val shown = remember(state.records, state.filter, state.query, summary) {
        visibleResources(state.records, summary, state.filter, state.query)
    }
    val listScroll = rememberScrollState()
    var deleting by remember(workspace.id, state.query, state.filter, summary) { mutableStateOf<Resource?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (!summary) Modifier.verticalScroll(listScroll) else Modifier)
            .testTag("workspace-resources"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ResourceListHeader(state.records.size.takeIf { state.loaded }, summary, active, state.creating,
            model::setCreating, onOpenAll)

        if (!summary) {
            if (active) {
                AnimatedVisibility(
                    visible = state.creating,
                    enter = fadeIn(tween(150)) + expandVertically(tween(165)),
                    exit = fadeOut(tween(115)) + shrinkVertically(tween(130)),
                ) {
                    ResourceInlineEditor(
                        workspace = workspace,
                        sources = sources,
                        original = null,
                        onCancel = { model.setCreating(false) },
                    ) { saved ->
                        model.setCreating(false)
                        model.refresh(workspace.id)
                        onOpenResource(saved.id)
                    }
                }

                ResourceImportBar(!state.importing) { model.importFiles(workspace.id, library, it) }
            }

            state.notice?.let { notice ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = notice,
                        modifier = Modifier.weight(1f).testTag("resource-import-status"),
                        color = palette.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                    )
                    if (!state.importing) {
                        DesktopPillButton(
                            text = "收起",
                            onClick = model::clearNotice,
                            tone = DesktopPillTone.GHOST,
                            padding = PaddingValues(horizontal = 9.dp, vertical = 3.5.dp),
                        )
                    }
                }
                state.failures.forEach { failMsg ->
                    Text(
                        text = failMsg,
                        color = palette.liveAccent,
                        style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                    )
                }
            }

            ResourceFilters(state.query, state.filter, model::search, model::filter)
        }

        WorkspaceSlimLoadingBar(visible = state.loading || state.importing)

        state.error?.let { err ->
            WorkspaceAlertBanner(
                message = err,
                actionLabel = "重试资料",
                onAction = { model.refresh(workspace.id) },
            )
        }

        if (state.loaded && !state.loading && state.error == null && shown.isEmpty()) {
            WorkspaceSectionEmptyHint(
                if (state.records.isEmpty()) "暂无资料" else "没有符合条件的资料",
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.forEach { resource ->
                    key(resource.id) {
                        ResourceListItemCard(
                            resource = resource,
                            onClick = { onOpenResource(resource.id) },
                            onDelete = if (!summary && active) ({ deleting = resource }) else null,
                        )
                        ResourceDeletePanel(
                            visible = active && deleting == resource,
                            resource = resource,
                            sources = sources,
                            onCancel = { deleting = null },
                            onDeleted = {
                                deleting = null
                                model.refresh(workspace.id)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ResourceListHeader(
    count: Int?, summary: Boolean, active: Boolean, creating: Boolean,
    setCreating: (Boolean) -> Unit, onOpenAll: () -> Unit,
    enabled: Boolean = true, refresh: (() -> Unit)? = null,
) {
    val palette = currentKaiXuPalette
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = if (count != null) "资料 · ${count}" else "资料",
            style = TextStyle(fontSize = 14.5.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            color = palette.ink,
            modifier = Modifier.weight(1f).testTag("resource-count"),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (summary) {
                if (active) {
                    DesktopPillButton(
                        text = "新建",
                        tone = DesktopPillTone.SOFT,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp),
                        onClick = {
                            setCreating(true)
                            onOpenAll()
                        },
                        modifier = Modifier.testTag("resource-create-summary"),
                        leading = {
                            WorkspaceVectorIcon(
                                kind = WorkspaceIconKind.PLUS,
                                color = palette.primary,
                                modifier = Modifier.size(11.dp),
                            )
                        },
                    )
                }
                DesktopPillButton(
                    text = "全部资料",
                    tone = DesktopPillTone.GHOST,
                    padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                    onClick = {
                        setCreating(false)
                        onOpenAll()
                    },
                    modifier = Modifier.testTag("resource-open-all"),
                )
            } else {
                if (refresh != null) DesktopPillButton(
                    "刷新资料", refresh, tone = DesktopPillTone.GHOST, enabled = enabled,
                    padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                )
                if (active) DesktopPillButton(
                    text = "新建资料",
                    enabled = enabled,
                    tone = if (creating) DesktopPillTone.PRIMARY else DesktopPillTone.SOFT,
                    padding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
                    onClick = { setCreating(!creating) },
                    modifier = Modifier.testTag("resource-create"),
                    leading = {
                        WorkspaceVectorIcon(
                            kind = WorkspaceIconKind.PLUS,
                            color = if (creating) Color.White else palette.primary,
                            modifier = Modifier.size(11.5.dp),
                        )
                    },
                )
            }
        }
    }
}

internal fun visibleResources(records: List<Resource>, summary: Boolean, filter: ResourceKind?, query: String): List<Resource> {
    if (summary) return records.take(3)
    val search = query.trim()
    return records.filter {
        (filter == null || filter == it.kind) && (it.name.contains(search, ignoreCase = true) ||
            it.file?.originalName?.contains(search, ignoreCase = true) == true)
    }
}

@Composable
internal fun ResourceListItemCard(
    resource: Resource,
    onClick: (() -> Unit)?,
    onDelete: (() -> Unit)? = null,
    tag: String = "resource-${resource.id}",
    metadata: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val palette = currentKaiXuPalette
    val (accent, iconKind) = remember(resource, palette) { resourceAccentAndIcon(resource, palette) }
    val subtitle = remember(resource) {
        when (resource.kind) {
            ResourceKind.LINK -> resource.url
            ResourceKind.FILE -> resource.file?.let { file ->
                listOfNotNull(file.originalName.takeIf { it != resource.name }, formattedSize(file.byteCount))
                    .joinToString(" · ")
            }
            ResourceKind.TEXT -> resource.description?.takeIf { it.isNotBlank() }
                ?: resource.textContent?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
        }
    }

    WorkspacePorcelainCard(
        accent = accent,
        onClick = onClick,
        cornerRadius = 11.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag),
    ) {
        WorkspaceTintedIconBadge(accent = accent, size = 28.dp) {
            WorkspaceVectorIcon(
                kind = iconKind,
                color = accent,
                modifier = Modifier.size(13.5.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = resource.name,
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (metadata != null) Text(metadata, color = palette.muted, fontSize = 11.5.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            if (onClick != null && !subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                    color = palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = resourceKindLabel(resource.kind),
            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium),
            color = palette.subtle,
            maxLines = 1,
        )
        if (onDelete != null) {
            DesktopPillButton(
                text = "删除",
                onClick = onDelete,
                tone = DesktopPillTone.GHOST,
                padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                modifier = Modifier.testTag("resource-delete-${resource.id}"),
            )
        }
        trailing?.invoke()
        if (onClick != null) WorkspaceVectorIcon(
            kind = WorkspaceIconKind.ARROW_UP_RIGHT,
            color = palette.subtle,
            modifier = Modifier.size(12.dp),
        )
    }
}
