package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.desktop.presentation.ui.workspaces.WorkspacePorcelainCard
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceTaskSummary
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.usecase.scheduling.WeekPace
import java.time.LocalDate

@Composable
internal fun CalendarWeeklyPlannerDrawer(
    controller: CalendarWeeklyPlannerController,
    accountSync: Boolean,
    onExit: () -> Unit,
    onNavigateToDate: (String) -> Unit,
    onBreakdown: ((String) -> Unit)? = null,
) {
    val palette = currentKaiXuPalette
    val plan = controller.plan
    val rows = controller.tasks
    // Sort by relevance only when changing dates. Checking a row never moves it under the pointer.
    val groups = remember(rows, controller.form.day, controller.form.days, controller.snapshotTime) {
        rows.orEmpty().withIndex().groupBy { it.value.dueGroup(controller.form, controller.snapshotTime) }
    }
    val ordered = remember(groups) {
        listOf(DueGroup.CURRENT, DueGroup.LATER, DueGroup.NONE, DueGroup.EARLIER).flatMap { groups[it].orEmpty() }
    }
    val expired = groups[DueGroup.OVERDUE].orEmpty()
    val missing = remember(plan) {
        plan?.input?.tasks?.sumOf { plan.workload(it).missing ?: 0 } ?: 0
    }
    val changes = plan?.changes.orEmpty()
    val saved = controller.savedCount > 0
    Column(Modifier.fillMaxSize().testTag("weekly-panel").padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                saved -> "已应用 ${controller.savedCount} 项安排"
                controller.reviewing -> "确认日历变更"
                else -> "整周安排"
            }, Modifier.weight(1f), style = CalendarWorkspaceStyle.HeaderTitleStyle.copy(fontSize = 16.sp), color = palette.ink)
            if (!saved) DesktopPillButton(if (controller.reviewing) "返回调整" else "退出", {
                if (controller.reviewing) controller.reviewing = false else onExit()
            }, tone = DesktopPillTone.GHOST, enabled = !controller.busy)
        }
        if (saved) {
            Text(if (accountSync) "已保存到本机并加入账号同步队列。" else "已保存到本机日历。",
                color = palette.muted, fontSize = 13.sp)
            DesktopPillButton("完成并返回日程", onExit, Modifier.fillMaxWidth(), DesktopPillTone.PRIMARY)
            return@Column
        }
        if (controller.reviewing && plan != null) {
            WeekDiff(changes, rows ?: plan.input.tasks, Modifier.weight(1f), warnings = controller.warnings)
            DesktopPillButton(if (controller.busy) "正在保存…" else "确认应用 ${changes.size} 项",
                controller::applyPlan, Modifier.fillMaxWidth().testTag("week-save"), DesktopPillTone.PRIMARY,
                enabled = controller.canSave)
            return@Column
        }

        val listState = rememberLazyListState()
        Box(Modifier.weight(1f).fillMaxWidth().testTag("week-task-rail")) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(end = 6.dp).testTag("week-task-list")) {
                item(key = "week-preferences-section") {
                    WeekPreferences(controller.form, controller.today, rows != null && !controller.busy, controller::updateForm) { day, count ->
                        if (controller.navigatePeriod(day, count)) onNavigateToDate(day.toString())
                    }
                    DesktopHairlineDivider()
                }
                if (rows.isNullOrEmpty()) {
                    item(key = "week-tasks-empty") {
                        DesktopSubSurface(Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = if (controller.calculating) "正在读取可排期任务…" else "暂无未完成的待排任务",
                                    color = palette.muted,
                                    fontSize = 13.sp,
                                )
                                if (!controller.calculating) {
                                    DesktopPillButton("重新读取", controller::open, tone = DesktopPillTone.SOFT)
                                }
                            }
                        }
                    }
                } else {
                    item(key = "week-tasks-header") {
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text("任务", color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("已选 ${controller.selected.size} / ${ordered.size}",
                                Modifier.background(palette.primarySoft, RoundedCornerShape(999.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                style = CalendarWorkspaceStyle.SmallPillTextStyle, color = palette.primary)
                            Spacer(Modifier.weight(1f))
                            val action = if (controller.selected.isNotEmpty()) "清空" else if (ordered.size > 50) "选前 50 项" else "全选"
                            DesktopPillButton(action, { controller.toggleAll(ordered.map { it.value.id }) },
                                tone = DesktopPillTone.GHOST, enabled = !controller.busy && ordered.isNotEmpty(),
                                padding = PaddingValues(horizontal = 7.dp, vertical = 5.dp))
                        }
                    }
                    itemsIndexed(ordered, key = { _, entry -> entry.value.id }) { _, (index, task) ->
                        val selected = task.id in controller.selected
                        val focused = controller.focused == task.id
                        val canSelect = !controller.busy && (selected || controller.selected.size < 50)
                        WeekTaskRow(task, weekColor(index), selected, focused,
                            dimmed = controller.focused != null && !focused,
                            enabled = canSelect,
                            toggle = { controller.choose(task.id, it) },
                            breakdown = onBreakdown,
                            focus = if (!selected && !canSelect) null else {
                                {
                                    if (!selected) {
                                        controller.active = null
                                        controller.focused = null
                                        controller.choose(task.id, true)
                                    } else {
                                        controller.focused = if (focused) null else task.id
                                        controller.active = null
                                    }
                                }
                            })
                    }
                    if (expired.isNotEmpty()) {
                        item(key = "week-expired") {
                            Text("已过期  ${expired.size}", Modifier.testTag("week-expired").padding(top = 14.dp, bottom = 4.dp),
                                color = palette.muted, fontSize = 12.sp)
                        }
                        itemsIndexed(expired, key = { _, entry -> entry.value.id }) { _, (_, task) ->
                            WeekTaskRow(task, palette.liveAccent, selected = false, focused = false,
                                dimmed = controller.focused != null, enabled = false)
                        }
                    }
                }
            }
            VerticalScrollbar(
                adapter = rememberScrollbarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                style = ScrollbarStyle(
                    minimalHeight = 28.dp,
                    thickness = 4.dp,
                    shape = RoundedCornerShape(999.dp),
                    hoverDurationMillis = 250,
                    unhoverColor = palette.subtle.copy(alpha = .24f),
                    hoverColor = palette.muted.copy(alpha = .46f),
                ),
            )
        }

        DesktopHairlineDivider()
        val issue = controller.problems.entries.firstOrNull() ?: controller.warnings.entries.firstOrNull()
        LaunchedEffect(controller.notice) {
            if (controller.notice != null) {
                kotlinx.coroutines.delay(3600)
                controller.notice = null
            }
        }
        val error = controller.rulesError ?: controller.error
        if (error != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(error, Modifier.weight(1f), color = palette.liveAccent, fontSize = 12.sp)
                if (controller.error != null) DesktopPillButton("重试", controller::preview, tone = DesktopPillTone.GHOST)
            }
        } else if (controller.notice != null) {
            Text(controller.notice.orEmpty(), Modifier.clickable { controller.notice = null },
                color = palette.sharedAccent, fontSize = 12.sp)
        } else if (issue != null && controller.current) {
            DesktopPillButton("查看 · ${issue.value}", {
                plan?.visible?.find { it.id == issue.key }?.let { onNavigateToDate(dayOf(it.startsAt).toString()) }
                controller.selectPreviewSession(issue.key)
            }, tone = DesktopPillTone.DANGER)
        } else if (controller.current && changes.size > 100) {
            Text("单次最多保存 100 项变更，请减少任务或缩短范围", color = palette.liveAccent, fontSize = 12.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val draft = plan?.proposed.orEmpty()
            Column(Modifier.weight(1f)) {
                Text(when {
                    controller.calculating -> "正在安排…"
                    controller.selected.isEmpty() && DueGroup.CURRENT !in groups && ordered.isNotEmpty() -> "范围内无到期任务，可手动勾选"
                    ordered.isEmpty() -> "暂无可排期任务"
                    controller.selected.isEmpty() -> "请选择任务"
                    !controller.current -> "等待有效配置"
                    draft.isNotEmpty() -> "${draft.size} 段 · ${durationLabel(draft.sumOf { (it.endsAt - it.startsAt) / MINUTE_MS })}"
                    changes.isNotEmpty() -> "${changes.size} 项变更"
                    else -> "暂无新增时段"
                }, color = palette.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                if (missing > 0 && controller.current) Text("还差 ${durationLabel(missing.toLong())}",
                    color = palette.sharedAccent, fontSize = 11.sp)
            }
            DesktopPillButton("核对并应用", { controller.active = null; controller.reviewing = true },
                Modifier.testTag("week-review"), DesktopPillTone.PRIMARY, enabled = controller.canSave,
                padding = PaddingValues(horizontal = 18.dp, vertical = 10.dp))
        }
    }
}

