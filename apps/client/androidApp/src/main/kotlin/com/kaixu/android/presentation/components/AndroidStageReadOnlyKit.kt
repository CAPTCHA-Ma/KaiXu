package com.kaixu.android.presentation.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.domain.model.tasks.TaskStage
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.TaskStep
import java.util.Locale

/** 格式化阶段估时，风格与桌面端 RecordTimeFormatter 保持一致。 */
internal fun formatStageDuration(minutes: Int): String {
    if (minutes < 60) return "${minutes}m"
    val hours = minutes / 60
    val rem = minutes % 60
    return if (rem == 0) "${hours}h" else String.format(Locale.ROOT, "%.1fh", minutes / 60.0)
}

/** 日程卡片上的关联阶段摘要标签（只读展示，避免重复前缀）。 */
internal fun formatSliceMilestoneMarker(summary: String?): String? {
    val clean = summary?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return if (clean.startsWith("阶段")) clean else "阶段 · $clean"
}

/** 专注条展示的当前推进阶段：优先工作时段绑定阶段，其次回退任务进行中/首个待办阶段。 */
internal fun resolveFocusStages(
    sessionStages: List<TaskStage>,
    taskStages: List<TaskStage>,
): List<TaskStage> {
    if (sessionStages.isNotEmpty()) return sessionStages
    val inProgress = taskStages.filter { it.status == TaskStatus.IN_PROGRESS }
    if (inProgress.isNotEmpty()) return inProgress
    return listOfNotNull(taskStages.firstOrNull { it.status == TaskStatus.TODO })
}

internal fun stageStatusStyle(status: TaskStatus): Triple<String, Color, Color> = when (status) {
    TaskStatus.TODO -> Triple("待办", AndroidKaiXuColors.PillTrack, AndroidKaiXuColors.Muted)
    TaskStatus.IN_PROGRESS -> Triple("进行中", AndroidKaiXuColors.PrimarySoft, AndroidKaiXuColors.Primary)
    TaskStatus.COMPLETED -> Triple("已完成", AndroidKaiXuColors.SessionTint, AndroidKaiXuColors.SessionAccent)
}

/**
 * Android 端统一的只读阶段与步骤区块：
 * 复用于日程时段详情、本地任务详情、在线工作区任务详情与专注条，视觉与桌面端 Porcelain 阶段卡保持同源。
 */
@Composable
internal fun ReadOnlyStagesSection(
    stages: List<TaskStage>,
    modifier: Modifier = Modifier,
    title: String = "阶段拆解",
    readOnlyBadge: String? = "只读",
    showIndexBadge: Boolean = true,
    showProgressBar: Boolean = true,
    compact: Boolean = false,
    accentColor: Color = AndroidKaiXuColors.Primary,
) {
    if (stages.isEmpty()) return
    val doneCount = stages.count { it.status == TaskStatus.COMPLETED }
    val totalMinutes = stages.sumOf { it.estimatedMinutes ?: 0 }
    val targetProgress = doneCount.toFloat() / stages.size.toFloat()
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = tween(260),
        label = "android-stage-progress",
    )

    Column(
        modifier = modifier.fillMaxWidth().testTag("android-readonly-stages"),
        verticalArrangement = Arrangement.spacedBy(if (compact) 7.dp else 9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = title,
                fontSize = if (compact) 12.5.sp else 14.sp,
                fontWeight = FontWeight.Bold,
                color = AndroidKaiXuColors.Ink,
                modifier = Modifier.weight(1f),
            )
            val stats = buildString {
                append("$doneCount / ${stages.size}")
                if (totalMinutes > 0) append(" · ${formatStageDuration(totalMinutes)}")
            }
            AndroidStatusBadge(
                text = stats,
                backgroundColor = AndroidKaiXuColors.PillTrack,
                contentColor = AndroidKaiXuColors.Muted,
            )
            if (!readOnlyBadge.isNullOrBlank()) {
                AndroidStatusBadge(
                    text = readOnlyBadge,
                    backgroundColor = AndroidKaiXuColors.SubCardBg,
                    contentColor = AndroidKaiXuColors.Subtle,
                    borderColor = AndroidKaiXuColors.SubCardBorder,
                )
            }
        }

        if (showProgressBar) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(AndroidKaiXuColors.PillTrack),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedProgress.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(accentColor),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)) {
            stages.forEachIndexed { index, stage ->
                ReadOnlyStageCard(
                    stage = stage,
                    index = if (showIndexBadge) index + 1 else null,
                    compact = compact,
                    accentColor = accentColor,
                )
            }
        }
    }
}

