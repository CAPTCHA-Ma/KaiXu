package com.kaixu.desktop.presentation.ui.records

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.core.platform.CalendarDate
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.presentation.ui.resources.AccountTaskResources
import com.kaixu.desktop.presentation.components.DesktopDurationUnit
import com.kaixu.desktop.presentation.components.DesktopDurationUnitInput
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopRecordGlyph
import com.kaixu.desktop.presentation.components.DesktopRecordGlyphKind
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.scheduling.SessionManagementDialog
import com.kaixu.desktop.presentation.ui.scheduling.SessionOperation
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import com.kaixu.desktop.presentation.ui.scheduling.SessionSyncLine
import com.kaixu.desktop.presentation.ui.scheduling.sessionSyncStatus
import com.kaixu.desktop.presentation.ui.scheduling.dayOf
import com.kaixu.desktop.presentation.viewmodel.records.RecordActionOutcome
import com.kaixu.desktop.presentation.viewmodel.records.RecordDetailContent
import com.kaixu.desktop.presentation.viewmodel.records.RecordDetailViewModel
import com.kaixu.domain.model.scheduling.FocusSession
import com.kaixu.domain.model.scheduling.FocusSessionStatus
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionDetail
import com.kaixu.domain.model.scheduling.WorkSessionStageChange
import com.kaixu.domain.model.scheduling.WorkSessionEditDraft
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.scheduling.plannedDurationMillis
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

private enum class SessionRightView { TIMER, HISTORY, FINISH_FEEDBACK }

private data class SessionEditFormState(
    val original: WorkSession,
    val time: RecordTimeInput,
    val note: String,
    val focusTargetMinutesText: String,
    val isLocked: Boolean,
    val extras: SessionExtensionState,
) {
    companion object {
        fun from(session: WorkSession, extras: SessionExtensionState) = SessionEditFormState(
            extras = extras,
            original = session,
            time = RecordTimeInput(session.startsAt, session.endsAt).copy(
                endDays = dayOf(session.endsAt).toEpochDay() - dayOf(session.startsAt).toEpochDay(),
            ),
            note = session.note.orEmpty(),
            focusTargetMinutesText = session.focusTargetSeconds?.let { (it / 60L).toString() }.orEmpty(),
            isLocked = session.isLocked,
        )
    }
}

private sealed interface PendingSessionConfirmation {
    val confirmation: WorkSessionConfirmation

    data class Update(
        val draft: WorkSessionEditDraft,
        override val confirmation: WorkSessionConfirmation,
    ) : PendingSessionConfirmation