@Composable
private fun WeekTaskRow(
    task: Task, color: Color, selected: Boolean, focused: Boolean, dimmed: Boolean, enabled: Boolean,
    toggle: ((Boolean) -> Unit)? = null, focus: (() -> Unit)? = null,
    breakdown: ((String) -> Unit)? = null,
) {
    val palette = currentKaiXuPalette
    val expired = toggle == null
    val opacity by animateFloatAsState(when {
        dimmed -> .48f
        expired -> .74f
        else -> 1f
    }, label = "week-task-opacity")
    val tint by animateColorAsState(if (focused) palette.primarySoft else Color.White,
        CalendarMotion.colorTween(160), label = "week-task-tint")
    val border by animateColorAsState(if (focused) palette.primaryBorder else DesktopSurfaceTokens.HairlineDivider,
        CalendarMotion.colorTween(160), label = "week-task-border")
    val signals = buildList {
        when (task.priority) {
            TaskPriority.HIGH, TaskPriority.URGENT -> add("高优" to palette.liveAccent)
            TaskPriority.LOW -> add("低优" to palette.subtle)
            TaskPriority.NORMAL -> Unit
        }
        val minutes = task.personalEstimate.minutes ?: task.estimatedMinutes
        add((minutes?.let { "预估 " + durationLabel(it.toLong()) } ?: "未估时") to palette.muted)
        val due = task.deadlineDate ?: task.deadlineAt?.let(RecordZone::localDateOf)
        val deadline = due?.let(LocalDate::parse)?.let {
            val time = task.deadlineAt?.let { millis -> " " + millisToClock(millis) }.orEmpty()
            "${it.monthValue}/${it.dayOfMonth}$time 截止"
        } ?: "无截止日期"
        add(deadline to if (expired) palette.liveAccent else palette.muted)
    }
    WorkspacePorcelainCard(
        accent = color, onClick = focus, restTopTint = tint, restBorder = border,
        contentPadding = PaddingValues(start = 11.dp, end = if (expired) 11.dp else 0.dp, top = 7.dp, bottom = 7.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).graphicsLayer { alpha = opacity }
            .testTag("week-focus-${task.id}"),
    ) {
        Box(Modifier.width(4.dp).height(32.dp).calendarAccentBar(null,
            if (selected || expired) color else CalendarWorkspaceStyle.CardBorderBottom))
        WorkspaceTaskSummary(task, signals, editLabel = null)
        val estimate = task.personalEstimate.minutes ?: task.estimatedMinutes
        if (breakdown != null && (estimate == null || estimate >= 120 && task.stages.isEmpty())) {
            DesktopPillButton("去拆解", { breakdown(task.id) }, tone = DesktopPillTone.GHOST,
                padding = PaddingValues(horizontal = 6.dp, vertical = 4.dp))
        }
        if (toggle != null) WeekTaskSelection(task, selected, enabled, toggle)
    }
}

