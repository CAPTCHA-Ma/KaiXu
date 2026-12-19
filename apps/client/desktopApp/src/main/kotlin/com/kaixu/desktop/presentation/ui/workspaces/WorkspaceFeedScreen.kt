package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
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

@Composable
internal fun FeedUnreadBadge(workspaceId: String, count: Int) {
    if (count <= 0) return
    Text(
        count.toString(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp,
        modifier = Modifier.testTag("feed-unread-$workspaceId")
            .semantics { contentDescription = "来源动态 $count 条未读" }
            .background(Color(0xffc93548), RoundedCornerShape(20.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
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
                Text(notice.workspaceName, color = currentKaiXuPalette.ink, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val actions = remember(scope) { FeedActions(scope) }
    var managing by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<Review?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    var unread by remember { mutableStateOf(false) }
    var files by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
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
    DesktopPanelSurface(Modifier.testTag("workspace-feed")) {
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
            val draft = FeedDraft(entry.title, entry.deadlineAt.takeIf {
                entry.kind == FeedKind.ASSIGNMENT || entry.kind == FeedKind.QUIZ
            }, entry.kind) {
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
                pending.event -> WorkspaceInlineEventPanel(space, requireNotNull(events),
                    { created(FeedMark.EVENT) }, close, draft)
                else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp)) {
                    WorkspaceInlineTaskComposer(space, true, requireNotNull(tasks), { created(FeedMark.TASK) }, close, draft)
                }
            }
            return@DesktopPanelSurface
        }
        if (managing) {
            FeedBindings(space, state, feed, feeds, repository, actions, onOpenSources) {
                actions.error = null
                managing = false
            }
            return@DesktopPanelSurface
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
        Column(Modifier.fillMaxSize()) {
            FlowRow(Modifier.fillMaxWidth().padding(18.dp, 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                WorkspaceBackPill("← 返回工作区", onBack, Modifier.testTag("feed-back"), enabled = !actions.busy)
                Text("来源动态", color = currentKaiXuPalette.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                FeedUnreadBadge(workspaceId, feed.unreadCount)
                Spacer(Modifier.weight(1f))
                DesktopPillButton("绑定管理", { managing = true }, Modifier.testTag("feed-bindings"), enabled = !actions.busy)
                DesktopPillButton("更新与回溯", { settings = !settings; scope.launch { list.scrollToItem(0) } }, Modifier.testTag("feed-settings"),
                    if (settings) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY, enabled = !actions.busy)
                DesktopPillButton(if (feed.loading) "正在更新…" else "立即刷新",
                    { actions.run { feeds.refresh(workspaceId) } }, Modifier.testTag("feed-refresh"),
                    DesktopPillTone.PRIMARY, enabled = canRefresh)
            }
            DesktopHairlineDivider()
            Box(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize().testTag("feed-list"), state = list,
                    contentPadding = PaddingValues(20.dp, 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(space.name, fontWeight = FontWeight.SemiBold, color = currentKaiXuPalette.ink, fontSize = 14.sp)
                                Note(feed.lastUpdatedAt?.let { "上次更新  ${localMoment(it)}" } ?: "尚未更新")
                                Note("仅本机可见 · 不会自动同步给其他成员")
                            }
                            if (feed.loading) Note("正在加载来源动态…")
                            if (!active) Note("工作区已归档，动态仅供查看。")
                            feed.message?.takeUnless { text -> feed.bindings.any { it.status == text } }
                                ?.let { WorkspaceAlertBanner(it, isError = false) }
                            actions.error?.let { WorkspaceAlertBanner(it, "知道了", { actions.error = null }) }
                            feed.bindings.filter { !it.type.retired && it.status != null }.distinctBy { it.sourceId }.forEach { source ->
                                WorkspaceAlertBanner("${source.name} · ${source.status}",
                                    actionLabel = if (source.needsResume && active) "已更新授权，恢复" else null,
                                    onAction = { actions.run { feeds.resume(workspaceId, source.sourceId) } }, isError = false)
                            }
                            if (settings) FeedUpdateSettings(state, actions.busy, canBackfill,
                                backfill = { days -> actions.run { feeds.refresh(workspaceId, days) } },
                                save = { wechat, canvas ->
                                    actions.run { feeds.frequencies(wechat, canvas); settings = false }
                                })
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                WorkspaceFilterChipPill("全部", filter == null, { selected = null })
                                feed.bindings.filterNot { it.type.retired }.forEach { binding ->
                                    WorkspaceFilterChipPill(binding.name, filter == binding.bindingId,
                                        { selected = binding.bindingId }, Modifier.testTag("feed-filter-${binding.bindingId}"))
                                }
                                WorkspaceFilterChipPill("仅未读", unread, { unread = !unread }, Modifier.testTag("feed-only-unread"))
                                WorkspaceFilterChipPill("含附件", files, { files = !files }, Modifier.testTag("feed-only-files"))
                            }
                        }
                    }
                    if (visible.isEmpty() && !feed.loading) item {
                        WorkspaceSectionEmptyHint(when {
                            feed.bindings.none { !it.type.retired } -> "尚未绑定来源。请在「绑定管理」添加已授权的微信群或已选 Canvas 课程。"
                            feed.entries.isEmpty() -> "暂无动态。微信群从绑定时起接收新消息，也可手动回溯。"
                            else -> "没有符合筛选条件的动态。"
                        })
                    }
                    items(visible, key = { it.id }) { entry ->
                        val binding = bindings.getValue(entry.bindingId)
                        FeedCard(entry, binding, enabled && tasks != null, enabled && events != null,
                            active && feed.canUpload, actions.busy,
                            review = { event, file -> actions.error = null; review = Review(entry, event, file) },
                            mark = { mark -> if (current(entry) != null) feeds.mark(workspaceId, entry.id, mark, entry.version) },
                            download = { file -> actions.run {
                                if (current(entry) != null) feeds.attachment(workspaceId, entry.id, file.id, false, entry.version)
                            } })
                    }
                }
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun FeedUpdateSettings(
    state: WorkspaceFeedState, busy: Boolean, canBackfill: Boolean,
    backfill: (Int) -> Unit, save: (Int, Int) -> Unit,
) {
    var wechat by remember { mutableIntStateOf(state.wechatMinutes) }
    var canvas by remember { mutableIntStateOf(state.canvasMinutes) }
    var days by remember { mutableStateOf("7") }
    DesktopSubSurface(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(9.dp)) {
            WorkspaceSectionHeader("自动更新 · 当前账号的所有工作区")
            @Composable fun choices(label: String, options: List<Int>, value: Int, change: (Int) -> Unit) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.width(78.dp), fontSize = 13.sp, color = currentKaiXuPalette.ink)
                    options.forEach { n ->
                        WorkspaceFilterChipPill(if (n == 0) "关闭" else "$n 分钟", n == value, { change(n) },
                            Modifier.testTag("feed-interval-$label-$n"), enabled = !busy)
                    }
                }
            }
            choices("微信", listOf(1, 5, 15, 0), wechat) { wechat = it }
            Note("微信仅读取你授权导出的只读快照，不读取运行中的微信进程。重新导出后，开启自动更新时，" +
                "按所选频率检测，检测到快照变化后约 2–3 秒更新。也可点击「立即刷新」。")
            choices("Canvas", listOf(5, 15, 30, 60, 0), canvas) { canvas = it }
            DesktopPillButton("保存频率", { save(wechat, canvas) }, Modifier.testTag("feed-frequency-save"),
                DesktopPillTone.SOFT, enabled = !busy)
            DesktopHairlineDivider()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Note("本工作区微信群 · 近")
                RecordCompactInput("", days, { days = it }, "7", !busy, Modifier.width(62.dp), "feed-days")
                Note("天")
                DesktopPillButton("开始回溯", { days.toIntOrNull()?.let(backfill) }, Modifier.testTag("feed-backfill"),
                    enabled = canBackfill && days.toIntOrNull() in 1..90)
            }
            if (days.toIntOrNull() !in 1..90) Note("请输入 1–90 的整数。", true)
        }
    }
}
