package com.kaixu.desktop.presentation.ui.workspaces

import com.kaixu.desktop.presentation.ui.home.SharedDateField
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.core.platform.CalendarDate
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPanelSurface
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordCompactInput
import com.kaixu.desktop.presentation.ui.records.RecordOptionChipRow
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordTimeInput
import com.kaixu.desktop.presentation.ui.records.RecordWeekdayGrid
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.desktop.presentation.ui.records.RepeatUntilInput
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.usecase.scheduling.FixedEventConfirmation
import com.kaixu.domain.usecase.scheduling.FixedEventSaveResult
import com.kaixu.domain.usecase.scheduling.ScheduleConflictKind
import com.kaixu.domain.usecase.scheduling.TimetableResult
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class LessonForm(
    val name: String,
    val notes: String,
    val date: String = workspaceToday().toString(),
    val start: String = "08:00",
    val end: String = "09:40",
    val weekly: Boolean = false,
    val days: Set<Int> = emptySet(),
    val until: RepeatUntilInput = RepeatUntilInput(),
) {
    fun draft(courseId: String): FixedEventDraft {
        val (from, to) = RecordTimeInput(date, start, end).validated { throw IllegalArgumentException(it) }
        if (weekly) {
            until.rangeError(RecordZone.localDateOf(from))?.let { throw IllegalArgumentException(it) }
            require(CalendarDate.isoWeekday(date) in days) { "重复星期须包含首次上课当天。" }
            require(CalendarDate.isValidDate(until.text) && CalendarDate.daysBetween(date, until.text) in 0..3659) {
                "请检查末次日期，须从首日算起且在十年内。"
            }
        }
        return FixedEventDraft(name, from, to, notes, courseId, days.takeIf { weekly }, until.text.takeIf { weekly })
    }

    fun repeating(value: Boolean): LessonForm {
        val first = runCatching { LocalDate.parse(date) }.getOrNull() ?: workspaceToday()
        return copy(
            weekly = value,
            days = days.ifEmpty { setOf(first.dayOfWeek.value) },
            until = if (until.text.isBlank()) RepeatUntilInput(first.plusWeeks(15).toString()) else until,
        )
    }
}

/**
 * 右栏子视图：添加上课时间（支持单次与每周重复，冲突确认在同面板内平滑切换，零浮层弹窗）。
 */
