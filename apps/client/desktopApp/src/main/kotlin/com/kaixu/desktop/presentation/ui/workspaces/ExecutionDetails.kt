package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPanelSurface
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.DesktopChromeColors
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.usecase.workspaces.TaskPlan
import com.kaixu.domain.usecase.workspaces.WorkspaceExecution
import com.kaixu.domain.usecase.workspaces.WorkspaceOverview

/**
 * 工作区工时与专注详情全画布页面：
 * 彻底移除模态 Dialog 遮罩，采用与整站统一的三块分离式圆角白板架构（顶栏切换 + 左侧分类导航面板 + 右侧白瓷列表面板）。
 */
@Composable
internal fun ExecutionDetails(
    workspaceName: String,
    overview: WorkspaceOverview,
    page: ExecutionPage,
    editable: Boolean,
    onPage: (ExecutionPage) -> Unit,
    onPlan: (String) -> Unit,
    onManage: (SessionRequest) -> Unit,
    onOpen: (LocalRecordTarget) -> Unit,
    onClose: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val pages = rememberSaveableStateHolder()
    val gap = DesktopSurfaceTokens.PanelGap

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0)
            .testTag("execution-dialog"),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        // 顶部独立导航与分页滑块面板
        DesktopPanelSurface(
            modifier = Modifier
                .fillMaxWidth()
                .workspaceStaggeredEntrance(key = "exec-header", slideDp = 4.dp),
            fillMaxSize = false,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    WorkspaceBackPill(
                        label = "← 返回工作区",
                        onClick = onClose,
                        modifier = Modifier.testTag("execution-close"),
                    )
                    Text(
                        text = workspaceName,
                        style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.15).sp),
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(11.dp))
                        .background(DesktopSurfaceTokens.PillTrackBg)
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    ExecutionPage.entries.forEach { target ->
                        val active = target == page
                        val source = remember { MutableInteractionSource() }
                        val hover by source.collectIsHoveredAsState()
                        val tabBg by animateColorAsState(
                            targetValue = when {
                                active -> Color.White
                                hover -> Color.White.copy(alpha = .55f)
                                else -> Color.Transparent
                            },
                            animationSpec = DesktopSurfaceTokens.colorTween(140),
                            label = "exec-tab-bg-$target",
                        )
                        val tabColor by animateColorAsState(
                            targetValue = if (active) palette.primary else if (hover) palette.ink else palette.muted,
                            animationSpec = DesktopSurfaceTokens.colorTween(140),
                            label = "exec-tab-fg-$target",
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.5.dp))
                                .background(tabBg)
                                .then(
                                    if (active) {
                                        Modifier.border(1.dp, DesktopSurfaceTokens.NeutralBorder, RoundedCornerShape(8.5.dp))
                                    } else {
                                        Modifier
                                    },
                                )
                                .testTag("execution-page-$target")
                                .semantics { selected = active }
                                .desktopInteractive(source, role = Role.Tab, pressScale = .97f) { onPage(target) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RecordVectorIcon(target.icon, tabColor, Modifier.size(14.dp))
                            Text(
                                text = target.label,
                                color = tabColor,
                                style = TextStyle(
                                    fontSize = 12.5.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // 下方左右双白板统计视图
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = page,
                transitionSpec = { fadeIn(tween(150)).togetherWith(fadeOut(tween(110))) },
                label = "execution-page-body",
            ) { activePage ->
                pages.SaveableStateProvider(activePage.name) {
                    val actions = SessionActions(editable, onManage, onOpen)
                    when (activePage) {
                        ExecutionPage.WORKLOAD -> WorkBreakdown(overview.execution, editable, onPlan, onOpen)
                        ExecutionPage.WEEK -> WeekAgenda(overview, actions)
                        ExecutionPage.SESSIONS -> ExecutionQueue(overview, actions)
                        ExecutionPage.FOCUS -> FocusBreakdown(overview, actions)
                    }
                }
            }
        }
    }
}

@Composable
internal fun DetailPanes(
    side: @Composable ColumnScope.() -> Unit,
    main: @Composable ColumnScope.() -> Unit,
) {
    val gap = DesktopSurfaceTokens.PanelGap
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val railWidth = if (maxWidth >= 780.dp) 236.dp else 204.dp
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) {
            DesktopPanelSurface(
                modifier = Modifier
                    .width(railWidth)
                    .fillMaxHeight()
                    .workspaceStaggeredEntrance(key = "exec-side", delayMillis = 20, slideDp = 6.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    content = side,
                )
            }

            DesktopPanelSurface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .workspaceStaggeredEntrance(key = "exec-main", delayMillis = 36, slideDp = 7.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 22.dp, vertical = 18.dp),
                    content = main,
                )
            }
        }
    }
}

