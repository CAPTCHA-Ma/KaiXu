package com.kaixu.desktop.presentation.ui.records

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.TaskStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.util.UUID

internal const val MAX_AI_STAGES_PER_TASK = 100
internal const val MAX_AI_STEPS_PER_STAGE = 100

internal enum class AiStageApplyMode {
    /** 追加到现有阶段末尾（默认） */
    APPEND,
    /** 保留进行中/已完成阶段，用所选建议替换现有全部未开始（TODO）阶段 */
    REPLACE_TODO,
}

internal data class AiStepDraft(
    val id: String,
    val text: String,
    val selected: Boolean = true,
)

internal data class AiStageDraft(
    val id: String,
    val name: String,
    val goal: String,
    val estimatedMinutes: Int?,
    val selected: Boolean = true,
    val steps: List<AiStepDraft>,
)

internal fun TaskStage.toAiDraft(): AiStageDraft = AiStageDraft(
    id = id,
    name = name,
    goal = goal.orEmpty(),
    estimatedMinutes = estimatedMinutes,
    selected = true,
    steps = steps.map { AiStepDraft(id = it.id, text = it.text, selected = true) },
)

internal fun AiStageDraft.toTaskStage(): TaskStage = TaskStage(
    id = id,
    name = name.trim(),
    estimatedMinutes = estimatedMinutes,
    status = TaskStatus.TODO,
    goal = goal.trim().ifEmpty { null },
    steps = steps.mapNotNull { step ->
        val cleaned = step.text.trim()
        if (step.selected && cleaned.isNotEmpty()) TaskStep(step.id, cleaned, false) else null
    },
)

internal fun mergeAiSuggestedStages(
    existing: List<TaskStage>,
    adopted: List<TaskStage>,
    mode: AiStageApplyMode,
): List<TaskStage> {
    val merged = when (mode) {
        AiStageApplyMode.APPEND -> existing + adopted
        AiStageApplyMode.REPLACE_TODO -> {
            val removedIds = existing.asSequence()
                .filter { it.status == TaskStatus.TODO }
                .map { it.id }
                .toSet()
            val kept = existing
                .filter { it.status != TaskStatus.TODO }
                .map { stage ->
                    if (stage.dependsOn.any { it in removedIds }) {
                        stage.copy(dependsOn = stage.dependsOn.filterNot { it in removedIds })
                    } else {
                        stage
                    }
                }
            kept + adopted
        }
    }
    require(merged.size <= MAX_AI_STAGES_PER_TASK) {
        "当前任务阶段总数不能超过 $MAX_AI_STAGES_PER_TASK 个"
    }
    return merged
}