@Composable
private fun WeekTaskSelection(task: Task, selected: Boolean, enabled: Boolean, toggle: (Boolean) -> Unit) {
    val palette = currentKaiXuPalette
    val fx = rememberCalendarPointerFx()
    val keyboardFocus by fx.interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(6.dp)
    val border by animateColorAsState(when {
        selected || keyboardFocus || (enabled && fx.isHovered) -> palette.primary
        else -> CalendarWorkspaceStyle.CardBorderBottom
    }, CalendarMotion.colorTween(140), label = "week-check")
    Box(Modifier.size(40.dp, 40.dp).testTag("week-task-${task.id}")
        .semantics { contentDescription = "排期 · ${task.title}" }
        .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
        .toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = toggle,
            interactionSource = fx.interaction, indication = null), contentAlignment = Alignment.Center) {
        if (keyboardFocus) Box(Modifier.size(26.dp).background(palette.primary.copy(alpha = .12f), RoundedCornerShape(9.dp)))
        Box(Modifier.size(18.dp).calendarPressBounce(fx, pressScale = .86f)
            .background(if (selected) palette.primary else Color.White, shape).border(1.dp, border, shape),
            contentAlignment = Alignment.Center) {
            if (selected) CalendarCheckGlyph(Color.White, Modifier.size(12.dp))
        }
    }
}

