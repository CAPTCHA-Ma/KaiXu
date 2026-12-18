package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.core.platform.LocalZone
import com.kaixu.desktop.app.WorkspaceSharingPreview
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPanelSurface
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.model.tasks.TaskDraft
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.workspaces.CourseRelationState
import com.kaixu.domain.model.workspaces.RelationAction
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.FixedEventConfirmation
import com.kaixu.domain.usecase.scheduling.FixedEventSaveResult
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.scheduling.ScheduleConflictKind
import com.kaixu.domain.usecase.tasks.TaskUseCases
import com.kaixu.presentation.state.workspaces.WorkspaceUiState
import com.kaixu.presentation.viewmodel.workspaces.WorkspaceViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val ComposerZone = ZoneId.of("Asia/Shanghai")
private val ComposerLocalZone = LocalZone.of("Asia/Shanghai")
private val CompactTimeFmt = DateTimeFormatter.ofPattern("MM/dd HH:mm")

@Composable
internal fun WorkspaceFormField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    singleLine: Boolean = true,
    minHeight: Dp = if (singleLine) 36.dp else 72.dp,
    maxHeight: Dp = Dp.Unspecified,
    enabled: Boolean = true,
    errorText: String? = null,
    testTag: String? = null,
) {
    val palette = currentKaiXuPalette
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        if (focused) Color.White else DesktopSurfaceTokens.SubCardBg,
        DesktopSurfaceTokens.colorTween(150),
        label = "form-bg-$label",
    )
    val border by animateColorAsState(
        when {
            errorText != null -> palette.liveAccent
            focused -> palette.primary
            else -> DesktopSurfaceTokens.NeutralBorder
        },
        DesktopSurfaceTokens.colorTween(150),
        label = "form-bd-$label",
    )
    val shape = RoundedCornerShape(10.dp)

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label,
            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
            color = palette.muted,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight, max = maxHeight)
                .clip(shape)
                .background(bg)
                .border(if (focused || errorText != null) 1.2.dp else 1.dp, border, shape)
                .padding(horizontal = 12.dp, vertical = 8.5.dp),
            contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(
                    text = placeholder,
                    style = TextStyle(fontSize = 13.sp, lineHeight = 19.sp),
                    color = palette.subtle,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = singleLine,
                cursorBrush = SolidColor(palette.primary),
                textStyle = TextStyle(
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Normal,
                    color = palette.ink,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
            )
        }
        if (!errorText.isNullOrBlank()) {
            Text(
                text = errorText,
                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                color = palette.liveAccent,
            )
        }
    }
}

// ==================== 关联课程页内胶囊选择器（彻底取代 Popup 二级菜单） ====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceCourseInlineSelector(
    state: WorkspaceUiState,
    vm: WorkspaceViewModel,
    editing: Workspace?,
) {
    val draft = state.draft ?: return
    if (draft.kind != WorkspaceKind.PROJECT) return
    val palette = currentKaiXuPalette
    val privateCourse = editing?.courseRelationState == CourseRelationState.PRIVATE

    if (vm.canChangeCourse(editing)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FormCaption("关联课程")
                if (privateCourse && draft.relation == RelationAction.KEEP) {
                    Text(
                        text = "当前：私人课程",
                        style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                        color = palette.primary,
                    )
                }
            }
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = !state.isSaving,
                        onClick = {},
                    )
                    .testTag("workspace-course"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val noneSelected = draft.linkedCourseId == null && !(privateCourse && draft.relation == RelationAction.KEEP)
                WorkspaceFilterChipPill(
                    label = if (privateCourse) "解除关联" else "独立项目",
                    selected = noneSelected,
                    enabled = !state.isSaving,
                    onClick = { vm.onDraftCourseChanged(null) },
                )
                state.activeCourses.forEach { activeCourse ->
                    WorkspaceFilterChipPill(
                        label = activeCourse.name,
                        selected = draft.linkedCourseId == activeCourse.id,
                        enabled = !state.isSaving,
                        onClick = { vm.onDraftCourseChanged(activeCourse.id) },
                    )
                }
            }
            if (!draft.courseError.isNullOrBlank()) {
                Text(
                    text = draft.courseError.orEmpty(),
                    style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                    color = palette.liveAccent,
                )
            }
        }
    } else if (privateCourse || state.selectedDraftCourse != null) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FormCaption("关联课程")
            Text(
                text = if (privateCourse) "私人课程" else state.selectedDraftCourse?.name.orEmpty(),
                style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                color = palette.ink,
            )
        }
    }
}

