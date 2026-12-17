package com.kaixu.desktop.presentation.ui.records

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.core.platform.CalendarDate
import com.kaixu.core.session.SpaceMode
import com.kaixu.data.datasource.EventResources
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.app.LocalResourceDirectory
import com.kaixu.desktop.app.WorkspaceFiles
import com.kaixu.desktop.presentation.ui.resources.ResourceImportBar
import com.kaixu.desktop.presentation.ui.resources.documentExtensions
import java.io.File
import java.awt.Desktop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopRecordGlyphKind
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.viewmodel.records.RecordActionOutcome
import com.kaixu.desktop.presentation.viewmodel.records.RecordDetailContent
import com.kaixu.desktop.presentation.viewmodel.records.RecordDetailViewModel
import com.kaixu.domain.model.scheduling.EditScope
import com.kaixu.domain.model.scheduling.FixedEventDetail
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.usecase.scheduling.FixedEventConfirmation
import com.kaixu.domain.validation.tasks.TaskInput
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

internal fun FixedEventDraft.recordTimeInput() = RecordTimeInput(startsAt, endsAt).copy(
    endDays = CalendarDate.daysBetween(RecordZone.localDateOf(startsAt), RecordZone.localDateOf(endsAt)),
)

private data class EventEditFormState(
    val title: String,
    val description: String,
    val extras: EventExtensionState,
    val pending: List<File> = emptyList(),
    val privateFiles: Map<String, String> = emptyMap(),
    val time: RecordTimeInput,
    val workspaceId: String?,
    val repeatEnabled: Boolean,
    val repeatDays: Set<Int>,
    val repeatUntil: RepeatUntilInput,
    val reminderOffsetMinutes: Int?,
) {
    companion object {
        fun from(detail: FixedEventDetail, extras: EventExtensionState): EventEditFormState {
            val draft = detail.initialDraft
            val days = draft.repeatWeekdays.orEmpty()
            return EventEditFormState(
                title = draft.title,
                description = draft.description.orEmpty(),
                extras = extras,
                time = draft.recordTimeInput(),
                workspaceId = draft.workspaceId,
                repeatEnabled = days.isNotEmpty(),
                repeatDays = days,
                repeatUntil = RepeatUntilInput(draft.repeatUntil.orEmpty()),
                reminderOffsetMinutes = draft.reminderOffsetMinutes,
            )
        }
    }
}

@Composable
private fun EventFileRow(name: String, tag: String, enabled: Boolean, remove: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, modifier = Modifier.weight(1f), color = currentKaiXuPalette.ink, fontSize = 12.5.sp)
        RecordEditButton("移除", "$tag-remove", enabled, remove)
    }
}

