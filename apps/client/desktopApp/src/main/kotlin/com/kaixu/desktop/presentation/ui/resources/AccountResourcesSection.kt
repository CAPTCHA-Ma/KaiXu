package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceAlertBanner
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSectionEmptyHint
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSlimLoadingBar
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.sync.*
import com.kaixu.desktop.presentation.components.DesktopModalDialog
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.sync.*
import com.kaixu.desktop.presentation.ui.records.RecordEditButton
import com.kaixu.desktop.presentation.ui.records.RecordLinkedResourcesSection
import com.kaixu.desktop.presentation.ui.records.asLinkedResource
import com.kaixu.desktop.presentation.ui.records.RecordSectionTitle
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
internal fun authorizedScopes(sources: LocalDataSources, signal: Int = 0): Map<String, ResourceScope> =
    checkedScopes(sources, signal).orEmpty()

@Composable
private fun checkedScopes(sources: LocalDataSources, signal: Int): Map<String, ResourceScope>? {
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
    return if (checked) scopes else null
}

@Composable
internal fun AccountResourcesSection(
    space: Workspace, sources: LocalDataSources, summary: Boolean, refreshSignal: Int,
    openAll: () -> Unit, open: (String) -> Unit,
    creating: Boolean, setCreating: (Boolean) -> Unit,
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
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<ResourceKind?>(null) }
    val records = remember(scope, cached, personal) {
        scope?.records?.values?.map { it.resource }?.sortedByDescending { it.updatedAt }
            ?: if (personal) cached else emptyList()
    }
    val shown = remember(records, summary, filter, query) { visibleResources(records, summary, filter, query) }
    var pending by remember { mutableStateOf<Upload?>(null) }
    fun upload(attempt: Upload) = actions.run {
        pending = attempt
        requireNotNull(client).upload(space.id, attempt)
        pending = null
        open(attempt.id)
    }
    val content = if (summary) Modifier else Modifier.verticalScroll(rememberScrollState())
    Column(content.fillMaxWidth().testTag("workspace-resources"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ResourceListHeader(records.size, summary, active || draft, creating, setCreating, openAll,
            enabled = !actions.busy, refresh = { reload++ })
        if (scope == null && !draft) WorkspaceAlertBanner(
            message = if (personal) "仅显示私人缓存的资料信息。联网后可查看内容和附件。" else "请联网确认访问权限后查看共享资料。",
            isError = false, modifier = Modifier.testTag("resources-offline"),
        )
        if (!summary) {
            if (active || draft) {
                AnimatedVisibility(
                    visible = creating,
                    enter = fadeIn(tween(150)) + expandVertically(tween(165)),
                    exit = fadeOut(tween(115)) + shrinkVertically(tween(130)),
                ) {
                    ResourceInlineEditor(scope?.workspace ?: space, sources, null, onCancel = { setCreating(false) }) {
                        setCreating(false)
                        reload++
                    }
                }
            }
            if (active) {
                ResourceImportBar(!actions.busy, upload = true) { files ->
                    if (files.size == 1) upload(Upload(files.single()))
                    else if (files.isNotEmpty()) actions.message = "请每次选择一个文件。"
                }
                pending?.let { attempt ->
                    if (!actions.busy) DesktopPillButton("重试本次上传", { upload(attempt) }, tone = DesktopPillTone.SOFT)
                }
            }
            ResourceFilters(query, filter, { query = it }, { filter = it })
        }
        WorkspaceSlimLoadingBar(visible = actions.busy)
        actions.message?.let { WorkspaceAlertBanner(message = it) }
        if (shown.isEmpty() && (scope != null || draft || records.isNotEmpty())) {
            WorkspaceSectionEmptyHint(if (records.isEmpty()) "暂无资料" else "没有符合条件的资料")
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (resource in shown) key(resource.id) {
                val row = scope?.records?.get(resource.id)
                ResourceListItemCard(
                    resource = resource,
                    tag = "account-resource-${resource.id}",
                    onClick = if (row == null) null else ({ open(resource.id) }),
                    metadata = if (row == null) resource.description else "${row.linkedTaskIds.size} 个关联任务",
                    trailing = if (!summary && scope != null && scope.writable && client != null && row != null) {
                        { DeleteResource(client, scope, row, actions, compact = true) }
                    } else null,
                )
                if (scope != null && row != null && (row.deleteRejected || row.hasUnresolvedLinks)) {
                    WorkspaceAlertBanner(message = referenceMessage(scope, row))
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
                            actions: ResourceActions, deleted: () -> Unit = {}, compact: Boolean = false) {
    var confirm by remember(row.resource.id) { mutableStateOf(false) }
    var refused by remember(row.resource.id) { mutableStateOf(false) }
    DesktopPillButton(if (compact) "删除" else "删除资料", { confirm = true }, enabled = !actions.busy,
        tone = if (compact) DesktopPillTone.GHOST else DesktopPillTone.DANGER,
        padding = if (compact) PaddingValues(horizontal = 9.dp, vertical = 4.dp) else PaddingValues(horizontal = 14.dp, vertical = 7.dp))
    if (confirm || refused) {
        val linked = refused || row.hasUnresolvedLinks || row.linkedTaskIds.isNotEmpty()
        DesktopModalDialog(
            title = if (linked) "资料仍在使用" else "删除资料？",
            onDismissRequest = { confirm = false; refused = false },
            modifier = Modifier.testTag("delete-resource-dialog"),
            actions = {
                if (!linked) {
                    DesktopPillButton("取消", { confirm = false }, tone = DesktopPillTone.SECONDARY)
                }
                DesktopPillButton(
                    text = if (linked) "知道了" else "确认删除",
                    tone = if (linked) DesktopPillTone.PRIMARY else DesktopPillTone.DANGER,
                    onClick = {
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
                    },
                )
            },
        ) {
            if (linked) ReferenceNotice(row.linkedTaskIds, scope.taskTitles)
            else Text(
                "从工作区删除「${row.resource.name}」，保留任务和本机源文件。",
                color = currentKaiXuPalette.ink,
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

private enum class LinkPanel { CLOSED, PICK, CREATE }

/** 账号任务只使用本轮授权快照，不能将本地草稿当作已确认的关联。 */
@Composable
internal fun AccountTaskResources(
    sources: LocalDataSources,
    workspace: String,
    task: String,
    open: (String) -> Unit,
    inherited: Boolean = false,
    editing: Boolean = false,
    onLinked: ((List<Resource>) -> Unit)? = null,
) = key(sources, workspace, task) {
    val client = LocalResourceClient.current
    val palette = currentKaiXuPalette
    val actions = rememberResourceActions()
    var reload by remember { mutableIntStateOf(0) }
    val scopes = checkedScopes(sources, reload)
    val scope = scopes?.get(workspace)
    val title = if (inherited) "任务资料" else "关联资料"
    Column(Modifier.fillMaxWidth().testTag("task-account-resources"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (client == null || scope == null || task !in scope.taskTitles) {
            SideEffect { onLinked?.invoke(emptyList()) }
            RecordSectionTitle(title, trailing = {
                if (client != null && scopes != null) RecordEditButton("刷新", "task-links-retry", true) { reload++ }
            })
            val hint = when {
                client == null -> "联网登录后可查看任务资料。"
                scopes == null -> "正在核对资料权限…"
                scope == null -> "暂时无法确认工作区权限，请检查网络后刷新。"
                else -> "任务同步完成后可查看关联资料。"
            }
            Text(hint, color = palette.muted, fontSize = 12.sp)
            return@Column
        }
        val writable = scope.writable && !inherited
        var panel by remember(client, writable) { mutableStateOf(LinkPanel.CLOSED) }
        val records = scope.records
        val (linked, available) = records.values.sortedByDescending { it.resource.updatedAt }
            .partition { task in it.linkedTaskIds }
        SideEffect { onLinked?.invoke(linked.map { it.resource }) }
        fun cards(rows: List<ConfirmedResource>) = rows.map { it.resource.asLinkedResource() }
        val toggle: (@Composable (String) -> Unit)? = if (!writable) null else { id ->
            val row = records.getValue(id)
            val attached = task in row.linkedTaskIds
            RecordEditButton(if (attached) "解除关联" else "关联", "task-link-$id", !actions.busy) {
                actions.run { client.link(row, task, !attached) }
            }
        }
        if (editing && writable) Text("资料关联单独保存，取消任务编辑不会撤销关联。", color = palette.muted, fontSize = 12.sp)
        RecordLinkedResourcesSection(
            cards(linked), if (inherited) palette.sessionAccent else palette.primary, open, "task-resources",
            title = title, emptyHint = if (inherited) "所属任务暂未关联资料。" else "暂未关联资料。",
            controls = {
                if (writable) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (panel == LinkPanel.CLOSED) {
                        RecordEditButton("关联已有资料", "task-links-pick", !actions.busy) { panel = LinkPanel.PICK }
                        RecordEditButton("新建资料", "task-links-create", !actions.busy) { panel = LinkPanel.CREATE }
                    } else if (panel == LinkPanel.PICK) {
                        RecordEditButton("收起", "task-links-close", !actions.busy) { panel = LinkPanel.CLOSED }
                    }
                }
            },
            itemAction = toggle,
        )
        actions.message?.let { WorkspaceAlertBanner(message = it) }
        when (panel) {
            LinkPanel.CLOSED -> Unit
            LinkPanel.PICK -> RecordLinkedResourcesSection(
                cards(available), palette.primary, open, "task-available", title = "工作区资料",
                emptyHint = "没有其他可关联的资料。", itemAction = toggle,
            )
            LinkPanel.CREATE -> ResourceInlineEditor(scope.workspace, sources, null, onCancel = { panel = LinkPanel.CLOSED }) { saved ->
                panel = LinkPanel.CLOSED
                actions.run {
                    try {
                        val row = requireNotNull(client.sync.resourceScopes.value[workspace]?.records?.get(saved.id))
                        client.link(row, task, true)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        actions.message = "资料已保存到工作区。关联结果未确认，请刷新后查看或从已有资料中关联。"
                    }
                }
            }
        }
    }
}
