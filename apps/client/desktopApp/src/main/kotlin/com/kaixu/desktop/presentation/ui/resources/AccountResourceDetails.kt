package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.sync.*
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceBackPill
import com.kaixu.desktop.sync.*
import com.kaixu.domain.model.resources.ResourceKind
import java.io.File
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException

internal val LocalSaveVersion = staticCompositionLocalOf<(String) -> File?> {
    { name -> chooseLocalFile(true, "保存附件版本（请选择新的文件名）", name) }
}

@Composable
internal fun AccountResourceDetails(id: String, sources: LocalDataSources, back: () -> Unit) = key(sources, id) {
    val client = LocalResourceClient.current
    var reload by remember { mutableIntStateOf(0) }
    val scope = authorizedScopes(sources, reload).values.singleOrNull { id in it.records }
    val row = scope?.records?.get(id)
    val actions = rememberResourceActions()
    var upload by remember { mutableStateOf<Upload?>(null) }
    var restore by remember { mutableStateOf<Restore?>(null) }
    val choose = LocalFilePicker.current
    fun send(attempt: Upload) = actions.run {
        upload = attempt
        requireNotNull(client).upload(requireNotNull(row).resource.workspaceId, attempt)
        upload = null
        actions.message = "文件已上传，已刷新当前版本。"
    }
    fun recover(attempt: Restore) = actions.run {
        restore = attempt
        requireNotNull(client).restore(requireNotNull(row), attempt)
        restore = null
        actions.message = "已恢复为新版本，历史版本仍可下载。"
    }

    val palette = currentKaiXuPalette
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            WorkspaceBackPill(label = "← 返回", onClick = back)
            if (scope != null) Text(scope.workspace.name, Modifier.padding(start = 12.dp), color = palette.muted, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            DesktopPillButton("刷新资料", { reload++ }, enabled = !actions.busy)
        }
        if (actions.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (row == null || client == null) {
            DesktopPanelSurface(Modifier.fillMaxWidth().testTag("resource-unavailable"), fillMaxSize = false) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("暂时无法查看资料", fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = palette.ink)
                    Text("请联网后刷新资料。已删除或失去权限的资料无法打开。", color = palette.muted, fontSize = 14.sp)
                }
            }
            return@Column
        }
        actions.message?.let { Text(it, color = palette.muted, fontSize = 13.sp) }
        val resource = row.resource
        val active = scope.writable
        var editor by remember { mutableStateOf<ConfirmedResource?>(null) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(resource.name, Modifier.weight(1f), color = palette.ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            if (active && resource.kind != ResourceKind.FILE) {
                TextButton(onClick = { editor = row }, enabled = !actions.busy) { Text("编辑") }
            }
            if (active) DeleteResource(client, scope, row, actions, back)
        }
        val editing = editor
        if (editing != null && active) {
            ResourceInlineEditor(scope.workspace, sources, editing.resource, onCancel = { editor = null },
                confirmed = editing) { editor = null }
        } else {
            resource.description?.let { Text(it) }
            resource.textContent?.let { SelectionContainer { Text(it) } }
            resource.url?.let { url ->
                val handler = LocalUriHandler.current
                SelectionContainer { Text(url) }
                if (isDesktopResourceUrl(url)) TextButton(enabled = !actions.busy, onClick = {
                    actions.run {
                        client.refresh()
                        if (client.sync.resourceScopes.value[resource.workspaceId]?.records?.get(id)?.resource?.url == url)
                            handler.openUri(url)
                    }
                }) { Text("打开链接 ↗") }
            }
        }
        if (row.deleteRejected || row.hasUnresolvedLinks)
            Text("资料仍在使用，请先核对任务引用。", color = MaterialTheme.colorScheme.error)
        for (task in row.linkedTaskIds) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("关联任务 · ${scope.taskTitles[task]}", Modifier.weight(1f), color = palette.muted, fontSize = 14.sp)
                if (active) DesktopPillButton("解除关联", enabled = !actions.busy, onClick = {
                    actions.run { client.link(row, task, false) }
                })
            }
        }
        if (resource.kind == ResourceKind.FILE) {
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("版本历史", Modifier.weight(1f), color = palette.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                if (active) DesktopPillButton("上传新版本", enabled = !actions.busy, tone = DesktopPillTone.PRIMARY, onClick = {
                    val files = choose()
                    if (files.size == 1) send(Upload(files.single(), id))
                    else if (files.isNotEmpty()) actions.message = "请每次选择一个文件。"
                })
            }
            if (active) {
                Text("单文件最大 20 MiB。上传或恢复会新增版本，保留历史文件。", color = palette.muted, fontSize = 13.sp)
                if (!actions.busy) {
                    upload?.let { attempt -> TextButton(onClick = { send(attempt) }) { Text("重试本次上传") } }
                    restore?.let { attempt -> TextButton(onClick = { recover(attempt) }) { Text("重试本次恢复") } }
                }
            }
            key(row.currentAttachmentId, reload) {
                VersionList(client, row, active, actions, ::recover)
            }
        }
    }
}

