package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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
                DesktopPillButton(if (saved > 0) "返回" else "退出", close, enabled = !busy)
                Text(when { saved > 0 -> "已保存 $saved 项变更"; reviewing -> "确认变更"
                    preview != null -> "重算对比"; else -> "周计划" }, color = p.ink,
                    fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Spacer(Modifier.weight(1f))
                if (preview == null && !reviewing && saved == 0) {
                    DesktopPillButton("‹", { form = form.copy(day = form.day.minusDays(form.days.toLong())) }, enabled = !busy)
                    Text("${form.day}  –  ${form.day.plusDays(form.days - 1L).toString().takeLast(5)}",
                        color = p.ink, fontSize = 14.sp)
                    DesktopPillButton("›", { form = form.copy(day = form.day.plusDays(form.days.toLong())) }, enabled = !busy)
                    DesktopPillButton("可用时间", { settings = !settings }, Modifier.testTag("week-settings"), enabled = !busy)
                }
            }
            if (saved > 0) {
                Text(if (sources.sync == null) "已写入本机日历" else "已保存到本机并加入同步队列", color = p.muted)
                plan?.let { WeekDiff(it.changes, it.input.tasks, Modifier.weight(1f)) }
                return@Column
            }
            error?.let { Text(it, color = p.liveAccent, fontSize = 13.sp) }
            if (reviewing || preview != null) {
                val current = requireNotNull(plan)
                val diff = if (preview == null) current.changes else weekChanges(current.proposed, preview.proposed)
                WeekDiff(diff, (current.input.tasks + preview?.input?.tasks.orEmpty()).distinctBy { it.id }, Modifier.weight(1f))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DesktopPillButton(if (reviewing) "返回草案" else "放弃重算", {
                        if (reviewing) reviewing = false else restore(current)
                    }, enabled = !busy)
                    Spacer(Modifier.weight(1f))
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
            if (settings) WeekPreferences(form, !busy) { form = it }
            val rows = tasks
            if (rows.isNullOrEmpty()) {
                Text(if (busy) "读取任务中…" else "没有可排期的任务，请先创建未完成的任务。", color = p.muted)
                if (!busy) DesktopPillButton("重新读取", ::refresh)
                return@Column
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.fillMaxWidth(.29f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("待办任务   ${selected.size}/${rows.size}", color = p.muted, fontSize = 13.sp)
                        Spacer(Modifier.weight(1f))
                        Text(if (selected.isEmpty()) "全选" else "清空", Modifier.clickable(enabled = !busy) {
                            selected = if (selected.isEmpty()) rows.take(50).mapTo(mutableSetOf()) { it.id } else emptySet()
                        }.padding(5.dp), color = p.primary, fontSize = 13.sp)
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(rows, key = { it.id }) { task ->
                            val target = plan?.input?.tasks?.find { it.id == task.id }
                            val gap = remember(plan, target) { target?.let { plan?.workload(it) } }
                            val due = task.deadlineDate ?: task.deadlineAt?.let(RecordZone::localDateOf)
                            val color = weekColor(rows.indexOf(task))
                            Row(Modifier.fillMaxWidth().background(if (focused == task.id) p.primarySoft else color.copy(alpha = 0f),
                                RoundedCornerShape(12.dp)).clickable {
                                focused = if (focused == task.id) null else task.id
                                active = null
                            }.padding(vertical = 9.dp)) {
                                Checkbox(task.id in selected, { checked ->
                                    selected = if (checked) selected + task.id else selected - task.id
                                }, Modifier.size(34.dp).testTag("week-task-${task.id}"), enabled = !busy,
                                    colors = CheckboxDefaults.colors(checkedColor = color))
                                Column(Modifier.weight(1f).padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text(task.title, color = p.ink, fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val covered = gap?.load?.scheduledMinutes ?: 0L
                                    val need = gap?.load?.requiredMinutes ?: task.personalEstimate.minutes ?: task.estimatedMinutes
                                    val added = plan?.proposed.orEmpty().filter { it.taskId == task.id }
                                        .sumOf { (it.endsAt - it.startsAt) / MINUTE_MS }
                                    Text(listOfNotNull(due?.takeLast(5)?.plus(" 截止"), need?.let { "需 $it 分" },
                                        if (covered > 0) "已排 $covered 分" else null,
                                        if (added > 0) "草案 $added 分" else null).joinToString(" · "),
                                        color = p.muted, fontSize = 12.sp)
                                    if (gap != null && gap.reason != null) {
                                        Text((gap.missing?.let { "缺 $it 分 · " } ?: "") + gap.reason,
                                            color = p.liveAccent, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
                if (plan != null) Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val minutes = plan.proposed.sumOf { (it.endsAt - it.startsAt) / MINUTE_MS }
                        Text("新增 $minutes 分钟", color = p.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.weight(1f))
                        Text("灰色为已有日程  ·  点击日期展开  ·  拖动草案改期", color = p.muted, fontSize = 12.sp)
                    }
                    WeekTimeline(plan, rows, focused, active, warnings + problems, Modifier.weight(1f),
                        { active = it.id; focused = it.taskId }, ::edit)
                    if (slot != null) {
                        WeekInspector(plan, slot, rows, problems[slot.id] ?: warnings[slot.id], busy, ::edit)
                    } else {
                        val issue = problems.entries.firstOrNull()
                        if (issue != null) DesktopPillButton("处理冲突 · ${issue.value}", { active = issue.key })
                        else if (warnings.isNotEmpty()) DesktopPillButton("${warnings.size} 段锁定安排有冲突 · 查看",
                            { active = warnings.keys.first() })
                        else Text(if (dirty) "条件已变更，重算后核对新安排" else
                            "每天 ${endClock(plan.rules.from)} – ${endClock(plan.rules.until)}   ·   每段最多 ${plan.rules.block} 分   ·   休息 ${plan.rules.rest} 分",
                            color = p.muted, fontSize = 13.sp)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
                DesktopPillButton("核对 ${plan?.changes?.size ?: 0} 项", { reviewing = true },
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
