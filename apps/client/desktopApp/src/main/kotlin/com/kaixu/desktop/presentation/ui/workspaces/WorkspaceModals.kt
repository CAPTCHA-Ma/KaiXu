package com.kaixu.desktop.presentation.ui.workspaces

import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.model.tasks.TaskDraft
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.kaixu.core.platform.LocalZone
import com.kaixu.desktop.app.WorkspaceSharingPreview
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.tasks.Task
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

private val ModalZone = ZoneId.of("Asia/Shanghai")
private val ModalLocalZone = LocalZone.of("Asia/Shanghai")
private val CompactTimeFmt = DateTimeFormatter.ofPattern("MM/dd HH:mm")

@Composable
internal fun WorkspaceModalShell(
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    dismissEnabled: Boolean = true,
    minWidth: Dp = 420.dp,
    maxWidth: Dp = 500.dp,
    tag: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = currentKaiXuPalette
    val enterAnim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        enterAnim.animateTo(1f, WorkspaceMotion.PopoverSpring)
    }
    Dialog(onDismissRequest = { if (dismissEnabled) onDismiss() }) {
        Surface(
            modifier = Modifier
                .widthIn(min = minWidth, max = maxWidth)
                .graphicsLayer {
                    val p = enterAnim.value
                    alpha = p.coerceIn(0f, 1f)
                    val s = .93f + .07f * p
                    scaleX = s
                    scaleY = s
                    translationY = (1f - p) * 8.dp.toPx()
                }
                .then(if (tag != null) Modifier.testTag(tag) else Modifier),
            shape = RoundedCornerShape(16.dp),
            color = Color.White,
            shadowElevation = 20.dp,
            border = BorderStroke(1.dp, DesktopSurfaceTokens.NeutralBorder),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = title,
                        style = TextStyle(fontSize = 16.5.sp, fontWeight = FontWeight.Bold),
                        color = palette.ink,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = TextStyle(fontSize = 12.5.sp, lineHeight = 18.5.sp),
                            color = palette.muted,
                        )
                    }
                }
                content()
            }
        }
    }
}

