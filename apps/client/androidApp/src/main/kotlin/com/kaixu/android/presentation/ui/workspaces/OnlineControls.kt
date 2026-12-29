package com.kaixu.android.presentation.ui.workspaces

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.data.*
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.data.datasource.remote.ReadTask
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStatus
import kotlinx.coroutines.CancellationException

@Composable
internal fun QuickInput(
    label: String,
    submit: String,
    tone: AndroidPillTone = AndroidPillTone.SOFT,
    send: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    AndroidPillButton(
        text = submit,
        onClick = { open = true },
        tone = tone,
        minHeight = 34.dp,
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
    )
    if (!open) return
    var value by remember { mutableStateOf("") }
    AndroidModalDialog(
        title = submit,
        onDismissRequest = { open = false },
        actions = {
            AndroidPillButton("取消", { open = false }, tone = AndroidPillTone.SECONDARY)
            AndroidPillButton(
                text = "确认",
                onClick = {
                    open = false
                    send(value.trim())
                },
                tone = AndroidPillTone.PRIMARY,
                enabled = value.isNotBlank(),
            )
        },
    ) {
        AndroidSoftInput(
            label = label,
            value = value,
            onValueChange = { value = it },
            singleLine = label != "粘贴文字，保存为待确认候选",
        )
    }
}

@Composable
internal fun ConfirmAction(label: String, detail: String, run: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    AndroidPillButton(
        text = label,
        onClick = { open = true },
        tone = AndroidPillTone.SECONDARY,
        minHeight = 34.dp,
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
    )
    if (open) {
        AndroidModalDialog(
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskControls(task: ReadTask, focus: Focus?, send: (Action) -> Unit) {
    if (task.status == TaskStatus.COMPLETED) {
        AndroidPillButton("重新打开任务", { send(Action.Reopen(task)) }, tone = AndroidPillTone.PRIMARY)
        return
    }
    var cancel by remember(task) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(
            checked = cancel,
            onCheckedChange = { cancel = it },
            colors = CheckboxDefaults.colors(checkedColor = AndroidKaiXuColors.Primary),
        )
        Text("完成时取消本人未来工作时段", fontSize = 13.sp, color = AndroidKaiXuColors.Ink)
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AndroidPillButton("完成任务", { send(Action.Complete(task, cancel)) }, tone = AndroidPillTone.SOFT)
        if (focus == null || focus.status !in setOf("ACTIVE", "PAUSED")) {
            AndroidPillButton("25 分钟专注", { send(Action.Start(task.id)) }, tone = AndroidPillTone.SECONDARY)
        }
    }
}

@Composable
internal fun FocusControls(
    focus: Focus,
    send: (Action) -> Unit,
    overview: AccountOverview? = null,
    fallbackTaskStages: List<TaskStage> = emptyList(),
) {
    val running = focus.status == "ACTIVE"
    if (!running && focus.status != "PAUSED") return
    val accent = if (running) AndroidKaiXuColors.SessionAccent else AndroidKaiXuColors.SharedAccent
    val tint = if (running) AndroidKaiXuColors.SessionTint else AndroidKaiXuColors.SharedTint
    val syncRevision = overview?.sources?.sync?.changes?.collectAsState()?.value

    val focusStages by produceState<List<TaskStage>>(
        initialValue = resolveFocusStages(emptyList(), fallbackTaskStages),
        focus.workSessionId,
        focus.taskId,
        overview,
        syncRevision,
        fallbackTaskStages,
    ) {
        value = try {
            if (overview == null) {
                resolveFocusStages(emptyList(), fallbackTaskStages)
            } else {
                val sessionDetail = focus.workSessionId?.let { overview.graph.workSessionUseCases.getDetail(it) }
                val sessionStages = sessionDetail?.resolvedMilestones
                    .orEmpty()
                    .map { it.stage }
                    .distinctBy { it.id }
                val taskStages = sessionDetail?.task?.stages
                    ?: focus.taskId?.let { overview.sources.tasks.findTaskById(it)?.stages }
                    ?: fallbackTaskStages
                resolveFocusStages(sessionStages, taskStages)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            resolveFocusStages(emptyList(), fallbackTaskStages)
        }
    }
    var stagesExpanded by remember(focus.id) { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (stagesExpanded) 180f else 0f,
        animationSpec = tween(180),
        label = "focus-stages-chevron",
    )

    AndroidSubSurface(
        backgroundColor = tint,
        borderColor = accent.copy(alpha = .32f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AndroidVectorGlyph(kind = AndroidGlyphKind.CLOCK, color = accent, modifier = Modifier.size(16.dp))
            Text(
                text = if (running) "专注进行中" else "专注已暂停",
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp,
                color = accent,
                modifier = Modifier.weight(1f),
            )
            AndroidPillButton(
                text = if (running) "暂停" else "继续",
                onClick = { send(Action.ChangeFocus(focus, if (running) Transition.PAUSE else Transition.RESUME)) },
                tone = AndroidPillTone.SECONDARY,
                minHeight = 32.dp,
            )
            AndroidPillButton(
                text = "结束",
                onClick = { send(Action.ChangeFocus(focus, Transition.STOP)) },
                tone = AndroidPillTone.PRIMARY,
                minHeight = 32.dp,
            )
        }

        if (focusStages.isNotEmpty()) {
            val totalSteps = focusStages.sumOf { it.steps.size }
            val doneSteps = focusStages.sumOf { st -> st.steps.count { it.done } }
            val label = buildString {
                append("当前推进阶段 · ")
                append(if (focusStages.size == 1) focusStages.first().name else "${focusStages.size} 个阶段")
                if (totalSteps > 0) append("（$doneSteps/$totalSteps 步）")
            }
            AndroidHairlineDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { stagesExpanded = !stagesExpanded }
                    .padding(vertical = 3.dp)
                    .testTag("android-focus-stages-toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (stagesExpanded) "收起" else "展开核对",
                        fontSize = 11.5.sp,
                        color = accent,
                    )
                    AndroidVectorGlyph(
                        kind = AndroidGlyphKind.CHEVRON_DOWN,
                        color = accent,
                        modifier = Modifier.size(13.dp).rotate(chevronRotation),
                    )
                }
            }
            AnimatedVisibility(
                visible = stagesExpanded,
                enter = fadeIn(tween(160)) + expandVertically(tween(200)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(160)),
            ) {
                Column(
                    modifier = Modifier.padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    focusStages.forEach { stage ->
                        ReadOnlyStageCard(
                            stage = stage,
                            index = null,
                            compact = true,
                            accentColor = accent,
                        )
                    }
                }
            }
        }
    }
}