    data class Reschedule(
        val original: WorkSession,
        val startsAt: Long,
        val endsAt: Long,
        override val confirmation: WorkSessionConfirmation,
    ) : PendingSessionConfirmation
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkSessionRecordView(
    content: RecordDetailContent.SessionContent,
    workSessionUseCases: WorkSessionUseCases,
    nowMillis: Long,
    liveFocusElapsedMillis: Long,
    busy: Boolean,
    viewModel: RecordDetailViewModel,
    sources: LocalDataSources,
    onBack: () -> Unit,
    onOpenRecord: (LocalRecordTarget) -> Unit,
    onOpenWorkspace: (String) -> Unit,
    onOpenResource: (String) -> Unit = {},
    onLocateInSchedule: (String) -> Unit,
    onToast: (String) -> Unit,
) {
    val palette = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    val detail = content.detail
    val session = detail.session
    val linkedTask = detail.task
    val workspace = detail.workspace
    val openFocus = content.openFocusSession

    val sessionDate = remember(session.startsAt) { RecordZone.localDateOf(session.startsAt) }
    val today = remember(nowMillis) { RecordZone.localDateOf(nowMillis) }

    val sessionExt = session.localNotes.toEditorState(session.stageId)
    val inherited = RecordLinks(workspaceIds = content.linkedResourceIds).resolve(content.workspaceResources)

    val editor = remember(session.id) { RecordEditState(SessionEditFormState.from(session, sessionExt)) }
    var form by editor.draft
    val editing = editor.editing

    var rightView by remember(session.id) { mutableStateOf(SessionRightView.TIMER) }
    var feedbackDraft by remember(session.id) { mutableStateOf("") }
    var pendingConfirmation by remember(session.id) { mutableStateOf<PendingSessionConfirmation?>(null) }
    var sessionRequest by remember(session.id) { mutableStateOf<SessionRequest?>(null) }

    fun submitEdit(draft: WorkSessionEditDraft, confirmed: WorkSessionConfirmation? = null) {
        scope.launch {
            when (val outcome = viewModel.saveWorkSession(draft, confirmed, form.original)) {
                is RecordActionOutcome.Success -> {
                    pendingConfirmation = null
                    editor.close()
                    outcome.message?.let(onToast)
                }
                is RecordActionOutcome.NeedsWorkSessionConfirmation -> {
                    pendingConfirmation = PendingSessionConfirmation.Update(draft, outcome.confirmation)
                }
                is RecordActionOutcome.Failed -> {
                    pendingConfirmation = null
                    editor.error = outcome.message
                }
                else -> Unit
            }
        }
    }

    fun prepareAndSaveEdit() {
        validateStepsAndLinks(form.extras.steps, form.extras.links)?.let { onToast(it); return }
        val (start, end) = form.time.validated {
            editor.error = it
            return
        }
        val original = form.original
        val targetUnchanged = form.focusTargetMinutesText == original.focusTargetSeconds?.let { (it / 60L).toString() }.orEmpty()
        val targetSec = if (detail.canEditFocusTarget && !targetUnchanged) {
            parseFocusTargetSeconds(form.focusTargetMinutesText) {
                editor.error = it
                return
            }
        } else {
            original.focusTargetSeconds
        }
        editor.error = null
        submitEdit(
            WorkSessionEditDraft(
                localNotes = form.extras.toNotes(),
                stageChange = if (form.extras.selectedStageId != original.stageId)
                    WorkSessionStageChange(form.extras.selectedStageId) else null,
                startsAt = if (start == original.startsAt - original.startsAt.mod(60_000L)) original.startsAt else start,
                endsAt = if (end == original.endsAt - original.endsAt.mod(60_000L)) original.endsAt else end,
                note = form.note.trim().ifEmpty { null },
                isLocked = form.isLocked,
                focusTargetSeconds = targetSec,
            ),
        )
    }

    fun submitReschedule(startsAt: Long, endsAt: Long, confirmed: WorkSessionConfirmation? = null, original: WorkSession = session) {
        scope.launch {
            when (val outcome = viewModel.rescheduleWorkSession(startsAt, endsAt, confirmed, original)) {
                is RecordActionOutcome.Success -> {
                    pendingConfirmation = null
                    rightView = SessionRightView.TIMER
                    outcome.message?.let(onToast)
                }
                is RecordActionOutcome.NeedsWorkSessionConfirmation -> {
                    pendingConfirmation = PendingSessionConfirmation.Reschedule(original, startsAt, endsAt, outcome.confirmation)
                }
                is RecordActionOutcome.Failed -> {
                    pendingConfirmation = null
                    onToast(outcome.message)
                }
                else -> Unit
            }
        }
    }

    val readOnlyNotice = when {
        detail.isDetached -> "原任务已不可用，个人记录仍可查看或删除"
        detail.workspaceArchived -> "工作区已归档，任务内容只读"
        else -> null
    }

    val isOngoing = session.status == WorkSessionStatus.PLANNED && nowMillis in session.startsAt until session.endsAt
    val remainingMinutes = ((session.endsAt - nowMillis + 59_999L) / 60_000L).coerceAtLeast(1L)
    val effectiveTargetMillis = (session.focusTargetSeconds?.times(1_000L) ?: session.plannedDurationMillis).coerceAtLeast(60_000L)
    val targetPercent = ((liveFocusElapsedMillis.toFloat() / effectiveTargetMillis.toFloat()) * 100f).toInt().coerceAtLeast(0)

    val titleText = linkedTask?.title ?: if (detail.isDetached) "个人时段记录" else "工作时段"

    val overflowActions = buildList {
        if (detail.canCancel) {
            add(
                RecordOverflowAction(
                    label = "取消本时段",
                    icon = RecordMenuIconKind.CLOSE_CIRCLE,
                    tag = "session-cancel-action",
                    onClick = {
                        sessionRequest = SessionRequest(session, SessionOperation.CANCEL)
                    },
                ),
            )
        }
        if (detail.canDelete) {
            add(
                RecordOverflowAction(
                    label = "删除工作时段",
                    icon = RecordMenuIconKind.TRASH,
                    tag = "session-delete-action",
                    danger = true,
                    onClick = { sessionRequest = SessionRequest(session, SessionOperation.DELETE) },
                ),
            )
        }
    }

    RecordThreePanelScaffold(
        editing = editing && detail.canEdit,
        leftWeight = .57f,
        entranceKey = session.id,
        accentAuraColor = palette.sessionAccent,
        banner = {
            RecordHeroBanner(
                kindGlyph = DesktopRecordGlyphKind.SESSION_PILL,
                kindLabel = "工作时段",
                kindAccent = palette.sessionAccent,
                title = titleText,
                onBack = onBack,
                workspaceName = workspace?.name,
                workspaceArchived = detail.workspaceArchived,
                onOpenWorkspace = workspace?.let { ws -> { onOpenWorkspace(ws.id) } },
                readOnlyNotice = readOnlyNotice,
                isEditing = editing && detail.canEdit,
                actions = {
                    RecordEditActions(
                        "session", editor, detail.canEdit, busy,
                        onEdit = {
                            editor.begin(SessionEditFormState.from(session, sessionExt))
                            rightView = SessionRightView.TIMER
                        },
                        onSave = ::prepareAndSaveEdit,
                    ) {
                        if (detail.canComplete) {
                            DesktopPillButton(
                                text = "标记完成",
                                tone = DesktopPillTone.PRIMARY,
                                enabled = !busy,
                                onClick = {
                                    sessionRequest = SessionRequest(session, SessionOperation.COMPLETE)
                                },
                                modifier = Modifier.testTag("session-complete-button"),
                            )
                        }
                    }
                },
                overflowActions = if (editing || busy) emptyList() else overflowActions,
                signals = if (editing) null else {
                    {
                        val (statusText, statusBg, statusFg, statusDot) = when {
                            isOngoing -> RecordStatus("进行中 · 剩 $remainingMinutes 分钟", palette.liveTint, palette.liveAccent, palette.liveAccent)
                            session.status == WorkSessionStatus.PLANNED -> RecordStatus("已安排", palette.sessionTint, palette.sessionAccent, palette.sessionAccent)
                            session.status == WorkSessionStatus.COMPLETED -> RecordStatus("已完成", Color(0xFFECFDF5), Color(0xFF047857), Color(0xFF059669))
                            else -> RecordStatus("已取消", DesktopSurfaceTokens.PillTrackBg, palette.muted, palette.subtle)
                        }
                        RecordSignalPill(
                            text = statusText,
                            backgroundColor = statusBg,
                            contentColor = statusFg,
                            dotColor = statusDot,
                            modifier = Modifier.testTag("session-status-pill"),
                        )
                        RecordSignalPill(
                            text = if (sessionDate == RecordZone.localDateOf(session.endsAt)) {
                                "${RecordTimeFormatter.formatDateWithWeekday(sessionDate, today)}  ${RecordTimeFormatter.formatClockRange(session.startsAt, session.endsAt)}"
                            } else session.displayRange(),
                            backgroundColor = Color.Transparent,
                            contentColor = palette.ink,
                        )
                        if (session.overlapConfirmed) {
                            RecordSignalPill(
                                text = "已确认重叠",
                                backgroundColor = palette.liveTint,
                                contentColor = palette.liveAccent,
                            )
                        }
                    }
                },
            )
        },
        leftPanel = {
            if (linkedTask != null && !editing) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RecordSectionTitle(title = "关联任务")
                    val taskDeadline = remember(linkedTask.deadline, linkedTask.status, nowMillis) {
                        RecordTimeFormatter.formatDeadline(
                            linkedTask.deadline,
                            linkedTask.status == TaskStatus.COMPLETED,
                            nowMillis,
                        )
                    }
                    val taskFx = rememberRecordPointerFx()
                    val corner = 13.dp
                    val cardShape = RoundedCornerShape(corner)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .recordHoverLift(
                                fx = taskFx,
                                shape = cardShape,
                                shadowTint = palette.primary,
                                lift = 1.5.dp,
                                hoverElevation = 8.dp,
                                pressScale = .986f,
                            )
                            .clip(cardShape)
                            .recordPorcelainCard(
                                fx = taskFx,
                                restBorder = DesktopSurfaceTokens.SubCardBorder,
                                hoverBorder = palette.primaryBorder,
                                cornerRadius = corner,
                            )
                            .recordSpotlight(taskFx, glow = palette.primary, cornerRadius = corner)
                            .recordTrackPointer(taskFx)
                            .desktopInteractive(
                                interactionSource = taskFx.interaction,
                                pressScale = .986f,
                                onClick = { onOpenRecord(LocalRecordTarget(RecordKind.TASK, linkedTask.id)) },
                            )
                            .testTag("session-open-task"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    DesktopRecordGlyph(
                                        kind = DesktopRecordGlyphKind.TASK_DIAMOND,
                                        color = palette.primary,
                                        modifier = Modifier.size(10.dp),
                                    )
                                    Text(
                                        text = linkedTask.title,
                                        style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                                        color = palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = when (linkedTask.status) {
                                            TaskStatus.TODO -> "待办"
                                            TaskStatus.IN_PROGRESS -> "进行中"
                                            TaskStatus.COMPLETED -> "已完成"
                                        },
                                        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                        color = palette.primary,
                                    )
                                    if (linkedTask.priority == TaskPriority.HIGH || linkedTask.priority == TaskPriority.URGENT) {
                                        val label = if (linkedTask.priority == TaskPriority.URGENT) "紧急" else "高优先级"
                                        Text("· $label", style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = palette.liveAccent)
                                    }
                                    taskDeadline?.let { dl ->
                                        Text(
                                            text = "· ${dl.label}",
                                            style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                                            color = if (dl.isOverdue) palette.liveAccent else palette.muted,
                                        )
                                    }
                                }
                            }
                            Text(
                                text = "查看任务 ↗",
                                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.primary,
                            )
                        }
                    }

