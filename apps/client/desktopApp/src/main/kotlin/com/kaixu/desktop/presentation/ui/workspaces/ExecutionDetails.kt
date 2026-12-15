package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.LocalRecordTarget
import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.desktop.presentation.ui.records.RecordMenuIconKind
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
import com.kaixu.desktop.presentation.ui.scheduling.CalendarCloseGlyph
import com.kaixu.desktop.presentation.ui.scheduling.SessionRequest
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.usecase.workspaces.TaskPlan
import com.kaixu.domain.usecase.workspaces.WorkspaceExecution
import com.kaixu.domain.usecase.workspaces.WorkspaceOverview

@Composable
internal fun ExecutionDetails(
    workspaceName: String,
    overview: WorkspaceOverview,
    page: ExecutionPage,
    editable: Boolean,
    onPage: (ExecutionPage) -> Unit,
    onPlan: (String) -> Unit,
    onManage: (SessionRequest) -> Unit,
    onOpen: (LocalRecordTarget) -> Unit,
    onClose: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val pages = rememberSaveableStateHolder()
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 896.dp).fillMaxWidth().testTag("execution-dialog"),
            color = Color.White, shape = RoundedCornerShape(20.dp), shadowElevation = 18.dp) {
            Column(Modifier.heightIn(max = 456.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    ExecutionPage.entries.forEach { target ->
                        val active = target == page
                        val source = remember { MutableInteractionSource() }
                        val hover by source.collectIsHoveredAsState()
                        val color = if (active || hover) palette.primary else palette.muted
                        Box(Modifier.testTag("execution-page-$target").semantics { selected = active }
                            .desktopInteractive(source, role = Role.Tab) { onPage(target) }) {
                            Row(Modifier.padding(horizontal = 13.dp, vertical = 19.dp),
                                horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                                RecordVectorIcon(target.icon, color, Modifier.size(16.dp))
                                Text(target.label, color = color, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (active) Box(Modifier.align(Alignment.BottomCenter).width(80.dp).height(3.dp)
                                .background(palette.primary, CircleShape))
                        }
                    }
                    Row(Modifier.weight(1f).padding(horizontal = 18.dp), horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically) {
                        RecordVectorIcon(RecordMenuIconKind.LOCK, palette.muted, Modifier.size(14.dp)
                            .semantics { contentDescription = "仅统计我的时段" })
                        Spacer(Modifier.width(6.dp))
                        Text(if (editable) workspaceName else "只读  ·  $workspaceName",
                            color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
                    }
                    Box(Modifier.size(30.dp).testTag("execution-close").semantics { contentDescription = "关闭" }
                        .desktopInteractive(remember { MutableInteractionSource() }, onClick = onClose)
                        .background(DesktopSurfaceTokens.PillTrackBg, CircleShape), contentAlignment = Alignment.Center) {
                        CalendarCloseGlyph(palette.muted, Modifier.size(16.dp))
                    }
                }
                DesktopHairlineDivider()
                // 保留各页的日期、分类和滚动位置。统计数据始终取自当前概览。
                pages.SaveableStateProvider(page.name) {
                    val actions = SessionActions(editable, onManage, onOpen)
                    when (page) {
                        ExecutionPage.WORKLOAD -> WorkBreakdown(overview.execution, editable, onPlan, onOpen)
                        ExecutionPage.WEEK -> WeekAgenda(overview, actions)
                        ExecutionPage.SESSIONS -> ExecutionQueue(overview, actions)
                        ExecutionPage.FOCUS -> FocusBreakdown(overview, actions)
                    }
                }
            }
        }
    }
}

@Composable
internal fun DetailPanes(side: @Composable ColumnScope.() -> Unit, main: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val railWidth = if (maxWidth >= 780.dp) 232.dp else 204.dp
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(railWidth).fillMaxHeight()
                .background(DesktopSurfaceTokens.SubCardBg).verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 18.dp), content = side)
            Box(Modifier.fillMaxHeight().width(1.dp).background(DesktopSurfaceTokens.HairlineDivider))
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 20.dp, vertical = 16.dp), content = main)
        }
    }
}

