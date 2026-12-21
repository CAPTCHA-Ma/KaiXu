package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.sources.Heading
import com.kaixu.desktop.presentation.ui.sources.Note
import com.kaixu.desktop.presentation.viewmodel.sources.FeedSourcePicker
import com.kaixu.desktop.presentation.viewmodel.sources.LocalSourceModel
import com.kaixu.desktop.sync.Course
import com.kaixu.desktop.sync.Group
import com.kaixu.desktop.sync.Source
import com.kaixu.desktop.sync.SourceRepository
import com.kaixu.desktop.sync.SourceType
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import kotlinx.coroutines.CancellationException

/**
 * 独立包裹壳，供仅测试绑定区的场景复用；正常界面已直接内嵌于 [WorkspaceFeedScreen]。
 */
@Composable
internal fun FeedBindings(
    workspace: Workspace,
    state: WorkspaceFeedState,
    feed: WorkspaceFeed,
    feeds: WorkspaceFeeds,
    repository: SourceRepository?,
    actions: FeedActions,
    onOpenSources: (() -> Unit)?,
    back: () -> Unit,
) {
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WorkspaceBackPill("← 来源动态", back, Modifier.testTag("feed-bindings-back"), enabled = !actions.busy)
                Heading("来源设置 · ${workspace.name}", Modifier.weight(1f))
                if (onOpenSources != null) DesktopPillButton("绑定账号", onOpenSources, enabled = !actions.busy)
            }
            actions.error?.let { WorkspaceAlertBanner(it) }
            FeedBindingsSection(
                workspace = workspace,
                state = state,
                feed = feed,
                feeds = feeds,
                repository = repository,
                actions = actions,
                onOpenSources = onOpenSources,
                showHeader = false,
            )
        }
        WorkspaceVerticalScrollbar(scroll, Modifier.align(Alignment.CenterEnd))
    }
}

