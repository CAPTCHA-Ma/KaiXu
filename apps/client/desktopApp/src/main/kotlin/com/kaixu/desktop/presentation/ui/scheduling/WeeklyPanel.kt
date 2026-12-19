package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.tasks.*
import com.kaixu.domain.usecase.scheduling.*
import kotlinx.coroutines.*
import java.time.LocalDate

@Composable
internal fun WeeklyPanel(
    sources: LocalDataSources, sessions: WorkSessionUseCases,
    clock: () -> Long = System::currentTimeMillis, initialWorkspace: String? = null, close: () -> Unit,
) {
    val p = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf<List<Task>?>(null) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var choices by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var editingRange by remember { mutableStateOf(false) }
    var editingSlot by remember { mutableStateOf<WorkSession?>(null) }
    var focused by remember { mutableStateOf<String?>(null) }
    var active by remember { mutableStateOf<String?>(null) }
    var week by remember { mutableStateOf<WeeklyPlan?>(null) }
    var history by remember { mutableStateOf(emptyList<WeeklyPlan>()) }
    var comparison by remember { mutableStateOf<WeeklyPlan?>(null) }
    var reviewing by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(0) }
    val monday = dayOf(clock()).monday()
    var routine by remember(sources) { mutableStateOf<WeeklyRoutine?>(null) }
    var form by remember(sources) { mutableStateOf(WeekForm(monday)) }
    var beforeSettings by remember { mutableStateOf(form) }
    val plan = week
    val preview = comparison
    val validation = remember(form) { runCatching { form.rules() } }
    val rules = validation.getOrNull()
    val dirty = rules != plan?.rules || selected != plan?.input?.tasks?.map { it.id }?.toSet()
    val problems = remember(plan) { plan?.violations().orEmpty() }
    val warnings = remember(plan) { plan?.lockWarnings().orEmpty() }
    val gaps = remember(plan) { plan?.input?.tasks.orEmpty().associate { it.id to requireNotNull(plan).workload(it) } }
    val shortDays = plan != null && plan.rules.displayEnd - plan.rules.displayStart <= 180
    val slot = plan?.let { (it.proposed + it.existing).find { s -> s.id == active } }
    LaunchedEffect(slot, settings, editingRange) {
        if (slot != editingSlot || settings || editingRange) editingSlot = null
    }
    fun run(action: suspend () -> Unit) {
        if (busy || editingRange) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = (e as? IllegalArgumentException)?.message ?: "操作未完成，请刷新后重试。"
            } finally {
                busy = false
            }
        }
    }
    suspend fun load(): List<Task> {
        val spaces = sources.workspaces.listWorkspaces().mapTo(mutableSetOf()) { it.id }
        return sources.tasks.listTasks().filter { it.status != TaskStatus.COMPLETED &&
            (it.workspaceId == null || it.workspaceId in spaces) }
            .sortedWith(compareBy<Task> { it.deadlineDate ?: it.deadlineAt?.let(RecordZone::localDateOf) ?: "9999" }
                .thenByDescending { it.priority.ordinal }.thenBy { it.title })
    }
    fun refresh() = run {
        val rows = load()
        routine = sources.weeklyRoutine()
        form = form.period(form.day, form.days, routine)
        tasks = rows
        selected = form.suggest(rows, clock(), initialWorkspace, choices)
        if (rows.isNotEmpty()) week = sessions.weekly.preview(selected, form.rules(), clock(), RecordZone)
    }
    LaunchedEffect(sources) { refresh() }
    fun restore(value: WeeklyPlan) {
        val next = value.form()
        form = next.copy(custom = form.custom.filterKeys { it !in next.dates } + next.custom)
        selected = value.input.tasks.mapTo(mutableSetOf()) { it.id }
        choices = choices.filter { (id, checked) -> checked == (id in selected) }
        week = value
        focused = null
        error = null
        active = null
        comparison = null
        reviewing = false
    }
    fun change(value: WeeklyPlan) {
        if (plan != null && value != plan) history = (history + plan).takeLast(30)
        week = value
        error = null
    }
    fun edit(item: WorkSession, next: WorkSession?) {
        if (plan == null || busy) return
        try {
            change(plan.change(item, next))
        } catch (e: IllegalArgumentException) {
            error = e.message ?: "无法调整此时段。"
        }
    }
    fun openSettings() {
        beforeSettings = form
        settings = true
        error = null
    }
    fun cancelSettings() {
        form = beforeSettings
        settings = false
        error = null
    }
    fun replan(target: WeekForm = form, jump: Boolean = false) {
        run {
            val fresh = load()
            val now = clock()
            val changedDates = plan?.rules?.let { it.date != target.day.toString() || it.days != target.days } == true
            val ids = if (changedDates) target.suggest(fresh, now, initialWorkspace, choices)
                else fresh.filter { it.id in selected }.weekSelection(now)
            val next = sessions.weekly.preview(ids, target.rules(), now, RecordZone, plan)
            tasks = fresh
            settings = false
            if (plan == null || jump && !dirty && history.isEmpty() && plan.edits.isEmpty()) {
                restore(next)
            } else {
                comparison = next
            }
        }
    }
    fun navigate(date: LocalDate, count: Int) {
        val target = form.period(date, count, routine)
        if (target == form) return
        if (settings || tasks.isNullOrEmpty()) form = target else replan(target, jump = true)
    }
    DesktopPanelSurface(modifier = Modifier.fillMaxSize().testTag("weekly-panel")) {
        Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (editingRange) {
                WeekRangeEditor(form, { editingRange = false }) { start, days ->
                    editingRange = false
                    navigate(start, days)
                }
            } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val atOverview = saved == 0 && !reviewing && preview == null && !settings
                DesktopPillButton(if (atOverview) "退出" else "← 返回", {
                    when {
                        settings -> cancelSettings()
                        preview != null && plan != null -> restore(plan)
                        reviewing -> reviewing = false
                        else -> close()
                    }
                }, tone = DesktopPillTone.GHOST, enabled = !busy)
                Text(when { saved > 0 -> "已保存 $saved 项变更"; reviewing -> "确认变更"
                    preview != null -> "重算对比"; settings -> "可用时间"; else -> "周计划" }, color = p.ink,
                    fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Spacer(Modifier.weight(1f))
                if (preview != null) {
                    val target = preview.rules
                    Text("${target.date}   –   ${target.dates.last()}", color = p.muted, fontSize = 13.sp)
                }
                if (preview == null && !reviewing && saved == 0) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        @Composable fun jump(label: String, start: LocalDate, tag: String) {
                            val current = form.day == start && form.days == 7
                            DesktopPillButton(label, { navigate(start, 7) }, Modifier.testTag(tag),
                                if (current) DesktopPillTone.SOFT else DesktopPillTone.GHOST, enabled = !busy)
                        }
                        jump("本周", monday, "week-this")
                        jump("下周", monday.plusWeeks(1), "week-next")
                        DesktopPillButton("‹", { navigate(form.day.minusDays(form.days.toLong()), form.days) }, enabled = !busy)
                        val last = form.day.plusDays(form.days - 1L)
                        val start = "${form.day.year} 年 ${form.day.monthValue} 月 ${form.day.dayOfMonth} 日"
                        val until = when {
                            form.days == 1 -> ""
                            last.year != form.day.year -> " – ${last.year} 年 ${last.monthValue} 月 ${last.dayOfMonth} 日"
                            last.month != form.day.month -> " – ${last.monthValue} 月 ${last.dayOfMonth} 日"
                            else -> " – ${last.dayOfMonth} 日"
                        }
                        DesktopPillButton("$start$until  ▾", { editingRange = true }, Modifier.testTag("week-period"),
                            tone = DesktopPillTone.GHOST, enabled = !busy && editingSlot == null)
                        DesktopPillButton("›", { navigate(form.day.plusDays(form.days.toLong()), form.days) }, enabled = !busy)
                        if (!settings) DesktopPillButton("可用时间", ::openSettings,
                            Modifier.testTag("week-settings"), DesktopPillTone.SOFT, enabled = !busy && tasks != null)
                    }
                }
            }
            if (saved > 0) {
                Text(if (sources.sync == null) "已写入本机日历" else "已保存到本机并加入同步队列", color = p.muted)
                plan?.let { WeekDiff(it.changes, tasks ?: it.input.tasks, Modifier.weight(1f)) }
                return@Column
            }
            error?.let { Text(it, color = p.liveAccent, fontSize = 13.sp) }
            if (reviewing || preview != null) {
                val current = requireNotNull(plan)
                val diff = if (preview == null) current.changes else weekChanges(current.proposed, preview.proposed)
                WeekDiff(diff, (tasks.orEmpty() + current.input.tasks + preview?.input?.tasks.orEmpty()).distinctBy { it.id }, Modifier.weight(1f), compare = preview != null)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DesktopPillButton(if (reviewing) "返回草案" else "放弃重算", {
                        if (reviewing) reviewing = false else restore(current)
                    }, enabled = !busy)
                    Spacer(Modifier.weight(1f))
                    if (preview != null) {
                        val missing = preview.input.tasks.sumOf { preview.workload(it).missing ?: 0 }
                        val invalid = preview.violations().size
                        when {
                            invalid > 0 -> Text("$invalid 段需调整，解决后可保存", color = p.liveAccent, fontSize = 13.sp)
                            missing > 0 -> Text("还差 ${durationLabel(missing.toLong())}", color = Color(0xFFAF4A12), fontSize = 13.sp)
                        }
                    }
                    if (preview != null) DesktopPillButton("采用新方案", {
                        change(preview)
                        restore(preview)
                    }, Modifier.testTag("week-adopt"), DesktopPillTone.PRIMARY, enabled = !busy)
                    else DesktopPillButton("确认保存 ${diff.size} 项", {
                        run { saved = sessions.weekly.apply(current, clock()) }
                    }, Modifier.testTag("week-save"), DesktopPillTone.PRIMARY, enabled = !busy)
                }
                return@Column
            }
            HorizontalDivider(color = p.muted.copy(alpha = .14f))
            if (settings) {
                WeekPreferences(form, routine, !busy && !editingRange, Modifier.weight(1f), { value ->
                    run {
                        sources.saveWeeklyRoutine(value)
                        routine = value
                        // Future dates should use the new template rather than a cached copy.
                        form = form.copy(custom = form.custom.filterKeys { it in form.dates })
                        beforeSettings = beforeSettings.copy(custom = beforeSettings.custom.filterKeys { it in beforeSettings.dates })
                    }
                }) { form = it; error = null }
                HorizontalDivider(color = p.muted.copy(alpha = .12f))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (rules == null) Text(validation.exceptionOrNull()?.message.orEmpty(),
                        Modifier.weight(1f), color = p.liveAccent, fontSize = 13.sp)
                    else Spacer(Modifier.weight(1f))
                    DesktopPillButton("取消", ::cancelSettings, enabled = !busy && !editingRange)
                    if (tasks.isNullOrEmpty()) DesktopPillButton("完成设置", { settings = false },
                        tone = DesktopPillTone.PRIMARY, enabled = !busy && !editingRange && rules != null)
                    else DesktopPillButton(if (busy) "计算中…" else "重新计算", { replan() },
                        Modifier.testTag("week-replan"), DesktopPillTone.PRIMARY, enabled = !busy && !editingRange && rules != null)
                }
                return@Column
            }
            val rows = tasks
            if (rows.isNullOrEmpty()) {
                Text(if (busy) "读取任务中…" else "没有可排期的任务，请先创建未完成的任务。", color = p.muted)
                if (!busy) DesktopPillButton("重新读取", ::refresh)
                return@Column
            }
            val snapshotTime = plan?.input?.now ?: clock()
            val grouped = remember(rows, form.day, form.days, snapshotTime) {
                rows.groupBy { it.dueGroup(form, snapshotTime) }.toSortedMap(compareBy({ it == DueGroup.OVERDUE }, { it.ordinal }))
            }
            val eligible = grouped.filterKeys { it != DueGroup.OVERDUE }.values.flatten()
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.width(226.dp).fillMaxHeight().testTag("week-task-rail")
                    .background(p.muted.copy(alpha = .046f), RoundedCornerShape(14.dp)).padding(12.dp)) {
                    val total = plan?.proposed.orEmpty().sumOf { (it.endsAt - it.startsAt) / MINUTE_MS }
                    val booked = remember(plan) {
                        if (plan == null) 0L else {
                            val from = plan.zone.startOfDayMillis(plan.rules.date)
                            val until = plan.zone.startOfNextDayMillis(plan.rules.dates.last())
                            val included = plan.input.tasks.mapTo(hashSetOf()) { it.id }
                            plan.existing.filter { it.taskId in included && it.status != WorkSessionStatus.CANCELLED }
                                .sumOf { (minOf(it.endsAt, until) - maxOf(it.startsAt, from)).coerceAtLeast(0) / MINUTE_MS }
                        }
                    }
                    Text(if (booked > 0) "已排与草案合计" else "草案工时", color = p.muted, fontSize = 13.sp)
                    Text(durationLabel(booked + total), Modifier.testTag("week-total").padding(top = 4.dp, bottom = 16.dp), color = p.ink,
                        fontSize = 22.sp, maxLines = 1, fontWeight = FontWeight.Bold)
                    if (booked > 0) Text("已排 ${durationLabel(booked)} · 新增 ${durationLabel(total)}",
                        color = p.muted, fontSize = 12.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("已选 ${selected.size} 项", color = p.muted, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text(if (selected.isNotEmpty()) "清空" else if (eligible.size > 50) "选前 50 项" else "全选", Modifier.clickable(enabled = !busy && eligible.isNotEmpty()) {
                            selected = if (selected.isEmpty()) eligible.weekSelection(clock()) else emptySet()
                            choices = if (selected.isEmpty()) {
                                choices.filterValues { !it } + rows.filter { it.dueGroup(form, snapshotTime) == DueGroup.CURRENT }
                                    .associate { it.id to false }
                            } else selected.associateWith { true }
                        }.padding(5.dp), color = p.primary, fontSize = 13.sp)
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for ((group, members) in grouped) {
                            item { Text("${group.label}  ·  ${members.size}", Modifier.padding(top = 8.dp),
                                color = if (group == DueGroup.OVERDUE) p.liveAccent else p.muted, fontSize = 12.sp) }
                            items(members, key = { it.id }) { task ->
                                val gap = gaps[task.id]?.takeIf { task.id in selected }
                                val due = task.deadlineDate ?: task.deadlineAt?.let(RecordZone::localDateOf)
                                val color = weekColor(rows.indexOf(task))
                                Row(Modifier.fillMaxWidth().testTag("week-focus-${task.id}").background(if (focused == task.id) color.copy(alpha = .09f) else Color.Transparent,
                                    RoundedCornerShape(12.dp)).clickable {
                                    focused = if (focused == task.id) null else task.id
                                    active = null
                                }.padding(vertical = 9.dp)) {
                                    Checkbox(task.id in selected, { checked ->
                                        choices = choices + (task.id to checked)
                                        selected = if (checked) selected + task.id else selected - task.id
                                    }, Modifier.size(34.dp).testTag("week-task-${task.id}"), enabled = !busy && group != DueGroup.OVERDUE && (task.id in selected || selected.size < 50),
                                        colors = CheckboxDefaults.colors(checkedColor = color))
                                    Column(Modifier.weight(1f).padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(task.title, color = p.ink, fontWeight = FontWeight.SemiBold,
                                            fontSize = 14.sp, maxLines = if (focused == task.id) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                                        val need = gap?.load?.requiredMinutes ?: task.personalEstimate.minutes ?: task.estimatedMinutes
                                        val dueText = due?.let { LocalDate.parse(it) }?.let { "${it.monthValue}/${it.dayOfMonth} 截止" }
                                        Text(listOfNotNull(need?.let { durationLabel(it.toLong()) }, dueText).joinToString("   ·   "),
                                            color = p.muted, fontSize = 12.sp)
                                        if (gap != null && focused == task.id) {
                                            val load = gap.load
                                            val parts = listOf("需" to load.requiredMinutes, "已排" to load.scheduledMinutes,
                                                "草案" to load.draftMinutes, "缺口" to gap.missing)
                                            parts.chunked(2).forEach { line ->
                                                Row(Modifier.fillMaxWidth()) {
                                                    line.forEach { (label, value) ->
                                                        Text("$label ${value?.let { "${it}分" } ?: "—"}",
                                                            Modifier.weight(1f), color = p.ink, fontSize = 12.sp)
                                                    }
                                                }
                                            }
                                        }
                                        if (gap != null && gap.reason != null && (!shortDays || focused == task.id)) {
                                            Text((gap.missing?.let { "缺 $it 分 · " } ?: "") + gap.reason,
                                                color = Color(0xFFAF4A12), fontSize = 12.sp, lineHeight = 18.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (plan == null && !busy) {
                    Text("勾选任务后点「重新计算」，查看整周安排。", color = p.muted, fontSize = 13.sp)
                }
                if (plan != null) Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (selected.isEmpty()) Text("未选任务，可从左侧勾选或切换日期范围。", color = p.muted, fontSize = 13.sp)
                    else if (dirty) Text("条件已变更，重新计算后显示新方案", color = p.primary, fontSize = 13.sp)
                    val summary = shortDays && slot == null && !settings && !dirty
                    WeekTimeline(plan, rows, focused, active, warnings + problems,
                        if (summary) Modifier.weight(1.9f) else Modifier.weight(1f),
                        { active = it?.id; focused = it?.taskId },
                        { active = it.id; focused = it.taskId; editingSlot = it }, ::edit)
                    if (summary) {
                        val pending = rows.filter { gaps[it.id]?.reason != null }
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            HorizontalDivider(color = p.muted.copy(alpha = .14f))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (pending.isEmpty()) "本周安排" else "还需安排", color = p.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Spacer(Modifier.weight(1f))
                                DesktopPillButton("调整可用时间", ::openSettings, tone = DesktopPillTone.SOFT)
                            }
                            if (pending.isEmpty()) Text("已覆盖所选任务的剩余工时", color = p.muted, fontSize = 13.sp)
                            pending.forEach { task ->
                                val gap = gaps.getValue(task.id)
                                Row(Modifier.fillMaxWidth().clickable { focused = task.id }.padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                    Box(Modifier.size(9.dp).background(weekColor(rows.indexOf(task)), RoundedCornerShape(3.dp)))
                                    Text(task.title, Modifier.weight(1f), color = p.ink, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(gap.reason.orEmpty(), Modifier.weight(1.2f), color = p.muted, fontSize = 13.sp)
                                    Text(gap.missing?.let { durationLabel(it.toLong()) } ?: "未估时",
                                        color = Color(0xFFAF4A12), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                }
                            }
                        }
                    }
                    if (slot != null && !editingRange) {
                        if (editingSlot == slot) {
                            WeekTimeEditor(plan, slot, { editingSlot = null }) { next ->
                                edit(slot, next)
                                editingSlot = null
                            }
                        } else WeekInspector(plan, slot, rows, problems[slot.id] ?: warnings[slot.id], busy,
                            ::edit, { editingSlot = slot }) { active = null; focused = null }
                    } else {
                        val issue = problems.entries.firstOrNull()
                        if (issue != null) DesktopPillButton("处理冲突 · ${issue.value}", { active = issue.key })
                        else if (warnings.isNotEmpty()) DesktopPillButton("${warnings.size} 段锁定安排有冲突 · 查看",
                            { active = warnings.keys.first() })

                    }
                }
            }
            if (editingRange || (editingSlot != null && editingSlot == slot)) return@Column
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (history.isEmpty() && plan != null) Text("${plan.rules.block} 分钟一段  ·  休息 ${plan.rules.rest} 分钟",
                    color = p.muted, fontSize = 12.sp)
                if (history.isNotEmpty()) DesktopPillButton("撤销", {
                    restore(history.last())
                    history = history.dropLast(1)
                }, Modifier.testTag("week-undo"), enabled = !busy)
                if (choices.isNotEmpty()) DesktopPillButton("按截止日期选", {
                    choices = emptyMap()
                    selected = form.suggest(rows, clock(), initialWorkspace, choices)
                }, Modifier.testTag("week-reset-selection"), DesktopPillTone.GHOST, enabled = !busy)
                if (plan != null && dirty) DesktopPillButton("还原条件", { restore(plan) }, enabled = !busy)
                Spacer(Modifier.weight(1f))
                if (rules == null) Text(validation.exceptionOrNull()?.message.orEmpty(), color = p.liveAccent)
                DesktopPillButton(if (busy) "计算中…" else "重新计算", { replan() }, Modifier.testTag("week-replan"), enabled = !busy && !editingRange && rules != null && selected.size in 1..50)
                DesktopPillButton("核对安排", { reviewing = true },
                    Modifier.testTag("week-review"), DesktopPillTone.PRIMARY,
                    enabled = !busy && !editingRange && !dirty && problems.isEmpty() && plan.changes.size in 1..100)
            }
        }
    }
}