                    linkedTask?.stages?.firstOrNull { it.id == sessionExt.selectedStageId }?.let { stage ->
                        Text("阶段 · ${stage.name}", fontSize = 13.sp, color = palette.muted)
                    }
                }
            }

            if (editing && detail.canEdit) {
                RecordTextBlock(
                    title = "本段备注",
                    text = form.note,
                    editPlaceholder = "记录本时段希望推进的具体目标…",
                    onDraftChange = {
                        form = form.copy(note = it)
                        editor.error = null
                    },
                    enabled = !busy,
                    inputTag = "session-edit-note",
                )

                DesktopHairlineDivider()

                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    RecordSectionTitle(title = "时间与设置")
                    RecordTimeRangeEditor(form.time, "session-edit", !busy, overnight = true) {
                        form = form.copy(time = it)
                        editor.error = null
                    }

                    if (detail.canEditFocusTarget) {
                        RecordOptionChipRow(
                            options = listOf("" to "计划时长", "25" to "25 分钟", "50" to "50 分钟"),
                            selected = form.focusTargetMinutesText,
                            onSelect = { form = form.copy(focusTargetMinutesText = it) },
                            enabled = !busy,
                            tagPrefix = "session-target-preset",
                        )
                        DesktopDurationUnitInput(
                            minutes = form.focusTargetMinutesText.toIntOrNull(),
                            onMinutesChange = {
                                form = form.copy(focusTargetMinutesText = it?.toString().orEmpty())
                                editor.error = null
                            },
                            label = "专注目标（留空则采用计划时长）",
                            placeholder = "例如 60",
                            enabled = !busy,
                            allowNull = true,
                            showClearButton = true,
                            units = listOf(DesktopDurationUnit.MINUTES, DesktopDurationUnit.HOURS),
                            inputTag = "session-edit-target",
                            unitTriggerTag = "session-edit-target-unit",
                            unitItemTagPrefix = "session-edit-target-unit",
                            inputContentDescription = "专注目标",
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("排程锁定", style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = palette.muted)
                        RecordOptionChipRow(
                            options = listOf(false to "允许重排", true to "锁定时间"),
                            selected = form.isLocked,
                            onSelect = { form = form.copy(isLocked = it) },
                            enabled = !busy,
                            tagPrefix = "session-edit-lock",
                        )
                    }

                    if (linkedTask != null && linkedTask.stages.isNotEmpty()) {
                        RecordStageSelector(linkedTask.stages, form.extras.selectedStageId, !busy, "session-stage") {
                            form = form.copy(extras = form.extras.copy(selectedStageId = it))
                        }
                    }
                    RecordFormError(editor.error)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    workSessionUseCases.sync?.let { sync ->
                        val state = sessionSyncStatus(sync, session)
                        SessionSyncLine(state) {
                            if (state?.blocked == true) sessionRequest = SessionRequest(session) else sync.request()
                        }
                    }
                    RecordEditorialMetricsGrid(
                        items = listOf(
                            RecordMetricItem("日期", RecordTimeFormatter.formatFullDateWithWeekday(sessionDate), RecordMenuIconKind.CALENDAR_LOCATE),
                            RecordMetricItem(
                                label = "计划时长",
                                value = RecordTimeFormatter.formatDurationMillis(session.plannedDurationMillis),
                                icon = RecordMenuIconKind.PLAY,
                            ),
                            RecordMetricItem(
                                label = "排程",
                                value = if (session.isLocked) "锁定时间" else "允许重排",
                                icon = if (session.isLocked) RecordMenuIconKind.LOCK else RecordMenuIconKind.UNLOCK,
                            ),
                            RecordMetricItem(
                                label = "专注目标",
                                value = RecordTimeFormatter.formatDurationMillis(effectiveTargetMillis),
                                icon = RecordMenuIconKind.CLOCK,
                            ),
                        ),
                    )

                    if (detail.canReschedule) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DesktopPillButton(
                                "选择空档", { sessionRequest = SessionRequest(session, SessionOperation.EDIT) },
                                Modifier.testTag("session-choose-slot"), DesktopPillTone.SOFT, enabled = !busy,
                            )
                            DesktopPillButton(
                                text = "顺延 30 分钟",
                                tone = DesktopPillTone.SECONDARY,
                                enabled = !busy,
                                padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                leading = {
                                    RecordVectorIcon(RecordMenuIconKind.CLOCK, color = palette.muted, modifier = Modifier.size(11.5.dp))
                                },
                                onClick = {
                                    val delta = 30 * 60_000L
                                    submitReschedule(session.startsAt + delta, session.endsAt + delta)
                                },
                                modifier = Modifier.testTag("session-shift-30m"),
                            )
                            DesktopPillButton(
                                text = "顺延一天",
                                tone = DesktopPillTone.SECONDARY,
                                enabled = !busy,
                                padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                onClick = {
                                    val tomorrow = CalendarDate.plusDays(sessionDate, 1L)
                                    val start = RecordZone.atLocalDateTimeMillis(tomorrow, RecordZone.localTimeOfDayMillis(session.startsAt))
                                    submitReschedule(start, start + session.plannedDurationMillis)
                                },
                                modifier = Modifier.testTag("session-shift-tomorrow"),
                            )
                        }
                    }
                }

                RecordTextBlock(
                    title = "本段备注",
                    text = session.note,
                    accentColor = palette.sessionAccent,
                )
            }

            val edit = editing && detail.canEdit
            RecordSteps(
                items = if (edit) form.extras.steps else sessionExt.steps,
                accentColor = palette.sessionAccent,
                tagPrefix = "session-steps",
                enabled = detail.canEdit && !busy,
                editing = edit,
                onChange = { steps ->
                    if (edit) form = form.copy(extras = form.extras.copy(steps = steps))
                    else steps.firstOrNull { it !in sessionExt.steps }?.let { changed ->
                        scope.launchRecordAction(onToast) {
                            viewModel.setSessionStepDone(session, changed.id, changed.done)
                        }
                    }
                },
            )
            if (edit) {
                RecordLinksEditor(form.extras.links, content.workspaceResources, "session-resources", !busy) {
                    form = form.copy(extras = form.extras.copy(links = it))
                }
            } else {
                val resources = sessionExt.links.resolve(content.workspaceResources)
                RecordLinkedResourcesSection(resources, palette.sessionAccent, onOpenResource, "session-resources")
                if (sources.sync != null && linkedTask?.workspaceId != null) {
                    AccountTaskResources(sources, requireNotNull(linkedTask.workspaceId), linkedTask.id, onOpenResource, inherited = true)
                } else RecordLinkedResourcesSection(
                    inherited.filterNot { it.realResourceId?.let(sessionExt.links.workspaceIds::contains) == true },
                    palette.sessionAccent, onOpenResource, "session-task-resources", title = "任务资料",
                )
                RecordScheduleNeighborsSection(
                    neighbors = content.sameDayNeighbors,
                    onOpenNeighbor = onOpenRecord,
                )
            }
        },
        rightPanel = {
            RecordRightSubviewHost(
                currentState = rightView,
                isRoot = { it == SessionRightView.TIMER },
            ) { activeView ->
                when (activeView) {
                    SessionRightView.TIMER -> SessionFocusTimerPanel(
                        detail = detail,
                        openFocus = openFocus,
                        liveElapsedMillis = liveFocusElapsedMillis,
                        targetMillis = effectiveTargetMillis,
                        targetPercent = targetPercent,
                        busy = busy || editing,
                        onStartOrResume = {
                            scope.launchRecordAction(onToast) { viewModel.startOrResumeFocus() }
                        },
                        onPause = {
                            scope.launchRecordAction(onToast) { viewModel.pauseFocus() }
                        },
                        onOpenFinishFeedback = {
                            feedbackDraft = ""
                            rightView = SessionRightView.FINISH_FEEDBACK
                        },
                        onOpenHistory = { rightView = SessionRightView.HISTORY },
                        onLocateInSchedule = { onLocateInSchedule(sessionDate) },
                    )
                    SessionRightView.HISTORY -> SessionFocusHistoryPanel(
                        sessions = detail.focusSessions,
                        onBack = { rightView = SessionRightView.TIMER },
                    )
                    SessionRightView.FINISH_FEEDBACK -> SessionFinishFocusPanel(
                        elapsedMillis = liveFocusElapsedMillis,
                        feedback = feedbackDraft,
                        busy = busy,
                        onFeedbackChange = { feedbackDraft = it },
                        onBack = { rightView = SessionRightView.TIMER },
                        onConfirm = {
                            scope.launch {
                                when (val res = viewModel.finishFocus(feedbackDraft)) {
                                    is RecordActionOutcome.Success -> {
                                        rightView = SessionRightView.TIMER
                                        res.message?.let(onToast)
                                    }
                                    is RecordActionOutcome.Failed -> onToast(res.message)
                                    else -> Unit
                                }
                            }
                        },
                    )
                }
            }
        },
    )

    // L4：冲突 / 超截止确认弹窗
    pendingConfirmation?.let { pending ->
        RecordWorkSessionConflictModal(
            confirmation = pending.confirmation,
            busy = busy,
            onConfirm = {
                when (pending) {
                    is PendingSessionConfirmation.Update -> submitEdit(pending.draft, confirmed = pending.confirmation)
                    is PendingSessionConfirmation.Reschedule -> submitReschedule(
                        pending.startsAt,
                        pending.endsAt,
                        confirmed = pending.confirmation,
                        original = pending.original,
                    )
                }
            },
            onDismiss = { pendingConfirmation = null },
        )
    }

    sessionRequest?.let { request ->
        SessionManagementDialog(request, workSessionUseCases, onDismiss = { sessionRequest = null }) { action, _ ->
            sessionRequest = null
            if (action == SessionOperation.DELETE) onBack() else {
                rightView = SessionRightView.TIMER
                viewModel.refresh()
                onToast(action.feedback)
            }
        }
    }
}

