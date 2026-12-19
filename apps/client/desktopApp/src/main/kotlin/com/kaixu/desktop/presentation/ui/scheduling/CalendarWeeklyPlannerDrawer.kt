package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.usecase.scheduling.WeekGap
import com.kaixu.domain.usecase.scheduling.WeekPace
import java.time.LocalDate

@Composable
internal fun CalendarWeeklyPlannerDrawer(
    controller: CalendarWeeklyPlannerController,
    accountSync: Boolean,
    onExit: () -> Unit,
    onNavigateToDate: (String) -> Unit,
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
    val gaps = remember(plan) {
        plan?.input?.tasks.orEmpty().associate { it.id to requireNotNull(plan).workload(it) }
    }
    val changes = plan?.changes.orEmpty()
    val saved = controller.savedCount > 0
    Column(Modifier.fillMaxSize().testTag("weekly-panel").padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                saved -> "已应用 ${controller.savedCount} 项安排"
                controller.reviewing -> "确认日历变更"
                else -> "智能周排程"
            }, Modifier.weight(1f), color = palette.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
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
            WeekDiff(changes, rows ?: plan.input.tasks, Modifier.weight(1f))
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
                                    DesktopPillButton("重新读取", { controller.open(controller.form.day.toString()) }, tone = DesktopPillTone.SOFT)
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
                    itemsIndexed(ordered, key = { _, entry -> entry.value.id }) { i, (index, task) ->
                        val selected = task.id in controller.selected
                        val focused = controller.focused == task.id
                        WeekTaskRow(task, weekColor(index), selected, focused,
                            first = i == 0, last = i == ordered.lastIndex,
                            gap = gaps[task.id]?.takeIf { selected && controller.current },
                            enabled = !controller.busy && (selected || controller.selected.size < 50),
                            toggle = { controller.choose(task.id, it) },
                            focus = {
                                controller.focused = if (focused) null else task.id
                                controller.active = null
                            })
                    }
                    if (expired.isNotEmpty()) {
                        item(key = "week-expired") {
                            Text("已过期  ${expired.size}", Modifier.testTag("week-expired").padding(top = 14.dp, bottom = 4.dp),
                                color = palette.muted, fontSize = 12.sp)
                        }
                        itemsIndexed(expired, key = { _, entry -> entry.value.id }) { _, (_, task) ->
                            val cutoff = task.deadlineAt
                            val date = cutoff?.let(::dayOf) ?: LocalDate.parse(task.deadlineDate)
                            val time = cutoff?.let { " " + millisToClock(it) }.orEmpty()
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(task.title, Modifier.weight(1f), color = palette.muted, fontSize = 12.sp,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${date.monthValue}/${date.dayOfMonth}$time", color = palette.muted, fontSize = 11.sp)
                            }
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
            val missing = gaps.values.sumOf { it.missing ?: 0 }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeekTaskRow(
    task: Task, color: Color, selected: Boolean, focused: Boolean, first: Boolean, last: Boolean,
    gap: WeekGap?, enabled: Boolean, toggle: (Boolean) -> Unit, focus: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val fx = rememberCalendarPointerFx()
    val keyboardFocus by fx.interaction.collectIsFocusedAsState()
    val showArrow = focused || fx.isHovered || keyboardFocus
    val tint by animateColorAsState(when {
        focused -> palette.primarySoft
        keyboardFocus || fx.isHovered -> CalendarWorkspaceStyle.PillTrackBg
        else -> CalendarWorkspaceStyle.CardGlassTop
    }, CalendarMotion.colorTween(140), label = "week-row")
    val due = task.deadlineDate ?: task.deadlineAt?.let(RecordZone::localDateOf)
    val deadline = due?.let(LocalDate::parse)?.let {
        val time = task.deadlineAt?.let { millis -> " " + millisToClock(millis) }.orEmpty()
        val year = if (focused) "${it.year}/" else ""
        "$year${it.monthValue}/${it.dayOfMonth} ${it.weekday()}$time 截止"
    } ?: "无截止日期"
    val minutes = gap?.load?.requiredMinutes ?: task.personalEstimate.minutes ?: task.estimatedMinutes
    val top = if (first) 14.dp else 0.dp
    val bottom = if (last) 14.dp else 0.dp
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(tint)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).testTag("week-focus-${task.id}").pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = fx.interaction, indication = null, role = Role.Button,
                    onClickLabel = if (focused) "收起任务" else "查看排期详情", onClick = focus)
                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(Modifier.width(4.dp).height(32.dp).calendarAccentBar(fx,
                    if (selected) color else CalendarWorkspaceStyle.CardBorderBottom))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(task.title, style = CalendarWorkspaceStyle.CardTitleStyle, fontSize = 13.5.sp, lineHeight = 19.sp,
                        color = if (selected || focused) palette.ink else palette.muted,
                        maxLines = if (focused) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(deadline, style = CalendarWorkspaceStyle.CardMetaStyle, fontSize = 11.5.sp, lineHeight = 16.sp)
                        if (!focused || gap == null) {
                            Text("·  " + (minutes?.let { durationLabel(it.toLong()) } ?: "未估时"),
                                style = CalendarWorkspaceStyle.CardMetaStyle, fontSize = 11.5.sp, lineHeight = 16.sp)
                            gap?.missing?.takeIf { it > 0 }?.let {
                                Text("差 ${durationLabel(it.toLong())}", style = CalendarWorkspaceStyle.CardMetaStyle,
                                    color = palette.sharedAccent, lineHeight = 16.sp)
                            }
                        }
                    }
                }
                CalendarChevronGlyph(true, if (showArrow) palette.primary else Color.Transparent,
                    Modifier.size(13.dp).rotate(if (focused) -90f else 90f))
            }
            WeekTaskSelection(task, selected, enabled, toggle)
        }
        if (focused && gap != null) {
            val load = gap.load
            Column(Modifier.fillMaxWidth().padding(start = 25.dp, end = 12.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(load.requiredMinutes?.let { "需 ${it}分" } ?: "未估时", color = palette.ink, fontSize = 11.sp)
                    Text("已排 ${load.scheduledMinutes}分", color = palette.muted, fontSize = 11.sp)
                    Text("草案 ${load.draftMinutes}分", color = color, fontSize = 11.sp)
                    gap.missing?.let { missing ->
                        Text("缺口 ${missing}分", fontSize = 11.sp,
                            color = if (missing > 0) palette.sharedAccent else palette.muted)
                    }
                }
                gap.reason?.let { Text(it, color = palette.sharedAccent, fontSize = 12.sp) }
            }
        }
        if (!last) DesktopHairlineDivider(Modifier.padding(start = 25.dp, end = 14.dp))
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
    Box(Modifier.size(44.dp, 52.dp).testTag("week-task-${task.id}")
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
    val nextMonday = today.monday().plusWeeks(1)
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("week-config-card").padding(bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.weight(1f)) {
                val last = form.dates.last()
                val label = if (form.days == 1) "${form.day.monthValue}月${form.day.dayOfMonth}日" else
                    "${form.day.monthValue}/${form.day.dayOfMonth} – ${last.monthValue}/${last.dayOfMonth}"
                Text("$label  ▾", Modifier.testTag("week-period").clickable(enabled = enabled) { open = true }
                    .padding(vertical = 7.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = palette.ink)
                if (open) WeekPopover(false, { open = false }) {
                    WeekDateMenu(form, today) { first, count ->
                        open = false
                        navigate(first, count)
                    }
                }
            }
            for ((day, label, tag) in listOf(Triple(today, "本周", "week-this"),
                Triple(nextMonday, "下周", "week-next"))) {
                DesktopChoicePill(label = label, selected = form.day == day && form.days == day.daysThroughSunday,
                    onClick = { navigate(day, day.daysThroughSunday) }, enabled = enabled, modifier = Modifier.testTag(tag),
                    padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopSoftInput("每日开始", form.common.start, { onChange(form.copy(common = form.common.copy(start = it))) },
                Modifier.weight(1f), enabled = enabled, inputTag = "week-start")
            DesktopSoftInput("每日结束", form.common.end, { onChange(form.copy(common = form.common.copy(end = it))) },
                Modifier.weight(1f), enabled = enabled, inputTag = "week-end")
        }
        if (form.dates.any { it in form.custom }) {
            Text("已套用个人作息，修改起止时间可统一设置本次排程", color = palette.muted, fontSize = 11.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopSoftInput("每段上限（分）", form.length, { onChange(form.copy(length = it.filter(Char::isDigit))) },
                Modifier.weight(1f), enabled = enabled, inputTag = "week-length")
            DesktopSoftInput("休息间隔（分）", form.rest, { onChange(form.copy(rest = it.filter(Char::isDigit))) },
                Modifier.weight(1f), enabled = enabled, inputTag = "week-rest")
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
    }
}