// ==================== 1. 新建工作区全画布独立页面（无模态遮罩） ====================

@Composable
internal fun WorkspaceCreateScreen(
    state: WorkspaceUiState,
    vm: WorkspaceViewModel,
    accountSpace: Boolean,
    modifier: Modifier = Modifier,
) {
    val draft = state.draft ?: return
    val palette = currentKaiXuPalette
    val scrollState = rememberScrollState()

    DesktopPanelSurface(
        modifier = modifier
            .fillMaxSize()
            .workspaceStaggeredEntrance(key = "create-workspace", slideDp = 6.dp)
            .testTag("workspace-editor-modal"),
    ) {
        Column(Modifier.fillMaxSize()) {
            // 顶部导航头
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    WorkspaceBackPill(
                        label = "← 返回",
                        enabled = !state.isSaving,
                        onClick = vm::cancelDraft,
                    )
                    Text(
                        text = "新建工作区",
                        style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.2).sp),
                        color = palette.ink,
                    )
                }

                WorkspaceSegmentedTrack(
                    options = listOf(
                        WorkspaceSegmentOption(
                            value = WorkspaceKind.COURSE,
                            label = "课程",
                            icon = WorkspaceIconKind.COURSE,
                            tag = "workspace-kind-COURSE",
                        ),
                        WorkspaceSegmentOption(
                            value = WorkspaceKind.PROJECT,
                            label = "项目",
                            icon = WorkspaceIconKind.PROJECT,
                            tag = "workspace-kind-PROJECT",
                        ),
                    ),
                    selected = draft.kind,
                    onSelect = vm::onDraftKindChanged,
                    enabled = !state.isSaving,
                )
            }

            DesktopHairlineDivider()
            WorkspaceSlimLoadingBar(visible = state.isSaving)

            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState)
                        .padding(horizontal = 24.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 680.dp)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        WorkspaceFormField(
                            label = "名称",
                            value = draft.name,
                            onValueChange = vm::onDraftNameChanged,
                            placeholder = if (draft.kind == WorkspaceKind.COURSE) "如 软件工程" else "如 课程设计高保真原型",
                            singleLine = true,
                            enabled = !state.isSaving,
                            errorText = draft.nameError,
                            testTag = "workspace-name",
                        )

                        WorkspaceFormField(
                            label = "说明",
                            value = draft.description,
                            onValueChange = vm::onDraftDescriptionChanged,
                            placeholder = "选填",
                            singleLine = false,
                            minHeight = 76.dp,
                            enabled = !state.isSaving,
                            testTag = "workspace-description",
                        )

                        WorkspaceFields(draft.kind, draft.details, !state.isSaving, vm::onDraftDetailsChanged)

                        WorkspaceCourseInlineSelector(
                            state = state,
                            vm = vm,
                            editing = null,
                        )

                        if (!draft.saveError.isNullOrBlank()) {
                            WorkspaceAlertBanner(message = draft.saveError.orEmpty(), isError = true)
                        }

                        DesktopHairlineDivider()

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        ) {
                            DesktopPillButton(
                                text = "取消",
                                tone = DesktopPillTone.GHOST,
                                enabled = !state.isSaving,
                                onClick = vm::cancelDraft,
                            )
                            DesktopPillButton(
                                text = if (state.isSaving) "保存中…" else "保存",
                                tone = DesktopPillTone.PRIMARY,
                                enabled = !state.isSaving,
                                onClick = vm::saveDraft,
                                modifier = Modifier.testTag("workspace-editor-save"),
                            )
                        }
                    }
                }
                WorkspaceVerticalScrollbar(scrollState, Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

// ==================== 2. 工作区详情头部页内编辑区（与事项详情页内编辑完全对齐） ====================

@Composable
internal fun WorkspaceInlineEditFields(
    space: Workspace,
    state: WorkspaceUiState,
    vm: WorkspaceViewModel,
    accountSpace: Boolean,
) {
    val draft = state.draft ?: return
    val palette = currentKaiXuPalette

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("workspace-editor-modal"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (draft.correct) {
            val issue = draft.original?.issue
            DesktopSubSurface(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (issue?.version != null) "服务器当前版本 v${issue.version}" else "服务器状态对照",
                        style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        color = palette.primary,
                    )
                    if (!issue?.serverName.isNullOrBlank()) {
                        Text(
                            text = issue?.serverName.orEmpty(),
                            style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                            color = palette.ink,
                        )
                    }
                    if (!issue?.serverDescription.isNullOrBlank()) {
                        Text(
                            text = issue?.serverDescription.orEmpty(),
                            style = TextStyle(fontSize = 12.sp),
                            color = palette.muted,
                        )
                    }
                }
            }
        }

        WorkspaceFormField(
            label = "名称",
            value = draft.name,
            onValueChange = vm::onDraftNameChanged,
            placeholder = if (draft.kind == WorkspaceKind.COURSE) "如 软件工程" else "如 课程设计高保真原型",
            singleLine = true,
            enabled = !state.isSaving,
            errorText = draft.nameError,
            testTag = "workspace-name",
        )

        WorkspaceFormField(
            label = "说明",
            value = draft.description,
            onValueChange = vm::onDraftDescriptionChanged,
            placeholder = "选填",
            singleLine = false,
            minHeight = 68.dp,
            maxHeight = 136.dp,
            enabled = !state.isSaving,
            testTag = "workspace-description",
        )

        if (draft.correct) draft.original?.let { original ->
            original.issue?.profile?.let { profile ->
                profile.conflicts.forEach { field ->
                    Text(field.label + if (field in draft.resolved) " · 已选择" else " · 两端均有修改",
                        color = palette.ink, fontWeight = FontWeight.SemiBold)
                    listOf(false, true).forEach { remote ->
                        val value = field.read(if (remote) profile.remote else original.details)
                        val chosen = field in draft.resolved && field.read(draft.details) == value
                        val side = if (remote) "另一端" else "本机"
                        val label = when (value) {
                            null -> "清空此项"
                            is com.kaixu.domain.model.workspaces.Assessment -> assessmentOptions.toMap().getValue(value)
                            is com.kaixu.domain.model.workspaces.ProjectPhase -> phaseOptions.toMap().getValue(value)
                            else -> value.toString()
                        }
                        Column(Modifier.fillMaxWidth().testTag("resolve-${field.name}-$remote")
                            .background(if (chosen) palette.primarySoft else palette.muted.copy(alpha = .06f),
                                RoundedCornerShape(10.dp))
                            .clickable(enabled = !state.isSaving) { vm.resolveField(field, remote) }
                            .padding(12.dp)) {
                            Text(if (chosen) "✓ $side" else side, fontSize = 12.sp,
                                color = if (chosen) palette.primary else palette.muted)
                            Text(label, color = palette.ink, fontSize = 14.sp, lineHeight = 21.sp)
                        }
                    }
                }
            }
        }
        WorkspaceFields(draft.kind, draft.details, !state.isSaving, vm::onDraftDetailsChanged)

        WorkspaceCourseInlineSelector(
            state = state,
            vm = vm,
            editing = space,
        )

        if (!draft.saveError.isNullOrBlank()) {
            WorkspaceAlertBanner(message = draft.saveError.orEmpty(), isError = true)
        }
    }
}

