package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.sync.*
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.sync.*
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import kotlinx.coroutines.*

internal val LocalResourceClient = staticCompositionLocalOf<ResourceClient?> { null }

internal fun resourceError(error: Exception): String = when (error) {
    is ResourceFileError -> error.message.orEmpty()
    is SyncProblem -> when (error.code) {
        "RESOURCE_IN_USE" -> "资料仍被任务引用，请先解除关联。资料和版本已保留。"
        "OPERATION_ID_REUSED" -> "本次重试的文件或参数已变化，请重新选择文件发起上传。"
        "CHECKSUM_MISMATCH", "SIZE_MISMATCH" -> "文件校验失败，请核对源文件后重试。"
        "FILE_TOO_LARGE" -> "文件不能超过 20 MiB。"
        "UPLOAD_CLOSED", "UPLOAD_INCOMPLETE" -> "上传尚未完成，请重试原文件。"
        "MEMBERSHIP_REVOKED" -> "已失去工作区访问权限。"
        "VERSION_CONFLICT" -> "资料已更新，请刷新后核对最新版本。"
        "INVALID_FILE_TYPE" -> "不支持该文件类型。"
        else -> when (error.status) {
            401 -> "登录已过期，请重新登录。"
            403, 404 -> "资料不存在或当前账号无权访问。"
            429 -> "操作过于频繁，请稍后重试。"
            else -> "操作未确认，请刷新后重试。"
        }
    }
    else -> "操作未确认，请检查网络或文件权限后重试。"
}

@Stable
internal class ResourceActions(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = resourceError(e)
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun rememberResourceActions(): ResourceActions {
    val scope = rememberCoroutineScope()
    return remember(scope) { ResourceActions(scope) }
}

/** 打开任一入口先核对权限。停留页面时也重查，后台同步报告失联或撤权会立即收起。 */
@Composable
internal fun authorizedScopes(sources: LocalDataSources, signal: Int = 0): Map<String, ResourceScope> {
    val client = LocalResourceClient.current
    val sync = requireNotNull(sources.sync)
    val scopes by sync.resourceScopes.collectAsState()
    var checked by remember(client, signal, sources) { mutableStateOf(false) }
    LaunchedEffect(client, signal, sources) {
        if (client?.sync !== sync) return@LaunchedEffect
        while (true) {
            try {
                client.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // refreshResources 在认证或网络失败时已收起在线投影。
            }
            checked = true
            delay(15_000)
        }
    }
    return if (checked) scopes else emptyMap()
}

@Composable
internal fun AccountResourcesSection(
    space: Workspace, sources: LocalDataSources, summary: Boolean, refreshSignal: Int,
    openAll: () -> Unit, open: (String) -> Unit,
) = key(sources, space.id) {
    val client = LocalResourceClient.current
    val actions = rememberResourceActions()
    var reload by remember { mutableIntStateOf(0) }
    val scope = authorizedScopes(sources, refreshSignal + reload)[space.id]
    val active = scope?.writable == true
    val personal = space.visibility == "PERSONAL" && space.ownerUserId == sources.actorId
    val draft = personal && space.serverVersion == null && space.status == WorkspaceStatus.ACTIVE
    val cached by produceState(emptyList<Resource>(), scope, personal, reload) {
        val stored = if (scope == null && personal) sources.workspaces.findWorkspaceById(space.id) else null
        value = if (stored?.visibility == "PERSONAL" && stored.ownerUserId == sources.actorId) {
            sources.resources.listResourcesByWorkspace(space.id).filter { it.kind != ResourceKind.FILE }
        } else emptyList()
    }
    var creating by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Upload?>(null) }
    val choose = LocalFilePicker.current
    fun upload(attempt: Upload) = actions.run {
        pending = attempt
        requireNotNull(client).upload(space.id, attempt)
        pending = null
        open(attempt.id)
    }
    val content = if (summary) Modifier else Modifier.verticalScroll(rememberScrollState())
    Column(content.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("账号资料 · ${scope?.records?.size ?: cached.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (summary) TextButton(onClick = openAll) { Text("全部资料") }
            else TextButton(onClick = { reload++ }, enabled = !actions.busy) { Text("刷新资料") }
        }
        if (scope == null && !draft) Text(
            if (personal) "仅显示私人缓存的资料信息。联网后可查看内容和附件。" else "请联网确认访问权限后查看共享资料。",
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("resources-offline"),
        )
        if (!summary && (active || draft)) {
            if (creating) ResourceInlineEditor(scope?.workspace ?: space, sources, null, onCancel = { creating = false }) {
                creating = false
                reload++
            } else Row {
                TextButton(onClick = { creating = true }, enabled = !actions.busy) { Text("新增链接或文本") }
                if (active) TextButton(enabled = !actions.busy, onClick = {
                    val files = choose()
                    if (files.size == 1) upload(Upload(files.single()))
                    else if (files.isNotEmpty()) actions.message = "请每次选择一个文件。"
                }) { Text("上传文件") }
            }
            if (active) pending?.let { attempt ->
                if (!actions.busy) TextButton(onClick = { upload(attempt) }) { Text("重试本次上传") }
            }
        }
        if (actions.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        actions.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (scope == null) {
            if (personal) for (row in cached.take(if (summary) 3 else cached.size)) {
                Text(row.name, style = MaterialTheme.typography.titleSmall)
                row.description?.let { Text(it) }
            }
        } else {
            val rows = scope.records.values.sortedByDescending { it.resource.updatedAt }
            if (rows.isEmpty()) Text("暂无资料", style = MaterialTheme.typography.bodyMedium)
            for (row in rows.take(if (summary) 3 else rows.size)) key(row.resource.id) {
                OutlinedCard(onClick = { open(row.resource.id) }, modifier = Modifier.fillMaxWidth()
                    .testTag("account-resource-${row.resource.id}")) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(row.resource.name, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                            overflow = TextOverflow.Ellipsis)
                        Text("${resourceKindLabel(row.resource.kind)}  ·  ${row.linkedTaskIds.size} 个关联任务",
                            style = MaterialTheme.typography.bodySmall)
                        (row.resource.description ?: row.resource.url ?: row.resource.textContent)?.let {
                            Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (row.deleteRejected || row.hasUnresolvedLinks)
                            Text(referenceMessage(scope, row), color = MaterialTheme.colorScheme.error)
                        if (!summary && active && client != null) DeleteResource(client, scope, row, actions)
                    }
                }
            }
        }
    }
}

