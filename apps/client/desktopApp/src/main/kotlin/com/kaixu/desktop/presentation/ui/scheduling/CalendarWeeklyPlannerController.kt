package com.kaixu.desktop.presentation.ui.scheduling

import com.kaixu.domain.model.scheduling.milestoneSummary
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.domain.model.scheduling.CalendarWorkspaceFilter
import com.kaixu.domain.model.scheduling.matches
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.usecase.scheduling.*
import java.time.LocalDate
import kotlinx.coroutines.*

/** One cancellable preview per calendar drawer. Only applyPlan writes to Room. */
internal class CalendarWeeklyPlannerController(
    private val scope: CoroutineScope,
    private val sources: LocalDataSources,
    private val sessions: WorkSessionUseCases,
    private val preferences: CalendarPreferences,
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
    var reviewing by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
    var reveal by mutableStateOf<WorkSession?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var calculating by mutableStateOf(false)
        private set
    var savedCount by mutableStateOf(0)
        private set
    var snapshotTime by mutableStateOf(clock())
        private set
    val today get() = dayOf(clock())
    var form by mutableStateOf(WeekForm(today))
        private set
    private var routine: WeeklyRoutine? = null
    private var previewJob: Job? = null
    private var generation = 0L
    private var manual = emptySet<String>()

    private val validation by derivedStateOf { runCatching { form.rules(allowOutsideHours = true) } }
    val rulesError get() = validation.exceptionOrNull()?.message
    val problems by derivedStateOf { plan?.violations().orEmpty() }
    val warnings by derivedStateOf {
        val draft = plan ?: return@derivedStateOf emptyMap<String, String>()
        val slots = (draft.proposed + draft.timedEdits()).mapNotNull { slot ->
            draft.warning(slot)?.let { slot.id to it }
        }.toMap()
        slots + draft.lockWarnings()
    }
    val activeSlot get() = plan?.let { p -> (p.proposed + p.existing).find { it.id == active } }
    val current by derivedStateOf {
        val draft = plan
        draft != null && !calculating && !busy && savedCount == 0 && error == null &&
            draft.rules == validation.getOrNull() && selected == draft.input.tasks.map { it.id }.toSet()
    }
    val canSave get() = current && problems.isEmpty() && plan?.changes?.size in 1..100

    fun reset() {
        generation++
        previewJob?.cancel()
        tasks = null
        choices = emptyMap()
        selected = emptySet()
        manual = emptySet()
        notice = null
        reveal = null
        plan = null
        active = null
        focused = null
        reviewing = false
        routine = null
        calculating = false
        savedCount = 0
        error = null
    }

    fun open() {
        reset()
        form = WeekForm(today, exclusions = preferences.exclusions)
        preview()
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

    fun navigatePeriod(first: LocalDate, count: Int): Boolean {
        if (busy || reviewing || savedCount > 0 || tasks == null) return false
        if (first < today || count !in 1..14) return false
        val next = form.period(first, count, routine)
        val ids = next.suggest(tasks.orEmpty(), clock(), null, choices)
        if (!acceptSelection(ids, next)) return false
        focused = null
        selected = ids
        updateForm(next)
        return true
    }

    private fun acceptSelection(ids: Set<String>, next: WeekForm): Boolean {
        val before = plan ?: return true
        fun outside(slot: WorkSession) = slot.taskId !in ids || dayOf(slot.startsAt) !in next.dates
        val locked = before.proposed.firstOrNull { it.isLocked && outside(it) }
        if (locked != null) {
            notice = "请先解锁 ${period(locked)} 的草案"
            return false
        }
        if (before.edits.any { (id, after) ->
                outside(before.input.sessions.single { it.id == id }) || after?.let(::outside) == true
            }) {
            notice = "范围内有已修改的原计划，请先保存，或退出放弃修改"
            return false
        }
        return true
    }

    fun updateForm(next: WeekForm) {
        if (next.exclusions != form.exclusions) preferences.exclusions = next.exclusions
        if (next.common != form.common) routine = null
        form = if (next.common != form.common) next.copy(custom = emptyMap()) else next
        preview()
    }

    fun choose(id: String, checked: Boolean) {
        if (checked && tasks.orEmpty().none { it.id == id && !it.expiredForWeek(clock()) }) {
            preview()
            return
        }
        val ids = if (checked) selected + id else selected - id
        if (ids.size > 50 || !acceptSelection(ids, form)) return
        choices = choices + (id to checked)
        selected = ids
        if (!checked && focused == id) focused = null
        plan = plan?.let { it.copy(suppressedMinutes = it.suppressedMinutes - id) }
        preview()
    }

    fun toggleAll(displayOrder: List<String>) {
        val ids = if (selected.isEmpty()) {
            val byId = tasks.orEmpty().associateBy { it.id }
            displayOrder.mapNotNull(byId::get).weekSelection(clock())
        } else emptySet()
        if (!acceptSelection(ids, form)) return
        choices = if (ids.isEmpty()) choices.filterValues { !it } + selected.associateWith { false }
            else ids.associateWith { true }
        selected = ids
        focused = null
        preview()
    }

    fun preview() {
        snapshotTime = clock()
        notice = null
        reveal = null
        val token = ++generation
        previewJob?.cancel()
        active = null
        reviewing = false
        error = null
        calculating = false
        if (rulesError != null) return
        if (tasks != null && selected.isEmpty()) {
            plan = null
            manual = emptySet()
            return
        }
        calculating = true
        previewJob = scope.launch {
            try {
                if (tasks != null) delay(150)
                val rows = loadTasks()
                val initial = tasks == null
                val savedRoutine = if (initial) sources.weeklyRoutine() else routine
                if (token != generation) return@launch
                val now = clock()
                snapshotTime = now
                if (initial) {
                    routine = savedRoutine
                    form = form.period(form.day, form.days, routine)
                    selected = form.suggest(rows, now, null, choices)
                }
                tasks = rows
                val available = rows.filterNot { it.expiredForWeek(now) }.mapTo(mutableSetOf()) { it.id }
                if (!available.containsAll(selected)) {
                    require(acceptSelection(selected.intersect(available), form)) { "任务已变更，请退出后重新打开周排程" }
                    selected = selected.intersect(available)
                    notice = "已移除截止、完成或不可用的任务"
                }
                val ids = selected
                val rules = validation.getOrThrow()
                // Reuse the scheduler's lock protection for hand-placed blocks only during
                // this calculation. Never persist a lock the user did not request.
                val kept = plan?.proposed.orEmpty().filter {
                    it.id in manual && !it.isLocked && it.taskId in ids && dayOf(it.startsAt) in form.dates
                }.mapTo(mutableSetOf()) { it.id }
                val previous = plan?.let { before ->
                    before.copy(proposed = before.proposed.map { if (it.id in kept) it.copy(isLocked = true) else it })
                }
                val next = if (ids.isEmpty()) null else withContext(Dispatchers.IO) {
                    sessions.weekly.preview(ids, rules, now, RecordZone, previous)
                }
                if (token != generation) return@launch
                plan = next?.copy(proposed = next.proposed.map { if (it.id in kept) it.copy(isLocked = false) else it })
                manual = kept
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == generation) error = (e as? IllegalArgumentException)?.message ?: "暂时无法读取日程，请重试"
            } finally {
                if (token == generation) calculating = false
            }
        }
    }

    fun edit(item: WorkSession, next: WorkSession?) {
        val before = plan ?: return
        if (!current || reviewing) return
        try {
            val changed = before.change(item, next)
            val timeChanged = next != null && (item.startsAt != next.startsAt || item.endsAt != next.endsAt)
            val stageChanged = next != null && item.milestones != next.milestones
            if (timeChanged || stageChanged) {
                changed.problem(next)?.let { notice = it; return }
                if (timeChanged) reveal = next
                if (item in before.proposed) manual = manual + item.id
            } else if (next == null) {
                val taskId = item.taskId
                val sameTaskUnlockedDrafts = if (taskId != null && item in before.proposed) {
                    changed.proposed.filter { it.taskId == taskId && !it.isLocked }.map { it.id }
                } else emptyList()
                manual = (manual - item.id) + sameTaskUnlockedDrafts
                if (reveal?.id == item.id) reveal = null
                val hasVisible = taskId != null && changed.visible.any { it.taskId == taskId }
                val hasEdits = taskId != null && changed.edits.keys.any { editId ->
                    changed.input.sessions.any { it.id == editId && it.taskId == taskId }
                }
                if (taskId != null && !hasVisible && !hasEdits) {
                    choices = choices + (taskId to false)
                    val nextSelected = selected - taskId
                    selected = nextSelected
                    if (focused == taskId) focused = null
                    plan = if (nextSelected.isEmpty()) null else changed.copy(
                        input = changed.input.copy(tasks = changed.input.tasks.filter { it.id != taskId }),
                        suppressedMinutes = changed.suppressedMinutes - taskId,
                    )
                } else {
                    plan = changed
                }
                active = null
                notice = null
                return
            } else if (!next.isLocked) {
                manual = manual - item.id
            }
            plan = changed
            active = null
            notice = null
        } catch (e: IllegalArgumentException) {
            notice = e.message
        }
    }

    fun selectPreviewSession(sessionId: String) {
        if (!current || reviewing) return
        active = sessionId
        notice = null
    }

    fun applyPlan() {
        val before = plan ?: return
        if (!reviewing || !canSave) return
        busy = true
        active = null
        val token = generation
        scope.launch {
            try {
                val count = sessions.weekly.apply(before, clock())
                if (token == generation) savedCount = count
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == generation) error = (e as? IllegalArgumentException)?.message ?: "保存失败，请重试"
            } finally {
                if (token == generation) reviewing = false
                busy = false
            }
        }
    }

    fun buildPreviewOverlay(
        liveAccent: Color, subtleColor: Color, filter: CalendarWorkspaceFilter,
    ): Pair<List<CalendarPreviewSessionItem>, Set<String>> {
        // Do not project a stale draft onto a different calendar period.
        if (savedCount > 0 || selected.isEmpty() || error != null || plan?.rules?.date != form.day.toString()) {
            return emptyList<CalendarPreviewSessionItem>() to emptySet()
        }
        val activePlan = plan ?: return emptyList<CalendarPreviewSessionItem>() to emptySet()
        val indexedTasks = tasks.orEmpty().withIndex().associateBy { it.value.id }
        val draftIds = activePlan.proposed.mapTo(hashSetOf()) { it.id }
        val issues = warnings + problems
        val superseded = activePlan.edits.keys.toMutableSet()
        val items = activePlan.visible.mapNotNull { slot ->
            val (taskIndex, task) = indexedTasks[slot.taskId] ?: return@mapNotNull null
            if (!filter.matches(task.workspaceId)) return@mapNotNull null
            superseded.add(slot.id)
            val isDraft = slot.id in draftIds
            val warning = issues[slot.id]
            val accent = when {
                warning != null -> liveAccent
                !isDraft -> subtleColor
                else -> weekColor(taskIndex)
            }
            CalendarPreviewSessionItem(
                sessionId = slot.id,
                milestoneSummary = slot.milestoneSummary(task),
                taskId = slot.taskId,
                title = if (slot.isLocked) "锁 · ${task.title}" else task.title,
                startsAt = slot.startsAt,
                endsAt = slot.endsAt,
                accent = accent,
                isDraft = isDraft,
                isLocked = slot.isLocked,
                warning = warning,
            )
        }
        return items to superseded
    }
}