// ==================== 3. 右栏子视图：个人项目转为共享项目预览确认 ====================

@Composable
internal fun WorkspaceSharePreviewSubPanel(
    preview: WorkspaceSharingPreview?,
    loading: Boolean,
    busy: Boolean,
    errorMessage: String?,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        WorkspaceBackPill(
            label = "← 返回概览",
            enabled = !busy && !loading,
            onClick = onBack,
        )

        Text(
            text = "转为共享项目",
            style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold),
            color = palette.ink,
        )

        if (loading) {
            WorkspaceSlimLoadingBar(visible = true)
        } else if (preview != null) {
            DesktopSubSurface(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(13.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (preview.taskTitles.isEmpty()) {
                            "暂无既有任务，后续项目任务与公共日程对受邀成员可见。"
                        } else {
                            "将共享的 ${preview.taskTitles.size} 项任务（个人时段与私人课程不公开）"
                        },
                        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = palette.ink,
                    )
                    preview.taskTitles.take(8).forEach { title ->
                        Text(
                            text = "· $title",
                            style = TextStyle(fontSize = 12.sp),
                            color = palette.muted,
                            maxLines = 1,
                        )
                    }
                    if (preview.taskTitles.size > 8) {
                        Text(
                            text = "等共 ${preview.taskTitles.size} 项",
                            style = TextStyle(fontSize = 11.5.sp),
                            color = palette.subtle,
                        )
                    }
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            WorkspaceAlertBanner(message = errorMessage, isError = true)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            DesktopPillButton(
                text = "取消",
                tone = DesktopPillTone.GHOST,
                enabled = !busy && !loading,
                onClick = onBack,
            )
            DesktopPillButton(
                text = if (busy) "正在开启…" else "确认开启共享",
                tone = DesktopPillTone.PRIMARY,
                enabled = !busy && !loading && preview != null,
                onClick = onConfirm,
            )
        }
    }
}