private const val UNKNOWN_REFERENCES = "仍有任务引用此资料，请先核对并解除关联。"

private fun readableTitles(ids: Set<String>, titles: Map<String, String>) =
    ids.mapNotNull { titles[it]?.trim()?.takeIf(String::isNotEmpty) }

private fun referenceMessage(scope: ResourceScope, row: ConfirmedResource): String {
    val titles = readableTitles(row.linkedTaskIds, scope.taskTitles).joinToString("、")
    return if (titles.isEmpty()) UNKNOWN_REFERENCES
    else "请先解除任务引用。关联任务为 $titles。"
}

@Composable
internal fun ReferenceNotice(linkedTaskIds: Set<String>, taskTitles: Map<String, String>) {
    val titles = readableTitles(linkedTaskIds, taskTitles)
    if (titles.isEmpty()) {
        Text(UNKNOWN_REFERENCES)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("请先解除以下任务与资料的关联。")
        Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (title in titles) DesktopSubSurface(Modifier.fillMaxWidth(),
                backgroundColor = MaterialTheme.colorScheme.surfaceVariant) {
                Text(title, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
internal fun DeleteResource(client: ResourceClient, scope: ResourceScope, row: ConfirmedResource,
                            actions: ResourceActions, deleted: () -> Unit = {}) {
    var confirm by remember(row.resource.id) { mutableStateOf(false) }
    var refused by remember(row.resource.id) { mutableStateOf(false) }
    DesktopPillButton("删除资料", { confirm = true }, enabled = !actions.busy, tone = DesktopPillTone.DANGER)
    if (confirm || refused) {
        val linked = refused || row.hasUnresolvedLinks || row.linkedTaskIds.isNotEmpty()
        AlertDialog(onDismissRequest = { confirm = false; refused = false }, modifier = Modifier.testTag("delete-resource-dialog"),
            title = { Text(if (linked) "资料仍在使用" else "删除资料？") },
            text = {
                if (linked) ReferenceNotice(row.linkedTaskIds, scope.taskTitles)
                else Text("从工作区删除「${row.resource.name}」，保留任务和本机源文件。")
            },
            dismissButton = { if (!linked) TextButton(onClick = { confirm = false }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    refused = false
                    if (!linked) actions.run {
                        try {
                            client.delete(row)
                        } catch (e: SyncProblem) {
                            if (e.code == "RESOURCE_IN_USE") refused = true
                            throw e
                        }
                        withContext(Dispatchers.Main.immediate) { deleted() }
                    }
                }) { Text(if (linked) "知道了" else "确认删除") }
            })
    }
}

@Composable
internal fun TaskResources(sources: LocalDataSources, workspace: String, task: String, open: (String) -> Unit) {
    val client = LocalResourceClient.current ?: return
    val scope = authorizedScopes(sources)[workspace] ?: return
    if (task !in scope.taskTitles) return
    val actions = rememberResourceActions()
    val active = scope.writable
    var picking by remember(task) { mutableStateOf(false) }
    val rows = scope.records.values
    Column(Modifier.fillMaxWidth().testTag("task-account-resources")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("关联资料", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (active) TextButton(onClick = { picking = !picking }) { Text(if (picking) "收起" else "关联已有资料") }
        }
        for (row in rows) {
            val linked = task in row.linkedTaskIds
            if (!linked && !picking) continue
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { open(row.resource.id) }, modifier = Modifier.weight(1f)) {
                    Text(row.resource.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (active) TextButton(enabled = !actions.busy, onClick = {
                    actions.run { client.link(row, task, !linked) }
                }) { Text(if (linked) "解除关联" else "关联") }
            }
        }
        if (picking && rows.isEmpty()) Text("当前工作区暂无可关联的资料。")
        actions.message?.let { Text(it) }
    }
}
