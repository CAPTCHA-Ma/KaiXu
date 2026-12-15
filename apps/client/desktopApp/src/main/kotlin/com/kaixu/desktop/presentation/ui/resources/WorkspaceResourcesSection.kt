package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceAlertBanner
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceIconKind
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSearchField
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSectionEmptyHint
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSlimLoadingBar
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceVectorIcon
import com.kaixu.desktop.presentation.ui.workspaces.rememberWorkspacePointerFx
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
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
)

private class ResourceListViewModel(private val sources: LocalDataSources) : ViewModel() {
    private val state = MutableStateFlow(ResourceListState())
    val uiState = state.asStateFlow()
    private var job: Job? = null
    private var generation = 0L

    fun search(query: String) {
        state.update { it.copy(query = query) }
    }

    fun refresh(workspaceId: String) {
        val requested = ++generation
        job?.cancel()
        state.update { it.copy(loading = true, error = null) }
        job = viewModelScope.launch {
            try {
                val records = sources.resources.listResourcesByWorkspace(workspaceId)
                if (requested == generation) {
                    state.update { it.copy(records = records, loaded = true, loading = false) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requested == generation) {
                    state.update { it.copy(loading = false, error = "读取资料失败，请重试。") }
                }
            }
        }
    }
}

/**
 * 工作区资料区块（概览摘要态 & 右栏二级全部资料态共用同一 ViewModel）：
 * - 统一联动工作区顶栏的刷新信号（不再重复堆放“刷新资料”按钮）；
 * - 同一导航条目保留搜索关键词与已读缓存，详情返回时无闪烁重读。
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
    val palette = currentKaiXuPalette
    val model = viewModel<ResourceListViewModel>(key = "workspace-resources-${workspace.id}") {
        ResourceListViewModel(sources)
    }
    val state by model.uiState.collectAsState()
    var creating by remember(workspace.id) { mutableStateOf(false) }
    val active = workspace.status == WorkspaceStatus.ACTIVE

    LaunchedEffect(workspace.id, refreshSignal) {
        model.refresh(workspace.id)
    }

    val filtered = remember(state.records, state.query, summary) {
        if (summary) state.records
        else state.records.filter { it.name.contains(state.query.trim(), ignoreCase = true) }
    }
    val shown = if (summary) filtered.take(3) else filtered
    val listScroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (!summary) Modifier.verticalScroll(listScroll) else Modifier)
            .testTag("workspace-resources"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (state.loaded) "资料 · ${state.records.size}" else "资料",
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
                            onClick = { creating = true },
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
                        onClick = onOpenAll,
                        modifier = Modifier.testTag("resource-open-all"),
                    )
                } else if (active) {
                    DesktopPillButton(
                        text = "新建资料",
                        tone = DesktopPillTone.SOFT,
                        padding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
                        onClick = { creating = true },
                        modifier = Modifier.testTag("resource-create"),
                        leading = {
                            WorkspaceVectorIcon(
                                kind = WorkspaceIconKind.PLUS,
                                color = palette.primary,
                                modifier = Modifier.size(11.5.dp),
                            )
                        },
                    )
                }
            }
        }

        if (!summary) {
            WorkspaceSearchField(
                value = state.query,
                onValueChange = model::search,
                placeholder = "按资料名称查找…",
                testTag = "resource-search",
                modifier = Modifier.fillMaxWidth(),
            )
        }

        WorkspaceSlimLoadingBar(visible = state.loading)

        state.error?.let { err ->
            WorkspaceAlertBanner(
                message = err,
                actionLabel = "重试资料",
                onAction = { model.refresh(workspace.id) },
            )
        }

        if (state.loaded && !state.loading && state.error == null && shown.isEmpty()) {
            WorkspaceSectionEmptyHint(
                if (state.records.isEmpty()) "暂无资料" else "没有符合名称的资料",
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                shown.forEach { resource ->
                    ResourceListItemCard(
                        resource = resource,
                        onClick = { onOpenResource(resource.id) },
                    )
                }
            }
        }
    }

    if (creating) {
        ResourceEditorDialog(
            workspace = workspace,
            sources = sources,
            original = null,
            onCancel = { creating = false },
        ) { saved ->
            creating = false
            model.refresh(workspace.id)
            onOpenResource(saved.id)
        }
    }
}

@Composable
private fun ResourceListItemCard(
    resource: Resource,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val fx = rememberWorkspacePointerFx()
    val shape = RoundedCornerShape(10.dp)
    val isLink = resource.kind == ResourceKind.LINK
    val subtitle = remember(resource) {
        if (isLink) resource.url
        else resource.description?.takeIf { it.isNotBlank() }
            ?: resource.textContent?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (fx.isHovered) DesktopSurfaceTokens.SubCardHoverBg else DesktopSurfaceTokens.SubCardBg)
            .border(
                1.dp,
                if (fx.isHovered) palette.primaryBorder else DesktopSurfaceTokens.SubCardBorder,
                shape,
            )
            .desktopInteractive(fx.interaction, pressScale = .988f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.5.dp)
            .testTag("resource-${resource.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        WorkspaceVectorIcon(
            kind = if (isLink) WorkspaceIconKind.LINK else WorkspaceIconKind.DOC_TEXT,
            color = palette.primary,
            modifier = Modifier.size(14.dp),
        )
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
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = TextStyle(fontSize = 11.5.sp),
                    color = palette.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = resourceKindLabel(resource.kind),
            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = palette.subtle,
            maxLines = 1,
        )
    }
}