// ==================== 4. 左栏页内展开：白瓷快捷新建任务卡片（取代浮层弹窗） ====================

private enum class QuickDeadlineMode { NONE, DATE_ONLY, EXACT_TIME }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceInlineTaskComposer(
    workspace: Workspace,
    accountSpace: Boolean,
    taskUseCases: TaskUseCases,
    onCreated: (Task) -> Unit,
    onDismiss: () -> Unit,
    review: FeedDraft? = null,
) {
    val palette = currentKaiXuPalette
    val today = remember { LocalDate.now(ComposerZone) }
    val due = remember { review?.deadlineAt?.let { Instant.ofEpochMilli(it).atZone(ComposerZone) } }
    var title by remember { mutableStateOf(review?.title.orEmpty()) }
    var description by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf(TaskPriority.NORMAL) }
    var deadlineMode by remember { mutableStateOf(if (due == null) QuickDeadlineMode.NONE else QuickDeadlineMode.EXACT_TIME) }
    var dateText by remember { mutableStateOf((due?.toLocalDate() ?: today.plusDays(1)).toString()) }
    var timeText by remember { mutableStateOf(due?.toLocalTime()?.toString() ?: "23:59") }
    var minutes by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .workspacePorcelainCard(
                fx = null,
                restBorder = palette.primaryBorder,
                hoverBorder = palette.primaryBorder,
                cornerRadius = 13.dp,
            )
            .padding(16.dp)
            .testTag("workspace-quick-task-modal"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (review != null) FeedReviewHint(workspace, review)
        WorkspaceFormField(
            label = "任务标题",
            value = title,
            onValueChange = {
                title = it
                error = null
            },
            placeholder = "输入需要推进的任务…",
            singleLine = true,
            enabled = !saving,
            testTag = "workspace-quick-task-title",
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FormCaption("优先级")
                WorkspaceSegmentedTrack(
                    options = listOf(
                        WorkspaceSegmentOption(TaskPriority.LOW, "低"),
                        WorkspaceSegmentOption(TaskPriority.NORMAL, "普通"),
                        WorkspaceSegmentOption(TaskPriority.HIGH, "高", tag = "task-priority-HIGH"),
                    ),
                    selected = priority,
                    onSelect = { priority = it },
                    enabled = !saving,
                    compact = true,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FormCaption("截止")
                WorkspaceSegmentedTrack(
                    options = listOf(
                        WorkspaceSegmentOption(QuickDeadlineMode.NONE, "无截止"),
                        WorkspaceSegmentOption(QuickDeadlineMode.DATE_ONLY, "仅日期"),
                        WorkspaceSegmentOption(QuickDeadlineMode.EXACT_TIME, "具体时刻"),
                    ),
                    selected = deadlineMode,
                    onSelect = {
                        deadlineMode = it
                        error = null
                    },
                    enabled = !saving,
                    compact = true,
                )
            }
        }

        if (deadlineMode != QuickDeadlineMode.NONE) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "今天" to today.toString(),
                        "明天" to today.plusDays(1).toString(),
                        "三天后" to today.plusDays(3).toString(),
                        "下周" to today.plusDays(7).toString(),
                    ).forEach { (presetLabel, presetDate) ->
                        WorkspaceFilterChipPill(
                            label = presetLabel,
                            selected = dateText == presetDate,
                            enabled = !saving,
                            onClick = {
                                dateText = presetDate
                                error = null
                            },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) {
                        WorkspaceFormField(
                            label = "日期 (YYYY-MM-DD)",
                            value = dateText,
                            onValueChange = {
                                dateText = it
                                error = null
                            },
                            singleLine = true,
                            enabled = !saving,
                            testTag = "workspace-quick-task-date",
                        )
                    }
                    if (deadlineMode == QuickDeadlineMode.EXACT_TIME) {
                        Box(Modifier.weight(.7f)) {
                            WorkspaceFormField(
                                label = "时刻 (HH:mm)",
                                value = timeText,
                                onValueChange = {
                                    timeText = it
                                    error = null
                                },
                                singleLine = true,
                                enabled = !saving,
                                testTag = "workspace-quick-task-time",
                            )
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FormCaption("预计时长")
                listOf(
                    null to "不设",
                    30 to "30m",
                    60 to "1h",
                    120 to "2h",
                    180 to "3h",
                ).forEach { (mins, label) ->
                    WorkspaceFilterChipPill(
                        label = label,
                        selected = minutes == mins?.toString().orEmpty(),
                        enabled = !saving,
                        onClick = { minutes = mins?.toString().orEmpty() },
                    )
                }
            }
            WorkspaceFormField(
                label = "预计用时（分钟）",
                value = minutes,
                onValueChange = {
                    minutes = it
                    error = null
                },
                placeholder = "选填",
                singleLine = true,
                enabled = !saving,
                testTag = "task-minutes",
            )
        }

        WorkspaceFormField(
            label = "说明",
            value = description,
            onValueChange = { description = it },
            placeholder = "选填",
            singleLine = false,
            minHeight = 56.dp,
            enabled = !saving,
            testTag = "workspace-quick-task-desc",
        )

        if (!error.isNullOrBlank()) {
            WorkspaceAlertBanner(message = error.orEmpty(), isError = true)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            DesktopPillButton(
                text = "取消",
                tone = DesktopPillTone.GHOST,
                enabled = !saving,
                onClick = onDismiss,
            )
            DesktopPillButton(
                text = if (saving) "创建中…" else if (review == null) "创建任务" else "确认创建任务",
                tone = DesktopPillTone.PRIMARY,
                enabled = !saving,
                modifier = Modifier.testTag("workspace-quick-task-save"),
                onClick = {
                    if (saving || review?.maySubmit?.invoke() == false) return@DesktopPillButton
                    if (title.isBlank()) {
                        error = "请输入任务标题。"
                        return@DesktopPillButton
                    }
                    val parsedDate = if (deadlineMode != QuickDeadlineMode.NONE) {
                        runCatching { LocalDate.parse(dateText.trim()) }.getOrNull()
                            ?: run {
                                error = "请输入有效的截止日期（YYYY-MM-DD）。"
                                return@DesktopPillButton
                            }
                    } else null
                    val parsedMillis = if (deadlineMode == QuickDeadlineMode.EXACT_TIME && parsedDate != null) {
                        val tm = runCatching { LocalTime.parse(timeText.trim()) }.getOrNull()
                            ?: run {
                                error = "请输入有效的截止时刻（HH:mm）。"
                                return@DesktopPillButton
                            }
                        parsedDate.atTime(tm).atZone(ComposerZone).toInstant().toEpochMilli()
                    } else null

                    saving = true
                    error = null
                    scope.launch {
                        try {
                            if (review?.maySubmit?.invoke() == false) return@launch
                            val created = taskUseCases.createFromDraft(
                                TaskDraft(
                                    title = title.trim(),
                                    description = description.trim().takeIf { it.isNotEmpty() },
                                    workspaceId = workspace.id,
                                    priority = priority,
                                    deadline = when {
                                        parsedMillis != null -> TaskDeadline.ExactTime(parsedMillis)
                                        parsedDate != null -> TaskDeadline.DateOnly(parsedDate.toString())
                                        else -> TaskDeadline.None
                                    },
                                    estimatedMinutes = minutes.trim().takeIf { it.isNotEmpty() }?.let {
                                        requireNotNull(it.toIntOrNull()?.takeIf { value ->
                                            if (accountSpace) value in 1..100000 else value >= 0
                                        }) {
                                            if (accountSpace) "账号任务预估为 1–100000 分钟" else "预计时长请填写非负整数"
                                        }
                                    },
                                ),
                            )
                            onCreated(created)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            error = if (review != null) "创建任务失败，请检查输入和工作区权限。"
                                else failure.message ?: "创建任务失败，草稿已保留。"
                        } finally {
                            saving = false
                        }
                    }
                },
            )
        }
    }
}

