package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.theme.KaiXuPalette
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceFilterChipPill
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceIconKind
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSearchField
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import java.util.Locale

internal fun formattedSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(Locale.ROOT, bytes / 1024.0)
    else -> "%.1f MB".format(Locale.ROOT, bytes / 1048576.0)
}

internal fun resourceAccentAndIcon(
    resource: Resource,
    palette: KaiXuPalette,
): Pair<Color, WorkspaceIconKind> = when (resource.kind) {
    ResourceKind.LINK -> palette.primary to WorkspaceIconKind.LINK
    ResourceKind.TEXT -> palette.sessionAccent to WorkspaceIconKind.DOC_TEXT
    ResourceKind.FILE -> {
        val ext = (resource.file?.originalName ?: resource.name).substringAfterLast('.', "").uppercase()
        val color = when (ext) {
            "PDF" -> palette.liveAccent
            "XLS", "XLSX", "CSV" -> palette.sessionAccent
            "PPT", "PPTX" -> palette.sharedAccent
            else -> palette.fixedAccent
        }
        color to WorkspaceIconKind.PAPERCLIP
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ResourceFilters(
    query: String,
    filter: ResourceKind?,
    onSearch: (String) -> Unit,
    onFilter: (ResourceKind?) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WorkspaceSearchField(
            value = query,
            onValueChange = onSearch,
            placeholder = "搜索资料名称…",
            testTag = "resource-search",
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (kind in listOf(null, ResourceKind.FILE, ResourceKind.LINK, ResourceKind.TEXT)) {
                WorkspaceFilterChipPill(
                    label = kind?.let(::resourceKindLabel) ?: "全部",
                    selected = kind == filter,
                    onClick = { onFilter(kind) },
                    modifier = Modifier.testTag("resource-filter-${kind?.name ?: "ALL"}"),
                )
            }
        }
    }
}
