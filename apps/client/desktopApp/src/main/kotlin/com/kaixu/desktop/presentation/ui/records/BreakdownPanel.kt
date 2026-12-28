package com.kaixu.desktop.presentation.ui.records

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.sync.*
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 启用 AI 后的阶段与步骤拆解弹窗：
 * - 发送前：仅向用户呈现轻量的「计划/需求补充描述」输入框，后台自动附带任务上下文；
 * - 生成后：按原客户端 Porcelain 卡片呈现阶段与步骤预览，支持勾选后采纳写入。
 */
@Composable
internal fun AiBreakdownDialog(
    task: Task,
    stage: TaskStage?,
    preferences: ChatPreferences,
    profile: ChatProfile,
    resources: List<Resource>,
    onDismiss: () -> Unit,
    onApply: (List<TaskStage>) -> Unit,
) {
    val palette = currentKaiXuPalette
    val scope = rememberCoroutineScope()

    var userPrompt by remember(task.id, stage?.id) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var suggestions by remember(task.id, stage?.id) { mutableStateOf<List<TaskStage>?>(null) }
    var selectedStageIds by remember(suggestions) {
        mutableStateOf(suggestions.orEmpty().map { it.id }.toSet())
    }
    var selectedStepIds by remember(suggestions) {
        mutableStateOf(suggestions.orEmpty().flatMap { it.steps }.map { it.id }.toSet())
    }

    fun generate() {
        if (sending) return
        sending = true
        error = null
        scope.launch {
            try {
                val resourceSummaries = resources.map {
                    listOfNotNull(it.name, it.description?.take(240)).joinToString(" · ")
                }
                val payload = breakdownInput(task, stage, resourceSummaries, userPrompt)
                val generated = preferences.breakdownClient(profile).breakdown(payload)
                if (stage != null) {
                    val steps = generated.flatMap { it.steps }
                    require(steps.isNotEmpty()) { "未生成新的步骤建议" }
                    suggestions = listOf(stage.copy(steps = steps))
                } else {
                    suggestions = generated
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "生成建议失败，请检查网络或 AI 配置后重试。"
            } finally {
                sending = false
            }
        }
    }

    val title = stage?.let { "AI 细化步骤 · ${it.name}" } ?: "AI 阶段拆解建议"
    val subtitle = if (suggestions == null) {
        if (stage == null) "描述你对这项任务的思路、重点或时间预期，AI 将结合当前任务信息生成阶段与步骤。"
        else "描述该阶段的具体要求或卡点，AI 将结合任务上下文为你补充可执行步骤。"
    } else {
        "勾选要采纳的建议，确认后将加入当前任务。"
    }

    RecordModalShell(
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
        dismissEnabled = !sending,
        modifier = Modifier.testTag("ai-breakdown-dialog"),
    ) {
        val preview = suggestions
        if (preview == null) {
            RecordCompactInput(
                label = "补充你的想法或计划（选填）",
                value = userPrompt,
                onValueChange = {
                    userPrompt = it
                    error = null
                },
                placeholder = if (stage == null) "例如：重点细化实验部分，周四前需要完成初稿…" else "例如：按从易到难拆成 30 分钟内能完成的小步…",
                enabled = !sending,
                lines = 5,
                inputTag = "ai-breakdown-prompt",
            )
            error?.let {
                Text(it, color = palette.liveAccent, fontSize = 12.sp, modifier = Modifier.testTag("ai-breakdown-error"))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopPillButton("取消", onDismiss, tone = DesktopPillTone.GHOST, enabled = !sending)
                DesktopPillButton(
                    text = if (sending) "正在生成…" else "生成建议",
                    onClick = ::generate,
                    tone = DesktopPillTone.PRIMARY,
                    enabled = !sending,
                    modifier = Modifier.testTag("ai-breakdown-send"),
                )
            }
        } else if (stage != null) {
            val steps = preview.single().steps
            val chosenSteps = steps.filter { it.id in selectedStepIds }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                steps.forEachIndexed { index, step ->
                    val checked = step.id in selectedStepIds
                    val shape = RoundedCornerShape(10.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(if (checked) palette.primarySoft.copy(alpha = .55f) else DesktopSurfaceTokens.SubCardBg)
                            .border(1.dp, if (checked) palette.primaryBorder else DesktopSurfaceTokens.HairlineDivider, shape)
                            .toggleable(checked, role = Role.Checkbox) {
                                selectedStepIds = if (it) selectedStepIds + step.id else selectedStepIds - step.id
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                            .testTag("ai-suggestion-step-$index"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        AiCheckDot(checked, palette.primary)
                        Text(step.text, style = TextStyle(fontSize = 13.sp), color = palette.ink, modifier = Modifier.weight(1f))
                    }
                }
            }
            val room = (100 - stage.steps.size).coerceAtLeast(0)
            val canAdopt = chosenSteps.isNotEmpty() && chosenSteps.size <= room
            if (chosenSteps.size > room) {
                Text("当前阶段最多还可添加 $room 个步骤。", color = palette.liveAccent, fontSize = 12.sp)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopPillButton("调整描述", { suggestions = null }, tone = DesktopPillTone.GHOST, enabled = !sending)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopPillButton("取消", onDismiss, tone = DesktopPillTone.GHOST)
                    DesktopPillButton(
                        text = "采纳步骤（${chosenSteps.size}）",
                        onClick = {
                            onApply(task.stages.map {
                                if (it.id == stage.id) it.copy(steps = it.steps + chosenSteps) else it
                            })
                        },
                        tone = DesktopPillTone.PRIMARY,
                        enabled = canAdopt,
                        modifier = Modifier.testTag("ai-breakdown-adopt"),
                    )
                }
            }
        } else {
            val chosenStages = preview.filter { it.id in selectedStageIds }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                preview.forEachIndexed { index, item ->
                    val checked = item.id in selectedStageIds
                    val shape = RoundedCornerShape(12.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(if (checked) palette.primarySoft.copy(alpha = .45f) else DesktopSurfaceTokens.SubCardBg)
                            .border(1.dp, if (checked) palette.primaryBorder else DesktopSurfaceTokens.HairlineDivider, shape)
                            .toggleable(checked, role = Role.Checkbox) {
                                selectedStageIds = if (it) selectedStageIds + item.id else selectedStageIds - item.id
                            }
                            .padding(horizontal = 13.dp, vertical = 11.dp)
                            .testTag("ai-suggestion-stage-$index"),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            AiCheckDot(checked, palette.primary)
                            Text(
                                text = item.name,
                                style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
                                color = palette.ink,
                                modifier = Modifier.weight(1f),
                            )
                            item.estimatedMinutes?.let { mins ->
                                Text(
                                    text = RecordTimeFormatter.formatDurationMinutes(mins),
                                    style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                                    color = palette.primary,
                                )
                            }
                        }
                        item.goal?.let { goal ->
                            Text(
                                text = goal,
                                style = TextStyle(fontSize = 12.sp),
                                color = palette.muted,
                                modifier = Modifier.padding(start = 27.dp),
                            )
                        }
                        if (item.steps.isNotEmpty()) {
                            Column(
                                modifier = Modifier.padding(start = 27.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                item.steps.forEach { step ->
                                    Text(
                                        text = "· ${step.text}",
                                        style = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
                                        color = palette.ink.copy(alpha = .85f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            val room = (100 - task.stages.size).coerceAtLeast(0)
            val canAdopt = chosenStages.isNotEmpty() && chosenStages.size <= room
            if (chosenStages.size > room) {
                Text("当前任务最多还可添加 $room 个阶段。", color = palette.liveAccent, fontSize = 12.sp)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopPillButton("调整描述", { suggestions = null }, tone = DesktopPillTone.GHOST, enabled = !sending)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopPillButton("取消", onDismiss, tone = DesktopPillTone.GHOST)
                    DesktopPillButton(
                        text = "采纳所选（${chosenStages.size}）",
                        onClick = { onApply(task.stages + chosenStages) },
                        tone = DesktopPillTone.PRIMARY,
                        enabled = canAdopt,
                        modifier = Modifier.testTag("ai-breakdown-adopt"),
                    )
                }
            }
        }
    }
}

@Composable
private fun AiCheckDot(checked: Boolean, accent: Color) {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(if (checked) accent else Color.White)
            .border(1.2.dp, if (checked) accent else DesktopSurfaceTokens.StrongNeutralBorder, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            RecordVectorIcon(RecordMenuIconKind.CHECK, Color.White, Modifier.size(10.dp))
        }
    }
}
