package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.core.platform.CalendarDate
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSoftInput
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.home.MiniMonthCalendar
import com.kaixu.desktop.presentation.ui.records.RecordCompactInput
import com.kaixu.desktop.presentation.ui.records.RecordOptionChipRow
import com.kaixu.domain.model.workspaces.Assessment
import com.kaixu.domain.model.workspaces.ProjectPhase
import com.kaixu.domain.model.workspaces.WorkspaceDetails
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.time.LocalDate
import java.time.YearMonth

@Composable
internal fun FormCaption(label: String, modifier: Modifier = Modifier) {
    Text(
        text = label,
        color = currentKaiXuPalette.muted,
        style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
        modifier = modifier,
    )
}

/**
 * 页内展开式日期输入与迷你月历选择器：
 * 彻底移除浮层 DatePickerDialog，与整站白瓷卡片及首页迷你月历视觉一致。
 */
@Composable
internal fun DateField(
    label: String,
    value: String,
    tag: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    weekStartOnly: Boolean = false,
    onChange: (String) -> Unit,
) {
    val today = remember { workspaceToday() }
    var open by remember { mutableStateOf(false) }
    val initialMonth = remember(value, open) {
        value.takeIf(CalendarDate::isValidDate)?.let { YearMonth.from(LocalDate.parse(it)) }
            ?: YearMonth.from(today)
    }
    var displayedYear by remember(open) { mutableIntStateOf(initialMonth.year) }
    var displayedMonth by remember(open) { mutableIntStateOf(initialMonth.monthValue) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DesktopSoftInput(
                label = label,
                value = value,
                onValueChange = onChange,
                placeholder = "YYYY-MM-DD",
                enabled = enabled,
                modifier = Modifier.weight(1f),
                inputTag = tag,
            )
            DesktopPillButton(
                text = "选日期",
                onClick = { open = !open },
                modifier = Modifier.testTag("$tag-picker"),
                tone = if (open) DesktopPillTone.PRIMARY else DesktopPillTone.SOFT,
                enabled = enabled,
                padding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            )
        }

        AnimatedVisibility(
            visible = open && enabled,
            enter = fadeIn(tween(140)) + expandVertically(tween(160)),
            exit = fadeOut(tween(110)) + shrinkVertically(tween(130)),
        ) {
            DesktopSubSurface(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MiniMonthCalendar(
                        year = displayedYear,
                        month = displayedMonth,
                        selectedDate = value.takeIf(CalendarDate::isValidDate),
                        today = today.toString(),
                        onPrevMonth = {
                            val ym = YearMonth.of(displayedYear, displayedMonth).minusMonths(1)
                            displayedYear = ym.year
                            displayedMonth = ym.monthValue
                        },
                        onNextMonth = {
                            val ym = YearMonth.of(displayedYear, displayedMonth).plusMonths(1)
                            displayedYear = ym.year
                            displayedMonth = ym.monthValue
                        },
                        tagPrefix = tag,
                        onSelectDate = { iso ->
                            onChange(iso)
                            open = false
                        },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DesktopPillButton(
                            text = if (weekStartOnly) "本周一" else "今天",
                            tone = DesktopPillTone.SOFT,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            onClick = {
                                onChange((if (weekStartOnly) today.with(java.time.DayOfWeek.MONDAY) else today).toString())
                                open = false
                            },
                        )
                        DesktopPillButton(
                            text = "返回",
                            tone = DesktopPillTone.GHOST,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            onClick = { open = false },
                        )
                    }
                }
            }
        }
    }
}

internal val assessmentOptions = listOf(
    null to "未设置",
    Assessment.EXAM to "考试",
    Assessment.COURSEWORK to "考查",
    Assessment.OTHER to "其他",
)

internal val phaseOptions = listOf(
    null to "未设置",
    ProjectPhase.PLANNING to "规划",
    ProjectPhase.DEVELOPING to "实施",
    ProjectPhase.REVIEW to "验收",
    ProjectPhase.DELIVERED to "已交付",
)

@Composable
internal fun WorkspaceFields(
    kind: WorkspaceKind,
    data: WorkspaceDetails,
    enabled: Boolean,
    change: (WorkspaceDetails) -> Unit,
) {
    if (kind == WorkspaceKind.COURSE) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RecordCompactInput(
                label = "课程编号",
                value = data.code.orEmpty(),
                onValueChange = { change(data.copy(code = it)) },
                placeholder = "如 CS310",
                enabled = enabled,
                modifier = Modifier.weight(1f),
                inputTag = "course-code",
            )
            RecordCompactInput(
                label = "任课教师",
                value = data.teacher.orEmpty(),
                onValueChange = { change(data.copy(teacher = it)) },
                placeholder = "姓名",
                enabled = enabled,
                modifier = Modifier.weight(1f),
                inputTag = "course-teacher",
            )
            RecordCompactInput(
                label = "学分",
                value = data.credits.orEmpty(),
                onValueChange = { change(data.copy(credits = it)) },
                placeholder = "如 3.5",
                enabled = enabled,
                modifier = Modifier.weight(.55f),
                inputTag = "course-credits",
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RecordCompactInput(
                label = "学期",
                value = data.term.orEmpty(),
                onValueChange = { change(data.copy(term = it)) },
                placeholder = "如 2026 秋季",
                enabled = enabled,
                modifier = Modifier.weight(1f),
                inputTag = "course-term",
            )
            RecordCompactInput(
                label = "上课地点",
                value = data.classroom.orEmpty(),
                onValueChange = { change(data.copy(classroom = it)) },
                placeholder = "教学楼、教室或线上",
                enabled = enabled,
                modifier = Modifier.weight(1f),
                inputTag = "course-classroom",
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FormCaption("考核方式")
            RecordOptionChipRow(
                options = assessmentOptions,
                selected = data.assessment,
                onSelect = { change(data.copy(assessment = it)) },
                enabled = enabled,
                tagPrefix = "assessment",
            )
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RecordCompactInput(
                label = "负责人",
                value = data.lead.orEmpty(),
                onValueChange = { change(data.copy(lead = it)) },
                placeholder = "姓名",
                enabled = enabled,
                modifier = Modifier.weight(.7f),
                inputTag = "project-lead",
            )
            RecordCompactInput(
                label = "交付成果",
                value = data.deliverable.orEmpty(),
                onValueChange = { change(data.copy(deliverable = it)) },
                placeholder = "如可交互原型、答辩材料",
                enabled = enabled,
                modifier = Modifier.weight(1.3f),
                inputTag = "project-deliverable",
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DateField(
                label = "开始日期",
                value = data.start.orEmpty(),
                tag = "project-start",
                enabled = enabled,
                modifier = Modifier.weight(1f),
            ) {
                change(data.copy(start = it))
            }
            DateField(
                label = "目标日期",
                value = data.deadline.orEmpty(),
                tag = "project-deadline",
                enabled = enabled,
                modifier = Modifier.weight(1f),
            ) {
                change(data.copy(deadline = it))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FormCaption("当前阶段")
            RecordOptionChipRow(
                options = phaseOptions,
                selected = data.phase,
                onSelect = { change(data.copy(phase = it)) },
                enabled = enabled,
                tagPrefix = "phase",
            )
        }
    }
}
