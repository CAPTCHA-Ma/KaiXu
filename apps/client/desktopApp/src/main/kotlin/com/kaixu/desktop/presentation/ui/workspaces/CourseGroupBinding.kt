package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.sources.LocalGroupPicker
import com.kaixu.desktop.presentation.ui.sources.Note
import com.kaixu.desktop.presentation.viewmodel.sources.FeedSourcePicker
import com.kaixu.desktop.presentation.viewmodel.sources.LocalSourceModel
import com.kaixu.desktop.sync.Source
import com.kaixu.desktop.sync.SourceRepository
import com.kaixu.desktop.sync.SourceType
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import kotlinx.coroutines.CancellationException

@Composable
internal fun FeedBindings(
    workspace: Workspace, state: WorkspaceFeedState, feed: WorkspaceFeed, feeds: WorkspaceFeeds,
    repository: SourceRepository?, actions: FeedActions, onOpenSources: (() -> Unit)?, back: () -> Unit,
) {
    var editing by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }
    val bound = feed.bindings.find { it.bindingId == editing }
    val active = workspace.status == WorkspaceStatus.ACTIVE
    val id = workspace.id
    val editor = active && (editing == "" || bound != null && !bound.type.retired)
    val scroll = key(editor) { rememberScrollState() }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(20.dp), Arrangement.spacedBy(14.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            WorkspaceBackPill(if (editor) "← 返回绑定管理" else "← 返回来源动态", {
                if (editor) { editing = null; actions.error = null } else back()
            }, Modifier.testTag("feed-bindings-back"), enabled = !actions.busy)
            Text(workspace.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = currentKaiXuPalette.ink)
            Spacer(Modifier.weight(1f))
            if (!editor && active) DesktopPillButton("添加来源", { editing = ""; removing = null },
                Modifier.testTag("feed-add"), DesktopPillTone.PRIMARY, enabled = !actions.busy)
            if (onOpenSources != null) DesktopPillButton("前往来源管理", onOpenSources, enabled = !actions.busy)
        }
        Note("仅本机可见 · 不会自动同步给其他成员")
        actions.error?.let { WorkspaceAlertBanner(it) }
        if (editor) {
            if (repository == null) {
                WorkspaceSectionEmptyHint("请登录账号并连接服务，再选择已授权的微信群或 Canvas 课程。")
            } else DesktopSubSurface(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CourseGroupDialog(bound, feed.bindings, state.aiEnabled, repository, actions.busy) { binding ->
                        actions.run {
                            feeds.save(id, binding)
                            editing = null
                        }
                    }
                }
            }
            return@Column
        }
        WorkspaceSectionHeader("已绑定来源", feed.bindings.size.toString())
        if (feed.bindings.isEmpty()) WorkspaceSectionEmptyHint("可以添加多个微信群和多门 Canvas 课程，每条绑定可独立暂停。")
        for (binding in feed.bindings) key(binding.bindingId) {
            val retired = binding.type.retired
            val target = binding.bindingId
            DesktopSubSurface(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), Arrangement.spacedBy(7.dp)) {
                    Text("${binding.type.label} · ${binding.name}", color = currentKaiXuPalette.ink,
                        fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Note(when {
                        retired -> "QQ 来源已下线，历史绑定仅供查看。"
                        binding.type == SourceType.CANVAS -> binding.kinds.joinToString(" · ") { it.label }
                        binding.allMembers -> "全群 · 消息量可能较大 · 不发送至外部 AI"
                        else -> "指定 ${binding.members.size} 人" + if (binding.ai && state.aiEnabled) " · AI 辅助已启用" else ""
                    })
                    if (!retired && active) {
                        binding.status?.let { Note(it) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            if (removing == target) {
                                DesktopPillButton("取消", { removing = null }, enabled = !actions.busy)
                                DesktopPillButton("确认解除本工作区绑定", { actions.run {
                                    feeds.remove(id, target)
                                    removing = null
                                } }, Modifier.testTag("feed-remove-confirm"), DesktopPillTone.DANGER, enabled = !actions.busy)
                            } else {
                                DesktopPillButton(if (binding.enabled) "暂停" else "启用",
                                    { actions.run { feeds.save(id, binding.copy(enabled = !binding.enabled)) } },
                                    Modifier.testTag("feed-toggle-$target"), enabled = !actions.busy)
                                DesktopPillButton("编辑范围", { editing = target }, Modifier.testTag("feed-edit-$target"),
                                    DesktopPillTone.SOFT, enabled = !actions.busy)
                                DesktopPillButton("解除绑定", { removing = target }, Modifier.testTag("feed-remove-$target"),
                                    DesktopPillTone.GHOST, enabled = !actions.busy)
                            }
                        }
                    }
                }
            }
        }
    }
    WorkspaceVerticalScrollbar(scroll)
}

