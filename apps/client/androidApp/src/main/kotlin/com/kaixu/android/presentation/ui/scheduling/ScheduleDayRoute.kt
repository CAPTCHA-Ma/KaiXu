package com.kaixu.android.presentation.ui.scheduling

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.entity.LOCAL_ACTOR_ID
import com.kaixu.data.repository.DefaultFixedEventRepository
import com.kaixu.domain.model.scheduling.CalendarBlockKind
import com.kaixu.domain.model.scheduling.CalendarDayColumn
import com.kaixu.domain.model.scheduling.CalendarDaySlice
import com.kaixu.domain.model.scheduling.CalendarDeadlineItem
import com.kaixu.domain.model.scheduling.CalendarQuery
import com.kaixu.domain.model.scheduling.CalendarViewMode
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException

private val ScheduleZone = ZoneId.of("Asia/Shanghai")
private val ScheduleLocalZone = LocalZone.of("Asia/Shanghai")
private val DayLabel = DateTimeFormatter.ofPattern("yyyy-MM-dd E", Locale.CHINA)

private sealed interface ScheduleDetail {
    data class SliceDetail(val slice: CalendarDaySlice) : ScheduleDetail
    data class DeadlineDetail(val deadline: CalendarDeadlineItem) : ScheduleDetail
}

private fun localAndroidFixedEventUseCases(sources: LocalDataSources): FixedEventUseCases = FixedEventUseCases(
    DefaultFixedEventRepository(
        source = sources.fixedEvents,
        workspaces = sources.workspaces,
        workSessions = sources.workSessions,
        tasks = sources.tasks,
        ownerUserId = LOCAL_ACTOR_ID,
        transaction = sources.transaction,
    ),
    defaultZone = ScheduleLocalZone,
)

