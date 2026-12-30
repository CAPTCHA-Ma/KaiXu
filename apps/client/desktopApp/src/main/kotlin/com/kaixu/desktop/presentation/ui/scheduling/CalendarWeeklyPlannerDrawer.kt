package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.desktop.presentation.ui.workspaces.WorkspacePorcelainCard
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceTaskSummary
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.scheduling.plannedDurationMillis
import com.kaixu.domain.model.scheduling.withMilestones
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.usecase.scheduling.WeekPace
import com.kaixu.domain.usecase.scheduling.WeeklyPlan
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
    val activeSlot = controller.activeSlot.takeIf { !saved && !controller.reviewing && plan != null }
    AnimatedContent(
        targetState = activeSlot?.id,
        transitionSpec = {
            val openingInspector = targetState != null && initialState == null
            val closingInspector = targetState == null && initialState != null
            when {
                openingInspector -> (fadeIn(tween(170)) + slideInHorizontally(tween(210)) { it / 5 })
                    .togetherWith(fadeOut(tween(130)) + slideOutHorizontally(tween(160)) { -it / 6 })
                closingInspector -> (fadeIn(tween(170)) + slideInHorizontally(tween(210)) { -it / 5 })
                    .togetherWith(fadeOut(tween(130)) + slideOutHorizontally(tween(160)) { it / 5 })
                else -> fadeIn(tween(140)).togetherWith(fadeOut(tween(100)))
            }
        },
        modifier = Modifier.fillMaxSize().testTag("weekly-panel"),
        label = "weekly-drawer-transition",
    ) { selectedId ->
        val slot = if (selectedId != null && plan != null) {
            (plan.proposed + plan.existing).find { it.id == selectedId }
        } else null
        if (slot != null && plan != null) {
            WeeklyDraftSidebarPanel(
                controller = controller,
                plan = plan,
                slot = slot,
                onClose = { controller.active = null },
            )
            return@AnimatedContent
        }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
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
}