@Composable
internal fun WorkspaceCourseMeetingSubPanel(
    space: Workspace,
    tools: WorkspaceTools,
    onClose: (String?) -> Unit,
) {
    val palette = currentKaiXuPalette
    var form by remember(space.id) { mutableStateOf(LessonForm(space.name, space.details.classroom.orEmpty())) }
    var confirmation by remember(space.id) { mutableStateOf<FixedEventConfirmation?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()

    fun submit(confirmed: FixedEventConfirmation? = null) {
        if (busy) return
        busy = true
        error = null
        confirmation = null
        scope.launch {
            try {
                val draft = form.draft(space.id)
                when (val result = tools.events.create(draft, confirmed, RecordZone)) {
                    is FixedEventSaveResult.Saved -> {
                        onClose(if (form.weekly) "每周课次已加入日历。" else "上课时间已加入日历。")
                    }
                    is FixedEventSaveResult.NeedsConfirmation -> {
                        confirmation = result.confirmation
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = (failure as? IllegalArgumentException)?.message ?: "日程未能保存，请检查课程状态后重试。"
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("workspace-form"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            WorkspaceBackPill(
                label = "← 返回概览",
                enabled = !busy,
                onClick = { onClose(null) },
            )
            Text(
                text = "添加上课时间",
                style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                color = palette.ink,
            )
        }

        DesktopHairlineDivider()

        AnimatedContent(
            targetState = confirmation,
            transitionSpec = { fadeIn(tween(150)).togetherWith(fadeOut(tween(110))) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "course-meeting-step",
        ) { pending ->
            if (pending != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    InlineCourseConflictView(
                        confirmation = pending,
                        busy = busy,
                        onConfirm = { submit(pending) },
                        onDismiss = { confirmation = null },
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scroll)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(13.dp),
                ) {
                    LessonFields(form, !busy) {
                        form = it
                        error = if (it.weekly) it.until.rangeError(it.date) else null
                    }
                    if (!error.isNullOrBlank()) {
                        WorkspaceAlertBanner(message = error.orEmpty(), isError = true)
                    }
                }
            }
        }

        if (confirmation == null) {
            DesktopHairlineDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopPillButton(
                    text = "取消",
                    onClick = { onClose(null) },
                    enabled = !busy,
                    tone = DesktopPillTone.GHOST,
                )
                DesktopPillButton(
                    text = if (busy) "保存中…" else "加入日历",
                    onClick = { submit() },
                    modifier = Modifier.testTag("workspace-form-save"),
                    tone = DesktopPillTone.PRIMARY,
                    enabled = !busy,
                )
            }
        }
    }
}

/**
 * 全画布独立界面：导入 CSV 课表（彻底取代旧版模态弹窗与原生 Material OutlinedTextField / Checkbox）。
 */
@Composable
internal fun WorkspaceTimetableImportScreen(
    space: Workspace,
    tools: WorkspaceTools,
    onSchoolImport: () -> Unit,
    onClose: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = currentKaiXuPalette
    var selected by remember(space.id) { mutableStateOf<List<FixedEventDraft>>(emptyList()) }
    var confirmation by remember(space.id) { mutableStateOf<FixedEventConfirmation?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun submit(confirmed: FixedEventConfirmation? = null) {
        if (busy) return
        busy = true
        error = null
        confirmation = null
        scope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    tools.events.importCourseTimetable(space.id, selected, confirmed, RecordZone)
                }
                when (result) {
                    is TimetableResult.Saved -> {
                        onClose("已加入日历 ${result.count} 节课，跳过 ${result.skipped} 条重复记录。")
                    }
                    is TimetableResult.Review -> {
                        confirmation = result.confirmation
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = (failure as? IllegalArgumentException)?.message ?: "日程未能保存，请检查课程状态后重试。"
            } finally {
                busy = false
            }
        }
    }

    DesktopPanelSurface(
        modifier = modifier
            .fillMaxSize()
            .workspaceStaggeredEntrance(key = "import-${space.id}", slideDp = 6.dp)
            .testTag("workspace-form"),
    ) {
        Column(Modifier.fillMaxSize()) {
            // 顶部导航栏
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
                        label = "← 返回课程",
                        enabled = !busy,
                        onClick = { onClose(null) },
                    )
                    Text(
                        text = "导入课表",
                        style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.2).sp),
                        color = palette.ink,
                    )
                    Text(
                        text = space.name,
                        style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                        color = palette.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (confirmation == null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DesktopPillButton(
                            text = "取消",
                            onClick = { onClose(null) },
                            enabled = !busy,
                            tone = DesktopPillTone.GHOST,
                        )
                        DesktopPillButton(
                            text = if (busy) "保存中…" else "导入 ${selected.size} 节课",
                            onClick = { submit() },
                            modifier = Modifier.testTag("workspace-form-save"),
                            tone = DesktopPillTone.PRIMARY,
                            enabled = !busy && selected.isNotEmpty(),
                        )
                    }
                }
            }

            DesktopHairlineDivider()
            WorkspaceSlimLoadingBar(visible = busy)

            AnimatedContent(
                targetState = confirmation,
                transitionSpec = { fadeIn(tween(160)).togetherWith(fadeOut(tween(120))) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "timetable-import-step",
            ) { pending ->
                if (pending != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 22.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                            InlineCourseConflictView(
                                confirmation = pending,
                                busy = busy,
                                onConfirm = { submit(pending) },
                                onDismiss = { confirmation = null },
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp, vertical = 20.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = 760.dp)
                                .fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (!error.isNullOrBlank()) {
                                WorkspaceAlertBanner(message = error.orEmpty(), isError = true)
                            }
                            TimetablePreview(
                                space = space,
                                onSchoolImport = onSchoolImport,
                                enabled = !busy,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            ) {
                                selected = it
                                error = null
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineCourseConflictView(
    confirmation: FixedEventConfirmation,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = currentKaiXuPalette
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "检测到时间重叠",
            style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold),
            color = palette.liveAccent,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            confirmation.conflicts.forEach { c ->
                val kind = when (c.kind) {
                    ScheduleConflictKind.EVENT -> "固定事件重叠"
                    ScheduleConflictKind.WORK_SESSION -> "工作时段重叠"
                }
                val time = "${RecordTimeFormatter.formatDateTimeCompact(c.startsAt)} – ${RecordTimeFormatter.formatClock(c.endsAt)}"
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(palette.liveTint)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(kind, style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = palette.liveAccent)
                    Text(c.title, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = palette.ink)
                    Text(time, style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"), color = palette.muted)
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
                enabled = !busy,
                onClick = onDismiss,
            )
            DesktopPillButton(
                text = if (busy) "保存中…" else "确认保留重叠",
                tone = DesktopPillTone.PRIMARY,
                enabled = !busy,
                onClick = onConfirm,
                modifier = Modifier.testTag("record-conflict-confirm"),
            )
        }
    }
}

@Composable
private fun LessonFields(
    data: LessonForm,
    enabled: Boolean,
    change: (LessonForm) -> Unit,
) {
    val palette = currentKaiXuPalette
    RecordCompactInput(
        label = "日历标题",
        value = data.name,
        onValueChange = { change(data.copy(name = it)) },
        enabled = enabled,
        inputTag = "lesson-title",
    )
    SharedDateField(
        label = "首次上课",
        value = data.date,
        inputTag = "lesson-date",
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
    ) { date ->
        val auto = data.weekly && CalendarDate.isValidDate(data.date) && data.days == setOf(CalendarDate.isoWeekday(data.date))
        val next = if (auto && CalendarDate.isValidDate(date)) setOf(CalendarDate.isoWeekday(date)) else data.days
        change(data.copy(date = date, days = next, until = data.until.onStartChanged(data.date, date, data.weekly)))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RecordCompactInput(
            label = "开始",
            value = data.start,
            onValueChange = { change(data.copy(start = it)) },
            placeholder = "HH:mm",
            enabled = enabled,
            modifier = Modifier.weight(1f),
            inputTag = "lesson-start",
        )
        RecordCompactInput(
            label = "结束",
            value = data.end,
            onValueChange = { change(data.copy(end = it)) },
            placeholder = "HH:mm",
            enabled = enabled,
            modifier = Modifier.weight(1f),
            inputTag = "lesson-end",
        )
    }
    RecordOptionChipRow(
        options = listOf(false to "仅一次", true to "每周重复"),
        selected = data.weekly,
        onSelect = { change(data.repeating(it)) },
        enabled = enabled,
        tagPrefix = "lesson-weekly",
    )
    if (data.weekly) {
        RecordWeekdayGrid(
            selectedDays = data.days,
            accent = palette.primary,
            tint = palette.primarySoft,
            enabled = enabled,
            onToggleDay = { day ->
                change(data.copy(days = if (day in data.days) data.days - day else data.days + day))
            },
            tagPrefix = "lesson-day",
        )
        SharedDateField(
            label = "重复至（含当天）",
            value = data.until.text,
            inputTag = "lesson-until",
            enabled = enabled,
        ) {
            change(data.copy(until = RepeatUntilInput(it)))
        }
    }
    RecordCompactInput(
        label = "教室或备注",
        value = data.notes,
        onValueChange = { change(data.copy(notes = it)) },
        placeholder = "如 实验楼 A301",
        enabled = enabled,
        inputTag = "lesson-notes",
    )
}

internal val LocalTimetablePicker = staticCompositionLocalOf<() -> File?> {
    {
        val picker = FileDialog(Frame.getFrames().firstOrNull { it.isActive }, "选择 CSV 课表", FileDialog.LOAD)
        try {
            picker.file = "*.csv"
            picker.isVisible = true
            picker.files.firstOrNull()
        } finally {
            picker.dispose()
        }
    }
}

@Composable
private fun TimetablePreview(
    space: Workspace,
    onSchoolImport: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    select: (List<FixedEventDraft>) -> Unit,
) {
    val palette = currentKaiXuPalette
    var input by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<TimetableRow>>(emptyList()) }
    var checked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var reading by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val picker = LocalTimetablePicker.current
    val listState = rememberLazyListState()

    fun update(ids: Set<String>) {
        checked = ids
        select(rows.filter { it.recordId in ids }.map { it.draft })
    }

    fun preview(fromFile: Boolean) {
        if (reading) return
        reading = true
        failure = null
        scope.launch {
            try {
                val file = if (fromFile) picker() ?: return@launch else null
                rows = emptyList()
                update(emptySet())
                rows = withContext(Dispatchers.IO) {
                    if (file == null) CourseTimetableCsv.parse(input, space.id)
                    else CourseTimetableCsv.read(file, space.id)
                }
                update(rows.filter { it.draft.title == space.name }.mapTo(mutableSetOf()) { it.recordId })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                failure = (e as? IllegalArgumentException)?.message ?: "无法读取课表，请使用 UTF-8 编码的 CSV 文件。"
            } finally {
                reading = false
            }
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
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
                if (rows.isEmpty()) DesktopPillButton("同济教务 · 整学期", onSchoolImport,
                    Modifier.testTag("course-tongji"), DesktopPillTone.PRIMARY, enabled = enabled && !reading)
                DesktopPillButton(
                    text = if (reading) "读取中…" else "选择 CSV 文件",
                    onClick = { preview(true) },
                    modifier = Modifier.testTag("course-csv-file"),
                    tone = DesktopPillTone.SOFT,
                    enabled = enabled && !reading,
                )
                if (rows.isNotEmpty()) {
                    DesktopPillButton(
                        text = "重新选择",
                        onClick = {
                            rows = emptyList()
                            update(emptySet())
                        },
                        tone = DesktopPillTone.GHOST,
                        enabled = enabled && !reading,
                    )
                    DesktopPillButton(
                        text = if (checked.size == rows.size) "清空选择" else "全选",
                        onClick = {
                            update(if (checked.size == rows.size) emptySet() else rows.mapTo(mutableSetOf()) { it.recordId })
                        },
                        tone = DesktopPillTone.SECONDARY,
                        enabled = enabled && !reading,
                    )
                }
            }

            if (rows.isNotEmpty()) {
                Text(
                    text = "已选 ${checked.size} / ${rows.size} 节",
                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = palette.primary,
                )
            }
        }

        failure?.let {
            WorkspaceAlertBanner(message = it, isError = true)
        }

        if (rows.isEmpty()) {
            WorkspaceFormField(
                label = "CSV 课表内容",
                value = input,
                onValueChange = {
                    input = it
                    failure = null
                },
                placeholder = "recordId,title,startsAt,endsAt\n1,高等数学,2026-09-07T08:00:00+08:00,2026-09-07T09:40:00+08:00",
                singleLine = false,
                minHeight = 148.dp,
                maxHeight = 260.dp,
                enabled = enabled && !reading,
                testTag = "course-csv-text",
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                DesktopPillButton(
                    text = "预览课次",
                    onClick = { preview(false) },
                    modifier = Modifier.testTag("course-csv-preview"),
                    tone = DesktopPillTone.SOFT,
                    enabled = enabled && !reading && input.isNotBlank(),
                )
            }
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(rows, key = { it.recordId }) { row ->
                        val active = row.recordId in checked
                        TimetableSelectableCard(
                            row = row,
                            selected = active,
                            enabled = enabled && !reading,
                            onToggle = {
                                update(if (active) checked - row.recordId else checked + row.recordId)
                            },
                        )
                    }
                }
                VerticalScrollbar(
                    adapter = rememberScrollbarAdapter(listState),
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp),
                    style = ScrollbarStyle(
                        minimalHeight = 28.dp,
                        thickness = 4.dp,
                        shape = RoundedCornerShape(999.dp),
                        hoverDurationMillis = 200,
                        unhoverColor = palette.subtle.copy(alpha = .24f),
                        hoverColor = palette.muted.copy(alpha = .48f),
                    ),
                )
            }
        }
    }
}

