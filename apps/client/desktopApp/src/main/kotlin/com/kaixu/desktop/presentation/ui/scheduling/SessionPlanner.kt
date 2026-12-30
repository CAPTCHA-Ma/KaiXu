package com.kaixu.desktop.presentation.ui.scheduling

import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.prerequisites
import androidx.compose.runtime.*
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.usecase.scheduling.*
import com.kaixu.domain.validation.scheduling.SchedulingInput
import java.time.LocalDate
import java.util.UUID

internal const val MINUTE_MS = 60_000L
internal fun dayOf(millis: Long): LocalDate = LocalDate.parse(RecordZone.localDateOf(millis))
internal fun LocalDate.atMinute(minute: Int): Long =
    if (minute == 1440) RecordZone.startOfDayMillis(plusDays(1).toString())
    else RecordZone.atLocalDateTimeMillis(toString(), minute * MINUTE_MS)

internal fun clockMillis(raw: String): Long? {
    val text = raw.trim().replace('：', ':')
    val clock = when {
        text.length in 3..4 && text.all(Char::isDigit) -> text.dropLast(2) + ":" + text.takeLast(2)
        else -> text
    }
    return RecordTimeFormatter.parseClockToMillisOfDay(clock)
}

/** 保存原始键盘输入，未输入完整的某一段不影响其余草稿。每段 ID 在编辑与冲突复核间保持不变。 */
internal data class PlanPart(
    val date: LocalDate,
    val duration: String,
    val id: String = UUID.randomUUID().toString(),
    val start: String = "",
    val end: String = "",
    val endDays: Long = 0,
    val note: String = "",
    val earliestDate: LocalDate = date,
    val milestones: List<MilestoneRef> = emptyList(),
) {
    val minutes get() = duration.toIntOrNull()?.takeIf { it > 0 }
    private val startMillis get() = clockMillis(start)?.let { RecordZone.atLocalDateTimeMillis(date.toString(), it) }
    private val endMillis get() = clockMillis(end)?.let { RecordZone.atLocalDateTimeMillis(date.plusDays(endDays).toString(), it) }

    fun interval(): WorkSessionSlot {
        val from = requireNotNull(startMillis) { "请选择开始时间，或输入 0930" }
        val until = requireNotNull(endMillis) { "请填写有效的结束时间" }
        SchedulingInput.requireRange(from, until)
        require(minutes?.toLong() == (until - from) / MINUTE_MS) { "时长需要是正整数分钟" }
        return WorkSessionSlot(from, until)
    }

    val slot: WorkSessionSlot? get() = try { interval() } catch (_: IllegalArgumentException) { null }

    fun place(range: WorkSessionSlot): PlanPart {
        val day = dayOf(range.startsAt)
        return copy(
            date = day, start = RecordTimeFormatter.formatClock(range.startsAt),
            end = RecordTimeFormatter.formatClock(range.endsAt), duration = range.minutes.toString(),
            endDays = dayOf(range.endsAt).toEpochDay() - day.toEpochDay(),
        )
    }

    fun resize(text: String): PlanPart {
        val changed = copy(duration = text)
        val from = startMillis ?: return changed
        val until = from + (changed.minutes ?: return changed) * MINUTE_MS
        return changed.copy(end = RecordTimeFormatter.formatClock(until),
            endDays = dayOf(until).toEpochDay() - date.toEpochDay())
    }

    fun startAt(text: String): PlanPart = copy(start = text).resize(duration)

    fun finishAt(text: String, days: Long = endDays): PlanPart {
        val changed = copy(end = text, endDays = days)
        val from = startMillis ?: return changed
        val until = changed.endMillis ?: return changed
        return if (until > from) changed.copy(duration = ((until - from) / MINUTE_MS).toString()) else changed
    }

    fun draft(taskId: String): WorkSessionDraft {
        val range = interval()
        return WorkSessionDraft(taskId, range.startsAt, range.endsAt, id = id, note = note, milestones = milestones)
    }
}

internal enum class PlanPeriod(val label: String, val window: DailyWorkWindow) {
    USUAL("常用", DailyWorkWindow()),
    MORNING("上午", DailyWorkWindow(360, 720)),
    AFTERNOON("下午", DailyWorkWindow(720, 1080)),
    EVENING("晚上", DailyWorkWindow(1080, 1440)),
    ALL("全天", DailyWorkWindow(0, 1440)),
    CUSTOM("自定", DailyWorkWindow()),
}