@Composable
private fun WeekPreferences(
    form: WeekForm, today: LocalDate, enabled: Boolean, onChange: (WeekForm) -> Unit, navigate: (LocalDate, Int) -> Unit,
) {
    val palette = currentKaiXuPalette
    Column(Modifier.fillMaxWidth().testTag("week-config-card").padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        WeekPeriodFields(form, today, enabled, navigate)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopSoftInput("每日开始", form.common.start, { onChange(form.copy(common = form.common.copy(start = it))) },
                Modifier.weight(1f), enabled = enabled, inputTag = "week-start")
            DesktopSoftInput("每日结束", form.common.end, { onChange(form.copy(common = form.common.copy(end = it))) },
                Modifier.weight(1f), enabled = enabled, inputTag = "week-end")
        }
        if (form.dates.any { it in form.custom }) {
            Text("已套用个人作息，修改起止时间可统一设置本次排程", color = palette.muted, fontSize = 11.sp)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val singleRow = maxWidth >= 256.dp
            val maxBlockField: @Composable (Modifier) -> Unit = { mod ->
                DesktopDurationUnitInput(
                    minutes = form.length.toIntOrNull(),
                    onMinutesChange = { onChange(form.copy(length = it?.toString().orEmpty())) },
                    label = "每段上限",
                    placeholder = "分钟",
                    enabled = enabled,
                    allowNull = true,
                    units = listOf(DesktopDurationUnit.MINUTES, DesktopDurationUnit.HOURS),
                    compact = true,
                    inputTag = "week-length",
                    unitTriggerTag = "week-length-unit",
                    unitItemTagPrefix = "week-length-unit",
                    modifier = mod,
                )
            }
            val minBlockField: @Composable (Modifier) -> Unit = { mod ->
                DesktopDurationUnitInput(
                    minutes = form.minLength.toIntOrNull(),
                    onMinutesChange = { onChange(form.copy(minLength = it?.toString().orEmpty())) },
                    label = "每段下限",
                    placeholder = "分钟",
                    enabled = enabled,
                    allowNull = true,
                    units = listOf(DesktopDurationUnit.MINUTES, DesktopDurationUnit.HOURS),
                    compact = true,
                    inputTag = "week-min-length",
                    unitTriggerTag = "week-min-length-unit",
                    unitItemTagPrefix = "week-min-length-unit",
                    modifier = mod,
                )
            }
            val restField: @Composable (Modifier) -> Unit = { mod ->
                DesktopDurationUnitInput(
                    minutes = form.rest.toIntOrNull(),
                    onMinutesChange = { onChange(form.copy(rest = it?.toString().orEmpty())) },
                    label = "休息间隔",
                    placeholder = "分钟",
                    enabled = enabled,
                    allowNull = true,
                    allowZero = true,
                    units = listOf(DesktopDurationUnit.MINUTES, DesktopDurationUnit.HOURS),
                    compact = true,
                    inputTag = "week-rest",
                    unitTriggerTag = "week-rest-unit",
                    unitItemTagPrefix = "week-rest-unit",
                    modifier = mod,
                )
            }
            if (singleRow) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    maxBlockField(Modifier.weight(1f))
                    minBlockField(Modifier.weight(1f))
                    restField(Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        maxBlockField(Modifier.weight(1f))
                        minBlockField(Modifier.weight(1f))
                    }
                    restField(Modifier.fillMaxWidth())
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            WeekPace.entries.forEach { mode ->
                val label = when (mode) {
                    WeekPace.EARLY -> "尽早完成"
                    WeekPace.EVEN -> "分天均衡"
                    WeekPace.FOCUS -> "整段专注"
                }
                DesktopChoicePill(label = label, selected = mode == form.pace,
                    onClick = { onChange(form.copy(pace = mode)) }, enabled = enabled,
                    modifier = Modifier.weight(1f).testTag("pace-$mode"),
                    padding = PaddingValues(horizontal = 4.dp, vertical = 6.dp))
            }
        }
        if (enabled) DailyExclusions(form.exclusions) { onChange(form.copy(exclusions = it)) }
    }
}
