package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.kaixu.domain.model.scheduling.CalendarWorkspaceFilter
import java.awt.Cursor

/**
 * 桌面端统一日历工作台视图容器：
 * - 左侧（主画布）：`CalendarPanelSurface` 圆角白板，承接顶栏固定三段日期头 + 日历时间网格 / 平铺流；
 * - 右侧（工作抽屉）：与首页同款的弹簧物理伸缩，`日历` 态可随时展开/收起；`平铺` 态自动收起以保持主体纯净；
 * - 窄窗适配：可用宽度 < 900 dp 时抽屉自动切换为右侧浮层（Overlay），不挤压周视图列宽。
 */
@Composable
internal fun CalendarWorkspaceScreen(
    onWeekly: (() -> Unit)? = null,
    weeklyPlanner: CalendarWeeklyPlannerController? = null,
    previewModeActive: Boolean = false,
    weeklyDrawerContent: (@Composable () -> Unit)? = null,
    taskPlannerDrawerContent: (@Composable () -> Unit)? = null,
    scopeMode: CalendarScopeMode,
    presentationMode: CalendarPresentationMode,
    anchorDate: String,
    today: String,
    nowMillis: Long,
    workspaceFilter: CalendarWorkspaceFilter,
    workspaces: List<CalendarWorkspaceChipModel>,
    snapshot: CalendarSnapshotUiModel?,
    isLoading: Boolean,
    errorMessage: String?,
    drawerOpen: Boolean,
    drawerMode: CalendarDrawerMode,
    tasks: List<CalendarTaskCardModel>,
    pendingTaskCount: Int,
    taskBucket: CalendarTaskBucket,
    taskFilterCriteria: CalendarTaskFilterCriteria,
    searchKeyword: String,
    selectedBlockKey: String?,
    selectedSlot: CalendarSlotSelection?,
    editor: CalendarDrawerEditor,
    availableTasks: List<CalendarTaskCardModel>,
    onScopeModeChange: (CalendarScopeMode) -> Unit,
    onPresentationModeChange: (CalendarPresentationMode) -> Unit,
    onStepWeek: (Int) -> Unit,
    onJumpToToday: () -> Unit,
    onSelectDate: (String) -> Unit,
    onScrollFocusDate: (String) -> Unit = {},
    dateFocusSeq: Int = 0,
    onWorkspaceFilterChange: (CalendarWorkspaceFilter) -> Unit,
    onCreateClick: () -> Unit,
    onToggleDrawer: () -> Unit,
    onRetryLoad: () -> Unit,
    onClickBlock: (CalendarBlockCardModel) -> Unit,
    onClickDeadline: (CalendarDeadlineChipModel) -> Unit,
    onClickSlot: (String, Int) -> Unit,
    onTaskBucketChange: (CalendarTaskBucket) -> Unit,
    onTaskFilterCriteriaChange: (CalendarTaskFilterCriteria) -> Unit,
    onSearchKeywordChange: (String) -> Unit,
    onToggleTaskComplete: (CalendarTaskCardModel) -> Unit,
    onOpenTaskEditor: (CalendarTaskCardModel) -> Unit,
    onStartCreateTask: () -> Unit,
    onEditorBackToList: () -> Unit,
    onEditorSave: () -> Unit,
    onOpenFullRecord: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val effectiveDrawerOpen = drawerOpen &&
        (presentationMode == CalendarPresentationMode.CALENDAR || drawerMode != CalendarDrawerMode.TASK_LIST)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(CalendarWorkspaceStyle.WindowBg)
            .testTag("calendar-workspace-screen"),
    ) {
        val useOverlayDrawer = maxWidth < CalendarWorkspaceStyle.OverlayThreshold
        val inlineDrawerProgress by animateFloatAsState(
            targetValue = if (effectiveDrawerOpen && !useOverlayDrawer) 1f else 0f,
            animationSpec = spring(dampingRatio = .82f, stiffness = 240f),
            label = "calendar-inline-drawer-progress",
        )
        val overlayDrawerProgress by animateFloatAsState(
            targetValue = if (effectiveDrawerOpen && useOverlayDrawer) 1f else 0f,
            animationSpec = spring(dampingRatio = .84f, stiffness = 260f),
            label = "calendar-overlay-drawer-progress",
        )

        val preferences = LocalCalendarPreferences.current
        var requestedDrawerWidth by remember(preferences) {
            mutableStateOf(preferences.drawerWidth ?: CalendarWorkspaceStyle.DrawerWidth)
        }
        val maxDrawerWidth = (maxWidth - CalendarWorkspaceStyle.MinCalendarPanelWidth - CalendarWorkspaceStyle.PanelGap)
            .coerceAtLeast(CalendarWorkspaceStyle.MinDrawerWidth)
        val targetDrawerWidth = requestedDrawerWidth.coerceIn(CalendarWorkspaceStyle.MinDrawerWidth, maxDrawerWidth)
        val occupiedDrawerWidth = (targetDrawerWidth + CalendarWorkspaceStyle.PanelGap) * inlineDrawerProgress
        val mainPanelWidth = (maxWidth - occupiedDrawerWidth).coerceAtLeast(0.dp)
        val renderedDrawerWidth = (targetDrawerWidth * inlineDrawerProgress).coerceAtLeast(0.dp)

        CalendarPanelSurface(
            modifier = Modifier
                .width(mainPanelWidth)
                .fillMaxHeight()
                .align(Alignment.CenterStart)
                .testTag("calendar-main-panel"),
        ) {
            Column(Modifier.fillMaxSize()) {
                CalendarHeaderBar(
                    scopeMode = scopeMode,
                    presentationMode = presentationMode,
                    anchorDate = anchorDate,
                    today = today,
                    workspaceFilter = workspaceFilter,
                    workspaces = workspaces,
                    drawerOpen = drawerOpen,
                    pendingTaskCount = pendingTaskCount,
                    onScopeModeChange = onScopeModeChange,
                    onPresentationModeChange = onPresentationModeChange,
                    onJumpToToday = onJumpToToday,
                    onWorkspaceFilterChange = onWorkspaceFilterChange,
                    onCreateClick = onCreateClick,
                    onToggleDrawer = onToggleDrawer,
                )

                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(CalendarWorkspaceStyle.SubtleDivider),
                )

                Box(Modifier.weight(1f).fillMaxWidth().padding(top = 10.dp)) {
                    when {
                        errorMessage != null -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(errorMessage, style = CalendarWorkspaceStyle.HeaderSubStyle, color = CalendarWorkspaceStyle.HighlightOngoing)
                                Spacer(Modifier.height(8.dp))
                                TextButton(onClick = onRetryLoad) { Text("重试") }
                            }
                        }
                        snapshot == null && isLoading -> {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                                color = CalendarWorkspaceStyle.FixedEventAccent,
                                trackColor = CalendarWorkspaceStyle.PillTrackBg,
                            )
                        }
                        snapshot != null -> {
                            AnimatedContent(
                                targetState = presentationMode,
                                transitionSpec = {
                                    fadeIn(tween(180)).togetherWith(fadeOut(tween(140)))
                                },
                                label = "calendar-presentation-switch",
                            ) { activePresentation ->
                                when (activePresentation) {
                                    CalendarPresentationMode.CALENDAR -> CalendarTimeGrid(
                                        weeklyPlanner = weeklyPlanner,
                                        snapshot = snapshot,
                                        scopeMode = scopeMode,
                                        anchorDate = anchorDate,
                                        today = today,
                                        nowMillis = nowMillis,
                                        selectedBlockKey = selectedBlockKey,
                                        selectedSlot = selectedSlot,
                                        onStepWeek = onStepWeek,
                                        onSelectDate = onSelectDate,
                                        onClickBlock = onClickBlock,
                                        onClickDeadline = onClickDeadline,
                                        onClickSlot = onClickSlot,
                                        previewModeActive = previewModeActive,
                                    )
                                    CalendarPresentationMode.STREAM -> CalendarStreamPreview(
                                        columns = snapshot.columns,
                                        scopeMode = scopeMode,
                                        anchorDate = anchorDate,
                                        today = today,
                                        selectedBlockKey = selectedBlockKey,
                                        onStepWeek = onStepWeek,
                                        onSelectDate = onSelectDate,
                                        onClickBlock = onClickBlock,
                                        onClickDeadline = onClickDeadline,
                                        focusRequestSeq = dateFocusSeq,
                                        onScrollFocusDate = onScrollFocusDate,
                                        previewModeActive = previewModeActive,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (!useOverlayDrawer && inlineDrawerProgress > .005f) {
            val clamped = inlineDrawerProgress.coerceIn(0f, 1f)
            val drawerAlpha = (1f - (1f - clamped) * (1f - clamped)).coerceIn(0f, 1f)
            val drawerScaleY = .96f + .04f * clamped
            if (inlineDrawerProgress > .9f) {
                CalendarPaneResizeHandle(
                    currentDrawerWidth = targetDrawerWidth,
                    minDrawerWidth = CalendarWorkspaceStyle.MinDrawerWidth,
                    maxDrawerWidth = maxDrawerWidth,
                    onResizeDrawerWidth = { requestedDrawerWidth = it },
                    onResizeFinished = { preferences.drawerWidth = it },
                    onResetDrawerWidth = {
                        requestedDrawerWidth = CalendarWorkspaceStyle.DrawerWidth
                        preferences.drawerWidth = null
                    },
                    modifier = Modifier
                        .offset(x = (mainPanelWidth - 1.dp).coerceAtLeast(0.dp))
                        .width(CalendarWorkspaceStyle.PanelGap + 2.dp)
                        .fillMaxHeight()
                        .zIndex(3f),
                )
            }
            CalendarSideDrawer(
                drawerMode = drawerMode,
                tasks = tasks,
                taskBucket = taskBucket,
                taskFilterCriteria = taskFilterCriteria,
                searchKeyword = searchKeyword,
                workspaces = workspaces,
                editor = editor,
                availableTasks = availableTasks,
                onTaskBucketChange = onTaskBucketChange,
                onTaskFilterCriteriaChange = onTaskFilterCriteriaChange,
                onSearchKeywordChange = onSearchKeywordChange,
                onToggleTaskComplete = onToggleTaskComplete,
                onOpenTaskEditor = onOpenTaskEditor,
                onStartCreateTask = onStartCreateTask,
                onEditorBackToList = onEditorBackToList,
                onEditorSave = onEditorSave,
                onOpenFullRecord = onOpenFullRecord,
                onWeekly = onWeekly,
                weeklyContent = weeklyDrawerContent,
                taskPlannerContent = taskPlannerDrawerContent,
                modifier = Modifier
                    .width(renderedDrawerWidth)
                    .fillMaxHeight()
                    .align(Alignment.CenterEnd)
                    .graphicsLayer {
                        alpha = drawerAlpha
                        scaleY = drawerScaleY
                        translationX = (1f - clamped) * 14.dp.toPx()
                        transformOrigin = TransformOrigin(1f, .5f)
                    },
            )
        }

        if (useOverlayDrawer && overlayDrawerProgress > .005f) {
            val clamped = overlayDrawerProgress.coerceIn(0f, 1f)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = .08f * clamped))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onToggleDrawer,
                    ),
            )
            CalendarSideDrawer(
                drawerMode = drawerMode,
                tasks = tasks,
                taskBucket = taskBucket,
                taskFilterCriteria = taskFilterCriteria,
                searchKeyword = searchKeyword,
                workspaces = workspaces,
                editor = editor,
                availableTasks = availableTasks,
                onTaskBucketChange = onTaskBucketChange,
                onTaskFilterCriteriaChange = onTaskFilterCriteriaChange,
                onSearchKeywordChange = onSearchKeywordChange,
                onToggleTaskComplete = onToggleTaskComplete,
                onOpenTaskEditor = onOpenTaskEditor,
                onStartCreateTask = onStartCreateTask,
                onEditorBackToList = onEditorBackToList,
                onEditorSave = onEditorSave,
                onOpenFullRecord = onOpenFullRecord,
                onWeekly = onWeekly,
                weeklyContent = weeklyDrawerContent,
                taskPlannerContent = taskPlannerDrawerContent,
                modifier = Modifier
                    .width(requestedDrawerWidth.coerceAtMost((maxWidth - 28.dp).coerceAtLeast(0.dp)))
                    .fillMaxHeight()
                    .align(Alignment.CenterEnd)
                    .graphicsLayer {
                        alpha = clamped
                        translationX = (1f - clamped) * 28.dp.toPx()
                    },
            )
        }
    }
}

