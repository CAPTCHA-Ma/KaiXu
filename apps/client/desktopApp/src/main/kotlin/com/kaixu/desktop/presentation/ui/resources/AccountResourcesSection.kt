package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Account resources never resolve server attachments through the desktop local file library. */
@Composable
internal fun AccountResourcesSection(space: Workspace, sources: LocalDataSources, summary: Boolean, refreshSignal: Int, openAll: () -> Unit) {
    val scope = rememberCoroutineScope()
    var deleting by remember(space.id) { mutableStateOf<Resource?>(null) }
    var failed by remember(space.id) { mutableStateOf(false) }
    val revision by requireNotNull(sources.sync).changes.collectAsState()
    var rows by remember(space.id) { mutableStateOf(emptyList<Resource>()) }
    var editing by remember(space.id) { mutableStateOf<Resource?>(null) }
    var creating by remember(space.id) { mutableStateOf(false) }
    var error by remember(space.id) { mutableStateOf(false) }
    var reload by remember(space.id) { mutableStateOf(0) }
    val writable = space.status == WorkspaceStatus.ACTIVE
    LaunchedEffect(space.id, revision, refreshSignal, reload) {
        try {
            rows = sources.resources.listResourcesByWorkspace(space.id)
            error = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            rows = emptyList()
            error = true
        }
    }
    val content = if (summary) Modifier else Modifier.verticalScroll(rememberScrollState())
    Column(content.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            Text("账号资料 · ${rows.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (summary) TextButton(onClick = openAll) { Text("全部资料") }
            else if (writable && editing == null && !creating) TextButton(onClick = { creating = true }) { Text("新增链接或文本") }
        }
        Text("同步后对有权访问该工作区的成员可见", style = MaterialTheme.typography.bodySmall)
        if (writable && (creating || editing != null)) {
            ResourceInlineEditor(space, sources, editing, onCancel = {
                creating = false
                editing = null
            }, onSaved = {
                creating = false
                editing = null
                reload++
            })
        }
        if (error) TextButton(onClick = { reload++ }) { Text("读取失败，重试") }
        for (row in if (summary) rows.take(3) else rows) {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.name, style = MaterialTheme.typography.titleSmall)
                    row.description?.let { Text(it) }
                    Text(row.url ?: row.textContent ?: "服务端附件 · 仅显示资料信息",
                        maxLines = if (summary) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
                    if (!summary && writable && editing == null && !creating && row.kind != ResourceKind.FILE) {
                        Row {
                            TextButton(onClick = { editing = row }) { Text("编辑") }
                            TextButton(onClick = { deleting = row }) { Text("删除") }
                        }
                    }
                }
            }
        }
    }
    if (writable) deleting?.let { row ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("删除资料？") },
            text = { Text("将从工作区删除「${row.name}」及其引用，保留任务。") },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        try {
                            sources.resources.deleteResource(row.id, row.localRevision)
                            reload++
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            failed = true
                        }
                    }
                }) { Text("删除") }
            })
    }
    if (failed) AlertDialog(onDismissRequest = { failed = false }, title = { Text("删除失败，请刷新后核对资料") },
        confirmButton = { TextButton(onClick = { failed = false; reload++ }) { Text("刷新") } })

}
