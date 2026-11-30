package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskWorkspaceFilter

/**
 * 右侧可折叠工作抽屉：
 * - 常态（TASK_LIST）：简洁展示任务清单（未完成 / 已完成 + 组合筛选下拉菜单），移除重复关闭与底部输入栏；
 * - 交互态（EDITOR）：原地平滑切换为「新建 / 详情编辑」面板，保持左侧日历时间流全程可见。
 */
@Composable
internal fun CalendarSideDrawer(
    drawerMode: CalendarDrawerMode,
    tasks: List<CalendarTaskCardModel>,
    taskBucket: CalendarTaskBucket,
    taskFilterCriteria: CalendarTaskFilterCriteria,
    searchKeyword: String,
    workspaces: List<CalendarWorkspaceChipModel>,
    editorDraft: CalendarEditorDraft,
    canOpenFullRecord: Boolean,
    onTaskBucketChange: (CalendarTaskBucket) -> Unit,
    onTaskFilterCriteriaChange: (CalendarTaskFilterCriteria) -> Unit,
    onSearchKeywordChange: (String) -> Unit,
    onToggleTaskComplete: (String) -> Unit,
    onOpenTaskEditor: (CalendarTaskCardModel) -> Unit,
    onScheduleTask: (CalendarTaskCardModel) -> Unit,
    onStartCreateTask: () -> Unit,
    onEditorDraftChange: (CalendarEditorDraft) -> Unit,
    onEditorBackToList: () -> Unit,
    onEditorSave: () -> Unit,
    onOpenFullRecord: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CalendarPanelSurface(
        modifier = modifier.testTag("schedule-side-drawer"),
    ) {
        AnimatedContent(
            targetState = drawerMode,
            transitionSpec = {
                val toEditor = targetState == CalendarDrawerMode.EDITOR
                (fadeIn(tween(180)) + slideInHorizontally(tween(210)) { if (toEditor) it / 5 else -it / 5 })
                    .togetherWith(
                        fadeOut(tween(140)) + slideOutHorizontally(tween(170)) { if (toEditor) -it / 5 else it / 5 },
                    )
            },
            label = "drawer-mode-transition",
        ) { activeMode ->
            when (activeMode) {
                CalendarDrawerMode.TASK_LIST -> TaskDrawerListContent(
                    tasks = tasks,
                    bucket = taskBucket,
                    filterCriteria = taskFilterCriteria,
                    workspaces = workspaces,
                    keyword = searchKeyword,
                    onBucketChange = onTaskBucketChange,
                    onFilterCriteriaChange = onTaskFilterCriteriaChange,
                    onKeywordChange = onSearchKeywordChange,
                    onToggleComplete = onToggleTaskComplete,
                    onClickTask = onOpenTaskEditor,
                    onScheduleTask = onScheduleTask,
                    onStartCreateTask = onStartCreateTask,
                )
                CalendarDrawerMode.EDITOR -> InlineEditorContent(
                    draft = editorDraft,
                    workspaces = workspaces,
                    canOpenFullRecord = canOpenFullRecord,
                    onDraftChange = onEditorDraftChange,
                    onBack = onEditorBackToList,
                    onSave = onEditorSave,
                    onOpenFullRecord = onOpenFullRecord,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskDrawerListContent(
    tasks: List<CalendarTaskCardModel>,
    bucket: CalendarTaskBucket,
    filterCriteria: CalendarTaskFilterCriteria,
    workspaces: List<CalendarWorkspaceChipModel>,
    keyword: String,
    onBucketChange: (CalendarTaskBucket) -> Unit,
    onFilterCriteriaChange: (CalendarTaskFilterCriteria) -> Unit,
    onKeywordChange: (String) -> Unit,
    onToggleComplete: (String) -> Unit,
    onClickTask: (CalendarTaskCardModel) -> Unit,
    onScheduleTask: (CalendarTaskCardModel) -> Unit,
    onStartCreateTask: () -> Unit,
) {
    val listState = rememberLazyListState()
    var filterMenuOpen by remember { mutableStateOf(false) }
    val density = LocalDensity.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("schedule-drawer-task-list"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 抽屉顶栏（仅保留标题计数与快捷新建，移除重复关闭叉号）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "任务清单",
                    style = CalendarWorkspaceStyle.HeaderTitleStyle.copy(fontSize = 16.sp),
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(CalendarWorkspaceStyle.PillTrackBg)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "${tasks.size}",
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        color = CalendarWorkspaceStyle.Muted,
                    )
                }
            }

            DrawerHeaderCircleButton(
                tag = "schedule-drawer-new-task",
                description = "新建任务",
                onClick = onStartCreateTask,
            ) {
                CalendarPlusGlyph(color = CalendarWorkspaceStyle.FixedEventAccent, modifier = Modifier.size(11.dp))
            }
        }

        // 搜索胶囊
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(CalendarWorkspaceStyle.CardSurface)
                .border(1.dp, CalendarWorkspaceStyle.CardBorderTop, RoundedCornerShape(999.dp))
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            CalendarSearchGlyph(color = CalendarWorkspaceStyle.AxisText, modifier = Modifier.size(13.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (keyword.isEmpty()) {
                    Text(
                        text = "搜索任务…",
                        style = DrawerInputStyle,
                        color = CalendarWorkspaceStyle.AxisText,
                    )
                }
                BasicTextField(
                    value = keyword,
                    onValueChange = onKeywordChange,
                    singleLine = true,
                    textStyle = DrawerInputStyle,
                    cursorBrush = SolidColor(CalendarWorkspaceStyle.FixedEventAccent),
                    modifier = Modifier.fillMaxWidth().testTag("schedule-task-search"),
                )
            }
            if (keyword.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onKeywordChange("") },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    CalendarCloseGlyph(color = CalendarWorkspaceStyle.Muted, modifier = Modifier.size(8.dp))
                }
            }
        }

        // 三段分类与筛选栏：[ 未完成 | 已完成 ] + [ 筛选 ▾ ] 下拉菜单
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 主分类切换：未完成 / 已完成
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(CalendarWorkspaceStyle.PillTrackBg)
                    .border(1.dp, CalendarWorkspaceStyle.CardBorderTop, RoundedCornerShape(999.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                for ((itemBucket, label, tag) in listOf(
                    Triple(CalendarTaskBucket.INCOMPLETE, "未完成", "schedule-task-bucket-incomplete"),
                    Triple(CalendarTaskBucket.COMPLETED, "已完成", "schedule-task-bucket-completed"),
                )) {
                    val selected = bucket == itemBucket
                    val bg by animateColorAsState(
                        targetValue = if (selected) Color.White else Color.Transparent,
                        animationSpec = tween(150),
                        label = "bucket-bg-$tag",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (selected) CalendarWorkspaceStyle.Text else CalendarWorkspaceStyle.Muted,
                        animationSpec = tween(150),
                        label = "bucket-fg-$tag",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .background(bg)
                            .then(
                                if (selected) Modifier.border(.8.dp, CalendarWorkspaceStyle.CardBorderBottom, RoundedCornerShape(999.dp))
                                else Modifier,
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                                onClick = { onBucketChange(itemBucket) },
                            )
                            .testTag(tag),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = CalendarWorkspaceStyle.SmallPillTextStyle,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = fg,
                            maxLines = 1,
                        )
                    }
                }
            }

            // 下拉筛选触发胶囊
            Box {
                val hasFilters = !filterCriteria.isDefault
                val triggerBg by animateColorAsState(
                    targetValue = when {
                        filterMenuOpen -> CalendarWorkspaceStyle.FixedEventTint
                        hasFilters -> CalendarWorkspaceStyle.FixedEventTint
                        else -> CalendarWorkspaceStyle.CardSurface
                    },
                    animationSpec = tween(150),
                    label = "filter-trigger-bg",
                )
                val triggerBorder by animateColorAsState(
                    targetValue = if (filterMenuOpen || hasFilters) {
                        CalendarWorkspaceStyle.FixedEventAccent.copy(alpha = .36f)
                    } else {
                        CalendarWorkspaceStyle.CardBorderTop
                    },
                    animationSpec = tween(150),
                    label = "filter-trigger-bd",
                )
                val triggerFg by animateColorAsState(
                    targetValue = if (filterMenuOpen || hasFilters) {
                        CalendarWorkspaceStyle.FixedEventAccent
                    } else {
                        CalendarWorkspaceStyle.Muted
                    },
                    animationSpec = tween(150),
                    label = "filter-trigger-fg",
                )

                Row(
                    modifier = Modifier
                        .height(30.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(triggerBg)
                        .border(1.dp, triggerBorder, RoundedCornerShape(999.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = { filterMenuOpen = !filterMenuOpen },
                        )
                        .padding(horizontal = 10.dp)
                        .testTag("schedule-task-filter-trigger"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    CalendarFilterGlyph(color = triggerFg, modifier = Modifier.size(12.dp))
                    Text(
                        text = "筛选",
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        fontWeight = if (hasFilters || filterMenuOpen) FontWeight.SemiBold else FontWeight.Medium,
                        color = triggerFg,
                    )
                    if (hasFilters) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(CalendarWorkspaceStyle.FixedEventAccent)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = filterCriteria.activeCount.toString(),
                                style = TextStyle(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                            )
                        }
                    }
                    CalendarDownChevronGlyph(color = triggerFg, modifier = Modifier.size(10.dp))
                }

                if (filterMenuOpen) {
                    val yOffset = with(density) { 36.dp.roundToPx() }
                    Popup(
                        alignment = Alignment.TopEnd,
                        offset = IntOffset(0, yOffset),
                        onDismissRequest = { filterMenuOpen = false },
                        properties = PopupProperties(focusable = true),
                    ) {
                        TaskFilterDropdownCard(
                            criteria = filterCriteria,
                            workspaces = workspaces,
                            onChange = onFilterCriteriaChange,
                            onDismiss = { filterMenuOpen = false },
                        )
                    }
                }
            }
        }

        // 仅当存在生效的附加筛选条件时显示可一键清除的摘要胶囊条
        AnimatedVisibility(
            visible = !filterCriteria.isDefault,
            enter = fadeIn(tween(150)) + expandVertically(tween(170)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(150)),
        ) {
            ActiveFilterChipsRow(
                criteria = filterCriteria,
                workspaces = workspaces,
                onChange = onFilterCriteriaChange,
            )
        }

        // 任务列表主体（底部快速录入已移除，释放完整列表纵向空间）
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tasks.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (bucket == CalendarTaskBucket.COMPLETED) "暂无已完成任务" else "当前条件下暂无未完成任务",
                        style = CalendarWorkspaceStyle.CardMetaStyle,
                        color = CalendarWorkspaceStyle.AxisText,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 2.dp),
                ) {
                    items(tasks, key = { it.id }) { task ->
                        DrawerTaskCard(
                            task = task,
                            onToggleComplete = { onToggleComplete(task.id) },
                            onClick = { onClickTask(task) },
                            onSchedule = { onScheduleTask(task) },
                        )
                    }
                }
                VerticalScrollbar(
                    adapter = rememberScrollbarAdapter(listState),
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    style = ScrollbarStyle(
                        minimalHeight = 28.dp,
                        thickness = 4.dp,
                        shape = RoundedCornerShape(999.dp),
                        hoverDurationMillis = 300,
                        unhoverColor = CalendarWorkspaceStyle.AxisText.copy(alpha = .24f),
                        hoverColor = CalendarWorkspaceStyle.Muted.copy(alpha = .45f),
                    ),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskFilterDropdownCard(
    criteria: CalendarTaskFilterCriteria,
    workspaces: List<CalendarWorkspaceChipModel>,
    onChange: (CalendarTaskFilterCriteria) -> Unit,
    onDismiss: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = Modifier
            .width(304.dp)
            .shadow(
                elevation = 10.dp,
                shape = shape,
                clip = false,
                ambientColor = CalendarWorkspaceStyle.CardShadow.copy(alpha = .08f),
                spotColor = CalendarWorkspaceStyle.CardShadow.copy(alpha = .16f),
            )
            .testTag("schedule-task-filter-popup"),
        shape = shape,
        color = Color.White,
        border = BorderStroke(1.dp, CalendarWorkspaceStyle.CardBorderBottom),
    ) {
        Column(
            modifier = Modifier
                .padding(14.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "筛选条件",
                    style = CalendarWorkspaceStyle.CardTitleStyle.copy(fontSize = 13.5.sp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!criteria.isDefault) {
                        Text(
                            text = "重置",
                            style = CalendarWorkspaceStyle.SmallPillTextStyle,
                            color = CalendarWorkspaceStyle.HighlightOngoing,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                    onClick = { onChange(CalendarTaskFilterCriteria()) },
                                )
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                .testTag("schedule-task-filter-reset"),
                        )
                    }
                    Text(
                        text = "完成",
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        color = CalendarWorkspaceStyle.FixedEventAccent,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = onDismiss,
                            )
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                            .testTag("schedule-task-filter-done"),
                    )
                }
            }

            // 按工作区筛选
            EditorFieldBlock(label = "工作区") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DropdownFilterPill(
                        label = "全部",
                        selected = criteria.workspaceFilter == TaskWorkspaceFilter.All,
                        tag = "schedule-task-ws-all",
                        onClick = { onChange(criteria.copy(workspaceFilter = TaskWorkspaceFilter.All)) },
                    )
                    DropdownFilterPill(
                        label = "独立事项",
                        selected = criteria.workspaceFilter == TaskWorkspaceFilter.Standalone,
                        tag = "schedule-task-ws-standalone",
                        onClick = { onChange(criteria.copy(workspaceFilter = TaskWorkspaceFilter.Standalone)) },
                    )
                    for (ws in workspaces) {
                        val target = TaskWorkspaceFilter.Workspace(ws.id)
                        DropdownFilterPill(
                            label = ws.name + if (ws.isArchived) "（归档）" else "",
                            selected = criteria.workspaceFilter == target,
                            tag = "schedule-task-ws-${ws.id}",
                            onClick = { onChange(criteria.copy(workspaceFilter = target)) },
                        )
                    }
                }
            }

            // 按截止日期筛选
            EditorFieldBlock(label = "截止日期") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (option in CalendarTaskDeadlineOption.entries) {
                        DropdownFilterPill(
                            label = option.label,
                            selected = criteria.deadlineOption == option,
                            tag = "schedule-task-due-${option.name.lowercase()}",
                            onClick = { onChange(criteria.copy(deadlineOption = option)) },
                        )
                    }
                }
            }

            // 按排期状态筛选
            EditorFieldBlock(label = "排期状态") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (option in CalendarTaskScheduleOption.entries) {
                        DropdownFilterPill(
                            label = option.label,
                            selected = criteria.scheduleOption == option,
                            tag = "schedule-task-sched-${option.name.lowercase()}",
                            onClick = { onChange(criteria.copy(scheduleOption = option)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DropdownFilterPill(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.CardSurface,
        animationSpec = tween(130),
        label = "dd-bg-$tag",
    )
    val border by animateColorAsState(
        targetValue = if (selected) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.CardBorderTop,
        animationSpec = tween(130),
        label = "dd-bd-$tag",
    )
    Box(
        modifier = Modifier
            .height(26.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = CalendarWorkspaceStyle.SmallPillTextStyle,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else CalendarWorkspaceStyle.Muted,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveFilterChipsRow(
    criteria: CalendarTaskFilterCriteria,
    workspaces: List<CalendarWorkspaceChipModel>,
    onChange: (CalendarTaskFilterCriteria) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().testTag("schedule-task-active-filters"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (val wsFilter = criteria.workspaceFilter) {
            TaskWorkspaceFilter.All -> Unit
            TaskWorkspaceFilter.Standalone -> ActiveFilterSummaryPill("独立事项") {
                onChange(criteria.copy(workspaceFilter = TaskWorkspaceFilter.All))
            }
            is TaskWorkspaceFilter.Workspace -> {
                val name = workspaces.firstOrNull { it.id == wsFilter.workspaceId }?.name ?: "工作区"
                ActiveFilterSummaryPill(name) {
                    onChange(criteria.copy(workspaceFilter = TaskWorkspaceFilter.All))
                }
            }
        }
        if (criteria.deadlineOption != CalendarTaskDeadlineOption.ALL) {
            ActiveFilterSummaryPill(criteria.deadlineOption.label) {
                onChange(criteria.copy(deadlineOption = CalendarTaskDeadlineOption.ALL))
            }
        }
        if (criteria.scheduleOption != CalendarTaskScheduleOption.ALL) {
            ActiveFilterSummaryPill(criteria.scheduleOption.label) {
                onChange(criteria.copy(scheduleOption = CalendarTaskScheduleOption.ALL))
            }
        }
    }
}

@Composable
private fun ActiveFilterSummaryPill(
    label: String,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(23.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(CalendarWorkspaceStyle.FixedEventTint)
            .border(.8.dp, CalendarWorkspaceStyle.FixedEventAccent.copy(alpha = .28f), RoundedCornerShape(999.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClear,
            )
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = label,
            style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
            color = CalendarWorkspaceStyle.FixedEventAccent,
            maxLines = 1,
        )
        CalendarCloseGlyph(color = CalendarWorkspaceStyle.FixedEventAccent.copy(alpha = .78f), modifier = Modifier.size(7.dp))
    }
}

@Composable
private fun DrawerTaskCard(
    task: CalendarTaskCardModel,
    onToggleComplete: () -> Unit,
    onClick: () -> Unit,
    onSchedule: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scale by animateFloatAsState(
        targetValue = if (hovered) 1.012f else 1f,
        animationSpec = spring(dampingRatio = .80f, stiffness = 300f),
        label = "task-hover-${task.id}",
    )
    val shape = RoundedCornerShape(16.dp)
    val borderColor by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.FixedEventAccent.copy(alpha = .30f) else CalendarWorkspaceStyle.CardBorderTop,
        animationSpec = tween(140),
        label = "task-bd-${task.id}",
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(
                elevation = if (hovered) 4.dp else 1.5.dp,
                shape = shape,
                clip = false,
                ambientColor = CalendarWorkspaceStyle.CardShadow.copy(alpha = .06f),
                spotColor = CalendarWorkspaceStyle.CardShadow.copy(alpha = .10f),
            )
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .testTag("schedule-task-${task.id}"),
        shape = shape,
        color = CalendarWorkspaceStyle.CardSurface,
        border = BorderStroke(1.dp, borderColor),
    ) {
        val cornerPx = with(LocalDensity.current) { 16.dp.toPx() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind { drawFrostedCardSurface(cornerRadiusPx = cornerPx) }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val checkBg by animateColorAsState(
                targetValue = if (task.isCompleted) CalendarWorkspaceStyle.FixedEventAccent else Color.White,
                animationSpec = tween(150),
                label = "task-check-bg-${task.id}",
            )
            Box(
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(18.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(checkBg)
                    .border(
                        1.2.dp,
                        if (task.isCompleted) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.CardBorderBottom,
                        RoundedCornerShape(6.dp),
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Checkbox,
                        onClick = onToggleComplete,
                    )
                    .testTag("schedule-task-check-${task.id}"),
                contentAlignment = Alignment.Center,
            ) {
                if (task.isCompleted) {
                    CalendarCheckGlyph(color = Color.White, modifier = Modifier.size(11.dp))
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (task.priority == TaskPriority.HIGH && !task.isCompleted) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .background(CalendarWorkspaceStyle.HighlightOngoing, CircleShape),
                        )
                    }
                    Text(
                        text = task.title,
                        style = CalendarWorkspaceStyle.CardTitleStyle.copy(
                            textDecoration = if (task.isCompleted) TextDecoration.LineThrough else TextDecoration.None,
                        ),
                        color = if (task.isCompleted) CalendarWorkspaceStyle.AxisText else CalendarWorkspaceStyle.Text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        task.workspaceName?.let { ws ->
                            MiniTagPill(
                                text = ws,
                                bg = Color.White,
                                fg = CalendarWorkspaceStyle.Muted,
                            )
                        }
                        if (task.deadlineDate != null || task.isOverdue) {
                            MiniTagPill(
                                text = task.deadlineLabel,
                                bg = if (task.isOverdue) CalendarWorkspaceStyle.HighlightOngoingTint else CalendarWorkspaceStyle.PillTrackBg,
                                fg = if (task.isOverdue) CalendarWorkspaceStyle.HighlightOngoing else CalendarWorkspaceStyle.Muted,
                            )
                        }
                        if (task.isScheduled) {
                            MiniTagPill(
                                text = "已排 ${task.activeSessionCount} 段",
                                bg = CalendarWorkspaceStyle.WorkSessionTint,
                                fg = CalendarWorkspaceStyle.WorkSessionAccent,
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = !task.isCompleted && (hovered || !task.isScheduled),
                        enter = fadeIn(tween(120)),
                        exit = fadeOut(tween(120)),
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(CalendarWorkspaceStyle.FixedEventTint)
                                .border(.8.dp, CalendarWorkspaceStyle.FixedEventAccent.copy(alpha = .28f), RoundedCornerShape(999.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                    onClick = onSchedule,
                                )
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                                .testTag("schedule-task-schedule-${task.id}"),
                        ) {
                            Text(
                                text = "排期",
                                style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                color = CalendarWorkspaceStyle.FixedEventAccent,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniTagPill(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 抽屉交互态：新建或查看/编辑任务、固定事件、个人工作时段。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineEditorContent(
    draft: CalendarEditorDraft,
    workspaces: List<CalendarWorkspaceChipModel>,
    canOpenFullRecord: Boolean,
    onDraftChange: (CalendarEditorDraft) -> Unit,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onOpenFullRecord: () -> Unit,
) {
    val headerTitle = when {
        draft.isCreating -> "新建事项"
        draft.kind == CalendarEditorKind.TASK -> "编辑任务"
        draft.kind == CalendarEditorKind.FIXED_EVENT -> "编辑固定事件"
        else -> "个人工作时段"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("schedule-drawer-editor"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .height(28.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(CalendarWorkspaceStyle.PillTrackBg)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onBack,
                    )
                    .padding(horizontal = 10.dp)
                    .testTag("schedule-editor-back"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                CalendarArrowGlyph(forward = false, color = CalendarWorkspaceStyle.Muted, modifier = Modifier.size(11.dp))
                Text(
                    text = "任务列表",
                    style = CalendarWorkspaceStyle.SmallPillTextStyle,
                    color = CalendarWorkspaceStyle.Muted,
                )
            }

            if (canOpenFullRecord && !draft.isCreating) {
                Row(
                    modifier = Modifier
                        .height(28.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(CalendarWorkspaceStyle.CardSurface)
                        .border(1.dp, CalendarWorkspaceStyle.CardBorderTop, RoundedCornerShape(999.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = onOpenFullRecord,
                        )
                        .padding(horizontal = 9.dp)
                        .testTag("schedule-editor-open-record"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "完整详情",
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        color = CalendarWorkspaceStyle.FixedEventAccent,
                        fontWeight = FontWeight.SemiBold,
                    )
                    CalendarExternalArrowGlyph(
                        color = CalendarWorkspaceStyle.FixedEventAccent,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }
        }

        Text(
            text = headerTitle,
            style = CalendarWorkspaceStyle.HeaderTitleStyle.copy(fontSize = 17.sp),
        )

        if (draft.isCreating) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(CalendarWorkspaceStyle.PillTrackBg)
                    .border(1.dp, CalendarWorkspaceStyle.CardBorderTop, RoundedCornerShape(999.dp))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                for ((kind, label, tag) in listOf(
                    Triple(CalendarEditorKind.TASK, "任务", "schedule-editor-kind-task"),
                    Triple(CalendarEditorKind.FIXED_EVENT, "固定事件", "schedule-editor-kind-event"),
                    Triple(CalendarEditorKind.WORK_SESSION, "个人时段", "schedule-editor-kind-session"),
                )) {
                    val selected = draft.kind == kind
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (selected) Color.White else Color.Transparent)
                            .then(
                                if (selected) Modifier.border(.8.dp, CalendarWorkspaceStyle.CardBorderBottom, RoundedCornerShape(999.dp))
                                else Modifier,
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                                onClick = { onDraftChange(draft.copy(kind = kind)) },
                            )
                            .testTag(tag),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = CalendarWorkspaceStyle.SmallPillTextStyle,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) CalendarWorkspaceStyle.Text else CalendarWorkspaceStyle.Muted,
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            draft.readOnlyHint?.let { hint ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CalendarWorkspaceStyle.SharedEventTint)
                        .border(1.dp, CalendarWorkspaceStyle.SharedEventAccent.copy(alpha = .24f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = hint,
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        color = CalendarWorkspaceStyle.SharedEventAccent,
                    )
                }
            }

            EditorFieldBlock(label = "名称") {
                EditorTextInput(
                    value = draft.title,
                    placeholder = when (draft.kind) {
                        CalendarEditorKind.TASK -> "输入任务标题…"
                        CalendarEditorKind.FIXED_EVENT -> "输入课程、会议或事件名…"
                        CalendarEditorKind.WORK_SESSION -> "输入专注安排内容…"
                    },
                    tag = "schedule-editor-title",
                    onValueChange = { onDraftChange(draft.copy(title = it)) },
                )
            }

            if (draft.kind == CalendarEditorKind.WORK_SESSION && draft.linkedTaskTitle != null) {
                EditorFieldBlock(label = "关联任务") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(CalendarWorkspaceStyle.WorkSessionTint)
                            .border(1.dp, CalendarWorkspaceStyle.WorkSessionAccent.copy(alpha = .22f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CalendarKindGlyph(
                            type = CalendarGlyphType.SESSION_PILL,
                            color = CalendarWorkspaceStyle.WorkSessionAccent,
                            modifier = Modifier.size(10.dp, 6.dp),
                        )
                        Text(
                            text = draft.linkedTaskTitle,
                            style = CalendarWorkspaceStyle.PillTextStyle,
                            color = CalendarWorkspaceStyle.WorkSessionAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            when (draft.kind) {
                CalendarEditorKind.TASK -> {
                    EditorFieldBlock(label = "截止要求（可选）") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.weight(1.3f)) {
                                EditorTextInput(
                                    value = draft.deadlineDateText,
                                    placeholder = "YYYY-MM-DD",
                                    tag = "schedule-editor-deadline-date",
                                    onValueChange = { onDraftChange(draft.copy(deadlineDateText = it)) },
                                )
                            }
                            Box(Modifier.weight(1f)) {
                                EditorTextInput(
                                    value = draft.deadlineTimeText,
                                    placeholder = "HH:mm",
                                    tag = "schedule-editor-deadline-time",
                                    onValueChange = { onDraftChange(draft.copy(deadlineTimeText = it)) },
                                )
                            }
                        }
                    }

                    EditorFieldBlock(label = "预计时长") {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (mins in listOf(30, 45, 60, 90)) {
                                val selected = draft.estimatedMinutes == mins
                                EditorChoicePill(
                                    label = "${mins}m",
                                    selected = selected,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        onDraftChange(
                                            draft.copy(estimatedMinutes = if (selected) null else mins),
                                        )
                                    },
                                )
                            }
                        }
                    }

                    EditorFieldBlock(label = "优先级") {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((p, label) in listOf(
                                TaskPriority.LOW to "低",
                                TaskPriority.NORMAL to "普通",
                                TaskPriority.HIGH to "高",
                            )) {
                                EditorChoicePill(
                                    label = label,
                                    selected = draft.priority == p,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onDraftChange(draft.copy(priority = p)) },
                                )
                            }
                        }
                    }
                }

                CalendarEditorKind.FIXED_EVENT, CalendarEditorKind.WORK_SESSION -> {
                    EditorFieldBlock(label = "日期与起止时间") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            EditorTextInput(
                                value = draft.date,
                                placeholder = "YYYY-MM-DD",
                                tag = "schedule-editor-date",
                                onValueChange = { onDraftChange(draft.copy(date = it)) },
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(Modifier.weight(1f)) {
                                    EditorTextInput(
                                        value = draft.startTimeText,
                                        placeholder = "09:00",
                                        tag = "schedule-editor-start",
                                        onValueChange = { onDraftChange(draft.copy(startTimeText = it)) },
                                    )
                                }
                                Text("–", style = CalendarWorkspaceStyle.HeaderSubStyle)
                                Box(Modifier.weight(1f)) {
                                    EditorTextInput(
                                        value = draft.endTimeText,
                                        placeholder = "10:00",
                                        tag = "schedule-editor-end",
                                        onValueChange = { onDraftChange(draft.copy(endTimeText = it)) },
                                    )
                                }
                            }
                        }
                    }

                    if (draft.kind == CalendarEditorKind.FIXED_EVENT) {
                        EditorFieldBlock(label = "每周重复") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    EditorChoicePill(
                                        label = if (draft.repeatEnabled) "已开启每周重复" else "不重复（单次）",
                                        selected = draft.repeatEnabled,
                                        onClick = { onDraftChange(draft.copy(repeatEnabled = !draft.repeatEnabled)) },
                                    )
                                }
                                AnimatedVisibility(visible = draft.repeatEnabled) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        val labels = listOf(1 to "一", 2 to "二", 3 to "三", 4 to "四", 5 to "五", 6 to "六", 7 to "日")
                                        for ((dayVal, label) in labels) {
                                            val chosen = dayVal in draft.repeatWeekdays
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (chosen) CalendarWorkspaceStyle.FixedEventAccent
                                                        else CalendarWorkspaceStyle.CardSurface,
                                                    )
                                                    .border(
                                                        1.dp,
                                                        if (chosen) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.CardBorderTop,
                                                        CircleShape,
                                                    )
                                                    .clickable(
                                                        interactionSource = remember { MutableInteractionSource() },
                                                        indication = null,
                                                        onClick = {
                                                            val next = if (chosen) draft.repeatWeekdays - dayVal else draft.repeatWeekdays + dayVal
                                                            onDraftChange(draft.copy(repeatWeekdays = next))
                                                        },
                                                    ),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = label,
                                                    style = CalendarWorkspaceStyle.SmallPillTextStyle,
                                                    color = if (chosen) Color.White else CalendarWorkspaceStyle.Muted,
                                                    fontWeight = FontWeight.SemiBold,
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

            EditorFieldBlock(label = "工作区归属") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    EditorChoicePill(
                        label = "独立事项",
                        selected = draft.workspaceId == null,
                        onClick = { onDraftChange(draft.copy(workspaceId = null)) },
                    )
                    for (ws in workspaces.filterNot { it.isArchived }) {
                        EditorChoicePill(
                            label = ws.name,
                            selected = draft.workspaceId == ws.id,
                            onClick = { onDraftChange(draft.copy(workspaceId = ws.id)) },
                        )
                    }
                }
            }

            EditorFieldBlock(label = "备注（选填）") {
                EditorTextInput(
                    value = draft.description,
                    placeholder = "补充地点、参考资料或要点…",
                    singleLine = false,
                    tag = "schedule-editor-description",
                    onValueChange = { onDraftChange(draft.copy(description = it)) },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(CalendarWorkspaceStyle.PillTrackBg)
                    .border(1.dp, CalendarWorkspaceStyle.CardBorderTop, RoundedCornerShape(999.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onBack,
                    )
                    .testTag("schedule-editor-cancel"),
                contentAlignment = Alignment.Center,
            ) {
                Text("取消", style = CalendarWorkspaceStyle.PillTextStyle, color = CalendarWorkspaceStyle.Muted)
            }

            val canSave = draft.title.isNotBlank() && draft.readOnlyHint == null
            Box(
                modifier = Modifier
                    .weight(1.4f)
                    .height(36.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (canSave) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.PillTrackBg)
                    .clickable(
                        enabled = canSave,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onSave,
                    )
                    .testTag("schedule-editor-save"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (draft.isCreating) "确认添加" else "保存",
                    style = CalendarWorkspaceStyle.PillTextStyle,
                    fontWeight = FontWeight.SemiBold,
                    color = if (canSave) Color.White else CalendarWorkspaceStyle.AxisText,
                )
            }
        }
    }
}

@Composable
private fun DrawerHeaderCircleButton(
    tag: String,
    description: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(CalendarWorkspaceStyle.CardSurface)
            .border(1.dp, CalendarWorkspaceStyle.CardBorderTop, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = description }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun EditorFieldBlock(
    label: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label,
            style = CalendarWorkspaceStyle.SmallPillTextStyle,
            color = CalendarWorkspaceStyle.Muted,
            fontWeight = FontWeight.SemiBold,
        )
        content()
    }
}

@Composable
private fun EditorTextInput(
    value: String,
    placeholder: String,
    tag: String,
    singleLine: Boolean = true,
    onValueChange: (String) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (singleLine) Modifier.height(36.dp) else Modifier.heightIn(min = 66.dp))
            .clip(RoundedCornerShape(12.dp))
            .background(CalendarWorkspaceStyle.CardSurface)
            .border(1.dp, CalendarWorkspaceStyle.CardBorderTop, RoundedCornerShape(12.dp))
            .padding(horizontal = 11.dp, vertical = if (singleLine) 0.dp else 9.dp),
        contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                style = DrawerInputStyle,
                color = CalendarWorkspaceStyle.AxisText,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            textStyle = DrawerInputStyle,
            cursorBrush = SolidColor(CalendarWorkspaceStyle.FixedEventAccent),
            modifier = Modifier.fillMaxWidth().testTag(tag),
        )
    }
}

@Composable
private fun EditorChoicePill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.CardSurface,
        animationSpec = tween(140),
        label = "choice-bg-$label",
    )
    val border by animateColorAsState(
        targetValue = if (selected) CalendarWorkspaceStyle.FixedEventAccent else CalendarWorkspaceStyle.CardBorderTop,
        animationSpec = tween(140),
        label = "choice-bd-$label",
    )
    Box(
        modifier = modifier
            .height(28.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = CalendarWorkspaceStyle.SmallPillTextStyle,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else CalendarWorkspaceStyle.Muted,
            maxLines = 1,
        )
    }
}

private val DrawerInputStyle = TextStyle(
    fontSize = 12.5.sp,
    fontWeight = FontWeight.Medium,
    color = CalendarWorkspaceStyle.Text,
    fontFeatureSettings = "tnum",
)