@Composable
internal fun DetailTotal(label: String, value: String) {
    val palette = currentKaiXuPalette
    Column(Modifier.padding(start = 12.dp, top = 2.dp, bottom = 16.dp)) {
        Text(label, fontSize = 13.sp, color = palette.muted)
        Text(value, Modifier.testTag("execution-headline").padding(top = 5.dp), color = palette.ink,
            fontWeight = FontWeight.Bold, fontSize = if (value.length > 11) 21.sp else 24.sp, lineHeight = 31.sp)
    }
}

@Composable
internal fun SideChoice(label: String, detail: String, active: Boolean, tag: String, compact: Boolean = false,
    onSelect: () -> Unit) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    Row(Modifier.fillMaxWidth().height(if (compact) 38.dp else 44.dp).testTag(tag).semantics { selected = active }
        .desktopInteractive(interaction, role = Role.Tab, onClick = onSelect)
        .background(when {
            active -> palette.primarySoft
            hover -> DesktopSurfaceTokens.HairlineDivider
            else -> Color.Transparent
        }, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = if (active) palette.primary else palette.ink,
            fontSize = if (compact) 13.sp else 14.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
        Text(detail, color = if (active) palette.primary else palette.muted, fontSize = 13.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
internal fun <T> ColumnScope.DetailList(values: List<T>, id: (T) -> String, empty: String,
    focusId: String? = null, divider: Boolean = true, row: @Composable (T) -> Unit) {
    if (values.isEmpty()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(empty, Modifier.testTag("execution-empty"), color = currentKaiXuPalette.muted, fontSize = 14.sp)
        }
        return
    }
    val scroll = rememberLazyListState()
    if (focusId != null) {
        val index = values.indexOfFirst { id(it) == focusId }
        LaunchedEffect(index) {
            if (index >= 0 && scroll.layoutInfo.visibleItemsInfo.none { it.index == index }) scroll.scrollToItem(index)
        }
    }
    Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(state = scroll, modifier = Modifier.fillMaxWidth().padding(end = 8.dp)) {
            itemsIndexed(values, key = { _, item -> id(item) }) { index, item ->
                if (divider && index > 0) DesktopHairlineDivider()
                row(item)
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

private enum class PlanGroup(val label: String) { GAP("待补齐"), UNKNOWN("未估时"), COVERED("已覆盖") }

@Composable
private fun WorkBreakdown(stats: WorkspaceExecution, editable: Boolean, onPlan: (String) -> Unit,
    onOpen: (LocalRecordTarget) -> Unit) {
    val groups = mapOf(PlanGroup.GAP to stats.gaps, PlanGroup.UNKNOWN to stats.unestimated,
        PlanGroup.COVERED to stats.plans.filter { it.work.remainingMinutes == 0 })
    var lastEdited by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<PlanGroup?>(null) }
    // 保存预估或时段可能让该任务换组。用户主动切换分类才结束跟随。
    val group = stats.byTaskId[lastEdited]?.let { plan ->
        when (plan.work.remainingMinutes) {
            null -> PlanGroup.UNKNOWN
            0 -> PlanGroup.COVERED
            else -> PlanGroup.GAP
        }
    } ?: selected ?: groups.entries.firstOrNull { it.value.isNotEmpty() }?.key ?: PlanGroup.GAP
    val plans = groups.getValue(group)
    val palette = currentKaiXuPalette
    DetailPanes(side = {
        DetailTotal(if (stats.gaps.isEmpty()) "工时状态" else "还需安排", stats.valueFor(ExecutionPage.WORKLOAD))
        groups.forEach { (option, items) ->
            SideChoice(option.label, items.size.toString(), group == option, "execution-plan-$option") {
                lastEdited = null
                selected = option
            }
        }
    }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val expanded = maxWidth >= 550.dp && group != PlanGroup.UNKNOWN
            Column(Modifier.fillMaxSize()) {
                if (plans.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 12.dp)) {
                        Text("任务", Modifier.weight(1f), color = palette.muted, fontSize = 12.sp)
                        if (expanded) for (column in listOf("预估", "完成", "已排")) {
                            Text(column, Modifier.width(60.dp), textAlign = TextAlign.End, color = palette.muted, fontSize = 12.sp)
                        }
                        Text(when (group) {
                            PlanGroup.GAP -> "待排"
                            PlanGroup.UNKNOWN -> "已排"
                            PlanGroup.COVERED -> "覆盖情况"
                        }, Modifier.width(108.dp), textAlign = TextAlign.End, color = palette.muted, fontSize = 12.sp)
                        if (editable) Spacer(Modifier.width(80.dp))
                    }
                    DesktopHairlineDivider()
                }
                key(group) {
                    DetailList(plans, { it.task.id }, if (stats.plans.isEmpty()) "没有未完成的任务" else "此分类暂无任务",
                        focusId = lastEdited) { plan ->
                        PlanRow(plan, stats.nowMillis, editable, expanded,
                            onPlan = { id -> lastEdited = id; onPlan(id) }, onOpen = onOpen)
                    }
                }
                if (expanded && plans.isNotEmpty()) {
                    Text("工时以分钟计。已排仅含截止前仍可执行的时间。", Modifier.padding(start = 8.dp, top = 6.dp),
                        fontSize = 12.sp, color = palette.muted)
                }
            }
        }
    }
}

@Composable
private fun PlanRow(plan: TaskPlan, now: Long, editable: Boolean, expanded: Boolean,
    onPlan: (String) -> Unit, onOpen: (LocalRecordTarget) -> Unit) {
    val palette = currentKaiXuPalette
    val task = plan.task
    val work = plan.work
    val deadline = RecordTimeFormatter.formatDeadline(task.deadline, false, now)
    val remaining = work.remainingMinutes
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val value = when {
        remaining == null -> workTime(work.scheduledMinutes)
        remaining > 0 -> if (expanded) remaining.toString() else workTime(remaining.toLong())
        work.excessMinutes > 0 -> "超出 ${work.excessMinutes} 分"
        else -> "已覆盖"
    }
    Row(Modifier.fillMaxWidth().background(if (hover) DesktopSurfaceTokens.SubCardBg else Color.Transparent,
        RoundedCornerShape(10.dp)).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).testTag("execution-task-${task.id}")
            .desktopInteractive(interaction, pressScale = .99f) { onOpen(LocalRecordTarget(RecordKind.TASK, task.id)) }
            .padding(vertical = 17.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(task.title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
                color = palette.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(deadline?.label ?: "无截止时间", fontSize = 12.sp, lineHeight = 16.sp,
                color = if (deadline?.isOverdue == true) palette.liveAccent else palette.muted)
            if (!expanded) Text(listOfNotNull(work.estimateMinutes?.let { "预估 $it 分" },
                "完成 ${work.completedMinutes} 分", remaining?.let { "已排 ${work.scheduledMinutes} 分" }).joinToString("   "),
                fontSize = 12.sp, color = palette.muted)
        }
        if (expanded) listOf(work.estimateMinutes?.toLong(), work.completedMinutes, work.scheduledMinutes).forEach {
            Text(it?.toString() ?: "—", Modifier.width(60.dp), textAlign = TextAlign.End, fontSize = 14.sp, color = palette.muted)
        }
        Text(value, Modifier.width(108.dp).testTag("execution-gap-${task.id}"), textAlign = TextAlign.End,
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            color = if (remaining == 0 && work.excessMinutes == 0L) palette.sessionAccent else palette.ink)
        if (editable) Box(Modifier.width(80.dp), contentAlignment = Alignment.CenterEnd) {
            if (plan.pastDeadline(now) && remaining != 0) {
                DesktopPillButton("看任务", { onOpen(LocalRecordTarget(RecordKind.TASK, task.id)) },
                    Modifier.testTag("execution-deadline-${task.id}"), DesktopPillTone.SOFT)
            } else {
                DesktopPillButton(if (remaining != null && remaining > 0) "补齐" else "排期",
                    { onPlan(task.id) }, Modifier.testTag("execution-schedule-${task.id}"), DesktopPillTone.SOFT)
            }
        }
    }
}
