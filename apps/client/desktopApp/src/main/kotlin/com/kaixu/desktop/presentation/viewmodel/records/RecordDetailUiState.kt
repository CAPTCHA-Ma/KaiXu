package com.kaixu.desktop.presentation.viewmodel.records

import com.kaixu.desktop.presentation.ui.records.RecordKind
import com.kaixu.data.datasource.EventResources
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.scheduling.FixedEventDetail
import com.kaixu.domain.model.scheduling.FocusSession
import com.kaixu.domain.model.scheduling.FocusSessionStatus
import com.kaixu.domain.model.scheduling.TaskWorkSessionsSnapshot
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionConfirmation
import com.kaixu.domain.model.scheduling.WorkSessionDetail
import com.kaixu.domain.model.tasks.CompleteTaskResult
import com.kaixu.domain.model.tasks.TaskDetail
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.usecase.scheduling.FixedEventConfirmation

/** 同日相邻日程或冲突检测条目，供固定事件与个人时段详情展示当日上下文。 */
data class SameDayScheduleNeighbor(
    val recordId: String,
    val occurrenceDate: String? = null,
    val kind: RecordKind,
    val title: String,
    val startsAt: Long,
    val endsAt: Long,
    val overlapsCurrent: Boolean,
)

/** 三类事项详情页的强类型数据快照。 */
sealed interface RecordDetailContent {
    data class TaskContent(
        val detail: TaskDetail,
        val sessions: TaskWorkSessionsSnapshot,
        val activeWorkspaces: List<Workspace>,
        val workspaceResources: List<Resource> = emptyList(),
        val linkedResourceIds: Set<String> = emptySet(),
    ) : RecordDetailContent

    data class EventContent(
        val detail: FixedEventDetail,
        val eventResources: EventResources = EventResources(),
        val activeWorkspaces: List<Workspace>,
        val workspaceResources: List<Resource> = emptyList(),
        val sameDayNeighbors: List<SameDayScheduleNeighbor> = emptyList(),
        val upcomingOccurrenceDates: List<String> = emptyList(),
    ) : RecordDetailContent

    data class SessionContent(
        val detail: WorkSessionDetail,
        val workspaceResources: List<Resource> = emptyList(),
        val sameDayNeighbors: List<SameDayScheduleNeighbor> = emptyList(),
        val linkedResourceIds: Set<String> = emptySet(),
    ) : RecordDetailContent {
        val openFocusSession: FocusSession?
            get() = detail.focusSessions.lastOrNull {
                it.status == FocusSessionStatus.ACTIVE || it.status == FocusSessionStatus.PAUSED
            }
    }
}

/** 事项详情页整体状态，驱动加载、失败重试、失效空态与实时专注读数。 */
data class RecordDetailUiState(
    val loading: Boolean = true,
    val busy: Boolean = false,
    val content: RecordDetailContent? = null,
    val loadError: String? = null,
    val nowMillis: Long = System.currentTimeMillis(),
    val activeFocusSegmentStartMillis: Long? = null,
    val accessRevision: Long = 0L,
) {
    /** 当前运行中专注片段尚未落库的实时毫秒数（仅 ACTIVE 态累计）。 */
    fun liveFocusElapsedMillis(content: RecordDetailContent.SessionContent): Long {
        val persisted = content.detail.focusDuration.totalMillis
        val open = content.openFocusSession
        val segStart = activeFocusSegmentStartMillis
        val liveDelta = if (open?.status == FocusSessionStatus.ACTIVE && segStart != null) {
            (nowMillis - segStart).coerceAtLeast(0L)
        } else {
            0L
        }
        return persisted + liveDelta
    }
}

/** 所有写操作统一返回结构化结果，便于 UI 原地保留草稿或拉起决策确认弹窗。 */
sealed interface RecordActionOutcome {
    data class Success(
        val message: String? = null,
        val navigateBack: Boolean = false,
        val savedRecordId: String? = null,
    ) : RecordActionOutcome

    data class NeedsFutureSessionDecision(
        val decision: CompleteTaskResult.NeedsFutureSessionDecision,
    ) : RecordActionOutcome {
        val futureSessions: List<WorkSession> get() = decision.futureSessions
    }

    data class NeedsWorkSessionConfirmation(
        val confirmation: WorkSessionConfirmation,
    ) : RecordActionOutcome

    data class NeedsFixedEventConfirmation(
        val confirmation: FixedEventConfirmation,
    ) : RecordActionOutcome

    data class Failed(val message: String) : RecordActionOutcome
}
