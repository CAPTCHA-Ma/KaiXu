package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.ui.records.*
import com.kaixu.domain.model.tasks.TaskDeadline
import com.kaixu.domain.model.tasks.TaskDraft
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.workspaces.Workspace
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun workspaceToday(): LocalDate = LocalDate.now(ZoneId.of("Asia/Shanghai"))

@Composable
internal fun WorkspaceTaskAction(space: Workspace, tools: WorkspaceTools, accountSpace: Boolean) {
    var creating by remember { mutableStateOf(false) }
    var savedId by remember { mutableStateOf<String?>(null) }
    savedId?.let { id ->
        LaunchedEffect(id) { delay(8000); savedId = null }
        DesktopPillButton("已创建 · 查看任务", { tools.openRecord(LocalRecordTarget(RecordKind.TASK, id)) },
            Modifier.testTag("workspace-saved-task"), tone = DesktopPillTone.SOFT)
    }
    DesktopPillButton("新建任务", { creating = true }, Modifier.testTag("workspace-new-task"),
        tone = DesktopPillTone.PRIMARY)
    if (!creating) return

    var title by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("") }
    var priority by remember { mutableStateOf(TaskPriority.NORMAL) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val today = remember { workspaceToday() }
    fun save() {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            val task = try {
                val deadline = when {
                    time.isNotBlank() -> TaskDeadline.ExactTime(
                        requireNotNull(RecordTimeFormatter.parseDateAndClock(date, time)) { "请同时填写有效的截止日期和时间" },
                    )
                    date.isNotBlank() -> TaskDeadline.DateOnly(date.trim())
                    else -> TaskDeadline.None
                }
                val estimate = minutes.trim().takeIf { it.isNotEmpty() }?.let {
                    requireNotNull(it.toIntOrNull()?.takeIf { n -> if (accountSpace) n in 1..100000 else n >= 0 }) {
                        if (accountSpace) "账号任务预估为 1–100000 分钟" else "预计时长请填写非负整数"
                    }
                }
                tools.tasks.createFromDraft(TaskDraft(
                    title = title, description = notes.trim().ifEmpty { null }, workspaceId = space.id,
                    priority = priority, deadline = deadline, estimatedMinutes = estimate,
                ))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = (failure as? IllegalArgumentException)?.message ?: "任务未能保存，请检查工作区状态后重试。"
                return@launch
            } finally {
                busy = false
            }
            creating = false
            savedId = task.id
            tools.onSaved(space.id)
        }
    }
    WorkspaceForm("新建任务", "所属工作区 · ${space.name}", busy, error, { creating = false }, ::save, "创建任务") {
        RecordCompactInput("任务名称", title, { title = it; error = null }, "要完成什么？", !busy,
            inputTag = "workspace-task-title")
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FormCaption("优先级")
            RecordOptionChipRow(listOf(TaskPriority.LOW to "低", TaskPriority.NORMAL to "普通",
                TaskPriority.HIGH to "高", TaskPriority.URGENT to "紧急"), priority, { priority = it }, !busy, "task-priority")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DateField("截止日期", date, "task-date", !busy, Modifier.weight(2.1f)) { date = it; error = null }
            RecordCompactInput("截止时间", time, { time = it; error = null }, "HH:mm", !busy,
                Modifier.weight(1f), "task-time")
            RecordCompactInput("预计用时（分钟）", minutes, { minutes = it; error = null }, "选填", !busy,
                Modifier.weight(1f), "task-minutes")
        }
        val shortcuts = listOf("" to "无截止", today.toString() to "今天",
            today.plusDays(1).toString() to "明天", today.plusWeeks(1).toString() to "一周后")
        RecordOptionChipRow(shortcuts, date, {
            date = it
            if (date.isEmpty()) time = ""
            error = null
        }, !busy, "task-shortcut")
        RecordTextBlock("任务说明", notes, editPlaceholder = "补充要求或完成标准", onDraftChange = { notes = it },
            enabled = !busy, inputTag = "workspace-task-notes")
    }
}
