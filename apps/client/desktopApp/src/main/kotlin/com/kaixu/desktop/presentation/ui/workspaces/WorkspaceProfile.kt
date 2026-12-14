package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.domain.model.scheduling.ScheduleOccurrence
import com.kaixu.domain.model.workspaces.*
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.tasks.TaskUseCases
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class WorkspaceTools(
    val actorId: String,
    val tasks: TaskUseCases,
    val events: FixedEventUseCases,
    val openRecord: (LocalRecordTarget) -> Unit,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkspaceProfile(
    space: Workspace, tools: WorkspaceTools?, linkedCourse: Workspace?,
    onOpenCourse: (String) -> Unit, onEdit: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val course = space.kind == WorkspaceKind.COURSE
    val editable = space.status == WorkspaceStatus.ACTIVE && space.allowedActions?.contains("UPDATE") != false
    val fields = space.facts()
    DesktopPanelSurface(Modifier.fillMaxWidth().testTag("workspace-profile"), fillMaxSize = false) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (course) "课程信息" else "项目信息", style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (editable) DesktopPillButton("编辑信息", onEdit, tone = DesktopPillTone.GHOST)
            }
            if (fields.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp), maxItemsInEachRow = 6) {
                    fields.forEach { (label, value) ->
                        Column(Modifier.widthIn(min = 94.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            FormCaption(label)
                            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            } else if (editable && tools != null && space.description.isNullOrBlank()) {
                Text(if (course) "可补充教师、学分、上课地点和考核方式。" else "可补充负责人、交付成果和目标日期。",
                    color = palette.muted, style = MaterialTheme.typography.bodySmall)
            }
            space.description?.takeIf { it.isNotBlank() }?.let { description ->
                Text(description, color = palette.muted, style = MaterialTheme.typography.bodyMedium)
            }
            if (course && tools != null) {
                DesktopHairlineDivider()
                CourseCalendar(space, tools, editable && space.ownerUserId == tools.actorId)
            } else if (!course) {
                if (linkedCourse != null) {
                    val suffix = if (linkedCourse.status == WorkspaceStatus.ARCHIVED) "（已归档）" else ""
                    DesktopPillButton("关联课程  ${linkedCourse.name}$suffix", { onOpenCourse(linkedCourse.id) },
                        tone = DesktopPillTone.SOFT)
                } else if (space.linkedCourseId != null) Text("关联课程暂不可读取，请重试加载。")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CourseCalendar(space: Workspace, tools: WorkspaceTools, editable: Boolean) {
    val revision by tools.events.revision.collectAsState()
    var retry by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(notice) { if (notice != null) { kotlinx.coroutines.delay(5000); notice = null } }
    val upcoming by produceState<Result<List<ScheduleOccurrence>>?>(null, tools.events, revision, retry) {
        value = try {
            val now = System.currentTimeMillis()
            Result.success(withContext(Dispatchers.Default) {
                tools.events.workspaceOccurrences(space.id, now, now + 366L * 86_400_000, RecordZone)
                    .sortedBy { it.startsAt }.take(3)
            })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val next = upcoming?.getOrNull()?.firstOrNull()
            val days = next?.repeatWeekdays?.sorted()?.joinToString("、") { RecordTimeFormatter.weekdayShortChar(it) }
            FormCaption(if (days.isNullOrEmpty()) "近期课程日程" else "每周$days  ·  至 ${next?.repeatUntil}")
            when {
                upcoming == null -> Text("正在读取日历…")
                upcoming?.isFailure == true -> DesktopPillButton("读取失败，重试", { retry++ })
                upcoming?.getOrNull().isNullOrEmpty() -> Text("未来一年暂无安排", style = MaterialTheme.typography.bodyMedium)
                else -> {
                    var expanded by remember { mutableStateOf(false) }
                    val items = upcoming?.getOrNull().orEmpty()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (event in items.take(if (expanded) 3 else 1)) {
                            val start = localMoment(event.startsAt)
                            val date = start.take(10)
                            val end = localMoment(event.endsAt)
                            val range = "${start.drop(11)}–${if (end.startsWith(date)) end.drop(11) else end}"
                            val suffix = if (event.title == space.name) "" else "  ·  ${event.title}"
                            val label = "$date ${RecordTimeFormatter.weekdayLabel(date)}  $range$suffix"
                            DesktopPillButton(label, {
                                tools.openRecord(LocalRecordTarget(
                                    RecordKind.EVENT, event.seriesId ?: event.eventId, event.originalDate,
                                ))
                            }, Modifier.testTag("course-event-${event.key}"), tone = DesktopPillTone.SOFT)
                        }
                        if (items.size > 1) DesktopPillButton(if (expanded) "收起" else "查看最近 ${items.size} 次",
                            { expanded = !expanded }, tone = DesktopPillTone.GHOST)
                    }
                }
            }
        }
        if (editable) {
            DesktopPillButton("导入课表", { importing = true }, Modifier.testTag("course-import"))
            DesktopPillButton("添加上课时间", { editing = true }, Modifier.testTag("course-add"),
                tone = DesktopPillTone.SOFT)
        }
    }
    notice?.let { message ->
        Text(message, color = currentKaiXuPalette.primaryDeep, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("course-saved"))
    }
    if (editing || importing) {
        CourseMeetingDialog(space, tools, importing) { result ->
            editing = false
            importing = false
            notice = result
            if (result != null) {
                retry++
                tools.onSaved(space.id)
            }
        }
    }
}
