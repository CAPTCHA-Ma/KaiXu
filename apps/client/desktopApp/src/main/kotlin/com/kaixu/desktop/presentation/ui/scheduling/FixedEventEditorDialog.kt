package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.WorkspaceDataSource
import com.kaixu.desktop.presentation.components.DesktopChoicePill
import com.kaixu.desktop.presentation.components.DesktopDropdownTrigger
import com.kaixu.desktop.presentation.components.DesktopFloatingDropdown
import com.kaixu.desktop.presentation.components.DesktopModalDialog
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSoftInput
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.EditScope
import com.kaixu.domain.model.scheduling.FixedEventDetail
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import com.kaixu.domain.usecase.scheduling.FixedEventConfirmation
import com.kaixu.domain.usecase.scheduling.FixedEventSaveResult
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.scheduling.ScheduleConflictKind
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private val EventTimeZone = ZoneId.of("Asia/Shanghai")
private val EventTimeFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT)

internal fun formatEventEditTime(millis: Long): String =
    EventTimeFormat.format(Instant.ofEpochMilli(millis).atZone(EventTimeZone))

/** 未改动显示值时沿用原毫秒值，避免只编辑标题却截断事件的秒或毫秒。 */
internal fun parseEventEditTime(text: String, originalMillis: Long): Long {
    val value = text.trim()
    if (value == formatEventEditTime(originalMillis)) return originalMillis
    require(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}").matches(value)) {
        "请按 yyyy-MM-dd HH:mm 输入日期和时间。"
    }
    try {
        val dateTime = LocalDateTime.parse(value, EventTimeFormat)
        require(dateTime.year in 1..9999) { "请输入有效年份。" }
        val offsets = EventTimeZone.rules.getValidOffsets(dateTime)
        require(offsets.size == 1) { "该时间在上海时区不存在或不唯一，请重新选择。" }
        return dateTime.toInstant(offsets.single()).toEpochMilli()
    } catch (_: DateTimeException) {
        throw IllegalArgumentException("日期或时间无效，请检查月份、日期及小时分钟。")
    }
}

private val weekdayLabels = listOf(1 to "一", 2 to "二", 3 to "三", 4 to "四", 5 to "五", 6 to "六", 7 to "日")
private val reminderOptions = listOf<Int?>(null, 0, 5, 10, 15, 30, 60)

