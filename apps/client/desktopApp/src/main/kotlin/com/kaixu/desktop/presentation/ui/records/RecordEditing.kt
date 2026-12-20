package com.kaixu.desktop.presentation.ui.records

import com.kaixu.domain.model.tasks.TaskStep
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kaixu.core.platform.CalendarDate
import com.kaixu.desktop.presentation.viewmodel.records.RecordActionOutcome
import com.kaixu.domain.model.scheduling.FixedEventDetail
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 每次进入编辑时用最新快照重建草稿，取消时不写回。 */
internal class RecordEditState<T>(initial: T) {
    val draft = mutableStateOf(initial)
    var editing by mutableStateOf(false)
        private set
    var titleError by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)

    fun begin(value: T) {
        draft.value = value
        clearErrors()
        editing = true
    }

    fun close() {
        editing = false
        clearErrors()
    }

    fun clearErrors() {
        titleError = null
        error = null
    }
}

/** 自动顺延只提供新的序列截止日，仍可选择仅改本次课次。 */
internal data class RepeatUntilInput(val text: String = "", private val entered: String = text) {
    fun onStartChanged(previous: String, next: String, repeating: Boolean): RepeatUntilInput {
        val start = next.trim()
        if (!repeating || start == previous.trim() || !endsBefore(start)) return this
        val end = LocalDate.parse(start).plusMonths(1).coerceAtMost(LocalDate.of(9999, 12, 31))
        return copy(text = end.toString())
    }

    fun changedByUser(original: String?) = text.trim() != original && entered.trim() != original

    fun rangeError(date: String, detail: FixedEventDetail? = null): String? {
        val start = date.trim()
        if (!endsBefore(start)) return null
        // 已有单次改期可以晚于序列末日，原样编辑该课次不改变重复范围。
        if (detail?.supportsScopeSelection == true && start == RecordZone.localDateOf(detail.occurrenceStart) &&
            text.trim() == detail.initialDraft.repeatUntil) return null
        return "重复结束日期不能早于开始日期"
    }

    private fun endsBefore(start: String): Boolean {
        val end = text.trim()
        return CalendarDate.isValidDate(start) && CalendarDate.isValidDate(end) &&
            CalendarDate.compareDates(end, start) < 0
    }
}

internal data class RecordTimeInput(
    val date: String,
    val startClock: String,
    val endClock: String,
    val endDays: Long = 0,
) {
    constructor(start: Long, end: Long) : this(
        RecordZone.localDateOf(start), RecordTimeFormatter.formatClock(start), RecordTimeFormatter.formatClock(end),
    )

    fun parse(): Pair<Long, Long>? {
        val start = RecordTimeFormatter.parseDateAndClock(date, startClock) ?: return null
        val endDate = CalendarDate.plusDays(date.trim(), endDays)
        val end = RecordTimeFormatter.parseDateAndClock(endDate, endClock) ?: return null
        return start to end
    }

    fun withDuration(minutes: Int): RecordTimeInput {
        val from = RecordTimeFormatter.parseClockToMillisOfDay(startClock) ?: return this
        val end = from / 60_000L + minutes
        val hour = ((end / 60) % 24).toString().padStart(2, '0')
        val minute = (end % 60).toString().padStart(2, '0')
        return copy(endClock = "$hour:$minute", endDays = end / 1440)
    }

    inline fun validated(onError: (String) -> Nothing): Pair<Long, Long> =
        parse()?.takeIf { (start, end) -> end > start }
            ?: onError("请输入有效日期，且结束时间需晚于开始时间")
}

internal inline fun parseFocusTargetSeconds(text: String, onError: (String) -> Nothing): Long? {
    val raw = text.trim().ifEmpty { return null }
    val minutes = raw.toIntOrNull()?.takeIf { it > 0 } ?: onError("专注目标需为正整数（分钟）")
    return minutes * 60L
}

internal fun validateStepsAndLinks(steps: List<TaskStep>, links: RecordLinks): String? =
    if (steps.any { it.text.isBlank() }) "请填写步骤名称" else links.error()

internal fun List<TaskStep>.normalizedSteps() = map { it.copy(text = it.text.trim()) }

/** 只用于无需二次确认、以提示消息反馈结果的操作。 */
internal fun CoroutineScope.launchRecordAction(
    onToast: (String) -> Unit,
    successMessage: String? = null,
    action: suspend () -> RecordActionOutcome,
) = launch {
    when (val result = action()) {
        is RecordActionOutcome.Success -> (successMessage ?: result.message)?.let(onToast)
        is RecordActionOutcome.Failed -> onToast(result.message)
        else -> Unit
    }
}

internal fun CoroutineScope.launchRecordDelete(
    onBack: () -> Unit,
    onToast: (String) -> Unit,
    onDismiss: () -> Unit,
    delete: suspend () -> RecordActionOutcome,
) = launch {
    when (val result = delete()) {
        is RecordActionOutcome.Success -> {
            onDismiss()
            if (result.navigateBack) withContext(Dispatchers.Main.immediate) { onBack() }
        }
        is RecordActionOutcome.Failed -> {
            onDismiss()
            onToast(result.message)
        }
        else -> Unit
    }
}