@Composable
internal fun DetailTotal(label: String, value: String) {
    val palette = currentKaiXuPalette
    Column(Modifier.padding(start = 10.dp, top = 2.dp, bottom = 14.dp)) {
        Text(
            text = label,
            style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
            color = palette.muted,
        )
        Text(
            text = value,
            modifier = Modifier.testTag("execution-headline").padding(top = 4.dp),
            color = palette.ink,
            style = TextStyle(
                fontWeight = FontWeight.Bold,
                fontSize = if (value.length > 11) 20.sp else 23.sp,
                lineHeight = 29.sp,
                fontFeatureSettings = "tnum",
            ),
        )
    }
}

@Composable
internal fun SideChoice(
    label: String,
    detail: String,
    active: Boolean,
    tag: String,
    compact: Boolean = false,
    onSelect: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        when {
            active -> palette.primarySoft
            hover -> DesktopSurfaceTokens.SubCardBg
            else -> Color.Transparent
        },
        DesktopSurfaceTokens.colorTween(130),
        label = "side-choice-$tag",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compact) 38.dp else 42.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .then(
                if (active) Modifier.border(1.dp, palette.primaryBorder, RoundedCornerShape(10.dp)) else Modifier,
            )
            .testTag(tag)
            .semantics { selected = active }
            .desktopInteractive(interaction, role = Role.Tab, pressScale = .98f, onClick = onSelect)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = if (active) palette.primary else palette.ink,
            style = TextStyle(
                fontSize = if (compact) 12.5.sp else 13.5.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
        )
        Text(
            text = detail,
            color = if (active) palette.primary else palette.muted,
            style = TextStyle(
                fontSize = 12.5.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                fontFeatureSettings = "tnum",
            ),
        )
    }
}

@Composable
internal fun <T> ColumnScope.DetailList(
    values: List<T>,
    id: (T) -> String,
    empty: String,
    focusId: String? = null,
    divider: Boolean = false,
    row: @Composable (T) -> Unit,
) {
    val palette = currentKaiXuPalette
    if (values.isEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                text = empty,
                modifier = Modifier.testTag("execution-empty"),
                color = palette.muted,
                style = TextStyle(fontSize = 13.5.sp),
            )
        }
        return
    }
    val scroll = rememberLazyListState()
    if (focusId != null) {
        val index = values.indexOfFirst { id(it) == focusId }
        LaunchedEffect(index) {
            if (index >= 0 && scroll.layoutInfo.visibleItemsInfo.none { it.index == index }) scroll.scrollToItem(index)
        }
    }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(
            state = scroll,
            modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (divider) 0.dp else 8.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            itemsIndexed(values, key = { _, item -> id(item) }) { index, item ->
                if (divider && index > 0) DesktopHairlineDivider()
                row(item)
            }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(scroll),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp),
            style = ScrollbarStyle(
                minimalHeight = 32.dp,
                thickness = 4.dp,
                shape = RoundedCornerShape(999.dp),
                hoverDurationMillis = 250,
                unhoverColor = palette.subtle.copy(alpha = .24f),
                hoverColor = palette.muted.copy(alpha = .48f),
            ),
        )
    }
}

private enum class PlanGroup(val label: String) { GAP("待补齐"), UNKNOWN("未估时"), COVERED("已覆盖") }