@Composable
private fun TimetableSelectableCard(
    row: TimetableRow,
    selected: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val checkScale by animateFloatAsState(
        targetValue = if (selected) 1f else .88f,
        animationSpec = spring(dampingRatio = .62f, stiffness = 620f),
        label = "csv-chk-scale",
    )
    val checkBg by animateColorAsState(
        targetValue = if (selected) palette.primary else Color.White,
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "csv-chk-bg",
    )
    val checkBorder by animateColorAsState(
        targetValue = if (selected) palette.primary else DesktopSurfaceTokens.StrongNeutralBorder,
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "csv-chk-bd",
    )

    WorkspacePorcelainCard(
        accent = palette.primary,
        onClick = onToggle,
        enabled = enabled,
        restBorder = if (selected) palette.primaryBorder else DesktopSurfaceTokens.HairlineDivider,
        restTopTint = if (selected) palette.primarySoft.copy(alpha = .38f) else Color.White,
        restBottomTint = if (selected) Color.White else Color(0xFFF9FAFD),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("course-csv-row-${row.recordId}"),
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .graphicsLayer {
                    scaleX = checkScale
                    scaleY = checkScale
                }
                .clip(RoundedCornerShape(6.dp))
                .background(checkBg)
                .border(1.2.dp, checkBorder, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                WorkspaceVectorIcon(
                    kind = WorkspaceIconKind.CHECK,
                    color = Color.White,
                    modifier = Modifier.size(11.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = row.draft.title,
                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${localMoment(row.draft.startsAt)} – ${localMoment(row.draft.endsAt)}",
                style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                color = palette.muted,
                maxLines = 1,
            )
        }
    }
}