private sealed interface EventScopeRequest {
    data class Save(val draft: FixedEventDraft) : EventScopeRequest
    data object Delete : EventScopeRequest
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FixedEventRecordView(
    sources: LocalDataSources,
    content: RecordDetailContent.EventContent,
    nowMillis: Long,
    busy: Boolean,
    viewModel: RecordDetailViewModel,
    extensions: RecordExtensionStore,
    onBack: () -> Unit,
    onOpenRecord: (LocalRecordTarget) -> Unit = {},
    onOpenWorkspace: (String) -> Unit,
    onOpenResource: (String) -> Unit = {},
    onLocateInSchedule: (String) -> Unit,
    onToast: (String) -> Unit,
) {
    val palette = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    val detail = content.detail
    val event = detail.record
    val workspace = detail.workspace
    val occurrenceDate = remember(detail.occurrenceStart) { RecordZone.localDateOf(detail.occurrenceStart) }
    val today = remember(nowMillis) { RecordZone.localDateOf(nowMillis) }
    val occurrenceWeekday = remember(occurrenceDate) {
        runCatching { CalendarDate.isoWeekday(occurrenceDate) }.getOrDefault(1)
    }
    val repeatDays = detail.series?.repeatWeekdays ?: event.repeatWeekdays
    val repeatUntil = detail.series?.repeatUntil ?: event.repeatUntil

    val directory = LocalResourceDirectory.current
    val library = remember(sources, directory) {
        if (sources.context.mode == SpaceMode.LOCAL) WorkspaceFiles(sources, directory) else null
    }
    val stored = content.eventResources
    val preview = extensions.eventStateFor(
        eventId = event.id,
        title = event.title,
        date = occurrenceDate,
    )

    val extState = preview.copy(links = preview.links.copy(workspaceIds = stored.workspaceIds))
    fun currentDraft() = EventEditFormState.from(detail, extState).copy(privateFiles = stored.privateFiles)
    val editor = remember(event.id) { RecordEditState(currentDraft()) }
    var form by editor.draft
    val editing = editor.editing

    var scopePrompt by remember(event.id) { mutableStateOf<EventScopeRequest?>(null) }
    var pendingConflict by remember(event.id) { mutableStateOf<Triple<FixedEventDraft, EditScope, FixedEventConfirmation>?>(null) }
    var confirmSingleDelete by remember(event.id) { mutableStateOf(false) }

    fun executeSave(draft: FixedEventDraft, editScope: EditScope, confirmed: FixedEventConfirmation? = null) {
        scope.launch {
            val submitted = form
            val selected = EventResources(submitted.extras.links.workspaceIds, submitted.privateFiles)
            val outcome = try {
                viewModel.saveFixedEvent(draft, editScope, confirmed) { saved ->
                    val changed = selected != stored || submitted.pending.isNotEmpty()
                    val moved = saved.id != event.id || saved.workspaceId != event.workspaceId
                    if (library != null && (changed || moved)) {
                        library.saveEventResources(saved.id, saved.workspaceId, selected, submitted.pending)
                    }
                }
            } finally {
                if (submitted.pending.isNotEmpty() || stored.privateFiles.isNotEmpty()) library?.recoverPendingImports()
            }
            when (outcome) {
                is RecordActionOutcome.Success -> {
                    val extras = submitted.extras
                    extensions.saveEventState(
                        outcome.savedRecordId ?: event.id,
                        RecordZone.localDateOf(draft.startsAt),
                        extras.copy(
                            location = extras.location.trim(),
                            steps = extras.steps.normalizedSteps(),
                            links = extras.links.normalized().copy(workspaceIds = emptySet()),
                        ),
                    )
                    editor.close()
                    scopePrompt = null
                    pendingConflict = null
                    outcome.message?.let(onToast)
                }
                is RecordActionOutcome.NeedsFixedEventConfirmation -> {
                    scopePrompt = null
                    pendingConflict = Triple(draft, editScope, outcome.confirmation)
                }
                is RecordActionOutcome.Failed -> {
                    scopePrompt = null
                    pendingConflict = null
                    editor.error = outcome.message
                }
                else -> Unit
            }
        }
    }

    fun prepareAndSaveEdit() {
        val cleanTitle = form.title.trim()
        if (cleanTitle.isEmpty()) {
            editor.titleError = "事件标题不能为空"
            return
        }
        validateStepsAndLinks(form.extras.steps, form.extras.links)?.let { onToast(it); return }
        val (start, end) = form.time.validated {
            editor.error = it
            return
        }
        val weekdays = if (form.repeatEnabled) form.repeatDays.takeIf { it.isNotEmpty() } else null
        val until = if (form.repeatEnabled) form.repeatUntil.text.trim().takeIf { it.isNotEmpty() } else null
        if (form.repeatEnabled) {
            form.repeatUntil.rangeError(RecordZone.localDateOf(start), detail)?.let {
                editor.error = it
                return
            }
            if (weekdays == null) {
                editor.error = "请至少选择一个重复星期"
                return
            }
            if (until == null || !TaskInput.isValidDate(until)) {
                editor.error = "重复截止日期需为 YYYY-MM-DD"
                return
            }
        }
        editor.clearErrors()
        val draft = FixedEventDraft(
            title = cleanTitle,
            startsAt = start,
            endsAt = end,
            description = form.description.trim().ifEmpty { null },
            workspaceId = form.workspaceId,
            repeatWeekdays = weekdays,
            repeatUntil = until,
            reminderOffsetMinutes = form.reminderOffsetMinutes,
        )
        if (detail.supportsScopeSelection) {
            scopePrompt = EventScopeRequest.Save(draft)
        } else {
            executeSave(draft, EditScope.THIS_OCCURRENCE)
        }
    }

    fun executeDelete(editScope: EditScope) {
        scope.launchRecordDelete(onBack, onToast, onDismiss = {
            scopePrompt = null
            confirmSingleDelete = false
        }) {
            viewModel.deleteFixedEvent(editScope).also {
                if (it is RecordActionOutcome.Success && stored.privateFiles.isNotEmpty()) library?.recoverPendingImports()
            }
        }
    }

    val accent = if (detail.isSharedReadOnly) palette.sharedAccent else palette.fixedAccent
    val tint = if (detail.isSharedReadOnly) palette.sharedTint else palette.fixedTint
    val kindLabel = when {
        detail.isSharedReadOnly -> "共享事件"
        event.isOccurrenceOverride -> "单次例外"
        repeatDays != null -> "重复事件"
        else -> "固定事件"
    }
    val readOnlyNotice = when {
        detail.isSharedReadOnly -> "只读 · 仅创建者可编辑"
        detail.workspaceArchived -> "工作区已归档，事件只读"
        !detail.canEdit -> "只读"
        else -> null
    }

    val isOngoing = nowMillis in detail.occurrenceStart until detail.occurrenceEnd
    val isPast = nowMillis >= detail.occurrenceEnd
    val durationMillis = (detail.occurrenceEnd - detail.occurrenceStart).coerceAtLeast(0L)
    val progress = if (isOngoing && durationMillis > 0L) {
        ((nowMillis - detail.occurrenceStart).toFloat() / durationMillis.toFloat()).coerceIn(0f, 1f)
    } else if (isPast) 1f else 0f
    val remainingMinutes = ((detail.occurrenceEnd - nowMillis + 59_999L) / 60_000L).coerceAtLeast(1L)

    val relativeDateHint = remember(occurrenceDate, today) {
        val delta = runCatching { CalendarDate.daysBetween(today, occurrenceDate) }.getOrNull()
        when (delta) {
            0L -> "今天"
            1L -> "明天"
            -1L -> "昨天"
            null -> null
            else -> if (delta > 1L) "${delta} 天后" else "${-delta} 天前"
        }
    }

    val overflowActions = buildList {
        add(
            RecordOverflowAction(
                label = "复制日程摘要",
                icon = RecordMenuIconKind.DUPLICATE,
                tag = "event-copy-summary",
                onClick = {
                    val summary = listOf(
                        event.title, occurrenceDate,
                        RecordTimeFormatter.formatClockRange(detail.occurrenceStart, detail.occurrenceEnd),
                        extState.location.takeUnless { event.title.endsWith(" · $it") }.orEmpty(),
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    val copied = runCatching {
                        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(summary), null)
                    }.isSuccess
                    onToast(if (copied) "已复制日程摘要" else "无法写入剪贴板")
                },
            ),
        )
        if (detail.canDelete) {
            add(
                RecordOverflowAction(
                    label = "删除事件",
                    icon = RecordMenuIconKind.TRASH,
                    tag = "event-delete-action",
                    danger = true,
                    onClick = {
                        if (detail.supportsScopeSelection) scopePrompt = EventScopeRequest.Delete
                        else confirmSingleDelete = true
                    },
                ),
            )
        }
    }

    RecordThreePanelScaffold(
        editing = editing && detail.canEdit,
        rightPanelAlsoEditing = true,
        leftWeight = .56f,
        entranceKey = "${event.id}:$occurrenceDate",
        accentAuraColor = accent,
        banner = {
            RecordHeroBanner(
                kindGlyph = DesktopRecordGlyphKind.EVENT_DOT,
                kindLabel = kindLabel,
                kindAccent = accent,
                title = event.title,
                onBack = onBack,
                workspaceName = workspace?.name,
                workspaceArchived = detail.workspaceArchived,
                onOpenWorkspace = workspace?.let { ws -> { onOpenWorkspace(ws.id) } },
                readOnlyNotice = readOnlyNotice,
                readOnlyTint = if (detail.isSharedReadOnly) palette.sharedTint else DesktopSurfaceTokens.SubCardBg,
                readOnlyTextColor = if (detail.isSharedReadOnly) palette.sharedAccent else palette.muted,
                isEditing = editing && detail.canEdit,
                editingTitle = editing && detail.canEdit,
                titleDraft = form.title,
                titleInputTag = "event-edit-title",
                titleError = editor.titleError,
                onTitleDraftChange = {
                    form = form.copy(title = it)
                    editor.clearErrors()
                },
                actions = {
                    RecordEditActions(
                        "event", editor, detail.canEdit, busy,
                        onEdit = { editor.begin(currentDraft()) },
                        onSave = ::prepareAndSaveEdit,
                        editLabel = "编辑事件",
                        editTone = DesktopPillTone.PRIMARY,
                    )
                },
                overflowActions = if (editing || busy) emptyList() else overflowActions,
                signals = if (editing) null else {
                    {
                        when {
                            isOngoing -> RecordSignalPill(
                                text = "进行中 · 剩 $remainingMinutes 分钟",
                                backgroundColor = palette.liveTint,
                                contentColor = palette.liveAccent,
                                dotColor = palette.liveAccent,
                            )
                            isPast -> RecordSignalPill(
                                text = "已结束",
                                backgroundColor = DesktopSurfaceTokens.PillTrackBg,
                                contentColor = palette.muted,
                            )
                            else -> RecordSignalPill(
                                text = "未开始",
                                backgroundColor = tint,
                                contentColor = accent,
                                dotColor = accent,
                            )
                        }
                    }
                },
            )
        },
        leftPanel = {
            if (editing && detail.canEdit) {
                RecordTextBlock(
                    title = "说明",
                    text = form.description,
                    editPlaceholder = "添加事件说明…",
                    onDraftChange = {
                        form = form.copy(description = it)
                        editor.error = null
                    },
                    enabled = !busy,
                    inputTag = "event-edit-description",
                )

                DesktopHairlineDivider()

                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    RecordCompactInput(
                        label = "地点",
                        value = form.extras.location,
                        onValueChange = { form = form.copy(extras = form.extras.copy(location = it)) },
                        placeholder = "地点或会议链接",
                        enabled = !busy,
                        inputTag = "event-edit-location",
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("站内提醒", style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = palette.muted)
                        RecordOptionChipRow(
                            options = listOf(
                                null to "不提醒",
                                0 to "准时",
                                5 to "5 分钟前",
                                10 to "10 分钟前",
                                15 to "15 分钟前",
                                30 to "30 分钟前",
                                60 to "1 小时前",
                            ),
                            selected = form.reminderOffsetMinutes,
                            onSelect = { form = form.copy(reminderOffsetMinutes = it) },
                            enabled = !busy,
                            tagPrefix = "event-edit-reminder",
                        )
                    }
                    if (content.activeWorkspaces.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("所属工作区", style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = palette.muted)
                            RecordWorkspaceSelector(
                                workspaces = content.activeWorkspaces,
                                selectedWorkspaceId = form.workspaceId,
                                onSelect = { id ->
                                    val links = form.extras.links.forWorkspace(id != form.workspaceId)
                                    form = form.copy(workspaceId = id, extras = form.extras.copy(links = links))
                                },
                                enabled = !busy,
                            )
                        }
                    }
                }
            } else {
                RecordEditorialMetricsGrid(
                    items = listOf(
                        RecordMetricItem(
                            label = "地点",
                            value = extState.location.ifBlank { "未设置" },
                            icon = RecordMenuIconKind.MAP_PIN,
                        ),
                        RecordMetricItem(
                            label = "站内提醒",
                            value = event.reminderOffsetMinutes?.let { if (it == 0) "准时" else "提前 $it 分钟" } ?: "未设提醒",
                            icon = RecordMenuIconKind.BELL,
                            valueColor = if (event.reminderOffsetMinutes != null) palette.ink else palette.subtle,
                        ),
                        RecordMetricItem(
                            label = "所属工作区",
                            value = workspace?.name ?: "无",
                            icon = RecordMenuIconKind.USER,
                        ),
                        RecordMetricItem(
                            label = "重复时间",
                            value = when {
                                event.isOccurrenceOverride -> "仅本次"
                                repeatDays != null -> RecordTimeFormatter.formatRepeatWeekdays(repeatDays)
                                else -> "不重复"
                            },
                            icon = RecordMenuIconKind.CLOCK,
                        ),
                    ),
                )

                RecordTextBlock(
                    title = "说明",
                    text = event.description,
                    accentColor = accent,
                )
            }

            val edit = editing && detail.canEdit
            RecordSteps(
                items = if (edit) form.extras.steps else extState.steps,
                accentColor = accent,
                tagPrefix = "event-steps",
                enabled = detail.canEdit && !busy,
                editing = edit,
                onChange = { steps ->
                    if (edit) form = form.copy(extras = form.extras.copy(steps = steps))
                    else extensions.saveEventProgress(event.id, occurrenceDate, steps)
                },
            )
            if (edit) {
                var adding by remember(event.id) { mutableStateOf(false) }
                RecordWorkspaceLinksEditor(
                    viewModel, form.workspaceId, form.extras.links, "event-resources", !busy,
                    extraAction = {
                        if (library != null) {
                            RecordEditButton(if (adding) "收起" else "添加资料", "event-resources-add-file", !busy) {
                                adding = !adding
                            }
                        }
                    },
                ) { form = form.copy(extras = form.extras.copy(links = it)) }
                androidx.compose.animation.AnimatedVisibility(
                    visible = adding,
                    enter = fadeIn(tween(150)) + expandVertically(tween(165)),
                    exit = fadeOut(tween(115)) + shrinkVertically(tween(130)),
                ) {
                    ResourceImportBar(!busy) { files -> form = form.copy(pending = (form.pending + files).distinct()) }
                }
                if (adding || form.pending.isNotEmpty() || form.privateFiles.isNotEmpty()) {
                    Text(
                        if (form.workspaceId == null) "文件仅随事件保存，不加入工作区。"
                        else "保存后，文件将同时加入所选工作区的资料库。",
                        color = palette.muted, fontSize = 12.sp,
                    )
                }
                form.privateFiles.forEach { (id, name) ->
                    EventFileRow(name, "event-file-$id", !busy) {
                        form = form.copy(privateFiles = form.privateFiles - id)
                    }
                }
                form.pending.forEachIndexed { index, file ->
                    EventFileRow(file.name, "event-pending-$index", !busy) {
                        form = form.copy(pending = form.pending - file)
                    }
                }
            } else {
                RecordLinkedResourcesSection(
                    extState.links.resolve(content.workspaceResources) + stored.privateFiles.map { (id, name) ->
                        PreviewLinkedResource("file-$id", id, name, "", false)
                    },
                    accent,
                    onOpenRealResource = { id ->
                        val name = stored.privateFiles[id]
                        if (name == null) onOpenResource(id)
                        else if (library != null) scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    val file = library.location(id, name).toFile()
                                    check(file.isFile)
                                    Desktop.getDesktop().open(if (file.extension.lowercase() in documentExtensions) file else file.parentFile)
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                onToast("无法打开资料，请检查文件和默认应用。")
                            }
                        }
                    },
                    tagPrefix = "event-resources",
                )
            }
        },
        rightPanel = {
            AnimatedContent(
                targetState = editing && detail.canEdit,
                transitionSpec = { fadeIn(tween(160)).togetherWith(fadeOut(tween(120))) },
                modifier = Modifier.fillMaxSize(),
                label = "event-right-panel-mode",
            ) { isEditingRight ->
                if (isEditingRight) {
                    val rightScroll = rememberScrollState()
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        // 单栏布局由外层页面滚动，不能给无界高度的编辑区再加滚动容器。
                        val scrollable = constraints.hasBoundedHeight
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(if (scrollable) Modifier.verticalScroll(rightScroll) else Modifier)
                                .testTag("event-right-editor"),
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            RecordSectionTitle(title = "时间")

                            RecordTimeRangeEditor(form.time, "event-edit", !busy) {
                                val until = form.repeatUntil.onStartChanged(form.time.date, it.date, form.repeatEnabled)
                                form = form.copy(time = it, repeatUntil = until)
                                editor.error = if (form.repeatEnabled) until.rangeError(it.date, detail) else null
                            }

                            DesktopHairlineDivider()

                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("重复时间", style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = palette.ink)
                                    if (!detail.supportsScopeSelection) {
                                        RecordOptionChipRow(
                                            options = listOf(false to "一次性", true to "每周重复"),
                                            selected = form.repeatEnabled,
                                            onSelect = { enabled ->
                                                val defaultDay = runCatching {
                                                    CalendarDate.isoWeekday(form.time.date.trim())
                                                }.getOrDefault(1)
                                                form = form.copy(
                                                    repeatEnabled = enabled,
                                                    repeatDays = if (enabled && form.repeatDays.isEmpty()) setOf(defaultDay) else form.repeatDays,
                                                )
                                                editor.error = null
                                            },
                                            enabled = !busy,
                                            tagPrefix = "event-edit-repeat",
                                        )
                                    }
                                }
                                if (form.repeatEnabled) {
                                    RecordWeekdayGrid(
                                        selectedDays = form.repeatDays,
                                        accent = accent,
                                        tint = tint,
                                        enabled = !busy,
                                        onToggleDay = { day ->
                                            val next = if (day in form.repeatDays) form.repeatDays - day else form.repeatDays + day
                                            form = form.copy(repeatDays = next)
                                            editor.error = null
                                        },
                                        tagPrefix = "event-edit-weekday",
                                    )
                                    RecordCompactInput(
                                        label = "重复截止日期（YYYY-MM-DD）",
                                        value = form.repeatUntil.text,
                                        onValueChange = {
                                            form = form.copy(repeatUntil = RepeatUntilInput(it))
                                            editor.error = form.repeatUntil.rangeError(form.time.date, detail)
                                        },
                                        placeholder = "2026-12-31",
                                        enabled = !busy,
                                        inputTag = "event-edit-repeat-until",
                                    )
                                }
                            }

                            RecordFormError(editor.error)
                        }
                        if (scrollable) RecordVerticalScrollbar(rightScroll, Modifier.align(Alignment.CenterEnd))
                    }
                } else {
                    val browseScroll = rememberScrollState()
                    Column(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(browseScroll),
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            RecordSectionTitle(title = "时间")

                            // 本次起止时间轴：左右大号等宽时刻 + 中央灵动时间引线（无圆角矩形背景框）
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "开始",
                                            style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
                                            color = palette.subtle,
                                        )
                                        Text(
                                            text = RecordTimeFormatter.formatClock(detail.occurrenceStart),
                                            style = TextStyle(
                                                fontSize = 28.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFeatureSettings = "tnum",
                                                letterSpacing = (-.5).sp,
                                            ),
                                            color = if (isOngoing) palette.liveAccent else palette.ink,
                                        )
                                    }

                                    Column(
                                        modifier = Modifier.weight(1f).padding(top = 10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = RecordTimeFormatter.formatDurationMillis(durationMillis),
                                            style = TextStyle(
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                fontFeatureSettings = "tnum",
                                            ),
                                            color = if (isOngoing) palette.liveAccent else accent,
                                        )
                                        RecordTimelineBridge(
                                            progress = progress,
                                            isOngoing = isOngoing,
                                            isPast = isPast,
                                            accent = if (isOngoing) palette.liveAccent else accent,
                                            mutedTrack = palette.subtle.copy(alpha = .45f),
                                            modifier = Modifier.fillMaxWidth().size(height = 14.dp, width = 64.dp),
                                        )
                                    }

                                    Column(
                                        horizontalAlignment = Alignment.End,
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(
                                            text = "结束",
                                            style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
                                            color = palette.subtle,
                                            textAlign = TextAlign.End,
                                        )
                                        Text(
                                            text = RecordTimeFormatter.formatClock(detail.occurrenceEnd),
                                            style = TextStyle(
                                                fontSize = 28.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFeatureSettings = "tnum",
                                                letterSpacing = (-.5).sp,
                                            ),
                                            color = if (isPast) palette.muted else palette.ink,
                                            textAlign = TextAlign.End,
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = RecordTimeFormatter.formatFullDateWithWeekday(occurrenceDate),
                                        style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                                        color = palette.muted,
                                    )
                                    if (!relativeDateHint.isNullOrBlank()) {
                                        Text(
                                            text = relativeDateHint,
                                            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                                            color = accent,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(tint)
                                                .padding(horizontal = 9.dp, vertical = 2.5.dp),
                                        )
                                    }
                                }

                            }

                            if (repeatDays != null) {
                                DesktopHairlineDivider()
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    RecordSectionTitle(
                                        title = "后续安排",
                                        badge = repeatUntil?.let { "至 $it" },
                                    )
                                    RecordMinimalWeekdayTrack(
                                        activeDays = repeatDays,
                                        occurrenceWeekday = occurrenceWeekday,
                                        accent = accent,
                                        tint = tint,
                                    )

                                    if (content.upcomingOccurrenceDates.isNotEmpty()) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            content.upcomingOccurrenceDates.forEach { nextDate ->
                                                Text(
                                                    text = "${RecordTimeFormatter.formatMonthDay(nextDate)} ${RecordTimeFormatter.weekdayLabel(nextDate)}",
                                                    style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                                                    color = palette.muted,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(999.dp))
                                                        .border(1.dp, DesktopSurfaceTokens.HairlineDivider, RoundedCornerShape(999.dp))
                                                        .padding(horizontal = 8.dp, vertical = 2.5.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            RecordScheduleNeighborsSection(
                                neighbors = content.sameDayNeighbors,
                                onOpenNeighbor = onOpenRecord,
                            )
                        }

                        DesktopHairlineDivider(Modifier.padding(top = 12.dp, bottom = 12.dp))

                        RecordLocateButton("event", accent) { onLocateInSchedule(occurrenceDate) }
                    }
                }
            }
        },
    )

    // L4：重复事件作用域选择弹窗
    scopePrompt?.let { req ->
        RecordEventScopeModal(
            date = event.originalDate ?: occurrenceDate,
            ruleChanged = req is EventScopeRequest.Save &&
                (req.draft.repeatWeekdays != repeatDays || form.repeatUntil.changedByUser(repeatUntil)),
            busy = busy,
            isDelete = req is EventScopeRequest.Delete,
            onDismiss = { scopePrompt = null },
        ) { editScope ->
            when (req) {
                is EventScopeRequest.Save -> executeSave(req.draft, editScope)
                EventScopeRequest.Delete -> executeDelete(editScope)
            }
        }
    }

    // L4：固定事件冲突确认
    pendingConflict?.let { (draft, editScope, confirmation) ->
        RecordFixedEventConflictModal(
            confirmation = confirmation,
            busy = busy,
            onConfirm = { executeSave(draft, editScope, confirmed = confirmation) },
            onDismiss = { pendingConflict = null },
        )
    }

    // L4：单次/整条序列删除确认
    if (confirmSingleDelete) {
        RecordConfirmModal(
            title = "删除事件？",
            message = if (repeatDays != null) "删除后该重复事件序列将被移除。" else "删除后该固定事件将从日程中移除。",
            confirmLabel = "确认删除",
            busy = busy,
            confirmTag = "event-delete-confirm",
            onConfirm = { executeDelete(EditScope.THIS_OCCURRENCE) },
            onDismiss = { confirmSingleDelete = false },
        )
    }
}
