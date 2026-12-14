package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kaixu.core.platform.CalendarDate
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordCompactInput
import com.kaixu.desktop.presentation.ui.records.RecordOptionChipRow
import com.kaixu.domain.model.workspaces.*
import java.time.LocalDate

/** 内容独立滚动，缩放或窗口较矮时仍能取消、保存和看到错误。 */
@Composable
internal fun WorkspaceForm(
    title: String,
    hint: String,
    busy: Boolean,
    error: String?,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    action: String = "保存",
    saveEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = currentKaiXuPalette
    Dialog(onDismissRequest = { if (!busy) onCancel() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.padding(20.dp).widthIn(max = 584.dp).fillMaxWidth().heightIn(max = 700.dp)
                .testTag("workspace-form"),
            shape = RoundedCornerShape(20.dp), shadowElevation = 12.dp,
        ) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 20.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(5.dp))
                Text(hint, style = MaterialTheme.typography.bodySmall, color = palette.muted,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(16.dp))
                Column(
                    Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp), content = content,
                )
                Spacer(Modifier.height(16.dp))
                DesktopHairlineDivider()
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        if (error != null) Text(error, color = palette.liveAccent, style = MaterialTheme.typography.bodySmall)
                    }
                    DesktopPillButton("取消", onCancel, enabled = !busy, tone = DesktopPillTone.GHOST)
                    DesktopPillButton(if (busy) "保存中…" else action, onSave,
                        Modifier.testTag("workspace-form-save"), tone = DesktopPillTone.PRIMARY, enabled = !busy && saveEnabled)
                }
            }
        }
    }
}

@Composable
internal fun FormCaption(label: String) {
    Text(label, color = currentKaiXuPalette.muted, style = MaterialTheme.typography.labelMedium)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateField(
    label: String, value: String, tag: String, enabled: Boolean, modifier: Modifier = Modifier,
    onChange: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(modifier, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        RecordCompactInput(label, value, onChange, "YYYY-MM-DD", enabled, Modifier.weight(1f), tag)
        DesktopPillButton("选日期", { open = true }, Modifier.testTag("$tag-picker"),
            tone = DesktopPillTone.SOFT, enabled = enabled, padding = PaddingValues(horizontal = 9.dp, vertical = 8.dp))
    }
    if (open) {
        // Material 日期选择器以 UTC 零时表示自然日，与上海时区的事件时间分开处理。
        val selected = value.takeIf(CalendarDate::isValidDate)?.let { LocalDate.parse(it).toEpochDay() * 86_400_000L }
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = selected,
            initialDisplayedMonthMillis = selected ?: workspaceToday().toEpochDay() * 86_400_000L,
            yearRange = 1..9999,
        )
        DatePickerDialog(onDismissRequest = { open = false }, confirmButton = {
            TextButton(onClick = {
                picker.selectedDateMillis?.let { onChange(LocalDate.ofEpochDay(it / 86_400_000L).toString()) }
                open = false
            }, enabled = picker.selectedDateMillis != null) { Text("确定") }
        }, dismissButton = { TextButton(onClick = { open = false }) { Text("返回") } }) {
            DatePicker(picker, title = null, headline = null, showModeToggle = false)
        }
    }
}

internal val assessmentOptions = listOf(null to "未设置", Assessment.EXAM to "考试",
    Assessment.COURSEWORK to "考查", Assessment.OTHER to "其他")
internal val phaseOptions = listOf(null to "未设置", ProjectPhase.PLANNING to "规划",
    ProjectPhase.DEVELOPING to "实施", ProjectPhase.REVIEW to "验收", ProjectPhase.DELIVERED to "已交付")

@Composable
internal fun WorkspaceFields(kind: WorkspaceKind, data: WorkspaceDetails, enabled: Boolean, change: (WorkspaceDetails) -> Unit) {
    if (kind == WorkspaceKind.COURSE) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RecordCompactInput("课程编号", data.code.orEmpty(), { change(data.copy(code = it)) },
                "如 CS310", enabled, Modifier.weight(1f), "course-code")
            RecordCompactInput("任课教师", data.teacher.orEmpty(), { change(data.copy(teacher = it)) },
                "姓名", enabled, Modifier.weight(1f), "course-teacher")
            RecordCompactInput("学分", data.credits.orEmpty(), { change(data.copy(credits = it)) },
                "如 3.5", enabled, Modifier.weight(.55f), "course-credits")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RecordCompactInput("学期", data.term.orEmpty(), { change(data.copy(term = it)) },
                "如 2026 秋季", enabled, Modifier.weight(1f), "course-term")
            RecordCompactInput("上课地点", data.classroom.orEmpty(), { change(data.copy(classroom = it)) },
                "教学楼、教室或线上", enabled, Modifier.weight(1f), "course-classroom")
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FormCaption("考核方式")
            RecordOptionChipRow(assessmentOptions, data.assessment, { change(data.copy(assessment = it)) }, enabled, "assessment")
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RecordCompactInput("负责人", data.lead.orEmpty(), { change(data.copy(lead = it)) },
                "姓名", enabled, Modifier.weight(.7f), "project-lead")
            RecordCompactInput("交付成果", data.deliverable.orEmpty(), { change(data.copy(deliverable = it)) },
                "如可交互原型、答辩材料", enabled, Modifier.weight(1.3f), "project-deliverable")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DateField("开始日期", data.start.orEmpty(), "project-start", enabled, Modifier.weight(1f)) {
                change(data.copy(start = it))
            }
            DateField("目标日期", data.deadline.orEmpty(), "project-deadline", enabled, Modifier.weight(1f)) {
                change(data.copy(deadline = it))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FormCaption("当前阶段")
            RecordOptionChipRow(phaseOptions, data.phase, { change(data.copy(phase = it)) }, enabled, "phase")
        }
    }
}
