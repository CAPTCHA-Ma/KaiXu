package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.DesktopChromeColors
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordCompactInput
import com.kaixu.desktop.presentation.ui.sources.Note
import com.kaixu.desktop.sync.FeedTransferError
import com.kaixu.desktop.sync.ResourceFileError
import com.kaixu.desktop.sync.SourceRepository
import com.kaixu.desktop.sync.SourceType
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.tasks.TaskUseCases
import kotlinx.coroutines.*

private val FeedSplitThreshold = 680.dp

/**
 * 紧凑定高未读红点徽标：
 * 严格固定为 16dp 高度与圆形/胶囊轮廓，确保嵌入胶囊按钮（如「来源动态」）时绝不会撑大按钮高度。
 */
@Composable
internal fun FeedUnreadBadge(
    workspaceId: String,
    count: Int,
    modifier: Modifier = Modifier,
) {
    if (count <= 0) return
    val palette = currentKaiXuPalette
    val label = if (count > 99) "99+" else count.toString()
    Text(
        text = label,
        color = Color.White,
        style = TextStyle(
            fontSize = 10.sp,
            lineHeight = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum",
        ),
        maxLines = 1,
        modifier = modifier
            .height(16.dp)
            .widthIn(min = 16.dp)
            .clip(CircleShape)
            .background(palette.liveAccent)
            .padding(horizontal = if (label.length == 1) 0.dp else 4.5.dp)
            .wrapContentSize(Alignment.Center, unbounded = true)
            .testTag("feed-unread-$workspaceId")
            .semantics { contentDescription = "来源动态 $count 条未读" },
    )
}

/** The engine has already coalesced these updates. Never include body or attachment previews. */
@Composable
internal fun WorkspaceFeedNotice(feeds: WorkspaceFeeds, onOpen: (String) -> Unit) {
    val state by key(feeds) { feeds.state.collectAsState() }
    val notice = state.notice?.takeIf { it.workspaceId in state.workspaces } ?: return
    val scope = key(feeds, notice) { rememberCoroutineScope() }
    fun dismiss(open: Boolean) {
        val current = feeds.state.value
        if (!scope.isActive || current.notice != notice || notice.workspaceId !in current.workspaces) return
        feeds.dismissNotice(notice.id)
        if (open) onOpen(notice.workspaceId)
    }
    LaunchedEffect(feeds, notice) {
        delay(10_000)
        dismiss(false)
    }
    Box(Modifier.fillMaxSize().padding(18.dp), contentAlignment = Alignment.TopEnd) {
        DesktopPanelSurface(Modifier.widthIn(max = 356.dp).testTag("feed-notice"), fillMaxSize = false) {
            Column(Modifier.clickable { dismiss(true) }.padding(16.dp), Arrangement.spacedBy(7.dp)) {
                Text(
                    notice.workspaceName,
                    color = currentKaiXuPalette.ink,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Note("${notice.sourceLabel} · ${notice.count} 条新动态")
                Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DesktopPillButton("关闭", { dismiss(false) }, tone = DesktopPillTone.GHOST)
                    DesktopPillButton("查看动态", { dismiss(true) }, Modifier.testTag("feed-notice-open"), DesktopPillTone.SOFT)
                }
            }
        }
    }
}

internal class FeedActions(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    fun run(block: suspend () -> Unit) {
        if (!scope.isActive || busy) return
        error = null
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: FeedTransferError) {
                error = e.userMessage
            } catch (e: ResourceFileError) {
                error = e.message?.takeIf { it.isNotBlank() } ?: "操作未完成，请核对来源授权、网络和工作区权限后重试。"
            } catch (_: Exception) {
                error = "操作未完成，请核对来源授权、网络和工作区权限后重试。"
            } finally {
                busy = false
            }
        }
    }
}

private data class Review(val entry: FeedEntry, val event: Boolean = false, val file: FeedAttachment? = null)