/**
 * 内嵌于「来源动态」统一界面的来源设置模块：
 * 顶部展示当前工作区已绑定的课程/群聊（支持一键暂停/恢复与解除），
 * 下方直接内联提供 Canvas 课程勾选与微信群聊/成员绑定，无需跳转独立页面。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FeedBindingsSection(
    workspace: Workspace,
    state: WorkspaceFeedState,
    feed: WorkspaceFeed,
    feeds: WorkspaceFeeds,
    repository: SourceRepository?,
    actions: FeedActions,
    onOpenSources: (() -> Unit)?,
    showHeader: Boolean = true,
) {
    val palette = currentKaiXuPalette
    val active = workspace.status == WorkspaceStatus.ACTIVE
    val id = workspace.id
    // 仅有已下线 QQ 绑定时默认不自动发起发现请求，避免误触发网络或桥接访问。
    var discover by remember(id) { mutableStateOf(feed.bindings.isEmpty() || feed.bindings.any { !it.type.retired }) }
    var removing by remember(id) { mutableStateOf<String?>(null) }
    var notice by remember(id) { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("feed-bindings-section"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showHeader) {
            WorkspaceSectionHeader(
                title = "来源设置",
                badge = feed.bindings.size.takeIf { it > 0 }?.toString(),
                trailing = if (onOpenSources != null) {
                    {
                        DesktopPillButton(
                            text = "绑定账号",
                            onClick = onOpenSources,
                            tone = DesktopPillTone.GHOST,
                            enabled = !actions.busy,
                            padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("feed-open-account-bindings"),
                        )
                    }
                } else null,
            )
        }

        // 1. 已绑定来源列表
        if (feed.bindings.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                for (binding in feed.bindings) key(binding.bindingId) {
                    BoundSourceRow(
                        binding = binding,
                        active = active,
                        canRemoveCanvas = repository == null,
                        removing = removing == binding.bindingId,
                        busy = actions.busy,
                        onToggle = {
                            actions.run { feeds.save(id, binding.copy(enabled = !binding.enabled)) }
                        },
                        onRequestRemove = { removing = binding.bindingId },
                        onCancelRemove = { removing = null },
                        onConfirmRemove = {
                            actions.run {
                                feeds.remove(id, binding.bindingId)
                                removing = null
                                notice = null
                            }
                        },
                    )
                }
            }
        } else {
            DesktopSubSurface(Modifier.fillMaxWidth(), backgroundColor = DesktopSurfaceTokens.SubCardBg, cornerRadius = 10.dp) {
                Text(
                    text = if (active) "当前工作区尚未绑定来源，可在下方勾选 Canvas 课程或绑定微信群。" else "工作区已归档，暂无绑定来源。",
                    fontSize = 12.sp,
                    color = palette.muted,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        // 2. 内联添加/调整绑定选择器
        if (active && !discover) {
            DesktopPillButton(
                text = "添加新来源",
                onClick = { discover = true },
                tone = DesktopPillTone.SOFT,
                padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            )
        } else if (active && repository != null) {
            key(id, repository) {
                InlineSourcePickerCard(
                    workspaceId = id,
                    repository = repository,
                    feed = feed,
                    feeds = feeds,
                    aiEnabled = state.aiEnabled,
                    actions = actions,
                    notice = notice,
                    onNotice = { notice = it },
                    onOpenSources = onOpenSources,
                )
            }
        } else if (active) {
            DesktopSubSurface(Modifier.fillMaxWidth(), backgroundColor = DesktopSurfaceTokens.SubCardBg, cornerRadius = 10.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("登录后可绑定 Canvas 课程或微信群。", fontSize = 12.sp, color = palette.muted, modifier = Modifier.weight(1f))
                    if (onOpenSources != null) {
                        DesktopPillButton(
                            text = "前往设置",
                            onClick = onOpenSources,
                            tone = DesktopPillTone.SOFT,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BoundSourceRow(
    binding: FeedBinding,
    active: Boolean,
    canRemoveCanvas: Boolean,
    removing: Boolean,
    busy: Boolean,
    onToggle: () -> Unit,
    onRequestRemove: () -> Unit,
    onCancelRemove: () -> Unit,
    onConfirmRemove: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val target = binding.bindingId
    val accent = when {
        binding.type.retired -> palette.muted
        binding.type == SourceType.WECHAT -> palette.sessionAccent
        else -> palette.primary
    }
    val tint = when {
        binding.type.retired -> DesktopSurfaceTokens.PillTrackBg
        binding.type == SourceType.WECHAT -> palette.sessionTint
        else -> palette.primarySoft
    }

    DesktopSubSurface(
        modifier = Modifier.fillMaxWidth(),
        backgroundColor = if (binding.enabled && !binding.type.retired) Color.White else DesktopSurfaceTokens.SubCardBg,
        borderColor = if (removing) palette.liveAccent.copy(alpha = .35f) else DesktopSurfaceTokens.SubCardBorder,
        cornerRadius = 10.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(tint)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = binding.type.label,
                        color = accent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = binding.name,
                        color = if (binding.enabled) palette.ink else palette.muted,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val detail = when {
                        binding.type.retired -> "QQ 来源已下线，历史绑定仅供查看。"
                        !binding.enabled -> "已暂停接收"
                        binding.type == SourceType.CANVAS -> "Canvas 课程"
                        binding.allMembers -> "全群成员"
                        else -> "已选 ${binding.members.size} 位成员"
                    }
                    Text(
                        text = binding.status ?: detail,
                        color = if (binding.status != null) palette.liveAccent else palette.muted,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (active && !binding.type.retired && !removing) {
                    DesktopPillButton(
                        text = if (binding.enabled) "暂停" else "启用",
                        onClick = onToggle,
                        modifier = Modifier.testTag("feed-toggle-$target"),
                        tone = if (binding.enabled) DesktopPillTone.SECONDARY else DesktopPillTone.SOFT,
                        enabled = !busy,
                        padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                    )
                    if (binding.type != SourceType.CANVAS || canRemoveCanvas) {
                        DesktopPillButton(
                            text = "解除",
                            onClick = onRequestRemove,
                            modifier = Modifier.testTag("feed-remove-$target"),
                            tone = DesktopPillTone.GHOST,
                            enabled = !busy,
                            padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            if (active && !binding.type.retired && removing) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                ) {
                    Text("确认解除此来源绑定？", fontSize = 11.5.sp, color = palette.liveAccent, modifier = Modifier.weight(1f))
                    DesktopPillButton(
                        text = "取消",
                        onClick = onCancelRemove,
                        tone = DesktopPillTone.SECONDARY,
                        enabled = !busy,
                        padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                    )
                    DesktopPillButton(
                        text = "确认解除",
                        onClick = onConfirmRemove,
                        modifier = Modifier.testTag("feed-remove-confirm"),
                        tone = DesktopPillTone.DANGER,
                        enabled = !busy,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineSourcePickerCard(
    workspaceId: String,
    repository: SourceRepository,
    feed: WorkspaceFeed,
    feeds: WorkspaceFeeds,
    aiEnabled: Boolean,
    actions: FeedActions,
    notice: String?,
    onNotice: (String?) -> Unit,
    onOpenSources: (() -> Unit)?,
) {
    val palette = currentKaiXuPalette
    val picker = remember(repository) { FeedSourcePicker(repository) }
    var sources by remember(repository) { mutableStateOf<List<Source>?>(null) }
    var retry by remember(repository) { mutableIntStateOf(0) }
    var failed by remember(repository) { mutableStateOf(false) }
    var type by remember(repository) { mutableStateOf<SourceType?>(null) }
    var account by remember(repository) { mutableStateOf<String?>(null) }

    LaunchedEffect(repository, retry) {
        failed = false
        try {
            sources = picker.connected()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }

    val connected = sources.orEmpty()
    val current = type ?: connected.firstOrNull()?.config?.type ?: SourceType.CANVAS
    val accounts = connected.filter { it.config.type == current }
    val source = accounts.find { it.id == account } ?: accounts.firstOrNull()

    DesktopSubSurface(
        modifier = Modifier.fillMaxWidth(),
        backgroundColor = DesktopSurfaceTokens.SubCardBg,
        cornerRadius = 12.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("选择订阅内容", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = palette.ink)
                WorkspaceSegmentedTrack(
                    options = listOf(
                        WorkspaceSegmentOption(SourceType.CANVAS, SourceType.CANVAS.label, tag = "feed-type-CANVAS"),
                        WorkspaceSegmentOption(SourceType.WECHAT, SourceType.WECHAT.label, tag = "feed-type-WECHAT"),
                    ),
                    selected = current,
                    onSelect = { choice ->
                        type = choice
                        account = null
                        onNotice(null)
                    },
                    enabled = !actions.busy,
                    compact = true,
                )
            }

            if (accounts.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    accounts.forEach { row ->
                        WorkspaceFilterChipPill(
                            label = row.config.canvasUrl ?: row.config.account,
                            selected = row == source,
                            onClick = { account = row.id; onNotice(null) },
                            modifier = Modifier.testTag("feed-source-${row.id}"),
                            enabled = !actions.busy,
                        )
                    }
                }
            }

            when {
                failed || picker.offline -> {
                    WorkspaceAlertBanner("暂时无法连接来源，请检查网络。", "重试", { retry++ })
                }
                sources == null -> {
                    Text("正在读取已绑定账号…", fontSize = 12.sp, color = palette.muted)
                }
                source == null -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "尚未绑定${current.label}账号，请先在设置中完成绑定。",
                            fontSize = 12.sp,
                            color = palette.muted,
                            lineHeight = 18.sp,
                        )
                        if (onOpenSources != null) {
                            DesktopPillButton(
                                text = "前往设置绑定${current.label}",
                                onClick = onOpenSources,
                                tone = DesktopPillTone.SOFT,
                                enabled = !actions.busy,
                                padding = PaddingValues(horizontal = 12.dp, vertical = 5.5.dp),
                            )
                        }
                    }
                }
                else -> key(source.id) {
                    val bound = feed.bindings.filter { it.sourceId == source.id }
                    if (current == SourceType.CANVAS) {
                        CoursesPicker(repository, source, bound, actions.busy) { selected ->
                            actions.run {
                                feeds.setCourses(workspaceId, source.id, selected)
                                onNotice("已保存 · ${selected.size} 门课程")
                            }
                        }
                    } else {
                        WeChatGroupsPicker(repository, source, bound, actions.busy, aiEnabled) { binding ->
                            actions.run {
                                feeds.save(workspaceId, binding)
                                onNotice("已保存 · ${binding.name}")
                            }
                        }
                    }
                }
            }

            if (actions.error == null) {
                notice?.let { msg ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(Modifier.size(5.dp).background(palette.sessionAccent, CircleShape))
                        Text(msg, fontSize = 12.sp, color = palette.sessionAccent, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun CoursesPicker(
    repo: SourceRepository,
    source: Source,
    bound: List<FeedBinding>,
    busy: Boolean,
    save: (List<Course>) -> Unit,
) {
    val palette = currentKaiXuPalette
    var courses by remember { mutableStateOf<List<Course>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    val existing = bound.map { it.targetId }.toSet()
    var chosen by remember(existing) { mutableStateOf(existing) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(retry) {
        failed = false
        try {
            courses = repo.courses(source)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }

    if (failed) {
        WorkspaceAlertBanner("无法读取课程，请检查 Canvas 令牌和网络。", "重试", { retry++ })
        return
    }
    val rows = courses ?: run {
        Text("正在读取 Canvas 课程列表…", fontSize = 12.sp, color = palette.muted)
        return
    }
    val all = (rows + bound.map { Course(it.targetId, it.name) }).distinctBy { it.id }
    val visible = all.filter { it.name.contains(query.trim(), true) || it.id.contains(query.trim()) }

    WorkspaceSearchField(
        value = query,
        onValueChange = { query = it },
        placeholder = "搜索课程名称或编号",
        testTag = "course-query",
        modifier = Modifier.fillMaxWidth(),
        enabled = !busy,
    )

    if (visible.isEmpty()) {
        Text(
            text = if (all.isEmpty()) "当前 Canvas 账号暂无课程。" else "没有匹配的课程。",
            fontSize = 12.sp,
            color = palette.muted,
        )
    } else {
        DesktopSubSurface(
            modifier = Modifier.fillMaxWidth(),
            backgroundColor = Color.White,
            borderColor = DesktopSurfaceTokens.HairlineDivider,
            cornerRadius = 10.dp,
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 210.dp).padding(vertical = 4.dp),
            ) {
                items(visible, key = { it.id }) { course ->
                    val selected = course.id in chosen
                    val canToggle = !busy && (selected || chosen.size < 20)
                    val interaction = remember { MutableInteractionSource() }
                    val hovered by interaction.collectIsHoveredAsState()
                    val rowBg by animateColorAsState(
                        targetValue = when {
                            selected -> palette.primarySoft.copy(alpha = .55f)
                            hovered && canToggle -> DesktopSurfaceTokens.SubCardBg
                            else -> Color.Transparent
                        },
                        animationSpec = DesktopSurfaceTokens.colorTween(120),
                        label = "course-row-bg",
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(rowBg)
                            .clickable(enabled = canToggle, interactionSource = interaction, indication = null) {
                                chosen = if (selected) chosen - course.id else chosen + course.id
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        DesktopCheckbox(
                            checked = selected,
                            onCheckedChange = { chosen = if (selected) chosen - course.id else chosen + course.id },
                            modifier = Modifier.testTag("feed-course-${course.id}"),
                            enabled = canToggle,
                            size = 16.dp,
                        )
                        Text(
                            text = course.name,
                            color = palette.ink,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = "已选 ${chosen.size} / 20 门课程",
            fontSize = 11.5.sp,
            color = palette.muted,
        )
        DesktopPillButton(
            text = "保存课程",
            onClick = { save(all.filter { it.id in chosen }) },
            modifier = Modifier.testTag("feed-courses-save"),
            tone = DesktopPillTone.PRIMARY,
            enabled = !busy && chosen != existing,
            padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun WeChatGroupsPicker(
    repo: SourceRepository,
    source: Source,
    bound: List<FeedBinding>,
    busy: Boolean,
    ai: Boolean,
    save: (FeedBinding) -> Unit,
) {
    val palette = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    val chat = remember(repo) { LocalSourceModel(scope, repo, { emptySet() }) { _, _ -> } }
    val view by chat.state.collectAsStateWithLifecycle()

    DisposableEffect(chat) {
        chat.open(source)
        onDispose { chat.close() }
    }

    val idle = !busy && !view.busy
    val group = view.group
    val previous = bound.find { it.targetId == group?.id }
    var all by remember(group?.id, previous?.allMembers) { mutableStateOf(previous?.allMembers == true) }

    // 精简本机桥接状态条
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(6.dp)
                .background(if (view.ready) palette.sessionAccent else palette.subtle, CircleShape),
        )
        Text(
            text = when {
                view.busy && !view.ready -> "正在读取本机微信群列表…"
                view.ready -> "已连接本机授权的微信导出"
                else -> "本机微信桥接未就绪"
            },
            fontSize = 11.5.sp,
            color = palette.muted,
            modifier = Modifier.weight(1f),
        )
        if (view.busy) {
            DesktopPillButton("取消", chat::cancel, tone = DesktopPillTone.GHOST, padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp))
        } else {
            DesktopPillButton(
                text = "刷新本机状态",
                onClick = { chat.open(source) },
                tone = DesktopPillTone.GHOST,
                enabled = idle,
                padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }

    view.notice?.let { Note(it, warning = true) }

    if (!view.ready) return

    // 群聊搜索
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        WorkspaceSearchField(
            value = view.groupQuery,
            onValueChange = chat::groupQuery,
            placeholder = "搜索微信群名称或 ID",
            testTag = "group-query",
            modifier = Modifier.weight(1f),
            enabled = !busy,
        )
        DesktopPillButton(
            text = "搜索",
            onClick = chat::searchGroups,
            tone = DesktopPillTone.SECONDARY,
            enabled = idle,
            padding = PaddingValues(horizontal = 10.dp, vertical = 5.5.dp),
        )
    }

    val groups = view.groups ?: return
    if (groups.items.isEmpty()) {
        Text(
            text = when {
                groups.next != null -> "本页没有匹配的群，可加载更多。"
                view.groupQuery.isNotBlank() -> "没有匹配的群聊。"
                else -> "暂无已授权的群聊。"
            },
            fontSize = 12.sp,
            color = palette.muted,
        )
    } else {
        DesktopSubSurface(
            modifier = Modifier.fillMaxWidth(),
            backgroundColor = Color.White,
            borderColor = DesktopSurfaceTokens.HairlineDivider,
            cornerRadius = 10.dp,
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 136.dp).padding(4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(groups.items, key = { it.id }) { item ->
                    WeChatGroupSelectItem(
                        group = item,
                        selected = item == view.group,
                        isBound = bound.any { it.targetId == item.id },
                        enabled = !busy,
                        onClick = {
                            chat.choose(item, bound.find { it.targetId == item.id }?.members.orEmpty())
                        },
                    )
                }
            }
        }
    }
    if (groups.next != null) {
        DesktopPillButton("加载更多群", chat::moreGroups, tone = DesktopPillTone.GHOST, enabled = idle,
            padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp))
    }

    if (group == null) return

    DesktopHairlineDivider()

    // 已选群的成员配置
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${group.name} · 成员范围",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DesktopCheckbox(
                    checked = all,
                    onCheckedChange = { all = it },
                    modifier = Modifier.testTag("feed-all"),
                    enabled = !busy,
                    size = 16.dp,
                )
                Text("关注全群", fontSize = 12.sp, color = palette.ink)
            }
        }

        if (!all) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                WorkspaceSearchField(
                    value = view.query,
                    onValueChange = { chat.query(it.take(256)) },
                    placeholder = "搜索昵称、名片或备注",
                    testTag = "member-query",
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                )
                DesktopPillButton(
                    text = "搜索",
                    onClick = { chat.search() },
                    tone = DesktopPillTone.SECONDARY,
                    enabled = idle,
                    padding = PaddingValues(horizontal = 10.dp, vertical = 5.5.dp),
                )
            }

            val members = view.members
            if (members != null) {
                if (members.items.isEmpty()) {
                    Text("没有匹配的成员。", fontSize = 12.sp, color = palette.muted)
                } else {
                    DesktopSubSurface(
                        modifier = Modifier.fillMaxWidth(),
                        backgroundColor = Color.White,
                        borderColor = DesktopSurfaceTokens.HairlineDivider,
                        cornerRadius = 10.dp,
                    ) {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 164.dp).padding(vertical = 4.dp),
                        ) {
                            items(members.items, key = { it.id }) { member ->
                                val checked = member.id in view.selected
                                val canCheck = !busy && (checked || view.selected.size < 200)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = canCheck) { chat.member(member.id) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    DesktopCheckbox(
                                        checked = checked,
                                        onCheckedChange = { chat.member(member.id) },
                                        modifier = Modifier.testTag("member-${member.id}"),
                                        enabled = canCheck,
                                        size = 16.dp,
                                    )
                                    Text(
                                        text = listOf(member.nickname.ifBlank { member.id }, member.card, member.remark, member.role)
                                            .filter(String::isNotBlank).distinct().joinToString(" · "),
                                        color = palette.ink,
                                        fontSize = 12.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                if (members.next != null) {
                    DesktopPillButton("更多成员", { chat.search(true) }, tone = DesktopPillTone.GHOST, enabled = idle,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp))
                }
            }
        }

        if (ai) {
            Text(
                text = if (all) "全群新消息的文本、时间和文件名将发送至已配置的 AI 服务。"
                else "AI 将自动提取所选成员的新消息，附件只发送文件名。",
                fontSize = 11.5.sp,
                color = palette.muted,
                lineHeight = 17.sp,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (all) "将关注全群（含新成员）" else "已选 ${view.selected.size} / 200 人",
                fontSize = 11.5.sp,
                color = palette.muted,
            )
            DesktopPillButton(
                text = if (previous == null) "绑定此群" else "更新绑定",
                onClick = {
                    save(
                        FeedBinding(
                            sourceId = source.id,
                            type = SourceType.WECHAT,
                            targetId = group.id,
                            name = group.name,
                            bindingId = previous?.bindingId.orEmpty(),
                            enabled = previous?.enabled ?: true,
                            members = if (all) emptySet() else view.selected,
                            allMembers = all,
                            ai = !all,
                        ),
                    )
                },
                modifier = Modifier.testTag("chat-bind"),
                tone = DesktopPillTone.PRIMARY,
                enabled = !busy && view.ready && !view.busy && (all || view.selected.isNotEmpty()),
                padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun WeChatGroupSelectItem(
    group: Group,
    selected: Boolean,
    isBound: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = when {
            selected -> palette.primarySoft
            hovered && enabled -> DesktopSurfaceTokens.SubCardBg
            else -> Color.Transparent
        },
        animationSpec = DesktopSurfaceTokens.colorTween(120),
        label = "wechat-group-bg",
    )
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .then(if (selected) Modifier.border(1.dp, palette.primaryBorder, shape) else Modifier)
            .desktopInteractive(interaction, enabled = enabled, role = Role.Button, pressScale = .99f, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = group.name,
            style = TextStyle(fontSize = 12.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = if (selected) palette.primary else palette.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isBound) {
            DesktopStatusBadge(
                text = "已绑定",
                backgroundColor = palette.sessionTint,
                contentColor = palette.sessionAccent,
            )
        }
    }
}
