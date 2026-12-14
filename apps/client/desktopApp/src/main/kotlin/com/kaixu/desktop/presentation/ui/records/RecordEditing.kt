package com.kaixu.desktop.presentation.ui.records

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kaixu.core.platform.CalendarDate
import com.kaixu.desktop.presentation.viewmodel.records.RecordActionOutcome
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

internal fun validateStepsAndLinks(steps: List<PreviewChecklistItem>, links: RecordLinks): String? =
    if (steps.any { it.text.isBlank() }) "请填写步骤名称" else links.error()

internal fun List<PreviewChecklistItem>.normalizedSteps() = map { it.copy(text = it.text.trim()) }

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
