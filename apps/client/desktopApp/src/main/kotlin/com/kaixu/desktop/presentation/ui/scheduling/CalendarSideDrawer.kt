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
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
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
import com.kaixu.core.platform.CalendarDate
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RepeatUntilInput
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskWorkspaceFilter

/**
 * 右侧可折叠工作抽屉：
 * - 常态（TASK_LIST）：简洁展示任务清单（弹簧滑块切换「未完成 / 已完成」 + 组合筛选下拉菜单）；
 * - 交互态（EDITOR）：原地平滑切换为「新建 / 详情编辑」面板，同步联动全局高对比主题色。
 */
@Composable
internal fun CalendarSideDrawer(
    drawerMode: CalendarDrawerMode,
    tasks: List<CalendarTaskCardModel>,
    taskBucket: CalendarTaskBucket,
    taskFilterCriteria: CalendarTaskFilterCriteria,
    searchKeyword: String,
    workspaces: List<CalendarWorkspaceChipModel>,
    editor: CalendarDrawerEditor,
    availableTasks: List<CalendarTaskCardModel>,
    onTaskBucketChange: (CalendarTaskBucket) -> Unit,
    onTaskFilterCriteriaChange: (CalendarTaskFilterCriteria) -> Unit,
    onSearchKeywordChange: (String) -> Unit,
    onToggleTaskComplete: (CalendarTaskCardModel) -> Unit,
    onOpenTaskEditor: (CalendarTaskCardModel) -> Unit,
    onScheduleTask: (CalendarTaskCardModel) -> Unit,
    onStartCreateTask: () -> Unit,
    onEditorBackToList: () -> Unit,
    onEditorSave: () -> Unit,
    onOpenFullRecord: () -> Unit,
    weeklyContent: (@Composable () -> Unit)? = null,
    taskPlannerContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    CalendarPanelSurface(
        modifier = modifier.testTag("schedule-side-drawer"),
    ) {
        AnimatedContent(
            targetState = drawerMode,
            transitionSpec = {
                val forward = targetState != CalendarDrawerMode.TASK_LIST
                (fadeIn(tween(180)) + slideInHorizontally(tween(210)) { if (forward) it / 5 else -it / 5 })
                    .togetherWith(
                        fadeOut(tween(140)) + slideOutHorizontally(tween(170)) { if (forward) -it / 5 else it / 5 },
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
                    onPlanTask = editor::planTask,
                    onStartCreateTask = onStartCreateTask,
                )
                CalendarDrawerMode.EDITOR -> key(editor.draft.target, editor.draft.draftId) {
                    InlineEditorContent(
                        draft = editor.draft,
                        workspaces = workspaces,
                        availableTasks = availableTasks,
                        busy = editor.busy,
                        changed = editor.changed,
                        error = editor.error,
                        onDraftChange = editor::change,
                        onPlanDraft = editor::planDraft,
                        onManage = editor::manageSession,
                        onBack = onEditorBackToList,
                        onLeave = { editor.leave(onEditorBackToList) },
                        onSave = onEditorSave,
                        onOpenFullRecord = onOpenFullRecord,
                    )
                }
                CalendarDrawerMode.WEEKLY_PLANNER -> weeklyContent?.invoke()
                CalendarDrawerMode.TASK_PLANNER -> taskPlannerContent?.invoke()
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
    onToggleComplete: (CalendarTaskCardModel) -> Unit,
    onClickTask: (CalendarTaskCardModel) -> Unit,
    onScheduleTask: (CalendarTaskCardModel) -> Unit,
    onPlanTask: (CalendarTaskCardModel) -> Unit,
    onStartCreateTask: () -> Unit,
) {
    val listState = rememberLazyListState()
    var filterMenuOpen by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val palette = currentKaiXuPalette
    val inputStyle = TextStyle(
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Medium,
        color = palette.ink,
        fontFeatureSettings = "tnum",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("schedule-drawer-task-list"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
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
                    color = CalendarWorkspaceStyle.Text,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(CalendarWorkspaceStyle.PrimarySoft)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "${tasks.size}",
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        fontWeight = FontWeight.SemiBold,
                        color = CalendarWorkspaceStyle.PrimaryAccent,
                    )
                }
            }

            DrawerHeaderCircleButton(
                tag = "schedule-drawer-new-task",
                description = "新建任务",
                onClick = onStartCreateTask,
            ) { fx ->
                CalendarPlusGlyph(
                    color = CalendarWorkspaceStyle.PrimaryAccent,
                    modifier = Modifier
                        .size(11.dp)
                        .graphicsLayer { rotationZ = 90f * fx.hover },
                )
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
                        style = inputStyle,
                        color = CalendarWorkspaceStyle.AxisText,
                    )
                }
                BasicTextField(
                    value = keyword,
                    onValueChange = onKeywordChange,
                    singleLine = true,
                    textStyle = inputStyle,
                    cursorBrush = SolidColor(CalendarWorkspaceStyle.PrimaryAccent),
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

        // 三段分类与筛选栏：实体滑块 [ 未完成 | 已完成 ] + [ 筛选 ▾ ] 下拉菜单
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CalendarSlidingSegmentedPill(
                options = listOf(
                    Triple(CalendarTaskBucket.INCOMPLETE, "未完成", "schedule-task-bucket-incomplete"),
                    Triple(CalendarTaskBucket.COMPLETED, "已完成", "schedule-task-bucket-completed"),
                ),
                selected = bucket,
                onSelect = onBucketChange,
                modifier = Modifier.weight(1f),
                height = 30.dp,
                textStyle = CalendarWorkspaceStyle.SmallPillTextStyle,
            )

            Box {
                val filterFx = rememberCalendarPointerFx()
                val filterHovered = filterFx.isHovered
                val chevronAngle by animateFloatAsState(
                    targetValue = if (filterMenuOpen) 180f else 0f,
                    animationSpec = spring(dampingRatio = .82f, stiffness = 420f),
                    label = "filter-chevron-rot",
                )
                val hasFilters = !filterCriteria.isDefault
                val triggerBg by animateColorAsState(
                    targetValue = when {
                        filterMenuOpen || hasFilters || filterHovered -> CalendarWorkspaceStyle.PrimarySoft
                        else -> CalendarWorkspaceStyle.CardSurface
                    },
                    animationSpec = CalendarMotion.colorTween(180),
                    label = "filter-trigger-bg",
                )
                val triggerBorder by animateColorAsState(
                    targetValue = if (filterMenuOpen || hasFilters || filterHovered) {
                        CalendarWorkspaceStyle.PrimaryBorder
                    } else {
                        CalendarWorkspaceStyle.CardBorderTop
                    },
                    animationSpec = CalendarMotion.colorTween(180),
                    label = "filter-trigger-bd",
                )
                val triggerFg by animateColorAsState(
                    targetValue = if (filterMenuOpen || hasFilters || filterHovered) {
                        CalendarWorkspaceStyle.PrimaryAccent
                    } else {
                        CalendarWorkspaceStyle.Muted
                    },
                    animationSpec = CalendarMotion.colorTween(180),
                    label = "filter-trigger-fg",
                )
                val triggerShape = RoundedCornerShape(999.dp)

                Row(
                    modifier = Modifier
                        .calendarLift(
                            fx = filterFx,
                            shape = triggerShape,
                            shadowTint = CalendarWorkspaceStyle.PrimaryAccent,
                            lift = 1.dp,
                            hoverElevation = 5.dp,
                            pressScale = .95f,
                            hoverShadowAlpha = .20f,
                        )
                        .height(30.dp)
                        .clip(triggerShape)
                        .background(triggerBg)
                        .border(1.dp, triggerBorder, triggerShape)
                        .hoverable(filterFx.interaction)
                        .clickable(
                            interactionSource = filterFx.interaction,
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
                                .clip(triggerShape)
                                .background(CalendarWorkspaceStyle.PrimaryAccent)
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
                    CalendarDownChevronGlyph(
                        color = triggerFg,
                        modifier = Modifier
                            .size(10.dp)
                            .graphicsLayer { rotationZ = chevronAngle },
                    )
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
                            onToggleComplete = { onToggleComplete(task) },
                            onClick = { onClickTask(task) },
                            onSchedule = { onScheduleTask(task) },
                            onPlan = { onPlanTask(task) },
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
                    color = CalendarWorkspaceStyle.Text,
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
                        color = CalendarWorkspaceStyle.PrimaryAccent,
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
    val fx = rememberCalendarPointerFx()
    val hovered = fx.isHovered
    val bg by animateColorAsState(
        targetValue = when {
            selected -> CalendarWorkspaceStyle.PrimaryAccent
            hovered -> CalendarWorkspaceStyle.PrimarySoft
            else -> CalendarWorkspaceStyle.CardSurface
        },
        animationSpec = CalendarMotion.colorTween(160),
        label = "dd-bg-$tag",
    )
    val border by animateColorAsState(
        targetValue = when {
            selected -> CalendarWorkspaceStyle.PrimaryAccent
            hovered -> CalendarWorkspaceStyle.PrimaryBorder
            else -> CalendarWorkspaceStyle.CardBorderTop
        },
        animationSpec = CalendarMotion.colorTween(160),
        label = "dd-bd-$tag",
    )
    Box(
        modifier = Modifier
            .calendarPressBounce(fx, pressScale = .94f)
            .height(26.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .hoverable(fx.interaction)
            .clickable(
                interactionSource = fx.interaction,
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
            color = when {
                selected -> Color.White
                hovered -> CalendarWorkspaceStyle.PrimaryAccent
                else -> CalendarWorkspaceStyle.Muted
            },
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
            .background(CalendarWorkspaceStyle.PrimarySoft)
            .border(.8.dp, CalendarWorkspaceStyle.PrimaryBorder, RoundedCornerShape(999.dp))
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
            style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
            color = CalendarWorkspaceStyle.PrimaryAccent,
            maxLines = 1,
        )
        CalendarCloseGlyph(color = CalendarWorkspaceStyle.PrimaryAccent.copy(alpha = .78f), modifier = Modifier.size(7.dp))
    }
}

@Composable
private fun DrawerTaskCard(
    task: CalendarTaskCardModel,
    onToggleComplete: () -> Unit,
    onClick: () -> Unit,
    onSchedule: () -> Unit,
    onPlan: () -> Unit,
) {
    val fx = rememberCalendarPointerFx()
    val hovered = fx.isHovered
    val cornerRadius = 15.dp
    val shape = RoundedCornerShape(cornerRadius)
    val accent = CalendarWorkspaceStyle.PrimaryAccent

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .calendarLift(
                fx = fx,
                shape = shape,
                shadowTint = accent,
                lift = 1.5.dp,
                restElevation = 1.dp,
                hoverElevation = 8.dp,
                pressScale = .986f,
                restShadowAlpha = .06f,
                hoverShadowAlpha = .20f,
            )
            .clip(shape)
            .calendarPorcelainSurface(
                fx = fx,
                restBorder = CalendarWorkspaceStyle.CardBorderTop,
                hoverBorder = CalendarWorkspaceStyle.PrimaryBorder,
                cornerRadius = cornerRadius,
            )
            .pointerSpotlight(fx, glow = accent, cornerRadius = cornerRadius, radius = 140.dp, glowAlpha = .06f, rimAlpha = .42f)
            .trackPointer(fx)
            .hoverable(fx.interaction)
            .clickable(
                interactionSource = fx.interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .testTag("schedule-task-${task.id}"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val checkFx = rememberCalendarPointerFx()
            val checkBg by animateColorAsState(
                targetValue = when {
                    task.isCompleted -> accent
                    checkFx.isHovered -> CalendarWorkspaceStyle.PrimarySoft
                    else -> Color.White
                },
                animationSpec = CalendarMotion.colorTween(160),
                label = "task-check-bg-${task.id}",
            )
            val checkBorder by animateColorAsState(
                targetValue = when {
                    task.isCompleted || checkFx.isHovered -> accent
                    else -> CalendarWorkspaceStyle.CardBorderBottom
                },
                animationSpec = CalendarMotion.colorTween(160),
                label = "task-check-bd-${task.id}",
            )
            Box(
                modifier = Modifier
                    .padding(top = 1.dp)
                    .calendarPressBounce(checkFx, pressScale = .84f)
                    .size(18.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(checkBg)
                    .border(1.2.dp, checkBorder, RoundedCornerShape(6.dp))
                    .hoverable(checkFx.interaction)
                    .clickable(
                        enabled = task.canEdit,
                        interactionSource = checkFx.interaction,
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
                    if ((task.priority == TaskPriority.HIGH || task.priority == TaskPriority.URGENT) && !task.isCompleted) {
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
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    task.workspaceName?.let { ws ->
                        MiniTagPill(
                            text = ws,
                            bg = CalendarWorkspaceStyle.PillTrackBg.copy(alpha = .75f),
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
                if (task.canPlan && !task.isCompleted) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                    ) {
                        val inset = PaddingValues(horizontal = 11.dp, vertical = 4.dp)
                        task.unplannedMinutes?.let {
                            Text(if (it > 0) "待排 $it 分钟" else "无需补排", Modifier.weight(1f).align(Alignment.CenterVertically),
                                fontSize = 12.sp, color = CalendarWorkspaceStyle.Muted)
                        }
                        DesktopPillButton(
                            "单段", onSchedule, Modifier.testTag("schedule-task-schedule-${task.id}"),
                            tone = DesktopPillTone.GHOST, padding = inset,
                        )
                        DesktopPillButton(
                            if (task.canEdit) "智能排期" else "为我排期",
                            onPlan, Modifier.testTag("schedule-task-plan-${task.id}"),
                            tone = DesktopPillTone.SOFT, padding = inset,
                        )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineEditorContent(
    draft: CalendarEditorDraft,
    workspaces: List<CalendarWorkspaceChipModel>,
    availableTasks: List<CalendarTaskCardModel>,
    busy: Boolean,
    changed: Boolean,
    error: String?,
    onDraftChange: (CalendarEditorDraft) -> Unit,
    onPlanDraft: () -> Unit,
    onManage: () -> Unit,
    onBack: () -> Unit,
    onLeave: () -> Unit,
    onSave: () -> Unit,
    onOpenFullRecord: () -> Unit,
) {
    val editable = draft.readOnlyHint == null
    val isSession = draft.kind == CalendarEditorKind.WORK_SESSION
    val headerTitle = when {
        draft.isCreating -> "新建事项"
        draft.kind == CalendarEditorKind.TASK -> if (editable) "编辑任务" else "任务"
        isSession -> "个人工作时段"
        else -> if (editable) "编辑固定事件" else "固定事件"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("schedule-drawer-editor"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EditorNavigation(draft.isCreating, busy, onLeave, onOpenFullRecord)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = headerTitle,
                style = CalendarWorkspaceStyle.HeaderTitleStyle.copy(fontSize = 17.sp),
                color = CalendarWorkspaceStyle.Text,
            )
            if (isSession && draft.session != null) {
                Spacer(Modifier.weight(1f))
                DesktopPillButton("管理时段", onManage, Modifier.testTag("schedule-manage-session"),
                    tone = DesktopPillTone.SOFT, enabled = !busy && !changed,
                    padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp))
            }
            if (draft.isOccurrence) {
                MiniTagPill("每周重复", CalendarWorkspaceStyle.FixedEventTint, CalendarWorkspaceStyle.FixedEventAccent)
            }
        }

        if (draft.isCreating) {
            CalendarSlidingSegmentedPill(
                options = listOf(
                    Triple(CalendarEditorKind.TASK, "任务", "schedule-editor-kind-task"),
                    Triple(CalendarEditorKind.FIXED_EVENT, "固定事件", "schedule-editor-kind-event"),
                    Triple(CalendarEditorKind.WORK_SESSION, "个人时段", "schedule-editor-kind-session"),
                ),
                selected = draft.kind,
                onSelect = { onDraftChange(draft.copy(kind = it)) },
                modifier = Modifier.fillMaxWidth(),
                height = 32.dp,
                textStyle = CalendarWorkspaceStyle.SmallPillTextStyle,
            )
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

            if (isSession) {
                LinkedTaskField(draft, availableTasks, editable, onDraftChange)
                if (draft.isCreating && draft.linkedTaskId != null && editable) {
                    DesktopPillButton(
                        "智能排期 · 添加更多时段", onPlanDraft,
                        Modifier.fillMaxWidth().testTag("schedule-editor-plan"),
                        tone = DesktopPillTone.SOFT, enabled = !busy,
                    )
                }
            } else {
                EditorFieldBlock("名称") {
                    EditorTextInput(
                        value = draft.title,
                        placeholder = if (draft.kind == CalendarEditorKind.TASK) "输入任务标题…" else "输入课程、会议或事件名…",
                        tag = "schedule-editor-title",
                        enabled = editable,
                        onValueChange = { onDraftChange(draft.copy(title = it)) },
                    )
                }
            }

            if (draft.kind == CalendarEditorKind.TASK) {
                TaskScheduleFields(draft, editable, onDraftChange)
            } else {
                DrawerTimeFields(draft, editable, onDraftChange)
                if (!isSession) EventScheduleFields(draft, editable, onDraftChange)
            }

            EditorFieldBlock(label = "工作区归属") {
                if (!editable || isSession) {
                    val workspace = draft.workspaceName ?: if (draft.workspaceId == null) "独立事项" else "工作区不可用"
                    EditorChoicePill(workspace, true, enabled = false, onClick = {})
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        EditorChoicePill(
                            label = "独立事项",
                            selected = draft.workspaceId == null,
                            onClick = { onDraftChange(draft.copy(workspaceId = null, workspaceName = null)) },
                        )
                        for (ws in workspaces.filterNot { it.isArchived }) {
                            EditorChoicePill(
                                label = ws.name,
                                selected = draft.workspaceId == ws.id,
                                modifier = Modifier.testTag("schedule-editor-workspace-${ws.id}"),
                                onClick = { onDraftChange(draft.copy(workspaceId = ws.id, workspaceName = ws.name)) },
                            )
                        }
                    }
                }
            }

            EditorFieldBlock(label = "备注（选填）") {
                EditorTextInput(
                    value = draft.description,
                    placeholder = "补充地点、参考资料或要点…",
                    singleLine = false,
                    enabled = editable,
                    tag = "schedule-editor-description",
                    onValueChange = { onDraftChange(draft.copy(description = it)) },
                )
            }
        }

        if (!editable) return@Column
        if (error != null) {
            Text(
                error, style = CalendarWorkspaceStyle.PillTextStyle,
                color = CalendarWorkspaceStyle.HighlightOngoing,
                modifier = Modifier.testTag("schedule-editor-error"),
            )
        }
        val valid = if (isSession) draft.linkedTaskId != null else draft.title.isNotBlank()
        EditorActions(draft.isCreating, busy, valid && (draft.isCreating || changed) && !busy, onBack, onSave)
    }
}

@Composable
private fun DrawerHeaderCircleButton(
    tag: String,
    description: String,
    onClick: () -> Unit,
    content: @Composable (CalendarPointerFx) -> Unit,
) {
    val fx = rememberCalendarPointerFx()
    val hovered = fx.isHovered
    val bg by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.PrimarySoft else CalendarWorkspaceStyle.CardSurface,
        animationSpec = CalendarMotion.colorTween(180),
        label = "drawer-circle-bg-$tag",
    )
    val border by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.PrimaryBorder else CalendarWorkspaceStyle.CardBorderTop,
        animationSpec = CalendarMotion.colorTween(180),
        label = "drawer-circle-bd-$tag",
    )
    Box(
        modifier = Modifier
            .calendarLift(
                fx = fx,
                shape = CircleShape,
                shadowTint = CalendarWorkspaceStyle.PrimaryAccent,
                lift = 1.dp,
                hoverElevation = 5.dp,
                pressScale = .88f,
                hoverShadowAlpha = .22f,
            )
            .size(28.dp)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape)
            .hoverable(fx.interaction)
            .clickable(
                interactionSource = fx.interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = description }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        content(fx)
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
    enabled: Boolean,
    singleLine: Boolean = true,
    onValueChange: (String) -> Unit,
) {
    val palette = currentKaiXuPalette
    val inputStyle = TextStyle(
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Medium,
        color = palette.ink,
        fontFeatureSettings = "tnum",
    )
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
        if (!enabled) {
            Text(value.ifBlank { "—" }, style = inputStyle, modifier = Modifier.testTag(tag))
            return@Box
        }
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                style = inputStyle,
                color = CalendarWorkspaceStyle.AxisText,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = singleLine,
            textStyle = inputStyle,
            cursorBrush = SolidColor(CalendarWorkspaceStyle.PrimaryAccent),
            modifier = Modifier.fillMaxWidth().testTag(tag),
        )
    }
}

@Composable
private fun EditorChoicePill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val fx = rememberCalendarPointerFx()
    val hovered = fx.isHovered
    val bg by animateColorAsState(
        targetValue = when {
            selected -> CalendarWorkspaceStyle.PrimaryAccent
            hovered -> CalendarWorkspaceStyle.PrimarySoft
            else -> CalendarWorkspaceStyle.CardSurface
        },
        animationSpec = CalendarMotion.colorTween(160),
        label = "choice-bg-$label",
    )
    val border by animateColorAsState(
        targetValue = when {
            selected -> CalendarWorkspaceStyle.PrimaryAccent
            hovered -> CalendarWorkspaceStyle.PrimaryBorder
            else -> CalendarWorkspaceStyle.CardBorderTop
        },
        animationSpec = CalendarMotion.colorTween(160),
        label = "choice-bd-$label",
    )
    Box(
        modifier = modifier
            .calendarPressBounce(fx, pressScale = .94f)
            .height(28.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .semantics { this.selected = selected }
            .then(
                if (enabled) Modifier.hoverable(fx.interaction).clickable(
                    interactionSource = fx.interaction,
                    indication = null,
                    role = Role.RadioButton,
                    onClick = onClick,
                ) else Modifier,
            )
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = CalendarWorkspaceStyle.SmallPillTextStyle,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = when {
                selected -> Color.White
                hovered -> CalendarWorkspaceStyle.PrimaryAccent
                else -> CalendarWorkspaceStyle.Muted
            },
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EventScheduleFields(
    draft: CalendarEditorDraft,
    editable: Boolean,
    onChange: (CalendarEditorDraft) -> Unit,
) {
    val originalDate = draft.target?.occurrenceDate
    if (originalDate != null && originalDate != draft.date) {
        MiniTagPill("原定 $originalDate", CalendarWorkspaceStyle.PillTrackBg, CalendarWorkspaceStyle.Muted)
    }
    EditorFieldBlock("重复时间") {
        if (!draft.isOccurrence) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((enabled, label) in listOf(false to "不重复", true to "每周重复")) {
                    EditorChoicePill(
                        label, draft.repeatEnabled == enabled, enabled = editable,
                        modifier = Modifier.testTag("schedule-editor-repeat-$enabled"),
                    ) {
                        if (draft.repeatEnabled == enabled) return@EditorChoicePill
                        val validDate = draft.date.trim().takeIf { CalendarDate.isValidDate(it) }
                        val days = draft.repeatWeekdays.ifEmpty {
                            validDate?.let { setOf(CalendarDate.isoWeekday(it)) }.orEmpty()
                        }
                        onChange(draft.copy(repeatEnabled = enabled, repeatWeekdays = days))
                    }
                }
            }
        }
        if (draft.repeatEnabled) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (day in 1..7) {
                    val chosen = day in draft.repeatWeekdays
                    val accent = CalendarWorkspaceStyle.PrimaryAccent
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(if (chosen) accent else CalendarWorkspaceStyle.CardSurface)
                            .border(1.dp, if (chosen) accent else CalendarWorkspaceStyle.CardBorderTop, CircleShape)
                            .semantics { selected = chosen }
                            .then(if (editable) Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Checkbox,
                            ) {
                                val days = if (chosen) draft.repeatWeekdays - day else draft.repeatWeekdays + day
                                onChange(draft.copy(repeatWeekdays = days))
                            } else Modifier)
                            .testTag("schedule-editor-weekday-$day"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            RecordTimeFormatter.weekdayShortChar(day),
                            style = CalendarWorkspaceStyle.SmallPillTextStyle,
                            color = if (chosen) Color.White else CalendarWorkspaceStyle.Muted,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("重复至", style = CalendarWorkspaceStyle.SmallPillTextStyle, color = CalendarWorkspaceStyle.Muted)
                EditorTextInput(
                    draft.repeatUntil.text, "YYYY-MM-DD", "schedule-editor-repeat-until", enabled = editable,
                    onValueChange = { onChange(draft.copy(repeatUntil = RepeatUntilInput(it))) },
                )
            }
        }
    }
    EditorFieldBlock("站内提醒") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val choices = listOf(null, 0, 5, 10, 15, 30, 60)
            for (minutes in (choices + draft.reminderMinutes).distinct()) {
                if (!editable && minutes != draft.reminderMinutes) continue
                val label = when (minutes) {
                    null -> "不提醒"
                    0 -> "准时"
                    60 -> "1 小时前"
                    else -> "$minutes 分钟前"
                }
                EditorChoicePill(
                    label, draft.reminderMinutes == minutes, enabled = editable,
                    modifier = Modifier.testTag("schedule-editor-reminder-$minutes"),
                ) { onChange(draft.copy(reminderMinutes = minutes)) }
            }
        }
    }
}

@Composable
private fun EditorNavigation(isCreating: Boolean, busy: Boolean, onBack: () -> Unit, onOpenFullRecord: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val backFx = rememberCalendarPointerFx()
        val backBg by animateColorAsState(
            targetValue = if (backFx.isHovered) CalendarWorkspaceStyle.PrimarySoft else CalendarWorkspaceStyle.PillTrackBg,
            animationSpec = CalendarMotion.colorTween(160),
            label = "editor-back-bg",
        )
        val backFg by animateColorAsState(
            targetValue = if (backFx.isHovered) CalendarWorkspaceStyle.PrimaryAccent else CalendarWorkspaceStyle.Muted,
            animationSpec = CalendarMotion.colorTween(160),
            label = "editor-back-fg",
        )
        Row(
            modifier = Modifier
                .calendarPressBounce(backFx, pressScale = .94f)
                .height(28.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(backBg)
                .hoverable(backFx.interaction)
                .clickable(
                    enabled = !busy,
                    interactionSource = backFx.interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onBack,
                )
                .padding(horizontal = 10.dp)
                .testTag("schedule-editor-back"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            CalendarArrowGlyph(
                forward = false,
                color = backFg,
                modifier = Modifier
                    .size(11.dp)
                    .graphicsLayer { translationX = -2.dp.toPx() * backFx.hover },
            )
            Text(
                text = "任务列表",
                style = CalendarWorkspaceStyle.SmallPillTextStyle,
                color = backFg,
            )
        }

        if (!isCreating) {
            val openFx = rememberCalendarPointerFx()
            Row(
                modifier = Modifier
                    .calendarPressBounce(openFx, pressScale = .94f)
                    .height(28.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(CalendarWorkspaceStyle.PrimarySoft)
                    .border(1.dp, CalendarWorkspaceStyle.PrimaryBorder, RoundedCornerShape(999.dp))
                    .hoverable(openFx.interaction)
                    .clickable(
                        enabled = !busy,
                        interactionSource = openFx.interaction,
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
                    color = CalendarWorkspaceStyle.PrimaryAccent,
                    fontWeight = FontWeight.SemiBold,
                )
                CalendarExternalArrowGlyph(
                    color = CalendarWorkspaceStyle.PrimaryAccent,
                    modifier = Modifier
                        .size(10.dp)
                        .graphicsLayer {
                            translationX = 1.5.dp.toPx() * openFx.hover
                            translationY = -1.5.dp.toPx() * openFx.hover
                        },
                )
            }
        }
    }
}

@Composable
private fun EditorActions(isCreating: Boolean, busy: Boolean, canSave: Boolean, onBack: () -> Unit, onSave: () -> Unit) {
    val primary = CalendarWorkspaceStyle.PrimaryAccent
    val primaryDeep = CalendarWorkspaceStyle.PrimaryDeep

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val cancelFx = rememberCalendarPointerFx()
        val cancelBg by animateColorAsState(
            targetValue = if (cancelFx.isHovered) Color.White else CalendarWorkspaceStyle.PillTrackBg,
            animationSpec = CalendarMotion.colorTween(160),
            label = "editor-cancel-bg",
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .calendarPressBounce(cancelFx, pressScale = .96f)
                .height(36.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(cancelBg)
                .border(
                    1.dp,
                    if (cancelFx.isHovered) CalendarWorkspaceStyle.CardBorderBottom else CalendarWorkspaceStyle.CardBorderTop,
                    RoundedCornerShape(999.dp),
                )
                .hoverable(cancelFx.interaction)
                .clickable(
                    enabled = !busy,
                    interactionSource = cancelFx.interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onBack,
                )
                .testTag("schedule-editor-cancel"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "取消",
                style = CalendarWorkspaceStyle.PillTextStyle,
                color = if (cancelFx.isHovered) CalendarWorkspaceStyle.Text else CalendarWorkspaceStyle.Muted,
            )
        }

        val saveFx = rememberCalendarPointerFx()
        val saveShape = RoundedCornerShape(999.dp)
        Box(
            modifier = Modifier
                .weight(1.4f)
                .then(
                    if (canSave) {
                        Modifier.calendarLift(
                            fx = saveFx,
                            shape = saveShape,
                            shadowTint = primary,
                            lift = 1.5.dp,
                            restElevation = 3.dp,
                            hoverElevation = 9.dp,
                            pressScale = .96f,
                            restShadowAlpha = .20f,
                            hoverShadowAlpha = .36f,
                        )
                    } else {
                        Modifier
                    },
                )
                .height(36.dp)
                .clip(saveShape)
                .background(
                    if (canSave) Brush.verticalGradient(listOf(primary, primaryDeep))
                    else Brush.verticalGradient(listOf(CalendarWorkspaceStyle.PillTrackBg, CalendarWorkspaceStyle.PillTrackBg)),
                )
                .then(
                    if (canSave) {
                        Modifier
                            .pointerSpotlight(saveFx, glow = Color.White, cornerRadius = 18.dp, radius = 90.dp, glowAlpha = .25f, rimAlpha = .36f)
                            .trackPointer(saveFx)
                            .hoverable(saveFx.interaction)
                    } else {
                        Modifier
                    },
                )
                .clickable(
                    enabled = canSave,
                    interactionSource = saveFx.interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onSave,
                )
                .testTag("schedule-editor-save"),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (busy) "保存中…" else if (isCreating) "确认添加" else "保存",
                style = CalendarWorkspaceStyle.PillTextStyle,
                fontWeight = FontWeight.SemiBold,
                color = if (canSave) Color.White else CalendarWorkspaceStyle.AxisText,
            )
        }
    }
}

@Composable
private fun LinkedTaskField(
    draft: CalendarEditorDraft,
    availableTasks: List<CalendarTaskCardModel>,
    editable: Boolean,
    onDraftChange: (CalendarEditorDraft) -> Unit,
) {
    EditorFieldBlock("关联任务") {
        if (draft.isCreating && draft.linkedTaskId == null) {
            if (availableTasks.isEmpty()) {
                Text("暂无可排期任务", style = CalendarWorkspaceStyle.PillTextStyle, color = CalendarWorkspaceStyle.Muted)
            }
            availableTasks.forEach { task ->
                EditorChoicePill(
                    label = task.title, selected = false, enabled = editable,
                    modifier = Modifier.testTag("schedule-editor-task-${task.id}"),
                    onClick = {
                        onDraftChange(draft.copy(
                            linkedTaskId = task.id, linkedTaskTitle = task.title,
                            workspaceId = task.workspaceId, workspaceName = task.workspaceName,
                        ))
                    },
                )
            }
        } else {
            EditorChoicePill(
                label = draft.linkedTaskTitle ?: "已解除关联",
                selected = true,
                enabled = editable && draft.isCreating,
                modifier = Modifier.testTag("schedule-editor-task"),
                onClick = {
                    onDraftChange(draft.copy(linkedTaskId = null, linkedTaskTitle = null, workspaceId = null, workspaceName = null))
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskScheduleFields(
    draft: CalendarEditorDraft,
    editable: Boolean,
    onDraftChange: (CalendarEditorDraft) -> Unit,
) {
    EditorFieldBlock(label = "截止要求（可选）") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1.3f)) {
                EditorTextInput(
                    value = draft.deadlineDateText,
                    placeholder = "YYYY-MM-DD",
                    enabled = editable,
                    tag = "schedule-editor-deadline-date",
                    onValueChange = { onDraftChange(draft.copy(deadlineDateText = it)) },
                )
            }
            Box(Modifier.weight(1f)) {
                EditorTextInput(
                    value = draft.deadlineTimeText,
                    placeholder = "HH:mm",
                    enabled = editable,
                    tag = "schedule-editor-deadline-time",
                    onValueChange = { onDraftChange(draft.copy(deadlineTimeText = it)) },
                )
            }
        }
    }

    EditorFieldBlock(label = "预计时长") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (mins in (listOf(30, 45, 60, 90) + listOfNotNull(draft.estimatedMinutes)).distinct()) {
                val selected = draft.estimatedMinutes == mins
                EditorChoicePill(
                    label = "${mins}m",
                    selected = selected,
                    enabled = editable,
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
                TaskPriority.URGENT to "紧急",
            )) {
                EditorChoicePill(
                    label = label,
                    selected = draft.priority == p,
                    enabled = editable,
                    modifier = Modifier.weight(1f),
                    onClick = { onDraftChange(draft.copy(priority = p)) },
                )
            }
        }
    }
}

@Composable
private fun DrawerTimeFields(
    draft: CalendarEditorDraft,
    editable: Boolean,
    onDraftChange: (CalendarEditorDraft) -> Unit,
) {
    EditorFieldBlock(label = "日期与起止时间") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EditorTextInput(
                value = draft.date,
                placeholder = "YYYY-MM-DD",
                enabled = editable,
                tag = "schedule-editor-date",
                onValueChange = { onDraftChange(draft.copy(date = it)) },
            )
            if (draft.endDate != null) {
                EditorFieldBlock("结束日期") {
                    EditorTextInput(
                        value = draft.endDate,
                        placeholder = "YYYY-MM-DD",
                        tag = "schedule-editor-end-date",
                        enabled = editable,
                        onValueChange = { onDraftChange(draft.copy(endDate = it)) },
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    EditorTextInput(
                        value = draft.startTimeText,
                        placeholder = "09:00",
                        enabled = editable,
                        tag = "schedule-editor-start",
                        onValueChange = { onDraftChange(draft.copy(startTimeText = it)) },
                    )
                }
                Text("–", style = CalendarWorkspaceStyle.HeaderSubStyle, color = CalendarWorkspaceStyle.Muted)
                Box(Modifier.weight(1f)) {
                    EditorTextInput(
                        value = draft.endTimeText,
                        placeholder = "10:00",
                        enabled = editable,
                        tag = "schedule-editor-end",
                        onValueChange = { onDraftChange(draft.copy(endTimeText = it)) },
                    )
                }
            }
        }
    }
}
