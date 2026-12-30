package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordMenuIconKind
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
import com.kaixu.domain.model.scheduling.MilestoneRef
import com.kaixu.domain.model.scheduling.MilestoneTargetKind
import com.kaixu.domain.model.scheduling.ref
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStatus

/**
 * 统一的「关联阶段」明确展示与就地切换组件。
 *
 * - 可编辑时：直接以胶囊列表展示任务下的全部阶段，已关联阶段以高亮色与对勾明确标出，点击即切换，无需先点「调整阶段」再展开；
 * - 只读时：逐一展示已关联阶段的明确胶囊（不折叠为「某阶段 等 N 个阶段」）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StageBindingSection(
    stages: List<TaskStage>,
    selected: List<MilestoneRef>,
    editable: Boolean,
    tagPrefix: String,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    compact: Boolean = false,
    emptyText: String = "未关联阶段",
    onChange: ((List<MilestoneRef>) -> Unit)? = null,
) {
    if (stages.isEmpty()) return
    val palette = currentKaiXuPalette
    val selectedStageRefs = selected.filter { it.kind == MilestoneTargetKind.STAGE }
    val selectedIds = selectedStageRefs.mapTo(mutableSetOf()) { it.targetId }
    val boundStages = stages.filter { it.id in selectedIds }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = .86f, stiffness = 420f)),
        verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 7.dp),
    ) {
        if (showHeader) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "关联阶段",
                    style = CalendarWorkspaceStyle.SmallPillTextStyle,
                    color = CalendarWorkspaceStyle.Muted,
                    fontWeight = FontWeight.SemiBold,
                )
                if (boundStages.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.sessionTint)
                            .padding(horizontal = 7.dp, vertical = 1.5.dp),
                    ) {
                        Text(
                            text = if (editable) "已选 ${boundStages.size} / ${stages.size}" else "${boundStages.size} 个阶段",
                            style = TextStyle(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum",
                            ),
                            color = palette.sessionAccent,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                if (editable && boundStages.isNotEmpty() && onChange != null) {
                    Text(
                        text = "清空",
                        style = CalendarWorkspaceStyle.SmallPillTextStyle,
                        color = palette.muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(onClick = { onChange(emptyList()) })
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                            .testTag("$tagPrefix-clear"),
                    )
                }
            }
        }

        val displayedStages = if (editable) stages else boundStages
        if (displayedStages.isEmpty()) {
            Text(
                text = emptyText,
                style = TextStyle(fontSize = if (compact) 11.sp else 11.5.sp),
                color = palette.subtle,
            )
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (stage in displayedStages) {
                    val isBound = stage.id in selectedIds
                    StageBindingChip(
                        stage = stage,
                        bound = isBound,
                        interactive = editable && onChange != null,
                        compact = compact,
                        tag = "$tagPrefix-${stage.id}",
                        onClick = {
                            if (editable && onChange != null) {
                                val ref = stage.ref
                                val next = if (ref in selectedStageRefs) {
                                    selectedStageRefs - ref
                                } else {
                                    selectedStageRefs + ref
                                }
                                onChange(next)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun StageBindingChip(
    stage: TaskStage,
    bound: Boolean,
    interactive: Boolean,
    compact: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val palette = currentKaiXuPalette
    val fx = rememberCalendarPointerFx()
    val hovered = fx.isHovered && interactive
    val done = stage.status == TaskStatus.COMPLETED
    val shape = RoundedCornerShape(9.dp)

    val bg by animateColorAsState(
        targetValue = when {
            bound && hovered -> palette.sessionAccent.copy(alpha = .18f)
            bound -> palette.sessionTint
            hovered -> palette.primarySoft.copy(alpha = .65f)
            else -> CalendarWorkspaceStyle.CardSurface
        },
        animationSpec = CalendarMotion.colorTween(150),
        label = "stage-chip-bg-$tag",
    )
    val border by animateColorAsState(
        targetValue = when {
            bound -> palette.sessionAccent.copy(alpha = if (hovered) .85f else .55f)
            hovered -> palette.primaryBorder
            else -> CalendarWorkspaceStyle.CardBorderTop
        },
        animationSpec = CalendarMotion.colorTween(150),
        label = "stage-chip-bd-$tag",
    )
    val titleColor by animateColorAsState(
        targetValue = when {
            bound -> palette.sessionAccent
            hovered -> palette.ink
            done -> palette.subtle
            else -> palette.muted
        },
        animationSpec = CalendarMotion.colorTween(150),
        label = "stage-chip-fg-$tag",
    )

    val meta = buildList {
        if (done) add("已完成")
        else if (stage.steps.isNotEmpty()) add("${stage.steps.count { it.done }}/${stage.steps.size}")
        stage.estimatedMinutes?.let { add("${it}m") }
    }.joinToString("·")

    Row(
        modifier = Modifier
            .then(if (interactive) Modifier.calendarPressBounce(fx, pressScale = .95f) else Modifier)
            .clip(shape)
            .background(bg)
            .border(if (bound) 1.15.dp else 1.dp, border, shape)
            .semantics { selected = bound }
            .then(
                if (interactive) {
                    Modifier
                        .pointerHoverIcon(PointerIcon.Hand)
                        .hoverable(fx.interaction)
                        .clickable(
                            interactionSource = fx.interaction,
                            indication = null,
                            role = Role.Checkbox,
                            onClick = onClick,
                        )
                } else Modifier,
            )
            .padding(
                horizontal = if (compact) 8.dp else 9.dp,
                vertical = if (compact) 4.dp else 5.dp,
            )
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(if (compact) 13.dp else 14.dp)
                .clip(CircleShape)
                .background(if (bound) palette.sessionAccent else Color.Transparent)
                .border(
                    width = 1.dp,
                    color = if (bound) palette.sessionAccent else palette.subtle.copy(alpha = .55f),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (bound) {
                RecordVectorIcon(
                    kind = RecordMenuIconKind.CHECK,
                    color = Color.White,
                    modifier = Modifier.size(if (compact) 7.5.dp else 8.dp),
                )
            }
        }
        Text(
            text = stage.name,
            style = TextStyle(
                fontSize = if (compact) 11.sp else 11.5.sp,
                fontWeight = if (bound) FontWeight.SemiBold else FontWeight.Medium,
            ),
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (meta.isNotEmpty()) {
            Text(
                text = meta,
                style = TextStyle(
                    fontSize = if (compact) 9.5.sp else 10.sp,
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum",
                ),
                color = if (bound) palette.sessionAccent.copy(alpha = .75f) else palette.subtle,
                maxLines = 1,
            )
        }
    }
}
