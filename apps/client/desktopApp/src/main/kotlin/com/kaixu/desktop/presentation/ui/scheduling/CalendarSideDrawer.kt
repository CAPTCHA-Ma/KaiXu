package com.kaixu.desktop.presentation.ui.scheduling

import com.kaixu.desktop.presentation.ui.home.SharedDateField
import com.kaixu.desktop.presentation.ui.home.SharedDateTripletPicker
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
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
import com.kaixu.desktop.presentation.components.DesktopChoicePill
import com.kaixu.desktop.presentation.components.DesktopDurationUnitInput
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopRecordGlyph
import com.kaixu.desktop.presentation.components.DesktopRecordGlyphKind
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordMenuIconKind
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
import com.kaixu.desktop.presentation.ui.records.RepeatUntilInput
import com.kaixu.domain.model.scheduling.WorkSessionDetail
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.scheduling.openFocusIds
import com.kaixu.domain.model.scheduling.plannedDurationMillis
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskWorkspaceFilter
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.repository.WorkSessionSync
import com.kaixu.domain.usecase.scheduling.WorkSessionSlot
import java.time.LocalDate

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
    onStartCreateTask: () -> Unit,
    onEditorBackToList: () -> Unit,
    onEditorSave: () -> Unit,
    onOpenFullRecord: () -> Unit,
    onWeekly: (() -> Unit)? = null,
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
                    onPlanTask = editor::planTask,
                    onStartCreateTask = onStartCreateTask,
                    onWeekly = onWeekly,
                )
                CalendarDrawerMode.EDITOR -> key(editor.draft.target, editor.draft.draftId) {
                    InlineEditorContent(
                        draft = editor.draft,
                        workspaces = workspaces,
                        availableTasks = availableTasks,
                        sessionSync = editor.sessionSync,
                        busy = editor.busy,
                        changed = editor.changed,
                        error = editor.error,
                        smartAdjustOpen = editor.smartAdjustOpen,
                        smartAdjustEarliest = editor.smartAdjustEarliest,
                        smartAdjustLoading = editor.smartAdjustLoading,
                        smartAdjustError = editor.smartAdjustError,
                        smartAdjustSnapshotCount = editor.smartAdjustSnapshotCount,
                        smartAdjustCandidates = { editor.smartAdjustCandidates() },
                        onDraftChange = editor::change,
                        onPlanDraft = editor::planDraft,
                        onToggleSmartAdjust = editor::toggleSmartAdjust,
                        onUpdateSmartAdjustEarliest = editor::updateSmartAdjustEarliest,
                        onRetrySmartAdjust = editor::retrySmartAdjust,
                        onApplySmartCandidate = editor::applySmartCandidate,
                        onUpdateSmartStartClock = editor::updateSmartStartClock,
                        onReviewSessionConflict = editor::openSessionConflictReview,
                        onToggleSessionLock = editor::toggleSessionLock,
                        onApplySessionAction = { operation ->
                            editor.applySessionAction(operation, onEditorBackToList)
                        },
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
    onPlanTask: (CalendarTaskCardModel) -> Unit,
    onWeekly: (() -> Unit)?,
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

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onWeekly != null) DesktopPillButton(
                    text = "整周安排", onClick = onWeekly, modifier = Modifier.testTag("calendar-week-plan"),
                    tone = DesktopPillTone.SOFT, padding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
                )
                DrawerAddButton("schedule-drawer-new-task", "新建任务", onStartCreateTask)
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
                            "安排",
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
    sessionSync: WorkSessionSync?,
    busy: Boolean,
    changed: Boolean,
    error: String?,
    smartAdjustOpen: Boolean,
    smartAdjustEarliest: LocalDate?,
    smartAdjustLoading: Boolean,
    smartAdjustError: String?,
    smartAdjustSnapshotCount: Int,
    smartAdjustCandidates: () -> List<WorkSessionSlot>,
    onDraftChange: (CalendarEditorDraft) -> Unit,
    onPlanDraft: () -> Unit,
    onToggleSmartAdjust: () -> Unit,
    onUpdateSmartAdjustEarliest: (LocalDate) -> Unit,
    onRetrySmartAdjust: () -> Unit,
    onApplySmartCandidate: (WorkSessionSlot) -> Unit,
    onUpdateSmartStartClock: (String) -> Unit,
    onReviewSessionConflict: () -> Unit,
    onToggleSessionLock: () -> Unit,
    onApplySessionAction: (SessionOperation) -> Unit,
    onBack: () -> Unit,
    onLeave: () -> Unit,
    onSave: () -> Unit,
    onOpenFullRecord: () -> Unit,
) {
    val editable = draft.readOnlyHint == null
    val isSession = draft.kind == CalendarEditorKind.WORK_SESSION
    val sessionDetail = draft.sessionDetail.takeIf { isSession && !draft.isCreating }
    val scrollState = rememberScrollState()
    var pendingSessionOp by remember(draft.draftId, sessionDetail?.session?.id) {
        mutableStateOf<SessionOperation?>(null)
    }
    LaunchedEffect(pendingSessionOp) {
        if (pendingSessionOp != null) scrollState.animateScrollTo(scrollState.maxValue)
    }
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
            if (sessionDetail != null) {
                DesktopRecordGlyph(
                    kind = DesktopRecordGlyphKind.SESSION_PILL,
                    color = CalendarWorkspaceStyle.WorkSessionAccent,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = headerTitle,
                style = CalendarWorkspaceStyle.HeaderTitleStyle.copy(fontSize = 17.sp),
                color = CalendarWorkspaceStyle.Text,
            )
            if (draft.isOccurrence) {
                MiniTagPill("每周重复", CalendarWorkspaceStyle.FixedEventTint, CalendarWorkspaceStyle.FixedEventAccent)
            }
            if (sessionDetail != null) {
                Spacer(Modifier.weight(1f))
                val (statusLabel, statusBg, statusFg) = when (sessionDetail.session.status) {
                    WorkSessionStatus.PLANNED -> Triple("已安排", CalendarWorkspaceStyle.WorkSessionTint, CalendarWorkspaceStyle.WorkSessionAccent)
                    WorkSessionStatus.COMPLETED -> Triple("已完成", Color(0xFFECFDF5), Color(0xFF047857))
                    WorkSessionStatus.CANCELLED -> Triple("已取消", CalendarWorkspaceStyle.PillTrackBg, CalendarWorkspaceStyle.Muted)
                }
                MiniTagPill(statusLabel, statusBg, statusFg)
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
                .verticalScroll(scrollState),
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

            if (sessionDetail != null) {
                SessionOverviewCard(
                    draft = draft,
                    detail = sessionDetail,
                    busy = busy,
                    onToggleLock = onToggleSessionLock,
                )
                val syncState = sessionSyncStatus(sessionSync, sessionDetail.session)
                val needsSyncAttention = syncState != null &&
                    (syncState.blocked || syncState.state == SyncState.CONFLICT || syncState.state == SyncState.FAILED)
                AnimatedVisibility(
                    visible = needsSyncAttention,
                    enter = fadeIn(tween(160)) + expandVertically(tween(180)),
                    exit = fadeOut(tween(120)) + shrinkVertically(tween(150)),
                ) {
                    if (syncState != null && sessionSync != null) {
                        DesktopSubSurface(
                            modifier = Modifier.fillMaxWidth(),
                            backgroundColor = CalendarWorkspaceStyle.HighlightOngoingTint.copy(alpha = .55f),
                            borderColor = CalendarWorkspaceStyle.HighlightOngoing.copy(alpha = .24f),
                        ) {
                            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                                SessionSyncLine(syncState) {
                                    if (syncState.blocked) onReviewSessionConflict() else sessionSync.request()
                                }
                            }
                        }
                    }
                }
            } else if (isSession) {
                LinkedTaskField(draft, availableTasks, editable, onDraftChange)
                if (draft.isCreating && draft.linkedTaskId != null && editable) {
                    DesktopPillButton(
                        "安排 · 添加更多时段", onPlanDraft,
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
                val showSmartAdjust = sessionDetail?.canEdit == true && smartAdjustOpen
                EditorFieldBlock(
                    label = if (showSmartAdjust) "智能调整" else "日期与起止时间",
                    trailing = if (sessionDetail?.canEdit == true) {
                        {
                            SessionSlotPickerTrigger(
                                active = showSmartAdjust,
                                enabled = !busy,
                                onClick = {
                                    pendingSessionOp = null
                                    onToggleSmartAdjust()
                                },
                            )
                        }
                    } else null,
                ) {
                    AnimatedContent(
                        targetState = showSmartAdjust,
                        transitionSpec = {
                            (fadeIn(tween(160)) + slideInVertically(tween(190)) { if (targetState) it / 6 else -it / 6 })
                                .togetherWith(fadeOut(tween(120)))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(spring(dampingRatio = .86f, stiffness = 420f)),
                        label = "session-time-smart-adjust-transition",
                    ) { inSmartMode ->
                        if (inSmartMode) {
                            val today = remember { dayOf(System.currentTimeMillis()) }
                            val earliest = smartAdjustEarliest ?: today
                            val candidates = remember(
                                smartAdjustSnapshotCount,
                                earliest,
                                draft.date,
                                draft.endDate,
                                draft.startTimeText,
                                draft.endTimeText,
                            ) { smartAdjustCandidates() }
                            InlineSessionSmartAdjustPanel(
                                draft = draft,
                                today = today,
                                earliestDate = earliest,
                                loading = smartAdjustLoading,
                                error = smartAdjustError,
                                candidates = candidates,
                                enabled = editable && !busy,
                                onUpdateEarliestDate = onUpdateSmartAdjustEarliest,
                                onRetry = onRetrySmartAdjust,
                                onChooseCandidate = onApplySmartCandidate,
                                onDateChange = { onDraftChange(draft.copy(date = it, endDate = null)) },
                                onStartChange = onUpdateSmartStartClock,
                                onEndChange = { onDraftChange(draft.copy(endTimeText = it)) },
                            )
                        } else {
                            DrawerTimeFieldsBody(
                                draft = draft,
                                editable = editable,
                                onDraftChange = onDraftChange,
                            )
                        }
                    }
                }
                if (!isSession) EventScheduleFields(draft, editable, onDraftChange)
            }

            if (sessionDetail?.task != null && sessionDetail.task!!.stages.isNotEmpty()) {
                StageBindingSection(
                    stages = sessionDetail.task!!.stages,
                    selected = draft.milestones,
                    editable = editable && !busy,
                    tagPrefix = "schedule-session-stage",
                    onChange = { next -> onDraftChange(draft.copy(milestones = next)) },
                )
            }

            if (sessionDetail == null) {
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

            if (sessionDetail != null) {
                DesktopHairlineDivider()
                SessionInlineManagementSection(
                    detail = sessionDetail,
                    pendingOp = pendingSessionOp,
                    busy = busy,
                    onSelectOp = { pendingSessionOp = it },
                    onCancelOp = { pendingSessionOp = null },
                    onConfirmOp = { op -> onApplySessionAction(op) },
                )
            }
        }

        if (error != null) {
            Text(
                error, style = CalendarWorkspaceStyle.PillTextStyle,
                color = CalendarWorkspaceStyle.HighlightOngoing,
                modifier = Modifier.testTag("schedule-editor-error"),
            )
        }
        if (!editable) return@Column
        val valid = if (isSession) draft.linkedTaskId != null else draft.title.isNotBlank()
        EditorActions(draft.isCreating, busy, valid && (draft.isCreating || changed) && !busy, onBack, onSave)
    }
}

@Composable
internal fun DrawerAddButton(tag: String, description: String, onClick: () -> Unit) {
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
        CalendarPlusGlyph(
            color = CalendarWorkspaceStyle.PrimaryAccent,
            modifier = Modifier.size(11.dp).graphicsLayer { rotationZ = 90f * fx.hover },
        )
    }
}

@Composable
private fun EditorFieldBlock(
    label: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = CalendarWorkspaceStyle.SmallPillTextStyle,
                color = CalendarWorkspaceStyle.Muted,
                fontWeight = FontWeight.SemiBold,
            )
            trailing?.invoke()
        }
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
            SharedDateField(
                value = draft.repeatUntil.text, inputTag = "schedule-editor-repeat-until",
                label = "重复至", enabled = editable,
            ) { onChange(draft.copy(repeatUntil = RepeatUntilInput(it))) }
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
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SharedDateField(
                value = draft.deadlineDateText, inputTag = "schedule-editor-deadline-date",
                enabled = editable, optional = true,
            ) { onDraftChange(draft.copy(deadlineDateText = it)) }
            EditorTextInput(
                value = draft.deadlineTimeText,
                placeholder = "截止时间（可选） HH:mm",
                enabled = editable,
                tag = "schedule-editor-deadline-time",
                onValueChange = { onDraftChange(draft.copy(deadlineTimeText = it)) },
            )
        }
    }

    EditorFieldBlock(label = "预计时长") {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            DesktopDurationUnitInput(
                minutes = draft.estimatedMinutes,
                onMinutesChange = { onDraftChange(draft.copy(estimatedMinutes = it)) },
                placeholder = "留空表示不设",
                enabled = editable,
                allowNull = true,
                showClearButton = true,
                inputTag = "schedule-editor-estimate",
                unitTriggerTag = "schedule-editor-estimate-unit",
                unitItemTagPrefix = "schedule-editor-estimate-unit",
                inputContentDescription = "预计时长",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((mins, label) in listOf(30 to "30m", 45 to "45m", 60 to "1h", 120 to "2h")) {
                    val selected = draft.estimatedMinutes == mins
                    EditorChoicePill(
                        label = label,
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
private fun DrawerTimeFieldsBody(
    draft: CalendarEditorDraft,
    editable: Boolean,
    onDraftChange: (CalendarEditorDraft) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SharedDateField(draft.date, "schedule-editor-date", editable) {
            onDraftChange(draft.copy(date = it))
        }
        if (draft.endDate != null) {
            SharedDateField(draft.endDate, "schedule-editor-end-date", editable, label = "结束日期") {
                onDraftChange(draft.copy(endDate = it))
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

@Composable
private fun InlineSessionSmartAdjustPanel(
    draft: CalendarEditorDraft,
    today: LocalDate,
    earliestDate: LocalDate,
    loading: Boolean,
    error: String?,
    candidates: List<WorkSessionSlot>,
    enabled: Boolean,
    onUpdateEarliestDate: (LocalDate) -> Unit,
    onRetry: () -> Unit,
    onChooseCandidate: (WorkSessionSlot) -> Unit,
    onDateChange: (String) -> Unit,
    onStartChange: (String) -> Unit,
    onEndChange: (String) -> Unit,
) {
    val palette = currentKaiXuPalette
    val currentDate = runCatching { LocalDate.parse(draft.date) }.getOrNull() ?: today
    val currentRange = remember(draft.date, draft.endDate, draft.startTimeText, draft.endTimeText) {
        val from = RecordTimeFormatter.parseDateAndClock(draft.date, draft.startTimeText)
        val until = RecordTimeFormatter.parseDateAndClock(draft.endDate ?: draft.date, draft.endTimeText)
        if (from != null && until != null && until > from) WorkSessionSlot(from, until) else null
    }
    DesktopSubSurface(
        modifier = Modifier.fillMaxWidth().testTag("session-smart-adjust-panel"),
        backgroundColor = CalendarWorkspaceStyle.CardSurface,
        borderColor = CalendarWorkspaceStyle.PrimaryBorder.copy(alpha = .72f),
        cornerRadius = 12.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "最早开始日期",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.muted,
                    )
                    Text(
                        text = compactCandidateDayLabel(earliestDate, today) + "及之后",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.primary,
                    )
                }
                SharedDateTripletPicker(
                    selectedDate = earliestDate,
                    today = today,
                    onDateChange = onUpdateEarliestDate,
                    tagPrefix = "plan-earliest",
                    enabled = enabled,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = "推荐空闲时段",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.muted,
                )
                when {
                    loading -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    error != null -> Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(error, fontSize = 11.5.sp, color = palette.liveAccent, modifier = Modifier.weight(1f))
                        DesktopPillButton("重试", onRetry, tone = DesktopPillTone.SOFT, padding = PaddingValues(horizontal = 9.dp, vertical = 3.dp))
                    }
                    candidates.isEmpty() -> Text(
                        text = "该日期起暂无合适空闲候选，可在下方手动微调",
                        fontSize = 11.5.sp,
                        color = palette.subtle,
                        modifier = Modifier.testTag("plan-empty"),
                    )
                    else -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        candidates.chunked(2).forEachIndexed { rowIdx, pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                pair.forEachIndexed { colIdx, candidate ->
                                    val flatIdx = rowIdx * 2 + colIdx
                                    val candDay = compactCandidateDayLabel(dayOf(candidate.startsAt), today)
                                    val candRange = RecordTimeFormatter.formatClockRange(candidate.startsAt, candidate.endsAt)
                                    DesktopChoicePill(
                                        label = "$candDay $candRange",
                                        selected = currentRange == candidate,
                                        onClick = { onChooseCandidate(candidate) },
                                        enabled = enabled,
                                        padding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                                        modifier = Modifier.weight(1f).testTag("plan-choice-$flatIdx"),
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            DesktopHairlineDivider()

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "手动微调日期与时间",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.muted,
                )
                SharedDateTripletPicker(
                    selectedDate = currentDate,
                    today = today,
                    onDateChange = { picked -> onDateChange(picked.toString()) },
                    tagPrefix = "plan-date",
                    enabled = enabled,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.weight(1f)) {
                        EditorTextInput(
                            value = draft.startTimeText,
                            placeholder = "09:00",
                            enabled = enabled,
                            tag = "plan-start",
                            onValueChange = onStartChange,
                        )
                    }
                    Text("–", style = CalendarWorkspaceStyle.HeaderSubStyle, color = CalendarWorkspaceStyle.Muted)
                    Box(Modifier.weight(1f)) {
                        EditorTextInput(
                            value = draft.endTimeText,
                            placeholder = "10:00",
                            enabled = enabled,
                            tag = "plan-end",
                            onValueChange = onEndChange,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionOverviewCard(
    draft: CalendarEditorDraft,
    detail: WorkSessionDetail,
    busy: Boolean,
    onToggleLock: () -> Unit,
) {
    val session = detail.session
    val workspaceLabel = draft.workspaceName ?: if (draft.workspaceId == null) "独立事项" else "工作区不可用"
    val metaLine = listOfNotNull(
        RecordTimeFormatter.formatDurationMillis(session.plannedDurationMillis),
        detail.focusDuration.totalMillis.takeIf { it > 0L }?.let { "已专注 ${RecordTimeFormatter.formatDurationMillis(it)}" },
        "已锁定".takeIf { !detail.canEdit && session.isLocked },
    ).joinToString(" · ")

    DesktopSubSurface(
        modifier = Modifier.fillMaxWidth(),
        backgroundColor = CalendarWorkspaceStyle.CardSurface,
        borderColor = CalendarWorkspaceStyle.CardBorderTop,
        cornerRadius = 12.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                DesktopRecordGlyph(
                    kind = DesktopRecordGlyphKind.TASK_DIAMOND,
                    color = CalendarWorkspaceStyle.PrimaryAccent,
                    modifier = Modifier.size(9.dp),
                )
                Text(
                    text = draft.linkedTaskTitle ?: "已解除关联",
                    style = CalendarWorkspaceStyle.CardTitleStyle.copy(fontSize = 13.sp),
                    color = CalendarWorkspaceStyle.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).testTag("schedule-editor-task"),
                )
                MiniTagPill(
                    text = workspaceLabel,
                    bg = CalendarWorkspaceStyle.PillTrackBg,
                    fg = CalendarWorkspaceStyle.Muted,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = metaLine,
                    style = CalendarWorkspaceStyle.CardMetaStyle.copy(fontSize = 11.5.sp),
                    color = CalendarWorkspaceStyle.Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (detail.canEdit) {
                    SessionLockTogglePill(
                        locked = session.isLocked,
                        enabled = !busy,
                        onClick = onToggleLock,
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionLockTogglePill(
    locked: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val fx = rememberCalendarPointerFx()
    val hovered = fx.isHovered && enabled
    val bg by animateColorAsState(
        targetValue = when {
            locked -> CalendarWorkspaceStyle.PrimarySoft
            hovered -> Color.White
            else -> Color.White.copy(alpha = .85f)
        },
        animationSpec = CalendarMotion.colorTween(160),
        label = "session-lock-bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            locked -> CalendarWorkspaceStyle.PrimaryBorder
            hovered -> CalendarWorkspaceStyle.CardBorderBottom
            else -> CalendarWorkspaceStyle.CardBorderTop
        },
        animationSpec = CalendarMotion.colorTween(160),
        label = "session-lock-bd",
    )
    val fg by animateColorAsState(
        targetValue = when {
            locked -> CalendarWorkspaceStyle.PrimaryAccent
            hovered -> CalendarWorkspaceStyle.Text
            else -> CalendarWorkspaceStyle.Muted
        },
        animationSpec = CalendarMotion.colorTween(160),
        label = "session-lock-fg",
    )
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .calendarPressBounce(fx, pressScale = .94f)
            .height(26.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .hoverable(fx.interaction, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = fx.interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 9.dp)
            .testTag("session-lock"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        RecordVectorIcon(
            kind = if (locked) RecordMenuIconKind.LOCK else RecordMenuIconKind.UNLOCK,
            color = fg,
            modifier = Modifier.size(11.5.dp),
        )
        Text(
            text = if (locked) "已锁定" else "锁定时间",
            style = CalendarWorkspaceStyle.SmallPillTextStyle,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun SessionSlotPickerTrigger(
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val fx = rememberCalendarPointerFx()
    val hovered = fx.isHovered && enabled
    val bg by animateColorAsState(
        targetValue = when {
            active -> CalendarWorkspaceStyle.PrimaryAccent
            hovered -> CalendarWorkspaceStyle.PrimarySoft
            else -> CalendarWorkspaceStyle.PrimarySoft.copy(alpha = .72f)
        },
        animationSpec = CalendarMotion.colorTween(150),
        label = "slot-trigger-bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            active -> CalendarWorkspaceStyle.PrimaryAccent
            hovered -> CalendarWorkspaceStyle.PrimaryAccent.copy(alpha = .45f)
            else -> CalendarWorkspaceStyle.PrimaryBorder
        },
        animationSpec = CalendarMotion.colorTween(150),
        label = "slot-trigger-bd",
    )
    val fg by animateColorAsState(
        targetValue = if (active) Color.White else CalendarWorkspaceStyle.PrimaryAccent,
        animationSpec = CalendarMotion.colorTween(150),
        label = "slot-trigger-fg",
    )
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .calendarPressBounce(fx, pressScale = .94f)
            .height(24.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .hoverable(fx.interaction, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = fx.interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp)
            .testTag("session-manage-edit"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = if (active) "手动输入" else "智能调整",
            style = CalendarWorkspaceStyle.SmallPillTextStyle,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
        )
        CalendarChevronGlyph(
            forward = !active,
            color = fg,
            modifier = Modifier
                .size(9.dp)
                .graphicsLayer { translationX = (if (active) -1.5f else 1.8f).dp.toPx() * fx.hover },
        )
    }
}

@Composable
private fun SessionInlineManagementSection(
    detail: WorkSessionDetail,
    pendingOp: SessionOperation?,
    busy: Boolean,
    onSelectOp: (SessionOperation) -> Unit,
    onCancelOp: () -> Unit,
    onConfirmOp: (SessionOperation) -> Unit,
) {
    val openFocusIds = remember(detail.focusSessions) { detail.focusSessions.openFocusIds() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = .82f, stiffness = 420f)),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AnimatedContent(
            targetState = pendingOp,
            transitionSpec = {
                val enteringConfirm = targetState != null
                (fadeIn(tween(170)) + slideInVertically(tween(200)) { if (enteringConfirm) it / 4 else -it / 4 })
                    .togetherWith(
                        fadeOut(tween(120)) + slideOutVertically(tween(150)) { if (enteringConfirm) -it / 4 else it / 4 },
                    )
            },
            label = "session-inline-manage-transition",
        ) { activeOp ->
            if (activeOp == null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "时段操作",
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        color = CalendarWorkspaceStyle.Muted,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (detail.canComplete || detail.canCancel) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (detail.canComplete) {
                                SessionInlineActionTile(
                                    label = "完成时段",
                                    icon = RecordMenuIconKind.CHECK,
                                    accent = CalendarWorkspaceStyle.WorkSessionAccent,
                                    tint = CalendarWorkspaceStyle.WorkSessionTint,
                                    neutralRest = false,
                                    enabled = !busy,
                                    tag = "session-manage-complete",
                                    onClick = { onSelectOp(SessionOperation.COMPLETE) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (detail.canCancel) {
                                SessionInlineActionTile(
                                    label = "取消时段",
                                    icon = RecordMenuIconKind.CLOSE_CIRCLE,
                                    accent = CalendarWorkspaceStyle.HighlightOngoing,
                                    tint = CalendarWorkspaceStyle.HighlightOngoingTint,
                                    neutralRest = true,
                                    enabled = !busy,
                                    tag = "session-manage-cancel",
                                    onClick = { onSelectOp(SessionOperation.CANCEL) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    if (!detail.canEdit && !detail.canComplete && !detail.canCancel) {
                        Text(
                            text = "此时段为只读，时间和备注已保留。",
                            style = CalendarWorkspaceStyle.SmallPillTextStyle,
                            color = CalendarWorkspaceStyle.Muted,
                        )
                    }
                    if (detail.canDelete) {
                        SessionDeleteTrigger(
                            enabled = !busy,
                            onClick = { onSelectOp(SessionOperation.DELETE) },
                        )
                    }
                }
            } else {
                val copy = activeOp.confirmationCopy()
                val toneAccent = if (copy.danger) CalendarWorkspaceStyle.HighlightOngoing else CalendarWorkspaceStyle.WorkSessionAccent
                val toneTint = if (copy.danger) CalendarWorkspaceStyle.HighlightOngoingTint else CalendarWorkspaceStyle.WorkSessionTint
                val toneIcon = when (activeOp) {
                    SessionOperation.COMPLETE -> RecordMenuIconKind.CHECK
                    SessionOperation.CANCEL -> RecordMenuIconKind.CLOSE_CIRCLE
                    else -> RecordMenuIconKind.TRASH
                }
                DesktopSubSurface(
                    modifier = Modifier.fillMaxWidth(),
                    backgroundColor = toneTint.copy(alpha = .45f),
                    borderColor = toneAccent.copy(alpha = .28f),
                    cornerRadius = 12.dp,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(toneAccent.copy(alpha = .14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                RecordVectorIcon(toneIcon, color = toneAccent, modifier = Modifier.size(11.dp))
                            }
                            Text(
                                text = copy.title,
                                style = CalendarWorkspaceStyle.CardTitleStyle.copy(fontSize = 13.sp),
                                color = CalendarWorkspaceStyle.Text,
                            )
                        }
                        Text(
                            text = copy.message,
                            style = TextStyle(fontSize = 11.5.sp, lineHeight = 17.sp),
                            color = CalendarWorkspaceStyle.Muted,
                        )
                        if (openFocusIds.isNotEmpty()) {
                            Text(
                                text = "此操作会中断尚未结束的专注计时。",
                                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium, lineHeight = 16.sp),
                                color = CalendarWorkspaceStyle.HighlightOngoing,
                                modifier = Modifier.testTag("session-focus-warning"),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) {
                            DesktopPillButton(
                                text = "返回",
                                onClick = onCancelOp,
                                modifier = Modifier.testTag("session-action-back"),
                                tone = DesktopPillTone.SECONDARY,
                                enabled = !busy,
                                padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            )
                            DesktopPillButton(
                                text = if (busy) "处理中…" else copy.confirmLabel,
                                onClick = { onConfirmOp(activeOp) },
                                modifier = Modifier.testTag(copy.confirmTag),
                                tone = if (copy.danger) DesktopPillTone.DANGER else DesktopPillTone.PRIMARY,
                                enabled = !busy,
                                padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionInlineActionTile(
    label: String,
    icon: RecordMenuIconKind,
    accent: Color,
    tint: Color,
    neutralRest: Boolean,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fx = rememberCalendarPointerFx()
    val hovered = fx.isHovered && enabled
    val shape = RoundedCornerShape(11.dp)
    val bg by animateColorAsState(
        targetValue = when {
            hovered -> tint
            neutralRest -> CalendarWorkspaceStyle.CardSurface
            else -> tint.copy(alpha = .55f)
        },
        animationSpec = CalendarMotion.colorTween(160),
        label = "session-tile-bg-$tag",
    )
    val border by animateColorAsState(
        targetValue = when {
            hovered -> accent.copy(alpha = .36f)
            neutralRest -> CalendarWorkspaceStyle.CardBorderTop
            else -> accent.copy(alpha = .22f)
        },
        animationSpec = CalendarMotion.colorTween(160),
        label = "session-tile-bd-$tag",
    )
    val fg by animateColorAsState(
        targetValue = when {
            hovered -> accent
            neutralRest -> CalendarWorkspaceStyle.Text
            else -> accent
        },
        animationSpec = CalendarMotion.colorTween(160),
        label = "session-tile-fg-$tag",
    )
    val badgeBg by animateColorAsState(
        targetValue = if (hovered || !neutralRest) accent.copy(alpha = .14f) else DesktopSurfaceTokens.PillTrackBg,
        animationSpec = CalendarMotion.colorTween(160),
        label = "session-tile-badge-$tag",
    )
    Row(
        modifier = modifier
            .calendarLift(
                fx = fx,
                shape = shape,
                shadowTint = accent,
                lift = 1.dp,
                hoverElevation = 5.dp,
                pressScale = .96f,
                hoverShadowAlpha = .16f,
            )
            .height(38.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .hoverable(fx.interaction, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = fx.interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            RecordVectorIcon(
                kind = icon,
                color = if (hovered || !neutralRest) accent else CalendarWorkspaceStyle.Muted,
                modifier = Modifier.size(10.5.dp),
            )
        }
        Text(
            text = label,
            style = CalendarWorkspaceStyle.PillTextStyle,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun SessionDeleteTrigger(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val fx = rememberCalendarPointerFx()
    val hovered = fx.isHovered && enabled
    val accent = CalendarWorkspaceStyle.HighlightOngoing
    val shape = RoundedCornerShape(10.dp)
    val bg by animateColorAsState(
        targetValue = if (hovered) CalendarWorkspaceStyle.HighlightOngoingTint else Color.Transparent,
        animationSpec = CalendarMotion.colorTween(150),
        label = "session-delete-bg",
    )
    val border by animateColorAsState(
        targetValue = if (hovered) accent.copy(alpha = .28f) else CalendarWorkspaceStyle.SubtleDivider,
        animationSpec = CalendarMotion.colorTween(150),
        label = "session-delete-bd",
    )
    val fg by animateColorAsState(
        targetValue = if (hovered) accent else CalendarWorkspaceStyle.Muted,
        animationSpec = CalendarMotion.colorTween(150),
        label = "session-delete-fg",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .calendarPressBounce(fx, pressScale = .97f)
            .height(32.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .hoverable(fx.interaction, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = fx.interaction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp)
            .testTag("session-manage-delete"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        RecordVectorIcon(
            kind = RecordMenuIconKind.TRASH,
            color = fg,
            modifier = Modifier.size(11.5.dp),
        )
        Text(
            text = "删除时段记录",
            style = CalendarWorkspaceStyle.SmallPillTextStyle.copy(fontSize = 11.5.sp),
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
        )
    }
}
