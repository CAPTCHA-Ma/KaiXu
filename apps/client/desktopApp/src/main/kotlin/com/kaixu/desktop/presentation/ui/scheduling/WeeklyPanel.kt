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

private data class WeekForm(
    val day: LocalDate, val days: Int = 7, val start: String = "09:00", val end: String = "18:00",
    val length: String = "45", val rest: String = "10", val pace: WeekPace = WeekPace.EARLY,
) {
    fun rules(): WeekRules {
        fun minute(text: String) = if (text == "24:00") 1440 else
            requireNotNull(clockMillis(text)) { "请输入完整时间。" }.div(MINUTE_MS).toInt()
        return WeekRules(day.toString(), days, minute(start), minute(end),
            length.toIntOrNull() ?: 0, rest.toIntOrNull() ?: -1, pace)
    }
}

private fun WeeklyPlan.form() = WeekForm(LocalDate.parse(rules.date), rules.days,
    minuteToClock(rules.from), endClock(rules.until), rules.block.toString(), rules.rest.toString(), rules.pace)

@Composable
internal fun WeeklyPanel(
    sources: LocalDataSources, sessions: WorkSessionUseCases,
    clock: () -> Long = System::currentTimeMillis, close: () -> Unit,
) {
    val p = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf<List<Task>?>(null) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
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
    var form by remember { mutableStateOf(WeekForm(dayOf(clock()))) }
    val plan = week
    val preview = comparison
    val rules = runCatching { form.rules() }.getOrNull()
    val dirty = rules != plan?.rules || selected != plan?.input?.tasks?.map { it.id }?.toSet()
    val problems = remember(plan) { plan?.violations().orEmpty() }
    val warnings = remember(plan) { plan?.lockWarnings().orEmpty() }
    val gaps = remember(plan) { plan?.input?.tasks.orEmpty().associate { it.id to requireNotNull(plan).workload(it) } }
    val shortDays = plan != null && plan.rules.until - plan.rules.from <= 180
    val slot = plan?.let { (it.proposed + it.existing).find { s -> s.id == active } }
    fun run(action: suspend () -> Unit) {
        if (busy) return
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
        tasks = rows
        selected = rows.take(12).mapTo(mutableSetOf()) { it.id }
        if (selected.isNotEmpty()) week = sessions.weekly.preview(selected, form.rules(), clock(), RecordZone)
    }
    LaunchedEffect(sources) { refresh() }
    fun restore(value: WeeklyPlan) {
        form = value.form()
        selected = value.input.tasks.mapTo(mutableSetOf()) { it.id }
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
    DesktopPanelSurface(modifier = Modifier.fillMaxSize().testTag("weekly-panel")) {
        Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DesktopPillButton(if (saved == 0 && !reviewing && preview == null) "退出" else "← 返回", { when { preview != null && plan != null -> restore(plan); reviewing -> reviewing = false; else -> close() } }, tone = DesktopPillTone.GHOST, enabled = !busy)
                Text(when { saved > 0 -> "已保存 $saved 项变更"; reviewing -> "确认变更"
                    preview != null -> "重算对比"; else -> "周计划" }, color = p.ink,
                    fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Spacer(Modifier.weight(1f))
                if (preview == null && !reviewing && saved == 0) {
                    DesktopPillButton("‹", { form = form.copy(day = form.day.minusDays(form.days.toLong())) }, enabled = !busy)
                    val end = form.day.plusDays(form.days - 1L)
                    val start = "${form.day.year} 年 ${form.day.monthValue} 月 ${form.day.dayOfMonth} 日"
                    val until = when {
                        form.days == 1 -> ""
                        end.year != form.day.year -> " – ${end.year} 年 ${end.monthValue} 月 ${end.dayOfMonth} 日"
                        end.month != form.day.month -> " – ${end.monthValue} 月 ${end.dayOfMonth} 日"
                        else -> " – ${end.dayOfMonth} 日"
                    }
                    Text(start + until,
                        color = p.ink, fontSize = 14.sp)
                    DesktopPillButton("›", { form = form.copy(day = form.day.plusDays(form.days.toLong())) }, enabled = !busy)
                    DesktopPillButton("可用时间", { settings = !settings }, Modifier.testTag("week-settings"), enabled = !busy)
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
                        if (missing > 0) Text("还差 ${durationLabel(missing.toLong())}", color = Color(0xFFAF4A12), fontSize = 13.sp)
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
            if (settings) WeekPreferences(form, !busy) { form = it }
            val rows = tasks
            if (rows.isNullOrEmpty()) {
                Text(if (busy) "读取任务中…" else "没有可排期的任务，请先创建未完成的任务。", color = p.muted)
                if (!busy) DesktopPillButton("重新读取", ::refresh)
                return@Column
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.width(226.dp).fillMaxHeight().testTag("week-task-rail")
                    .background(p.muted.copy(alpha = .046f), RoundedCornerShape(14.dp)).padding(12.dp)) {
                    val total = plan?.proposed.orEmpty().sumOf { (it.endsAt - it.startsAt) / MINUTE_MS }
                    Text("草案工时", color = p.muted, fontSize = 13.sp)
                    Text(durationLabel(total), Modifier.testTag("week-total").padding(top = 4.dp, bottom = 16.dp), color = p.ink,
                        fontSize = 22.sp, maxLines = 1, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("已选 ${selected.size} 项", color = p.muted, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text(if (selected.isNotEmpty()) "清空" else if (rows.size > 50) "选前 50 项" else "全选", Modifier.clickable(enabled = !busy) {
                            selected = if (selected.isEmpty()) rows.take(50).mapTo(mutableSetOf()) { it.id } else emptySet()
                        }.padding(5.dp), color = p.primary, fontSize = 13.sp)
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(rows, key = { it.id }) { task ->
                            val gap = gaps[task.id]?.takeIf { task.id in selected }
                            val due = task.deadlineDate ?: task.deadlineAt?.let(RecordZone::localDateOf)
                            val color = weekColor(rows.indexOf(task))
                            Row(Modifier.fillMaxWidth().testTag("week-focus-${task.id}").background(if (focused == task.id) color.copy(alpha = .09f) else Color.Transparent,
                                RoundedCornerShape(12.dp)).clickable {
                                focused = if (focused == task.id) null else task.id
                                active = null
                            }.padding(vertical = 9.dp)) {
                                Checkbox(task.id in selected, { checked ->
                                    selected = if (checked) selected + task.id else selected - task.id
                                }, Modifier.size(34.dp).testTag("week-task-${task.id}"), enabled = !busy && (task.id in selected || selected.size < 50),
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
                if (plan != null) Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (dirty) Text("条件已变更，重新计算后显示新方案", color = p.primary, fontSize = 13.sp)
                    val summary = shortDays && slot == null && !settings && !dirty
                    WeekTimeline(plan, rows, focused, active, warnings + problems,
                        if (summary) Modifier.weight(1.9f) else Modifier.weight(1f),
                        { active = it.id; focused = it.taskId }, ::edit)
                    if (summary) {
                        val pending = rows.filter { gaps[it.id]?.reason != null }
                        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            HorizontalDivider(color = p.muted.copy(alpha = .14f))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (pending.isEmpty()) "本周安排" else "还需安排", color = p.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Spacer(Modifier.weight(1f))
                                DesktopPillButton("调整可用时间", { settings = true }, tone = DesktopPillTone.SOFT)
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
                    if (slot != null) {
                        WeekInspector(plan, slot, rows, problems[slot.id] ?: warnings[slot.id], busy, ::edit) { active = null; focused = null }
                    } else {
                        val issue = problems.entries.firstOrNull()
                        if (issue != null) DesktopPillButton("处理冲突 · ${issue.value}", { active = issue.key })
                        else if (warnings.isNotEmpty()) DesktopPillButton("${warnings.size} 段锁定安排有冲突 · 查看",
                            { active = warnings.keys.first() })

                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (history.isEmpty() && plan != null) Text("${plan.rules.block} 分钟一段  ·  休息 ${plan.rules.rest} 分钟",
                    color = p.muted, fontSize = 12.sp)
                if (history.isNotEmpty()) DesktopPillButton("撤销", {
                    restore(history.last())
                    history = history.dropLast(1)
                }, Modifier.testTag("week-undo"), enabled = !busy)
                if (plan != null && dirty) DesktopPillButton("还原条件", { restore(plan) }, enabled = !busy)
                Spacer(Modifier.weight(1f))
                if (rules == null) Text(runCatching { form.rules() }.exceptionOrNull()?.message.orEmpty(), color = p.liveAccent)
                DesktopPillButton(if (busy) "计算中…" else "重新计算", {
                    run {
                        val fresh = load()
                        tasks = fresh
                        val next = sessions.weekly.preview(selected, requireNotNull(rules), clock(), RecordZone, plan)
                        settings = false
                        if (plan == null) restore(next) else comparison = next
                    }
                }, Modifier.testTag("week-replan"), enabled = !busy && rules != null && selected.size in 1..50)
                DesktopPillButton("核对安排", { reviewing = true },
                    Modifier.testTag("week-review"), DesktopPillTone.PRIMARY,
                    enabled = !busy && !dirty && problems.isEmpty() && plan.changes.size in 1..100)
            }
        }
    }
}

@Composable
private fun WeekPreferences(form: WeekForm, enabled: Boolean, update: (WeekForm) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DesktopPillButton("前一天", { update(form.copy(day = form.day.minusDays(1))) }, enabled = enabled)
        DesktopPillButton("后一天", { update(form.copy(day = form.day.plusDays(1))) }, enabled = enabled)
        listOf(1, 3, 7, 14).forEach { n ->
            DesktopPillButton("$n 天", { update(form.copy(days = n)) }, enabled = enabled,
                tone = if (n == form.days) DesktopPillTone.PRIMARY else DesktopPillTone.SECONDARY)
        }
        WeekPace.entries.forEach { mode ->
            DesktopPillButton(listOf("尽早完成", "分天均衡", "整段专注")[mode.ordinal],
                { update(form.copy(pace = mode)) }, Modifier.testTag("pace-$mode"), enabled = enabled,
                tone = if (mode == form.pace) DesktopPillTone.PRIMARY else DesktopPillTone.SECONDARY)
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        @Composable fun control(label: String, text: String, key: String, duration: Boolean, change: (String) -> Unit) {
            NumberControl(label, text, "week-$key", enabled, Modifier.width(182.dp), change, { step ->
                if (duration) change(((text.toIntOrNull() ?: 0) + step).coerceAtLeast(0).toString())
                else change(endClock((((clockMillis(text)?.div(MINUTE_MS)?.toInt() ?: 0) + step)).coerceIn(0, 1440)))
            }, duration)
        }
        control("每天开始", form.start, "start", false) { update(form.copy(start = it)) }
        control("每天结束", form.end, "end", false) { update(form.copy(end = it)) }
        control("每段上限 · 分", form.length, "length", true) { update(form.copy(length = it)) }
        control("休息 · 分", form.rest, "rest", true) { update(form.copy(rest = it)) }
    }
}
