package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.foundation.background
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
import com.kaixu.desktop.presentation.theme.DesktopChromeColors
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
    var editor by remember(id) { mutableStateOf<ConfirmedResource?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0),
        verticalArrangement = Arrangement.spacedBy(DesktopSurfaceTokens.PanelGap),
    ) {
        // 顶部通栏浮动白板：与本地资料详情及日程页共享完全一致的冷灰底 + 纯白圆角面板
        DesktopPanelSurface(Modifier.fillMaxWidth(), fillMaxSize = false) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WorkspaceBackPill(label = "← 返回", onClick = back)
                    if (scope != null) {
                        DesktopStatusBadge(scope.workspace.name, DesktopSurfaceTokens.SubCardBg, palette.muted, borderColor = DesktopSurfaceTokens.SubCardBorder)
                    }
                    Spacer(Modifier.weight(1f))
                    DesktopPillButton("刷新资料", { reload++ }, enabled = !actions.busy)
                    if (row != null && client != null && scope.writable) {
                        if (row.resource.kind != ResourceKind.FILE) {
                            DesktopPillButton("编辑", { editor = row }, tone = DesktopPillTone.SECONDARY, enabled = !actions.busy)
                        }
                        DeleteResource(client, scope, row, actions, back)
                    }
                }
                if (actions.busy) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = palette.primary,
                        trackColor = palette.primarySoft,
                    )
                }
                if (row != null && client != null) {
                    Text(
                        text = row.resource.name,
                        color = palette.ink,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                actions.message?.let {
                    Text(it, color = palette.muted, fontSize = 12.5.sp)
                }
            }
        }

        if (row == null || client == null) {
            DesktopPanelSurface(Modifier.weight(1f).fillMaxWidth().testTag("resource-unavailable")) {
                Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("暂时无法查看资料", fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = palette.ink)
                    Text("请联网后刷新资料。已删除或失去权限的资料无法打开。", color = palette.muted, fontSize = 13.5.sp)
                }
            }
            return@Column
        }

        val resource = row.resource
        val active = scope.writable
        // 下方正文与版本历史主白板
        DesktopPanelSurface(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val editing = editor
                if (editing != null && active) {
                    ResourceInlineEditor(scope.workspace, sources, editing.resource, onCancel = { editor = null },
                        confirmed = editing) { editor = null }
                } else {
                    resource.description?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = palette.muted, fontSize = 13.5.sp, lineHeight = 20.sp)
                    }
                    resource.textContent?.let { body ->
                        DesktopSubSurface(Modifier.fillMaxWidth()) {
                            Box(Modifier.padding(16.dp)) {
                                SelectionContainer { Text(body, color = palette.ink, fontSize = 13.5.sp, lineHeight = 22.sp) }
                            }
                        }
                    }
                    resource.url?.let { url ->
                        val handler = LocalUriHandler.current
                        DesktopSubSurface(Modifier.fillMaxWidth()) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(Modifier.weight(1f)) {
                                    SelectionContainer { Text(url, color = palette.ink, fontSize = 13.sp) }
                                }
                                if (isDesktopResourceUrl(url)) {
                                    DesktopPillButton("打开链接 ↗", enabled = !actions.busy, tone = DesktopPillTone.PRIMARY, onClick = {
                                        actions.run {
                                            client.refresh()
                                            if (client.sync.resourceScopes.value[resource.workspaceId]?.records?.get(id)?.resource?.url == url)
                                                handler.openUri(url)
                                        }
                                    })
                                }
                            }
                        }
                    }
                }
                if (row.deleteRejected || row.hasUnresolvedLinks) {
                    Text("资料仍在使用，请先核对任务引用。", color = palette.liveAccent, fontSize = 13.sp)
                }
                for (task in row.linkedTaskIds) {
                    DesktopSubSurface(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("关联任务 · ${scope.taskTitles[task]}", Modifier.weight(1f), color = palette.ink, fontSize = 13.5.sp)
                            if (active) DesktopPillButton("解除关联", enabled = !actions.busy, onClick = {
                                actions.run { client.link(row, task, false) }
                            })
                        }
                    }
                }
                if (resource.kind == ResourceKind.FILE) {
                    DesktopHairlineDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("版本历史", Modifier.weight(1f), color = palette.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        if (active) DesktopPillButton("上传新版本", enabled = !actions.busy, tone = DesktopPillTone.PRIMARY, onClick = {
                            val files = choose()
                            if (files.size == 1) send(Upload(files.single(), id))
                            else if (files.isNotEmpty()) actions.message = "请每次选择一个文件。"
                        })
                    }
                    if (active) {
                        Text("单文件最大 20 MiB。上传或恢复会新增版本，保留历史文件。", color = palette.muted, fontSize = 12.5.sp)
                        if (!actions.busy) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                upload?.let { attempt -> DesktopPillButton("重试本次上传", { send(attempt) }, tone = DesktopPillTone.SOFT) }
                                restore?.let { attempt -> DesktopPillButton("重试本次恢复", { recover(attempt) }, tone = DesktopPillTone.SOFT) }
                            }
                        }
                    }
                    key(row.currentAttachmentId, reload) {
                        VersionList(client, row, active, actions, ::recover)
                    }
                }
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
    val palette = currentKaiXuPalette
    error?.let { Text(it, color = palette.liveAccent, fontSize = 13.sp) }
    if (history?.isEmpty() == true) Text("暂无已确认的版本，可上传首个文件。", color = palette.muted, fontSize = 13.sp)
    for (item in history.orEmpty()) {
        DesktopSubSurface(
            Modifier.fillMaxWidth().testTag("attachment-v${item.version}"),
            backgroundColor = if (item.current) palette.primarySoft.copy(alpha = .55f) else DesktopSurfaceTokens.SubCardBg,
            borderColor = if (item.current) palette.primaryBorder else DesktopSurfaceTokens.SubCardBorder,
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    VersionLabel(item)
                    Spacer(Modifier.width(14.dp))
                    Text(item.file.originalName, Modifier.weight(1f), color = palette.ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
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
                Text("${item.uploader}  ·  $time  ·  ${item.file.byteCount} B", fontSize = 12.5.sp, color = palette.muted)
                SelectionContainer {
                    Text("SHA-256  ${item.file.sha256}", fontSize = 11.5.sp, color = palette.subtle)
                }
            }
        }
    }
    confirmation?.let { old ->
        DesktopModalDialog(
            title = "恢复 v${old.version}？",
            onDismissRequest = { confirmation = null },
            actions = {
                DesktopPillButton("取消", { confirmation = null }, tone = DesktopPillTone.SECONDARY)
                DesktopPillButton("确认恢复", { confirmation = null; recover(Restore(old)) }, tone = DesktopPillTone.PRIMARY)
            },
        ) {
            Text("将用这个版本的内容创建新的当前版本，原有历史仍可下载。", color = palette.ink, fontSize = 13.sp, lineHeight = 20.sp)
        }
    }
}

@Composable
internal fun VersionLabel(item: AccountAttachmentVersion) {
    val palette = currentKaiXuPalette
    Column {
        Text("v${item.version}${if (item.current) " · 当前版本" else ""}",
            color = if (item.current) palette.primary else palette.muted, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
        item.restoredFromVersionNo?.let { source ->
            Text("由 v$source 恢复", fontSize = 11.5.sp,
                color = palette.primary, fontWeight = FontWeight.SemiBold)
        }
    }
}
