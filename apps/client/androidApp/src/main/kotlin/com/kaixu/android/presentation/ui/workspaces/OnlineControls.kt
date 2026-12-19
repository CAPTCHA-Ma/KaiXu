package com.kaixu.android.presentation.ui.workspaces

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.data.*
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.data.datasource.remote.ReadTask
import com.kaixu.domain.model.tasks.TaskStatus
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
internal fun QuickInput(label: String, submit: String, send: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    AndroidPillButton(submit, { open = true }, tone = AndroidPillTone.SOFT, minHeight = 36.dp)
    if (!open) return
    var value by remember { mutableStateOf("") }
    AndroidModalDialog(
        title = submit,
        onDismissRequest = { open = false },
        actions = {
            AndroidPillButton("取消", { open = false }, tone = AndroidPillTone.SECONDARY)
            AndroidPillButton("提交", { open = false; send(value.trim()) }, tone = AndroidPillTone.PRIMARY, enabled = value.isNotBlank())
        },
    ) {
        AndroidSoftInput(label = label, value = value, onValueChange = { value = it }, singleLine = false)
    }
}

@Composable
internal fun ConfirmAction(label: String, detail: String, run: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    AndroidPillButton(label, { open = true }, tone = AndroidPillTone.GHOST, minHeight = 36.dp)
    if (open) AndroidModalDialog(
        title = label,
        onDismissRequest = { open = false },
        actions = {
            AndroidPillButton("取消", { open = false }, tone = AndroidPillTone.SECONDARY)
            AndroidPillButton("确认", { open = false; run() }, tone = AndroidPillTone.DANGER)
        },
    ) {
        Text(detail, fontSize = 13.5.sp, color = AndroidKaiXuColors.Ink, lineHeight = 20.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskControls(task: ReadTask, focus: Focus?, draft: Action.Edit?, send: (Action) -> Unit) {
    if (task.status == TaskStatus.COMPLETED) {
        AndroidPillButton("重新打开任务", { send(Action.Reopen(task)) }, tone = AndroidPillTone.PRIMARY)
        return
    }
    var title by remember(task) { mutableStateOf(task.title) }
    var date by remember(task) { mutableStateOf(task.deadlineDate.orEmpty()) }
    if (draft != null) {
        AndroidSubSurface(backgroundColor = AndroidKaiXuColors.PrimarySoft, borderColor = AndroidKaiXuColors.PrimaryBorder) {
            Text("上次未确认的修改：${draft.title} · ${draft.date ?: "无日期"}", fontSize = 12.5.sp, color = AndroidKaiXuColors.Ink)
            AndroidPillButton("载入草稿，核对后再保存", {
                title = draft.title
                date = draft.date.orEmpty()
            }, tone = AndroidPillTone.SOFT, minHeight = 34.dp)
        }
    }
    val valid = date.isEmpty() || runCatching { LocalDate.parse(date) }.isSuccess
    AndroidSoftInput(
        label = "任务名称",
        value = title,
        onValueChange = { title = it },
    )
    AndroidSoftInput(
        label = "截止日期 YYYY-MM-DD",
        value = date,
        onValueChange = { date = it.trim() },
        isError = !valid,
        supportingText = if (task.deadlineAt != null) "填写日期将替换原截止时间，留空保留原时间" else "留空表示无截止日期",
    )
    var cancel by remember(task) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            cancel,
            { cancel = it },
            colors = CheckboxDefaults.colors(checkedColor = AndroidKaiXuColors.Primary),
        )
        Text("完成时取消本人未来工作时段", fontSize = 13.sp, color = AndroidKaiXuColors.Ink)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AndroidPillButton(
            text = "保存修改",
            onClick = { send(Action.Edit(task, title, date.ifEmpty { null })) },
            tone = AndroidPillTone.PRIMARY,
            enabled = valid && title.isNotBlank() && (title.trim() != task.title || date != task.deadlineDate.orEmpty()),
        )
        AndroidPillButton("完成任务", { send(Action.Complete(task, cancel)) }, tone = AndroidPillTone.SOFT)
        if (focus == null || focus.status !in setOf("ACTIVE", "PAUSED")) {
            AndroidPillButton("开始 25 分钟专注", { send(Action.Start(task.id)) }, tone = AndroidPillTone.SECONDARY)
        }
    }
}

@Composable
internal fun FocusControls(focus: Focus, send: (Action) -> Unit) {
    val running = focus.status == "ACTIVE"
    if (!running && focus.status != "PAUSED") return
    AndroidSubSurface(
        backgroundColor = if (running) AndroidKaiXuColors.SessionTint else AndroidKaiXuColors.SharedTint,
        borderColor = (if (running) AndroidKaiXuColors.SessionAccent else AndroidKaiXuColors.SharedAccent).copy(alpha = .32f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                if (running) "专注中" else "专注暂停",
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp,
                color = if (running) AndroidKaiXuColors.SessionAccent else AndroidKaiXuColors.SharedAccent,
                modifier = Modifier.weight(1f),
            )
            AndroidPillButton(
                text = if (running) "暂停" else "继续",
                onClick = { send(Action.ChangeFocus(focus, if (running) Transition.PAUSE else Transition.RESUME)) },
                tone = AndroidPillTone.SECONDARY,
                minHeight = 34.dp,
            )
            AndroidPillButton(
                text = "结束专注",
                onClick = { send(Action.ChangeFocus(focus, Transition.STOP)) },
                tone = AndroidPillTone.PRIMARY,
                minHeight = 34.dp,
            )
        }
    }
}

@Composable
internal fun SlotControls(slot: Slot, send: (Action) -> Unit) {
    val format = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    AndroidPanelCard {
        Text(
            "${slot.start.format(format)} 至 ${slot.end.format(format)}  ${slot.start.offset}",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = AndroidKaiXuColors.Ink,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AndroidPillButton("提前 15 分钟", { send(Action.Shift(slot, -15)) }, tone = AndroidPillTone.SECONDARY, minHeight = 36.dp)
            AndroidPillButton("推迟 15 分钟", { send(Action.Shift(slot, 15)) }, tone = AndroidPillTone.SOFT, minHeight = 36.dp)
        }
    }
}