@Composable
private fun SessionFocusTimerPanel(
    detail: WorkSessionDetail,
    openFocus: FocusSession?,
    liveElapsedMillis: Long,
    targetMillis: Long,
    targetPercent: Int,
    busy: Boolean,
    onStartOrResume: () -> Unit,
    onPause: () -> Unit,
    onOpenFinishFeedback: () -> Unit,
    onOpenHistory: () -> Unit,
    onLocateInSchedule: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val isRunning = openFocus?.status == FocusSessionStatus.ACTIVE
    val isPaused = openFocus?.status == FocusSessionStatus.PAUSED
    val ratio = (liveElapsedMillis.toFloat() / targetMillis.toFloat()).coerceIn(0f, 1f)
    val animatedRatio by animateFloatAsState(
        targetValue = ratio,
        animationSpec = spring(dampingRatio = .84f, stiffness = 240f),
        label = "focus-dial-sweep",
    )
    val scroll = rememberScrollState()

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            RecordSectionTitle(title = "专注计时")
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier.size(176.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val dialAccent = when {
                        isRunning -> palette.sessionAccent
                        isPaused -> palette.primary
                        else -> palette.sessionAccent
                    }
                    Canvas(Modifier.fillMaxSize()) {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val center = Offset(cx, cy)
                        val outerR = size.minDimension / 2f - 4.dp.toPx()

                        // 柔和中心氛围光晕
                        drawCircle(
                            brush = Brush.radialGradient(
                                0f to dialAccent.copy(alpha = if (isRunning) .09f else .035f),
                                .75f to dialAccent.copy(alpha = .01f),
                                1f to Color.Transparent,
                                center = center,
                                radius = outerR,
                            ),
                            radius = outerR,
                            center = center,
                        )

                        // 外圈 36 枚精密钟表微刻度（跨越 270° 开放表盘：135° -> 405°）
                        val tickCount = 36
                        val startDeg = 135f
                        val sweepMax = 270f
                        for (i in 0..tickCount) {
                            val frac = i.toFloat() / tickCount.toFloat()
                            val angleRad = Math.toRadians((startDeg + sweepMax * frac).toDouble())
                            val lit = frac <= animatedRatio && (animatedRatio > 0f || isRunning)
                            val isMajor = i % 9 == 0
                            val r1 = outerR - (if (isMajor) 6.dp else 4.dp).toPx()
                            val r2 = outerR
                            val p1 = Offset(cx + (r1 * cos(angleRad)).toFloat(), cy + (r1 * sin(angleRad)).toFloat())
                            val p2 = Offset(cx + (r2 * cos(angleRad)).toFloat(), cy + (r2 * sin(angleRad)).toFloat())
                            drawLine(
                                color = when {
                                    lit -> dialAccent.copy(alpha = .75f)
                                    isMajor -> DesktopSurfaceTokens.StrongNeutralBorder
                                    else -> DesktopSurfaceTokens.NeutralBorder
                                },
                                start = p1,
                                end = p2,
                                strokeWidth = (if (isMajor) 1.5.dp else 1.1.dp).toPx(),
                                cap = StrokeCap.Round,
                            )
                        }

                        // 主圆弧轨道与进度弧
                        val arcInset = 15.dp.toPx()
                        val arcSize = Size(size.width - arcInset * 2f, size.height - arcInset * 2f)
                        val strokePx = 6.dp.toPx()
                        drawArc(
                            color = DesktopSurfaceTokens.PillTrackBg,
                            startAngle = startDeg,
                            sweepAngle = sweepMax,
                            useCenter = false,
                            topLeft = Offset(arcInset, arcInset),
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round),
                        )

                        // 70% 达标线基准刻度点
                        val goal70Angle = Math.toRadians((startDeg + sweepMax * .70f).toDouble())
                        val arcR = arcSize.width / 2f
                        val markerPos = Offset(
                            cx + (arcR * cos(goal70Angle)).toFloat(),
                            cy + (arcR * sin(goal70Angle)).toFloat(),
                        )
                        drawCircle(
                            color = DesktopSurfaceTokens.StrongNeutralBorder,
                            radius = 2.2.dp.toPx(),
                            center = markerPos,
                        )

                        if (animatedRatio > .003f) {
                            val activeSweep = sweepMax * animatedRatio
                            drawArc(
                                brush = Brush.sweepGradient(
                                    0f to lerp(dialAccent, palette.primary, .25f),
                                    1f to dialAccent,
                                    center = center,
                                ),
                                startAngle = startDeg,
                                sweepAngle = activeSweep,
                                useCenter = false,
                                topLeft = Offset(arcInset, arcInset),
                                size = arcSize,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round),
                            )
                            val tipRad = Math.toRadians((startDeg + activeSweep).toDouble())
                            val tip = Offset(
                                cx + (arcR * cos(tipRad)).toFloat(),
                                cy + (arcR * sin(tipRad)).toFloat(),
                            )
                            drawCircle(dialAccent.copy(alpha = .24f), radius = 7.dp.toPx(), center = tip)
                            drawCircle(Color.White, radius = 2.3.dp.toPx(), center = tip)
                        }
                    }

                    // 表盘中心读数
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(5.5.dp)
                                    .background(
                                        when {
                                            isRunning -> palette.sessionAccent
                                            isPaused -> palette.liveAccent
                                            else -> palette.subtle
                                        },
                                        CircleShape,
                                    ),
                            )
                            Text(
                                text = when {
                                    isRunning -> "专注中"
                                    isPaused -> "已暂停"
                                    else -> "准备就绪"
                                },
                                style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                color = when {
                                    isRunning -> palette.sessionAccent
                                    isPaused -> palette.liveAccent
                                    else -> palette.muted
                                },
                            )
                        }

                        Text(
                            text = RecordTimeFormatter.formatTimerClock(liveElapsedMillis),
                            style = TextStyle(
                                fontSize = 31.sp,
                                fontWeight = FontWeight.Bold,
                                fontFeatureSettings = "tnum",
                                letterSpacing = (-.6).sp,
                            ),
                            color = palette.ink,
                            modifier = Modifier.testTag("session-focus-clock"),
                        )

                        Text(
                            text = "目标 ${RecordTimeFormatter.formatCompactMinutes(targetMillis)} · $targetPercent%",
                            style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                            color = if (targetPercent >= 70) palette.sessionAccent else palette.subtle,
                        )
                    }
                }

                AnimatedContent(
                    targetState = Triple(isRunning, isPaused, detail.canStartFocus),
                    transitionSpec = { fadeIn(tween(150)).togetherWith(fadeOut(tween(110))) },
                    label = "focus-control-cluster",
                ) { (running, paused, canStart) ->
                    when {
                        running -> Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FocusControlCapsule(
                                text = "暂停",
                                icon = RecordMenuIconKind.PAUSE,
                                darkPrimary = false,
                                accentColor = palette.sessionAccent,
                                enabled = !busy,
                                onClick = onPause,
                                modifier = Modifier.testTag("session-focus-pause"),
                            )
                            FocusControlCapsule(
                                text = "结束并记录",
                                icon = RecordMenuIconKind.STOP_CHECK,
                                darkPrimary = true,
                                accentColor = palette.sessionAccent,
                                enabled = !busy,
                                onClick = onOpenFinishFeedback,
                                modifier = Modifier.testTag("session-focus-finish"),
                            )
                        }
                        paused -> Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FocusControlCapsule(
                                text = "继续专注",
                                icon = RecordMenuIconKind.PLAY,
                                darkPrimary = true,
                                accentColor = palette.sessionAccent,
                                enabled = !busy,
                                onClick = onStartOrResume,
                                modifier = Modifier.testTag("session-focus-resume"),
                            )
                            FocusControlCapsule(
                                text = "结束并记录",
                                icon = RecordMenuIconKind.STOP_CHECK,
                                darkPrimary = false,
                                accentColor = palette.sessionAccent,
                                enabled = !busy,
                                onClick = onOpenFinishFeedback,
                                modifier = Modifier.testTag("session-focus-finish"),
                            )
                        }
                        canStart -> FocusControlCapsule(
                            text = "开始专注",
                            icon = RecordMenuIconKind.PLAY,
                            darkPrimary = true,
                            accentColor = palette.sessionAccent,
                            enabled = !busy,
                            onClick = onStartOrResume,
                            modifier = Modifier.testTag("session-focus-start"),
                        )
                    }
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                DesktopHairlineDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RecordSummaryCell(
                        label = "有效专注",
                        value = RecordTimeFormatter.formatCompactMinutes(liveElapsedMillis),
                        color = if (liveElapsedMillis > 0L) palette.ink else palette.muted,
                        modifier = Modifier.weight(1f),
                    )
                    Box(Modifier.width(1.dp).fillMaxHeight().background(DesktopSurfaceTokens.HairlineDivider))
                    RecordSummaryCell(
                        label = "达标状态",
                        value = if (targetPercent >= 70) "已达标" else "$targetPercent% / 70%",
                        color = if (targetPercent >= 70) palette.sessionAccent else palette.muted,
                        modifier = Modifier.weight(1f),
                    )
                }
                DesktopHairlineDivider()
            }

            if (detail.focusSessions.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RecordSectionTitle(
                        title = "最近专注记录",
                        trailing = {
                            val historyInteraction = remember { MutableInteractionSource() }
                            val historyHovered by historyInteraction.collectIsHoveredAsState()
                            Text(
                                text = "全部 (${detail.focusSessions.size}) →",
                                style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                                color = if (historyHovered) palette.primaryDeep else palette.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .desktopInteractive(historyInteraction, onClick = onOpenHistory)
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                    .testTag("session-open-focus-history"),
                            )
                        },
                    )
                    detail.focusSessions.takeLast(2).asReversed().forEach { item ->
                        FocusHistoryTimelineRow(item)
                    }
                }
            }
        }

        DesktopHairlineDivider(Modifier.padding(vertical = 12.dp))

        RecordLocateButton("session", palette.sessionAccent, onLocateInSchedule)
    }
}

