package com.kaixu.android.presentation.ui.workspaces

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kaixu.android.data.*
import com.kaixu.data.datasource.remote.ReadTask
import com.kaixu.domain.model.tasks.TaskStatus
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
internal fun QuickInput(label: String, submit: String, send: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text(submit) }
    if (!open) return
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(submit) },
        text = { OutlinedTextField(value, { value = it }, label = { Text(label) }, maxLines = 5) },
        confirmButton = {
            Button(enabled = value.isNotBlank(), onClick = {
                open = false
                send(value.trim())
            }) { Text("提交") }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } },
    )
}

@Composable
internal fun ConfirmAction(label: String, detail: String, run: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text(label) }
    if (open) AlertDialog(
        onDismissRequest = { open = false }, title = { Text(label) }, text = { Text(detail) },
        confirmButton = { Button(onClick = { open = false; run() }) { Text("确认") } },
        dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } },
    )
}

@Composable
internal fun TaskControls(task: ReadTask, focus: Focus?, draft: Action.Edit?, send: (Action) -> Unit) {
    if (task.status == TaskStatus.COMPLETED) {
        Button(onClick = { send(Action.Reopen(task)) }) { Text("重新打开任务") }
        return
    }
    var title by remember(task) { mutableStateOf(task.title) }
    var date by remember(task) { mutableStateOf(task.deadlineDate.orEmpty()) }
    if (draft != null) {
        Text("上次未确认的修改：${draft.title} · ${draft.date ?: "无日期"}")
        TextButton(onClick = {
            title = draft.title
            date = draft.date.orEmpty()
        }) { Text("载入草稿，核对后再保存") }
    }
    val valid = date.isEmpty() || runCatching { LocalDate.parse(date) }.isSuccess
    OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text("任务名称") })
    OutlinedTextField(date, { date = it.trim() }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text("截止日期 YYYY-MM-DD") }, isError = !valid,
        supportingText = {
            Text(if (task.deadlineAt != null) "填写日期将替换原截止时间，留空保留原时间" else "留空表示无截止日期")
        })
    Button(
        enabled = valid && title.isNotBlank() && (title.trim() != task.title || date != task.deadlineDate.orEmpty()),
        onClick = { send(Action.Edit(task, title, date.ifEmpty { null })) },
    ) { Text("保存修改") }
    var cancel by remember(task) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(cancel, { cancel = it })
        Text("完成时取消本人未来工作时段")
    }
    Button(onClick = { send(Action.Complete(task, cancel)) }) { Text("完成任务") }
    if (focus == null || focus.status !in setOf("ACTIVE", "PAUSED")) {
        OutlinedButton(onClick = { send(Action.Start(task.id)) }) { Text("开始 25 分钟专注") }
    }
}

@Composable
internal fun FocusControls(focus: Focus, send: (Action) -> Unit) {
    val running = focus.status == "ACTIVE"
    if (!running && focus.status != "PAUSED") return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (running) "专注中" else "专注暂停")
        TextButton(onClick = {
            send(Action.ChangeFocus(focus, if (running) Transition.PAUSE else Transition.RESUME))
        }) { Text(if (running) "暂停" else "继续") }
        TextButton(onClick = { send(Action.ChangeFocus(focus, Transition.STOP)) }) { Text("结束专注") }
    }
}

@Composable
internal fun SlotControls(slot: Slot, send: (Action) -> Unit) {
    val format = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("${slot.start.format(format)} 至 ${slot.end.format(format)}  ${slot.start.offset}")
            Row {
                TextButton(onClick = { send(Action.Shift(slot, -15)) }) { Text("提前 15 分钟") }
                TextButton(onClick = { send(Action.Shift(slot, 15)) }) { Text("推迟 15 分钟") }
            }
        }
    }
}