private data class Batch(val parts: List<PlanPart>, val index: Int, val estimate: Int?)

/** 选择、增删、拆分只改变本地批次；写入集中在弹窗的保存操作。 */
@Stable
internal class SessionPlanner(
    initialDate: LocalDate,
    private val initialDraft: WorkSessionDraft?,
    val original: WorkSession? = null,
    private val defaultDurationWhenUnset: Boolean = false,
    val initialStageId: String? = null,
) {
    private val defaultMilestones: List<MilestoneRef> = stageRefs(initialStageId)
    var page by mutableStateOf(initialDate)
        private set
    private var batch by mutableStateOf(Batch(emptyList(), 0, null))
    private var baseline: PlanPart? = null
    var originalEstimate by mutableStateOf<Int?>(null)
        private set
    val estimate get() = batch.estimate
    val estimateChanged get() = originalEstimate != estimate
    fun estimateChange(taskId: String) = TaskEstimateChange(taskId, originalEstimate, estimate)

    fun reviseEstimate(minutes: Int?, next: List<PlanPart>) {
        val selected = next.indexOfFirst { it.id == active.id }.takeIf { it >= 0 } ?: next.lastIndex
        set(Batch(next, selected, minutes), reversible = true)
    }

    /** 内联直接修改任务总预估（分钟/小时/天换算后的分钟值）。 */
    fun setInlineEstimate(minutes: Int?) {
        if (minutes == batch.estimate) return
        batch = batch.copy(estimate = minutes)
        dirty = estimateChanged || parts.size != 1 || active != baseline
        message = null
    }

    /** 只有草稿工时全部有效时才能按时间顺序精简，避免把重叠、超期或未填完整的时段误删。 */
    fun trimPreview(data: WorkSessionSuggestions, target: Int): List<PlanPart>? {
        if (original != null || parts.size < 2) return null
        val slots = parts.map { it.slot ?: return null }
        val work = data.workload(slots)
        if (work.draftMinutes != slots.sumOf { it.minutes }) return null
        var remaining = target - work.savedMinutes
        if (remaining <= 0 || remaining >= work.draftMinutes) return null
        val result = mutableListOf<PlanPart>()
        for (i in parts.indices.sortedBy { slots[it].startsAt }) {
            if (remaining <= 0) break
            val length = minOf(remaining, slots[i].minutes)
            result += if (length == slots[i].minutes) parts[i] else parts[i].resize(length.toString())
            remaining -= length
        }
        return result
    }

    private var undo by mutableStateOf<Batch?>(null)
    val canUndo get() = undo != null
    val parts get() = batch.parts
    val index get() = batch.index
    val active get() = parts[index]

    // 拖动时只有视图读取预览。松手才写入批次，取消手势不会改变草稿或撤销记录。
    var dragPreview by mutableStateOf<WorkSessionSlot?>(null)
    val displayed get() = dragPreview?.let(active::place) ?: active
    val displayedParts get() = if (dragPreview == null) parts else parts.toMutableList().also { it[index] = displayed }

    val remainingDrafts get() = parts.filterIndexed { i, _ -> i != index }.mapNotNull { it.slot }
    var period by mutableStateOf(PlanPeriod.USUAL)
        private set
    var customWindow by mutableStateOf(DailyWorkWindow(540, 1080))
        private set
    val window get() = if (period == PlanPeriod.CUSTOM) customWindow else period.window
    var message by mutableStateOf<String?>(null)
    var dirty by mutableStateOf(false)
        private set
    // 重新估时会替换尚未编辑的默认推荐，只有保留的草稿才能计入预览。
    val keepsDraftOnRefresh get() = dirty || initialDraft != null
    private val snapshots = mutableStateMapOf<LocalDate, WorkSessionSuggestions>()
    val snapshotCount get() = snapshots.size

    /** 重新读取后保留时段和备注，撤销不能把已过期的预估带回来。 */
    fun reconcileEstimate(latest: Int?, keepDraft: Boolean) {
        originalEstimate = latest
        set(batch.copy(estimate = if (keepDraft) estimate else latest))
    }

    fun loaded(data: WorkSessionSuggestions, refreshed: Boolean = false) {
        if (refreshed) snapshots.clear()
        snapshots[LocalDate.parse(data.fromDate)] = data
        if (parts.isNotEmpty() && (!refreshed || keepsDraftOnRefresh ||
                originalEstimate != data.task.estimatedMinutes)) return
        val today = dayOf(data.nowMillis)
        val targetStage = if (original == null && initialDraft == null) {
            initialStageId?.let { id -> data.task.stages.firstOrNull { it.id == id } }
        } else null
        val first = if (targetStage != null) {
            val targetDuration = data.stageSuggestedDuration(targetStage)
            val earliestStart = data.stageEarliestStart(targetStage)
            val part = PlanPart(page, targetDuration.toString(), earliestDate = today, milestones = defaultMilestones)
            val matched = data.freeTime(notBefore = earliestStart).fitSessions(targetDuration).firstOrNull()
                ?: data.freeTime().fitSessions(targetDuration).firstOrNull()
            matched?.let(part::place) ?: part
        } else if (defaultDurationWhenUnset && initialDraft == null && data.durationMinutes <= 0) {
            val part = PlanPart(page, "60", earliestDate = today, milestones = defaultMilestones)
            val fallbackStart = maxOf(data.nowMillis, page.atMinute(19 * 60))
            data.freeTime().fitSessions(60).firstOrNull()?.let(part::place)
                ?: part.place(WorkSessionSlot(fallbackStart, fallbackStart + 60 * MINUTE_MS))
        } else {
            val part = PlanPart(
                page,
                data.durationMinutes.takeIf { it > 0 }?.toString().orEmpty(),
                earliestDate = today,
                milestones = defaultMilestones,
            )
            initialDraft?.let {
                part.copy(id = it.id, note = it.note.orEmpty(), milestones = it.milestones ?: stageRefs(it.stageId)).place(WorkSessionSlot(it.startsAt, it.endsAt))
            } ?: data.slots.firstOrNull()?.let(part::place) ?: part
        }
        baseline = first
        originalEstimate = data.task.estimatedMinutes
        batch = Batch(listOf(first), 0, originalEstimate)
    }

    private fun set(next: Batch, reversible: Boolean = false) {
        undo = if (reversible) batch else null
        batch = next
        dirty = estimateChanged || parts.size != 1 || active != baseline
        message = null
        reveal(active.date)
    }

    private fun reveal(date: LocalDate) {
        if (date < page || date >= page.plusDays(7)) page = date
    }

    fun select(i: Int) {
        message = null
        batch = batch.copy(index = i)
        reveal(active.date)
    }

    fun edit(part: PlanPart) {
        if (part != active) set(batch.copy(parts = parts.toMutableList().also { it[index] = part }))
    }

    fun assignMilestones(task: Task) {
        set(batch.copy(parts = parts.assignTargets(task)), reversible = true)
    }

    fun move(date: LocalDate) = edit(active.copy(date = date))
    fun choose(slot: WorkSessionSlot) = edit(active.place(slot))

    /** 更新指定分段的最早开始日期，并按需预加载对应周的空闲空档与自动对齐早于该日期的草稿。 */
    fun updateEarliestDate(partIndex: Int, date: LocalDate, data: WorkSessionSuggestions) {
        val current = parts.getOrNull(partIndex) ?: return
        if (current.earliestDate == date) return
        var updated = current.copy(earliestDate = date)
        val nextParts = parts.toMutableList().also { it[partIndex] = updated }
        batch = batch.copy(parts = nextParts, index = partIndex)
        if (updated.date.isBefore(date)) {
            val matched = candidatesForPart(partIndex, data, limit = 4).firstOrNull()
            updated = matched?.let(updated::place) ?: updated.copy(date = date)
            nextParts[partIndex] = updated
            batch = batch.copy(parts = nextParts, index = partIndex)
        }
        dirty = estimateChanged || parts.size != 1 || active != baseline
        message = null
        if (date < page || date >= page.plusDays(7)) {
            page = date
        }
    }

    fun gaps(data: WorkSessionSuggestions): List<WorkSessionSlot> =
        data.freeTime(window, remainingDrafts)

    fun filter(value: PlanPeriod, range: DailyWorkWindow = customWindow) {
        customWindow = range
        period = value
        message = null
    }

    fun add(data: WorkSessionSuggestions) {
        if (original != null) return
        val today = dayOf(data.nowMillis)
        val occupied = parts.mapNotNull { it.slot }
        val rest = data.workload(occupied).remainingMinutes ?: 0
        val length = if (rest > 0) minOf(rest, active.minutes ?: 60) else active.minutes ?: 60
        val segEarliest = active.earliestDate.takeIf { !it.isBefore(today) } ?: today
        val after = maxOf(
            active.slot?.endsAt?.plus(10 * MINUTE_MS) ?: active.date.atMinute(0),
            segEarliest.atMinute(0),
        )
        val available = data.freeTime(window, occupied, after).fitSessions(length)
        // 只能向前找空档时，优先保留正在编辑的日期，避免从明天意外退回今天。
        val next = available.firstOrNull() ?: data.freeTime(window, occupied, segEarliest.atMinute(0)).fitSessions(length).let { slots ->
            slots.firstOrNull { dayOf(it.startsAt) == active.date } ?: slots.firstOrNull()
        }
        val added = PlanPart(
            maxOf(active.date, segEarliest),
            length.toString(),
            earliestDate = segEarliest,
            milestones = active.milestones.ifEmpty { defaultMilestones },
        )
        set(batch.copy(parts + (next?.let(added::place) ?: added), parts.size), reversible = true)
    }

    fun remove(i: Int) {
        if (parts.size == 1) return
        val left = parts.toMutableList().also { it.removeAt(i) }
        val target = if (i < index) index - 1 else index.coerceAtMost(left.lastIndex)
        set(batch.copy(left, target), reversible = true)
    }

    /** 将待排时长按指定段数均匀拆分，并为每一段自动匹配不重叠的候选时段。 */
    fun splitInto(count: Int, data: WorkSessionSuggestions) {
        if (original != null || count < 1) return
        val work = data.workload()
        val draftTotal = parts.sumOf { it.minutes ?: 0 }.takeIf { it > 0 }
        val targetTotal: Int = if (initialStageId != null && draftTotal != null) {
            draftTotal
        } else {
            work.planningTarget
                ?.let { (it - work.savedMinutes).toInt().coerceAtLeast(count * 15) }
                ?: draftTotal
                ?: data.durationMinutes.takeIf { it > 0 }
                ?: (count * 45)
        }

        val durations = if (count == 1) {
            listOf(targetTotal.coerceAtLeast(15))
        } else if (targetTotal >= count * 15 && targetTotal % 5 == 0) {
            val units = targetTotal / 5
            val base = units / count
            val rem = units % count
            List(count) { idx -> (base + if (idx < rem) 1 else 0) * 5 }
        } else {
            val safeTotal = targetTotal.coerceAtLeast(count * 15)
            val base = safeTotal / count
            val rem = safeTotal % count
            List(count) { idx -> base + if (idx < rem) 1 else 0 }
        }

        val today = dayOf(data.nowMillis)
        val placedSlots = mutableListOf<WorkSessionSlot>()
        val nextParts = mutableListOf<PlanPart>()
        val targetStage = initialStageId?.let { id -> data.task.stages.firstOrNull { it.id == id } }
        val stageEarliest = targetStage?.let(data::stageEarliestStart) ?: data.nowMillis
        var cursor = maxOf(
            data.nowMillis,
            stageEarliest,
            initialDraft?.startsAt?.takeIf { count == 1 && !dirty } ?: data.nowMillis,
        )
        val fallbackMilestones = active.milestones
            .ifEmpty { parts.firstOrNull()?.milestones.orEmpty() }
            .ifEmpty { defaultMilestones }
        val defaultWindow = DailyWorkWindow(480, 1380)

        for (i in 0 until count) {
            val segMinutes = durations[i]
            val existing = parts.getOrNull(i)
            val segEarliest = existing?.earliestDate ?: today
            val segNotBefore = maxOf(cursor, segEarliest.atMinute(0))
            val buffered = placedSlots.map {
                WorkSessionSlot((it.startsAt - 10 * MINUTE_MS).coerceAtLeast(0L), it.endsAt + 10 * MINUTE_MS)
            }
            val snapshot = snapshotForDate(segEarliest, data)
            val matched = snapshot.freeTime(defaultWindow, buffered, notBefore = segNotBefore).fitSessions(segMinutes).firstOrNull()
                ?: snapshot.freeTime(DailyWorkWindow(0, 1440), buffered, notBefore = segNotBefore).fitSessions(segMinutes).firstOrNull()
                ?: run {
                    val quarter = 15 * MINUTE_MS
                    val roundedStart = ((segNotBefore + quarter - 1) / quarter) * quarter
                    WorkSessionSlot(roundedStart, roundedStart + segMinutes * MINUTE_MS)
                }
            placedSlots += matched
            cursor = matched.endsAt + 10 * MINUTE_MS
            val seed = PlanPart(
                date = dayOf(matched.startsAt),
                duration = segMinutes.toString(),
                id = existing?.id ?: UUID.randomUUID().toString(),
                milestones = existing?.milestones?.ifEmpty { fallbackMilestones } ?: fallbackMilestones,
                note = if (i == 0) existing?.note ?: parts.firstOrNull()?.note.orEmpty() else existing?.note.orEmpty(),
                earliestDate = segEarliest,
            )
            nextParts += seed.place(matched)
        }
        set(Batch(nextParts, index.coerceIn(0, nextParts.lastIndex), estimate), reversible = true)
    }

    private fun snapshotForDate(target: LocalDate, fallback: WorkSessionSuggestions): WorkSessionSuggestions {
        snapshots[target]?.let { return it }
        val covering = snapshots.entries
            .filter { (start, _) -> !target.isBefore(start) && target.isBefore(start.plusDays(7)) }
            .maxByOrNull { it.key }
            ?.value
        return covering ?: fallback
    }

    /** 根据当前分段的「最早开始日期」计算至多 4 个互不重叠、跨时段分布的候选安排。 */
    fun candidatesForPart(partIndex: Int, data: WorkSessionSuggestions, limit: Int = 4): List<WorkSessionSlot> {
        val part = parts.getOrNull(partIndex) ?: return emptyList()
        val minutes = part.minutes?.takeIf { it > 0 } ?: return emptyList()
        val otherBuffered = parts.mapIndexedNotNull { idx, item ->
            if (idx == partIndex) null else item.slot?.let {
                WorkSessionSlot((it.startsAt - 10 * MINUTE_MS).coerceAtLeast(0L), it.endsAt + 10 * MINUTE_MS)
            }
        }
        val snapshot = snapshotForDate(part.earliestDate, data)
        return computeSlotCandidates(snapshot, part.earliestDate, minutes, otherBuffered, limit)
    }

    /** 补齐只追加，拆分只替换选中项；部分方案同样保留可一键撤销的完整批次。 */
    fun applyAllocation(allocation: SessionAllocation, append: Boolean) {
        if (original != null || allocation.slots.isEmpty()) return
        val inherited = if (append) defaultMilestones else active.milestones.ifEmpty { defaultMilestones }
        val pieces = allocation.slots.mapIndexed { i, range ->
            val part = if (!append && i == 0) active.copy(milestones = inherited)
            else PlanPart(active.date, range.minutes.toString(), milestones = inherited)
            part.place(range)
        }
        val next = if (append) batch.copy(parts + pieces, parts.size)
            else batch.copy(parts.take(index) + pieces + parts.drop(index + 1), index)
        set(next, reversible = true)
    }

    fun revertAdjustment() {
        if (original != null) baseline?.let { edit(it) }
    }

    fun restore() {
        undo?.let { set(it) }
    }

    fun warning(part: PlanPart, data: WorkSessionSuggestions): String? {
        val slot = part.slot ?: return "时间未填完整"
        val late = SchedulingInput.exceedsDeadline(slot.startsAt, slot.endsAt, data.task.deadline, RecordZone)
        val other = parts.any { it.id != part.id && it.slot?.overlaps(slot) == true }
        val busy = data.occupied.any { slot.overlaps(it) } ||
            snapshots.values.any { snapshot -> snapshot.occupied.any { slot.overlaps(it) } }
        return when {
            other -> "与本次其他时段重叠"
            late && busy -> "与日程重叠，且晚于截止时间"
            late -> "晚于截止时间"
            busy -> "与已有日程重叠"
            slot.endsAt <= data.nowMillis -> "已过去"
            else -> null
        }
    }

    fun drafts(taskId: String): List<WorkSessionDraft>? {
        val result = mutableListOf<WorkSessionDraft>()
        for ((i, part) in parts.withIndex()) {
            try {
                result += part.draft(taskId)
            } catch (invalid: IllegalArgumentException) {
                select(i)
                message = "第 ${i + 1} 段 · ${invalid.message}"
                return null
            }
        }
        return result
    }
}