@Composable
private fun VersionList(client: ResourceClient, row: ConfirmedResource, active: Boolean,
                        actions: ResourceActions, recover: (Restore) -> Unit) {
    val save = LocalSaveVersion.current
    var history by remember { mutableStateOf<List<AccountAttachmentVersion>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmation by remember { mutableStateOf<AccountAttachmentVersion?>(null) }
    LaunchedEffect(row) {
        try {
            history = client.history(row)
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = resourceError(e)
        }
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (history?.isEmpty() == true) Text("暂无已确认的版本，可上传首个文件。")
    val palette = currentKaiXuPalette
    for (item in history.orEmpty()) {
        DesktopSubSurface(Modifier.fillMaxWidth().testTag("attachment-v${item.version}"),
            backgroundColor = if (item.current) palette.primary.copy(alpha = .045f) else MaterialTheme.colorScheme.surface,
            borderColor = if (item.current) palette.primaryBorder else DesktopSurfaceTokens.SubCardBorder) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    VersionLabel(item)
                    Spacer(Modifier.width(16.dp))
                    Text(item.file.originalName, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    DesktopPillButton("下载", enabled = !actions.busy, tone = DesktopPillTone.SOFT,
                        modifier = Modifier.testTag("download-v${item.version}"),
                        onClick = {
                            save(item.file.originalName)?.let { target ->
                                actions.run {
                                    client.download(row, item, target)
                                    actions.message = "v${item.version} 已校验并保存。"
                                }
                            }
                        })
                    if (active && !item.current) DesktopPillButton("恢复此版本", enabled = !actions.busy,
                        modifier = Modifier.padding(start = 8.dp).testTag("restore-v${item.version}"),
                        onClick = { confirmation = item })
                }
                val time = item.createdAt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss XXX"))
                Text("${item.uploader}  ·  $time  ·  ${item.file.byteCount} B", style = MaterialTheme.typography.bodyMedium)
                SelectionContainer {
                    Text("SHA-256  ${item.file.sha256}", style = MaterialTheme.typography.bodySmall, color = palette.muted)
                }
            }
        }
    }
    confirmation?.let { old ->
        AlertDialog(onDismissRequest = { confirmation = null }, title = { Text("恢复 v${old.version}？") },
            text = { Text("将用这个版本的内容创建新的当前版本，原有历史仍可下载。") },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("取消") } },
            confirmButton = { TextButton(onClick = { confirmation = null; recover(Restore(old)) }) { Text("确认恢复") } })
    }
}

@Composable
internal fun VersionLabel(item: AccountAttachmentVersion) {
    val palette = currentKaiXuPalette
    Column {
        Text("v${item.version}${if (item.current) " · 当前版本" else ""}",
            color = if (item.current) palette.primary else palette.muted, fontWeight = FontWeight.Bold)
        item.restoredFromVersionNo?.let { source ->
            Text("由 v$source 恢复", style = MaterialTheme.typography.bodySmall,
                color = palette.primary, fontWeight = FontWeight.SemiBold)
        }
    }
}
