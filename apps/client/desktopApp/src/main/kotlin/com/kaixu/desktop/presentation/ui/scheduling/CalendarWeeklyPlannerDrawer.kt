package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.usecase.scheduling.*
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 日程页内嵌智能周排程控制器：
 * 在不卸载日历画布、不破坏滚动与筛选状态的前提下，维护排程配置（含自然周与个人作息模板）、任务勾选、重算对比与实时日历预览数据。
 */
internal class CalendarWeeklyPlannerController(
    private val scope: CoroutineScope,
    private val sources: LocalDataSources,
    private val sessions: WorkSessionUseCases,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var tasks by mutableStateOf<List<Task>?>(null)
        private set
    private var choices = emptyMap<String, Boolean>()
    var selected by mutableStateOf(emptySet<String>())
        private set
    var focused by mutableStateOf<String?>(null)
    var active by mutableStateOf<String?>(null)
    var plan by mutableStateOf<WeeklyPlan?>(null)
        private set
    var history by mutableStateOf<List<WeeklyPlan>>(emptyList())
        private set
    var comparison by mutableStateOf<WeeklyPlan?>(null)
        private set
    var reviewing by mutableStateOf(false)
    var settingsOpen by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set
    var savedCount by mutableStateOf(0)
        private set
    var routine by mutableStateOf<WeeklyRoutine?>(null)
        private set
    var form by mutableStateOf(WeekForm(dayOf(clock()).monday()))
        private set

    val rules: WeekRules?
        get() = runCatching { form.rules() }.getOrNull()

    val rulesError: String?
        get() = runCatching { form.rules() }.exceptionOrNull()?.message

    val dirty: Boolean
        get() = rules != plan?.rules || selected != plan?.input?.tasks?.map { it.id }?.toSet()

    val displayedPlan: WeeklyPlan?
        get() = comparison ?: plan

    val problems: Map<String, String>
        get() = plan?.violations().orEmpty()

    val warnings: Map<String, String>
        get() = plan?.lockWarnings().orEmpty()

    val activeSlot: WorkSession?
        get() = plan?.let { p -> (p.proposed + p.existing).find { it.id == active } }

    fun open(anchorDate: String) {
        val today = dayOf(clock())
        val parsed = runCatching { LocalDate.parse(anchorDate) }.getOrDefault(today)
        choices = emptyMap()
        form = WeekForm(day = parsed.monday())
        focused = null
        active = null
        history = emptyList()
        comparison = null
        reviewing = false
        settingsOpen = true
        error = null
        savedCount = 0
        refresh()
    }

    fun reset() {
        focused = null
        active = null
        plan = null
        history = emptyList()
        comparison = null
        reviewing = false
        settingsOpen = true
        error = null
        savedCount = 0
    }

    fun saveRoutine(value: WeeklyRoutine?) = run {
        sources.saveWeeklyRoutine(value)
        routine = value
    }

    fun navigatePeriod(first: LocalDate, count: Int) {
        updateForm(form.period(first, count, routine))
    }

    fun updateForm(next: WeekForm) {
        if (next.day != form.day || next.days != form.days) {
            active = null
            focused = null
            selected = next.suggest(tasks.orEmpty(), clock(), null, choices)
        }
        form = next
    }

    fun choose(id: String, checked: Boolean) {
        choices = choices + (id to checked)
        selected = if (checked) selected + id else selected - id
    }

    fun toggleAll() {
        if (selected.isEmpty()) {
            selected = tasks.orEmpty().take(50).mapTo(mutableSetOf()) { it.id }
            choices = selected.associateWith { true }
        } else {
            choices = choices.filterValues { !it } + selected.associateWith { false }
            selected = emptySet()
        }
    }

    private fun run(action: suspend () -> Unit) {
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

    private suspend fun loadTasks(): List<Task> {
        val spaces = sources.workspaces.listWorkspaces().mapTo(mutableSetOf()) { it.id }
        return sources.tasks.listTasks()
            .filter { it.status != TaskStatus.COMPLETED && (it.workspaceId == null || it.workspaceId in spaces) }
            .sortedWith(
                compareBy<Task> { it.deadlineDate ?: it.deadlineAt?.let(RecordZone::localDateOf) ?: "9999" }
                    .thenByDescending { it.priority.ordinal }
                    .thenBy { it.title },
            )
    }

    fun refresh() = run {
        val rows = loadTasks()
        routine = sources.weeklyRoutine()
        form = form.period(form.day, form.days, routine)
        tasks = rows
        selected = form.suggest(rows, clock(), null, choices)
        plan = if (selected.isNotEmpty()) {
            sessions.weekly.preview(selected, form.rules(), clock(), RecordZone)
        } else {
            null
        }
    }

    fun restore(value: WeeklyPlan) {
        val next = value.form()
        form = next.copy(custom = form.custom.filterKeys { it !in next.dates } + next.custom)
        selected = value.input.tasks.mapTo(mutableSetOf()) { it.id }
        choices = choices.filter { (id, checked) -> checked == (id in selected) }
        plan = value
        focused = null
        active = null
        comparison = null
        reviewing = false
        error = null
    }

    private fun pushChange(value: WeeklyPlan) {
        val current = plan
        if (current != null && value != current) {
            history = (history + current).takeLast(30)
        }
        plan = value
        error = null
    }

    fun edit(item: WorkSession, next: WorkSession?) {
        val current = plan ?: return
        if (busy) return
        try {
            pushChange(current.change(item, next))
            if (next == null) active = null
        } catch (e: IllegalArgumentException) {
            error = e.message ?: "无法调整此时段。"
        }
    }

    fun selectPreviewSession(sessionId: String) {
        val current = plan ?: return
        val slot = (current.proposed + current.existing).find { it.id == sessionId } ?: return
        active = slot.id
        focused = slot.taskId
        if (reviewing) reviewing = false
    }

    fun undo() {
        val previous = history.lastOrNull() ?: return
        restore(previous)
        history = history.dropLast(1)
    }

    fun recalculate() {
        val validRules = rules ?: return
        if (selected.size !in 1..50) return
        run {
            val fresh = loadTasks()
            tasks = fresh
            val next = sessions.weekly.preview(selected, validRules, clock(), RecordZone, plan)
            if (plan == null) restore(next) else comparison = next
        }
    }

    fun adoptComparison() {
        val next = comparison ?: return
        pushChange(next)
        restore(next)
    }

    fun applyPlan(onApplied: () -> Unit) {
        val current = plan ?: return
        run {
            savedCount = sessions.weekly.apply(current, clock())
            reviewing = false
            comparison = null
            onApplied()
        }
    }

    fun buildPreviewOverlay(liveAccent: Color, subtleColor: Color): Pair<List<CalendarPreviewSessionItem>, Set<String>> {
        // Do not project a stale draft onto a different calendar period.
        if (savedCount > 0 || (dirty && comparison == null)) {
            return emptyList<CalendarPreviewSessionItem>() to emptySet()
        }
        val activePlan = displayedPlan ?: return emptyList<CalendarPreviewSessionItem>() to emptySet()
        val rows = tasks.orEmpty()
        val draftIds = activePlan.proposed.mapTo(hashSetOf()) { it.id }
        val issues = activePlan.lockWarnings() + activePlan.violations()
        val superseded = buildSet {
            activePlan.input.sessions.forEach { add(it.id) }
            activePlan.visible.forEach { add(it.id) }
        }
        val items = activePlan.visible.map { slot ->
            val taskIndex = rows.indexOfFirst { it.id == slot.taskId }
            val taskTitle = rows.getOrNull(taskIndex)?.title ?: "已有安排"
            val isDraft = slot.id in draftIds
            val warning = issues[slot.id]
            val accent = when {
                warning != null -> liveAccent
                !isDraft -> subtleColor
                else -> weekColor(taskIndex)
            }
            CalendarPreviewSessionItem(
                sessionId = slot.id,
                taskId = slot.taskId,
                title = if (slot.isLocked) "锁 · $taskTitle" else taskTitle,
                startsAt = slot.startsAt,
                endsAt = slot.endsAt,
                accent = accent,
                isDraft = isDraft,
                isLocked = slot.isLocked,
                isDimmed = focused != null && slot.taskId != focused,
                warning = warning,
            )
        }
        return items to superseded
    }
}

/**
 * 复用日程右侧抽屉面板呈现的智能周排程工作台：
 * 保持与新建事项抽屉一致的间距、轻灰雾面控件、胶囊按钮与吸底操作区。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CalendarWeeklyPlannerDrawer(
    controller: CalendarWeeklyPlannerController,
    accountSync: Boolean,
    onExit: () -> Unit,
    onNavigateToDate: (String) -> Unit,
) {
    val palette = currentKaiXuPalette
    val plan = controller.plan
    val preview = controller.comparison
    val rows = controller.tasks
    val problems = controller.problems
    val warnings = controller.warnings
    val slot = controller.activeSlot
    val dirty = controller.dirty
    var editingRange by remember(controller.form.day, controller.form.days) { mutableStateOf(false) }
    val gaps = remember(plan) {
        plan?.input?.tasks.orEmpty().associate { it.id to requireNotNull(plan).workload(it) }
    }
    val totalMinutes = remember(plan, preview) {
        (preview ?: plan)?.proposed.orEmpty().sumOf { (it.endsAt - it.startsAt) / MINUTE_MS }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("weekly-panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 顶栏导航：与 InlineEditorContent 保持一致的「← 返回/退出」胶囊行
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val backLabel = when {
                controller.savedCount > 0 -> "退出"
                preview != null -> "放弃重算"
                controller.reviewing -> "返回草案"
                else -> "退出"
            }
            DesktopPillButton(
                text = backLabel,
                onClick = {
                    when {
                        preview != null && plan != null -> controller.restore(plan)
                        controller.reviewing -> controller.reviewing = false
                        else -> onExit()
                    }
                },
                tone = DesktopPillTone.GHOST,
                enabled = !controller.busy,
                padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                modifier = Modifier.testTag("week-exit"),
                leading = { CalendarArrowGlyph(forward = false, color = palette.muted, modifier = Modifier.size(12.dp)) },
            )
            Spacer(Modifier.weight(1f))
            if (preview == null && !controller.reviewing && controller.savedCount == 0) {
                DesktopPillButton(
                    text = if (controller.settingsOpen) "收起配置" else "展开配置",
                    onClick = { controller.settingsOpen = !controller.settingsOpen },
                    tone = if (controller.settingsOpen) DesktopPillTone.GHOST else DesktopPillTone.SOFT,
                    enabled = !controller.busy,
                    padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    modifier = Modifier.testTag("week-settings"),
                )
            }
        }

        // 标题与草案工时摘要
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = when {
                    controller.savedCount > 0 -> "已应用 ${controller.savedCount} 项安排"
                    controller.reviewing -> "核对排程变更"
                    preview != null -> "重算方案对比"
                    else -> "智能周排程"
                },
                style = CalendarWorkspaceStyle.HeaderTitleStyle.copy(fontSize = 17.sp),
                color = palette.ink,
                modifier = Modifier.weight(1f),
            )
            if (plan != null && controller.savedCount == 0 && (!dirty || preview != null)) {
                DesktopStatusBadge(
                    text = "草案 ${durationLabel(totalMinutes)}",
                    backgroundColor = palette.primarySoft,
                    contentColor = palette.primary,
                    borderColor = palette.primaryBorder,
                    modifier = Modifier.testTag("week-total"),
                )
            }
        }

        controller.error?.let { err ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.liveTint)
                    .border(1.dp, palette.liveAccent.copy(alpha = .28f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
            ) {
                Text(err, color = palette.liveAccent, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }

        // 状态 1：已保存结果态
        if (controller.savedCount > 0) {
            Text(
                text = if (!accountSync) "已写入本机日历，左侧时间网格已同步更新。" else "已保存到本机并加入账号同步队列。",
                color = palette.muted,
                fontSize = 12.5.sp,
            )
            plan?.let {
                WeekDiff(it.changes, rows ?: it.input.tasks, Modifier.weight(1f))
            }
            DesktopHairlineDivider()
            DesktopPillButton(
                text = "完成并返回日程",
                onClick = onExit,
                tone = DesktopPillTone.PRIMARY,
                modifier = Modifier.fillMaxWidth(),
                padding = PaddingValues(vertical = 10.dp),
            )
            return@Column
        }

        // 状态 2：重算对比态 或 确认应用核对态（原地展示在右侧面板，左侧日历实时预览对应方案！）
        if ((controller.reviewing || preview != null) && plan != null) {
            val diff = if (preview == null) plan.changes else weekChanges(plan.proposed, preview.proposed)
            val allTasks = (rows.orEmpty() + plan.input.tasks + preview?.input?.tasks.orEmpty()).distinctBy { it.id }
            WeekDiff(diff, allTasks, Modifier.weight(1f), compare = preview != null)
            DesktopHairlineDivider()
            if (preview != null) {
                val missing = preview.input.tasks.sumOf { preview.workload(it).missing ?: 0 }
                if (missing > 0) {
                    Text("新方案仍有 ${durationLabel(missing.toLong())} 未排满", color = palette.sharedAccent, fontSize = 12.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DesktopPillButton(
                    text = if (controller.reviewing) "返回调整" else "放弃重算",
                    onClick = {
                        if (controller.reviewing) controller.reviewing = false
                        else controller.restore(plan)
                    },
                    tone = DesktopPillTone.SECONDARY,
                    enabled = !controller.busy,
                    modifier = Modifier.weight(1f),
                    padding = PaddingValues(vertical = 9.dp),
                )
                if (preview != null) {
                    DesktopPillButton(
                        text = "采用新方案",
                        onClick = controller::adoptComparison,
                        tone = DesktopPillTone.PRIMARY,
                        enabled = !controller.busy,
                        modifier = Modifier.weight(1f).testTag("week-adopt"),
                        padding = PaddingValues(vertical = 9.dp),
                    )
                } else {
                    DesktopPillButton(
                        text = if (controller.busy) "应用中…" else "确认应用 ${diff.size} 项",
                        onClick = { controller.applyPlan {} },
                        tone = DesktopPillTone.PRIMARY,
                        enabled = !controller.busy,
                        modifier = Modifier.weight(1f).testTag("week-save"),
                        padding = PaddingValues(vertical = 9.dp),
                    )
                }
            }
            return@Column
        }

        // 状态 3：主排程态（选中块微调置顶 + 统一可滚动区承载默认展开的排程配置与任务勾选清单）
        if (dirty) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.primarySoft)
                    .border(1.dp, palette.primaryBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text("排程条件已变更，点击下方「重新计算」更新左侧预览", color = palette.primary, fontSize = 11.5.sp)
            }
        }

        // 选中左侧预览块时的就地微调卡（保持置顶，点击左侧任意草案块即可立即可见）
        if (slot != null && plan != null && !dirty && !editingRange) {
            var editingTime by remember(slot) { mutableStateOf(false) }
            if (editingTime) {
                WeekTimeEditor(plan, slot, { editingTime = false }) { next ->
                    controller.edit(slot, next)
                    editingTime = false
                }
                return@Column
            }
            DesktopSubSurface(
                modifier = Modifier.fillMaxWidth(),
                backgroundColor = palette.primarySoft.copy(alpha = .5f),
                borderColor = palette.primaryBorder,
            ) {
                Box(Modifier.padding(10.dp)) {
                    WeekInspector(
                        plan = plan,
                        slot = slot,
                        tasks = rows.orEmpty(),
                        problem = problems[slot.id] ?: warnings[slot.id],
                        busy = controller.busy,
                        edit = controller::edit,
                        editTime = { editingTime = true },
                        close = {
                            controller.active = null
                            controller.focused = null
                        },
                    )
                }
            }
        } else {
            val issue = problems.entries.firstOrNull()
            if (issue != null) {
                DesktopPillButton(
                    text = "处理冲突 · ${issue.value}",
                    onClick = { controller.selectPreviewSession(issue.key) },
                    tone = DesktopPillTone.DANGER,
                    modifier = Modifier.fillMaxWidth(),
                    padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                )
            } else if (warnings.isNotEmpty()) {
                DesktopPillButton(
                    text = "${warnings.size} 段锁定安排有冲突 · 点击查看",
                    onClick = { controller.selectPreviewSession(warnings.keys.first()) },
                    tone = DesktopPillTone.SOFT,
                    modifier = Modifier.fillMaxWidth(),
                    padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        if (editingRange) {
            WeekRangeEditor(controller.form, { editingRange = false }, compact = true) { first, days ->
                editingRange = false
                controller.navigatePeriod(first, days)
                onNavigateToDate(first.toString())
            }
            return@Column
        }

        // 统一垂直滚动区：排程配置默认直接清晰展示在顶部，任务选择清单紧随其后，互不挤压
        val listState = rememberLazyListState()
        Box(Modifier.weight(1f).fillMaxWidth().testTag("week-task-rail")) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(end = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "week-preferences-section") {
                    if (controller.settingsOpen) {
                        InlineWeekPreferencesCard(
                            form = controller.form,
                            routine = controller.routine,
                            enabled = !controller.busy,
                            onSaveRoutine = controller::saveRoutine,
                            onEditRange = { editingRange = true },
                            onNavigatePeriod = { first, count ->
                                controller.navigatePeriod(first, count)
                                onNavigateToDate(first.toString())
                            },
                            onChange = { next ->
                                val dayChanged = next.day != controller.form.day
                                controller.updateForm(next)
                                if (dayChanged) onNavigateToDate(next.day.toString())
                            },
                        )
                    } else {
                        InlineWeekPreferencesSummaryBar(
                            form = controller.form,
                            onExpand = { controller.settingsOpen = true },
                        )
                    }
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
                                    text = if (controller.busy) "正在读取可排期任务…" else "暂无未完成的待排任务",
                                    color = palette.muted,
                                    fontSize = 13.sp,
                                )
                                if (!controller.busy) {
                                    DesktopPillButton("重新读取", controller::refresh, tone = DesktopPillTone.SOFT)
                                }
                            }
                        }
                    }
                } else {
                    item(key = "week-tasks-header") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "选择排期任务（已选 ${controller.selected.size}/${rows.size}）",
                                color = palette.ink,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = if (controller.selected.isNotEmpty()) "清空" else if (rows.size > 50) "选前 50 项" else "全选",
                                color = palette.primary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(enabled = !controller.busy) {
                                        controller.toggleAll()
                                    }
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                            )
                        }
                    }
                    items(rows, key = { it.id }) { task ->
                        val isSelected = task.id in controller.selected
                        val isFocused = controller.focused == task.id
                        val gap = gaps[task.id]?.takeIf { isSelected }
                        val due = task.deadlineDate ?: task.deadlineAt?.let(RecordZone::localDateOf)
                        val color = weekColor(rows.indexOf(task))
                        val cardBg by animateColorAsState(
                            targetValue = if (isFocused) color.copy(alpha = .09f) else DesktopSurfaceTokens.SubCardBg,
                            animationSpec = DesktopSurfaceTokens.colorTween(150),
                            label = "week-task-bg-${task.id}",
                        )
                        val cardBorder by animateColorAsState(
                            targetValue = if (isFocused) color.copy(alpha = .45f) else DesktopSurfaceTokens.SubCardBorder,
                            animationSpec = DesktopSurfaceTokens.colorTween(150),
                            label = "week-task-bd-${task.id}",
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("week-focus-${task.id}")
                                .clip(RoundedCornerShape(12.dp))
                                .background(cardBg)
                                .border(1.dp, cardBorder, RoundedCornerShape(12.dp))
                                .clickable {
                                    controller.focused = if (isFocused) null else task.id
                                    controller.active = null
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { checked ->
                                    controller.choose(task.id, checked)
                                },
                                modifier = Modifier.size(28.dp).testTag("week-task-${task.id}"),
                                enabled = !controller.busy && (isSelected || controller.selected.size < 50),
                                colors = CheckboxDefaults.colors(checkedColor = color),
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(Modifier.size(7.dp).background(color, CircleShape))
                                    Text(
                                        text = task.title,
                                        color = palette.ink,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        maxLines = if (isFocused) Int.MAX_VALUE else 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                val need = gap?.load?.requiredMinutes ?: task.personalEstimate.minutes ?: task.estimatedMinutes
                                val dueText = due?.let { LocalDate.parse(it) }?.let { "${it.monthValue}/${it.dayOfMonth} 截止" }
                                Text(
                                    text = listOfNotNull(need?.let { durationLabel(it.toLong()) }, dueText).joinToString("  ·  ").ifEmpty { "未估时" },
                                    color = palette.muted,
                                    fontSize = 11.5.sp,
                                )
                                if (gap != null && isFocused) {
                                    val load = gap.load
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("需 ${load.requiredMinutes ?: "—"}分", color = palette.ink, fontSize = 11.sp)
                                        Text("已排 ${load.scheduledMinutes}分", color = palette.muted, fontSize = 11.sp)
                                        Text("草案 ${load.draftMinutes}分", color = palette.primary, fontSize = 11.sp)
                                        Text("缺口 ${gap.missing ?: 0}分", color = if ((gap.missing ?: 0) > 0) palette.sharedAccent else palette.sessionAccent, fontSize = 11.sp)
                                    }
                                }
                                if (gap?.reason != null) {
                                    Text(
                                        text = (gap.missing?.let { "缺 $it 分 · " } ?: "") + gap.reason,
                                        color = palette.sharedAccent,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                    )
                                }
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

        // 吸底操作栏（与日程右侧抽屉「取消 | 确认添加」保持完全一致）
        DesktopHairlineDivider()
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            if (!controller.busy && !rows.isNullOrEmpty() && controller.rulesError == null && dirty) {
                Text(
                    if (controller.selected.isEmpty()) "未选任务，可切换日期或手动勾选" else "点击重新计算，预览当前选择",
                    color = palette.muted, fontSize = 12.sp,
                )
            }
            if (controller.history.isNotEmpty() || (plan != null && dirty) || controller.rulesError != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (controller.history.isNotEmpty()) {
                        DesktopPillButton(
                            text = "撤销",
                            onClick = controller::undo,
                            tone = DesktopPillTone.GHOST,
                            enabled = !controller.busy,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                            modifier = Modifier.testTag("week-undo"),
                        )
                    }
                    if (plan != null && dirty) {
                        DesktopPillButton(
                            text = "还原条件",
                            onClick = { controller.restore(plan) },
                            tone = DesktopPillTone.GHOST,
                            enabled = !controller.busy,
                            padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                    controller.rulesError?.let {
                        Text(it, color = palette.liveAccent, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else if (plan != null) {
                Text(
                    text = "${plan.rules.block} 分钟/段 · 间隔 ${plan.rules.rest} 分钟 · 点击左侧草案块可微调",
                    color = palette.subtle,
                    fontSize = 11.sp,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DesktopPillButton(
                    text = if (controller.busy) "计算中…" else "重新计算",
                    onClick = controller::recalculate,
                    tone = if (dirty) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY,
                    enabled = !controller.busy && controller.rules != null && controller.selected.size in 1..50,
                    modifier = Modifier.weight(1f).testTag("week-replan"),
                    padding = PaddingValues(vertical = 9.dp),
                )
                DesktopPillButton(
                    text = "核对并应用",
                    onClick = { controller.reviewing = true },
                    tone = DesktopPillTone.PRIMARY,
                    enabled = !controller.busy && !dirty && problems.isEmpty() && plan != null && plan.changes.size in 1..100,
                    modifier = Modifier.weight(1f).testTag("week-review"),
                    padding = PaddingValues(vertical = 9.dp),
                )
            }
        }
    }
}

@Composable
private fun InlineWeekPreferencesSummaryBar(
    form: WeekForm,
    onExpand: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val paceLabel = when (form.pace) {
        WeekPace.EARLY -> "尽早完成"
        WeekPace.EVEN -> "分天均衡"
        WeekPace.FOCUS -> "整段专注"
    }
    val endDay = form.day.plusDays(form.days - 1L)
    val range = if (form.days == 1) "${form.day.monthValue}/${form.day.dayOfMonth}"
    else "${form.day.monthValue}/${form.day.dayOfMonth}–${endDay.monthValue}/${endDay.dayOfMonth}"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(DesktopSurfaceTokens.SubCardBg)
            .border(1.dp, DesktopSurfaceTokens.SubCardBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onExpand)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("排程配置", color = palette.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            Text(
                text = "$range（${form.days}天）· $paceLabel · ${form.common.start}–${form.common.end} · ${form.length}分/段",
                color = palette.muted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text("展开", color = palette.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineWeekPreferencesCard(
    form: WeekForm,
    routine: WeeklyRoutine?,
    enabled: Boolean,
    onSaveRoutine: (WeeklyRoutine?) -> Unit,
    onNavigatePeriod: (LocalDate, Int) -> Unit,
    onEditRange: () -> Unit,
    onChange: (WeekForm) -> Unit,
) {
    val palette = currentKaiXuPalette
    val startDay = form.day
    val endDay = startDay.plusDays(form.days - 1L)
    val thisMonday = LocalDate.now().monday()
    val rangeText = if (form.days == 1) {
        "${startDay.monthValue}月${startDay.dayOfMonth}日 ${startDay.weekday()}"
    } else {
        "${startDay.monthValue}/${startDay.dayOfMonth} – ${endDay.monthValue}/${endDay.dayOfMonth}"
    }
    val paceHint = when (form.pace) {
        WeekPace.EARLY -> "优先占满最早可用空档，尽快清空截止压力"
        WeekPace.EVEN -> "按天均匀分配工作量，避免单日过载"
        WeekPace.FOCUS -> "尽量合并为更连贯的专注块，减少切换"
    }
    val hasWeekendHours = form.dates.any { it.dayOfWeek.value > 5 && form.hours(it).isNotEmpty() }
    val customDayCount = form.dates.count { it in form.custom }
    DesktopSubSurface(
        modifier = Modifier.fillMaxWidth().testTag("week-config-card"),
        backgroundColor = DesktopSurfaceTokens.SubCardBg,
        borderColor = DesktopSurfaceTokens.SubCardBorder,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("排程配置", color = palette.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                DesktopStatusBadge(
                    text = "${form.common.start}–${form.common.end} · ${form.length}分/段",
                    backgroundColor = Color.White,
                    contentColor = palette.muted,
                    borderColor = DesktopSurfaceTokens.SubCardBorder,
                )
            }

            // 1. 排程区间与跨度（支持自然周快捷切周 + 自定义跨度）
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("排程区间与跨度", color = palette.muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    DesktopChoicePill(
                        label = "本周",
                        selected = form.day == thisMonday && form.days == 7,
                        onClick = { onNavigatePeriod(thisMonday, 7) },
                        enabled = enabled,
                        modifier = Modifier.testTag("week-this"),
                        padding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                    )
                    DesktopChoicePill(
                        label = "下周",
                        selected = form.day == thisMonday.plusWeeks(1) && form.days == 7,
                        onClick = { onNavigatePeriod(thisMonday.plusWeeks(1), 7) },
                        enabled = enabled,
                        modifier = Modifier.testTag("week-next"),
                        padding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .border(1.dp, DesktopSurfaceTokens.SubCardBorder, RoundedCornerShape(10.dp))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    DesktopPillButton(
                        text = "‹ 前移",
                        onClick = { onNavigatePeriod(form.day.minusDays(form.days.toLong()), form.days) },
                        tone = DesktopPillTone.GHOST,
                        enabled = enabled,
                        padding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                    )
                    Text(
                        text = "$rangeText（${form.days} 天） ▾",
                        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        color = palette.ink,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f).testTag("week-period").clickable(enabled = enabled, onClick = onEditRange).padding(vertical = 6.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    DesktopPillButton(
                        text = "后移 ›",
                        onClick = { onNavigatePeriod(form.day.plusDays(form.days.toLong()), form.days) },
                        tone = DesktopPillTone.GHOST,
                        enabled = enabled,
                        padding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(1, 3, 7, 14).forEach { n ->
                        DesktopChoicePill(
                            label = "$n 天",
                            selected = n == form.days,
                            onClick = { onNavigatePeriod(form.day, n) },
                            enabled = enabled,
                            modifier = Modifier.weight(1f),
                            padding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }
            }

            // 2. 排程节奏（含所选策略说明）
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("排程节奏", color = palette.muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val labels = listOf("尽早完成", "分天均衡", "整段专注")
                    WeekPace.entries.forEach { mode ->
                        DesktopChoicePill(
                            label = labels[mode.ordinal],
                            selected = mode == form.pace,
                            onClick = { onChange(form.copy(pace = mode)) },
                            enabled = enabled,
                            modifier = Modifier.weight(1f).testTag("pace-$mode"),
                            padding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }
                Text(paceHint, color = palette.subtle, fontSize = 11.sp, lineHeight = 15.sp)
            }

            // 3. 每日可用时段（对齐新建事项的起止时间布局）
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("每日可用时段", color = palette.muted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (customDayCount > 0) {
                        Text("已定制 $customDayCount 天", color = palette.primary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DesktopSoftInput(
                        label = "",
                        value = form.common.start,
                        onValueChange = { onChange(form.copy(common = form.common.copy(start = it))) },
                        placeholder = "09:00",
                        enabled = enabled,
                        inputTag = "week-start",
                        modifier = Modifier.weight(1f),
                    )
                    Text("—", color = palette.subtle, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    DesktopSoftInput(
                        label = "",
                        value = form.common.end,
                        onValueChange = { onChange(form.copy(common = form.common.copy(end = it))) },
                        placeholder = "18:00",
                        enabled = enabled,
                        inputTag = "week-end",
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // 4. 每段上限与休息间隔
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopSoftInput(
                    label = "每段上限（分）",
                    value = form.length,
                    onValueChange = { onChange(form.copy(length = it.filter(Char::isDigit))) },
                    placeholder = "45",
                    enabled = enabled,
                    inputTag = "week-length",
                    modifier = Modifier.weight(1f),
                )
                DesktopSoftInput(
                    label = "休息间隔（分）",
                    value = form.rest,
                    onValueChange = { onChange(form.copy(rest = it.filter(Char::isDigit))) },
                    placeholder = "10",
                    enabled = enabled,
                    inputTag = "week-rest",
                    modifier = Modifier.weight(1f),
                )
            }

            // 5. 快捷作息控制：周末休息 + 个人作息模板
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val compactPad = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                DesktopPillButton(
                    text = "周末休息",
                    onClick = { onChange(form.weekendOff()) },
                    tone = DesktopPillTone.SECONDARY,
                    enabled = enabled && hasWeekendHours,
                    modifier = Modifier.testTag("week-weekend"),
                    padding = compactPad,
                )
                if (form.days == 7) {
                    val canSaveRoutine = runCatching { form.asRoutine() }.isSuccess
                    DesktopPillButton(
                        text = if (routine == null) "存为作息模板" else "更新作息模板",
                        onClick = { runCatching { form.asRoutine() }.getOrNull()?.let(onSaveRoutine) },
                        tone = DesktopPillTone.SOFT,
                        enabled = enabled && canSaveRoutine,
                        padding = compactPad,
                    )
                }
                if (routine != null || customDayCount > 0) {
                    DesktopPillButton(
                        text = "恢复默认",
                        onClick = {
                            if (routine != null) onSaveRoutine(null)
                            onChange(form.copy(custom = emptyMap()))
                        },
                        tone = DesktopPillTone.GHOST,
                        enabled = enabled,
                        padding = compactPad,
                    )
                }
            }
        }
    }
}
