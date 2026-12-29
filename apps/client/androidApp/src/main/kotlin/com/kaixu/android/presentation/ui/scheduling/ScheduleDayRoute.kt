package com.kaixu.android.presentation.ui.scheduling

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.domain.model.scheduling.CalendarBlockKind
import com.kaixu.domain.model.scheduling.CalendarDaySlice
import com.kaixu.domain.model.scheduling.CalendarDeadlineItem
import com.kaixu.domain.model.scheduling.CalendarQuery
import com.kaixu.domain.model.scheduling.CalendarViewMode
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.app.di.AppGraph
import com.kaixu.domain.model.scheduling.CalendarEventBlock
import com.kaixu.domain.model.scheduling.WorkSessionDetail
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import kotlinx.coroutines.CancellationException
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

internal val ScheduleZone = ZoneId.of("Asia/Shanghai")
internal val ScheduleLocalZone = LocalZone.of("Asia/Shanghai")
private val WeekdayShortLabels = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

private sealed interface ScheduleDetail {
    data class SliceDetail(val slice: CalendarDaySlice) : ScheduleDetail
    data class DeadlineDetail(val deadline: CalendarDeadlineItem) : ScheduleDetail
}

/**
 * Android 日程页：
 * 与 Windows 端日程基准视图保持同源布局——顶部年月与图例 + 7 日周日期选择条（克莱因蓝选中圆章） + 左侧色条时段卡片。
 */