@Composable
internal fun ReadOnlyStageCard(
    stage: TaskStage,
    index: Int? = null,
    compact: Boolean = false,
    accentColor: Color = AndroidKaiXuColors.Primary,
    modifier: Modifier = Modifier,
) {
    val done = stage.status == TaskStatus.COMPLETED
    val active = stage.status == TaskStatus.IN_PROGRESS
    val (statusLabel, statusBg, statusFg) = stageStatusStyle(stage.status)
    val borderColor = when {
        active -> AndroidKaiXuColors.PrimaryBorder
        done -> AndroidKaiXuColors.SessionAccent.copy(alpha = .24f)
        else -> AndroidKaiXuColors.SubCardBorder
    }
    val cardBg = if (compact) AndroidKaiXuColors.PanelBg else AndroidKaiXuColors.SubCardBg

    AndroidSubSurface(
        modifier = modifier.testTag("android-stage-card-${stage.id}"),
        backgroundColor = cardBg,
        borderColor = borderColor,
        contentPadding = PaddingValues(
            horizontal = if (compact) 10.dp else 12.dp,
            vertical = if (compact) 9.dp else 11.dp,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (index != null) {
                Box(
                    modifier = Modifier
                        .size(21.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                done -> AndroidKaiXuColors.SessionTint
                                active -> AndroidKaiXuColors.PrimarySoft
                                else -> AndroidKaiXuColors.PillTrack
                            },
                        )
                        .border(
                            width = 1.dp,
                            color = when {
                                done -> AndroidKaiXuColors.SessionAccent.copy(alpha = .40f)
                                active -> AndroidKaiXuColors.PrimaryBorder
                                else -> Color.Transparent
                            },
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (done) {
                        AndroidVectorGlyph(
                            kind = AndroidGlyphKind.CHECK,
                            color = AndroidKaiXuColors.SessionAccent,
                            modifier = Modifier.size(10.dp),
                        )
                    } else {
                        Text(
                            text = "$index",
                            style = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                            color = if (active) AndroidKaiXuColors.Primary else AndroidKaiXuColors.Muted,
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stage.name,
                    style = TextStyle(
                        fontSize = if (compact) 13.sp else 13.8.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                        textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    color = if (done) AndroidKaiXuColors.Muted else AndroidKaiXuColors.Ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                stage.goal?.takeIf { it.isNotBlank() }?.let { goal ->
                    Text(
                        text = goal,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = AndroidKaiXuColors.Muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                stage.estimatedMinutes?.let { mins ->
                    AndroidStatusBadge(
                        text = formatStageDuration(mins),
                        backgroundColor = AndroidKaiXuColors.PanelBg,
                        contentColor = AndroidKaiXuColors.Muted,
                        borderColor = AndroidKaiXuColors.SubCardBorder,
                    )
                }
                if (stage.steps.isNotEmpty()) {
                    Text(
                        text = "${stage.steps.count { it.done }}/${stage.steps.size}",
                        style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        color = AndroidKaiXuColors.Muted,
                    )
                }
                AndroidStatusBadge(
                    text = statusLabel,
                    backgroundColor = statusBg,
                    contentColor = statusFg,
                )
            }
        }

        if (stage.steps.isNotEmpty()) {
            AndroidHairlineDivider()
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                stage.steps.forEach { step ->
                    ReadOnlyStepRow(step = step, accentColor = accentColor)
                }
            }
        }
    }
}

@Composable
private fun ReadOnlyStepRow(
    step: TaskStep,
    accentColor: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(15.dp)
                .clip(CircleShape)
                .background(if (step.done) accentColor else Color.White)
                .border(
                    width = 1.2.dp,
                    color = if (step.done) accentColor else AndroidKaiXuColors.PanelBorder,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (step.done) {
                AndroidVectorGlyph(
                    kind = AndroidGlyphKind.CHECK,
                    color = Color.White,
                    modifier = Modifier.size(9.dp),
                )
            }
        }
        Text(
            text = step.text,
            style = TextStyle(
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                fontWeight = if (step.done) FontWeight.Normal else FontWeight.Medium,
                textDecoration = if (step.done) TextDecoration.LineThrough else TextDecoration.None,
            ),
            color = if (step.done) AndroidKaiXuColors.Subtle else AndroidKaiXuColors.Ink,
            modifier = Modifier.weight(1f),
        )
    }
}