@Composable
private fun WeeklyDraftSidebarPanel(
    controller: CalendarWeeklyPlannerController,
    plan: WeeklyPlan,
    slot: WorkSession,
    onClose: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val task = plan.input.tasks.find { it.id == slot.taskId }
        ?: controller.tasks?.find { it.id == slot.taskId }
    val isDraft = slot in plan.proposed
    val editable = task != null && slot.taskId in plan.input.tasks.map { it.id } &&
        slot.startsAt >= plan.input.now &&
        slot.status == WorkSessionStatus.PLANNED &&
        slot.detachedAt == null
    val day = dayOf(slot.startsAt)
    var date by remember(slot) { mutableStateOf(day) }
    val times = remember(slot) { WeekSlotTimes(slot) }
    var milestones by remember(slot) { mutableStateOf(slot.milestones) }
    val next = times.adjusted(slot, date)?.let { adjusted ->
        if (isDraft) adjusted.withMilestones(milestones) else adjusted
    }
    val issue = times.error ?: next?.let { plan.problem(it) }
    val feedback = issue ?: next?.let { plan.warning(it) }
    val badgeText = when {
        slot.isLocked -> "已锁定"
        isDraft -> "草案时段"
        else -> "原定时段"
    }
    val badgeBg = when {
        slot.isLocked -> palette.primarySoft
        isDraft -> palette.sessionTint
        else -> DesktopSurfaceTokens.PillTrackBg
    }
    val badgeFg = when {
        slot.isLocked -> palette.primary
        isDraft -> palette.sessionAccent
        else -> palette.muted
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("weekly-draft-sidebar")
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            DesktopPillButton(
                text = "关闭",
                onClick = onClose,
                tone = DesktopPillTone.GHOST,
                padding = PaddingValues(horizontal = 9.dp, vertical = 5.dp),
                leading = {
                    CalendarArrowGlyph(
                        forward = false,
                        color = palette.muted,
                        modifier = Modifier.size(11.dp),
                    )
                },
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(badgeBg)
                    .padding(horizontal = 9.dp, vertical = 3.5.dp),
            ) {
                Text(
                    text = badgeText,
                    style = CalendarWorkspaceStyle.SmallPillTextStyle,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeFg,
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DesktopSubSurface(
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = CalendarWorkspaceStyle.CardSurface,
                borderColor = CalendarWorkspaceStyle.CardBorderTop,
                cornerRadius = 12.dp,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        DesktopRecordGlyph(
                            kind = DesktopRecordGlyphKind.TASK_DIAMOND,
                            color = palette.primary,
                            modifier = Modifier.size(9.dp),
                        )
                        Text(
                            text = task?.title ?: "已有安排",
                            style = CalendarWorkspaceStyle.CardTitleStyle.copy(fontSize = 13.5.sp),
                            color = palette.ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        text = "${period(slot)}  ·  ${RecordTimeFormatter.formatDurationMillis(slot.plannedDurationMillis)}",
                        style = CalendarWorkspaceStyle.CardMetaStyle.copy(fontSize = 11.5.sp),
                        color = palette.muted,
                    )
                }
            }

            if (task != null && task.stages.isNotEmpty()) {
                StageBindingSection(
                    stages = task.stages,
                    selected = if (isDraft) milestones else slot.milestones,
                    editable = isDraft && editable && !slot.isLocked,
                    tagPrefix = "weekly-draft-stage",
                    onChange = { milestones = it },
                )
            }

            if (!editable || slot.isLocked) {
                controller.warnings[slot.id]?.let { warning ->
                    DesktopSubSurface(
                        modifier = Modifier.fillMaxWidth(),
                        backgroundColor = CalendarWorkspaceStyle.HighlightOngoingTint.copy(alpha = .55f),
                        borderColor = CalendarWorkspaceStyle.HighlightOngoing.copy(alpha = .24f),
                        cornerRadius = 10.dp,
                    ) {
                        Text(
                            text = warning,
                            color = palette.liveAccent,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                        )
                    }
                }
                if (editable) {
                    DesktopPillButton(
                        text = "解锁",
                        onClick = { controller.edit(slot, slot.copy(isLocked = false)) },
                        modifier = Modifier.fillMaxWidth().testTag("week-lock"),
                        tone = DesktopPillTone.SOFT,
                        padding = PaddingValues(vertical = 9.dp),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "日期与起止时间",
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        color = CalendarWorkspaceStyle.Muted,
                        fontWeight = FontWeight.SemiBold,
                    )
                    DesktopSubSurface(
                        modifier = Modifier.fillMaxWidth(),
                        backgroundColor = CalendarWorkspaceStyle.CardSurface,
                        borderColor = CalendarWorkspaceStyle.CardBorderTop,
                        cornerRadius = 11.dp,
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            DesktopPillButton(
                                text = "‹",
                                onClick = { date = date.minusDays(1) },
                                enabled = date > controller.form.day,
                                tone = DesktopPillTone.GHOST,
                                padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            )
                            Text(
                                text = "${date.monthValue} 月 ${date.dayOfMonth} 日   ${date.weekday()}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.ink,
                            )
                            DesktopPillButton(
                                text = "›",
                                onClick = { date = date.plusDays(1) },
                                enabled = date < controller.form.dates.last(),
                                tone = DesktopPillTone.GHOST,
                                padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DesktopSoftInput("开始", times.start, times::updateStart, Modifier.weight(1f), inputTag = "slot-start")
                        DesktopSoftInput("结束", times.end, times::updateEnd, Modifier.weight(1f), inputTag = "slot-end")
                        DesktopSoftInput("分钟", times.minutes, times::updateMinutes, Modifier.weight(.86f), inputTag = "slot-minutes")
                    }
                }
                if (feedback != null) {
                    DesktopSubSurface(
                        modifier = Modifier.fillMaxWidth(),
                        backgroundColor = CalendarWorkspaceStyle.HighlightOngoingTint.copy(alpha = .55f),
                        borderColor = CalendarWorkspaceStyle.HighlightOngoing.copy(alpha = .24f),
                        cornerRadius = 10.dp,
                    ) {
                        Text(
                            text = feedback,
                            color = palette.liveAccent,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .padding(horizontal = 11.dp, vertical = 8.dp)
                                .testTag("slot-feedback"),
                        )
                    }
                }
            }
        }

        if (editable && !slot.isLocked) {
            DesktopHairlineDivider()
            if (isDraft) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DesktopPillButton(
                        text = "删除时段",
                        onClick = { controller.edit(slot, null) },
                        modifier = Modifier.testTag("slot-delete"),
                        tone = DesktopPillTone.DANGER,
                        padding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                    )
                    DesktopPillButton(
                        text = "应用到草案",
                        onClick = { controller.edit(slot, requireNotNull(next)) },
                        modifier = Modifier.weight(1f).testTag("slot-apply"),
                        tone = DesktopPillTone.PRIMARY,
                        enabled = issue == null && next != null && next != slot,
                        padding = PaddingValues(vertical = 9.dp),
                    )
                }
            } else {
                DesktopPillButton(
                    text = "应用到草案",
                    onClick = { controller.edit(slot, requireNotNull(next)) },
                    modifier = Modifier.fillMaxWidth().testTag("slot-apply"),
                    tone = DesktopPillTone.PRIMARY,
                    enabled = issue == null && next != null && next != slot,
                    padding = PaddingValues(vertical = 9.dp),
                )
            }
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