@Composable
private fun WorkBreakdown(
    stats: WorkspaceExecution,
    editable: Boolean,
    onPlan: (String) -> Unit,
    onOpen: (LocalRecordTarget) -> Unit,
) {
    val groups = mapOf(
        PlanGroup.GAP to stats.gaps,
        PlanGroup.UNKNOWN to stats.unestimated,
        PlanGroup.COVERED to stats.plans.filter { it.work.remainingMinutes == 0 },
    )
    var lastEdited by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<PlanGroup?>(null) }
    val group = stats.byTaskId[lastEdited]?.let { plan ->
        when (plan.work.remainingMinutes) {
            null -> PlanGroup.UNKNOWN
            0 -> PlanGroup.COVERED
            else -> PlanGroup.GAP
        }
    } ?: selected ?: groups.entries.firstOrNull { it.value.isNotEmpty() }?.key ?: PlanGroup.GAP
    val plans = groups.getValue(group)
    val palette = currentKaiXuPalette

    DetailPanes(
        side = {
            DetailTotal(if (stats.gaps.isEmpty()) "工时状态" else "还需安排", stats.valueFor(ExecutionPage.WORKLOAD))
            groups.forEach { (option, items) ->
                SideChoice(option.label, items.size.toString(), group == option, "execution-plan-$option") {
                    lastEdited = null
                    selected = option
                }
            }
        },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val expanded = maxWidth >= 550.dp && group != PlanGroup.UNKNOWN
            Column(Modifier.fillMaxSize()) {
                if (plans.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 4.dp, bottom = 10.dp)) {
                        Text("任务", Modifier.weight(1f), color = palette.muted, style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold))
                        if (expanded) {
                            for (column in listOf("预估", "完成", "已排")) {
                                Text(column, Modifier.width(60.dp), textAlign = TextAlign.End, color = palette.muted, style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold))
                            }
                        }
                        Text(
                            text = when (group) {
                                PlanGroup.GAP -> "待排"
                                PlanGroup.UNKNOWN -> "已排"
                                PlanGroup.COVERED -> "覆盖情况"
                            },
                            modifier = Modifier.width(108.dp),
                            textAlign = TextAlign.End,
                            color = palette.muted,
                            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                        )
                        if (editable) Spacer(Modifier.width(80.dp))
                    }
                    DesktopHairlineDivider()
                    Spacer(Modifier.height(6.dp))
                }
                key(group) {
                    DetailList(
                        values = plans,
                        id = { it.task.id },
                        empty = if (stats.plans.isEmpty()) "暂无未完成任务" else "此分类暂无任务",
                        focusId = lastEdited,
                    ) { plan ->
                        PlanRow(
                            plan = plan,
                            now = stats.nowMillis,
                            editable = editable,
                            expanded = expanded,
                            onPlan = { id ->
                                lastEdited = id
                                onPlan(id)
                            },
                            onOpen = onOpen,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanRow(
    plan: TaskPlan,
    now: Long,
    editable: Boolean,
    expanded: Boolean,
    onPlan: (String) -> Unit,
    onOpen: (LocalRecordTarget) -> Unit,
) {
    val palette = currentKaiXuPalette
    val task = plan.task
    val work = plan.work
    val deadline = RecordTimeFormatter.formatDeadline(task.deadline, false, now)
    val remaining = work.remainingMinutes
    val value = when {
        remaining == null -> workTime(work.scheduledMinutes)
        remaining > 0 -> if (expanded) remaining.toString() else workTime(remaining.toLong())
        work.excessMinutes > 0 -> "超出 ${work.excessMinutes} 分"
        else -> "已覆盖"
    }

    WorkspacePorcelainCard(
        accent = if (deadline?.isOverdue == true) palette.liveAccent else palette.primary,
        cornerRadius = 11.dp,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .testTag("execution-task-${task.id}")
                .desktopInteractive(remember { MutableInteractionSource() }, pressScale = .992f) {
                    onOpen(LocalRecordTarget(RecordKind.TASK, task.id))
                },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = task.title,
                style = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold),
                color = palette.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (deadline != null) {
                Text(
                    text = deadline.label,
                    style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                    color = if (deadline.isOverdue) palette.liveAccent else palette.muted,
                )
            }
            if (!expanded) {
                Text(
                    text = listOfNotNull(
                        work.estimateMinutes?.let { "预估 $it 分" },
                        "完成 ${work.completedMinutes} 分",
                        remaining?.let { "已排 ${work.scheduledMinutes} 分" },
                    ).joinToString(" · "),
                    style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                    color = palette.muted,
                )
            }
        }
        if (expanded) {
            listOf(work.estimateMinutes?.toLong(), work.completedMinutes, work.scheduledMinutes).forEach { colVal ->
                Text(
                    text = colVal?.toString() ?: "—",
                    modifier = Modifier.width(60.dp),
                    textAlign = TextAlign.End,
                    style = TextStyle(fontSize = 13.5.sp, fontFeatureSettings = "tnum"),
                    color = palette.muted,
                )
            }
        }
        Text(
            text = value,
            modifier = Modifier.width(108.dp).testTag("execution-gap-${task.id}"),
            textAlign = TextAlign.End,
            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
            color = if (remaining == 0 && work.excessMinutes == 0L) palette.sessionAccent else palette.ink,
        )
        if (editable) {
            Box(Modifier.width(72.dp), contentAlignment = Alignment.CenterEnd) {
                if (plan.pastDeadline(now) && remaining != 0) {
                    DesktopPillButton(
                        text = "看任务",
                        onClick = { onOpen(LocalRecordTarget(RecordKind.TASK, task.id)) },
                        modifier = Modifier.testTag("execution-deadline-${task.id}"),
                        tone = DesktopPillTone.SOFT,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    )
                } else {
                    DesktopPillButton(
                        text = if (remaining != null && remaining > 0) "补齐" else "排期",
                        onClick = { onPlan(task.id) },
                        modifier = Modifier.testTag("execution-schedule-${task.id}"),
                        tone = DesktopPillTone.SOFT,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}