/** Load authorized sources only after an explicit add/edit. QQ history never starts discovery. */
@Composable
internal fun CourseGroupDialog(
    bound: FeedBinding?, bindings: List<FeedBinding>, aiEnabled: Boolean, repo: SourceRepository,
    busy: Boolean, save: (FeedBinding) -> Unit,
) {
    val picker = remember(repo) { FeedSourcePicker(repo) }
    var sources by remember(picker) { mutableStateOf<List<Source>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(bound?.sourceId) }
    LaunchedEffect(picker, retry) {
        failed = false
        try {
            sources = picker.connected().filter { bound == null || it.id == bound.sourceId && it.config.type == bound.type }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    WorkspaceSectionHeader(if (bound == null) "选择已连接的来源" else "编辑关注范围 · ${bound.name}")
    val connected = sources
    if (failed || connected?.isEmpty() == true) {
        WorkspaceAlertBanner(if (failed) "无法读取来源，请核对网络与登录状态。" else
            "没有可用来源。请先在来源管理连接微信或选择 Canvas 课程。", "重试", { retry++ })
        return
    }
    if (connected == null) {
        Note("正在加载已授权来源…")
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        connected.forEach { source ->
            WorkspaceFilterChipPill("${source.config.type.label} · ${source.config.name}", selected == source.id,
                { selected = source.id }, Modifier.testTag("feed-source-${source.id}"), enabled = !busy)
        }
    }
    if (picker.offline) WorkspaceAlertBanner("当前离线，仅显示上次保存的课程。请联网后再绑定。", "重试", {
        sources = null
        retry++
    })
    val source = connected.find { it.id == selected } ?: return
    key(picker, source) {
        val submit: @Composable (FeedBinding?, Boolean) -> Unit = { proposal, valid ->
            val duplicate = proposal != null && bindings.any {
                it.sourceId == proposal.sourceId && it.targetId == proposal.targetId && it.bindingId != bound?.bindingId
            }
            if (duplicate) Note("本工作区已绑定此来源，请编辑现有绑定。", true)
            DesktopPillButton(if (busy) "保存中…" else "保存绑定", { proposal?.let(save) },
                Modifier.testTag("chat-bind"), DesktopPillTone.PRIMARY,
                enabled = !picker.offline && !busy && !duplicate && proposal != null && valid)
        }
        when (source.config.type) {
            SourceType.CANVAS -> CourseOptions(picker, source, bound, busy, submit)
            SourceType.WECHAT -> GroupOptions(repo, source, bound, busy, aiEnabled, submit)
            else -> Unit
        }
    }
}

@Composable
private fun CourseOptions(
    picker: FeedSourcePicker, source: Source, bound: FeedBinding?, busy: Boolean,
    submit: @Composable (FeedBinding?, Boolean) -> Unit,
) {
    val options = listOf(
        "通知" to setOf(FeedKind.ANNOUNCEMENT),
        "作业 / 测验" to setOf(FeedKind.ASSIGNMENT, FeedKind.QUIZ),
        "独立文件" to setOf(FeedKind.FILE),
    )
    var course by remember { mutableStateOf(bound?.targetId) }
    var kinds by remember { mutableStateOf(bound?.kinds ?: options.flatMap { it.second }.toSet()) }
    var names by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var loading by remember { mutableStateOf(true) }
    var refresh by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(source, refresh) {
        loading = true
        failed = false
        try {
            picker.courseNames(source, refresh > 0) { names = it }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
    Note("仅可绑定来源管理中已选的课程。首次绑定会显示已获取的内容。")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        source.config.range.filter {
            (bound == null || it == bound.targetId) && (!loading || it in names || bound != null)
        }.forEach { id ->
            WorkspaceFilterChipPill(names[id] ?: bound?.name ?: "课程 $id", course == id, { course = id },
                Modifier.testTag("feed-course-$id"), enabled = !busy)
        }
        DesktopPillButton(if (loading) "查询中…" else "刷新课程名称", { refresh++ },
            Modifier.testTag("feed-course-names"), enabled = !picker.offline && !loading && !busy)
    }
    if (failed) Note("暂时无法刷新，已保留已知名称。未找到名称的课程显示编号。", true)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        options.forEach { (label, types) ->
            val checked = kinds.containsAll(types)
            WorkspaceFilterChipPill(label, checked, { kinds = if (checked) kinds - types else kinds + types },
                Modifier.testTag("feed-kind-${types.first()}"), enabled = !busy)
        }
    }
    if (kinds.isEmpty()) Note("请至少选择一种关注类型。", true)
    val proposal = course?.takeIf { it in source.config.range }?.let { id ->
        FeedBinding(source.id, SourceType.CANVAS, id, names[id] ?: bound?.name ?: "课程 $id",
            bound?.bindingId.orEmpty(), bound?.enabled ?: true, kinds = kinds)
    }
    submit(proposal, kinds.isNotEmpty() && !loading)
}

@Composable
private fun GroupOptions(
    repo: SourceRepository, source: Source, bound: FeedBinding?, busy: Boolean, aiEnabled: Boolean,
    submit: @Composable (FeedBinding?, Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val chat = remember(repo) { LocalSourceModel(scope, repo, { emptySet() }) { _, _ -> } }
    val view by chat.state.collectAsState()
    // Seed only the local picker, never the source's server-side import scope or another workspace's list.
    val seed = remember(source, bound) {
        source.copy(config = source.config.copy(range = listOfNotNull(bound?.targetId),
            memberIds = bound?.members.orEmpty().toList()))
    }
    DisposableEffect(chat, seed) {
        chat.open(seed)
        onDispose { chat.close() }
    }
    LaunchedEffect(view.groups, bound) {
        if (bound != null && view.group == null) {
            view.groups?.items?.find { it.id == bound.targetId }?.let(chat::choose)
        }
    }
    val group = view.group
    var all by remember(group) { mutableStateOf(group != null && bound?.targetId == group.id && bound.allMembers) }
    val inImportScope = group != null && source.config.range.singleOrNull() == group.id &&
        view.selected.size in 1..200 && source.config.memberIds.containsAll(view.selected)
    var ai by remember(group, aiEnabled, inImportScope) {
        mutableStateOf(aiEnabled && inImportScope && bound?.targetId == group.id &&
            bound.members == view.selected && bound.ai)
    }
    Note("默认从绑定时起接收新消息。指定成员须选择 1–200 人。")
    LocalGroupPicker(seed, chat, busy, bindingMode = true, showMembers = !all) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WorkspaceFilterChipPill("指定成员", !all, { all = false }, Modifier.testTag("feed-members"), !busy)
            WorkspaceFilterChipPill("全群", all, { all = true; ai = false }, Modifier.testTag("feed-all"), !busy)
        }
        if (all) Note("全群消息量可能很大。仅本机可见，不发送至外部 AI。", true)
    }
    if (!all && group != null && aiEnabled) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(ai, { ai = it }, Modifier.testTag("feed-ai"), enabled = !busy && inImportScope)
            Note(if (inImportScope) "允许将指定成员的合规消息文本、时间和文件名发往设置中的外部 AI 服务，不含附件内容。"
                else "仅已在来源管理授权导入的群与指定成员可启用 AI 辅助。")
        }
    }
    if (bound != null && group != null && group.id != bound.targetId) Note("请选择原群。绑定其他群请使用「添加来源」。", true)
    val proposal = group?.let {
        FeedBinding(source.id, SourceType.WECHAT, it.id, it.name, bound?.bindingId.orEmpty(), bound?.enabled ?: true,
            members = if (all) emptySet() else view.selected, allMembers = all, ai = ai && aiEnabled && inImportScope && !all)
    }
    submit(proposal, view.ready && !view.busy && (bound == null || group?.id == bound.targetId) &&
        (all || view.selected.size in 1..200))
}
