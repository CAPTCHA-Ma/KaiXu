package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kaixu.core.platform.CalendarDate
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.*
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.usecase.scheduling.FixedEventConfirmation
import com.kaixu.domain.usecase.scheduling.FixedEventSaveResult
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
    val until: String = "",
) {
    fun draft(courseId: String): FixedEventDraft {
        val (from, to) = RecordTimeInput(date, start, end).validated { throw IllegalArgumentException(it) }
        if (weekly) {
            require(CalendarDate.isoWeekday(date) in days) { "重复星期须包含首次上课当天。" }
            require(CalendarDate.isValidDate(until) && CalendarDate.daysBetween(date, until) in 0..3659) {
                "请检查末次日期，须从首日算起且在十年内。"
            }
        }
        return FixedEventDraft(name, from, to, notes, courseId, days.takeIf { weekly }, until.takeIf { weekly })
    }

    fun repeating(value: Boolean): LessonForm {
        val first = runCatching { LocalDate.parse(date) }.getOrNull() ?: workspaceToday()
        return copy(weekly = value, days = days.ifEmpty { setOf(first.dayOfWeek.value) },
            until = until.ifBlank { first.plusWeeks(15).toString() })
    }
}

@Composable
internal fun CourseMeetingDialog(space: Workspace, tools: WorkspaceTools, importing: Boolean, close: (String?) -> Unit) {
    var form by remember { mutableStateOf(LessonForm(space.name, space.details.classroom.orEmpty())) }
    var selected by remember { mutableStateOf<List<FixedEventDraft>>(emptyList()) }
    var confirmation by remember { mutableStateOf<FixedEventConfirmation?>(null) }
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
                if (importing) {
                    val result = withContext(Dispatchers.Default) {
                        tools.events.importCourseTimetable(space.id, selected, confirmed, RecordZone)
                    }
                    when (result) {
                        is TimetableResult.Saved -> close("已加入日历 ${result.count} 节课，跳过 ${result.skipped} 条重复记录。")
                        is TimetableResult.Review -> confirmation = result.confirmation
                    }
                } else {
                    val draft = form.draft(space.id)
                    when (val result = tools.events.create(draft, confirmed, RecordZone)) {
                        is FixedEventSaveResult.Saved -> close(if (form.weekly) "每周课次已加入日历。" else "上课时间已加入日历。")
                        is FixedEventSaveResult.NeedsConfirmation -> confirmation = result.confirmation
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

    WorkspaceForm(
        title = if (importing) "导入课表" else "添加上课时间",
        hint = "${space.name} · 上海时间 · 保存后同步显示在本机日历",
        busy = busy, error = error, onCancel = { close(null) }, onSave = { submit() },
        action = if (importing) "导入 ${selected.size} 节课" else "加入日历",
        saveEnabled = !importing || selected.isNotEmpty(),
    ) {
        if (importing) {
            TimetablePreview(space, !busy) { selected = it; error = null }
        } else {
            LessonFields(form, !busy) { form = it; error = null }
        }
    }
    confirmation?.let { current ->
        RecordFixedEventConflictModal(current, busy, onConfirm = { submit(current) }, onDismiss = { confirmation = null })
    }
}

@Composable
private fun LessonFields(data: LessonForm, enabled: Boolean, change: (LessonForm) -> Unit) {
    val palette = currentKaiXuPalette
    RecordCompactInput("日历标题", data.name, { change(data.copy(name = it)) }, enabled = enabled,
        inputTag = "lesson-title")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        DateField("首次上课", data.date, "lesson-date", enabled, Modifier.weight(2f)) { date ->
            val auto = data.weekly && CalendarDate.isValidDate(data.date) && data.days == setOf(CalendarDate.isoWeekday(data.date))
            val next = if (auto && CalendarDate.isValidDate(date)) setOf(CalendarDate.isoWeekday(date)) else data.days
            change(data.copy(date = date, days = next))
        }
        RecordCompactInput("开始", data.start, { change(data.copy(start = it)) }, "HH:mm",
            enabled, Modifier.weight(1f), "lesson-start")
        RecordCompactInput("结束", data.end, { change(data.copy(end = it)) }, "HH:mm",
            enabled, Modifier.weight(1f), "lesson-end")
    }
    RecordOptionChipRow(listOf(false to "仅一次", true to "每周重复"), data.weekly,
        { change(data.repeating(it)) }, enabled, "lesson-weekly")
    if (data.weekly) {
        RecordWeekdayGrid(data.days, palette.primary, palette.primarySoft, enabled, { day ->
            change(data.copy(days = if (day in data.days) data.days - day else data.days + day))
        }, "lesson-day")
        DateField("重复至（含当天）", data.until, "lesson-until", enabled) { change(data.copy(until = it)) }
    }
    RecordCompactInput("教室或备注", data.notes, { change(data.copy(notes = it)) },
        "如 实验楼 A301", enabled, inputTag = "lesson-notes")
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
private fun TimetablePreview(space: Workspace, enabled: Boolean, select: (List<FixedEventDraft>) -> Unit) {
    var input by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<TimetableRow>>(emptyList()) }
    var checked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var reading by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val picker = LocalTimetablePicker.current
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
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DesktopPillButton(if (reading) "读取中…" else "选择 CSV 文件", { preview(true) },
            Modifier.testTag("course-csv-file"), tone = DesktopPillTone.SOFT, enabled = enabled && !reading)
        if (rows.isNotEmpty()) {
            DesktopPillButton("重新选择", { rows = emptyList(); update(emptySet()) }, enabled = enabled && !reading)
            DesktopPillButton(if (checked.size == rows.size) "清空选择" else "全选", {
                update(if (checked.size == rows.size) emptySet() else rows.mapTo(mutableSetOf()) { it.recordId })
            }, enabled = enabled && !reading)
        }
    }
    failure?.let { Text(it, color = currentKaiXuPalette.liveAccent) }
    if (rows.isEmpty()) {
        FormCaption("也可粘贴 CSV 内容。使用带时区的日期，最多 500 条。")
        OutlinedTextField(input, { input = it; failure = null }, Modifier.fillMaxWidth().testTag("course-csv-text"),
            placeholder = { Text("recordId,title,startsAt,endsAt\n1,高等数学,2026-09-07T08:00:00+08:00,2026-09-07T09:40:00+08:00") },
            minLines = 4, maxLines = 7, enabled = enabled && !reading)
        DesktopPillButton("预览课次", { preview(false) }, Modifier.testTag("course-csv-preview"),
            enabled = enabled && !reading && input.isNotBlank())
    } else {
        Text("已选 ${checked.size} / ${rows.size} 节 · 同名课次默认选中，重复课次将跳过", style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 310.dp)) {
            items(rows, key = { it.recordId }) { row ->
                val active = row.recordId in checked
                Row(Modifier.fillMaxWidth().testTag("course-csv-row-${row.recordId}")
                    .clickable(enabled = enabled && !reading) {
                        update(if (active) checked - row.recordId else checked + row.recordId)
                    }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(active, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(row.draft.title)
                        FormCaption("${localMoment(row.draft.startsAt)}  —  ${localMoment(row.draft.endsAt)}")
                    }
                }
            }
        }
    }
}
