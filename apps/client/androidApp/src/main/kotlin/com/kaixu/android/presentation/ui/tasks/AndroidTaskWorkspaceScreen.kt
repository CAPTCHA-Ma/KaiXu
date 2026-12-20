package com.kaixu.android.presentation.ui.tasks

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.domain.model.tasks.*
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.tasks.TaskUseCases
import com.kaixu.app.di.AppGraph
import com.kaixu.android.presentation.ui.scheduling.TimeEditor
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val TaskZone = ZoneId.of("Asia/Shanghai")
private val TaskLocalZone = LocalZone.of("Asia/Shanghai")

private enum class AndroidTaskBucket {
    INCOMPLETE,
    COMPLETED;

    fun statuses(): Set<TaskStatus> = when (this) {
        INCOMPLETE -> setOf(TaskStatus.TODO, TaskStatus.IN_PROGRESS)
        COMPLETED -> setOf(TaskStatus.COMPLETED)
    }
}

private enum class AndroidDeadlineFilterOption(val label: String) {
    ALL("全部"),
    TODAY("今天"),
    UPCOMING_7("近 7 天"),
    OVERDUE("已逾期"),
    NONE("无截止");

    fun toDomain(): TaskDeadlineFilter = when (this) {
        ALL -> TaskDeadlineFilter.All
        TODAY -> TaskDeadlineFilter.Today
        UPCOMING_7 -> TaskDeadlineFilter.UpcomingSevenDays
        OVERDUE -> TaskDeadlineFilter.Overdue
        NONE -> TaskDeadlineFilter.NoDeadline
    }
}

private enum class AndroidScheduleFilterOption(val label: String) {
    ALL("全部"),
    UNSCHEDULED("未排期"),
    SCHEDULED("已排期"),
}

private data class AndroidTaskFilterCriteria(
    val workspaceFilter: TaskWorkspaceFilter = TaskWorkspaceFilter.All,
    val deadlineOption: AndroidDeadlineFilterOption = AndroidDeadlineFilterOption.ALL,
    val scheduleOption: AndroidScheduleFilterOption = AndroidScheduleFilterOption.ALL,
) {
    val activeCount: Int
        get() = (if (workspaceFilter != TaskWorkspaceFilter.All) 1 else 0) +
            (if (deadlineOption != AndroidDeadlineFilterOption.ALL) 1 else 0) +
            (if (scheduleOption != AndroidScheduleFilterOption.ALL) 1 else 0)
    val isDefault: Boolean get() = activeCount == 0
}

private enum class EstimateUnit(val label: String, val minutesPerUnit: Int) {
    MINUTES("分钟", 1),
    HOURS("小时", 60),
    DAYS("天", 1440),
}

private sealed interface TaskPaneMode {
    data object List : TaskPaneMode
    data class Detail(val item: TaskListItem) : TaskPaneMode
    data class Editor(val existing: TaskListItem?) : TaskPaneMode
}

/**
 * 与桌面端（CalendarSideDrawer 任务清单 + 内联任务编辑面板）全面对齐的 Android 任务工作台：
 * 使用当前账号的共享任务用例，在线和离线共用同一数据源。
 */