/**
 * 统一的「来源动态」一体化工作区页面：
 * 将原分立的「来源动态」「来源设置」「更新与回溯」三个界面合并为双栏浮动白瓷布局——
 * 顶部为精简导航与刷新栏，左侧为可筛选动态流，右侧为当前工作区的来源绑定、自动更新频率与历史回溯。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceFeedScreen(
    space: Workspace,
    feeds: WorkspaceFeeds,
    state: WorkspaceFeedState,
    feed: WorkspaceFeed,
    repository: SourceRepository?,
    tasks: TaskUseCases?,
    events: FixedEventUseCases?,
    onOpenSources: (() -> Unit)?,
    initialBindings: Boolean = false,
    onBack: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    val actions = remember(scope) { FeedActions(scope) }
    var review by remember { mutableStateOf<Review?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var unread by remember { mutableStateOf(false) }
    var files by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val rightScroll = rememberScrollState()
    val workspaceId = space.id
    val bindings = remember(feed.bindings) { feed.bindings.associateBy { it.bindingId } }
    val filter = selected?.takeIf { it in bindings }
    val active = space.status == WorkspaceStatus.ACTIVE
    val enabled = active && feed.canWrite
    val pending = review

    fun current(entry: FeedEntry): WorkspaceFeed? {
        val latest = feeds.state.value.workspaces[workspaceId] ?: return null
        return latest.takeIf {
            scope.isActive && it.bindings.any { binding -> binding.bindingId == entry.bindingId && !binding.type.retired } &&
                it.entries.any { row ->
                    row.id == entry.id && row.bindingId == entry.bindingId && row.version == entry.version
                }
        }
    }

    // 确认复核态（转为任务 / 转为固定事件 / 存为工作区资料）
    if (pending != null) {
        val entry = pending.entry
        val binding = bindings[entry.bindingId]
        val file = pending.file
        val valid = current(entry)
        val allowed = binding != null && !binding.type.retired && active && when {
            file != null -> valid?.canUpload == true && file.available
            pending.event -> valid?.canWrite == true && events != null
            else -> valid?.canWrite == true && tasks != null
        }
        DesktopPanelSurface(Modifier.fillMaxSize().testTag("workspace-feed")) {
            if (!allowed) {
                LaunchedEffect(pending) {
                    review = null
                    actions.error = "动态或权限已变化，请重新核对。"
                }
                return@DesktopPanelSurface
            }
            val close = { review = null }
            fun created(action: FeedMark) {
                review = null
                if (current(entry) != null) feeds.mark(workspaceId, entry.id, action, entry.version)
            }
            val draft = FeedDraft(
                entry.title,
                entry.deadlineAt.takeIf { entry.kind == FeedKind.ASSIGNMENT || entry.kind == FeedKind.QUIZ },
                entry.kind,
            ) {
                review === pending && current(entry)?.canWrite == true
            }
            when {
                file != null -> AttachmentReview(space, requireNotNull(binding), file, actions, close) {
                    if (review === pending && current(entry)?.canUpload == true) actions.run {
                        if (review === pending && current(entry)?.canUpload == true) {
                            feeds.attachment(workspaceId, entry.id, file.id, true, entry.version)
                            review = null
                        }
                    }
                }
                pending.event -> WorkspaceInlineEventPanel(
                    space,
                    requireNotNull(events),
                    { created(FeedMark.EVENT) },
                    close,
                    draft,
                )
                else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                    WorkspaceInlineTaskComposer(
                        space,
                        true,
                        requireNotNull(tasks),
                        { created(FeedMark.TASK) },
                        close,
                        draft,
                    )
                }
            }
        }
        return
    }

    val visible = remember(feed.entries, bindings, filter, unread, files) {
        feed.entries.filter {
            it.bindingId in bindings && (filter == null || it.bindingId == filter) &&
                (!unread || it.unread) && (!files || it.attachments.isNotEmpty())
        }
    }
    val ready = active && !actions.busy && !feed.loading
    val canRefresh = ready && feed.bindings.any { it.enabled && !it.type.retired && !it.needsResume }
    val canBackfill = ready && feed.bindings.any { it.enabled && it.type == SourceType.WECHAT && !it.needsResume }

    @Composable
    fun HeaderBanner() {
        val headerWash = Brush.verticalGradient(
            0f to palette.primary.copy(alpha = .038f),
            .65f to palette.primary.copy(alpha = .008f),
            1f to Color.Transparent,
        )
        DesktopPanelSurface(Modifier.fillMaxWidth(), fillMaxSize = false) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind { drawRect(headerWash) }
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                WorkspaceSlimLoadingBar(visible = feed.loading || actions.busy)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        WorkspaceBackPill("← 返回工作区", onBack, Modifier.testTag("feed-back"), enabled = !actions.busy)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Text(
                                text = "来源动态",
                                color = palette.ink,
                                fontSize = 17.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            FeedUnreadBadge(workspaceId, feed.unreadCount)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(DesktopSurfaceTokens.PillTrackBg)
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = space.name,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = feed.lastUpdatedAt?.let { "上次更新 ${localMoment(it)}" } ?: "尚未更新",
                            fontSize = 12.sp,
                            color = palette.muted,
                        )
                        Text(
                            text = "仅本机可见 · 不会自动同步给其他成员",
                            fontSize = 11.5.sp,
                            color = palette.subtle,
                        )
                    }
                    DesktopPillButton(
                        text = if (feed.loading) "正在更新…" else "立即刷新",
                        onClick = { actions.run { feeds.refresh(workspaceId) } },
                        modifier = Modifier.testTag("feed-refresh"),
                        tone = DesktopPillTone.PRIMARY,
                        enabled = canRefresh,
                        padding = PaddingValues(horizontal = 13.dp, vertical = 6.5.dp),
                        leading = {
                            WorkspaceVectorIcon(
                                kind = WorkspaceIconKind.REFRESH,
                                color = Color.White,
                                modifier = Modifier.size(12.dp),
                            )
                        },
                    )
                }
            }
        }
    }

    @Composable
    fun FeedFiltersAndAlerts() {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    WorkspaceFilterChipPill("全部", filter == null, { selected = null })
                    feed.bindings.filterNot { it.type.retired }.forEach { binding ->
                        WorkspaceFilterChipPill(
                            label = binding.name,
                            selected = filter == binding.bindingId,
                            onClick = { selected = binding.bindingId },
                            modifier = Modifier.testTag("feed-filter-${binding.bindingId}"),
                        )
                    }
                    Box(Modifier.width(1.dp).height(14.dp).background(DesktopSurfaceTokens.HairlineDivider))
                    WorkspaceFilterChipPill(
                        label = "仅未读",
                        selected = unread,
                        onClick = { unread = !unread },
                        modifier = Modifier.testTag("feed-only-unread"),
                    )
                    WorkspaceFilterChipPill(
                        label = "含附件",
                        selected = files,
                        onClick = { files = !files },
                        modifier = Modifier.testTag("feed-only-files"),
                    )
                }
            }
            if (feed.loading) Note("正在加载来源动态…")
            if (!active) Note("工作区已归档，动态仅供查看。")
            feed.message?.takeUnless { text -> feed.bindings.any { it.status == text } }
                ?.let { WorkspaceAlertBanner(it, isError = false) }
            actions.error?.let { WorkspaceAlertBanner(it, "知道了", { actions.error = null }) }
            feed.bindings.filter { !it.type.retired && it.status != null }.distinctBy { it.sourceId }.forEach { source ->
                WorkspaceAlertBanner(
                    message = "${source.name} · ${source.status}",
                    actionLabel = if (source.needsResume && active) "已更新授权，恢复" else null,
                    onAction = { actions.run { feeds.resume(workspaceId, source.sourceId) } },
                    isError = false,
                )
            }
        }
    }

    @Composable
    fun ManagementBody() {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            FeedBindingsSection(
                workspace = space,
                state = state,
                feed = feed,
                feeds = feeds,
                repository = repository,
                actions = actions,
                onOpenSources = onOpenSources,
            )
            DesktopHairlineDivider()
            FeedUpdateSettings(
                state = state,
                busy = actions.busy,
                canBackfill = canBackfill,
                backfill = { days -> actions.run { feeds.refresh(workspaceId, days) } },
                save = { wechat, canvas -> actions.run { feeds.frequencies(wechat, canvas) } },
            )
        }
    }

    val emptyHint = when {
        feed.bindings.none { !it.type.retired } -> "尚未绑定来源。请在右侧「来源设置」中选择微信群或 Canvas 课程。"
        feed.entries.isEmpty() -> "暂无动态。微信群从绑定时起接收新消息，也可在右侧手动回溯。"
        else -> "没有符合筛选条件的动态。"
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0)
            .testTag("workspace-feed"),
    ) {
        val gap = DesktopSurfaceTokens.PanelGap
        val isSplit = maxWidth >= FeedSplitThreshold
        val rightPanelWidth = if (maxWidth >= 1040.dp) 384.dp else 326.dp

        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            HeaderBanner()

            if (isSplit) {
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    // 左栏：来源动态流
                    DesktopPanelSurface(Modifier.weight(1f).fillMaxHeight()) {
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
                                FeedFiltersAndAlerts()
                            }
                            DesktopHairlineDivider()
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize().testTag("feed-list"),
                                    state = list,
                                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (visible.isEmpty() && !feed.loading) {
                                        item { WorkspaceSectionEmptyHint(emptyHint) }
                                    }
                                    items(visible, key = { it.id }) { entry ->
                                        val binding = bindings.getValue(entry.bindingId)
                                        FeedCard(
                                            entry = entry,
                                            binding = binding,
                                            canTask = enabled && tasks != null,
                                            canEvent = enabled && events != null,
                                            canUpload = active && feed.canUpload,
                                            busy = actions.busy,
                                            review = { event, file -> actions.error = null; review = Review(entry, event, file) },
                                            mark = { mark -> if (current(entry) != null) feeds.mark(workspaceId, entry.id, mark, entry.version) },
                                            download = { file ->
                                                actions.run {
                                                    if (current(entry) != null) {
                                                        feeds.attachment(workspaceId, entry.id, file.id, false, entry.version)
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                                if (visible.size > 2) {
                                    WorkspaceVerticalScrollbar(list, Modifier.align(Alignment.CenterEnd))
                                }
                            }
                        }
                    }

                    // 右栏：合并的来源设置 + 更新频率与历史回溯
                    DesktopPanelSurface(
                        modifier = Modifier.width(rightPanelWidth).fillMaxHeight().testTag("feed-management-panel"),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier.fillMaxSize().verticalScroll(rightScroll),
                            ) {
                                ManagementBody()
                            }
                            WorkspaceVerticalScrollbar(rightScroll, Modifier.align(Alignment.CenterEnd))
                        }
                    }
                }
            } else {
                // 窄屏回退：统一纵向列表，动态流与来源设置/回溯同页呈现
                DesktopPanelSurface(Modifier.weight(1f).fillMaxWidth()) {
                    Box(Modifier.fillMaxSize()) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().testTag("feed-list"),
                            state = list,
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item { FeedFiltersAndAlerts() }
                            if (visible.isEmpty() && !feed.loading) {
                                item { WorkspaceSectionEmptyHint(emptyHint) }
                            }
                            items(visible, key = { it.id }) { entry ->
                                val binding = bindings.getValue(entry.bindingId)
                                FeedCard(
                                    entry = entry,
                                    binding = binding,
                                    canTask = enabled && tasks != null,
                                    canEvent = enabled && events != null,
                                    canUpload = active && feed.canUpload,
                                    busy = actions.busy,
                                    review = { event, file -> actions.error = null; review = Review(entry, event, file) },
                                    mark = { mark -> if (current(entry) != null) feeds.mark(workspaceId, entry.id, mark, entry.version) },
                                    download = { file ->
                                        actions.run {
                                            if (current(entry) != null) {
                                                feeds.attachment(workspaceId, entry.id, file.id, false, entry.version)
                                            }
                                        }
                                    },
                                )
                            }
                            item {
                                DesktopHairlineDivider()
                            }
                            item {
                                Box(Modifier.testTag("feed-management-panel")) {
                                    ManagementBody()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeedUpdateSettings(
    state: WorkspaceFeedState,
    busy: Boolean,
    canBackfill: Boolean,
    backfill: (Int) -> Unit,
    save: (Int, Int) -> Unit,
) {
    val palette = currentKaiXuPalette
    var wechat by remember(state.wechatMinutes) { mutableIntStateOf(state.wechatMinutes) }
    var canvas by remember(state.canvasMinutes) { mutableIntStateOf(state.canvasMinutes) }
    var savedHint by remember { mutableStateOf(false) }
    var days by remember { mutableStateOf("7") }
    val validDays = days.toIntOrNull() in 1..90
    val dirty = wechat != state.wechatMinutes || canvas != state.canvasMinutes

    LaunchedEffect(savedHint) {
        if (savedHint) {
            delay(3000)
            savedHint = false
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("feed-update-settings"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        WorkspaceSectionHeader("更新与回溯")

        // 自动更新频率卡片
        DesktopSubSurface(
            modifier = Modifier.fillMaxWidth(),
            backgroundColor = DesktopSurfaceTokens.SubCardBg,
            cornerRadius = 12.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "自动更新频率（作用于当前账号的所有工作区）",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.ink,
                )

                @Composable
                fun FrequencyGroup(label: String, options: List<Int>, value: Int, onChange: (Int) -> Unit) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = palette.muted)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            options.forEach { n ->
                                WorkspaceFilterChipPill(
                                    label = if (n == 0) "关闭" else "$n 分钟",
                                    selected = n == value,
                                    onClick = {
                                        savedHint = false
                                        onChange(n)
                                    },
                                    modifier = Modifier.testTag("feed-interval-$label-$n"),
                                    enabled = !busy,
                                )
                            }
                        }
                    }
                }

                FrequencyGroup("微信", listOf(1, 5, 15, 0), wechat) { wechat = it }
                FrequencyGroup("Canvas", listOf(5, 15, 30, 60, 0), canvas) { canvas = it }

                Text(
                    text = "微信仅读取你授权导出的只读快照，不读取运行中的微信进程。重新导出后按所选频率检测，检测到快照变化后约 2–3 秒更新。",
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                    color = palette.muted,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = when {
                            savedHint -> "更新频率已保存"
                            dirty -> "有未保存的频率修改"
                            else -> "也可随时点击顶部「立即刷新」"
                        },
                        fontSize = 11.5.sp,
                        color = if (savedHint) palette.sessionAccent else palette.muted,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    DesktopPillButton(
                        text = "保存频率",
                        onClick = {
                            save(wechat, canvas)
                            savedHint = true
                        },
                        modifier = Modifier.testTag("feed-frequency-save"),
                        tone = if (dirty) DesktopPillTone.PRIMARY else DesktopPillTone.SOFT,
                        enabled = !busy,
                        padding = PaddingValues(horizontal = 13.dp, vertical = 5.5.dp),
                    )
                }
            }
        }

        // 微信历史回溯卡片
        DesktopSubSurface(
            modifier = Modifier.fillMaxWidth(),
            backgroundColor = DesktopSurfaceTokens.SubCardBg,
            cornerRadius = 12.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "微信历史回溯",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.ink,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text("回溯近", fontSize = 12.5.sp, color = palette.muted)
                    RecordCompactInput("", days, { days = it }, "7", !busy, Modifier.width(56.dp), "feed-days")
                    Text("天消息", fontSize = 12.5.sp, color = palette.muted)
                    Spacer(Modifier.weight(1f))
                    DesktopPillButton(
                        text = "开始回溯",
                        onClick = { days.toIntOrNull()?.let(backfill) },
                        modifier = Modifier.testTag("feed-backfill"),
                        tone = DesktopPillTone.SECONDARY,
                        enabled = canBackfill && validDays,
                        padding = PaddingValues(horizontal = 12.dp, vertical = 5.5.dp),
                    )
                }
                if (!validDays) {
                    Text("请输入 1–90 的整数。", fontSize = 11.5.sp, color = palette.liveAccent)
                } else if (!canBackfill) {
                    Text("绑定并启用本工作区的微信群后可使用历史回溯。", fontSize = 11.5.sp, color = palette.subtle)
                }
            }
        }
    }
}
