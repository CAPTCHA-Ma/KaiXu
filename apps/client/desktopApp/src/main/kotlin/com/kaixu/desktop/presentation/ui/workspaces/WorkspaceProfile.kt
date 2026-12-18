package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.domain.model.scheduling.ScheduleOccurrence
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceKind
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class WorkspaceTools(
    val actorId: String,
    val events: FixedEventUseCases,
    val openRecord: (LocalRecordTarget) -> Unit,
    val allowImport: Boolean = true,
    val groupBinding: (@Composable (Workspace) -> Unit)? = null,
    val onSaved: (String) -> Unit,
)

private fun Workspace.facts(): List<Pair<String, String>> = with(details) {
    buildList {
        if (kind == WorkspaceKind.COURSE) {
            code?.let { add("课程编号" to it) }
            teacher?.let { add("任课教师" to it) }
            credits?.let { add("学分" to it) }
            assessment?.let { add("考核方式" to assessmentOptions.toMap().getValue(it)) }
            term?.let { add("学期" to it) }
            classroom?.let { add("上课地点" to it) }
        } else {
            phase?.let { add("项目阶段" to phaseOptions.toMap().getValue(it)) }
            lead?.let { add("负责人" to it) }
            start?.let { add("开始日期" to it) }
            deadline?.let { add("目标日期" to it) }
            deliverable?.let { add("交付成果" to it) }
        }
    }
}

internal fun Workspace.cardSummary(): String = with(details) {
    fun line(vararg parts: String?) = parts.filterNotNull().joinToString(" · ").ifBlank { null }
    val lines = if (kind == WorkspaceKind.COURSE) {
        listOfNotNull(
            line(code, teacher, credits?.let { "$it 学分" }),
            line(term, assessment?.let { assessmentOptions.toMap()[it] }),
            classroom,
        )
    } else {
        listOfNotNull(
            line(phase?.let { phaseOptions.toMap()[it] }, lead),
            deadline?.let { "目标日期  $it" } ?: start?.let { "开始日期  $it" },
            deliverable,
        )
    }
    lines.joinToString("\n").ifBlank { description.orEmpty() }
}

/**
 * 右栏工作区档案信息与课程排课栏：
 * - 移除嵌套阴影卡片、重复的「编辑信息」按钮与说教式空态废话；
 * - 无档案属性且非课程时彻底静默隐藏；
 * - 课程排课入口统一派发至右栏原地子视图（添加上课时间）与全画布页面（导入课表）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceProfile(
    space: Workspace,
    tools: WorkspaceTools?,
    savedNotice: String?,
    onOpenAddCourseMeeting: () -> Unit,
    onOpenImportTimetable: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val course = space.kind == WorkspaceKind.COURSE
    val editable = space.status == WorkspaceStatus.ACTIVE && space.allowedActions?.contains("UPDATE") != false
    val fields = remember(space) { space.facts() }
    val showCourseCalendar = course && tools != null

    val binding = tools?.groupBinding?.takeIf { space.status == WorkspaceStatus.ACTIVE }
    if (fields.isEmpty() && !showCourseCalendar && !course && binding == null) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("workspace-profile"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        WorkspaceSectionHeader(
            title = if (course) "课程档案" else "项目档案",
        )
        binding?.invoke(space)

        if (fields.isNotEmpty()) {
            DesktopSubSurface(Modifier.fillMaxWidth()) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 13.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    fields.forEach { (label, value) ->
                        Column(
                            modifier = Modifier.widthIn(min = 84.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = label,
                                style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                color = palette.muted,
                            )
                            Text(
                                text = value,
                                style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                                color = palette.ink,
                            )
                        }
                    }
                }
            }
        }

        if (showCourseCalendar && tools != null) {
            CourseCalendarSection(
                space = space,
                tools = tools,
                editable = editable && space.ownerUserId == tools.actorId,
                savedNotice = savedNotice,
                onOpenAddCourseMeeting = onOpenAddCourseMeeting,
                onOpenImportTimetable = onOpenImportTimetable,
            )
        }

        DesktopHairlineDivider()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CourseCalendarSection(
    space: Workspace,
    tools: WorkspaceTools,
    editable: Boolean,
    savedNotice: String?,
    onOpenAddCourseMeeting: () -> Unit,
    onOpenImportTimetable: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val revision by tools.events.revision.collectAsState()
    var retry by remember { mutableIntStateOf(0) }
    val upcoming by produceState<Result<List<ScheduleOccurrence>>?>(null, tools.events, revision, retry) {
        value = try {
            val now = System.currentTimeMillis()
            Result.success(
                withContext(Dispatchers.Default) {
                    tools.events.workspaceOccurrences(space.id, now, now + 366L * 86_400_000, RecordZone)
                        .sortedBy { it.startsAt }
                        .take(3)
                },
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    val items = upcoming?.getOrNull().orEmpty()
    val next = items.firstOrNull()
    val days = next?.repeatWeekdays?.sorted()?.joinToString("、") { RecordTimeFormatter.weekdayShortChar(it) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!days.isNullOrEmpty()) {
            FormCaption("每周$days · 至 ${next.repeatUntil}")
        }

        when {
            upcoming?.isFailure == true -> {
                DesktopPillButton(
                    text = "课表读取失败 · 重试",
                    tone = DesktopPillTone.GHOST,
                    padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    onClick = { retry++ },
                )
            }
            items.isNotEmpty() -> {
                var expanded by remember { mutableStateOf(false) }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    for (event in items.take(if (expanded) 3 else 1)) {
                        val start = localMoment(event.startsAt)
                        val date = start.take(10)
                        val end = localMoment(event.endsAt)
                        val range = "${start.drop(11)}–${if (end.startsWith(date)) end.drop(11) else end}"
                        val suffix = if (event.title == space.name) "" else " · ${event.title}"
                        val label = "$date ${RecordTimeFormatter.weekdayLabel(date)} $range$suffix"
                        DesktopPillButton(
                            text = label,
                            onClick = {
                                tools.openRecord(
                                    LocalRecordTarget(
                                        RecordKind.EVENT,
                                        event.seriesId ?: event.eventId,
                                        event.originalDate,
                                    ),
                                )
                            },
                            modifier = Modifier.testTag("course-event-${event.key}"),
                            tone = DesktopPillTone.SOFT,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp),
                        )
                    }
                    if (items.size > 1) {
                        DesktopPillButton(
                            text = if (expanded) "收起" else "近 ${items.size} 次",
                            onClick = { expanded = !expanded },
                            tone = DesktopPillTone.GHOST,
                            padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }

        if (editable) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (tools.allowImport) DesktopPillButton(
                    text = "导入课表",
                    onClick = onOpenImportTimetable,
                    modifier = Modifier.testTag("course-import"),
                    tone = DesktopPillTone.SECONDARY,
                    padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp),
                )
                DesktopPillButton(
                    text = "添加上课时间",
                    onClick = onOpenAddCourseMeeting,
                    modifier = Modifier.testTag("course-add"),
                    tone = DesktopPillTone.SOFT,
                    padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp),
                    leading = {
                        WorkspaceVectorIcon(
                            kind = WorkspaceIconKind.PLUS,
                            color = palette.primary,
                            modifier = Modifier.size(11.dp),
                        )
                    },
                )
            }
        }

        savedNotice?.let { message ->
            Text(
                text = message,
                color = palette.primaryDeep,
                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                modifier = Modifier.testTag("course-saved"),
            )
        }
    }
}