@Composable
internal fun WorkspaceFormField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    singleLine: Boolean = true,
    minHeight: Dp = if (singleLine) 38.dp else 78.dp,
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
            style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            color = palette.muted,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .clip(shape)
                .background(bg)
                .border(if (focused || errorText != null) 1.2.dp else 1.dp, border, shape)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(
                    text = placeholder,
                    style = TextStyle(fontSize = 13.sp, lineHeight = 20.sp),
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
                    lineHeight = 20.sp,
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

// ==================== 1. 新建 / 编辑工作区弹窗（含冲突比较） ====================

@Composable
internal fun WorkspaceEditorModal(
    state: WorkspaceUiState,
    vm: WorkspaceViewModel,
    accountSpace: Boolean,
) {
    val draft = state.draft ?: return
    val palette = currentKaiXuPalette
    val density = LocalDensity.current
    var courseMenuExpanded by remember { mutableStateOf(false) }
    val isCreating = draft.workspaceId == null

    WorkspaceModalShell(
        title = when {
            draft.correct -> "比较并修正工作区"
            isCreating -> "新建工作区"
            else -> "编辑工作区"
        },
        onDismiss = vm::cancelDraft,
        dismissEnabled = !state.isSaving,
        tag = "workspace-editor-modal",
    ) {
        if (isCreating) {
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

        if (draft.correct) {
            val issue = draft.original?.issue
            DesktopSubSurface(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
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
            placeholder = if (draft.kind == WorkspaceKind.COURSE) "例如：软件工程" else "例如：课程设计高保真原型",
            singleLine = true,
            enabled = !state.isSaving,
            errorText = draft.nameError,
            testTag = "workspace-name",
        )

        WorkspaceFormField(
            label = "说明",
            value = draft.description,
            onValueChange = vm::onDraftDescriptionChanged,
            placeholder = "选填，记录课程背景或项目交付目标…",
            singleLine = false,
            minHeight = 84.dp,
            enabled = !state.isSaving,
            testTag = "workspace-description",
        )

        if (!accountSpace) {
            WorkspaceFields(draft.kind, draft.details, !state.isSaving, vm::onDraftDetailsChanged)
        }

        val editing = state.allWorkspaces.find { it.id == draft.workspaceId }
        val privateCourse = editing?.courseRelationState == CourseRelationState.PRIVATE

        if (draft.kind == WorkspaceKind.PROJECT && vm.canChangeCourse(editing)) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = "关联课程",
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.muted,
                )
                Box {
                    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                    val course = state.selectedDraftCourse
                    val selectedLabel = when {
                        privateCourse && draft.relation == RelationAction.KEEP -> "私人课程"
                        course != null -> course.name + if (course.status == WorkspaceStatus.ARCHIVED) " · 已归档" else ""
                        draft.linkedCourseId != null -> "原关联课程暂不可读"
                        else -> "独立项目"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(DesktopSurfaceTokens.SubCardBg)
                            .border(1.dp, DesktopSurfaceTokens.NeutralBorder, RoundedCornerShape(10.dp))
                            .desktopInteractive(
                                interactionSource = interaction,
                                enabled = !state.isSaving,
                                role = Role.Button,
                                pressScale = .99f,
                                onClick = { courseMenuExpanded = !courseMenuExpanded },
                            )
                            .padding(horizontal = 12.dp, vertical = 9.5.dp)
                            .testTag("workspace-course"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = selectedLabel,
                            style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                            color = palette.ink,
                        )
                        WorkspaceVectorIcon(
                            kind = WorkspaceIconKind.CHEVRON_DOWN,
                            color = palette.muted,
                            modifier = Modifier.size(13.dp),
                        )
                    }

                    if (courseMenuExpanded) {
                        val yOffset = with(density) { 42.dp.roundToPx() }
                        val menuItems = buildList {
                            add(
                                WorkspaceMenuAction(
                                    label = if (privateCourse) "解除关联" else "独立项目",
                                    icon = WorkspaceIconKind.PROJECT,
                                    selected = draft.linkedCourseId == null && !(privateCourse && draft.relation == RelationAction.KEEP),
                                    onClick = { vm.onDraftCourseChanged(null) },
                                ),
                            )
                            state.activeCourses.forEach { activeCourse ->
                                add(
                                    WorkspaceMenuAction(
                                        label = activeCourse.name,
                                        icon = WorkspaceIconKind.COURSE,
                                        selected = draft.linkedCourseId == activeCourse.id,
                                        onClick = { vm.onDraftCourseChanged(activeCourse.id) },
                                    ),
                                )
                            }
                        }
                        Popup(
                            alignment = Alignment.TopStart,
                            offset = IntOffset(0, yOffset),
                            onDismissRequest = { courseMenuExpanded = false },
                            properties = PopupProperties(focusable = true),
                        ) {
                            WorkspacePopoverCard(
                                actions = menuItems,
                                onDismiss = { courseMenuExpanded = false },
                                minWidth = 240.dp,
                            )
                        }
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
        } else if (draft.kind == WorkspaceKind.PROJECT && (privateCourse || state.selectedDraftCourse != null)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "关联课程",
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = palette.muted,
                )
                Text(
                    text = if (privateCourse) "私人课程" else state.selectedDraftCourse?.name.orEmpty(),
                    style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                    color = palette.ink,
                )
            }
        }

        if (!draft.saveError.isNullOrBlank()) {
            WorkspaceAlertBanner(message = draft.saveError.orEmpty(), isError = true)
        }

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

// ==================== 2. 通用二次确认弹窗（归档 / 移除 / 退出） ====================

@Composable
internal fun WorkspaceConfirmModal(
    title: String,
    message: String,
    confirmLabel: String,
    busy: Boolean = false,
    danger: Boolean = false,
    errorMessage: String? = null,
    confirmTag: String? = null,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    WorkspaceModalShell(
        title = title,
        subtitle = message,
        onDismiss = onDismiss,
        dismissEnabled = !busy,
    ) {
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
                enabled = !busy,
                onClick = onDismiss,
            )
            DesktopPillButton(
                text = if (busy) "处理中…" else confirmLabel,
                tone = if (danger) DesktopPillTone.DANGER else DesktopPillTone.PRIMARY,
                enabled = !busy,
                onClick = onConfirm,
                modifier = if (confirmTag != null) Modifier.testTag(confirmTag) else Modifier,
            )
        }
    }
}

// ==================== 3. 输入邀请码加入项目弹窗（W-G07） ====================

@Composable
internal fun WorkspaceJoinProjectModal(
    onAcceptToken: suspend (String) -> String,
    onJoined: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    WorkspaceModalShell(
        title = "加入共享项目",
        subtitle = "粘贴由项目组长生成的单次邀请码，确认后即可访问共享任务与事件。",
        onDismiss = onDismiss,
        dismissEnabled = !busy,
        tag = "workspace-join-modal",
    ) {
        WorkspaceFormField(
            label = "单次邀请码",
            value = token,
            onValueChange = {
                token = it
                error = null
            },
            placeholder = "粘贴邀请令牌…",
            singleLine = true,
            enabled = !busy,
            errorText = error,
            testTag = "workspace-join-token",
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            DesktopPillButton(
                text = "取消",
                tone = DesktopPillTone.GHOST,
                enabled = !busy,
                onClick = onDismiss,
            )
            DesktopPillButton(
                text = if (busy) "正在加入…" else "确认加入",
                tone = DesktopPillTone.PRIMARY,
                enabled = !busy,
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
    }
}

// ==================== 4. 个人项目转为共享项目预览确认弹窗（W-M01） ====================

@Composable
internal fun WorkspaceSharePreviewModal(
    workspaceName: String,
    preview: WorkspaceSharingPreview?,
    loading: Boolean,
    busy: Boolean,
    errorMessage: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = currentKaiXuPalette
    WorkspaceModalShell(
        title = "转为共享项目",
        subtitle = "开启共享后，「$workspaceName」内的项目任务与公共日程将对受邀成员可见；你的个人工作时段与关联的私人课程不会公开。",
        onDismiss = onDismiss,
        dismissEnabled = !busy && !loading,
    ) {
        if (loading) {
            WorkspaceSlimLoadingBar(visible = true)
        } else if (preview != null) {
            DesktopSubSurface(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (preview.taskTitles.isEmpty()) {
                            "当前暂无已有任务，后续在此项目创建的任务将默认对成员可见。"
                        } else {
                            "将随项目公开的 ${preview.taskTitles.size} 项任务"
                        },
                        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = palette.ink,
                    )
                    preview.taskTitles.take(6).forEach { title ->
                        Text(
                            text = "· $title",
                            style = TextStyle(fontSize = 12.sp),
                            color = palette.muted,
                            maxLines = 1,
                        )
                    }
                    if (preview.taskTitles.size > 6) {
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
                onClick = onDismiss,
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

// ==================== 5. 预绑定当前工作区的快捷新建任务弹窗（W-T05） ====================

private enum class QuickDeadlineMode { NONE, DATE_ONLY, EXACT_TIME }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceQuickTaskModal(
    workspace: Workspace,
    allowEstimate: Boolean,
    taskUseCases: TaskUseCases,
    onCreated: (Task) -> Unit,
    onDismiss: () -> Unit,
) {
    val today = remember { LocalDate.now(ModalZone) }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf(TaskPriority.NORMAL) }
    var deadlineMode by remember { mutableStateOf(QuickDeadlineMode.NONE) }
    var dateText by remember { mutableStateOf(today.plusDays(1).toString()) }
    var timeText by remember { mutableStateOf("23:59") }
    var minutes by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    WorkspaceModalShell(
        title = "新建任务",
        subtitle = workspace.name,
        onDismiss = onDismiss,
        dismissEnabled = !saving,
        tag = "workspace-quick-task-modal",
    ) {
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "优先级",
                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                color = currentKaiXuPalette.muted,
            )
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

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "截止时间",
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = currentKaiXuPalette.muted,
                )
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

            if (deadlineMode != QuickDeadlineMode.NONE) {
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

        if (allowEstimate) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "预计时长",
                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                color = currentKaiXuPalette.muted,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
            WorkspaceFormField(label = "预计用时（分钟）", value = minutes,
                onValueChange = { minutes = it; error = null }, placeholder = "选填", singleLine = true,
                enabled = !saving, testTag = "task-minutes")
        }

        WorkspaceFormField(
            label = "说明",
            value = description,
            onValueChange = { description = it },
            placeholder = "选填…",
            singleLine = false,
            minHeight = 68.dp,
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
                text = if (saving) "创建中…" else "创建任务",
                tone = DesktopPillTone.PRIMARY,
                enabled = !saving,
                modifier = Modifier.testTag("workspace-quick-task-save"),
                onClick = {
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
                        parsedDate.atTime(tm).atZone(ModalZone).toInstant().toEpochMilli()
                    } else null

                    saving = true
                    error = null
                    scope.launch {
                        try {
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
                                    estimatedMinutes = minutes.trim().takeIf { allowEstimate && it.isNotEmpty() }?.let {
                                        requireNotNull(it.toIntOrNull()?.takeIf { value -> value >= 0 }) { "预计时长请填写非负整数" }
                                    },
                                ),
                            )
                            onCreated(created)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            error = failure.message ?: "创建任务失败，草稿已保留。"
                        } finally {
                            saving = false
                        }
                    }
                },
            )
        }
    }
}