@Composable
fun ScheduleDayRoute(
    sources: LocalDataSources,
    graph: AppGraph,
    startFocus: ((String, String) -> Unit)?,
    headerActions: (@Composable RowScope.() -> Unit)? = null,
) {
    val fixedEventUseCases = graph.fixedEventUseCases
    var editing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<CalendarEventBlock?>(null) }
    val revision by fixedEventUseCases.revision.collectAsState()
    val syncRevision = sources.sync?.changes?.collectAsState()?.value
    val today = remember { LocalDate.now(ScheduleZone) }
    var selectedDate by remember { mutableStateOf(today) }
    var retry by remember { mutableIntStateOf(0) }
    var detail by remember { mutableStateOf<ScheduleDetail?>(null) }

    val weekMonday = remember(selectedDate) {
        selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    }

    val result by rememberRefreshResult(sources to selectedDate, retry, fixedEventUseCases, revision, syncRevision) {
        fixedEventUseCases.queryCalendar(
            query = CalendarQuery(
                mode = CalendarViewMode.DAY,
                anchorDate = selectedDate.toString(),
            ),
            zone = ScheduleLocalZone,
        ).days.single()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AndroidKaiXuColors.CanvasBg)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 顶部日历头部卡片（严格对齐 Windows 端 CalendarHeaderBar 布局与视觉元素）
        AndroidPanelCard(
            contentPadding = PaddingValues(horizontal = 15.dp, vertical = 13.dp),
            verticalSpacing = 10.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "${selectedDate.year}年${selectedDate.monthValue}月",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = AndroidKaiXuColors.Ink,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    headerActions?.invoke(this)
                    AndroidIconCircleButton(onClick = { selected = null; editing = true }, size = 32.dp,
                        modifier = Modifier.testTag("schedule-add").semantics { contentDescription = "新建个人日程" }) {
                        AndroidVectorGlyph(AndroidGlyphKind.PLUS, AndroidKaiXuColors.Primary)
                    }
                    AndroidPillButton(
                        text = "今天",
                        onClick = { selectedDate = LocalDate.now(ScheduleZone) },
                        tone = if (selectedDate == today) AndroidPillTone.SOFT else AndroidPillTone.SECONDARY,
                        minHeight = 30.dp,
                        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
                    )
                }
            }

            // 与 Windows 端一致的四类日程图例行
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ScheduleLegendItem(label = "固定", color = AndroidKaiXuColors.FixedAccent, isDiamond = false)
                ScheduleLegendItem(label = "共享", color = AndroidKaiXuColors.SharedAccent, isDiamond = false)
                ScheduleLegendItem(label = "个人时段", color = AndroidKaiXuColors.SessionAccent, isDiamond = false)
                ScheduleLegendItem(label = "截止", color = AndroidKaiXuColors.Muted, isDiamond = true)
            }

            AndroidHairlineDivider()

            // 与 Windows 端一致的 7 日横向周选择条 + 左右切周圆形按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AndroidIconCircleButton(
                    onClick = { selectedDate = selectedDate.minusWeeks(1) },
                    size = 28.dp,
                ) {
                    AndroidVectorGlyph(
                        kind = AndroidGlyphKind.CHEVRON_LEFT,
                        color = AndroidKaiXuColors.Muted,
                        modifier = Modifier.size(13.dp),
                    )
                }

                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    for (offset in 0..6) {
                        val day = weekMonday.plusDays(offset.toLong())
                        val isSelected = day == selectedDate
                        val isToday = day == today
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = { selectedDate = day },
                                )
                                .padding(vertical = 3.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = WeekdayShortLabels[offset],
                                fontSize = 11.sp,
                                fontWeight = if (isSelected || isToday) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isSelected || isToday) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Muted,
                            )
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(if (isSelected) AndroidKaiXuColors.Primary else Color.Transparent)
                                    .then(
                                        if (isToday && !isSelected) {
                                            Modifier.border(1.dp, AndroidKaiXuColors.PrimaryBorder, CircleShape)
                                        } else {
                                            Modifier
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "${day.dayOfMonth}",
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.SemiBold,
                                    color = when {
                                        isSelected -> Color.White
                                        isToday -> AndroidKaiXuColors.Primary
                                        else -> AndroidKaiXuColors.Ink
                                    },
                                )
                            }
                        }
                    }
                }

                AndroidIconCircleButton(
                    onClick = { selectedDate = selectedDate.plusWeeks(1) },
                    size = 28.dp,
                ) {
                    AndroidVectorGlyph(
                        kind = AndroidGlyphKind.CHEVRON_RIGHT,
                        color = AndroidKaiXuColors.Muted,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }

        // 日程流主白板（对齐 Windows 端平铺/时间块色卡视觉）
        AndroidPanelCard(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(15.dp),
            verticalSpacing = 10.dp,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${selectedDate.monthValue}月${selectedDate.dayOfMonth}日 · ${WeekdayShortLabels[selectedDate.dayOfWeek.value - 1]}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = AndroidKaiXuColors.Ink,
                )
                Text(
                    text = "当日安排",
                    fontSize = 11.5.sp,
                    color = AndroidKaiXuColors.Muted,
                )
            }
            AndroidHairlineDivider()

            val snapshot = result
            when {
                snapshot == null -> LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                    color = AndroidKaiXuColors.Primary,
                    trackColor = AndroidKaiXuColors.PrimarySoft,
                )
                snapshot.isFailure -> {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("读取日程失败。", color = AndroidKaiXuColors.LiveAccent, fontSize = 13.5.sp)
                        AndroidPillButton("重试", { retry++ }, tone = AndroidPillTone.PRIMARY)
                    }
                }
                else -> {
                    val day = snapshot.getOrThrow()
                    if (day.slices.isEmpty() && day.deadlines.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AndroidSectionIconBadge(
                                    kind = AndroidGlyphKind.CALENDAR,
                                    background = AndroidKaiXuColors.PillTrack,
                                    tint = AndroidKaiXuColors.Subtle,
                                    size = 42.dp,
                                    glyphSize = 18.dp,
                                )
                                Text(
                                    text = "这一天没有日程安排",
                                    color = AndroidKaiXuColors.Muted,
                                    fontSize = 13.5.sp,
                                    modifier = Modifier.testTag("android-schedule-empty"),
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(vertical = 2.dp),
                        ) {
                            if (day.slices.isNotEmpty()) {
                                item(key = "entries-label") {
                                    Text(
                                        text = "时段安排",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AndroidKaiXuColors.Muted,
                                    )
                                }
                                items(day.slices, key = { "entry-${it.sliceKey}" }) { slice ->
                                    val (tint, accent) = when (slice.block.kind) {
                                        CalendarBlockKind.FIXED_EVENT -> AndroidKaiXuColors.FixedTint to AndroidKaiXuColors.FixedAccent
                                        CalendarBlockKind.SHARED_EVENT -> AndroidKaiXuColors.SharedTint to AndroidKaiXuColors.SharedAccent
                                        CalendarBlockKind.WORK_SESSION -> AndroidKaiXuColors.SessionTint to AndroidKaiXuColors.SessionAccent
                                    }
                                    AndroidSubSurface(
                                        backgroundColor = tint,
                                        borderColor = accent.copy(alpha = .24f),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 11.dp),
                                        modifier = Modifier
                                            .clickable { detail = ScheduleDetail.SliceDetail(slice) }
                                            .testTag("android-schedule-entry-${slice.block.key}"),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            // 与 Windows 日历网格块完全一致的左侧竖向强调色条
                                            Box(
                                                modifier = Modifier
                                                    .width(3.5.dp)
                                                    .height(32.dp)
                                                    .clip(CircleShape)
                                                    .background(accent),
                                            )
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                Text(
                                                    text = slice.block.title,
                                                    fontSize = 14.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = AndroidKaiXuColors.Ink,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = sliceMarkers(slice),
                                                    fontSize = 11.5.sp,
                                                    color = AndroidKaiXuColors.Muted,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            AndroidStatusBadge(
                                                text = "${clockOf(slice.sliceStartMillis)}–${clockOf(slice.sliceEndMillis)}",
                                                backgroundColor = AndroidKaiXuColors.PanelBg,
                                                contentColor = accent,
                                                borderColor = accent.copy(alpha = .25f),
                                            )
                                        }
                                    }
                                }
                            }
                            if (day.deadlines.isNotEmpty()) {
                                item(key = "deadlines-label") {
                                    Text(
                                        text = "截止事项",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AndroidKaiXuColors.Muted,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                                items(day.deadlines, key = { "deadline-${it.key}" }) { deadline ->
                                    AndroidSubSurface(
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                        modifier = Modifier
                                            .clickable { detail = ScheduleDetail.DeadlineDetail(deadline) }
                                            .testTag("android-schedule-deadline-${deadline.taskId}"),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .rotate(45f)
                                                    .background(AndroidKaiXuColors.Primary),
                                            )
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                            ) {
                                                Text(
                                                    text = deadline.title,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = AndroidKaiXuColors.Ink,
                                                )
                                                Text(
                                                    text = deadlineLabel(deadline),
                                                    fontSize = 12.sp,
                                                    color = AndroidKaiXuColors.Primary,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (editing) TimeEditor(graph, selectedDate, block = selected, dismiss = { editing = false }) {
        editing = false
        selectedDate = it
        retry++
    }

    detail?.let { current ->
        AndroidModalDialog(
            title = when (current) {
                is ScheduleDetail.SliceDetail -> current.slice.block.title
                is ScheduleDetail.DeadlineDetail -> current.deadline.title
            },
            subtitle = when (current) {
                is ScheduleDetail.SliceDetail -> blockKindLabel(current.slice.block.kind)
                is ScheduleDetail.DeadlineDetail -> "截止事项详情"
            },
            onDismissRequest = { detail = null },
            actions = { AndroidPillButton("关闭", { detail = null }, tone = AndroidPillTone.PRIMARY) },
        ) {
            when (current) {
                is ScheduleDetail.SliceDetail -> {
                    val block = current.slice.block
                    val work = block.kind == CalendarBlockKind.WORK_SESSION
                    val sessionDetail by produceState<WorkSessionDetail?>(null, block.recordId, work, syncRevision) {
                        value = if (work) {
                            try {
                                graph.workSessionUseCases.getDetail(block.recordId)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            }
                        } else {
                            null
                        }
                    }
                    val linkedStages = remember(sessionDetail) {
                        sessionDetail?.resolvedMilestones
                            .orEmpty()
                            .map { it.stage }
                            .distinctBy { it.id }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AndroidSubSurface {
                            Text(
                                text = "${clockOf(current.slice.sliceStartMillis)} — ${clockOf(current.slice.sliceEndMillis)}",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = AndroidKaiXuColors.Ink,
                            )
                            block.workspaceName?.let {
                                Text("所属工作区：$it", fontSize = 12.5.sp, color = AndroidKaiXuColors.Muted)
                            }
                        }
                        if (block.workspaceArchived) {
                            Text("工作区已归档，安排只读", fontSize = 12.5.sp, color = AndroidKaiXuColors.Muted)
                        }
                        block.description?.takeIf { it.isNotBlank() }?.let {
                            Text(it, maxLines = 4, overflow = TextOverflow.Ellipsis, color = AndroidKaiXuColors.Muted)
                        }
                        AnimatedVisibility(
                            visible = linkedStages.isNotEmpty(),
                            enter = fadeIn(tween(150)) + expandVertically(tween(180)),
                            exit = fadeOut(tween(110)) + shrinkVertically(tween(130)),
                        ) {
                            ReadOnlyStagesSection(
                                stages = linkedStages,
                                title = "关联阶段与步骤",
                                readOnlyBadge = "只读",
                                showIndexBadge = false,
                                showProgressBar = false,
                                compact = true,
                                accentColor = AndroidKaiXuColors.SessionAccent,
                            )
                        }
                        val workspace by produceState<com.kaixu.domain.model.workspaces.Workspace?>(null, block, syncRevision) {
                            value = block.workspaceId?.let { sources.workspaces.findWorkspaceById(it) }
                        }
                        val personal = block.workspaceId == null || workspace?.visibility == "PERSONAL"
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (block.canEdit && !block.workspaceArchived && (work ||
                                (personal && block.kind == CalendarBlockKind.FIXED_EVENT))) {
                                AndroidPillButton(if (block.isRecurring) "调整本次时间" else "调整时间", {
                                    selected = block
                                    detail = null
                                    editing = true
                                })
                            }
                            val taskId = block.taskId
                            if (work && block.canEdit && taskId != null && startFocus != null &&
                                block.workSessionStatus == WorkSessionStatus.PLANNED) {
                                AndroidPillButton(
                                    "开始专注",
                                    { startFocus(taskId, block.recordId); detail = null },
                                    tone = AndroidPillTone.SOFT,
                                )
                            }
                        }
                        if (block.isRecurring) {
                            AndroidStatusBadge("每周重复课次", AndroidKaiXuColors.PrimarySoft, AndroidKaiXuColors.Primary)
                        }
                    }
                }
                is ScheduleDetail.DeadlineDetail -> {
                    AndroidSubSurface {
                        Text("截止时间：${deadlineLabel(current.deadline)}", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = AndroidKaiXuColors.Ink)
                        current.deadline.workspaceName?.let {
                            Text("所属工作区：$it", fontSize = 12.5.sp, color = AndroidKaiXuColors.Muted)
                        }
                    }
                    if (current.deadline.workspaceArchived) {
                        Text("工作区已归档", fontSize = 12.5.sp, color = AndroidKaiXuColors.Muted)
                    }
                    Text("截止要求不占用执行时间。", fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
                }
            }
        }
    }
}

@Composable
private fun ScheduleLegendItem(
    label: String,
    color: Color,
    isDiamond: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (isDiamond) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .rotate(45f)
                    .background(color),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(6.5.dp)
                    .clip(CircleShape)
                    .background(color),
            )
        }
        Text(text = label, fontSize = 11.5.sp, color = AndroidKaiXuColors.Muted)
    }
}

private fun blockKindLabel(kind: CalendarBlockKind): String = when (kind) {
    CalendarBlockKind.FIXED_EVENT -> "固定事件"
    CalendarBlockKind.SHARED_EVENT -> "共享事件"
    CalendarBlockKind.WORK_SESSION -> "个人时段"
}

internal fun sliceMarkers(slice: CalendarDaySlice): String = buildList {
    val block = slice.block
    add(blockKindLabel(block.kind))
    if (block.isRecurring) add("重复")
    formatSliceMilestoneMarker(block.milestoneSummary)?.let(::add)
    block.workspaceName?.let(::add)
    if (block.workspaceArchived) add("已归档")
}.joinToString(" · ")

private fun deadlineLabel(deadline: CalendarDeadlineItem): String = when (val value = deadline.deadline) {
    is TaskDeadline.DateOnly -> "${value.date} 当日截止"
    is TaskDeadline.ExactTime -> formatMoment(value.epochMillis)
    TaskDeadline.None -> "无截止"
}

private fun formatMoment(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ScheduleZone)
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))

private fun clockOf(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ScheduleZone).toLocalTime().toString().take(5)