@Composable
private fun FocusControlCapsule(
    text: String,
    icon: RecordMenuIconKind,
    darkPrimary: Boolean,
    accentColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    val fx = rememberRecordPointerFx()
    val hovered = fx.isHovered
    val shape = RoundedCornerShape(999.dp)

    val bg by animateColorAsState(
        targetValue = if (darkPrimary) {
            when {
                !enabled -> palette.ink.copy(alpha = .45f)
                hovered -> lerp(palette.ink, palette.primary, .22f)
                else -> palette.ink
            }
        } else {
            if (hovered && enabled) DesktopSurfaceTokens.SubCardBg else Color.White
        },
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "focus-cap-bg-$text",
    )
    val border by animateColorAsState(
        targetValue = if (darkPrimary) {
            Color.Transparent
        } else {
            if (hovered && enabled) DesktopSurfaceTokens.StrongNeutralBorder else DesktopSurfaceTokens.NeutralBorder
        },
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "focus-cap-bd-$text",
    )

    Row(
        modifier = modifier
            .recordHoverLift(
                fx = fx,
                shape = shape,
                shadowTint = if (darkPrimary) palette.ink else accentColor,
                lift = 1.5.dp,
                restElevation = if (darkPrimary) 2.dp else 0.dp,
                hoverElevation = if (darkPrimary) 9.dp else 5.dp,
                pressScale = .95f,
                restShadowAlpha = if (darkPrimary) .12f else .04f,
                hoverShadowAlpha = if (darkPrimary) .26f else .15f,
            )
            .height(37.dp)
            .clip(shape)
            .background(bg)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, shape) else Modifier)
            .desktopInteractive(
                interactionSource = fx.interaction,
                enabled = enabled,
                role = Role.Button,
                pressScale = .95f,
                onClick = onClick,
            )
            .padding(start = 8.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(23.dp)
                .clip(CircleShape)
                .background(
                    if (darkPrimary) Color.White.copy(alpha = .15f)
                    else accentColor.copy(alpha = .11f),
                ),
            contentAlignment = Alignment.Center,
        ) {
            RecordVectorIcon(
                kind = icon,
                color = if (darkPrimary) Color.White else accentColor,
                modifier = Modifier.size(10.5.dp),
            )
        }
        Text(
            text = text,
            style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
            color = if (darkPrimary) Color.White else palette.ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun FocusHistoryTimelineRow(session: FocusSession) {
    val palette = currentKaiXuPalette
    val statusText = when (session.status) {
        FocusSessionStatus.ACTIVE -> "进行中"
        FocusSessionStatus.PAUSED -> "已暂停"
        FocusSessionStatus.ENDED -> "已完成"
        FocusSessionStatus.INTERRUPTED -> "已中断"
    }
    val timeLabel = buildString {
        append(RecordTimeFormatter.formatDateTimeCompact(session.startedAt))
        session.endedAt?.let { append(" – ${RecordTimeFormatter.formatClock(it)}") }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 5.dp)
                .size(6.5.dp)
                .background(
                    if (session.status == FocusSessionStatus.ENDED) palette.sessionAccent else palette.subtle,
                    CircleShape,
                ),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = timeLabel,
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = palette.ink,
                )
                Text(
                    text = statusText,
                    style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                    color = if (session.status == FocusSessionStatus.ENDED) palette.sessionAccent else palette.muted,
                )
            }
            if (!session.feedback.isNullOrBlank()) {
                Text(
                    text = session.feedback.orEmpty(),
                    style = TextStyle(fontSize = 11.8.sp, lineHeight = 17.sp),
                    color = palette.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SessionFocusHistoryPanel(
    sessions: List<FocusSession>,
    onBack: () -> Unit,
) {
    val scroll = rememberScrollState()
    Column(modifier = Modifier.fillMaxSize().testTag("session-focus-history-panel")) {
        RecordSubviewHeader(
            backLabel = "返回计时",
            title = "专注记录 (${sessions.size})",
            onBack = onBack,
            modifier = Modifier.padding(bottom = 14.dp),
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                sessions.asReversed().forEachIndexed { idx, item ->
                    FocusHistoryTimelineRow(item)
                    if (idx < sessions.lastIndex) {
                        DesktopHairlineDivider()
                    }
                }
            }
            RecordVerticalScrollbar(scroll, Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
private fun SessionFinishFocusPanel(
    elapsedMillis: Long,
    feedback: String,
    busy: Boolean,
    onFeedbackChange: (String) -> Unit,
    onBack: () -> Unit,
    onConfirm: () -> Unit,
) {
    val palette = currentKaiXuPalette
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        if (focused) Color.White else DesktopSurfaceTokens.SubCardBg,
        DesktopSurfaceTokens.colorTween(150),
        label = "feedback-bg",
    )
    val border by animateColorAsState(
        if (focused) palette.primary else DesktopSurfaceTokens.NeutralBorder,
        DesktopSurfaceTokens.colorTween(150),
        label = "feedback-bd",
    )
    Column(modifier = Modifier.fillMaxSize().testTag("session-finish-focus-panel")) {
        RecordSubviewHeader(
            backLabel = "返回",
            title = "结束并记录本次专注",
            onBack = onBack,
            modifier = Modifier.padding(bottom = 14.dp),
        )
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("时段累计专注", style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium), color = palette.muted)
                Text(
                    text = RecordTimeFormatter.formatTimerClock(elapsedMillis),
                    style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                    color = palette.sessionAccent,
                )
            }
            DesktopHairlineDivider()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("专注小结（选填）", style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = palette.muted)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(bg)
                        .border(1.2.dp, border, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                ) {
                    if (feedback.isEmpty()) {
                        Text(
                            text = "记录本次推进成果或下次续接点…",
                            style = TextStyle(fontSize = 12.5.sp),
                            color = palette.subtle,
                        )
                    }
                    BasicTextField(
                        value = feedback,
                        onValueChange = { if (!busy) onFeedbackChange(it) },
                        enabled = !busy,
                        cursorBrush = SolidColor(palette.primary),
                        textStyle = TextStyle(fontSize = 12.5.sp, lineHeight = 20.sp, color = palette.ink),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focused = it.isFocused }
                            .testTag("session-focus-feedback-input"),
                    )
                }
            }
        }
        DesktopHairlineDivider(Modifier.padding(vertical = 12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            DesktopPillButton(text = "取消", tone = DesktopPillTone.GHOST, enabled = !busy, onClick = onBack)
            DesktopPillButton(
                text = if (busy) "保存中…" else "确认记录",
                tone = DesktopPillTone.PRIMARY,
                enabled = !busy,
                onClick = onConfirm,
                modifier = Modifier.testTag("session-focus-confirm-finish"),
            )
        }
    }
}
