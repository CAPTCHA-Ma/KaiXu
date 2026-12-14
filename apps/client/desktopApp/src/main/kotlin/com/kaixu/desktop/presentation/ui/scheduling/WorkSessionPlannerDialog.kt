package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.*
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionDraft
import com.kaixu.domain.model.scheduling.WorkSessionSaveResult
import com.kaixu.domain.model.tasks.deadline
import com.kaixu.domain.usecase.scheduling.WorkSessionSuggestions
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 工作区和日历复用同一批次。提交与冲突复核传入同一组 ID，任意时段改变都需要重新复核。 */
@Composable
internal fun WorkSessionPlannerDialog(
    taskId: String,
    useCases: WorkSessionUseCases,
    fromDate: String? = null,
    initialDraft: WorkSessionDraft? = null,
    onDismiss: () -> Unit,
    onSaved: (List<WorkSession>) -> Unit,
) = key(taskId, useCases) {
    val scope = rememberCoroutineScope()
    val planner = remember {
        val today = dayOf(System.currentTimeMillis())
        val first = initialDraft?.let { dayOf(it.startsAt) } ?: maxOf(today, fromDate?.let(LocalDate::parse) ?: today)
        SessionPlanner(first, initialDraft)
    }
    var retry by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<WorkSessionConfirmation?>(null) }
    val page = planner.page
    val lookup by produceState<Result<WorkSessionSuggestions>?>(null, page, retry) {
        value = null
        value = try {
            val data = useCases.suggestSlots(taskId, System.currentTimeMillis(), page.toString(), zone = RecordZone)
            planner.loaded(data)
            Result.success(data)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }
    fun close() {
        if (!saving) {
            if (planner.dirty) discard = true else onDismiss()
        }
    }
    fun submit() {
        if (saving) return
        val drafts = planner.drafts(taskId) ?: return
        val review = confirmation
        saving = true
        planner.message = null
        scope.launch {
            try {
                when (val result = useCases.create(drafts, review, RecordZone)) {
                    is WorkSessionSaveResult.Saved -> onSaved(result.sessions)
                    is WorkSessionSaveResult.NeedsConfirmation -> confirmation = result.confirmation
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                confirmation = null
                planner.message = (failure as? IllegalArgumentException)?.message ?: "未能保存，草稿已保留，请重试。"
            } finally {
                saving = false
            }
        }
    }

    val data = lookup?.getOrNull()?.takeIf { it.fromDate == page.toString() }
    val review = confirmation
    when {
        review != null -> RecordWorkSessionConflictModal(review, saving, ::submit) {
            if (!saving) {
                val affected = review.conflicts.firstOrNull()?.proposedSessionIds?.firstOrNull()
                    ?: review.pastDeadlineIds.firstOrNull()
                planner.parts.indexOfFirst { it.id == affected }.takeIf { it >= 0 }?.let(planner::select)
                confirmation = null
            }
        }
        discard -> RecordConfirmModal(
            "放弃这次安排？", "还有 ${planner.parts.size} 段没有保存。", "放弃草稿",
            confirmTag = "plan-discard", onConfirm = onDismiss, onDismiss = { discard = false },
        )
        else -> Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.widthIn(max = 924.dp).fillMaxWidth().testTag("plan-dialog"),
                shape = RoundedCornerShape(20.dp), color = Color.White, shadowElevation = 18.dp) {
                if (data == null) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        val failure = lookup?.exceptionOrNull()
                        if (failure == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else {
                            Text((failure as? IllegalArgumentException)?.message ?: "读取日程失败，草稿已保留。")
                            DesktopPillButton("重新读取", onClick = { retry++ })
                        }
                        DesktopPillButton("取消", ::close)
                    }
                } else {
                    PlannerContent(planner, data, saving, ::close, ::submit)
                }
            }
        }
    }
}

@Composable
private fun PlannerContent(
    planner: SessionPlanner,
    data: WorkSessionSuggestions,
    saving: Boolean,
    onClose: () -> Unit,
    onSubmit: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val deadline = RecordTimeFormatter.formatDeadline(data.task.deadline, false, data.nowMillis)
    val estimate = data.task.estimatedMinutes?.takeIf { it > 0 }
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(42.dp).background(palette.sessionTint, RoundedCornerShape(13.dp)),
                contentAlignment = Alignment.Center) {
                DesktopRecordGlyph(DesktopRecordGlyphKind.SESSION_PILL, palette.sessionAccent, modifier = Modifier.size(21.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(data.task.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = palette.ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull("安排工作时段", deadline?.label ?: "无截止时间", deadline?.hint,
                    estimate?.let { "预计 $it 分钟" }).joinToString("   ·   "), fontSize = 12.sp,
                    color = if (deadline?.isOverdue == true) palette.liveAccent else palette.muted)
            }
            Text("仅自己可见  ·  保存在本机", fontSize = 12.sp, color = palette.muted)
        }
        DesktopHairlineDivider()
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 514.dp)) {
            if (maxWidth >= 775.dp) {
                Row(Modifier.fillMaxSize()) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        SlotPicker(planner, data, !saving)
                    }
                    BatchSummary(planner, data, !saving, Modifier.width(284.dp).fillMaxHeight())
                }
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SlotPicker(planner, data, !saving)
                    }
                    BatchSummary(planner, data, !saving, Modifier.fillMaxWidth().height(320.dp))
                }
            }
        }
        DesktopHairlineDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val tip = planner.message ?: planner.warning(planner.active, data)
            Text(tip ?: "上海时间   ·   保存前会再次检查冲突",
                modifier = Modifier.weight(1f).testTag(if (planner.message != null) "plan-error" else "plan-summary"),
                color = if (tip != null) palette.liveAccent else palette.muted, fontSize = 12.sp)
            if (planner.canUndo) DesktopPillButton("撤销", planner::restore, Modifier.testTag("plan-undo"), enabled = !saving)
            DesktopPillButton("取消", onClose, Modifier.testTag("plan-dismiss"), DesktopPillTone.GHOST, enabled = !saving)
            DesktopPillButton(if (saving) "保存中…" else "保存 ${planner.parts.size} 个时段", onSubmit,
                Modifier.testTag("plan-save"), DesktopPillTone.PRIMARY, enabled = !saving,
                padding = PaddingValues(horizontal = 20.dp, vertical = 10.dp))
        }
    }
}