/** 根据「最早开始日期」与目标时长计算至多 limit 个互不重叠、跨时段分布的候选安排。 */
internal fun computeSlotCandidates(
    snapshot: WorkSessionSuggestions,
    earliestDate: LocalDate,
    minutes: Int,
    reserved: List<WorkSessionSlot> = emptyList(),
    limit: Int = 4,
): List<WorkSessionSlot> {
    if (minutes <= 0) return emptyList()
    val minStart = maxOf(snapshot.nowMillis, earliestDate.atMinute(0))
    val primaryGaps = snapshot.freeTime(DailyWorkWindow(480, 1380), reserved, notBefore = minStart)
        .filter { it.minutes >= minutes && !dayOf(it.startsAt).isBefore(earliestDate) }
    val gaps = primaryGaps.ifEmpty {
        snapshot.freeTime(DailyWorkWindow(0, 1440), reserved, notBefore = minStart)
            .filter { it.minutes >= minutes && !dayOf(it.startsAt).isBefore(earliestDate) }
    }
    if (gaps.isEmpty()) return emptyList()

    val durationMs = minutes * MINUTE_MS
    val anchorMinutesOfDay = listOf(540, 840, 960, 1140) // 09:00, 14:00, 16:00, 19:00
    val candidates = mutableListOf<WorkSessionSlot>()

    fun tryAdd(slot: WorkSessionSlot) {
        if (!dayOf(slot.startsAt).isBefore(earliestDate) &&
            candidates.none { kotlin.math.abs(it.startsAt - slot.startsAt) < 45 * MINUTE_MS }
        ) {
            candidates += slot
        }
    }

    for (gap in gaps) {
        tryAdd(WorkSessionSlot(gap.startsAt, gap.startsAt + durationMs))
        if (gap.minutes >= minutes + 90) {
            val gapDay = dayOf(gap.startsAt)
            for (anchorMin in anchorMinutesOfDay) {
                val anchorStart = gapDay.atMinute(anchorMin)
                val anchorEnd = anchorStart + durationMs
                if (anchorStart >= gap.startsAt && anchorEnd <= gap.endsAt) {
                    tryAdd(WorkSessionSlot(anchorStart, anchorEnd))
                }
            }
        }
        if (candidates.size >= limit * 2) break
    }
    return candidates.sortedBy { it.startsAt }.take(limit)
}

