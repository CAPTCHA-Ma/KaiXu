package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.scheduling.CalendarChevronGlyph
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.usecase.workspaces.WorkspaceOverview
import kotlin.math.roundToInt

private data class TaskFocus(val id: String, val sessions: List<WorkSession>, val millis: Long)

@Composable
internal fun FocusBreakdown(overview: WorkspaceOverview, actions: SessionActions) {
    val palette = currentKaiXuPalette
    val focus = overview.execution.focusMillisBySession
    val total = overview.execution.focusMillis
    val tasks = remember(overview.workSessions, focus) {
        overview.workSessions
            .asReversed()
            .filter { it.id in focus }
            .groupBy { requireNotNull(it.taskId) }
            .map { (id, items) -> TaskFocus(id, items, items.sumOf { focus.getValue(it.id) }) }
            .sortedByDescending { it.millis }
    }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = listOf(palette.primary, palette.sessionAccent, palette.sharedAccent, Color(0xFF8975D6))
    val other = palette.subtle
    val rank = remember(tasks) { tasks.mapIndexed { i, task -> task.id to i }.toMap() }

    DetailPanes(
        side = {
            Box(Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 18.dp), contentAlignment = Alignment.Center) {
                Canvas(
                    Modifier
                        .sizeIn(maxWidth = 164.dp, maxHeight = 164.dp)
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .padding(8.dp),
                ) {
                    val stroke = 12.5.dp.toPx()
                    if (total == 0L) drawCircle(DesktopSurfaceTokens.NeutralBorder, style = Stroke(stroke))
                    var start = -90f
                    for (index in 0..minOf(colors.size, tasks.lastIndex)) {
                        val sweep = if (index == colors.size) 270f - start else 360f * tasks[index].millis / total
                        val gap = if (tasks.size < 2) 0f else minOf(sweep * .12f, 2.2f)
                        drawArc(
                            color = colors.getOrElse(index) { other },
                            startAngle = start + gap / 2,
                            sweepAngle = sweep - gap,
                            useCenter = false,
                            style = Stroke(stroke, cap = StrokeCap.Butt),
                        )
                        start += sweep
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = duration(total).replace(" ", ""),
                        modifier = Modifier.testTag("execution-headline"),
                        style = TextStyle(
                            fontSize = if (duration(total).length < 12) 18.sp else 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum",
                        ),
                        color = palette.ink,
                    )
                    Text("累计专注", style = TextStyle(fontSize = 11.5.sp), color = palette.muted)
                }
            }
            Text(
                text = "${tasks.size} 项任务 · ${focus.size} 段",
                modifier = Modifier.align(Alignment.CenterHorizontally),
                style = TextStyle(fontSize = 12.5.sp, fontFeatureSettings = "tnum"),
                color = palette.muted,
            )
        },
    ) {
        if (tasks.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 44.dp, top = 4.dp, bottom = 10.dp)) {
                Text("任务", Modifier.weight(1f), color = palette.muted, style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold))
                Text("占比", Modifier.width(88.dp), color = palette.muted, style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold))
                Text("专注时长", color = palette.muted, style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold))
            }
            DesktopHairlineDivider()
            Spacer(Modifier.height(6.dp))
        }
        val entries = remember(tasks, selected) {
            buildList<Pair<TaskFocus, WorkSession?>> {
                for (task in tasks) {
                    add(task to null)
                    if (task.id == selected) task.sessions.forEach { add(task to it) }
                }
            }
        }
        DetailList(
            values = entries,
            id = { (task, item) -> if (item == null) "task-${task.id}" else "session-${item.id}" },
            empty = "暂无专注记录",
        ) { (task, item) ->
            if (item == null) {
                val open = selected == task.id
                val share = 100.0 * task.millis / total
                val percentage = if (share < 1) "<1%" else "${share.roundToInt()}%"
                val color = colors.getOrElse(rank.getValue(task.id)) { other }
                val chevronDeg by animateFloatAsState(
                    targetValue = if (open) 90f else 0f,
                    animationSpec = spring(dampingRatio = .72f, stiffness = 500f),
                    label = "focus-chevron",
                )
                WorkspacePorcelainCard(
                    accent = color,
                    onClick = { selected = if (open) null else task.id },
                    cornerRadius = 11.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 13.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("execution-focus-${task.id}")
                        .semantics { stateDescription = if (open) "已展开" else "已收起" },
                ) {
                    Box(Modifier.size(9.dp).background(color, CircleShape))
                    Text(
                        text = overview.sessionTaskTitles[task.id].orEmpty(),
                        modifier = Modifier.weight(1f),
                        color = palette.ink,
                        style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = percentage,
                        modifier = Modifier.width(48.dp),
                        style = TextStyle(fontSize = 12.5.sp, fontFeatureSettings = "tnum"),
                        color = palette.muted,
                    )
                    Box(Modifier.width(92.dp), contentAlignment = Alignment.CenterEnd) {
                        Text(
                            text = duration(task.millis),
                            color = palette.ink,
                            style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        )
                    }
                    CalendarChevronGlyph(true, palette.muted, Modifier.size(13.dp).rotate(chevronDeg))
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 24.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DesktopSurfaceTokens.SubCardBg)
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("execution-session-${item.id}")
                            .desktopInteractive(remember { MutableInteractionSource() }, pressScale = .992f) {
                                actions.details(item)
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "计划 ${item.planTime()}",
                            modifier = Modifier.weight(1f),
                            style = TextStyle(fontSize = 12.5.sp, fontFeatureSettings = "tnum"),
                            color = palette.muted,
                        )
                        Text(
                            text = "专注 " + duration(focus.getValue(item.id)),
                            style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                            color = palette.ink,
                        )
                    }
                    ManageSessionPill(item, actions)
                }
            }
        }
    }
}
