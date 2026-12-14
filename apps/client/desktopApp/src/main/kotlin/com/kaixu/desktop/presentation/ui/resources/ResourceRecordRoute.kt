package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.core.session.SpaceMode
import com.kaixu.desktop.app.LocalResourceDirectory
import com.kaixu.desktop.app.WorkspaceFiles
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import java.awt.Desktop
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ResourceDetailsState(
    val loading: Boolean = true, val resource: Resource? = null, val workspace: Workspace? = null, val error: String? = null,
)

@Composable
fun ResourceRecordRoute(id: String, sources: LocalDataSources, onBack: () -> Unit) {
    if (sources.context.mode != SpaceMode.LOCAL) {
        TextButton(onClick = onBack) { Text("仅独立本地空间可用，返回") }
        return
    }
    var refresh by remember(id) { mutableIntStateOf(0) }
    var editing by remember(id) { mutableStateOf(false) }
    var openError by remember(id) { mutableStateOf<String?>(null) }
    val state by produceState(ResourceDetailsState(), id, refresh) {
        value = value.copy(loading = true, error = null)
        try {
            val resource = sources.resources.findResourceById(id)
            val workspace = resource?.let { sources.workspaces.findWorkspaceById(it.workspaceId) }
            value = ResourceDetailsState(loading = false, resource = resource, workspace = workspace)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = ResourceDetailsState(loading = false, error = "读取资料详情失败，请重试。")
        }
    }
    val palette = currentKaiXuPalette
    Column(Modifier.fillMaxSize().padding(28.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopPillButton("← 返回资料列表", onBack, tone = DesktopPillTone.GHOST)
            Spacer(Modifier.weight(1f))
            if (state.resource != null && state.workspace != null) {
                DesktopPillButton("刷新资料详情", { refresh++ }, enabled = !state.loading, tone = DesktopPillTone.GHOST)
                if (state.workspace?.status == WorkspaceStatus.ACTIVE) {
                    DesktopPillButton("编辑资料", { editing = true }, Modifier.testTag("resource-edit"),
                        enabled = !state.loading, tone = DesktopPillTone.SOFT)
                }
            }
        }
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        when {
            state.error != null -> {
                Text(state.error.orEmpty(), color = MaterialTheme.colorScheme.error)
                Button(onClick = { refresh++ }) { Text("重试资料详情") }
            }
            !state.loading && (state.resource == null || state.workspace == null) -> Text("资料已不可用，请返回列表刷新。")
            state.resource != null && state.workspace != null -> {
                val resource = requireNotNull(state.resource)
                val workspace = requireNotNull(state.workspace)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ResourceBadge(resource, Modifier.size(56.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(resource.name, style = MaterialTheme.typography.headlineMedium, color = palette.ink,
                            modifier = Modifier.testTag("resource-record-title"))
                        Text("${workspace.name}  ·  ${resourceDate(resource)} 添加", color = palette.muted,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                }
                if (workspace.status == WorkspaceStatus.ARCHIVED) Text("工作区已归档，资料只读。")
                resource.description?.let { SelectionContainer { Text(it) } }
                if (resource.kind == ResourceKind.FILE) {
                    key(id, refresh) { FileResourceDetails(resource, sources) }
                } else if (resource.kind == ResourceKind.TEXT) {
                    SelectionContainer { Text(resource.textContent.orEmpty(), modifier = Modifier.testTag("resource-record-text")) }
                } else {
                    SelectionContainer { Text(resource.url.orEmpty(), modifier = Modifier.testTag("resource-record-url")) }
                    Text("链接由系统浏览器打开，目标网站是否可用取决于网络。", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = {
                        openError = try {
                            val url = requireNotNull(resource.url)
                            require(isDesktopResourceUrl(url))
                            Desktop.getDesktop().browse(URI(url))
                            null
                        } catch (_: Exception) { "无法打开链接，请检查浏览器和链接地址。" }
                    }) { Text("在浏览器打开链接") }
                    openError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    if (editing && state.resource != null && state.workspace != null) {
        ResourceEditorDialog(requireNotNull(state.workspace), sources, requireNotNull(state.resource),
            onCancel = { editing = false }) {
            editing = false
            openError = null
            refresh++
        }
    }
}

private val documentExtensions = setOf(
    "pdf", "docx", "pptx", "xlsx", "odt", "ods", "odp", "txt", "md", "png", "jpg", "jpeg", "webp", "gif",
)

@Composable
private fun FileResourceDetails(resource: Resource, sources: LocalDataSources) {
    val file = requireNotNull(resource.file)
    val directory = LocalResourceDirectory.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf(false) }
    fun open(folder: Boolean) {
        if (opening) return
        opening = true
        error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val path = WorkspaceFiles(sources, directory).location(resource)
                    if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw java.nio.file.NoSuchFileException(file.originalName)
                    val desktop = Desktop.getDesktop()
                    if (folder) desktop.open(path.parent.toFile()) else {
                        require(path.toFile().extension.lowercase() in documentExtensions)
                        desktop.open(path.toFile())
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: java.nio.file.NoSuchFileException) {
                error = "本机副本已丢失。请回到资料页重新导入相同文件以恢复。"
            } catch (_: Exception) {
                error = "无法打开，请检查文件权限和系统默认应用。"
            } finally {
                opening = false
            }
        }
    }
    val palette = currentKaiXuPalette
    DesktopSubSurface(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("本机副本", color = palette.ink, style = MaterialTheme.typography.titleMedium)
            if (resource.name != file.originalName) {
                SelectionContainer {
                    Text(file.originalName, Modifier.testTag("resource-file-name"), color = palette.ink)
                }
            }
            Text("导入时大小 ${formattedSize(file.byteCount)}  ·  编辑副本不会更改原文件",
                color = palette.muted, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (file.originalName.substringAfterLast('.', "").lowercase() in documentExtensions) {
                    DesktopPillButton("打开副本", { open(false) }, Modifier.testTag("resource-file-open"),
                        tone = DesktopPillTone.PRIMARY, enabled = !opening)
                }
                DesktopPillButton("打开所在文件夹", { open(true) }, Modifier.testTag("resource-file-folder"), enabled = !opening)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