/**
 * 日程主画布与右侧边栏交界处的左右拖拽分隔条：
 * - 平时完全融入浅灰间隔，悬停或拖拽时渐显细长高亮把手与左右拉伸指针；
 * - 严格保留主日历与右侧边栏的最小宽度限制，双击可恢复默认宽度。
 */
@Composable
private fun CalendarPaneResizeHandle(
    currentDrawerWidth: Dp,
    minDrawerWidth: Dp,
    maxDrawerWidth: Dp,
    onResizeDrawerWidth: (Dp) -> Unit,
    onResizeFinished: (Dp) -> Unit,
    onResetDrawerWidth: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }

    val latestCurrent by rememberUpdatedState(currentDrawerWidth)
    val latestMin by rememberUpdatedState(minDrawerWidth)
    val latestMax by rememberUpdatedState(maxDrawerWidth)
    val latestOnResize by rememberUpdatedState(onResizeDrawerWidth)
    val latestOnFinished by rememberUpdatedState(onResizeFinished)
    val latestOnReset by rememberUpdatedState(onResetDrawerWidth)

    val handleAlpha by animateFloatAsState(
        targetValue = when {
            dragging -> 1f
            hovered -> .68f
            else -> 0f
        },
        animationSpec = tween(150),
        label = "resize-handle-alpha",
    )
    val handleHeight by animateDpAsState(
        targetValue = when {
            dragging -> 54.dp
            hovered -> 36.dp
            else -> 24.dp
        },
        animationSpec = spring(dampingRatio = .78f, stiffness = 420f),
        label = "resize-handle-height",
    )
    val handleColor by animateColorAsState(
        targetValue = if (dragging) CalendarWorkspaceStyle.PrimaryAccent else CalendarWorkspaceStyle.Muted.copy(alpha = .55f),
        animationSpec = CalendarMotion.colorTween(140),
        label = "resize-handle-color",
    )
    val resizeCursor = remember { PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)) }

    Box(
        modifier = modifier
            .testTag("schedule-drawer-resizer")
            .semantics { contentDescription = "拖动调整日程与侧边栏宽度" }
            .hoverable(interaction)
            .pointerHoverIcon(resizeCursor)
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { latestOnReset() })
            }
            .pointerInput(density) {
                var dragWidth = latestCurrent
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragging = true
                        dragWidth = latestCurrent
                    },
                    onDragEnd = {
                        dragging = false
                        latestOnFinished(dragWidth)
                    },
                    onDragCancel = { dragging = false },
                    onHorizontalDrag = { change, dragAmountPx ->
                        change.consume()
                        val deltaDp = with(density) { dragAmountPx.toDp() }
                        dragWidth = (dragWidth - deltaDp).coerceIn(latestMin, latestMax)
                        latestOnResize(dragWidth)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(3.5.dp)
                .height(handleHeight)
                .graphicsLayer { alpha = handleAlpha }
                .clip(RoundedCornerShape(999.dp))
                .background(handleColor),
        )
    }
}
