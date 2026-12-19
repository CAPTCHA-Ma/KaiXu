package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.desktop.app.DesktopAppContainer
import com.kaixu.desktop.app.WorkspaceMemberItem
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPanelSurface
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.workspaces.CourseRelationState
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.presentation.state.workspaces.WorkspaceUiState
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class WorkspaceDirectoryViewMode { GRID, LIST }

internal enum class WorkspaceSortOption(val label: String) {
    UPDATED_DESC("最近更新"),
    CREATED_DESC("最新创建"),
    NAME_ASC("名称"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceDirectoryPanel(
    onWeekly: (() -> Unit)? = null,
    sources: com.kaixu.data.datasource.local.LocalDataSources? = null,
    onCalendar: ((String, String) -> Unit)? = null,
    state: WorkspaceUiState,
    vm: WorkspaceViewModel,
    gridState: LazyGridState,
    listState: LazyListState,
    viewMode: WorkspaceDirectoryViewMode,
    onViewModeChange: (WorkspaceDirectoryViewMode) -> Unit,
    sortOption: WorkspaceSortOption,
    onSortOptionChange: (WorkspaceSortOption) -> Unit,
    accountSpace: Boolean,
    accountHost: DesktopAppContainer?,
    actorId: String?,
    cachedMembersByWorkspace: Map<String, List<WorkspaceMemberItem>>,
    feeds: Map<String, WorkspaceFeed> = emptyMap(),
    onJoinedWorkspace: (String) -> Unit,
    onOpenSettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    var joinBarOpen by remember { mutableStateOf(false) }
    var importing by remember(sources) { mutableStateOf(false) }
    if (sources != null && importing) {
        CourseImportPanel(sources, { importing = false }, vm::refresh, onJoinedWorkspace, onCalendar)
        return
    }

    val sortedWorkspaces = remember(state.visibleWorkspaces, sortOption) {
        when (sortOption) {
            WorkspaceSortOption.UPDATED_DESC -> state.visibleWorkspaces.sortedWith(
                compareByDescending<Workspace> { it.updatedAt }.thenByDescending { it.createdAt }.thenByDescending { it.id },
            )
            WorkspaceSortOption.CREATED_DESC -> state.visibleWorkspaces.sortedWith(
                compareByDescending<Workspace> { it.createdAt }.thenByDescending { it.id },
            )
            WorkspaceSortOption.NAME_ASC -> state.visibleWorkspaces.sortedWith(
                compareBy<Workspace> { it.name.lowercase() }.thenByDescending { it.updatedAt },
            )
        }
    }

    val courseById = remember(state.allWorkspaces) {
        state.allWorkspaces.filter { it.kind == WorkspaceKind.COURSE }.associateBy { it.id }
    }
    val projectCountByCourse = remember(state.allWorkspaces) {
        state.allWorkspaces
            .filter { it.kind == WorkspaceKind.PROJECT && it.linkedCourseId != null }
            .groupingBy { requireNotNull(it.linkedCourseId) }
            .eachCount()
    }

    DesktopPanelSurface(
        modifier = modifier
            .fillMaxSize()
            .workspaceStaggeredEntrance(key = "directory", delayMillis = 0, slideDp = 5.dp)
            .testTag("workspace-directory-panel"),
    ) {
        Column(Modifier.fillMaxSize()) {
            // 顶部紧凑控制头（无悬浮二级菜单）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 第一行：标题 + 按需同步状态胶囊 + 页内加入项目 / 新建工作区
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = "工作区",
                            style = TextStyle(
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-.2).sp,
                            ),
                            color = palette.ink,
                        )
                        if (accountSpace && accountHost != null) {
                            AccountSyncStatusPill(
                                host = accountHost,
                                onOpenSettings = onOpenSettings,
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (accountSpace && accountHost != null) {
                            DesktopPillButton(
                                text = "加入项目",
                                tone = if (joinBarOpen) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY,
                                enabled = !state.isSaving,
                                onClick = { joinBarOpen = !joinBarOpen },
                                modifier = Modifier.testTag("workspace-join-btn"),
                                leading = {
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.KEY_INVITE,
                                        color = if (joinBarOpen) palette.primary else palette.ink,
                                        modifier = Modifier.size(13.dp),
                                    )
                                },
                            )
                        }
                        if (onWeekly != null) DesktopPillButton(
                            "多任务周计划", onWeekly, Modifier.testTag("workspace-week"), DesktopPillTone.SOFT,
                            leading = { WorkspaceVectorIcon(WorkspaceIconKind.CALENDAR, palette.primary, Modifier.size(14.dp)) },
                        )
                        if (sources != null) DesktopPillButton("导入课表", { importing = true },
                            Modifier.testTag("directory-import"))
                        DesktopPillButton(
                            text = "新建工作区",
                            tone = DesktopPillTone.PRIMARY,
                            enabled = !state.isLoading && !state.isSaving,
                            onClick = {
                                joinBarOpen = false
                                vm.beginCreate()
                            },
                            modifier = Modifier.testTag("workspace-create-btn"),
                            leading = {
                                WorkspaceVectorIcon(
                                    kind = WorkspaceIconKind.PLUS,
                                    color = Color.White,
                                    modifier = Modifier.size(12.5.dp),
                                )
                            },
                        )
                    }
                }

                // 页内展开的邀请码加入栏（彻底取代浮层弹窗）
                if (accountSpace && accountHost != null) {
                    AnimatedVisibility(
                        visible = joinBarOpen,
                        enter = fadeIn(tween(150)) + expandVertically(tween(170)),
                        exit = fadeOut(tween(110)) + shrinkVertically(tween(130)),
                    ) {
                        WorkspaceInlineJoinBar(
                            onAcceptToken = accountHost::acceptProjectInvitation,
                            onJoined = { joinedId ->
                                joinBarOpen = false
                                onJoinedWorkspace(joinedId)
                            },
                            onCancel = { joinBarOpen = false },
                        )
                    }
                }

                // 第二行：状态与类型滑块 + 搜索 + 页内排序滑块 + 视图切换
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        WorkspaceSegmentedTrack(
                            options = listOf(
                                WorkspaceSegmentOption(
                                    value = WorkspaceStatus.ACTIVE,
                                    label = "进行中 (${state.activeCount})",
                                    tag = "workspace-status-ACTIVE",
                                ),
                                WorkspaceSegmentOption(
                                    value = null,
                                    label = "全部 (${state.allWorkspaces.size})",
                                    tag = "workspace-status-ALL",
                                ),
                                WorkspaceSegmentOption(
                                    value = WorkspaceStatus.ARCHIVED,
                                    label = "已归档 (${state.archivedCount})",
                                    tag = "workspace-status-ARCHIVED",
                                ),
                            ),
                            selected = state.statusFilter,
                            onSelect = vm::onStatusFilterChanged,
                            enabled = !state.isSaving,
                        )

                        WorkspaceSegmentedTrack(
                            options = listOf(
                                WorkspaceSegmentOption(
                                    value = null,
                                    label = "全部类型",
                                    tag = "workspace-kind-filter-ALL",
                                ),
                                WorkspaceSegmentOption(
                                    value = WorkspaceKind.COURSE,
                                    label = "课程",
                                    tag = "workspace-kind-filter-COURSE",
                                ),
                                WorkspaceSegmentOption(
                                    value = WorkspaceKind.PROJECT,
                                    label = "项目",
                                    tag = "workspace-kind-filter-PROJECT",
                                ),
                            ),
                            selected = state.kindFilter,
                            onSelect = vm::onKindFilterChanged,
                            enabled = !state.isSaving,
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        WorkspaceSearchField(
                            value = state.searchQuery,
                            onValueChange = vm::onSearchQueryChanged,
                            placeholder = "搜索名称、编号或教师…",
                            testTag = "workspace-search",
                            enabled = !state.isSaving,
                            modifier = Modifier.widthIn(min = 172.dp, max = 224.dp),
                        )

                        WorkspaceSegmentedTrack(
                            options = WorkspaceSortOption.entries.map { opt ->
                                WorkspaceSegmentOption(
                                    value = opt,
                                    label = opt.label,
                                    tag = "workspace-sort-${opt.name}",
                                )
                            },
                            selected = sortOption,
                            onSelect = onSortOptionChange,
                            compact = true,
                            modifier = Modifier.testTag("workspace-sort-track"),
                        )

                        WorkspaceSegmentedTrack(
                            options = listOf(
                                WorkspaceSegmentOption(
                                    value = WorkspaceDirectoryViewMode.GRID,
                                    label = "",
                                    icon = WorkspaceIconKind.GRID,
                                    tag = "workspace-view-GRID",
                                    contentDescription = "网格视图",
                                ),
                                WorkspaceSegmentOption(
                                    value = WorkspaceDirectoryViewMode.LIST,
                                    label = "",
                                    icon = WorkspaceIconKind.LIST,
                                    tag = "workspace-view-LIST",
                                    contentDescription = "列表视图",
                                ),
                            ),
                            selected = viewMode,
                            onSelect = onViewModeChange,
                            compact = true,
                        )
                    }
                }
            }

            DesktopHairlineDivider()
            WorkspaceSlimLoadingBar(visible = state.isLoading)

            if (state.loadError != null || state.actionError != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.loadError?.let { msg ->
                        WorkspaceAlertBanner(
                            message = msg,
                            actionLabel = "重试",
                            onAction = vm::refresh,
                        )
                    }
                    state.actionError?.let { msg ->
                        WorkspaceAlertBanner(
                            message = msg,
                            actionLabel = "知道了",
                            onAction = vm::clearActionError,
                        )
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    !state.isLoading && state.loadError == null && sortedWorkspaces.isEmpty() -> {
                        WorkspaceDirectoryEmptyState(
                            hasAnyWorkspaces = state.allWorkspaces.isNotEmpty(),
                            onBeginCreate = { vm.beginCreate() },
                            onClearFilters = vm::clearFilters,
                        )
                    }
                    sortedWorkspaces.isNotEmpty() -> {
                        AnimatedContent(
                            targetState = viewMode,
                            transitionSpec = {
                                fadeIn(tween(160)).togetherWith(fadeOut(tween(120)))
                            },
                            label = "workspace-directory-mode",
                        ) { mode ->
                            when (mode) {
                                WorkspaceDirectoryViewMode.GRID -> {
                                    Box(Modifier.fillMaxSize()) {
                                        LazyVerticalGrid(
                                            columns = GridCells.Adaptive(264.dp),
                                            state = gridState,
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 18.dp),
                                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(14.dp),
                                        ) {
                                            items(sortedWorkspaces, key = { it.id }) { space ->
                                                WorkspaceGridCard(
                                                    space = space,
                                                    unread = feeds[space.id]?.unreadCount ?: 0,
                                                    linkedCourse = space.linkedCourseId?.let(courseById::get),
                                                    relatedProjectCount = projectCountByCourse[space.id] ?: 0,
                                                    members = resolveSharedCardMembers(
                                                        space = space,
                                                        actorId = actorId,
                                                        cached = cachedMembersByWorkspace[space.id],
                                                    ),
                                                    onClick = { vm.openWorkspace(space.id) },
                                                )
                                            }
                                        }
                                        WorkspaceVerticalScrollbar(gridState, Modifier.align(Alignment.CenterEnd))
                                    }
                                }
                                WorkspaceDirectoryViewMode.LIST -> {
                                    Box(Modifier.fillMaxSize()) {
                                        LazyColumn(
                                            state = listState,
                                            modifier = Modifier.fillMaxSize(),
                                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 16.dp),
                                            verticalArrangement = Arrangement.spacedBy(9.dp),
                                        ) {
                                            items(sortedWorkspaces, key = { it.id }) { space ->
                                                WorkspaceCompactListRow(
                                                    space = space,
                                                    unread = feeds[space.id]?.unreadCount ?: 0,
                                                    linkedCourse = space.linkedCourseId?.let(courseById::get),
                                                    relatedProjectCount = projectCountByCourse[space.id] ?: 0,
                                                    members = resolveSharedCardMembers(
                                                        space = space,
                                                        actorId = actorId,
                                                        cached = cachedMembersByWorkspace[space.id],
                                                    ),
                                                    onClick = { vm.openWorkspace(space.id) },
                                                )
                                            }
                                        }
                                        VerticalScrollbar(
                                            adapter = rememberScrollbarAdapter(listState),
                                            modifier = Modifier
                                                .align(Alignment.CenterEnd)
                                                .fillMaxHeight()
                                                .padding(vertical = 6.dp, horizontal = 2.dp),
                                            style = ScrollbarStyle(
                                                minimalHeight = 32.dp,
                                                thickness = 4.dp,
                                                shape = RoundedCornerShape(999.dp),
                                                hoverDurationMillis = 250,
                                                unhoverColor = palette.subtle.copy(alpha = .22f),
                                                hoverColor = palette.muted.copy(alpha = .46f),
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceInlineJoinBar(
    onAcceptToken: suspend (String) -> String,
    onJoined: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val palette = currentKaiXuPalette
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var focused by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val inputBg by animateColorAsState(
        if (focused) Color.White else DesktopSurfaceTokens.SubCardBg,
        DesktopSurfaceTokens.colorTween(140),
        label = "join-input-bg",
    )
    val inputBorder by animateColorAsState(
        when {
            error != null -> palette.liveAccent
            focused -> palette.primary
            else -> DesktopSurfaceTokens.NeutralBorder
        },
        DesktopSurfaceTokens.colorTween(140),
        label = "join-input-bd",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .workspacePorcelainCard(
                fx = null,
                restBorder = palette.primaryBorder,
                hoverBorder = palette.primaryBorder,
                cornerRadius = 12.dp,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("workspace-join-modal"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WorkspaceTintedIconBadge(accent = palette.primary, size = 28.dp) {
                WorkspaceVectorIcon(
                    kind = WorkspaceIconKind.KEY_INVITE,
                    color = palette.primary,
                    modifier = Modifier.size(13.5.dp),
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(inputBg)
                    .border(if (focused || error != null) 1.2.dp else 1.dp, inputBorder, RoundedCornerShape(9.dp))
                    .padding(horizontal = 11.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (token.isEmpty()) {
                    Text(
                        text = "粘贴单次邀请码…",
                        style = TextStyle(fontSize = 12.5.sp),
                        color = palette.subtle,
                        maxLines = 1,
                    )
                }
                BasicTextField(
                    value = token,
                    onValueChange = {
                        token = it
                        error = null
                    },
                    enabled = !busy,
                    singleLine = true,
                    cursorBrush = SolidColor(palette.primary),
                    textStyle = TextStyle(
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.ink,
                        fontFeatureSettings = "tnum",
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused }
                        .testTag("workspace-join-token"),
                )
            }
            DesktopPillButton(
                text = "取消",
                tone = DesktopPillTone.GHOST,
                enabled = !busy,
                padding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
                onClick = onCancel,
            )
            DesktopPillButton(
                text = if (busy) "正在加入…" else "确认加入",
                tone = DesktopPillTone.PRIMARY,
                enabled = !busy,
                padding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
                modifier = Modifier.testTag("workspace-join-confirm"),
                onClick = {
                    val cleaned = token.trim()
                    if (cleaned.isEmpty()) {
                        error = "邀请码不能为空。"
                    } else if (!busy) {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                val joinedId = onAcceptToken(cleaned)
                                onJoined(joinedId)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                error = failure.message ?: "加入项目失败，请重试。"
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
            )
        }
        error?.let { err ->
            Text(
                text = err,
                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                color = palette.liveAccent,
                modifier = Modifier.padding(start = 38.dp),
            )
        }
    }
}

@Composable
internal fun AccountSyncStatusPill(
    host: DesktopAppContainer,
    onOpenSettings: (() -> Unit)?,
) {
    val palette = currentKaiXuPalette
    val status by host.accountStatus.collectAsState()
    val syncing = status.syncing
    val result = status.result

    val message = when {
        syncing -> "同步中…"
        result == SyncResult.NEED_LOGIN -> "登录已过期，已保留本地更改"
        result == SyncResult.UNAVAILABLE -> "连接中断，已保留本地更改"
        result == SyncResult.FORBIDDEN -> "权限不足，已保留本地更改"
        result == SyncResult.COMPLETION_CONFLICT -> "任务或时段已变化，完成操作未生效。请重新核对安排。"
        result == SyncResult.EVENT_CONFLICT -> "另一端已调整课次，本次修改未保存。请按最新课表重新编辑。"
        result == SyncResult.REVIEW -> "有待处理的更改"
        result == SyncResult.REVOKED -> "已移除失去访问权限的工作区"
        else -> null
    } ?: return

    val isWarning = !syncing && result != SyncResult.COMPLETE
    val bg = if (isWarning) palette.liveTint else palette.primarySoft
    val fg = if (isWarning) palette.liveAccent else palette.primary
    val border = if (isWarning) palette.liveAccent.copy(alpha = .28f) else palette.primaryBorder
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val clickAction: (() -> Unit)? = when {
        syncing -> null
        result == SyncResult.NEED_LOGIN && onOpenSettings != null -> onOpenSettings
        !syncing -> host::synchronize
        else -> null
    }

    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .then(
                if (clickAction != null) {
                    Modifier.desktopInteractive(interaction, pressScale = .96f, onClick = clickAction)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .testTag("workspace-account-sync-pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(5.5.dp).background(fg, CircleShape))
        Text(
            text = message,
            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
            color = palette.ink,
            maxLines = 1,
        )
        if (result == SyncResult.NEED_LOGIN && onOpenSettings != null) {
            Text(
                text = "去登录 ↗",
                style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                color = fg,
                maxLines = 1,
            )
        }
    }
}

// ==================== 白瓷网格卡片 & 白瓷紧凑列表卡片 ====================

@Composable
private fun WorkspaceGridCard(
    space: Workspace,
    unread: Int,
    linkedCourse: Workspace?,
    relatedProjectCount: Int,
    members: List<Pair<String, Boolean>>,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val archived = space.status == WorkspaceStatus.ARCHIVED
    val isSharedProject = space.kind == WorkspaceKind.PROJECT && space.visibility == "SHARED"
    val accent = if (archived) Color(0xFFBEC6D4) else workspaceKindAccent(space.kind, shared = isSharedProject)
    val fx = rememberWorkspacePointerFx()
    val cardRadius = 14.dp
    val shape = RoundedCornerShape(cardRadius)

    val relationText = remember(space, linkedCourse, relatedProjectCount) {
        listOfNotNull(space.cardSummary().ifBlank { null }, buildRelationSummary(space, linkedCourse, relatedProjectCount))
            .joinToString(" · ").ifBlank { null }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .workspaceHoverLift(
                fx = fx,
                shape = shape,
                shadowTint = if (archived) palette.subtle else accent,
                lift = 2.dp,
                hoverElevation = 10.dp,
                pressScale = .985f,
            )
            .clip(shape)
            .workspacePorcelainCard(
                fx = fx,
                restBorder = DesktopSurfaceTokens.NeutralBorder,
                hoverBorder = if (archived) DesktopSurfaceTokens.StrongNeutralBorder else accent.copy(alpha = .42f),
                cornerRadius = cardRadius,
                restTopTint = if (archived) Color(0xFFFAFBFD) else Color.White,
                restBottomTint = if (archived) Color(0xFFF4F6FA) else Color(0xFFF8FAFE),
            )
            .workspaceSpotlight(fx, glow = accent, cornerRadius = cardRadius)
            .workspaceTrackPointer(fx)
            .desktopInteractive(fx.interaction, role = Role.Button, pressScale = 1f, onClick = onClick)
            .alpha(if (archived) .82f else 1f)
            .testTag("workspace-card-${space.id}"),
    ) {
        Box(
            modifier = Modifier
                .padding(start = 10.dp, top = 14.dp, bottom = 14.dp)
                .width(3.5.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(999.dp))
                .background(accent),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 126.dp)
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        WorkspaceTintedIconBadge(
                            accent = if (archived) palette.subtle else accent,
                            size = 24.dp,
                            cornerRadius = 7.dp,
                        ) {
                            WorkspaceVectorIcon(
                                kind = if (space.kind == WorkspaceKind.COURSE) WorkspaceIconKind.COURSE else WorkspaceIconKind.PROJECT,
                                color = if (archived) palette.muted else accent,
                                modifier = Modifier.size(12.5.dp),
                            )
                        }
                        Text(
                            text = workspaceKindLabel(space.kind),
                            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            color = if (archived) palette.muted else accent,
                            maxLines = 1,
                        )
                        if (archived) {
                            Text(
                                text = "· 已归档",
                                style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                color = palette.subtle,
                                maxLines = 1,
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FeedUnreadBadge(space.id, unread)
                        WorkspaceSyncBadge(workspaceId = space.id, syncState = space.syncState)
                    }
                }

                Text(
                    text = space.name,
                    style = TextStyle(
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 22.sp,
                        letterSpacing = (-.15).sp,
                    ),
                    color = if (archived) palette.muted else palette.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (relationText != null || (isSharedProject && members.isNotEmpty())) {
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (relationText != null) {
                        Text(
                            text = relationText,
                            style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                            color = palette.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (isSharedProject && members.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.testTag("workspace-card-members-${space.id}"),
                        ) {
                            WorkspaceVectorIcon(
                                kind = WorkspaceIconKind.USERS,
                                color = palette.sharedAccent,
                                modifier = Modifier.size(12.dp),
                            )
                            members.take(3).forEach { (name, isLeader) ->
                                WorkspaceMemberAvatarChip(name = name, isLeader = isLeader, compact = true)
                            }
                            if (members.size > 3) {
                                Text(
                                    text = "+${members.size - 3}",
                                    style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                                    color = palette.muted,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceCompactListRow(
    space: Workspace,
    unread: Int,
    linkedCourse: Workspace?,
    relatedProjectCount: Int,
    members: List<Pair<String, Boolean>>,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val archived = space.status == WorkspaceStatus.ARCHIVED
    val isSharedProject = space.kind == WorkspaceKind.PROJECT && space.visibility == "SHARED"
    val accent = if (archived) Color(0xFFBEC6D4) else workspaceKindAccent(space.kind, shared = isSharedProject)
    val relationText = remember(space, linkedCourse, relatedProjectCount) {
        listOfNotNull(space.cardSummary().ifBlank { null }, buildRelationSummary(space, linkedCourse, relatedProjectCount))
            .joinToString(" · ").ifBlank { null }
    }

    WorkspacePorcelainCard(
        accent = if (archived) palette.subtle else accent,
        onClick = onClick,
        cornerRadius = 12.dp,
        restBorder = DesktopSurfaceTokens.NeutralBorder,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.5.dp),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (archived) .82f else 1f)
            .testTag("workspace-card-${space.id}"),
    ) {
        WorkspaceTintedIconBadge(
            accent = if (archived) palette.subtle else accent,
            size = 28.dp,
            cornerRadius = 8.dp,
        ) {
            WorkspaceVectorIcon(
                kind = if (space.kind == WorkspaceKind.COURSE) WorkspaceIconKind.COURSE else WorkspaceIconKind.PROJECT,
                color = if (archived) palette.muted else accent,
                modifier = Modifier.size(13.5.dp),
            )
        }
        Text(
            text = space.name,
            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
            color = if (archived) palette.muted else palette.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (relationText != null) {
            Text(
                text = relationText,
                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                color = palette.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 260.dp),
            )
        }
        if (isSharedProject && members.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                members.take(2).forEach { (name, isLeader) ->
                    WorkspaceMemberAvatarChip(name = name, isLeader = isLeader, compact = true)
                }
                if (members.size > 2) {
                    Text(
                        text = "+${members.size - 2}",
                        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        color = palette.muted,
                    )
                }
            }
        }
        Text(
            text = workspaceKindLabel(space.kind) + if (archived) " · 已归档" else "",
            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
            color = if (archived) palette.subtle else accent,
            maxLines = 1,
        )
        FeedUnreadBadge(space.id, unread)
        WorkspaceSyncBadge(workspaceId = space.id, syncState = space.syncState)
    }
}

private fun buildRelationSummary(
    space: Workspace,
    linkedCourse: Workspace?,
    relatedProjectCount: Int,
): String? = when (space.kind) {
    WorkspaceKind.COURSE -> if (relatedProjectCount > 0) "${relatedProjectCount} 个关联项目" else null
    WorkspaceKind.PROJECT -> when {
        space.courseRelationState == CourseRelationState.PRIVATE -> "私人课程"
        linkedCourse != null -> "关联：${linkedCourse.name}"
        else -> null
    }
}

internal fun resolveSharedCardMembers(
    space: Workspace,
    actorId: String?,
    cached: List<WorkspaceMemberItem>?,
): List<Pair<String, Boolean>> {
    if (space.kind != WorkspaceKind.PROJECT || space.visibility != "SHARED") return emptyList()
    if (!cached.isNullOrEmpty()) {
        return cached
            .sortedByDescending { it.role == "OWNER" }
            .map { it.displayName to (it.role == "OWNER") }
    }
    val isOwner = actorId == null || space.ownerUserId == actorId
    return if (isOwner) {
        listOf("我" to true)
    } else {
        listOf("项目组长" to true, "我" to false)
    }
}

@Composable
private fun WorkspaceDirectoryEmptyState(
    hasAnyWorkspaces: Boolean,
    onBeginCreate: () -> Unit,
    onClearFilters: () -> Unit,
) {
    val palette = currentKaiXuPalette
    Column(
        modifier = Modifier.fillMaxSize().padding(36.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(palette.primarySoft),
            contentAlignment = Alignment.Center,
        ) {
            WorkspaceVectorIcon(
                kind = if (hasAnyWorkspaces) WorkspaceIconKind.SEARCH else WorkspaceIconKind.COURSE,
                color = palette.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = if (hasAnyWorkspaces) "没有符合条件的工作区" else "建立你的第一个工作区",
            style = TextStyle(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold),
            color = palette.ink,
        )
        Spacer(Modifier.height(12.dp))
        if (hasAnyWorkspaces) {
            DesktopPillButton(
                text = "清除筛选",
                tone = DesktopPillTone.SOFT,
                onClick = onClearFilters,
            )
        } else {
            DesktopPillButton(
                text = "创建课程或项目",
                tone = DesktopPillTone.SOFT,
                onClick = onBeginCreate,
            )
        }
    }
}