internal fun compactCandidateDayLabel(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "今天"
    today.plusDays(1) -> "明天"
    today.plusDays(2) -> "后天"
    else -> "${day.monthValue}/${day.dayOfMonth} ${RecordTimeFormatter.weekdayLabel(day.toString())}"
}

/** 按实际时间顺序把未完成阶段按预估时长占比分配到各分段上（仅关联阶段，不细绑单步）。 */
internal fun List<PlanPart>.assignTargets(task: Task): List<PlanPart> {
    if (isEmpty()) return this
    val stages = task.stages.associateBy { it.id }
    val targets = task.stages.prerequisites(skipCompleted = true).keys.map { id ->
        val stage = stages.getValue(id)
        stage.ref to (stage.estimatedMinutes ?: 30).toDouble()
    }
    if (targets.isEmpty()) return this
    val order = indices.sortedBy { this[it].slot?.startsAt ?: Long.MAX_VALUE }
    val total = sumOf { it.minutes ?: 1 }
    val weight = targets.sumOf { it.second }
    val result = map { mutableListOf<MilestoneRef>() }
    var elapsed = 0.0
    var i = 0
    var end = this[order.first()].minutes ?: 1
    for ((ref, share) in targets) {
        elapsed += share
        while (i < lastIndex && end * weight + 1e-6 < total * elapsed) end += this[order[++i]].minutes ?: 1
        result[order[i]].add(ref)
    }
    return mapIndexed { index, part -> part.copy(milestones = result[index]) }
}
