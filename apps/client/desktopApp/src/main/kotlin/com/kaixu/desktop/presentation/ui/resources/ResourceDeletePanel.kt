package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.app.LocalResourceDirectory
import com.kaixu.desktop.app.WorkspaceFiles
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
internal fun ResourceDeletePanel(
    visible: Boolean,
    resource: Resource,
    sources: LocalDataSources,
    onCancel: () -> Unit,
    onDeleted: () -> Unit,
    refreshKey: Long = 0,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)) + expandVertically(tween(165)),
        exit = fadeOut(tween(115)) + shrinkVertically(tween(130)),
    ) {
        val palette = currentKaiXuPalette
        val shape = RoundedCornerShape(11.dp)
        val directory = LocalResourceDirectory.current
        val scope = rememberCoroutineScope()
        var titles by remember(resource) { mutableStateOf<List<String>?>(null) }
        var error by remember(resource) { mutableStateOf<String?>(null) }
        var busy by remember(resource) { mutableStateOf(false) }
        LaunchedEffect(resource, refreshKey) {
            titles = null
            error = null
            try {
                val taskTitles = sources.resources.linkedTaskTitles(resource.id)
                val eventTitles = sources.resources.linkedEventTitles(resource.id)
                titles = taskTitles.map { "任务 · $it" } + eventTitles.map { "事件 · $it" }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "无法核对资料引用，请刷新后重试。"
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth()
                .background(palette.liveAccent.copy(alpha = .045f), shape)
                .border(1.dp, palette.liveAccent.copy(alpha = .18f), shape)
                .padding(14.dp).testTag("resource-delete-panel"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val references = titles.orEmpty()
            val title = when {
                error != null -> error.orEmpty()
                titles == null -> "正在检查资料引用…"
                references.isNotEmpty() -> "「${resource.name}」仍被 ${references.size} 个事项引用"
                else -> "删除「${resource.name}」？"
            }
            Text(title, color = palette.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (references.isNotEmpty()) {
                references.forEach { Text("·  $it", color = palette.ink, fontSize = 12.sp) }
                Text(
                    if (sources.sync == null) "请先编辑以上事项，取消选中这份资料并保存。"
                    else "请先解除任务引用，完成同步后再删除。",
                    color = palette.muted, fontSize = 12.sp,
                )
            } else if (titles != null && error == null) {
                Text(
                    if (sources.sync != null) "同步时将再次检查引用。仍有任务使用时，资料会保留在工作区。"
                    else if (resource.kind == ResourceKind.FILE) "将删除工作区副本，导入前的原文件不受影响。"
                    else "删除后将无法从工作区打开这份资料。",
                    color = palette.muted, fontSize = 12.sp,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopPillButton(
                    text = if (references.isEmpty() && error == null) "取消" else "收起",
                    onClick = onCancel, enabled = !busy, tone = DesktopPillTone.SECONDARY,
                    modifier = Modifier.testTag("resource-delete-cancel"),
                )
                if (titles != null && references.isEmpty() && error == null) {
                    DesktopPillButton(
                        text = if (busy) "正在删除…" else "确认删除",
                        enabled = !busy && visible,
                        tone = DesktopPillTone.DANGER,
                        modifier = Modifier.testTag("resource-delete-confirm"),
                        onClick = {
                            busy = true
                            // 与工作区打开资料时一致，导航回调在桌面主线程执行。
                            scope.launch(Dispatchers.Main.immediate) {
                                try {
                                    if (sources.sync == null) WorkspaceFiles(sources, directory).delete(resource)
                                    else sources.resources.deleteResource(resource.id, resource.localRevision)
                                    onDeleted()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: IllegalStateException) {
                                    error = failure.message ?: "资料已变化，请刷新后重试。"
                                } catch (_: Exception) {
                                    error = "删除失败，请检查文件是否被占用或当前目录是否可写。"
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}
