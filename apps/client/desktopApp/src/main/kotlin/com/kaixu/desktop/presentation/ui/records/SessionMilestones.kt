package com.kaixu.desktop.presentation.ui.records

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 工作时段关联阶段与步骤清单：
 * - 时段仅关联任务阶段（Stage），关联后自动展开各阶段下的步骤为可勾选清单并同步回写任务进度；
 * - 在完成时段 / 结束专注时复用为「阶段进度核对」，提供未完成阶段一键顺延或补排续做入口。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SessionMilestones(
    detail: WorkSessionDetail,
    cases: WorkSessionUseCases,
    busy: Boolean,
    rollover: ((WorkSession?, WorkSessionDraft?) -> Unit)? = null,
) {
    val task = detail.task ?: return
    val session = detail.session
    val goals = detail.resolvedMilestones
    val settling = rollover != null
    if (task.stages.isEmpty() || goals.isEmpty() && (settling || !detail.canEdit)) return

    val palette = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    var managing by remember(session.id) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val enabled = !busy && !saving
    val tag = if (settling) "settle" else "milestone"

    fun save(action: suspend () -> Unit) {
        if (!enabled) return
        saving = true
        error = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = (failure as? IllegalArgumentException)?.message ?: "无法保存，请刷新后重试"
            } finally {
                saving = false
            }
        }
    }

    val groupedStages = remember(goals) { goals.groupBy { it.stage } }
    val allDisplayedSteps = remember(groupedStages) {
        groupedStages.flatMap { (stage, targets) ->
            if (targets.any { it.step == null }) stage.steps else targets.mapNotNull { it.step }
        }
    }
    val badgeText = when {
        groupedStages.isEmpty() -> null
        allDisplayedSteps.isNotEmpty() -> "${allDisplayedSteps.count { it.done }} / ${allDisplayedSteps.size} 步"
        else -> "${groupedStages.keys.count { it.status == TaskStatus.COMPLETED }} / ${groupedStages.size} 阶段"
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        RecordSectionTitle(
            title = if (settling) "阶段进度核对" else "关联阶段与步骤",
            badge = badgeText,
            trailing = if (!settling && detail.canEdit) {
                {
                    DesktopPillButton(
                        text = if (managing) "完成" else "关联阶段",
                        tone = if (managing) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY,
                        enabled = enabled,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 4.5.dp),
                        onClick = { managing = !managing },
                        modifier = Modifier.testTag("manage-targets"),
                    )
                }
            } else null,
        )

        if (managing) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(DesktopSurfaceTokens.SubCardBg)
                    .border(1.dp, DesktopSurfaceTokens.SubCardBorder, RoundedCornerShape(11.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MilestonePickerSection(
                    stages = task.stages,
                    selected = session.milestones,
                    enabled = enabled,
                    tag = "manage-target",
                    title = "选择本时段推进的阶段（可多选）",
                ) { refs ->
                    save { cases.updateMilestones(session, refs) }
                }
            }
        }

        if (groupedStages.isEmpty() && !managing) {
            Text(
                text = "暂未关联任务阶段，可点击右上角「关联阶段」为本时段分配目标。",
                style = TextStyle(fontSize = 12.sp),
                color = palette.muted,
            )
        }

        if (!detail.canEditTask && groupedStages.isNotEmpty()) {
            Text("任务内容只读，可查看关联阶段与步骤进度。", color = palette.muted, fontSize = 11.5.sp)
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((stage, targets) in groupedStages) {
                val whole = targets.any { it.step == null }
                val steps = if (whole) stage.steps else targets.mapNotNull { it.step }
                val completed = stage.status == TaskStatus.COMPLETED
                val allStepsDone = stage.steps.all { it.done }
                val shape = RoundedCornerShape(11.dp)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(DesktopSurfaceTokens.SubCardBg.copy(alpha = .72f))
                        .border(1.dp, DesktopSurfaceTokens.HairlineDivider, shape)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = stage.name,
                                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (completed) palette.muted else palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (steps.isNotEmpty()) {
                                    Text(
                                        text = "${steps.count { it.done }}/${steps.size}",
                                        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                                        color = palette.muted,
                                    )
                                }
                            }
                            stage.goal?.takeIf { it.isNotBlank() }?.let { goal ->
                                Text(
                                    text = goal,
                                    style = TextStyle(fontSize = 11.5.sp),
                                    color = palette.muted,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        if (completed) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0xFFECFDF5))
                                    .padding(horizontal = 8.dp, vertical = 2.5.dp),
                            ) {
                                Text(
                                    text = "已完成",
                                    style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = Color(0xFF047857),
                                )
                            }
                        } else if (detail.canEditTask && allStepsDone) {
                            DesktopPillButton(
                                text = "标记阶段完成",
                                tone = DesktopPillTone.SOFT,
                                enabled = enabled,
                                padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                                onClick = { save { cases.toggleMilestone.completeStage(session, stage.id) } },
                                modifier = Modifier.testTag("$tag-complete-${stage.id}"),
                            )
                        }
                    }

                    if (steps.isNotEmpty()) {
                        DesktopHairlineDivider()
                        RecordSteps(
                            items = steps,
                            accentColor = palette.sessionAccent,
                            tagPrefix = "$tag-${stage.id}",
                            enabled = enabled && detail.canEditTask,
                            editing = false,
                            showHeader = false,
                        ) { updated ->
                            val changed = updated.first { it !in steps }
                            save { cases.toggleMilestone(session, changed.id, changed.done) }
                        }
                    } else if (!completed) {
                        Text(
                            text = "该阶段暂未添加细分步骤",
                            style = TextStyle(fontSize = 11.5.sp),
                            color = palette.subtle,
                        )
                    }
                }
            }
        }

        if (rollover != null) {
            val pending = goals.filterNot { it.done }
            val settlementShape = RoundedCornerShape(11.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(settlementShape)
                    .background(if (pending.isEmpty()) Color(0xFFECFDF5) else DesktopSurfaceTokens.SubCardBg)
                    .border(
                        1.dp,
                        if (pending.isEmpty()) Color(0xFF10B981).copy(alpha = .32f) else DesktopSurfaceTokens.SubCardBorder,
                        settlementShape,
                    )
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (pending.isEmpty()) {
                    Text(
                        text = "本段关联阶段已全部完成",
                        style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                        color = Color(0xFF047857),
                    )
                }
                if (detail.canEdit && detail.canComplete) {
                    val revision by cases.revision.collectAsState()
                    var next by remember(revision, session) { mutableStateOf<WorkSession?>(null) }
                    var options by remember(revision, session) { mutableStateOf<List<WorkSessionDraft>?>(null) }
                    LaunchedEffect(revision, session, pending) {
                        try {
                            val from = maxOf(session.endsAt, System.currentTimeMillis())
                            next = cases.listByTask(task.id).firstOrNull {
                                it.status == WorkSessionStatus.PLANNED && it.startsAt >= from
                            }
                            if (pending.isNotEmpty() && next == null) {
                                val minutes = pending.groupBy { it.stage }.map { (stage, refs) ->
                                    val estimate = stage.estimatedMinutes ?: 30
                                    if (refs.any { it.step == null }) estimate
                                    else estimate * refs.size / stage.steps.size.coerceAtLeast(1)
                                }.sum().coerceIn(15, 120)
                                options = cases.suggestSlots(task.id, from, durationMinutes = minutes, zone = RecordZone)
                                    .slots.take(3).map { WorkSessionDraft(task.id, it.startsAt, it.endsAt) }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = "暂时无法读取后续安排，仍可单独完成本段。"
                        }
                    }
                    val target = next
                    if (pending.isEmpty()) {
                        if (target != null) {
                            Text("后续时段已保留，可在任务详情调整。", color = palette.muted, fontSize = 12.sp)
                        }
                    } else if (target != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("还有 ${pending.size} 项未完成", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = palette.ink)
                                Text("下一时段 · ${target.displayRange()}", fontSize = 11.5.sp, color = palette.muted)
                            }
                            DesktopPillButton(
                                text = "完成并顺延",
                                tone = DesktopPillTone.SOFT,
                                enabled = enabled,
                                padding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
                                onClick = { rollover(target, null) },
                                modifier = Modifier.testTag("settle-next"),
                            )
                        }
                    } else options?.let { slots ->
                        Text(
                            text = if (slots.isEmpty()) "未来七天没有合适空档，可在任务详情另排。" else "还有 ${pending.size} 项未完成，可完成本段并补排续做：",
                            color = palette.muted,
                            fontSize = 12.sp,
                        )
                        if (slots.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                slots.forEachIndexed { index, draft ->
                                    val start = RecordTimeFormatter.formatDateTimeCompact(draft.startsAt)
                                    val end = RecordTimeFormatter.formatClock(draft.endsAt)
                                    DesktopPillButton(
                                        text = "$start – $end",
                                        tone = DesktopPillTone.SECONDARY,
                                        enabled = enabled,
                                        padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                        onClick = { rollover(null, draft) },
                                        modifier = Modifier.testTag("settle-slot-$index"),
                                    )
                                }
                            }
                        }
                    }
                }
                if (detail.canEditTask) {
                    var block by remember { mutableStateOf(false) }
                    var reason by remember(task.blockedNote) { mutableStateOf(task.blockedNote.orEmpty()) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        DesktopPillButton(
                            text = if (block) "收起阻塞说明" else "记录阻塞原因",
                            tone = DesktopPillTone.GHOST,
                            enabled = enabled,
                            padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            onClick = { block = !block },
                            modifier = Modifier.testTag("settle-block"),
                        )
                    }
                    if (block) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RecordCompactInput(
                                label = "写入任务并暂停自动排期",
                                value = reason,
                                onValueChange = { reason = it },
                                placeholder = "填写阻塞原因…",
                                enabled = enabled,
                                modifier = Modifier.weight(1f),
                                inputTag = "settle-reason",
                            )
                            DesktopPillButton(
                                text = "保存",
                                tone = DesktopPillTone.SOFT,
                                enabled = enabled && reason.isNotBlank(),
                                padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                onClick = { save { cases.toggleMilestone.block(session, reason); block = false } },
                                modifier = Modifier.testTag("settle-block-save"),
                            )
                        }
                    }
                }
            }
        }
        error?.let { Text(it, color = palette.liveAccent, fontSize = 12.sp) }
    }
}
