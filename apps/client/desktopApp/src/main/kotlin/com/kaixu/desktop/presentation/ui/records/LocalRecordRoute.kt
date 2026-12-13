package com.kaixu.desktop.presentation.ui.records

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.repository.DefaultWorkSessionRepository
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.desktop.presentation.ui.scheduling.FixedEventEditorDialog
import com.kaixu.domain.model.scheduling.FixedEventDetail
import com.kaixu.domain.model.scheduling.FixedEventTarget
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.desktop.presentation.ui.scheduling.localFixedEventUseCases
import com.kaixu.desktop.presentation.ui.workspaces.localMoment
import com.kaixu.domain.usecase.scheduling.FixedEventUseCases
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import com.kaixu.domain.usecase.tasks.TaskUseCases
import kotlinx.coroutines.CancellationException

internal fun localWorkSessionUseCases(sources: LocalDataSources): WorkSessionUseCases = WorkSessionUseCases(
    DefaultWorkSessionRepository(
        source = sources.workSessions,
        tasks = sources.tasks,
        events = sources.fixedEvents,
        workspaces = sources.workspaces,
        ownerUserId = sources.actorId,
        transaction = sources.transaction,
        focus = sources.focus,
    ),
    defaultZone = LocalZone.of("Asia/Shanghai"),
)

enum class RecordKind { TASK, EVENT, SESSION }
data class LocalRecordTarget(val kind: RecordKind, val id: String, val originalDate: String? = null)
private data class RecordDetails(
    val title: String,
    val fields: List<Pair<String, String>>,
    val editableTask: Task? = null,
    val editableOccurrence: FixedEventDetail? = null,
)
private data class RecordState(val loading: Boolean = true, val details: RecordDetails? = null, val error: String? = null)