@Composable
private fun BatchSummary(planner: SessionPlanner, data: WorkSessionSuggestions, enabled: Boolean, modifier: Modifier) {
    val palette = currentKaiXuPalette
    val estimate = data.task.estimatedMinutes?.takeIf { it > 0 }
    val total = planner.total
    val planned = data.alreadyPlannedMinutes
    val listState = rememberLazyListState()
    var split by remember { mutableStateOf(false) }
    LaunchedEffect(planner.index, planner.parts.size) {
        val viewport = listState.layoutInfo
        val item = viewport.visibleItemsInfo.find { it.index == planner.index }
        if (item == null || item.offset < 0 || item.offset + item.size > viewport.viewportEndOffset) {
            listState.scrollToItem(planner.index)
        }
    }
    Column(modifier.background(DesktopSurfaceTokens.SubCardBg).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("本次安排", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = palette.ink, fontSize = 15.sp)
            Text("${planner.parts.size} 段", color = palette.muted, fontSize = 13.sp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("$total 分钟", Modifier.testTag("plan-total"), color = palette.ink,
                fontSize = 24.sp, fontWeight = FontWeight.Bold)
            if (estimate != null) {
                val left = estimate - total - planned
                val status = when {
                    left > 0 -> "还可安排 $left 分钟"
                    left == 0L -> "已排满预计时长"
                    else -> "超出预计时长 ${-left} 分钟"
                }
                Box(Modifier.fillMaxWidth().height(6.dp).background(DesktopSurfaceTokens.NeutralBorder, CircleShape)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(((planned + total).toFloat() / estimate).coerceAtMost(1f))
                        .background(palette.sessionAccent, CircleShape))
                    Box(Modifier.fillMaxHeight().fillMaxWidth((planned.toFloat() / estimate).coerceAtMost(1f))
                        .background(palette.muted, CircleShape))
                }
                Text((if (planned > 0) "原有 $planned 分钟 · " else "") + status,
                    color = palette.muted, fontSize = 12.sp, modifier = Modifier.testTag("plan-budget"))
            } else if (planned > 0) Text("原有安排 $planned 分钟", color = palette.muted, fontSize = 12.sp)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(planner.parts, key = { _, part -> part.id }) { i, part ->
                val active = i == planner.index
                val warning = planner.warning(part, data)
                DesktopSubSurface(Modifier.fillMaxWidth(), backgroundColor = if (active) palette.primarySoft else Color.White,
                    borderColor = if (active) palette.primary else DesktopSurfaceTokens.NeutralBorder) {
                    Row(Modifier.fillMaxWidth().padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).testTag("plan-part-$i").semantics { selected = active }
                            .desktopInteractive(remember { MutableInteractionSource() }, enabled) { planner.select(i) }
                            .padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("第 ${i + 1} 段  ·  " + RecordTimeFormatter.formatDateWithWeekday(part.date.toString(),
                                RecordZone.localDateOf(data.nowMillis)), fontSize = 12.sp, lineHeight = 15.sp,
                                color = if (active) palette.primary else palette.muted)
                            val range = part.slot?.let { RecordTimeFormatter.formatClockRange(it.startsAt, it.endsAt) }
                            Text((range ?: "待选时间") + if (part.endDays > 0) "  +${part.endDays} 天" else "",
                                color = palette.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp)
                            Text(warning ?: listOfNotNull("${part.duration} 分钟", part.note.trim().ifBlank { null })
                                .joinToString("  ·  "), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp,
                                color = if (warning != null) palette.liveAccent else palette.muted, lineHeight = 15.sp)
                        }
                        if (planner.parts.size > 1) DesktopPillButton("×", { planner.remove(i) },
                            Modifier.testTag("plan-remove-$i").semantics { contentDescription = "移除第 ${i + 1} 段" },
                            DesktopPillTone.GHOST, enabled = enabled, padding = PaddingValues(9.dp))
                    }
                }
            }
        }
        DesktopPillButton("＋  添加时段", { planner.add(data) }, Modifier.fillMaxWidth().testTag("plan-add"),
            DesktopPillTone.SOFT, enabled = enabled && planner.active.slot != null, padding = PaddingValues(vertical = 10.dp))
        DesktopPillButton("按空档拆分第 ${planner.index + 1} 段", { split = true },
            Modifier.fillMaxWidth().testTag("plan-split"), enabled = enabled && (planner.active.minutes ?: 0) > 1)
    }
    if (split) SplitPreview(planner, data) { split = false }
}