// ==================== 6. 预绑定当前工作区的快捷新建日程弹窗（W-S04，含时间冲突确认） ====================

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceQuickEventModal(
    workspace: Workspace,
    fixedEventUseCases: FixedEventUseCases,
    onCreated: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val today = remember { LocalDate.now(ModalZone) }
    var title by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf(today.toString()) }
    var startText by remember { mutableStateOf("14:00") }
    var endText by remember { mutableStateOf("15:00") }
    var description by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingConfirmation by remember { mutableStateOf<FixedEventConfirmation?>(null) }
    val scope = rememberCoroutineScope()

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
        val startMillis = date.atTime(st).atZone(ModalZone).toInstant().toEpochMilli()
        val endMillis = date.atTime(et).atZone(ModalZone).toInstant().toEpochMilli()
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
        val draft = buildDraftOrSetError() ?: return
        saving = true
        error = null
        scope.launch {
            try {
                when (val result = fixedEventUseCases.create(draft, confirmed = confirmed, zone = ModalLocalZone)) {
                    is FixedEventSaveResult.Saved -> onCreated()
                    is FixedEventSaveResult.NeedsConfirmation -> pendingConfirmation = result.confirmation
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                error = failure.message ?: "创建日程失败，输入已保留。"
            } finally {
                saving = false
            }
        }
    }

    val confirmation = pendingConfirmation
    if (confirmation != null) {
        WorkspaceModalShell(
            title = "检测到时间重叠",
            subtitle = "确认保存不会自动移动已有安排，你也可以返回微调时间。",
            onDismiss = { if (!saving) pendingConfirmation = null },
            dismissEnabled = !saving,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                confirmation.conflicts.forEach { c ->
                    val kindLabel = when (c.kind) {
                        ScheduleConflictKind.EVENT -> "固定事件重叠"
                        ScheduleConflictKind.WORK_SESSION -> "工作时段重叠"
                    }
                    val timeRange = CompactTimeFmt.format(Instant.ofEpochMilli(c.startsAt).atZone(ModalZone)) +
                        " – " + DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(c.endsAt).atZone(ModalZone))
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
        return
    }

    WorkspaceModalShell(
        title = "新建日程",
        subtitle = workspace.name,
        onDismiss = onDismiss,
        dismissEnabled = !saving,
        tag = "workspace-quick-event-modal",
    ) {
        WorkspaceFormField(
            label = "日程标题",
            value = title,
            onValueChange = {
                title = it
                error = null
            },
            placeholder = "例如：项目组会 / 课程实验答辩",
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

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1.1f)) {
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
            placeholder = "选填，如教室或会议室…",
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
                onClick = onDismiss,
            )
            DesktopPillButton(
                text = if (saving) "创建中…" else "创建日程",
                tone = DesktopPillTone.PRIMARY,
                enabled = !saving,
                modifier = Modifier.testTag("workspace-quick-event-save"),
                onClick = { submit(confirmed = null) },
            )
        }
    }
}