// ==================== 5. 右栏子视图：新建日程（含页内时间重叠确认，无模态弹窗） ====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceInlineEventPanel(
    workspace: Workspace,
    fixedEventUseCases: FixedEventUseCases,
    onCreated: () -> Unit,
    onBack: () -> Unit,
    review: FeedDraft? = null,
) {
    val palette = currentKaiXuPalette
    val today = remember { LocalDate.now(ComposerZone) }
    var title by remember { mutableStateOf(review?.title.orEmpty()) }
    var dateText by remember { mutableStateOf(today.toString()) }
    var startText by remember { mutableStateOf("14:00") }
    var endText by remember { mutableStateOf("15:00") }
    var description by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingConfirmation by remember { mutableStateOf<FixedEventConfirmation?>(null) }
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()

    fun buildDraftOrSetError(): FixedEventDraft? {
        if (title.isBlank()) {
            error = "请输入日程标题。"
            return null
        }
        val date = runCatching { LocalDate.parse(dateText.trim()) }.getOrNull() ?: run {
            error = "请输入有效日期（YYYY-MM-DD）。"
            return null
        }
        val st = runCatching { LocalTime.parse(startText.trim()) }.getOrNull() ?: run {
            error = "请输入有效开始时间（HH:mm）。"
            return null
        }
        val et = runCatching { LocalTime.parse(endText.trim()) }.getOrNull() ?: run {
            error = "请输入有效结束时间（HH:mm）。"
            return null
        }
        val startMillis = date.atTime(st).atZone(ComposerZone).toInstant().toEpochMilli()
        val endMillis = date.atTime(et).atZone(ComposerZone).toInstant().toEpochMilli()
        if (endMillis <= startMillis) {
            error = "结束时间必须晚于开始时间。"
            return null
        }
        return FixedEventDraft(
            title = title.trim(),
            startsAt = startMillis,
            endsAt = endMillis,
            description = description.trim().takeIf { it.isNotEmpty() },
            workspaceId = workspace.id,
        )
    }

    fun submit(confirmed: FixedEventConfirmation? = null) {
        if (saving || review?.maySubmit?.invoke() == false) return
        val draft = buildDraftOrSetError() ?: return
        saving = true
        error = null
        scope.launch {
            try {
                if (review?.maySubmit?.invoke() == false) return@launch
                when (val result = fixedEventUseCases.create(draft, confirmed = confirmed, zone = ComposerLocalZone)) {
                    is FixedEventSaveResult.Saved -> onCreated()
                    is FixedEventSaveResult.NeedsConfirmation -> pendingConfirmation = result.confirmation
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                pendingConfirmation = null
                error = if (review != null) "创建固定事件失败，请检查输入和工作区权限。"
                    else failure.message ?: "创建日程失败，输入已保留。"
            } finally {
                saving = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 20.dp, vertical = 18.dp)
            .testTag("workspace-quick-event-modal"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            WorkspaceBackPill(
                label = if (review == null) "← 返回概览" else "← 返回来源动态",
                enabled = !saving,
                onClick = onBack,
            )
            Text(
                text = "新建日程",
                style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                color = palette.ink,
            )
        }

        if (review != null) FeedReviewHint(workspace, review)
        AnimatedContent(
            targetState = pendingConfirmation,
            transitionSpec = { fadeIn(tween(150)).togetherWith(fadeOut(tween(110))) },
            label = "workspace-inline-event-step",
        ) { confirmation ->
            if (confirmation != null) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "检测到时间重叠",
                        style = TextStyle(fontSize = 14.5.sp, fontWeight = FontWeight.Bold),
                        color = palette.liveAccent,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        confirmation.conflicts.forEach { c ->
                            val kindLabel = when (c.kind) {
                                ScheduleConflictKind.EVENT -> "固定事件重叠"
                                ScheduleConflictKind.WORK_SESSION -> "工作时段重叠"
                            }
                            val timeRange = CompactTimeFmt.format(Instant.ofEpochMilli(c.startsAt).atZone(ComposerZone)) +
                                " – " + DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(c.endsAt).atZone(ComposerZone))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.liveTint)
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(kindLabel, style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = palette.liveAccent)
                                Text(c.title, style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), color = palette.ink)
                                Text(timeRange, style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"), color = palette.muted)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        DesktopPillButton(
                            text = "返回微调",
                            tone = DesktopPillTone.GHOST,
                            enabled = !saving,
                            onClick = { pendingConfirmation = null },
                        )
                        DesktopPillButton(
                            text = if (saving) "保存中…" else "确认保留重叠",
                            tone = DesktopPillTone.PRIMARY,
                            enabled = !saving,
                            modifier = Modifier.testTag("workspace-event-conflict-confirm"),
                            onClick = { submit(confirmed = confirmation) },
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    WorkspaceFormField(
                        label = "日程标题",
                        value = title,
                        onValueChange = {
                            title = it
                            error = null
                        },
                        placeholder = "如 项目组会 / 实验答辩",
                        singleLine = true,
                        enabled = !saving,
                        testTag = "workspace-quick-event-title",
                    )

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "今天" to today.toString(),
                            "明天" to today.plusDays(1).toString(),
                            "后天" to today.plusDays(2).toString(),
                        ).forEach { (label, preset) ->
                            WorkspaceFilterChipPill(
                                label = label,
                                selected = dateText == preset,
                                enabled = !saving,
                                onClick = {
                                    dateText = preset
                                    error = null
                                },
                            )
                        }
                        Spacer(Modifier.size(4.dp))
                        listOf(45 to "45m", 60 to "1h", 90 to "1.5h", 120 to "2h").forEach { (mins, label) ->
                            WorkspaceFilterChipPill(
                                label = "+$label",
                                selected = false,
                                enabled = !saving,
                                onClick = {
                                    val st = runCatching { LocalTime.parse(startText.trim()) }.getOrNull() ?: LocalTime.of(14, 0)
                                    val added = st.plusMinutes(mins.toLong())
                                    endText = if (added.isAfter(st)) DateTimeFormatter.ofPattern("HH:mm").format(added) else "23:59"
                                    error = null
                                },
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.weight(1.15f)) {
                            WorkspaceFormField(
                                label = "日期",
                                value = dateText,
                                onValueChange = {
                                    dateText = it
                                    error = null
                                },
                                singleLine = true,
                                enabled = !saving,
                                testTag = "workspace-quick-event-date",
                            )
                        }
                        Box(Modifier.weight(.75f)) {
                            WorkspaceFormField(
                                label = "开始",
                                value = startText,
                                onValueChange = {
                                    startText = it
                                    error = null
                                },
                                singleLine = true,
                                enabled = !saving,
                                testTag = "workspace-quick-event-start",
                            )
                        }
                        Box(Modifier.weight(.75f)) {
                            WorkspaceFormField(
                                label = "结束",
                                value = endText,
                                onValueChange = {
                                    endText = it
                                    error = null
                                },
                                singleLine = true,
                                enabled = !saving,
                                testTag = "workspace-quick-event-end",
                            )
                        }
                    }

                    WorkspaceFormField(
                        label = "地点或说明",
                        value = description,
                        onValueChange = { description = it },
                        placeholder = "选填",
                        singleLine = true,
                        enabled = !saving,
                        testTag = "workspace-quick-event-desc",
                    )

                    if (!error.isNullOrBlank()) {
                        WorkspaceAlertBanner(message = error.orEmpty(), isError = true)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        DesktopPillButton(
                            text = "取消",
                            tone = DesktopPillTone.GHOST,
                            enabled = !saving,
                            padding = PaddingValues(horizontal = 12.dp, vertical = 6.5.dp),
                            onClick = onBack,
                        )
                        DesktopPillButton(
                            text = if (saving) "创建中…" else if (review == null) "创建日程" else "确认创建固定事件",
                            tone = DesktopPillTone.PRIMARY,
                            enabled = !saving,
                            padding = PaddingValues(horizontal = 14.dp, vertical = 6.5.dp),
                            modifier = Modifier.testTag("workspace-quick-event-save"),
                            onClick = { submit(confirmed = null) },
                        )
                    }
                }
            }
        }
    }
}