@Composable
internal fun AndroidTaskWorkspaceRoute(
    sources: LocalDataSources,
    graph: AppGraph,
    startFocus: ((String) -> Unit)?,
    headerActions: (@Composable RowScope.() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val taskUseCases = graph.taskUseCases
    var planning by remember { mutableStateOf<String?>(null) }
    planning?.let { id ->
        TimeEditor(graph, LocalDate.now(TaskZone), taskId = id, dismiss = { planning = null }) {
            planning = null
        }
    }
    val taskRevision by taskUseCases.revision.collectAsState()
    val syncChanges = sources.sync?.changes?.collectAsState()?.value ?: 0L
    var manualReload by remember { mutableIntStateOf(0) }

    var paneMode by remember(sources) { mutableStateOf<TaskPaneMode>(TaskPaneMode.List) }
    var bucket by remember { mutableStateOf(AndroidTaskBucket.INCOMPLETE) }
    var criteria by remember(sources) { mutableStateOf(AndroidTaskFilterCriteria()) }
    var keyword by remember { mutableStateOf("") }
    var pendingCompleteDecision by remember { mutableStateOf<CompleteTaskResult.NeedsFutureSessionDecision?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }

    val today = remember(taskRevision, syncChanges) { LocalDate.now(TaskZone) }

    val workspaces by produceState<List<Workspace>>(emptyList(), sources, taskRevision, syncChanges, manualReload) {
        value = try {
            sources.workspaces.listWorkspaces(null)
                .filter { it.ownerUserId == sources.actorId || it.visibility == "SHARED" }
                .sortedWith(compareBy({ it.status == WorkspaceStatus.ARCHIVED }, { it.name }))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }

    val snapshot by produceState<TaskListSnapshot?>(
        null, sources, bucket, criteria.workspaceFilter, criteria.deadlineOption, keyword, taskRevision, syncChanges, manualReload,
    ) {
        value = try {
            taskUseCases.queryTasks(
                query = TaskQuery(
                    workspaceFilter = criteria.workspaceFilter,
                    statuses = bucket.statuses(),
                    deadlineFilter = criteria.deadlineOption.toDomain(),
                    keyword = keyword,
                ),
                nowMillis = System.currentTimeMillis(),
                zone = TaskLocalZone,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    val filteredItems = remember(snapshot, criteria.scheduleOption) {
        val raw = snapshot?.items.orEmpty()
        when (criteria.scheduleOption) {
            AndroidScheduleFilterOption.ALL -> raw
            AndroidScheduleFilterOption.UNSCHEDULED -> raw.filter { it.scheduleState == TaskScheduleState.UNSCHEDULED }
            AndroidScheduleFilterOption.SCHEDULED -> raw.filter { it.scheduleState == TaskScheduleState.HAS_SESSIONS }
        }
    }

    fun toggleTaskStatus(
        task: Task,
        canEdit: Boolean,
        policy: FutureSessionPolicy? = null,
        reviewed: CompleteTaskResult.NeedsFutureSessionDecision? = null,
    ) {
        if (!canEdit) return
        scope.launch {
            try {
                actionError = null
                if (task.status == TaskStatus.COMPLETED) {
                    taskUseCases.reopen(task.id)
                } else {
                    when (val res = taskUseCases.complete(task.id, policy = policy, reviewed = reviewed)) {
                        is CompleteTaskResult.Completed -> pendingCompleteDecision = null
                        is CompleteTaskResult.NeedsFutureSessionDecision -> pendingCompleteDecision = res
                    }
                }
                manualReload++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                actionError = e.message ?: "任务状态更新失败，请稍后重试。"
            }
        }
    }

    BackHandler(enabled = paneMode !is TaskPaneMode.List) {
        paneMode = TaskPaneMode.List
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AndroidKaiXuColors.CanvasBg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(14.dp),
            color = AndroidKaiXuColors.PanelBg,
            border = BorderStroke(1.dp, AndroidKaiXuColors.PanelBorder),
            shadowElevation = 1.5.dp,
        ) {
            AnimatedContent(
                targetState = paneMode,
                transitionSpec = {
                    val forward = targetState !is TaskPaneMode.List
                    (fadeIn(tween(170)) + slideInHorizontally(tween(200)) { if (forward) it / 5 else -it / 5 })
                        .togetherWith(
                            fadeOut(tween(130)) + slideOutHorizontally(tween(160)) { if (forward) -it / 5 else it / 5 },
                        )
                },
                label = "android-task-pane-mode",
            ) { mode ->
                when (mode) {
                    TaskPaneMode.List -> DesktopAlignedTaskListContent(
                        items = filteredItems,
                        isLoading = snapshot == null,
                        today = today,
                        bucket = bucket,
                        criteria = criteria,
                        keyword = keyword,
                        workspaces = workspaces,
                        actionError = actionError,
                        headerActions = headerActions,
                        onBucketChange = { bucket = it },
                        onCriteriaChange = { criteria = it },
                        onKeywordChange = { keyword = it },
                        onStartCreate = {
                            actionError = null
                            paneMode = TaskPaneMode.Editor(existing = null)
                        },
                        onOpenTask = { item ->
                            actionError = null
                            paneMode = TaskPaneMode.Detail(item)
                        },
                        onToggleComplete = { item ->
                            toggleTaskStatus(item.task, item.canEdit)
                        },
                    )
                    is TaskPaneMode.Detail -> TaskSummary(
                        graph = graph,
                        item = mode.item,
                        sources = sources,
                        revision = taskRevision to syncChanges,
                        onBack = { paneMode = TaskPaneMode.List },
                        onEdit = { paneMode = TaskPaneMode.Editor(it) },
                        onPlan = { planning = it },
                        onFocus = startFocus,
                    )
                    is TaskPaneMode.Editor -> DesktopAlignedTaskEditorContent(
                        existing = mode.existing,
                        workspaces = workspaces,
                        today = today,
                        defaultWorkspaceId = (criteria.workspaceFilter as? TaskWorkspaceFilter.Workspace)?.workspaceId,
                        taskUseCases = taskUseCases,
                        onBack = { paneMode = TaskPaneMode.List },
                        onSaved = {
                            manualReload++
                            paneMode = TaskPaneMode.List
                        },
                        onRequestCompleteWithDecision = { decision ->
                            pendingCompleteDecision = decision
                        },
                    )
                }
            }
        }
    }

    pendingCompleteDecision?.let { decision ->
        AndroidModalDialog(
            title = "完成任务并处理未来时段",
            subtitle = "「${decision.task.title}」还有 ${decision.futureSessions.size} 段尚未开始的计划工作时段。",
            onDismissRequest = { pendingCompleteDecision = null },
            actions = {
                AndroidPillButton(
                    text = "取消",
                    onClick = { pendingCompleteDecision = null },
                    tone = AndroidPillTone.GHOST,
                )
                AndroidPillButton(
                    text = "保留时段",
                    onClick = {
                        toggleTaskStatus(
                            task = decision.task,
                            canEdit = true,
                            policy = FutureSessionPolicy.KEEP_FUTURE,
                            reviewed = decision,
                        )
                        if (paneMode is TaskPaneMode.Editor) paneMode = TaskPaneMode.List
                    },
                    tone = AndroidPillTone.SECONDARY,
                )
                AndroidPillButton(
                    text = "一并取消时段",
                    onClick = {
                        toggleTaskStatus(
                            task = decision.task,
                            canEdit = true,
                            policy = FutureSessionPolicy.CANCEL_FUTURE,
                            reviewed = decision,
                        )
                        if (paneMode is TaskPaneMode.Editor) paneMode = TaskPaneMode.List
                    },
                    tone = AndroidPillTone.PRIMARY,
                )
            },
        ) {
            Text(
                text = "若无需继续投入时间，建议一并取消未来计划时段以释放日历空档。",
                fontSize = 13.sp,
                color = AndroidKaiXuColors.Muted,
                lineHeight = 19.sp,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopAlignedTaskListContent(
    items: List<TaskListItem>,
    isLoading: Boolean,
    today: LocalDate,
    bucket: AndroidTaskBucket,
    criteria: AndroidTaskFilterCriteria,
    keyword: String,
    workspaces: List<Workspace>,
    actionError: String?,
    headerActions: (@Composable RowScope.() -> Unit)?,
    onBucketChange: (AndroidTaskBucket) -> Unit,
    onCriteriaChange: (AndroidTaskFilterCriteria) -> Unit,
    onKeywordChange: (String) -> Unit,
    onStartCreate: () -> Unit,
    onOpenTask: (TaskListItem) -> Unit,
    onToggleComplete: (TaskListItem) -> Unit,
) {
    var filterMenuOpen by remember { mutableStateOf(false) }
    val searchTextStyle = TextStyle(
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = AndroidKaiXuColors.Ink,
        fontFeatureSettings = "tnum",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 15.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 顶栏：与桌面端一致的「任务清单 + 数量胶囊」+ 空间切换/同步 + 圆形新建按钮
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
                    fontSize = 17.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = AndroidKaiXuColors.Ink,
                )
                AndroidStatusBadge(
                    text = "${items.size}",
                    backgroundColor = AndroidKaiXuColors.PrimarySoft,
                    contentColor = AndroidKaiXuColors.Primary,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                headerActions?.invoke(this)
                AndroidIconCircleButton(
                    onClick = onStartCreate,
                    size = 30.dp,
                    backgroundColor = AndroidKaiXuColors.PrimarySoft,
                    borderColor = AndroidKaiXuColors.PrimaryBorder,
                ) {
                    AndroidVectorGlyph(
                        kind = AndroidGlyphKind.PLUS,
                        color = AndroidKaiXuColors.Primary,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }

        // 搜索胶囊（与桌面端 CalendarSideDrawer 完全同款）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(AndroidKaiXuColors.SubCardBg)
                .border(1.dp, AndroidKaiXuColors.SubCardBorder, RoundedCornerShape(999.dp))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AndroidVectorGlyph(
                kind = AndroidGlyphKind.SEARCH,
                color = AndroidKaiXuColors.Subtle,
                modifier = Modifier.size(13.5.dp),
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (keyword.isEmpty()) {
                    Text(
                        text = "搜索任务…",
                        style = searchTextStyle,
                        color = AndroidKaiXuColors.Subtle,
                    )
                }
                BasicTextField(
                    value = keyword,
                    onValueChange = onKeywordChange,
                    singleLine = true,
                    textStyle = searchTextStyle,
                    cursorBrush = SolidColor(AndroidKaiXuColors.Primary),
                    modifier = Modifier.fillMaxWidth(),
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
                    AndroidVectorGlyph(
                        kind = AndroidGlyphKind.CLOSE,
                        color = AndroidKaiXuColors.Muted,
                        modifier = Modifier.size(9.dp),
                    )
                }
            }
        }

        // 分类滑块 [ 未完成 | 已完成 ] + [ 筛选 ▾ ] 胶囊（1:1 对齐桌面端）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AndroidSlidingSegmentedPill(
                options = listOf(
                    AndroidTaskBucket.INCOMPLETE to "未完成",
                    AndroidTaskBucket.COMPLETED to "已完成",
                ),
                selected = bucket,
                onSelect = onBucketChange,
                modifier = Modifier.weight(1f),
                height = 32.dp,
            )

            val hasFilters = !criteria.isDefault
            val chevronAngle by animateFloatAsState(
                targetValue = if (filterMenuOpen) 180f else 0f,
                animationSpec = spring(dampingRatio = .82f, stiffness = 420f),
                label = "task-filter-chevron",
            )
            val triggerActive = filterMenuOpen || hasFilters
            val triggerBg by animateColorAsState(
                targetValue = if (triggerActive) AndroidKaiXuColors.PrimarySoft else AndroidKaiXuColors.SubCardBg,
                animationSpec = tween(160),
                label = "task-filter-bg",
            )
            val triggerBd by animateColorAsState(
                targetValue = if (triggerActive) AndroidKaiXuColors.PrimaryBorder else AndroidKaiXuColors.SubCardBorder,
                animationSpec = tween(160),
                label = "task-filter-bd",
            )
            val triggerFg by animateColorAsState(
                targetValue = if (triggerActive) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Muted,
                animationSpec = tween(160),
                label = "task-filter-fg",
            )

            Row(
                modifier = Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(triggerBg)
                    .border(1.dp, triggerBd, RoundedCornerShape(999.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = { filterMenuOpen = !filterMenuOpen },
                    )
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                AndroidVectorGlyph(
                    kind = AndroidGlyphKind.FILTER,
                    color = triggerFg,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = "筛选",
                    fontSize = 12.sp,
                    fontWeight = if (triggerActive) FontWeight.SemiBold else FontWeight.Medium,
                    color = triggerFg,
                )
                if (hasFilters) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(AndroidKaiXuColors.Primary)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "${criteria.activeCount}",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                }
                AndroidVectorGlyph(
                    kind = AndroidGlyphKind.CHEVRON_DOWN,
                    color = triggerFg,
                    modifier = Modifier
                        .size(10.dp)
                        .graphicsLayer { rotationZ = chevronAngle },
                )
            }
        }

        // 展开式组合筛选面板（与桌面端 TaskFilterDropdownCard 字段完全一致）
        AnimatedVisibility(
            visible = filterMenuOpen,
            enter = fadeIn(tween(150)) + expandVertically(tween(180)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(150)),
        ) {
            AndroidSubSurface(contentPadding = PaddingValues(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("筛选条件", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AndroidKaiXuColors.Ink)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!criteria.isDefault) {
                            Text(
                                text = "重置",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = AndroidKaiXuColors.LiveAccent,
                                modifier = Modifier.clickable { onCriteriaChange(AndroidTaskFilterCriteria()) },
                            )
                        }
                        Text(
                            text = "完成",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AndroidKaiXuColors.Primary,
                            modifier = Modifier.clickable { filterMenuOpen = false },
                        )
                    }
                }

                FilterSectionBlock("工作区") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CompactFilterChip(
                            label = "全部",
                            selected = criteria.workspaceFilter == TaskWorkspaceFilter.All,
                            onClick = { onCriteriaChange(criteria.copy(workspaceFilter = TaskWorkspaceFilter.All)) },
                        )
                        CompactFilterChip(
                            label = "独立事项",
                            selected = criteria.workspaceFilter == TaskWorkspaceFilter.Standalone,
                            onClick = { onCriteriaChange(criteria.copy(workspaceFilter = TaskWorkspaceFilter.Standalone)) },
                        )
                        workspaces.forEach { ws ->
                            val target = TaskWorkspaceFilter.Workspace(ws.id)
                            val suffix = if (ws.status == WorkspaceStatus.ARCHIVED) "（归档）" else ""
                            CompactFilterChip(
                                label = ws.name + suffix,
                                selected = criteria.workspaceFilter == target,
                                onClick = { onCriteriaChange(criteria.copy(workspaceFilter = target)) },
                            )
                        }
                    }
                }

                FilterSectionBlock("截止日期") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AndroidDeadlineFilterOption.entries.forEach { option ->
                            CompactFilterChip(
                                label = option.label,
                                selected = criteria.deadlineOption == option,
                                onClick = { onCriteriaChange(criteria.copy(deadlineOption = option)) },
                            )
                        }
                    }
                }

                FilterSectionBlock("排期状态") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AndroidScheduleFilterOption.entries.forEach { option ->
                            CompactFilterChip(
                                label = option.label,
                                selected = criteria.scheduleOption == option,
                                onClick = { onCriteriaChange(criteria.copy(scheduleOption = option)) },
                            )
                        }
                    }
                }
            }
        }

        // 已激活筛选摘要条（与桌面端 ActiveFilterChipsRow 一致）
        AnimatedVisibility(
            visible = !criteria.isDefault && !filterMenuOpen,
            enter = fadeIn(tween(140)) + expandVertically(tween(160)),
            exit = fadeOut(tween(110)) + shrinkVertically(tween(140)),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when (val wsFilter = criteria.workspaceFilter) {
                    TaskWorkspaceFilter.All -> Unit
                    TaskWorkspaceFilter.Standalone -> ActiveFilterSummaryChip("独立事项") {
                        onCriteriaChange(criteria.copy(workspaceFilter = TaskWorkspaceFilter.All))
                    }
                    is TaskWorkspaceFilter.Workspace -> {
                        val wsName = workspaces.firstOrNull { it.id == wsFilter.workspaceId }?.name ?: "工作区"
                        ActiveFilterSummaryChip(wsName) {
                            onCriteriaChange(criteria.copy(workspaceFilter = TaskWorkspaceFilter.All))
                        }
                    }
                }
                if (criteria.deadlineOption != AndroidDeadlineFilterOption.ALL) {
                    ActiveFilterSummaryChip(criteria.deadlineOption.label) {
                        onCriteriaChange(criteria.copy(deadlineOption = AndroidDeadlineFilterOption.ALL))
                    }
                }
                if (criteria.scheduleOption != AndroidScheduleFilterOption.ALL) {
                    ActiveFilterSummaryChip(criteria.scheduleOption.label) {
                        onCriteriaChange(criteria.copy(scheduleOption = AndroidScheduleFilterOption.ALL))
                    }
                }
            }
        }

        actionError?.let { err ->
            AndroidSubSurface(
                backgroundColor = AndroidKaiXuColors.LiveTint,
                borderColor = AndroidKaiXuColors.LiveAccent.copy(alpha = .28f),
                contentPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp),
            ) {
                Text(err, fontSize = 12.sp, color = AndroidKaiXuColors.LiveAccent)
            }
        }

        // 任务列表主体
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                isLoading -> {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                        color = AndroidKaiXuColors.Primary,
                        trackColor = AndroidKaiXuColors.PrimarySoft,
                    )
                }
                items.isEmpty() -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AndroidSectionIconBadge(
                            kind = AndroidGlyphKind.TASKS,
                            background = AndroidKaiXuColors.PillTrack,
                            tint = AndroidKaiXuColors.Subtle,
                            size = 42.dp,
                            glyphSize = 18.dp,
                        )
                        Text(
                            text = if (bucket == AndroidTaskBucket.COMPLETED) "暂无已完成任务" else "当前条件下暂无未完成任务",
                            fontSize = 13.sp,
                            color = AndroidKaiXuColors.Muted,
                        )
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 2.dp),
                    ) {
                        items(items, key = { it.task.id }) { item ->
                            DesktopAlignedDrawerTaskCard(
                                item = item,
                                today = today,
                                onToggleComplete = { onToggleComplete(item) },
                                onClick = { onOpenTask(item) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 与桌面端 CalendarSideDrawer.DrawerTaskCard 视觉与结构严格 1:1 对齐的紧凑任务卡片。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopAlignedDrawerTaskCard(
    item: TaskListItem,
    today: LocalDate,
    onToggleComplete: () -> Unit,
    onClick: () -> Unit,
) {
    val task = item.task
    val isCompleted = task.status == TaskStatus.COMPLETED
    val shape = RoundedCornerShape(14.dp)

    val checkBg by animateColorAsState(
        targetValue = if (isCompleted) AndroidKaiXuColors.Primary else Color.White,
        animationSpec = tween(160),
        label = "task-check-bg",
    )
    val checkBorder by animateColorAsState(
        targetValue = if (isCompleted) AndroidKaiXuColors.Primary else Color(0xFFD6DCE8),
        animationSpec = tween(160),
        label = "task-check-bd",
    )

    val deadlineBadge = remember(task.deadlineDate, task.deadlineAt, item.isOverdue, today) {
        formatTaskDeadlineBadge(task, item.isOverdue, today)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick),
        shape = shape,
        color = Color(0xFFFAFBFD),
        border = BorderStroke(1.dp, Color(0xFFE7E9EF)),
        shadowElevation = 0.6.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 左侧圆角复选框（对齐桌面端 18.dp 圆角 6.dp 勾选框）
            Box(
                modifier = Modifier
                    .padding(top = 1.5.dp)
                    .size(19.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(checkBg)
                    .border(1.3.dp, checkBorder, RoundedCornerShape(6.dp))
                    .clickable(
                        enabled = item.canEdit,
                        role = Role.Checkbox,
                        onClick = onToggleComplete,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (isCompleted) {
                    AndroidVectorGlyph(
                        kind = AndroidGlyphKind.CHECK,
                        color = Color.White,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 标题行：高优/紧急红点 + 任务标题
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if ((task.priority == TaskPriority.HIGH || task.priority == TaskPriority.URGENT) && !isCompleted) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(AndroidKaiXuColors.LiveAccent),
                        )
                    }
                    Text(
                        text = task.title,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isCompleted) AndroidKaiXuColors.Subtle else AndroidKaiXuColors.Ink,
                        textDecoration = if (isCompleted) TextDecoration.LineThrough else TextDecoration.None,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 20.sp,
                        modifier = Modifier.weight(1f),
                    )
                }

                // 元信息胶囊行（对齐桌面端：所属工作区 · 截止状态 · 已排段数 · 待排/预估时长）
                val hasMeta = item.workspaceName != null ||
                    deadlineBadge != null ||
                    item.activeSessionCount > 0 ||
                    task.status == TaskStatus.IN_PROGRESS ||
                    (item.unplannedMinutes ?: task.estimatedMinutes ?: 0) > 0

                if (hasMeta) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        item.workspaceName?.let { wsName ->
                            MiniTaskTagPill(
                                text = wsName,
                                bg = AndroidKaiXuColors.PillTrack,
                                fg = AndroidKaiXuColors.Muted,
                            )
                        }
                        if (task.status == TaskStatus.IN_PROGRESS) {
                            MiniTaskTagPill(
                                text = "进行中",
                                bg = AndroidKaiXuColors.PrimarySoft,
                                fg = AndroidKaiXuColors.Primary,
                            )
                        }
                        deadlineBadge?.let { label ->
                            val overdue = item.isOverdue && !isCompleted
                            MiniTaskTagPill(
                                text = label,
                                bg = if (overdue) AndroidKaiXuColors.LiveTint else AndroidKaiXuColors.PillTrack,
                                fg = if (overdue) AndroidKaiXuColors.LiveAccent else AndroidKaiXuColors.Muted,
                            )
                        }
                        if (item.activeSessionCount > 0) {
                            MiniTaskTagPill(
                                text = "已排 ${item.activeSessionCount} 段",
                                bg = AndroidKaiXuColors.SessionTint,
                                fg = AndroidKaiXuColors.SessionAccent,
                            )
                        }
                        if (!isCompleted) {
                            val unplanned = item.unplannedMinutes
                            if (unplanned != null && unplanned > 0) {
                                MiniTaskTagPill(
                                    text = "待排 ${formatCompactMinutes(unplanned)}",
                                    bg = AndroidKaiXuColors.PrimarySoft,
                                    fg = AndroidKaiXuColors.Primary,
                                )
                            } else if (item.activeSessionCount == 0 && (task.estimatedMinutes ?: 0) > 0) {
                                MiniTaskTagPill(
                                    text = "预估 ${formatCompactMinutes(task.estimatedMinutes!!)}",
                                    bg = AndroidKaiXuColors.PillTrack,
                                    fg = AndroidKaiXuColors.Muted,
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
private fun MiniTaskTagPill(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.5.dp),
    ) {
        Text(
            text = text,
            style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 与桌面端 InlineEditorContent / TaskRecordView 对齐的任务新建与详情编辑面板：
 * 支持标题、状态、优先级、工作区归属、年/月/日输入与迷你月历选择截止日期、内联预估数值+单位下拉框、备注与删除。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopAlignedTaskEditorContent(
    existing: TaskListItem?,
    workspaces: List<Workspace>,
    today: LocalDate,
    defaultWorkspaceId: String?,
    taskUseCases: TaskUseCases,
    onBack: () -> Unit,
    onSaved: () -> Unit,
    onRequestCompleteWithDecision: (CompleteTaskResult.NeedsFutureSessionDecision) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val originalTask = existing?.task
    val isCreating = originalTask == null
    val editable = existing?.canEdit ?: true

    var title by remember(originalTask) { mutableStateOf(originalTask?.title.orEmpty()) }
    var description by remember(originalTask) { mutableStateOf(originalTask?.description.orEmpty()) }
    var priority by remember(originalTask) { mutableStateOf(originalTask?.priority ?: TaskPriority.NORMAL) }
    var status by remember(originalTask) { mutableStateOf(originalTask?.status ?: TaskStatus.TODO) }
    var workspaceId by remember(originalTask) {
        mutableStateOf(if (isCreating) defaultWorkspaceId else originalTask?.workspaceId)
    }

    val initialDeadlineDate: LocalDate? = remember(originalTask) {
        when (val dl = originalTask?.deadline ?: TaskDeadline.None) {
            TaskDeadline.None -> null
            is TaskDeadline.DateOnly -> runCatching { LocalDate.parse(dl.date) }.getOrNull()
            is TaskDeadline.ExactTime -> Instant.ofEpochMilli(dl.epochMillis).atZone(TaskZone).toLocalDate()
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    var deadlineTime by remember(originalTask) {
        mutableStateOf(originalTask?.deadlineAt?.let { Instant.ofEpochMilli(it).atZone(TaskZone).toLocalTime() })
    }
    var hasDeadline by remember(originalTask) { mutableStateOf(initialDeadlineDate != null) }
    var deadlineDate by remember(originalTask) { mutableStateOf(initialDeadlineDate ?: today) }

    val initialMinutes = originalTask?.estimatedMinutes?.takeIf { it > 0 }
    val initialUnit = remember(initialMinutes) {
        when {
            initialMinutes != null && initialMinutes >= 1440 && initialMinutes % 1440 == 0 -> EstimateUnit.DAYS
            initialMinutes != null && initialMinutes >= 60 && initialMinutes % 60 == 0 -> EstimateUnit.HOURS
            else -> EstimateUnit.MINUTES
        }
    }
    var estimateUnit by remember(originalTask) { mutableStateOf(initialUnit) }
    var estimateText by remember(originalTask) {
        mutableStateOf(initialMinutes?.let { (it / initialUnit.minutesPerUnit).toString() }.orEmpty())
    }

    var busy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val estimatedMinutes: Int? = remember(estimateText, estimateUnit) {
        if (estimateText.isBlank()) null
        else estimateText.toDoubleOrNull()?.takeIf { it > 0.0 }?.let {
            (it * estimateUnit.minutesPerUnit).roundToInt().coerceIn(1, 100_000)
        }
    }

    fun submitSave() {
        if (busy || !editable) return
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) {
            errorMessage = "请输入任务名称"
            return
        }
        busy = true
        errorMessage = null
        val targetDeadline = when {
            !hasDeadline -> TaskDeadline.None
            deadlineTime != null -> TaskDeadline.ExactTime(
                deadlineDate.atTime(requireNotNull(deadlineTime)).atZone(TaskZone).toInstant().toEpochMilli()
            )
            else -> TaskDeadline.DateOnly(deadlineDate.toString())
        }
        val draft = TaskDraft(
            title = trimmedTitle,
            description = description.trim().ifEmpty { null },
            workspaceId = workspaceId,
            priority = priority,
            deadline = targetDeadline,
            estimatedMinutes = estimatedMinutes,
            blockedNote = originalTask?.blockedNote,
            details = originalTask?.let { TaskDetails(it.assigneeUserId, it.stages) },
        )
        scope.launch {
            try {
                if (originalTask == null) {
                    val created = taskUseCases.createFromDraft(draft)
                    if (status == TaskStatus.IN_PROGRESS) {
                        taskUseCases.updateFromDraft(created.id, draft, nextStatus = TaskStatus.IN_PROGRESS)
                    } else if (status == TaskStatus.COMPLETED) {
                        taskUseCases.complete(created.id)
                    }
                    onSaved()
                } else {
                    if (originalTask.status == TaskStatus.COMPLETED && status != TaskStatus.COMPLETED) {
                        val reopened = taskUseCases.reopen(originalTask.id, targetStatus = status)
                        taskUseCases.updateFromDraft(reopened.id, draft, nextStatus = status)
                        onSaved()
                    } else if (originalTask.status != TaskStatus.COMPLETED && status == TaskStatus.COMPLETED) {
                        val updated = taskUseCases.updateFromDraft(
                            taskId = originalTask.id,
                            draft = draft,
                            expectedOriginal = originalTask,
                            nextStatus = originalTask.status,
                        )
                        when (val completeRes = taskUseCases.complete(updated.id)) {
                            is CompleteTaskResult.Completed -> onSaved()
                            is CompleteTaskResult.NeedsFutureSessionDecision -> {
                                onRequestCompleteWithDecision(completeRes)
                            }
                        }
                    } else {
                        val nextNonComplete = if (status == TaskStatus.COMPLETED) null else status
                        taskUseCases.updateFromDraft(
                            taskId = originalTask.id,
                            draft = draft,
                            expectedOriginal = originalTask,
                            nextStatus = nextNonComplete,
                        )
                        onSaved()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                errorMessage = e.message ?: "保存失败，请检查输入后重试。"
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 15.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 顶部返回与删除操作栏
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AndroidPillButton(
                text = "任务列表",
                onClick = onBack,
                tone = AndroidPillTone.SECONDARY,
                enabled = !busy,
                minHeight = 32.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                leading = {
                    AndroidVectorGlyph(
                        kind = AndroidGlyphKind.CHEVRON_LEFT,
                        color = AndroidKaiXuColors.Ink,
                        modifier = Modifier.size(12.dp),
                    )
                },
            )
            if (originalTask != null && originalTask.workspaceId == null && editable) {
                AndroidPillButton(
                    text = "删除",
                    onClick = { confirmDelete = true },
                    tone = AndroidPillTone.GHOST,
                    enabled = !busy,
                    minHeight = 32.dp,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    leading = {
                        AndroidVectorGlyph(
                            kind = AndroidGlyphKind.TRASH,
                            color = AndroidKaiXuColors.LiveAccent,
                            modifier = Modifier.size(13.dp),
                        )
                    },
                )
            }
        }

        Text(
            text = when {
                isCreating -> "新建任务"
                editable -> "编辑任务"
                else -> "任务详情"
            },
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = AndroidKaiXuColors.Ink,
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            if (!editable) {
                AndroidSubSurface(
                    backgroundColor = AndroidKaiXuColors.SharedTint,
                    borderColor = AndroidKaiXuColors.SharedAccent.copy(alpha = .26f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = if (existing?.workspaceArchived == true) "所属工作区已归档，当前任务仅支持只读查看。" else "当前账号对该共享任务仅具备只读权限。",
                        fontSize = 12.sp,
                        color = AndroidKaiXuColors.SharedAccent,
                    )
                }
            }

            AndroidSoftInput(
                label = "名称",
                value = title,
                onValueChange = { title = it; errorMessage = null },
                placeholder = "输入任务标题…",
                enabled = editable && !busy,
                isError = errorMessage != null && title.isBlank(),
            )

            // 状态与优先级
            FilterSectionBlock("状态") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        TaskStatus.TODO to "待办",
                        TaskStatus.IN_PROGRESS to "进行中",
                        TaskStatus.COMPLETED to "已完成",
                    ).forEach { (itemStatus, label) ->
                        AndroidChoicePill(
                            label = label,
                            selected = status == itemStatus,
                            enabled = editable && !busy,
                            onClick = { status = itemStatus },
                        )
                    }
                }
            }

            FilterSectionBlock("优先级") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        TaskPriority.LOW to "低",
                        TaskPriority.NORMAL to "普通",
                        TaskPriority.HIGH to "高",
                        TaskPriority.URGENT to "紧急",
                    ).forEach { (itemPriority, label) ->
                        AndroidChoicePill(
                            label = label,
                            selected = priority == itemPriority,
                            enabled = editable && !busy,
                            onClick = { priority = itemPriority },
                        )
                    }
                }
            }

            // 任务总预估：对齐桌面端「数值输入框 + 分钟/小时/天独立单位下拉框」
            FilterSectionBlock("任务总预估") {
                InlineAndroidEstimateField(
                    value = estimateText,
                    unit = estimateUnit,
                    enabled = editable && !busy,
                    onValueChange = { estimateText = it },
                    onUnitChange = { estimateUnit = it },
                )
            }

            // 截止日期：对齐桌面端快捷日期选项 + 年/月/日三段输入与展开式迷你月历
            FilterSectionBlock("截止日期") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AndroidChoicePill(
                            label = "不设截止",
                            selected = !hasDeadline,
                            enabled = editable && !busy,
                            onClick = { hasDeadline = false },
                        )
                        AndroidChoicePill(
                            label = "今天",
                            selected = hasDeadline && deadlineDate == today,
                            enabled = editable && !busy,
                            onClick = {
                                hasDeadline = true
                                deadlineDate = today
                            },
                        )
                        AndroidChoicePill(
                            label = "明天",
                            selected = hasDeadline && deadlineDate == today.plusDays(1),
                            enabled = editable && !busy,
                            onClick = {
                                hasDeadline = true
                                deadlineDate = today.plusDays(1)
                            },
                        )
                        AndroidChoicePill(
                            label = "下周",
                            selected = hasDeadline && deadlineDate == today.plusWeeks(1),
                            enabled = editable && !busy,
                            onClick = {
                                hasDeadline = true
                                deadlineDate = today.plusWeeks(1)
                            },
                        )
                        if (hasDeadline && deadlineDate !in setOf(today, today.plusDays(1), today.plusWeeks(1))) {
                            AndroidChoicePill(
                                label = "自选日期",
                                selected = true,
                                enabled = editable && !busy,
                                onClick = {},
                            )
                        } else if (!hasDeadline) {
                            AndroidChoicePill(
                                label = "自选日期",
                                selected = false,
                                enabled = editable && !busy,
                                onClick = { hasDeadline = true },
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = hasDeadline,
                        enter = fadeIn(tween(150)) + expandVertically(tween(180)),
                        exit = fadeOut(tween(110)) + shrinkVertically(tween(140)),
                    ) {
                        AndroidDateTripletPicker(
                            selectedDate = deadlineDate,
                            today = today,
                            enabled = editable && !busy,
                            onDateChange = { deadlineDate = it },
                        )
                    }
                    if (hasDeadline) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AndroidPillButton(deadlineTime?.toString()?.take(5) ?: "设置具体时间", {
                                android.app.TimePickerDialog(context, { _, hour, minute ->
                                    deadlineTime = java.time.LocalTime.of(hour, minute)
                                }, deadlineTime?.hour ?: 18, deadlineTime?.minute ?: 0, true).show()
                            }, enabled = editable && !busy)
                            if (deadlineTime != null) AndroidPillButton("仅日期", { deadlineTime = null }, enabled = editable && !busy)
                        }
                    }
                }
            }

            // 已有任务保留原归属，移动端只在创建时选工作区。
            FilterSectionBlock("工作区归属") {
                if (!isCreating) {
                    val wsLabel = existing?.workspaceName ?: if (workspaceId == null) "独立事项" else "工作区"
                    AndroidChoicePill(label = wsLabel, selected = true, enabled = false, onClick = {})
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AndroidChoicePill(
                            label = "独立事项",
                            selected = workspaceId == null,
                            enabled = !busy,
                            onClick = { workspaceId = null },
                        )
                        workspaces.filter { it.status != WorkspaceStatus.ARCHIVED && "CREATE_TASK" in it.allowedActions.orEmpty() }.forEach { ws ->
                            AndroidChoicePill(
                                label = ws.name,
                                selected = workspaceId == ws.id,
                                enabled = !busy,
                                onClick = { workspaceId = ws.id },
                            )
                        }
                    }
                }
            }

            AndroidSoftInput(
                label = "备注（选填）",
                value = description,
                onValueChange = { description = it },
                placeholder = "补充任务说明、参考资料或要点…",
                enabled = editable && !busy,
                singleLine = false,
            )
        }

        errorMessage?.let { err ->
            Text(err, fontSize = 12.sp, color = AndroidKaiXuColors.LiveAccent)
        }

        if (editable) {
            AndroidHairlineDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AndroidPillButton(
                    text = "取消",
                    onClick = onBack,
                    modifier = Modifier.weight(1f),
                    tone = AndroidPillTone.SECONDARY,
                    enabled = !busy,
                    minHeight = 42.dp,
                )
                AndroidPillButton(
                    text = when {
                        busy -> "保存中…"
                        isCreating -> "创建任务"
                        else -> "保存修改"
                    },
                    onClick = ::submitSave,
                    modifier = Modifier.weight(1.3f),
                    tone = AndroidPillTone.PRIMARY,
                    enabled = !busy && title.isNotBlank(),
                    minHeight = 42.dp,
                )
            }
        }
    }

    if (confirmDelete && originalTask != null) {
        AndroidModalDialog(
            title = "删除任务？",
            subtitle = "「${originalTask.title}」删除后不可恢复，关联的未来工作时段将自动脱链。",
            onDismissRequest = { if (!busy) confirmDelete = false },
            actions = {
                AndroidPillButton("取消", { confirmDelete = false }, tone = AndroidPillTone.SECONDARY, enabled = !busy)
                AndroidPillButton(
                    text = "确认删除",
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                taskUseCases.delete(originalTask.id)
                                confirmDelete = false
                                onSaved()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (e: Exception) {
                                confirmDelete = false
                                errorMessage = e.message ?: "删除失败，请稍后重试。"
                            } finally {
                                busy = false
                            }
                        }
                    },
                    tone = AndroidPillTone.DANGER,
                    enabled = !busy,
                )
            },
        ) {}
    }
}

/** 与桌面端单任务排期完全同款的内联「数值输入框 + 分钟/小时/天独立单位下拉框」。 */
@Composable
private fun InlineAndroidEstimateField(
    value: String,
    unit: EstimateUnit,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    onUnitChange: (EstimateUnit) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val chevronAngle by animateFloatAsState(
        targetValue = if (menuOpen) 180f else 0f,
        animationSpec = spring(dampingRatio = .82f, stiffness = 420f),
        label = "est-unit-chevron",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .width(104.dp)
                .height(38.dp)
                .clip(shape)
                .background(if (focused && enabled) Color.White else AndroidKaiXuColors.SubCardBg)
                .border(
                    width = if (focused && enabled) 1.3.dp else 1.dp,
                    color = if (focused && enabled) AndroidKaiXuColors.Primary else AndroidKaiXuColors.SubCardBorder,
                    shape = shape,
                )
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (value.isEmpty()) {
                Text("未设置", fontSize = 13.sp, color = AndroidKaiXuColors.Subtle)
            }
            BasicTextField(
                value = value,
                onValueChange = { next ->
                    if (next.length <= 6 && next.count { it == '.' } <= 1 && next.all { it.isDigit() || it == '.' }) {
                        onValueChange(next)
                    }
                },
                enabled = enabled,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = TextStyle(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AndroidKaiXuColors.Ink,
                    textAlign = TextAlign.Center,
                    fontFeatureSettings = "tnum",
                ),
                cursorBrush = SolidColor(AndroidKaiXuColors.Primary),
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            )
        }

        Box {
            Row(
                modifier = Modifier
                    .height(38.dp)
                    .clip(shape)
                    .background(if (menuOpen) AndroidKaiXuColors.PrimarySoft else AndroidKaiXuColors.SubCardBg)
                    .border(
                        width = 1.dp,
                        color = if (menuOpen) AndroidKaiXuColors.PrimaryBorder else AndroidKaiXuColors.SubCardBorder,
                        shape = shape,
                    )
                    .clickable(enabled = enabled) { menuOpen = !menuOpen }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = unit.label,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (menuOpen) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Ink,
                )
                AndroidVectorGlyph(
                    kind = AndroidGlyphKind.CHEVRON_DOWN,
                    color = if (menuOpen) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Muted,
                    modifier = Modifier.size(10.dp).rotate(chevronAngle),
                )
            }

            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                shape = RoundedCornerShape(12.dp),
                containerColor = Color.White,
            ) {
                EstimateUnit.entries.forEach { option ->
                    val selected = option == unit
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = option.label,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Ink,
                            )
                        },
                        onClick = {
                            onUnitChange(option)
                            menuOpen = false
                        },
                    )
                }
            }
        }

        if (value.isNotEmpty() && enabled) {
            AndroidPillButton(
                text = "清空",
                onClick = { onValueChange("") },
                tone = AndroidPillTone.GHOST,
                minHeight = 32.dp,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

/** 与桌面端首页快捷创建条 SharedDateTripletPicker 同源的「年/月/日三段输入 + 右侧日历展开」选择器。 */
@Composable
internal fun AndroidDateTripletPicker(
    selectedDate: LocalDate,
    today: LocalDate,
    enabled: Boolean,
    onDateChange: (LocalDate) -> Unit,
) {
    var yearText by remember(selectedDate) { mutableStateOf(selectedDate.year.toString().padStart(4, '0')) }
    var monthText by remember(selectedDate) { mutableStateOf(selectedDate.monthValue.toString().padStart(2, '0')) }
    var dayText by remember(selectedDate) { mutableStateOf(selectedDate.dayOfMonth.toString().padStart(2, '0')) }
    var calendarOpen by remember { mutableStateOf(false) }
    var viewMonth by remember(selectedDate) { mutableStateOf(YearMonth.from(selectedDate)) }

    fun tryCommit(yStr: String, mStr: String, dStr: String) {
        val y = yStr.toIntOrNull()
        val m = mStr.toIntOrNull()
        if (y != null && y in 1970..9999 && m != null && m in 1..12) {
            viewMonth = YearMonth.of(y, m)
            val d = dStr.toIntOrNull()
            if (d != null && d in 1..31) {
                runCatching { LocalDate.of(y, m, d) }.getOrNull()?.let { parsed ->
                    if (parsed != selectedDate) onDateChange(parsed)
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White)
                .border(1.dp, AndroidKaiXuColors.SubCardBorder, RoundedCornerShape(10.dp))
                .padding(start = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            DateSegmentBox(
                value = yearText,
                maxLen = 4,
                width = 50.dp,
                enabled = enabled,
                onValueChange = {
                    yearText = it
                    tryCommit(it, monthText, dayText)
                },
            )
            Text("年", fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
            DateSegmentBox(
                value = monthText,
                maxLen = 2,
                width = 34.dp,
                enabled = enabled,
                onValueChange = {
                    monthText = it
                    tryCommit(yearText, it, dayText)
                },
            )
            Text("月", fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
            DateSegmentBox(
                value = dayText,
                maxLen = 2,
                width = 34.dp,
                enabled = enabled,
                onValueChange = {
                    dayText = it
                    tryCommit(yearText, monthText, it)
                },
            )
            Text("日", fontSize = 12.sp, color = AndroidKaiXuColors.Muted)

            Spacer(Modifier.weight(1f))
            Box(Modifier.width(1.dp).height(18.dp).background(AndroidKaiXuColors.Hairline))
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (calendarOpen) AndroidKaiXuColors.PrimarySoft else Color.Transparent)
                    .clickable(enabled = enabled) { calendarOpen = !calendarOpen },
                contentAlignment = Alignment.Center,
            ) {
                AndroidVectorGlyph(
                    kind = AndroidGlyphKind.CALENDAR,
                    color = if (calendarOpen) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Muted,
                    modifier = Modifier.size(15.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = calendarOpen,
            enter = fadeIn(tween(150)) + expandVertically(tween(180)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(140)),
        ) {
            AndroidMiniMonthCalendar(
                month = viewMonth,
                selectedDate = selectedDate,
                today = today,
                onPrevMonth = { viewMonth = viewMonth.minusMonths(1) },
                onNextMonth = { viewMonth = viewMonth.plusMonths(1) },
                onSelectDate = { picked ->
                    onDateChange(picked)
                    calendarOpen = false
                },
            )
        }
    }
}

@Composable
private fun DateSegmentBox(
    value: String,
    maxLen: Int,
    width: androidx.compose.ui.unit.Dp,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
) {
    BasicTextField(
        value = value,
        onValueChange = { next ->
            if (next.length <= maxLen && next.all(Char::isDigit)) {
                onValueChange(next)
            }
        },
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        textStyle = TextStyle(
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = AndroidKaiXuColors.Ink,
            textAlign = TextAlign.Center,
            fontFeatureSettings = "tnum",
        ),
        cursorBrush = SolidColor(AndroidKaiXuColors.Primary),
        modifier = Modifier
            .width(width)
            .clip(RoundedCornerShape(6.dp))
            .background(AndroidKaiXuColors.SubCardBg)
            .padding(vertical = 4.dp),
    )
}

@Composable
private fun AndroidMiniMonthCalendar(
    month: YearMonth,
    selectedDate: LocalDate,
    today: LocalDate,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
) {
    val weekHeaders = listOf("一", "二", "三", "四", "五", "六", "日")
    val firstDay = month.atDay(1)
    val leadingEmpty = firstDay.dayOfWeek.value - 1
    val daysInMonth = month.lengthOfMonth()
    val totalCells = ((leadingEmpty + daysInMonth + 6) / 7) * 7

    AndroidSubSurface(contentPadding = PaddingValues(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AndroidIconCircleButton(onClick = onPrevMonth, size = 26.dp) {
                AndroidVectorGlyph(AndroidGlyphKind.CHEVRON_LEFT, AndroidKaiXuColors.Muted, Modifier.size(12.dp))
            }
            Text(
                text = "${month.year}年${month.monthValue}月",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = AndroidKaiXuColors.Ink,
            )
            AndroidIconCircleButton(onClick = onNextMonth, size = 26.dp) {
                AndroidVectorGlyph(AndroidGlyphKind.CHEVRON_RIGHT, AndroidKaiXuColors.Muted, Modifier.size(12.dp))
            }
        }

        Row(Modifier.fillMaxWidth()) {
            weekHeaders.forEach { label ->
                Text(
                    text = label,
                    fontSize = 11.sp,
                    color = AndroidKaiXuColors.Subtle,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        for (row in 0 until (totalCells / 7)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                for (col in 0..6) {
                    val cell = row * 7 + col
                    val dayNum = cell - leadingEmpty + 1
                    if (dayNum !in 1..daysInMonth) {
                        Spacer(Modifier.weight(1f).height(30.dp))
                    } else {
                        val date = month.atDay(dayNum)
                        val isSelected = date == selectedDate
                        val isToday = date == today
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(30.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(27.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) AndroidKaiXuColors.Primary else Color.Transparent)
                                    .then(
                                        if (isToday && !isSelected) Modifier.border(1.dp, AndroidKaiXuColors.PrimaryBorder, CircleShape)
                                        else Modifier,
                                    )
                                    .clickable { onSelectDate(date) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "$dayNum",
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Medium,
                                    color = when {
                                        isSelected -> Color.White
                                        isToday -> AndroidKaiXuColors.Primary
                                        else -> AndroidKaiXuColors.Ink
                                    },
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
private fun FilterSectionBlock(
    label: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = AndroidKaiXuColors.Muted,
        )
        content()
    }
}

@Composable
private fun CompactFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .height(27.dp)
            .clip(shape)
            .background(if (selected) AndroidKaiXuColors.Primary else Color.White)
            .border(1.dp, if (selected) AndroidKaiXuColors.Primary else AndroidKaiXuColors.SubCardBorder, shape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else AndroidKaiXuColors.Muted,
            maxLines = 1,
        )
    }
}

@Composable
private fun ActiveFilterSummaryChip(
    label: String,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier
            .height(24.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(AndroidKaiXuColors.PrimarySoft)
            .border(.8.dp, AndroidKaiXuColors.PrimaryBorder, RoundedCornerShape(999.dp))
            .clickable(role = Role.Button, onClick = onClear)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = AndroidKaiXuColors.Primary,
            maxLines = 1,
        )
        AndroidVectorGlyph(
            kind = AndroidGlyphKind.CLOSE,
            color = AndroidKaiXuColors.Primary,
            modifier = Modifier.size(8.dp),
        )
    }
}

private fun formatTaskDeadlineBadge(task: Task, isOverdue: Boolean, today: LocalDate): String? {
    val date = when (val dl = task.deadline) {
        TaskDeadline.None -> return null
        is TaskDeadline.DateOnly -> runCatching { LocalDate.parse(dl.date) }.getOrNull() ?: return dl.date
        is TaskDeadline.ExactTime -> Instant.ofEpochMilli(dl.epochMillis).atZone(TaskZone).toLocalDate()
    }
    val dayStr = when (date) {
        today -> "今天"
        today.plusDays(1) -> "明天"
        today.minusDays(1) -> "昨天"
        else -> if (date.year == today.year) "${date.monthValue}月${date.dayOfMonth}日" else "${date.year}/${date.monthValue}/${date.dayOfMonth}"
    }
    return if (isOverdue && task.status != TaskStatus.COMPLETED) {
        "逾期 · $dayStr"
    } else if (date == today) {
        "今天截止"
    } else if (date == today.plusDays(1)) {
        "明天截止"
    } else {
        "$dayStr 截止"
    }
}

private fun formatCompactMinutes(minutes: Int): String = when {
    minutes >= 1440 && minutes % 1440 == 0 -> "${minutes / 1440} 天"
    minutes >= 60 && minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "$minutes 分钟"
}