/** 工作区与分屏日历共用所选课次的领域快照；写入时再核实权限、范围及冲突。 */
@Composable
internal fun FixedEventEditorDialog(
    detail: FixedEventDetail,
    workspaceSource: WorkspaceDataSource,
    useCases: FixedEventUseCases,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    onDeleted: () -> Unit = onSaved,
) {
    val initial = detail.initialDraft
    val baseStart = initial.startsAt
    val baseEnd = initial.endsAt
    var title by remember { mutableStateOf(initial.title) }
    var description by remember { mutableStateOf(initial.description.orEmpty()) }
    var start by remember { mutableStateOf(formatEventEditTime(baseStart)) }
    var end by remember { mutableStateOf(formatEventEditTime(baseEnd)) }
    var workspaceId by remember { mutableStateOf(initial.workspaceId) }
    var weekdays by remember { mutableStateOf(initial.repeatWeekdays.orEmpty()) }
    var repeatUntil by remember { mutableStateOf(initial.repeatUntil.orEmpty()) }
    var reminder by remember { mutableStateOf(initial.reminderOffsetMinutes) }
    var scope by remember { mutableStateOf(EditScope.THIS_OCCURRENCE) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<FixedEventConfirmation?>(null) }
    val scopeOwner = rememberCoroutineScope()

    var workspaceLoad by remember { mutableIntStateOf(0) }
    val workspaces by produceState<Result<List<Workspace>>?>(null, workspaceSource, workspaceLoad) {
        value = try {
            Result.success(workspaceSource.listWorkspaces(WorkspaceStatus.ACTIVE).filter { it.ownerUserId == workspaceSource.actorId || "UPDATE" in it.allowedActions.orEmpty() })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    fun buildDraft(): FixedEventDraft {
        val startsAt = parseEventEditTime(start, baseStart)
        val endsAt = parseEventEditTime(end, baseEnd)
        require(title.isNotBlank()) { "请输入事件标题。" }
        require(endsAt > startsAt) { "结束时间必须晚于开始时间。" }
        return FixedEventDraft(
            title = title,
            startsAt = startsAt,
            endsAt = endsAt,
            description = description,
            workspaceId = workspaceId,
            repeatWeekdays = if (scope == EditScope.THIS_AND_FUTURE) weekdays else null,
            repeatUntil = if (scope == EditScope.THIS_AND_FUTURE) repeatUntil.trim() else null,
            reminderOffsetMinutes = reminder,
        )
    }

    fun submit(confirmed: FixedEventConfirmation? = null) {
        if (saving || deleting) return
        val draft = try {
            buildDraft()
        } catch (invalid: IllegalArgumentException) {
            error = invalid.message
            confirmation = null
            return
        }
        saving = true
        error = null
        scopeOwner.launch(Dispatchers.Main.immediate) {
            try {
                val result = useCases.update(detail.target, draft, scope, confirmed, LocalZone.of("Asia/Shanghai"))
                when (result) {
                    is FixedEventSaveResult.Saved -> onSaved()
                    is FixedEventSaveResult.NeedsConfirmation -> confirmation = result.confirmation
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                confirmation = null
                error = failure.message ?: "保存失败，输入已保留，请重试。"
            } finally {
                saving = false
            }
        }
    }

    fun confirmDelete() {
        if (saving || deleting) return
        deleting = true
        error = null
        scopeOwner.launch(Dispatchers.Main.immediate) {
            try {
                if (useCases.delete(detail.target, scope, LocalZone.of("Asia/Shanghai"))) onDeleted()
                else error = "课次已不可用，请返回列表刷新。"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "删除失败，请重试。"
            } finally {
                deleting = false
                showDeleteConfirm = false
            }
        }
    }

    val palette = currentKaiXuPalette

    DesktopModalDialog(
        title = "编辑重复课次",
        subtitle = "时间使用上海时区（UTC+8）。",
        onDismissRequest = { if (!saving && !deleting) onDismiss() },
        maxWidth = 600.dp,
        modifier = Modifier.testTag("event-editor-dialog"),
        actions = {
            DesktopPillButton(
                text = "删除",
                onClick = { showDeleteConfirm = true },
                tone = DesktopPillTone.DANGER,
                enabled = !saving && !deleting,
                modifier = Modifier.testTag("event-editor-delete"),
            )
            Spacer(Modifier.weight(1f))
            DesktopPillButton(
                text = "取消",
                onClick = onDismiss,
                tone = DesktopPillTone.SECONDARY,
                enabled = !saving && !deleting,
            )
            DesktopPillButton(
                text = if (saving) "保存中…" else "保存",
                onClick = { submit() },
                tone = DesktopPillTone.PRIMARY,
                enabled = !saving && !deleting,
                modifier = Modifier.testTag("event-editor-save"),
            )
        },
    ) {
        Column(
            Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DesktopSoftInput(
                label = "标题",
                value = title,
                onValueChange = { title = it; error = null; confirmation = null },
                enabled = !saving,
                singleLine = true,
                inputTag = "event-editor-title",
            )
            DesktopSoftInput(
                label = "说明（选填）",
                value = description,
                onValueChange = { description = it; error = null; confirmation = null },
                enabled = !saving,
                singleLine = false,
                minHeight = 68.dp,
                inputTag = "event-editor-description",
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DesktopSoftInput(
                    label = "开始时间",
                    value = start,
                    onValueChange = { start = it; error = null; confirmation = null },
                    placeholder = "yyyy-MM-dd HH:mm",
                    enabled = !saving,
                    singleLine = true,
                    inputTag = "event-editor-start",
                    modifier = Modifier.weight(1f),
                )
                DesktopSoftInput(
                    label = "结束时间",
                    value = end,
                    onValueChange = { end = it; error = null; confirmation = null },
                    placeholder = "yyyy-MM-dd HH:mm",
                    enabled = !saving,
                    singleLine = true,
                    inputTag = "event-editor-end",
                    modifier = Modifier.weight(1f),
                )
            }
            workspaces?.getOrNull()?.let { choices ->
                WorkspacePicker(choices, workspaceId) { workspaceId = it; error = null; confirmation = null }
            }
            if (workspaces?.isFailure == true) {
                DesktopSubSurface(
                    backgroundColor = palette.liveAccent.copy(alpha = .08f),
                    borderColor = palette.liveAccent.copy(alpha = .28f),
                ) {
                    Text("读取工作区失败。", fontSize = 12.5.sp, color = palette.liveAccent)
                    DesktopPillButton(
                        text = "重试读取工作区",
                        onClick = { workspaceLoad++ },
                        tone = DesktopPillTone.SECONDARY,
                    )
                }
            }
            ReminderPicker(reminder) { reminder = it; error = null; confirmation = null }

            if (scope == EditScope.THIS_AND_FUTURE) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((value, label) in weekdayLabels) {
                        DesktopChoicePill(
                            label = label,
                            selected = value in weekdays,
                            onClick = {
                                weekdays = if (value in weekdays) weekdays - value else weekdays + value
                                error = null
                                confirmation = null
                            },
                            enabled = !saving,
                            modifier = Modifier.testTag("event-editor-weekday-$value"),
                        )
                    }
                }
                DesktopSoftInput(
                    label = "重复结束日期（含当天）",
                    value = repeatUntil,
                    onValueChange = { repeatUntil = it; error = null; confirmation = null },
                    placeholder = "yyyy-MM-dd",
                    enabled = !saving,
                    singleLine = true,
                    inputTag = "event-editor-until",
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("修改范围", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = palette.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopChoicePill(
                        label = "仅本次",
                        selected = scope == EditScope.THIS_OCCURRENCE,
                        onClick = { scope = EditScope.THIS_OCCURRENCE; error = null; confirmation = null },
                        enabled = !saving,
                        modifier = Modifier.testTag("event-editor-scope-this"),
                    )
                    DesktopChoicePill(
                        label = "本次及后续",
                        selected = scope == EditScope.THIS_AND_FUTURE,
                        onClick = { scope = EditScope.THIS_AND_FUTURE; error = null; confirmation = null },
                        enabled = !saving,
                        modifier = Modifier.testTag("event-editor-scope-future"),
                    )
                }
            }
            error?.let {
                DesktopSubSurface(
                    backgroundColor = palette.liveAccent.copy(alpha = .08f),
                    borderColor = palette.liveAccent.copy(alpha = .28f),
                ) {
                    Text(it, fontSize = 12.5.sp, color = palette.liveAccent, modifier = Modifier.testTag("event-editor-error"))
                }
            }
        }
    }

    confirmation?.let { pending ->
        DesktopModalDialog(
            title = "与本人日程重叠",
            subtitle = "以下安排与本次事件重叠。可返回修改，或明确保留重叠后保存。",
            onDismissRequest = { if (!saving) confirmation = null },
            maxWidth = 480.dp,
            modifier = Modifier.testTag("event-conflict-dialog"),
            actions = {
                DesktopPillButton(
                    text = "返回修改",
                    onClick = { confirmation = null },
                    tone = DesktopPillTone.SECONDARY,
                    enabled = !saving,
                )
                DesktopPillButton(
                    text = if (saving) "正在复查…" else "仍然保存",
                    onClick = { submit(pending) },
                    tone = DesktopPillTone.PRIMARY,
                    enabled = !saving,
                )
            },
        ) {
            Column(
                Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pending.conflicts.forEach { conflict ->
                    val label = if (conflict.kind == ScheduleConflictKind.WORK_SESSION) "我的工作时段" else conflict.title
                    DesktopSubSurface {
                        Text(
                            "$label\n${formatEventEditTime(conflict.startsAt)} — ${formatEventEditTime(conflict.endsAt)}",
                            fontSize = 12.5.sp,
                            color = palette.ink,
                        )
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        DesktopModalDialog(
            title = "删除固定事件？",
            subtitle = "删除后不会出现在日程中。",
            onDismissRequest = { if (!deleting) showDeleteConfirm = false },
            maxWidth = 440.dp,
            modifier = Modifier.testTag("event-delete-dialog"),
            actions = {
                DesktopPillButton(
                    text = "取消",
                    onClick = { showDeleteConfirm = false },
                    tone = DesktopPillTone.SECONDARY,
                    enabled = !deleting,
                )
                DesktopPillButton(
                    text = if (deleting) "删除中…" else "确认删除",
                    onClick = { confirmDelete() },
                    tone = DesktopPillTone.DANGER,
                    enabled = !deleting,
                )
            },
        ) {
            Text("这是重复事件的一次课次，请选择删除范围。", fontSize = 12.5.sp, color = palette.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopChoicePill(
                    label = "仅本次",
                    selected = scope == EditScope.THIS_OCCURRENCE,
                    onClick = { scope = EditScope.THIS_OCCURRENCE },
                    enabled = !deleting,
                )
                DesktopChoicePill(
                    label = "本次及后续",
                    selected = scope == EditScope.THIS_AND_FUTURE,
                    onClick = { scope = EditScope.THIS_AND_FUTURE },
                    enabled = !deleting,
                )
            }
        }
    }
}

@Composable
private fun WorkspacePicker(
    workspaces: List<Workspace>,
    selectedId: String?,
    onSelected: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val options = remember(workspaces) { listOf<Workspace?>(null) + workspaces }
    val selected = workspaces.firstOrNull { it.id == selectedId }
    Box(Modifier.fillMaxWidth()) {
        DesktopDropdownTrigger(
            label = if (selectedId == null) "不关联工作区（独立事件）" else "工作区：${selected?.name ?: "已不可用"}",
            expanded = expanded,
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth().testTag("event-editor-workspace"),
        )
        DesktopFloatingDropdown(
            expanded = expanded,
            items = options,
            selectedItem = selected,
            itemLabel = { ws ->
                if (ws == null) "不关联工作区（独立事件）"
                else "${ws.name}（${if (ws.kind.name == "COURSE") "课程" else "项目"}）"
            },
            onSelect = { onSelected(it?.id) },
            onDismissRequest = { expanded = false },
            alignment = Alignment.TopStart,
            yOffsetDp = 38.dp,
            minWidth = 220.dp,
            maxWidth = 360.dp,
        )
    }
}

@Composable
private fun ReminderPicker(selected: Int?, onSelected: (Int?) -> Unit) {
    fun label(minutes: Int?) = when (minutes) {
        null -> "不设置"
        0 -> "准时"
        else -> "提前 $minutes 分钟"
    }
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        DesktopDropdownTrigger(
            label = "站内提醒：${label(selected)}",
            expanded = expanded,
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth().testTag("event-editor-reminder"),
        )
        DesktopFloatingDropdown(
            expanded = expanded,
            items = reminderOptions,
            selectedItem = selected,
            itemLabel = { label(it) },
            onSelect = onSelected,
            onDismissRequest = { expanded = false },
            alignment = Alignment.TopStart,
            yOffsetDp = 38.dp,
            minWidth = 180.dp,
        )
    }
}