/** 全局和工作区入口共用同一原记录详情和编辑入口。 */
@Composable
fun LocalRecordRoute(
    target: LocalRecordTarget,
    sources: LocalDataSources,
    onBack: () -> Unit,
    taskUseCases: TaskUseCases? = null,
    fixedEventUseCases: FixedEventUseCases? = null,
    workSessionUseCases: WorkSessionUseCases? = null,
) {
    val activeTaskUseCases = taskUseCases ?: remember(sources) { localTaskUseCases(sources) }
    val activeFixedEventUseCases = fixedEventUseCases ?: remember(sources) { localFixedEventUseCases(sources) }
    val activeWorkSessionUseCases = workSessionUseCases ?: remember(sources) { localWorkSessionUseCases(sources) }
    var retry by remember(target) { mutableIntStateOf(0) }
    val revocations = sources.sync?.revocations?.collectAsState()?.value
    var editing by remember(target, revocations) { mutableStateOf(false) }
    val state by produceState(
        RecordState(),
        revocations,
        target,
        retry,
        activeTaskUseCases,
        activeFixedEventUseCases,
        activeWorkSessionUseCases,
    ) {
        value = RecordState()
        try {
            val details = when (target.kind) {
                RecordKind.TASK -> activeTaskUseCases.getDetail(target.id)?.let { detail ->
                    val task = detail.task
                    val workspace = detail.workspace
                    RecordDetails(task.title, listOfNotNull(
                        task.description?.let { "说明" to it },
                        "状态" to when (task.status) {
                            TaskStatus.TODO -> "待办"
                            TaskStatus.IN_PROGRESS -> "进行中"
                            TaskStatus.COMPLETED -> "已完成"
                        },
                        "截止要求" to (task.deadlineDate ?: task.deadlineAt?.let(::localMoment) ?: "无截止"),
                        "所属工作区" to (workspace?.name ?: if (task.workspaceId == null) "独立任务" else "关联工作区暂不可用"),
                    ), editableTask = task.takeIf { detail.canEdit })
                }
                RecordKind.EVENT -> activeFixedEventUseCases.getDetail(
                    target.originalDate?.let { FixedEventTarget.Occurrence(target.id, it) }
                        ?: FixedEventTarget.SingleOrSeries(target.id),
                    zone = LocalZone.of("Asia/Shanghai"),
                )?.let { detail ->
                    val event = detail.record
                    val workspace = detail.workspace
                    val repeatDays = detail.series?.repeatWeekdays ?: event.repeatWeekdays
                    val repeatUntil = detail.series?.repeatUntil ?: event.repeatUntil
                    RecordDetails(event.title, listOfNotNull(
                        "记录类型" to if (detail.isSharedReadOnly) "共享事件（只读）" else "固定事件",
                        "执行时间" to "${localMoment(detail.occurrenceStart)} — ${localMoment(detail.occurrenceEnd)}",
                        event.description?.let { "说明" to it },
                        "所属工作区" to (workspace?.name ?: if (event.workspaceId == null) "独立事件" else "关联工作区暂不可用"),
                        repeatDays?.let { days ->
                            "重复" to days.sorted().joinToString("、") { "周" + "一二三四五六日"[it - 1] } +
                                "，至 $repeatUntil"
                        },
                        event.reminderOffsetMinutes?.let { "站内提醒" to "提前 $it 分钟" },
                        detail.workspaceArchived.takeIf { it }?.let { "工作区状态" to "已归档，事件只读" },
                    ), editableOccurrence = detail.takeIf { it.canEdit && it.supportsScopeSelection })
                }
                RecordKind.SESSION -> activeWorkSessionUseCases.getDetail(target.id)?.let { detail ->
                    val session = detail.session
                    val task = detail.task
                    val workspace = detail.workspace
                    RecordDetails("我的工作时段", listOfNotNull(
                        "执行时间" to "${localMoment(session.startsAt)} — ${localMoment(session.endsAt)}",
                        "状态" to when (session.status) {
                            WorkSessionStatus.PLANNED -> "已安排"
                            WorkSessionStatus.COMPLETED -> "已完成"
                            WorkSessionStatus.CANCELLED -> "已取消"
                        },
                        session.note?.let { "说明" to it },
                        "截止要求" to (task?.let {
                            it.deadlineDate ?: it.deadlineAt?.let(::localMoment) ?: "无截止"
                        } ?: "无关联任务"),
                        task?.let { "关联任务" to it.title },
                        "所属工作区" to (workspace?.name ?: when {
                            task == null -> "无关联任务"
                            task.workspaceId == null -> "独立任务"
                            else -> "关联工作区暂不可用"
                        }),
                        detail.workspaceArchived.takeIf { it }?.let {
                            "工作区状态" to "已归档，安排只读"
                        },
                    ))
                }
            }
            value = RecordState(loading = false, details = details)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = RecordState(loading = false, error = "读取详情失败，请重试。")
        }
    }
    Column(Modifier.fillMaxSize().padding(28.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        TextButton(onClick = onBack) { Text("← 返回列表") }
        when {
            state.loading -> CircularProgressIndicator()
            state.error != null -> {
                Text(state.error.orEmpty(), color = MaterialTheme.colorScheme.error)
                Button(onClick = { retry++ }) { Text("重试详情") }
            }
            state.details == null -> Text("记录已不可用，请返回列表刷新。")
            else -> state.details?.let { details ->
                Text(details.title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.testTag("record-title"))
                if (details.editableTask != null) {
                    OutlinedButton(onClick = { editing = true }, modifier = Modifier.testTag("edit-record")) {
                        Text("编辑任务")
                    }
                }
                if (details.editableOccurrence != null) {
                    OutlinedButton(onClick = { editing = true }, modifier = Modifier.testTag("edit-occurrence")) {
                        Text("编辑课次")
                    }
                }
                details.fields.forEach { (label, value) ->
                    Text(label, style = MaterialTheme.typography.labelLarge)
                    Text(value)
                }
            }
        }
    }
    if (editing) {
        val onSaved: () -> Unit = { editing = false; retry++ }
        val onDismiss: () -> Unit = { editing = false }
        state.details?.editableOccurrence?.let { detail ->
            FixedEventEditorDialog(detail, sources.workspaces, activeFixedEventUseCases, onDismiss, onSaved, onDeleted = onBack)
        }
        state.details?.editableTask?.let { TaskRecordEditor(it, sources, onDismiss, onSaved, taskUseCases = activeTaskUseCases) }
    }
}
