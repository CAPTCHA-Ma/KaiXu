package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

internal fun formattedSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(Locale.ROOT, bytes / 1024.0)
    else -> "%.1f MB".format(Locale.ROOT, bytes / 1048576.0)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ResourceFilters(
    query: String,
    filter: ResourceKind?,
    onSearch: (String) -> Unit,
    onFilter: (ResourceKind?) -> Unit,
) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.align(Alignment.CenterVertically), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (kind in listOf(null, ResourceKind.FILE, ResourceKind.LINK, ResourceKind.TEXT)) {
                DesktopPillButton(kind?.let(::resourceKindLabel) ?: "全部", { onFilter(kind) },
                    Modifier.testTag("resource-filter-${kind?.name ?: "ALL"}"),
                    tone = if (kind == filter) DesktopPillTone.SOFT else DesktopPillTone.GHOST,
                    padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
            }
        }
        val palette = currentKaiXuPalette
        var focused by remember { mutableStateOf(false) }
        Box(Modifier.weight(1f).widthIn(min = 186.dp), contentAlignment = Alignment.CenterEnd) {
            BasicTextField(
                value = query, onValueChange = onSearch, singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(color = palette.ink),
                cursorBrush = SolidColor(palette.primary),
                modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }.testTag("resource-search"),
                decorationBox = { input ->
                    Row(Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(12.dp))
                        .background(DesktopSurfaceTokens.SubCardBg)
                        .border(1.dp, if (focused) palette.primary else DesktopSurfaceTokens.NeutralBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Canvas(Modifier.size(15.dp)) {
                            val u = size.width / 16
                            drawCircle(palette.muted, 5*u, Offset(6.5f*u, 6.5f*u), style = Stroke(1.5f*u))
                            drawLine(palette.muted, Offset(10*u, 10*u), Offset(14*u, 14*u), 1.5f*u, StrokeCap.Round)
                        }
                        Box(Modifier.weight(1f)) {
                            if (query.isEmpty()) Text("搜索资料名称", color = palette.muted, style = MaterialTheme.typography.bodySmall)
                            input()
                        }
                    }
                },
            )
        }
    }
}

internal fun resourceDate(resource: Resource) =
    Instant.ofEpochMilli(resource.createdAt).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().toString()

@Composable
internal fun ResourceBadge(resource: Resource, modifier: Modifier) {
    val palette = currentKaiXuPalette
    val file = resource.file
    val kind = resourceKindLabel(resource.kind)
    val badge = file?.originalName?.substringAfterLast('.', "")?.takeIf { it.isNotBlank() }
        ?.uppercase()?.take(4) ?: kind
    val accent = when (resource.kind) {
        ResourceKind.LINK -> palette.primary
        ResourceKind.TEXT -> palette.sessionAccent
        ResourceKind.FILE -> when (badge) {
            "PDF" -> palette.liveAccent
            "XLS", "XLSX", "CSV" -> palette.sessionAccent
            "PPT", "PPTX" -> palette.sharedAccent
            else -> palette.fixedAccent
        }
    }
    Box(modifier.background(accent.copy(alpha = .09f), RoundedCornerShape(10.dp)),
        contentAlignment = Alignment.Center) {
        Text(badge, fontWeight = FontWeight.Bold, color = accent, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
internal fun ResourceRow(resource: Resource, onOpen: () -> Unit) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(if (hover) DesktopSurfaceTokens.SubCardBg else Color.Transparent,
        DesktopSurfaceTokens.colorTween(), label = "resource-row")
    val file = resource.file
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg)
        .desktopInteractive(interaction, pressScale = .992f, onClick = onOpen)
        .testTag("resource-${resource.id}").padding(horizontal = 8.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ResourceBadge(resource, Modifier.size(42.dp, 38.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(resource.name, color = palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall)
            val detail = file?.let { formattedSize(it.byteCount) + " · 本地副本" }
                ?: resource.url ?: resource.textContent?.take(80).orEmpty()
            Text(resource.description?.takeIf { it.isNotBlank() } ?: detail, maxLines = 1,
                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = palette.muted)
        }
        Text(resourceDate(resource), color = palette.muted, style = MaterialTheme.typography.bodySmall)
        Text("›", color = if (hover) palette.primary else palette.subtle, fontSize = 20.sp)
    }
}