/** Android 只读日程：按日期聚合本人固定事件、工作时段和可访问共享事件，无写入入口。 */
@Composable
fun ScheduleDayRoute(
    sources: LocalDataSources,
    onBack: () -> Unit,
    fixedEventUseCases: FixedEventUseCases? = null,
) {
    val activeUseCases = fixedEventUseCases ?: remember(sources) { localAndroidFixedEventUseCases(sources) }
    val revision by activeUseCases.revision.collectAsState()
    var selectedDate by remember { mutableStateOf(LocalDate.now(ScheduleZone)) }
    var retry by remember { mutableIntStateOf(0) }
    var detail by remember { mutableStateOf<ScheduleDetail?>(null) }
    val result by produceState<Result<CalendarDayColumn>?>(null, selectedDate, retry, sources, activeUseCases, revision) {
        value = null
        value = try {
            val snapshot = activeUseCases.queryCalendar(
                query = CalendarQuery(
                    mode = CalendarViewMode.DAY,
                    anchorDate = selectedDate.toString(),
                ),
                zone = ScheduleLocalZone,
            )
            Result.success(snapshot.days.single())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AndroidKaiXuColors.CanvasBg)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AndroidPanelCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("日程", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
                    Text("只读查看，事件在桌面端维护", fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
                }
                AndroidPillButton("返回任务", onBack, tone = AndroidPillTone.SECONDARY, minHeight = 36.dp)
            }
            AndroidHairlineDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(DayLabel.format(selectedDate), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = AndroidKaiXuColors.Ink)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AndroidPillButton("前一天", { selectedDate = selectedDate.minusDays(1) }, tone = AndroidPillTone.SECONDARY, minHeight = 34.dp)
                    AndroidPillButton("今天", { selectedDate = LocalDate.now(ScheduleZone) }, tone = AndroidPillTone.SOFT, minHeight = 34.dp)
                    AndroidPillButton("后一天", { selectedDate = selectedDate.plusDays(1) }, tone = AndroidPillTone.SECONDARY, minHeight = 34.dp)
                }
            }
        }

        AndroidPanelCard(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val snapshot = result
            when {
                snapshot == null -> LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = AndroidKaiXuColors.Primary,
                    trackColor = AndroidKaiXuColors.PrimarySoft,
                )
                snapshot.isFailure -> {
                    Text("读取日程失败。", color = AndroidKaiXuColors.LiveAccent, fontSize = 13.5.sp)
                    AndroidPillButton("重试", { retry++ }, tone = AndroidPillTone.PRIMARY)
                }
                else -> {
                    val day = snapshot.getOrThrow()
                    if (day.slices.isEmpty() && day.deadlines.isEmpty()) {
                        Text(
                            "这一天没有安排。",
                            color = AndroidKaiXuColors.Muted,
                            fontSize = 13.5.sp,
                            modifier = Modifier.testTag("android-schedule-empty"),
                        )
                    } else {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (day.slices.isNotEmpty()) {
                                item(key = "entries-label") {
                                    Text("执行时间", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Muted)
                                }
                                items(day.slices, key = { "entry-${it.sliceKey}" }) { slice ->
                                    val (tint, accent) = when (slice.block.kind) {
                                        CalendarBlockKind.FIXED_EVENT -> AndroidKaiXuColors.FixedTint to AndroidKaiXuColors.FixedAccent
                                        CalendarBlockKind.SHARED_EVENT -> AndroidKaiXuColors.SharedTint to AndroidKaiXuColors.SharedAccent
                                        CalendarBlockKind.WORK_SESSION -> AndroidKaiXuColors.SessionTint to AndroidKaiXuColors.SessionAccent
                                    }
                                    AndroidSubSurface(
                                        backgroundColor = tint,
                                        borderColor = accent.copy(alpha = .28f),
                                        modifier = Modifier
                                            .clickable { detail = ScheduleDetail.SliceDetail(slice) }
                                            .testTag("android-schedule-entry-${slice.block.key}"),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                slice.block.title,
                                                fontSize = 14.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = AndroidKaiXuColors.Ink,
                                                modifier = Modifier.weight(1f),
                                            )
                                            AndroidStatusBadge(
                                                "${clockOf(slice.sliceStartMillis)}–${clockOf(slice.sliceEndMillis)}",
                                                AndroidKaiXuColors.PanelBg,
                                                accent,
                                            )
                                        }
                                        Text(sliceMarkers(slice), fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
                                    }
                                }
                            }
                            if (day.deadlines.isNotEmpty()) {
                                item(key = "deadlines-label") {
                                    Text("截止要求", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Muted)
                                }
                                items(day.deadlines, key = { "deadline-${it.key}" }) { deadline ->
                                    AndroidSubSurface(
                                        modifier = Modifier
                                            .clickable { detail = ScheduleDetail.DeadlineDetail(deadline) }
                                            .testTag("android-schedule-deadline-${deadline.taskId}"),
                                    ) {
                                        Text(deadline.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AndroidKaiXuColors.Ink)
                                        Text(deadlineLabel(deadline), fontSize = 12.sp, color = AndroidKaiXuColors.Primary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    detail?.let { current ->
        AndroidModalDialog(
            title = when (current) {
                is ScheduleDetail.SliceDetail -> current.slice.block.title
                is ScheduleDetail.DeadlineDetail -> "截止要求 · ${current.deadline.title}"
            },
            onDismissRequest = { detail = null },
            actions = { AndroidPillButton("关闭", { detail = null }, tone = AndroidPillTone.PRIMARY) },
        ) {
            when (current) {
                is ScheduleDetail.SliceDetail -> {
                    val block = current.slice.block
                    Text("类型：${blockKindLabel(block.kind)}", fontSize = 13.sp, color = AndroidKaiXuColors.Ink)
                    Text("执行时间：${clockOf(current.slice.sliceStartMillis)} — ${clockOf(current.slice.sliceEndMillis)}", fontSize = 13.sp, color = AndroidKaiXuColors.Ink)
                    block.workspaceName?.let { Text("所属工作区：$it", fontSize = 13.sp, color = AndroidKaiXuColors.Muted) }
                    if (block.workspaceArchived) Text("工作区已归档，安排只读", fontSize = 12.5.sp, color = AndroidKaiXuColors.Muted)
                    if (block.isRecurring) Text("重复课次", fontSize = 12.5.sp, color = AndroidKaiXuColors.Primary)
                }
                is ScheduleDetail.DeadlineDetail -> {
                    Text("截止要求：${deadlineLabel(current.deadline)}", fontSize = 13.sp, color = AndroidKaiXuColors.Ink)
                    current.deadline.workspaceName?.let { Text("所属工作区：$it", fontSize = 13.sp, color = AndroidKaiXuColors.Muted) }
                    if (current.deadline.workspaceArchived) Text("工作区已归档", fontSize = 12.5.sp, color = AndroidKaiXuColors.Muted)
                    Text("截止要求不占用执行时间。", fontSize = 12.5.sp, color = AndroidKaiXuColors.Muted)
                }
            }
        }
    }
}

private fun blockKindLabel(kind: CalendarBlockKind): String = when (kind) {
    CalendarBlockKind.FIXED_EVENT -> "固定事件"
    CalendarBlockKind.SHARED_EVENT -> "共享事件"
    CalendarBlockKind.WORK_SESSION -> "我的工作时段（仅我）"
}

private fun sliceMarkers(slice: CalendarDaySlice): String = buildList {
    val block = slice.block
    add(blockKindLabel(block.kind))
    if (block.isRecurring) add("重复")
    block.workspaceName?.let(::add)
    if (block.workspaceArchived) add("已归档")
}.joinToString(" · ")

private fun deadlineLabel(deadline: CalendarDeadlineItem): String = when (val value = deadline.deadline) {
    is TaskDeadline.DateOnly -> "${value.date}（仅日期）"
    is TaskDeadline.ExactTime -> "${formatMoment(value.epochMillis)}（具体时间）"
    TaskDeadline.None -> "无截止"
}

private fun formatMoment(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ScheduleZone)
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

private fun clockOf(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ScheduleZone).toLocalTime().toString().take(5)
