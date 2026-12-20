package com.kaixu.android.presentation.ui.scheduling

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.app.di.AppGraph
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.usecase.scheduling.FixedEventSaveResult
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 新建个人日程、安排任务和单次调时共用一个时间选择器。 */
@Composable
internal fun TimeEditor(
    graph: AppGraph,
    date: LocalDate,
    block: CalendarEventBlock? = null,
    taskId: String? = null,
    dismiss: () -> Unit,
    saved: (LocalDate) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val session = block?.kind == CalendarBlockKind.WORK_SESSION
    val creating = block == null && taskId == null
    var title by remember { mutableStateOf(block?.title.orEmpty()) }
    var start by remember {
        mutableStateOf(block?.startsAt?.let { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), ScheduleZone) }
            ?: date.atTime(9, 0))
    }
    var end by remember {
        mutableStateOf(block?.endsAt?.let { LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), ScheduleZone) }
            ?: start.plusMinutes(30))
    }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun save(complete: Boolean = false) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                val from = start.atZone(ScheduleZone).toInstant().toEpochMilli()
                val to = end.atZone(ScheduleZone).toInstant().toEpochMilli()
                val events = graph.fixedEventUseCases
                val sessions = graph.workSessionUseCases
                val result = when {
                    taskId != null -> sessions.create(WorkSessionDraft(taskId, from, to), zone = ScheduleLocalZone)
                    block == null -> events.create(FixedEventDraft(title, from, to), zone = ScheduleLocalZone)
                    session -> {
                        val detail = requireNotNull(sessions.getDetail(block.recordId)) { "时段已不可用" }
                        val original = detail.session
                        require(original.startsAt == block.startsAt && original.endsAt == block.endsAt) { "时段已变更，请重新打开" }
                        if (complete) {
                            require(detail.canComplete) { "当前时段不可完成" }
                            sessions.changeStatus(original.id, WorkSessionStatus.COMPLETED, expectedOriginal = original)
                        } else {
                            require(detail.canReschedule) { "当前时段不可改期" }
                            sessions.reschedule(original.id, from, to, expectedOriginal = original, zone = ScheduleLocalZone)
                        }
                    }
                    else -> {
                        val target = if (block.isRecurring) FixedEventTarget.Occurrence(
                            requireNotNull(block.seriesId), requireNotNull(block.originalDate)
                        ) else FixedEventTarget.SingleOrSeries(block.recordId)
                        val detail = requireNotNull(events.getDetail(target, ScheduleLocalZone)) { "日程已不可用" }
                        require(detail.canEdit && detail.workspace?.visibility != "SHARED") { "该日程仅可查看" }
                        require(detail.occurrenceStart == block.startsAt && detail.occurrenceEnd == block.endsAt &&
                            detail.initialDraft.title == block.title) { "日程已变更，请重新打开" }
                        events.update(target, detail.initialDraft.copy(startsAt = from, endsAt = to),
                            scope = EditScope.THIS_OCCURRENCE, zone = ScheduleLocalZone)
                    }
                }
                when (result) {
                    is WorkSessionSaveResult.NeedsConfirmation, is FixedEventSaveResult.NeedsConfirmation ->
                        error = "时间存在冲突或截止风险，请选择其他时段"
                    else -> saved(if (complete) date else start.toLocalDate())
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = if (failure is IllegalArgumentException || failure is IllegalStateException)
                    failure.message?.takeIf { it.any { c -> c.code in 0x4e00..0x9fff } } ?: "请检查时间和权限"
                else "保存失败，请重试"
            } finally {
                busy = false
            }
        }
    }

    AndroidModalDialog(
        title = when {
            creating -> "新建个人日程"
            taskId != null -> "安排工作时段"
            block?.isRecurring == true -> "仅调整本次日程"
            else -> "调整时间"
        },
        subtitle = block?.title,
        onDismissRequest = { if (!busy) dismiss() },
        actions = {
            AndroidPillButton("取消", dismiss, enabled = !busy)
            AndroidPillButton("保存", { save() }, enabled = !busy && (!creating || title.isNotBlank()),
                tone = AndroidPillTone.PRIMARY)
        },
    ) {
        Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (creating) AndroidSoftInput("名称", title, { title = it }, enabled = !busy)
            MomentPicker("开始", start, !busy) {
                end = end.plus(java.time.Duration.between(start, it))
                start = it
            }
            MomentPicker("结束", end, !busy) { end = it }
            if (session) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (minutes in listOf(-15L, 15L)) {
                        AndroidPillButton(if (minutes < 0) "提前 15 分钟" else "推迟 15 分钟", {
                            start = start.plusMinutes(minutes)
                            end = end.plusMinutes(minutes)
                        }, enabled = !busy)
                    }
                }
                if (block?.workSessionStatus == WorkSessionStatus.PLANNED) {
                    AndroidPillButton("将原时段标记为完成", { save(complete = true) }, enabled = !busy)
                }
            }
            error?.let { Text(it, color = AndroidKaiXuColors.LiveAccent, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun MomentPicker(label: String, value: LocalDateTime, enabled: Boolean, change: (LocalDateTime) -> Unit) {
    val context = LocalContext.current
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, fontSize = 13.sp, color = AndroidKaiXuColors.Muted)
        AndroidPillButton(value.toLocalDate().toString(), {
            DatePickerDialog(context, { _, y, m, d -> change(LocalDate.of(y, m + 1, d).atTime(value.toLocalTime())) },
                value.year, value.monthValue - 1, value.dayOfMonth).show()
        }, enabled = enabled, contentPadding = PaddingValues(horizontal = 9.dp))
        AndroidPillButton(value.format(DateTimeFormatter.ofPattern("HH:mm")), {
            TimePickerDialog(context, { _, h, m -> change(value.toLocalDate().atTime(h, m)) },
                value.hour, value.minute, true).show()
        }, enabled = enabled, contentPadding = PaddingValues(horizontal = 9.dp))
    }
}
