package com.kaixu.desktop.presentation.ui.scheduling

import com.kaixu.domain.model.scheduling.resolveMilestones
import com.kaixu.domain.model.scheduling.summary
import com.kaixu.desktop.presentation.ui.records.MilestonePickerSection
import com.kaixu.desktop.presentation.ui.records.RecordEditButton
import com.kaixu.domain.model.tasks.TaskStatus
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.home.SharedDateTripletPicker
import com.kaixu.desktop.presentation.ui.records.*
import com.kaixu.desktop.window.LocalWindowsTitleBar
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionDraft
import com.kaixu.domain.model.scheduling.WorkSessionSaveResult
import com.kaixu.domain.model.scheduling.toDraftOrNull
import com.kaixu.domain.model.scheduling.toEditDraft
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.usecase.scheduling.TaskEstimateChangedException
import com.kaixu.domain.usecase.scheduling.WorkSessionSuggestions
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 工作区和日历复用同一批次。提交与冲突复核传入同一组 ID，任意时段改变都需要重新复核。 */
@Composable
internal fun WorkSessionPlannerDialog(
    taskId: String,
    useCases: WorkSessionUseCases,
    fromDate: String? = null,
    initialDraft: WorkSessionDraft? = null,
    original: WorkSession? = null,
    initialStageId: String? = null,
    fullScreen: Boolean = false,
    embedInDrawer: Boolean = false,
    onPreviewChanged: ((List<CalendarPreviewSessionItem>, Set<String>) -> Unit)? = null,
    onDismiss: () -> Unit,
    onEstimateSaved: () -> Unit = onDismiss,
    onSaved: (List<WorkSession>) -> Unit,
) = key(taskId, useCases, original?.id, initialStageId) {
    val scope = rememberCoroutineScope()
    val planner = remember {
        val today = dayOf(System.currentTimeMillis())
        val seed = original?.toDraftOrNull() ?: initialDraft
        val first = seed?.let { dayOf(it.startsAt) } ?: maxOf(today, fromDate?.let(LocalDate::parse) ?: today)
        SessionPlanner(first, seed, original, defaultDurationWhenUnset = embedInDrawer, initialStageId = initialStageId)
    }
    var retry by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var onlyEstimate by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var editingEstimate by remember { mutableStateOf(false) }
    var editingPersonal by remember { mutableStateOf(false) }
    var allocationRequest by remember { mutableStateOf<AllocationRequest?>(null) }
    var confirmation by remember { mutableStateOf<WorkSessionConfirmation?>(null) }
    val revision by useCases.revision.collectAsState()
    var loadedRevision by remember { mutableLongStateOf(-1) }
    var loadedRetry by remember { mutableIntStateOf(0) }
    var lastLoadedData by remember { mutableStateOf<WorkSessionSuggestions?>(null) }
    val page = planner.page
    val lookup by produceState<Result<WorkSessionSuggestions>?>(null, page, retry) {
        value = null
        value = try {
            val beforeRead = useCases.revision.value
            val data = useCases.suggestSlots(taskId, System.currentTimeMillis(), page.toString(), zone = RecordZone, editing = original)
            planner.loaded(data, refreshed = loadedRetry != retry || loadedRevision != beforeRead)
            loadedRevision = beforeRead
            loadedRetry = retry
            lastLoadedData = data
            Result.success(data)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (loadedRetry != retry) lastLoadedData = null
            Result.failure(failure)
        }
    }
    fun close() {
        if (!saving) {
            if (planner.dirty) discard = true else onDismiss()
        }
    }
    fun handleFailure(failure: Exception, fallback: String) {
        onlyEstimate = false
        confirmation = null
        if (failure is TaskEstimateChangedException) retry++
        else planner.message = (failure as? IllegalArgumentException)?.message ?: fallback
    }
    fun saveEstimate() {
        if (saving) return
        saving = true
        scope.launch {
            try {
                useCases.saveEstimate(planner.estimateChange(taskId))
                onEstimateSaved()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                handleFailure(failure, "预估保存失败，请重试。")
            } finally {
                saving = false
            }
        }
    }
    fun submit() {
        if (saving) return
        val drafts = planner.drafts(taskId) ?: return
        val review = confirmation
        val estimate = planner.estimateChange(taskId)
        saving = true
        planner.message = null
        scope.launch {
            try {
                val result = if (original == null) useCases.create(drafts, review, RecordZone, estimate) else {
                    val input = drafts.single()
                    val draft = original.toEditDraft().copy(
                        startsAt = preservePrecision(input.startsAt, original.startsAt),
                        endsAt = preservePrecision(input.endsAt, original.endsAt),
                        note = input.note,
                        milestones = input.milestones,
                    )
                    useCases.update(original.id, draft, original, review, RecordZone, estimate)
                }
                when (result) {
                    is WorkSessionSaveResult.Saved -> onSaved(result.sessions)
                    is WorkSessionSaveResult.NeedsConfirmation -> confirmation = result.confirmation
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                handleFailure(failure, "未能保存，草稿已保留，请重试。")
            } finally {
                saving = false
            }
        }
    }

    val freshData = lookup?.getOrNull()?.takeIf { loadedRetry == retry && it.fromDate == page.toString() }
    val data = freshData ?: lastLoadedData?.takeIf { loadedRetry == retry && lookup?.exceptionOrNull() == null }
    val inlineSurface = fullScreen || embedInDrawer
    if (onPreviewChanged != null) {
        val currentParts = planner.displayedParts
        LaunchedEffect(currentParts, data?.task?.title, original?.id) {
            val superseded = setOfNotNull(original?.id)
            val items = currentParts.mapNotNull { part ->
                val slot = part.slot ?: return@mapNotNull null
                CalendarPreviewSessionItem(
                    sessionId = part.id,
                    taskId = taskId,
                    title = data?.task?.title ?: "个人时段",
                    milestoneSummary = data?.task?.resolveMilestones(part.milestones)?.summary(),
                    startsAt = slot.startsAt,
                    endsAt = slot.endsAt,
                    isDraft = true,
                    warning = data?.let { planner.warning(part, it) },
                )
            }
            onPreviewChanged(items, superseded)
        }
        DisposableEffect(Unit) {
            onDispose { onPreviewChanged(emptyList(), emptySet()) }
        }
    }
    val review = confirmation
    fun adjust(id: String?) {
        if (saving) return
        planner.parts.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let(planner::select)
        confirmation = null
        retry++
    }
    when {
        review != null -> RecordWorkSessionConflictModal(
            review, saving, ::submit,
            onDismiss = { adjust(review.conflicts.firstOrNull()?.proposedSessionIds?.firstOrNull()
                ?: review.pastDeadlineIds.firstOrNull()) },
            onAdjust = ::adjust,
            fullScreen = inlineSurface,
        )
        onlyEstimate -> RecordConfirmModal(
            "只保存任务预估？",
            "任务预估将${planner.estimate?.let { "改为 $it 分钟" } ?: "被清除"}。已保存的时段保持不变，本次时段草稿将丢弃。",
            "只保存预估", danger = false, busy = saving, confirmTag = "estimate-confirm-only",
            fullScreen = inlineSurface,
            onConfirm = ::saveEstimate, onDismiss = { onlyEstimate = false },
        )
        discard -> RecordConfirmModal(
            if (original == null) "放弃这次安排？" else "放弃本次调整？",
            if (planner.estimateChanged) "任务预估和本次时段都不会更改。"
            else if (original == null) "还有 ${planner.parts.size} 段没有保存。" else "原时段和备注将保持不变。",
            "放弃草稿",
            confirmTag = "plan-discard", fullScreen = inlineSurface,
            onConfirm = onDismiss, onDismiss = { discard = false },
        )
        data != null && data.task.estimatedMinutes != planner.originalEstimate ->
            EstimateReview(planner, data, fullScreen = inlineSurface, onClose = ::close)
        editingPersonal && data != null -> PersonalEstimateEditor(
            data.task, data.workload(if (planner.keepsDraftOnRefresh) planner.parts.mapNotNull { it.slot } else emptyList()),
            useCases, inlineSurface,
            onClose = { editingPersonal = false },
            onSaved = {
                editingPersonal = false
                retry++
            },
        )
        editingEstimate && data != null -> {
            val current = data.copy(task = data.task.copy(estimatedMinutes = planner.estimate))
            EstimateEditor(planner, current, fullScreen = inlineSurface) { editingEstimate = false }
        }
        else -> {
            val activeAllocation = allocationRequest
            @Composable
            fun plannerSurfaceContent() {
                if (data == null) {
                    Column(Modifier.padding(if (embedInDrawer) 16.dp else 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        val failure = lookup?.exceptionOrNull()
                        if (failure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else {
                            Text((failure as? IllegalArgumentException)?.message ?: "读取日程失败，草稿已保留。")
                            DesktopPillButton("重新读取", onClick = { retry++ })
                        }
                        DesktopPillButton("取消", ::close)
                    }
                } else {
                    val current = data.copy(task = data.task.copy(estimatedMinutes = planner.estimate))
                    PlannerContent(
                        account = useCases.sync != null,
                        planner = planner,
                        data = current,
                        saving = saving,
                        fullScreen = inlineSurface,
                        compactDrawer = embedInDrawer,
                        onClose = ::close,
                        onSubmit = ::submit,
                        onOpenEstimate = { editingEstimate = true },
                        onOpenPersonal = { editingPersonal = true },
                        onOpenAllocation = { allocationRequest = it },
                        refresh = if (revision != loadedRevision) ({ retry++ }) else null,
                    ) { onlyEstimate = true }
                }
            }

            if (embedInDrawer) {
                if (activeAllocation != null && data != null) {
                    val current = data.copy(task = data.task.copy(estimatedMinutes = planner.estimate))
                    SmartSessionStudioView(planner, current, activeAllocation, fullScreen = true, embedInDrawer = true) {
                        allocationRequest = null
                    }
                } else {
                    Box(Modifier.fillMaxSize().testTag("plan-dialog")) {
                        plannerSurfaceContent()
                    }
                }
            } else if (fullScreen) {
                if (activeAllocation != null && data != null) {
                    val current = data.copy(task = data.task.copy(estimatedMinutes = planner.estimate))
                    SmartSessionStudioView(planner, current, activeAllocation, fullScreen = true) {
                        allocationRequest = null
                    }
                } else {
                    DesktopPanelSurface(Modifier.fillMaxSize().testTag("plan-dialog")) {
                        plannerSurfaceContent()
                    }
                }
            } else {
                val titleBar = LocalWindowsTitleBar.current
                DisposableEffect(titleBar) {
                    val release = titleBar?.acquireDim()
                    onDispose { release?.invoke() }
                }
                Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                    if (activeAllocation != null && data != null) {
                        val current = data.copy(task = data.task.copy(estimatedMinutes = planner.estimate))
                        SmartSessionStudioView(planner, current, activeAllocation, fullScreen = false) {
                            allocationRequest = null
                        }
                    } else {
                        Surface(
                            Modifier.widthIn(max = 924.dp).fillMaxWidth().testTag("plan-dialog"),
                            shape = RoundedCornerShape(20.dp),
                            color = Color.White,
                            shadowElevation = 18.dp,
                        ) {
                            plannerSurfaceContent()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlannerContent(
    account: Boolean,
    planner: SessionPlanner,
    data: WorkSessionSuggestions,
    saving: Boolean,
    fullScreen: Boolean,
    compactDrawer: Boolean = false,
    onClose: () -> Unit,
    onSubmit: () -> Unit,
    onOpenEstimate: () -> Unit,
    onOpenPersonal: () -> Unit,
    onOpenAllocation: (AllocationRequest) -> Unit,
    refresh: (() -> Unit)?,
    onEstimateOnly: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val deadline = RecordTimeFormatter.formatDeadline(data.task.deadline, false, data.nowMillis)
    val targetStage = remember(planner.initialStageId, data.task.stages) {
        planner.initialStageId?.let { id -> data.task.stages.firstOrNull { it.id == id } }
    }
    val targetStageBooked = remember(targetStage?.id, data) {
        targetStage?.let { data.bookedStageMinutes(it.id) } ?: 0
    }
    Column(if (fullScreen) Modifier.fillMaxSize() else Modifier) {
        if (compactDrawer) {
            val draftTotal = planner.displayedParts.sumOf { it.minutes ?: 0 }
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DesktopPillButton(
                        text = "返回",
                        onClick = onClose,
                        tone = DesktopPillTone.GHOST,
                        enabled = !saving,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                        leading = { CalendarArrowGlyph(forward = false, color = palette.muted, modifier = Modifier.size(12.dp)) },
                    )
                    Spacer(Modifier.weight(1f))
                    InlineEstimateUnitControl(
                        data = data,
                        currentMinutes = planner.estimate,
                        changed = planner.estimateChanged,
                        enabled = !saving,
                        onEstimateChange = planner::setInlineEstimate,
                    )
                }
                Text(data.task.title, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = palette.ink,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (targetStage != null) {
                    StagePlanningContextPill(targetStage, targetStageBooked, compact = true)
                }
                val context = when {
                    planner.original != null -> "调整工作时段"
                    draftTotal > 0 -> "已排 $draftTotal 分钟"
                    else -> "安排工作时段"
                }
                Text(listOfNotNull(context, deadline?.label ?: "无截止时间", deadline?.hint, data.sharedProjectName)
                    .joinToString("  ·  "), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (deadline?.isOverdue == true) palette.liveAccent else palette.muted)
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Canvas(Modifier.size(38.dp).background(palette.sessionTint, RoundedCornerShape(12.dp)).padding(9.dp)) {
                    drawCircle(palette.sessionAccent, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(1.8.dp.toPx()))
                    drawLine(palette.sessionAccent, center, center - Offset(0f, 5.dp.toPx()), 1.8.dp.toPx())
                    drawLine(palette.sessionAccent, center, center + Offset(4.dp.toPx(), 2.dp.toPx()), 1.8.dp.toPx())
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(data.task.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (targetStage != null) {
                        StagePlanningContextPill(targetStage, targetStageBooked, compact = false)
                    }
                    val context = when {
                        planner.original != null -> "调整工作时段"
                        data.sharedProjectName != null -> "我的排期"
                        else -> "安排工作时段"
                    }
                    Text(listOfNotNull(context, deadline?.label ?: "无截止时间", deadline?.hint, data.sharedProjectName)
                        .joinToString("   ·   "), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (deadline?.isOverdue == true) palette.liveAccent else palette.muted)
                }
                EstimateButton(data, planner.estimateChanged, !saving, onOpenEstimate)
                if (planner.original == null) PersonalEstimateButton(data.task, data.workload(),
                    !saving && !planner.estimateChanged, "plan-personal-open", onOpenPersonal)
            }
        }
        DesktopHairlineDivider()
        val bodyMod = if (fullScreen) {
            Modifier.fillMaxWidth().weight(1f)
        } else {
            Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 514.dp)
        }
        BoxWithConstraints(bodyMod) {
            if (compactDrawer) {
                VerticalDrawerTaskPlanner(
                    planner = planner,
                    data = data,
                    enabled = !saving,
                )
            } else if (maxWidth >= 775.dp) {
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SlotPicker(planner, data, !saving)
                    }
                    PlanSummary(planner, data, !saving, onOpenAllocation, Modifier.width(284.dp).fillMaxHeight())
                }
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SlotPicker(planner, data, !saving)
                    }
                    PlanSummary(planner, data, !saving, onOpenAllocation, Modifier.fillMaxWidth().height(320.dp))
                }
            }
        }
        DesktopHairlineDivider()
        if (compactDrawer) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val tip = planner.message ?: planner.warning(planner.displayed, data)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (refresh != null) DesktopPillButton("刷新空档", refresh, Modifier.testTag("plan-refresh"),
                        DesktopPillTone.SOFT, enabled = !saving, padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp))
                    Text(
                        tip ?: when {
                            refresh != null -> "日程有更新，刷新会保留草稿"
                            planner.estimateChanged -> "预估与时段将在保存时一起更新"
                            else -> "仅自己可见 · 上海时间"
                        },
                        modifier = Modifier.weight(1f).testTag(if (planner.message != null) "plan-error" else "plan-summary"),
                        color = if (tip != null) palette.liveAccent else palette.muted,
                        fontSize = 11.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (planner.estimateChanged) DesktopPillButton("只保存预估", onEstimateOnly,
                        Modifier.testTag("estimate-only"), DesktopPillTone.GHOST, enabled = !saving,
                        padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp))
                    if (planner.canUndo) DesktopPillButton("撤销", planner::restore, Modifier.testTag("plan-undo"),
                        DesktopPillTone.GHOST, enabled = !saving, padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopPillButton("取消", onClose, Modifier.weight(1f).testTag("plan-dismiss"),
                        DesktopPillTone.SECONDARY, enabled = !saving, padding = PaddingValues(vertical = 9.dp))
                    val label = when {
                        saving -> "保存中…"
                        planner.estimateChanged -> "保存预估与时段"
                        planner.original != null -> "保存调整"
                        else -> "保存 ${planner.parts.size} 个时段"
                    }
                    DesktopPillButton(label, onSubmit,
                        Modifier.weight(1.3f).testTag("plan-save"), DesktopPillTone.PRIMARY,
                        enabled = !saving && (planner.original == null || planner.dirty),
                        padding = PaddingValues(vertical = 9.dp))
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val tip = planner.message ?: planner.warning(planner.displayed, data)
                if (refresh != null) DesktopPillButton("刷新空档", refresh, Modifier.testTag("plan-refresh"),
                    DesktopPillTone.SOFT, enabled = !saving)
                if (data.sharedProjectName != null && tip == null && refresh == null && !planner.estimateChanged) {
                    RecordVectorIcon(RecordMenuIconKind.LOCK, palette.sessionAccent, Modifier.size(15.dp))
                }
                Text(tip ?: when {
                    refresh != null -> "日程有更新，刷新会保留草稿"
                    planner.estimateChanged -> "预估与时段将在保存时一起更新"
                    data.sharedProjectName != null -> "时段和备注仅自己可见   ·   上海时间"
                    account -> "保存后同步到个人账号   ·   上海时间"
                    else -> "个人时段仅自己可见   ·   上海时间"
                },
                    modifier = Modifier.weight(1f).testTag(if (planner.message != null) "plan-error" else "plan-summary"),
                    color = if (tip != null) palette.liveAccent else palette.muted, fontSize = 12.sp)
                if (planner.estimateChanged) DesktopPillButton("只保存预估", onEstimateOnly,
                    Modifier.testTag("estimate-only"), DesktopPillTone.GHOST, enabled = !saving)
                if (planner.canUndo) DesktopPillButton("撤销", planner::restore, Modifier.testTag("plan-undo"), enabled = !saving)
                DesktopPillButton("取消", onClose, Modifier.testTag("plan-dismiss"), DesktopPillTone.GHOST, enabled = !saving)
                val label = when {
                    saving -> "保存中…"
                    planner.estimateChanged -> "保存预估与时段"
                    planner.original != null -> "保存调整"
                    else -> "保存 ${planner.parts.size} 个时段"
                }
                DesktopPillButton(label, onSubmit,
                    Modifier.testTag("plan-save"), DesktopPillTone.PRIMARY,
                    enabled = !saving && (planner.original == null || planner.dirty),
                    padding = PaddingValues(horizontal = 20.dp, vertical = 10.dp))
            }
        }
    }
}

// 时间选择器精确到分钟。只修改备注或单个端点时保留另一个端点原有的秒与毫秒。
private fun preservePrecision(value: Long, original: Long) =
    if (value == original - original.mod(MINUTE_MS)) original else value

@Composable
private fun StagePlanningContextPill(
    stage: com.kaixu.domain.model.tasks.TaskStage,
    bookedMinutes: Int,
    compact: Boolean = false,
) {
    val palette = currentKaiXuPalette
    val metrics = buildList {
        stage.estimatedMinutes?.let { add("估时 ${it}m") }
        if (bookedMinutes > 0 || stage.estimatedMinutes != null) {
            add("已排 ${bookedMinutes}m")
        }
    }.joinToString(" · ")
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(palette.sessionTint)
            .border(1.dp, palette.sessionAccent.copy(alpha = .18f), RoundedCornerShape(999.dp))
            .padding(
                horizontal = if (compact) 8.dp else 10.dp,
                vertical = if (compact) 3.dp else 4.dp,
            )
            .testTag("plan-stage-context"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(palette.sessionAccent),
        )
        Text(
            text = "正在为阶段「${stage.name}」排期",
            fontSize = if (compact) 11.sp else 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = palette.sessionAccent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (metrics.isNotEmpty()) {
            Text(
                text = metrics,
                fontSize = if (compact) 10.5.sp else 11.sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum"),
                color = palette.muted,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PlanSummary(
    planner: SessionPlanner,
    data: WorkSessionSuggestions,
    enabled: Boolean,
    onOpenAllocation: (AllocationRequest) -> Unit,
    modifier: Modifier,
) {
    val original = planner.original
    if (original == null) {
        BatchSummary(planner, data, enabled, onOpenAllocation, modifier)
        return
    }
    val palette = currentKaiXuPalette
    val part = planner.displayed
    val slot = part.slot
    Column(modifier.background(DesktopSurfaceTokens.SubCardBg).verticalScroll(rememberScrollState())
        .padding(horizontal = 22.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("调整预览", Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = palette.ink)
            DesktopPillButton("还原", planner::revertAdjustment,
                Modifier.testTag("plan-edit-reset").semantics { contentDescription = "还原时间与备注" },
                DesktopPillTone.GHOST, enabled = enabled && planner.dirty)
        }
        PlanTargets(planner, data, part, true, enabled)
        @Composable fun preview(label: String, start: Long, end: Long, note: String?, active: Boolean) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Canvas(Modifier.width(12.dp).fillMaxHeight()) {
                    val dot = Offset(center.x, 10.dp.toPx())
                    if (!active) drawLine(palette.subtle.copy(alpha = .45f), dot,
                        Offset(center.x, size.height + dot.y), 1.dp.toPx())
                    drawCircle(DesktopSurfaceTokens.SubCardBg, 5.dp.toPx(), dot)
                    if (active) drawCircle(palette.sessionAccent, 5.dp.toPx(), dot)
                    else drawCircle(palette.subtle, 4.dp.toPx(), dot, style = Stroke(1.5.dp.toPx()))
                }
                Column(Modifier.weight(1f).padding(bottom = if (active) 0.dp else 28.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(label, fontSize = 12.sp, color = if (active) palette.sessionAccent else palette.muted,
                        fontWeight = FontWeight.SemiBold)
                    val days = dayOf(end).toEpochDay() - dayOf(start).toEpochDay()
                    Text(RecordTimeFormatter.formatClockRange(start, end) + if (days > 0) " +${days}天" else "",
                        fontWeight = FontWeight.SemiBold, fontSize = if (active) 22.sp else 17.sp,
                        color = if (active) palette.ink else palette.muted)
                    val date = if (dayOf(start).year != dayOf(data.nowMillis).year)
                        RecordTimeFormatter.formatFullDateWithWeekday(RecordZone.localDateOf(start))
                    else RecordTimeFormatter.formatDateWithWeekday(RecordZone.localDateOf(start), RecordZone.localDateOf(data.nowMillis))
                    val length = end / MINUTE_MS - start / MINUTE_MS
                    Text("$date  ·  $length 分钟",
                        color = palette.muted, fontSize = 12.sp)
                    if (!note.isNullOrBlank()) Text(note, fontSize = 13.sp, color = palette.muted,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Column {
            preview("原安排", original.startsAt, original.endsAt, original.note, false)
            if (slot == null) Text("补全时间后即可预览。", color = palette.muted, fontSize = 13.sp)
            else preview("调整后", slot.startsAt, slot.endsAt, part.note, true)
        }
        if (slot != null) {
            DesktopHairlineDivider()
            val diff = slot.minutes - (original.endsAt / MINUTE_MS - original.startsAt / MINUTE_MS)
            val shift = slot.startsAt / MINUTE_MS - original.startsAt / MINUTE_MS
            val summary = when {
                diff > 0 -> "延长 $diff 分钟"
                diff < 0 -> "缩短 ${-diff} 分钟"
                else -> "时长不变"
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val moved = when {
                    shift > 0 -> "推迟 " + RecordTimeFormatter.formatDurationMillis(shift * MINUTE_MS, false)
                    shift < 0 -> "提前 " + RecordTimeFormatter.formatDurationMillis(-shift * MINUTE_MS, false)
                    else -> "开始时间不变"
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(moved, color = palette.ink, fontSize = 13.sp)
                    Text("·", color = palette.muted, fontSize = 13.sp)
                    Text(summary, Modifier.testTag("plan-edit-summary"), color = palette.ink, fontSize = 13.sp)
                }
                val projected = data.workload(listOf(slot))
                val remaining = projected.remainingMinutes
                if (remaining != null && remaining > 0) {
                    Text("调整后还需安排 $remaining 分钟", Modifier.testTag("plan-edit-remaining"),
                        fontSize = 12.sp, color = if (projected.lateMinutes > 0) palette.liveAccent else palette.muted)
                }
                if (projected.excessMinutes > 0) Text("超出预估 ${projected.excessMinutes} 分钟",
                    color = palette.liveAccent, fontSize = 12.sp)
                Text("仅修改这一段，保留专注目标和记录。", color = palette.muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun BatchSummary(
    planner: SessionPlanner,
    data: WorkSessionSuggestions,
    enabled: Boolean,
    onOpenAllocation: (AllocationRequest) -> Unit,
    modifier: Modifier,
) {
    val palette = currentKaiXuPalette
    val displayed = planner.displayedParts
    val slots = displayed.mapNotNull { it.slot }
    val listState = rememberLazyListState()
    LaunchedEffect(planner.index, planner.parts.size) {
        val viewport = listState.layoutInfo
        val item = viewport.visibleItemsInfo.find { it.index == planner.index }
        if (item == null || item.offset < 0 || item.offset + item.size > viewport.viewportEndOffset) {
            listState.requestScrollToItem(planner.index)
        }
    }
    Column(modifier.background(DesktopSurfaceTokens.SubCardBg).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("本次安排", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = palette.ink, fontSize = 15.sp)
            Text("${planner.parts.size} 段", color = palette.muted, fontSize = 13.sp)
        }
        AssignTargetsButton(planner, data, enabled, Modifier.fillMaxWidth())
        PlannerWorkload(planner, data, slots, enabled) {
            val remaining = data.workload(slots).remainingMinutes
            if (remaining != null && remaining > 0) onOpenAllocation(AllocationRequest(remaining, append = true))
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(displayed, key = { _, part -> part.id }) { i, part ->
                val active = i == planner.index
                val warning = planner.warning(part, data)
                val interaction = remember { MutableInteractionSource() }
                val hovered by interaction.collectIsHoveredAsState()
                val background = if (active) Color.White else if (hovered) palette.primarySoft else Color.Transparent
                Box(Modifier.fillMaxWidth().background(background, RoundedCornerShape(12.dp))) {
                    Row(Modifier.fillMaxWidth().padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(3.dp, 36.dp).background(if (active) palette.sessionAccent else Color.Transparent, CircleShape))
                        Column(Modifier.weight(1f).testTag("plan-part-$i").semantics { selected = active }
                            .desktopInteractive(interaction, enabled) { planner.select(i) }
                            .padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("第 ${i + 1} 段  ·  " + RecordTimeFormatter.formatDateWithWeekday(part.date.toString(),
                                RecordZone.localDateOf(data.nowMillis)), fontSize = 12.sp, lineHeight = 15.sp,
                                color = if (active) palette.primary else palette.muted)
                            val range = part.slot?.let { RecordTimeFormatter.formatClockRange(it.startsAt, it.endsAt) }
                            Text((range ?: "待选时间") + if (part.endDays > 0) "  +${part.endDays} 天" else "",
                                color = palette.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp)
                            Text(warning ?: listOfNotNull("${part.duration} 分钟", part.note.trim().ifBlank { null })
                                .joinToString("  ·  "), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp,
                                color = if (warning != null) palette.liveAccent else palette.muted, lineHeight = 15.sp)
                            PlanTargets(planner, data, part, active, enabled)
                        }
                        if (planner.parts.size > 1) DesktopPillButton("×", { planner.remove(i) },
                            Modifier.testTag("plan-remove-$i").semantics { contentDescription = "移除第 ${i + 1} 段" },
                            DesktopPillTone.GHOST, enabled = enabled, padding = PaddingValues(9.dp))
                    }
                }
            }
        }
        val minutes = planner.active.minutes
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopPillButton("＋ 添加时段", { planner.add(data) }, Modifier.weight(1f).testTag("plan-add"),
                enabled = enabled && planner.active.slot != null, padding = PaddingValues(vertical = 10.dp))
            val label = if (planner.parts.size == 1) "智能拆分" else "拆分第 ${planner.index + 1} 段"
            DesktopPillButton(label, { if (minutes != null) onOpenAllocation(AllocationRequest(minutes, append = false)) },
                Modifier.weight(1f).testTag("plan-split"), DesktopPillTone.SOFT, enabled = enabled && (minutes ?: 0) > 1,
                padding = PaddingValues(vertical = 10.dp))
        }
    }
}

/**
 * 适配竖形右侧抽屉的单任务智能排期主体：
 * - 顶部紧凑「拆分时段」快捷条（1~4 段智能均分 + 追加一段）；
 * - 下方按段展示紧凑卡片，选中段平滑展开，直接提供针对该段的无冲突「候选安排」与单一紧凑起止/备注行。
 */
@Composable
private fun VerticalDrawerTaskPlanner(
    planner: SessionPlanner,
    data: WorkSessionSuggestions,
    enabled: Boolean,
) {
    val palette = currentKaiXuPalette
    val displayed = planner.displayedParts
    val today = dayOf(data.nowMillis)
    val listState = rememberLazyListState()
    var splitText by remember { mutableStateOf(displayed.size.toString()) }
    var splitFocused by remember { mutableStateOf(false) }

    LaunchedEffect(displayed.size) {
        if (splitText.toIntOrNull() != displayed.size) {
            splitText = displayed.size.toString()
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (planner.original == null) {
            val splitFieldShape = RoundedCornerShape(8.dp)
            val splitFieldBg by animateColorAsState(
                targetValue = if (splitFocused) Color.White else DesktopSurfaceTokens.SubCardBg,
                animationSpec = DesktopSurfaceTokens.colorTween(150),
                label = "plan-split-input-bg",
            )
            val splitFieldBorder by animateColorAsState(
                targetValue = if (splitFocused) palette.primary else DesktopSurfaceTokens.SubCardBorder,
                animationSpec = DesktopSurfaceTokens.colorTween(150),
                label = "plan-split-input-bd",
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "拆分时段",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.muted,
                )
                Spacer(Modifier.weight(1f))
                BasicTextField(
                    value = splitText,
                    onValueChange = { next ->
                        if (next.length <= 2 && next.all(Char::isDigit)) {
                            splitText = next
                            val targetCount = next.toIntOrNull()
                            if (targetCount != null && targetCount in 1..24 && targetCount != planner.parts.size) {
                                planner.splitInto(targetCount, data)
                            }
                        }
                    },
                    enabled = enabled,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = palette.ink,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                        textAlign = TextAlign.Center,
                    ),
                    cursorBrush = SolidColor(palette.primary),
                    modifier = Modifier
                        .width(44.dp)
                        .height(28.dp)
                        .clip(splitFieldShape)
                        .background(splitFieldBg)
                        .border(1.dp, splitFieldBorder, splitFieldShape)
                        .padding(horizontal = 6.dp)
                        .onFocusChanged { state ->
                            splitFocused = state.isFocused
                            if (!state.isFocused && (splitText.toIntOrNull() ?: 0) < 1) {
                                splitText = displayed.size.toString()
                            }
                        }
                        .semantics { contentDescription = "拆分时段段数" }
                        .testTag("plan-split-input"),
                    decorationBox = { inner ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (splitText.isEmpty()) {
                                Text("${displayed.size}", color = palette.subtle, fontSize = 12.sp)
                            }
                            inner()
                        }
                    },
                )
                Text(
                    text = "段",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = palette.muted,
                )
                DesktopPillButton(
                    text = "＋",
                    onClick = { planner.add(data) },
                    tone = DesktopPillTone.SECONDARY,
                    enabled = enabled,
                    padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("plan-add").semantics { contentDescription = "新增一段" },
                )
            }
            DesktopHairlineDivider()
        }

        if (planner.original == null && data.task.stages.any { it.status != TaskStatus.COMPLETED }) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
                AssignTargetsButton(planner, data, enabled, Modifier.fillMaxWidth())
            }
            DesktopHairlineDivider()
        }
        val snapshotCount = planner.snapshotCount
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(end = 4.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(displayed, key = { _, part -> part.id }) { index, part ->
                    val isSelected = index == planner.index
                    val warning = planner.warning(part, data)
                    val candidates = remember(isSelected, data, snapshotCount, displayed, index, part.minutes, part.earliestDate) {
                        if (isSelected) planner.candidatesForPart(index, data, limit = 4) else emptyList()
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        VerticalSegmentCard(
                            index = index,
                            totalCount = displayed.size,
                            part = part,
                            today = today,
                            isSelected = isSelected,
                            warning = warning,
                            candidates = candidates,
                            enabled = enabled,
                            onSelect = { planner.select(index) },
                            onRemove = { planner.remove(index) },
                            onUpdateEarliestDate = { picked -> planner.updateEarliestDate(index, picked, data) },
                            onChooseCandidate = planner::choose,
                            onEditPart = planner::edit,
                        )
                        PlanTargets(planner, data, part, isSelected, enabled)
                    }
                }
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 2.dp),
                style = ScrollbarStyle(
                    minimalHeight = 28.dp,
                    thickness = 4.dp,
                    shape = RoundedCornerShape(999.dp),
                    hoverDurationMillis = 250,
                    unhoverColor = palette.subtle.copy(alpha = .22f),
                    hoverColor = palette.muted.copy(alpha = .45f),
                ),
            )
        }
    }
}

@Composable
private fun VerticalSegmentCard(
    index: Int,
    totalCount: Int,
    part: PlanPart,
    today: LocalDate,
    isSelected: Boolean,
    warning: String?,
    candidates: List<com.kaixu.domain.usecase.scheduling.WorkSessionSlot>,
    enabled: Boolean,
    onSelect: () -> Unit,
    onRemove: () -> Unit,
    onUpdateEarliestDate: (LocalDate) -> Unit,
    onChooseCandidate: (com.kaixu.domain.usecase.scheduling.WorkSessionSlot) -> Unit,
    onEditPart: (PlanPart) -> Unit,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)
    val hasWarning = warning != null

    val cardBg by animateColorAsState(
        targetValue = when {
            hasWarning && isSelected -> palette.liveTint.copy(alpha = .74f)
            hasWarning -> palette.liveTint.copy(alpha = .48f)
            isSelected -> Color.White
            hovered -> palette.primarySoft.copy(alpha = .45f)
            else -> DesktopSurfaceTokens.SubCardBg
        },
        animationSpec = DesktopSurfaceTokens.colorTween(160),
        label = "seg-card-bg-$index",
    )
    val cardBorder by animateColorAsState(
        targetValue = when {
            hasWarning && isSelected -> palette.liveAccent.copy(alpha = .62f)
            hasWarning -> palette.liveAccent.copy(alpha = .38f)
            isSelected -> palette.primaryBorder
            hovered -> DesktopSurfaceTokens.StrongNeutralBorder
            else -> DesktopSurfaceTokens.SubCardBorder
        },
        animationSpec = DesktopSurfaceTokens.colorTween(160),
        label = "seg-card-bd-$index",
    )

    val dayLabel = compactCandidateDayLabel(part.date, today)
    val timeRangeText = part.slot?.let { RecordTimeFormatter.formatClockRange(it.startsAt, it.endsAt) } ?: "待定时间"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = spring(dampingRatio = .84f, stiffness = 400f))
            .clip(shape)
            .background(cardBg)
            .border(if (isSelected) 1.2.dp else 1.dp, cardBorder, shape)
            .then(
                if (!isSelected) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        enabled = enabled,
                        onClick = onSelect,
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 11.dp, vertical = if (isSelected) 10.dp else 8.dp)
            .testTag("plan-part-$index")
            .semantics { selected = isSelected },
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        // 卡片顶栏：分段序号 + 日期/时间摘要 + 时长/重叠告警 + 移除按钮
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DesktopStatusBadge(
                text = if (totalCount == 1) "时段" else "第 ${index + 1} 段",
                backgroundColor = when {
                    hasWarning -> palette.liveAccent.copy(alpha = .12f)
                    isSelected -> palette.primarySoft
                    else -> DesktopSurfaceTokens.PillTrackBg
                },
                contentColor = when {
                    hasWarning -> palette.liveAccent
                    isSelected -> palette.primary
                    else -> palette.muted
                },
            )
            Text(
                text = "$dayLabel $timeRangeText",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (hasWarning) palette.liveAccent else palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = warning ?: (part.minutes?.let { "${it}分" } ?: "—"),
                fontSize = 11.5.sp,
                fontWeight = if (hasWarning) FontWeight.SemiBold else FontWeight.Medium,
                color = if (hasWarning) palette.liveAccent else palette.muted,
                maxLines = 1,
            )
            if (totalCount > 1) {
                DesktopPillButton(
                    text = "×",
                    onClick = onRemove,
                    tone = DesktopPillTone.GHOST,
                    enabled = enabled,
                    padding = PaddingValues(horizontal = 6.dp, vertical = 1.dp),
                    modifier = Modifier
                        .testTag("plan-remove-$index")
                        .semantics { contentDescription = "移除第 ${index + 1} 段" },
                )
            }
        }

        // 选中段展开内容：最早开始日期 + 至多4个候选安排 + 手动日期与起止时间 + 备注
        AnimatedVisibility(
            visible = isSelected,
            enter = fadeIn(tween(150)) + expandVertically(tween(180)),
            exit = fadeOut(tween(110)) + shrinkVertically(tween(140)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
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
                            text = compactCandidateDayLabel(part.earliestDate, today) + "及之后",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.primary,
                        )
                    }
                    key(part.id) {
                        SharedDateTripletPicker(
                            selectedDate = part.earliestDate,
                            today = today,
                            onDateChange = onUpdateEarliestDate,
                            tagPrefix = "plan-earliest",
                            enabled = enabled,
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = "候选安排",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.muted,
                    )
                    if (candidates.isEmpty()) {
                        Text(
                            text = "该日期起暂无合适空闲候选，可在下方手动设定",
                            fontSize = 11.5.sp,
                            color = palette.subtle,
                            modifier = Modifier.testTag("plan-empty"),
                        )
                    } else {
                        val rows = candidates.chunked(2)
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            rows.forEachIndexed { rowIdx, pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    pair.forEachIndexed { colIdx, candidate ->
                                        val flatIdx = rowIdx * 2 + colIdx
                                        val candDay = compactCandidateDayLabel(dayOf(candidate.startsAt), today)
                                        val candRange = RecordTimeFormatter.formatClockRange(candidate.startsAt, candidate.endsAt)
                                        val isCurrentSlot = part.slot == candidate
                                        DesktopChoicePill(
                                            label = "$candDay $candRange",
                                            selected = isCurrentSlot,
                                            onClick = { onChooseCandidate(candidate) },
                                            enabled = enabled,
                                            padding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                                            modifier = Modifier.weight(1f).testTag("plan-choice-$flatIdx"),
                                        )
                                    }
                                    if (pair.size == 1) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "手动选择日期与起止时间",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.muted,
                    )
                    key(part.id) {
                        SharedDateTripletPicker(
                            selectedDate = part.date,
                            today = today,
                            onDateChange = { picked -> onEditPart(part.copy(date = picked)) },
                            tagPrefix = "plan-date",
                            enabled = enabled,
                        )
                    }
                    key(part.id) {
                        CompactInlineTimePair(
                            part = part,
                            enabled = enabled,
                            onEdit = onEditPart,
                        )
                    }
                }

                key(part.id) {
                    DesktopSoftInput(
                        label = "",
                        value = part.note,
                        onValueChange = { onEditPart(part.copy(note = it)) },
                        placeholder = "备注（选填）",
                        enabled = enabled,
                        singleLine = true,
                        minHeight = 32.dp,
                        inputTag = "plan-note",
                    )
                }
            }
        }
    }
}

@Composable
private fun AssignTargetsButton(
    planner: SessionPlanner,
    data: WorkSessionSuggestions,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    if (planner.original == null && data.task.stages.any { it.status != TaskStatus.COMPLETED }) {
        Row(
            modifier = modifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "阶段排期联动",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = currentKaiXuPalette.muted,
            )
            DesktopPillButton(
                text = "按阶段自动分配",
                onClick = { planner.assignMilestones(data.task) },
                tone = DesktopPillTone.SOFT,
                enabled = enabled,
                padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.testTag("plan-assign-targets"),
            )
        }
    }
}

@Composable
private fun PlanTargets(
    planner: SessionPlanner, data: WorkSessionSuggestions, part: PlanPart, active: Boolean, enabled: Boolean,
) {
    if (data.task.stages.isEmpty()) return
    if (!active && part.milestones.isEmpty()) return
    StageBindingSection(
        stages = data.task.stages,
        selected = part.milestones,
        editable = active && enabled,
        tagPrefix = "plan-${part.id}",
        showHeader = active,
        compact = true,
        modifier = Modifier.padding(top = 4.dp),
        onChange = { planner.edit(part.copy(milestones = it)) },
    )
}