/**
 * 启用 AI 后的阶段与步骤拆解弹窗：
 * - 发送前：呈现轻量的「计划/需求补充描述」输入框，后台自动附带任务上下文；
 * - 生成后：按原客户端 Porcelain 卡片呈现行内可微调的阶段与步骤预览，并支持「追加 / 替换未开始阶段」。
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
    linkedSessionCountByStageId: Map<String, Int> = emptyMap(),
    breakdown: (suspend (JsonObject) -> List<TaskStage>)? = null,
) {
    val palette = currentKaiXuPalette
    val scope = rememberCoroutineScope()

    var userPrompt by remember(task.id, stage?.id) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var stageDrafts by remember(task.id, stage?.id) { mutableStateOf<List<AiStageDraft>?>(null) }
    var stepDrafts by remember(task.id, stage?.id) { mutableStateOf<List<AiStepDraft>?>(null) }
    var expandedGoalIds by remember(task.id, stage?.id) { mutableStateOf(emptySet<String>()) }
    var applyMode by remember(task.id, stage?.id) { mutableStateOf(AiStageApplyMode.APPEND) }
    var pendingFocusStepId by remember { mutableStateOf<String?>(null) }

    val hasPreview = if (stage != null) stepDrafts != null else stageDrafts != null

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
                val generated = breakdown?.invoke(payload)
                    ?: preferences.breakdownClient(profile).breakdown(payload)
                if (stage != null) {
                    val steps = generated.flatMap { it.steps }
                    require(steps.isNotEmpty()) { "未生成新的步骤建议" }
                    stepDrafts = steps.map { AiStepDraft(id = it.id, text = it.text, selected = true) }
                } else {
                    require(generated.isNotEmpty()) { "未生成阶段建议" }
                    val drafts = generated.map { it.toAiDraft() }
                    stageDrafts = drafts
                    expandedGoalIds = drafts.filter { it.goal.isNotBlank() }.mapTo(mutableSetOf()) { it.id }
                    applyMode = AiStageApplyMode.APPEND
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
    val subtitle = if (!hasPreview) {
        if (stage == null) "描述你对这项任务的思路、重点或时间预期，AI 将结合当前任务信息生成阶段与步骤。"
        else "描述该阶段的具体要求或卡点，AI 将结合任务上下文为你补充可执行步骤。"
    } else {
        if (stage == null) "可直接在预览中修改阶段名称、估时、目标与步骤，再决定追加或替换现有未开始阶段。"
        else "可直接在预览中微调、删减或补充步骤，勾选后加入该阶段。"
    }

    RecordModalShell(
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
        dismissEnabled = !sending,
        maxWidth = if (hasPreview) 560.dp else 460.dp,
        modifier = Modifier.testTag("ai-breakdown-dialog"),
    ) {
        if (!hasPreview) {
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
            val steps = stepDrafts.orEmpty()
            val chosenSteps = remember(steps) {
                steps.mapNotNull { draft ->
                    val cleaned = draft.text.trim()
                    if (draft.selected && cleaned.isNotEmpty()) TaskStep(draft.id, cleaned, false) else null
                }
            }
            val room = (MAX_AI_STEPS_PER_STAGE - stage.steps.size).coerceAtLeast(0)
            val canAdopt = chosenSteps.isNotEmpty() && chosenSteps.size <= room

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 340.dp)
                    .verticalScroll(rememberScrollState())
                    .animateContentSize(tween(180)),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                steps.forEachIndexed { index, step ->
                    key(step.id) {
                        AiStepEditableRow(
                            step = step,
                            stageIndex = 0,
                            stepIndex = index,
                            toggleTag = "ai-suggestion-step-$index",
                            autoFocus = pendingFocusStepId == step.id,
                            onFocused = { if (pendingFocusStepId == step.id) pendingFocusStepId = null },
                            onToggle = { checked ->
                                stepDrafts = steps.map { if (it.id == step.id) it.copy(selected = checked) else it }
                            },
                            onTextChange = { text ->
                                stepDrafts = steps.map { if (it.id == step.id) it.copy(text = text) else it }
                            },
                            onRemove = {
                                stepDrafts = steps.filterNot { it.id == step.id }
                            },
                        )
                    }
                }
                AiAddStepButton(
                    enabled = steps.size < MAX_AI_STEPS_PER_STAGE,
                    tag = "ai-stage-0-step-add",
                    onClick = {
                        val newId = UUID.randomUUID().toString()
                        stepDrafts = steps + AiStepDraft(id = newId, text = "", selected = true)
                        pendingFocusStepId = newId
                    },
                )
            }

            if (chosenSteps.size > room) {
                Text("当前阶段最多还可添加 $room 个步骤。", color = palette.liveAccent, fontSize = 12.sp)
            }
            DesktopHairlineDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopPillButton("调整描述", { stepDrafts = null }, tone = DesktopPillTone.GHOST, enabled = !sending)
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
            val drafts = stageDrafts.orEmpty()
            val selectedDrafts = remember(drafts) { drafts.filter { it.selected } }
            val todoStages = remember(task.stages) { task.stages.filter { it.status == TaskStatus.TODO } }
            val hasTodoStages = todoStages.isNotEmpty()
            val effectiveMode = if (hasTodoStages) applyMode else AiStageApplyMode.APPEND
            val keptCount = remember(task.stages, effectiveMode) {
                if (effectiveMode == AiStageApplyMode.REPLACE_TODO) {
                    task.stages.count { it.status != TaskStatus.TODO }
                } else {
                    task.stages.size
                }
            }
            val linkedTodoStageCount = remember(todoStages, linkedSessionCountByStageId) {
                todoStages.count { (linkedSessionCountByStageId[it.id] ?: 0) > 0 }
            }

            val hasBlankSelectedName = remember(selectedDrafts) { selectedDrafts.any { it.name.isBlank() } }
            val hasTooManySteps = remember(selectedDrafts) {
                selectedDrafts.any { stageDraft ->
                    stageDraft.steps.count { it.selected && it.text.isNotBlank() } > MAX_AI_STEPS_PER_STAGE
                }
            }
            val room = (MAX_AI_STAGES_PER_TASK - keptCount).coerceAtLeast(0)
            val overStageLimit = selectedDrafts.size > room
            val canAdopt = selectedDrafts.isNotEmpty() && !hasBlankSelectedName && !hasTooManySteps && !overStageLimit

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 370.dp)
                    .verticalScroll(rememberScrollState())
                    .animateContentSize(tween(180)),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                drafts.forEachIndexed { index, item ->
                    key(item.id) {
                        AiStagePreviewCard(
                            draft = item,
                            index = index,
                            goalExpanded = item.id in expandedGoalIds || item.goal.isNotBlank(),
                            pendingFocusStepId = pendingFocusStepId,
                            onStepFocused = { stepId ->
                                if (pendingFocusStepId == stepId) pendingFocusStepId = null
                            },
                            onExpandGoal = { expandedGoalIds = expandedGoalIds + item.id },
                            onUpdate = { updated ->
                                stageDrafts = drafts.map { if (it.id == item.id) updated else it }
                            },
                            onRemoveStage = {
                                stageDrafts = drafts.filterNot { it.id == item.id }
                                expandedGoalIds = expandedGoalIds - item.id
                            },
                            onAddStep = {
                                val newStepId = UUID.randomUUID().toString()
                                stageDrafts = drafts.map {
                                    if (it.id == item.id) {
                                        it.copy(steps = it.steps + AiStepDraft(id = newStepId, text = "", selected = true))
                                    } else {
                                        it
                                    }
                                }
                                pendingFocusStepId = newStepId
                            },
                        )
                    }
                }
            }

            if (hasTodoStages) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    RecordOptionChipRow(
                        options = listOf(
                            AiStageApplyMode.APPEND to "追加到现有阶段",
                            AiStageApplyMode.REPLACE_TODO to "替换未开始阶段（${todoStages.size} 个）",
                        ),
                        selected = effectiveMode,
                        onSelect = { applyMode = it },
                        tagPrefix = "ai-apply-mode",
                        tagValue = { if (it == AiStageApplyMode.APPEND) "append" else "replace-todo" },
                    )
                    AnimatedVisibility(
                        visible = effectiveMode == AiStageApplyMode.REPLACE_TODO,
                        enter = fadeIn(tween(150)) + expandVertically(tween(170)),
                        exit = fadeOut(tween(110)) + shrinkVertically(tween(130)),
                    ) {
                        val noticeBg = if (linkedTodoStageCount > 0) palette.sharedTint else DesktopSurfaceTokens.SubCardBg
                        val noticeBorder = if (linkedTodoStageCount > 0) palette.sharedAccent.copy(alpha = .35f) else DesktopSurfaceTokens.SubCardBorder
                        val noticeFg = if (linkedTodoStageCount > 0) palette.sharedAccent else palette.muted
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(noticeBg)
                                .border(1.dp, noticeBorder, RoundedCornerShape(10.dp))
                                .padding(horizontal = 11.dp, vertical = 8.dp)
                                .testTag("ai-replace-todo-notice"),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text(
                                text = if (keptCount > 0) {
                                    "将保留 $keptCount 个进行中/已完成阶段，替换 ${todoStages.size} 个未开始阶段。"
                                } else {
                                    "将替换现有的 ${todoStages.size} 个未开始阶段。"
                                },
                                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium, lineHeight = 17.sp),
                                color = palette.ink,
                            )
                            if (linkedTodoStageCount > 0) {
                                Text(
                                    text = "其中 $linkedTodoStageCount 个未开始阶段已关联计划时段，替换后将自动解除这些时段的阶段关联。",
                                    style = TextStyle(fontSize = 11.5.sp, lineHeight = 17.sp),
                                    color = noticeFg,
                                )
                            }
                        }
                    }
                }
            }

            val validationError = when {
                hasBlankSelectedName -> "已勾选的阶段名称不能为空，请补充后再采纳。"
                hasTooManySteps -> "单个阶段最多包含 $MAX_AI_STEPS_PER_STAGE 个步骤。"
                overStageLimit -> "当前任务最多还可保留 $room 个阶段。"
                else -> null
            }
            validationError?.let {
                Text(it, color = palette.liveAccent, fontSize = 12.sp, modifier = Modifier.testTag("ai-breakdown-validation"))
            }

            DesktopHairlineDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopPillButton("调整描述", { stageDrafts = null }, tone = DesktopPillTone.GHOST, enabled = !sending)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DesktopPillButton("取消", onDismiss, tone = DesktopPillTone.GHOST)
                    val adoptLabel = if (effectiveMode == AiStageApplyMode.REPLACE_TODO) {
                        "替换并采纳（${selectedDrafts.size}）"
                    } else {
                        "采纳所选（${selectedDrafts.size}）"
                    }
                    DesktopPillButton(
                        text = adoptLabel,
                        onClick = {
                            val adopted = selectedDrafts.map { it.toTaskStage() }
                            onApply(mergeAiSuggestedStages(task.stages, adopted, effectiveMode))
                        },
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
private fun AiStagePreviewCard(
    draft: AiStageDraft,
    index: Int,
    goalExpanded: Boolean,
    pendingFocusStepId: String?,
    onStepFocused: (String) -> Unit,
    onExpandGoal: () -> Unit,
    onUpdate: (AiStageDraft) -> Unit,
    onRemoveStage: () -> Unit,
    onAddStep: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val shape = RoundedCornerShape(12.dp)
    val cardAlpha by animateFloatAsState(
        targetValue = if (draft.selected) 1f else 0.55f,
        animationSpec = tween(160),
        label = "ai-stage-alpha-${draft.id}",
    )
    val nameBlankError = draft.selected && draft.name.isBlank()
    val borderColor by animateColorAsState(
        targetValue = when {
            nameBlankError -> palette.liveAccent
            draft.selected -> palette.primaryBorder
            else -> DesktopSurfaceTokens.HairlineDivider
        },
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "ai-stage-border-${draft.id}",
    )
    val cardBg by animateColorAsState(
        targetValue = if (draft.selected) Color.White else DesktopSurfaceTokens.SubCardBg,
        animationSpec = DesktopSurfaceTokens.colorTween(150),
        label = "ai-stage-bg-${draft.id}",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(cardAlpha)
            .clip(shape)
            .background(cardBg)
            .border(1.dp, borderColor, shape)
            .animateContentSize(tween(180))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("ai-suggestion-stage-$index"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 卡片头部：独立勾选热区 + 行内阶段名 + 复用时长输入 + 删除建议卡
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            AiCheckDot(
                checked = draft.selected,
                accent = palette.primary,
                tag = "ai-stage-toggle-$index",
                onToggle = { onUpdate(draft.copy(selected = !draft.selected)) },
            )
            AiInlineTextField(
                value = draft.name,
                onValueChange = { onUpdate(draft.copy(name = it)) },
                placeholder = "输入阶段名称",
                enabled = draft.selected,
                isError = nameBlankError,
                textStyle = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = palette.ink),
                modifier = Modifier.weight(1f),
                inputTag = "ai-stage-name-$index",
            )
            DesktopDurationUnitInput(
                minutes = draft.estimatedMinutes,
                onMinutesChange = { onUpdate(draft.copy(estimatedMinutes = it)) },
                placeholder = "估时",
                enabled = draft.selected,
                allowNull = true,
                compact = true,
                units = DesktopDurationUnit.entries,
                inputWidth = 100.dp,
                inputTag = "ai-stage-duration-$index",
                unitTriggerTag = "ai-stage-duration-unit-$index",
                unitItemTagPrefix = "ai-stage-duration-unit-$index",
                inputContentDescription = "阶段预计时长",
            )
            AiRemoveIconButton(
                tag = "ai-stage-remove-$index",
                onClick = onRemoveStage,
            )
        }

        // 未勾选时收起目标与步骤编辑区，减少长列表视觉干扰
        AnimatedVisibility(
            visible = draft.selected,
            enter = fadeIn(tween(150)) + expandVertically(tween(180)),
            exit = fadeOut(tween(100)) + shrinkVertically(tween(140)),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 30.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (goalExpanded) {
                    AiInlineTextField(
                        value = draft.goal,
                        onValueChange = { onUpdate(draft.copy(goal = it)) },
                        placeholder = "阶段目标或交付说明（选填）",
                        enabled = true,
                        textStyle = TextStyle(fontSize = 12.sp, color = palette.muted),
                        modifier = Modifier.fillMaxWidth(),
                        inputTag = "ai-stage-goal-$index",
                    )
                } else {
                    DesktopPillButton(
                        text = "+ 目标说明",
                        tone = DesktopPillTone.GHOST,
                        padding = PaddingValues(horizontal = 7.dp, vertical = 3.dp),
                        onClick = onExpandGoal,
                        modifier = Modifier.testTag("ai-stage-goal-add-$index"),
                    )
                }

                if (draft.steps.isNotEmpty()) {
                    DesktopHairlineDivider()
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        draft.steps.forEachIndexed { stepIdx, step ->
                            key(step.id) {
                                AiStepEditableRow(
                                    step = step,
                                    stageIndex = index,
                                    stepIndex = stepIdx,
                                    toggleTag = "ai-stage-$index-step-toggle-$stepIdx",
                                    autoFocus = pendingFocusStepId == step.id,
                                    onFocused = { onStepFocused(step.id) },
                                    onToggle = { checked ->
                                        onUpdate(
                                            draft.copy(
                                                steps = draft.steps.map {
                                                    if (it.id == step.id) it.copy(selected = checked) else it
                                                },
                                            ),
                                        )
                                    },
                                    onTextChange = { text ->
                                        onUpdate(
                                            draft.copy(
                                                steps = draft.steps.map {
                                                    if (it.id == step.id) it.copy(text = text) else it
                                                },
                                            ),
                                        )
                                    },
                                    onRemove = {
                                        onUpdate(draft.copy(steps = draft.steps.filterNot { it.id == step.id }))
                                    },
                                )
                            }
                        }
                    }
                }

                AiAddStepButton(
                    enabled = draft.steps.size < MAX_AI_STEPS_PER_STAGE,
                    tag = "ai-stage-$index-step-add",
                    onClick = onAddStep,
                )
            }
        }
    }
}

@Composable
private fun AiStepEditableRow(
    step: AiStepDraft,
    stageIndex: Int,
    stepIndex: Int,
    toggleTag: String,
    autoFocus: Boolean,
    onFocused: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onTextChange: (String) -> Unit,
    onRemove: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            focusRequester.requestFocus()
            onFocused()
        }
    }
    val rowAlpha by animateFloatAsState(
        targetValue = if (step.selected) 1f else 0.52f,
        animationSpec = tween(140),
        label = "ai-step-alpha-${step.id}",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(rowAlpha),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AiCheckDot(
            checked = step.selected,
            accent = palette.primary,
            dotSize = 15.dp,
            hitSize = 24.dp,
            tag = toggleTag,
            onToggle = { onToggle(!step.selected) },
        )
        AiInlineTextField(
            value = step.text,
            onValueChange = onTextChange,
            placeholder = "输入步骤内容",
            enabled = step.selected,
            textStyle = TextStyle(fontSize = 12.5.sp, lineHeight = 18.sp, color = palette.ink),
            modifier = Modifier.weight(1f),
            fieldModifier = Modifier.focusRequester(focusRequester),
            inputTag = "ai-stage-$stageIndex-step-$stepIndex",
        )
        AiRemoveIconButton(
            tag = "ai-stage-$stageIndex-step-remove-$stepIndex",
            onClick = onRemove,
        )
    }
}

@Composable
private fun AiAddStepButton(
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    DesktopPillButton(
        text = "+ 添加步骤",
        tone = DesktopPillTone.GHOST,
        enabled = enabled,
        padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}

@Composable
private fun AiInlineTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    isError: Boolean = false,
    inputTag: String? = null,
) {
    val palette = currentKaiXuPalette
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        targetValue = when {
            focused && enabled -> Color.White
            isError -> palette.liveTint.copy(alpha = .5f)
            else -> DesktopSurfaceTokens.SubCardBg.copy(alpha = .75f)
        },
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "ai-inline-bg",
    )
    val border by animateColorAsState(
        targetValue = when {
            isError -> palette.liveAccent
            focused && enabled -> palette.primary
            else -> DesktopSurfaceTokens.HairlineDivider
        },
        animationSpec = DesktopSurfaceTokens.colorTween(140),
        label = "ai-inline-bd",
    )
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(if (focused || isError) 1.2.dp else 1.dp, border, shape)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty() && placeholder.isNotEmpty()) {
            Text(
                text = placeholder,
                style = textStyle,
                color = palette.subtle,
                maxLines = 1,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = { if (enabled) onValueChange(it) },
            enabled = enabled,
            singleLine = true,
            cursorBrush = SolidColor(palette.primary),
            textStyle = textStyle,
            modifier = fieldModifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused }
                .then(if (inputTag != null) Modifier.testTag(inputTag) else Modifier),
        )
    }
}

@Composable
private fun AiRemoveIconButton(
    tag: String,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg by animateColorAsState(
        targetValue = if (hovered) palette.liveTint else Color.Transparent,
        animationSpec = DesktopSurfaceTokens.colorTween(130),
        label = "ai-rm-bg",
    )
    val fg by animateColorAsState(
        targetValue = if (hovered) palette.liveAccent else palette.subtle,
        animationSpec = DesktopSurfaceTokens.colorTween(130),
        label = "ai-rm-fg",
    )
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(bg)
            .desktopInteractive(interaction, role = Role.Button, pressScale = .90f, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text("×", style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = fg)
    }
}

@Composable
private fun AiCheckDot(
    checked: Boolean,
    accent: Color,
    tag: String? = null,
    dotSize: androidx.compose.ui.unit.Dp = 18.dp,
    hitSize: androidx.compose.ui.unit.Dp = 28.dp,
    onToggle: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val scale by animateFloatAsState(
        targetValue = if (checked) 1f else .88f,
        animationSpec = spring(dampingRatio = .62f, stiffness = 580f),
        label = "ai-check-scale",
    )
    Box(
        modifier = Modifier
            .size(hitSize)
            .clip(CircleShape)
            .then(
                if (onToggle != null) {
                    Modifier
                        .semantics { selected = checked }
                        .desktopInteractive(interaction, role = Role.Checkbox, pressScale = .92f, onClick = onToggle)
                } else {
                    Modifier
                },
            )
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(dotSize)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(CircleShape)
                .background(if (checked) accent else Color.White)
                .border(1.2.dp, if (checked) accent else DesktopSurfaceTokens.StrongNeutralBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) {
                RecordVectorIcon(RecordMenuIconKind.CHECK, Color.White, Modifier.size(dotSize * .56f))
            }
        }
    }
}
