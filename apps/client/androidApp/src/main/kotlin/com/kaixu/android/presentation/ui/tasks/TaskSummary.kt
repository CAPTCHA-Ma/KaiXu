package com.kaixu.android.presentation.ui.tasks

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.android.presentation.components.*
import com.kaixu.android.presentation.theme.AndroidKaiXuColors
import com.kaixu.android.presentation.ui.workspaces.ReadPanel
import com.kaixu.app.di.AppGraph
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.scheduling.milestoneSummary
import com.kaixu.domain.model.tasks.*
import com.kaixu.domain.validation.scheduling.ShanghaiTime

@Composable
internal fun TaskSummary(
    graph: AppGraph,
    item: TaskListItem,
    sources: LocalDataSources,
    revision: Pair<Long, Long>,
    onBack: () -> Unit,
    onEdit: (TaskListItem) -> Unit,
    onPlan: (String) -> Unit,
    onFocus: ((String) -> Unit)?,
) {
    val id = item.task.id
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AndroidPillButton("返回清单", onBack)
        ReadPanel(sources to id, {
            graph.taskUseCases.getDetail(id, zone = LocalZone.of("Asia/Shanghai"))
        }, revision) { detail ->
            if (detail == null) {
                Text("任务已不可用，请返回清单刷新")
                return@ReadPanel
            }
            val task = detail.task
            val work = graph.workSessionUseCases.workload(task, detail.workSessions,
                System.currentTimeMillis(), LocalZone.of("Asia/Shanghai"))
            val scopes = sources.sync?.resourceScopes?.collectAsState()?.value.orEmpty()
            val resources = scopes[task.workspaceId]?.records?.values.orEmpty().filter { id in it.linkedTaskIds }
            val deadline = task.deadlineAt?.let(ShanghaiTime::format) ?: task.deadlineDate ?: "未设置"
            val status = when (task.status) {
                TaskStatus.TODO -> "待办"
                TaskStatus.IN_PROGRESS -> "进行中"
                TaskStatus.COMPLETED -> "已完成"
            }
            val priority = when (task.priority) {
                TaskPriority.LOW -> "低"
                TaskPriority.NORMAL -> "普通"
                TaskPriority.HIGH -> "高"
                TaskPriority.URGENT -> "紧急"
            }
            Text(task.title, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
            Text(listOf(status, detail.workspace?.name ?: "独立事项", "优先级 $priority").joinToString(" · "),
                color = AndroidKaiXuColors.Muted, fontSize = 13.sp)
            AndroidSubSurface {
                Text("截止  $deadline", color = if (detail.isOverdue) AndroidKaiXuColors.LiveAccent else AndroidKaiXuColors.Ink)
                Text(listOfNotNull(work.estimateMinutes?.let { "预计 $it 分钟" },
                    "已排 ${work.scheduledMinutes} 分钟", work.remainingMinutes?.let { "待排 $it 分钟" }).joinToString(" · "),
                    fontSize = 13.sp, color = AndroidKaiXuColors.Muted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (detail.canEdit) AndroidPillButton("编辑", {
                    onEdit(item.copy(task = task, canEdit = true, workspaceName = detail.workspace?.name))
                })
                if (item.canPlan && task.status != TaskStatus.COMPLETED) {
                    AndroidPillButton("安排时段", { onPlan(id) }, tone = AndroidPillTone.SOFT)
                    if (onFocus != null) AndroidPillButton("专注", { onFocus(id) }, tone = AndroidPillTone.PRIMARY)
                }
            }
            if (!detail.canEdit) Text("当前任务仅可查看", color = AndroidKaiXuColors.Muted)
            task.description?.let { Text(it, color = AndroidKaiXuColors.Ink) }
            task.blockedNote?.let { Text("阻碍  $it", color = AndroidKaiXuColors.Muted) }
            task.assigneeUserId?.let { Text("负责人  " + if (it == sources.actorId) "我" else it, color = AndroidKaiXuColors.Muted) }
            task.sourceExcerpt?.let { Text("来源  $it", color = AndroidKaiXuColors.Muted) }
            if (task.stages.isNotEmpty()) {
                AndroidHairlineDivider()
                ReadOnlyStagesSection(
                    stages = task.stages,
                    title = "阶段拆解",
                    readOnlyBadge = "只读",
                )
            }
            if (resources.isNotEmpty()) Text("关联资料  " + resources.joinToString("、") { it.resource.name },
                color = AndroidKaiXuColors.Muted)
            val slots = detail.workSessions.filter { it.status != WorkSessionStatus.CANCELLED }.sortedBy { it.startsAt }
            if (slots.isNotEmpty()) {
                AndroidHairlineDivider()
                Text("工作时段", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AndroidKaiXuColors.Ink)
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    slots.forEach { slot ->
                        val stageSummary = slot.milestoneSummary(task)
                        AndroidSubSurface(
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = ShanghaiTime.format(slot.startsAt) + " – " + ShanghaiTime.format(slot.endsAt).drop(5),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AndroidKaiXuColors.Ink,
                                )
                                if (slot.status == WorkSessionStatus.COMPLETED) {
                                    AndroidStatusBadge(
                                        text = "已完成",
                                        backgroundColor = AndroidKaiXuColors.SessionTint,
                                        contentColor = AndroidKaiXuColors.SessionAccent,
                                    )
                                }
                            }
                            stageSummary?.let { summary ->
                                AndroidStatusBadge(
                                    text = formatSliceMilestoneMarker(summary) ?: summary,
                                    backgroundColor = AndroidKaiXuColors.SessionTint,
                                    contentColor = AndroidKaiXuColors.SessionAccent,
                                )
                            }
                            slot.note?.takeIf { it.isNotBlank() }?.let { note ->
                                Text(note, fontSize = 12.sp, color = AndroidKaiXuColors.Muted)
                            }
                        }
                    }
                }
            }
        }
    }
}
