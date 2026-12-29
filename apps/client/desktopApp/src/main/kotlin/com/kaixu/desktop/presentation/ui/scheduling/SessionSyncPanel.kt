package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordMenuIconKind
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
import com.kaixu.desktop.presentation.ui.records.displayRange
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.scheduling.syncedStageIds
import com.kaixu.domain.model.workspaces.SyncState
import com.kaixu.domain.repository.SessionField
import com.kaixu.domain.repository.SessionSyncStatus
import com.kaixu.domain.repository.SessionVersion
import com.kaixu.domain.repository.WorkSessionSync
import kotlinx.coroutines.CancellationException

@Composable
internal fun sessionSyncStatus(sync: WorkSessionSync?, session: WorkSession): SessionSyncStatus? {
    if (sync == null) return null
    return key(sync, session) {
        val status by produceState<SessionSyncStatus?>(null) {
            try {
                sync.observe(session.id).collect { value = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                value = null
            }
        }
        status
    }
}

@Composable
internal fun SessionSyncLine(status: SessionSyncStatus?, onRequest: () -> Unit) {
    val palette = currentKaiXuPalette
    val (icon, label, color) = when (status?.state) {
        SyncState.LOCAL_ONLY -> Triple(RecordMenuIconKind.LOCK, "仅保存在本机", palette.muted)
        SyncState.PENDING -> Triple(RecordMenuIconKind.CLOCK, "已存本机，待同步", palette.primary)
        SyncState.SYNCING -> Triple(RecordMenuIconKind.CLOCK, "正在同步", palette.primary)
        SyncState.SYNCED -> Triple(RecordMenuIconKind.CHECK, "已同步到个人账号", palette.sessionAccent)
        SyncState.CONFLICT -> Triple(RecordMenuIconKind.ALERT_FLAG, "另一台设备已修改", palette.liveAccent)
        SyncState.FAILED -> Triple(RecordMenuIconKind.ALERT_FLAG,
            if (status.blocked) "账号未接受此次更改" else "同步失败，本机已保存", palette.liveAccent)
        null -> Triple(RecordMenuIconKind.CLOCK, "尚未确认同步状态", palette.muted)
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        RecordVectorIcon(icon, color, Modifier.size(16.dp))
        Text(label, Modifier.weight(1f).testTag("session-sync-label"), color = color,
            fontSize = 13.sp, fontWeight = FontWeight.Medium)
        val action = when {
            status == null -> "刷新"
            status.blocked -> "核对版本"
            status.state == SyncState.FAILED -> "重试"
            status.state == SyncState.PENDING -> "立即同步"
            else -> null
        }
        if (action != null) DesktopPillButton(action, onRequest, Modifier.testTag("session-sync-action"),
            DesktopPillTone.SOFT, padding = PaddingValues(horizontal = 12.dp, vertical = 5.dp))
    }
}

@Composable
internal fun SessionVersionReview(
    local: WorkSession, status: SessionSyncStatus, busy: Boolean, hasOpenFocus: Boolean, refresh: () -> Unit,
    onClose: () -> Unit, onAccept: (SessionVersion) -> Unit,
) {
    val palette = currentKaiXuPalette
    val remote = status.remote
    var confirming by remember(status) { mutableStateOf(false) }
    if (remote == null) {
        Text("草稿已保留，联网后可核对账号版本。", fontSize = 13.sp, color = palette.muted)
    } else {
        val session = remote.session
        val detached = session.taskId == null
        val changes = remote.differences(local)
        val summary = when {
            remote.deleted -> "另一台设备已删除这段安排"
            detached -> "账号中的时段已与任务解除关联"
            session.status == WorkSessionStatus.CANCELLED -> "另一台设备已取消这段安排"
            session.status == WorkSessionStatus.COMPLETED -> "另一台设备已完成这段安排"
            local.status != session.status -> "账号中仍保留这段安排"
            changes.isEmpty() -> "两端的时间、备注、阶段和锁定状态一致"
            else -> "账号版本"
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(summary, color = palette.ink, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            if (!remote.deleted) {
                if (SessionField.TIME in changes) Text(session.displayRange(), color = palette.ink, fontSize = 14.sp)
                if (SessionField.NOTE in changes) Text(session.note ?: "无备注", color = palette.muted, fontSize = 13.sp)
                if (SessionField.STAGES in changes) {
                    val count = session.syncedStageIds().size
                    Text(if (count == 0) "未关联阶段" else "已关联 $count 个阶段", color = palette.muted, fontSize = 13.sp)
                }
                if (SessionField.LOCK in changes) Text(if (session.isLocked) "已锁定" else "未锁定",
                    color = palette.muted, fontSize = 13.sp)
            }
            if (confirming) {
                val interrupts = hasOpenFocus && (remote.deleted || detached || session.status != WorkSessionStatus.PLANNED)
                val effect = if (remote.deleted) "本机时段将移除，专注历史保留" else "本机草稿将被替换"
                Text(effect + if (interrupts) "，当前专注将中断。" else "。",
                    color = palette.liveAccent, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        DesktopPillButton(if (confirming) "返回" else "保留草稿",
            { if (confirming) confirming = false else onClose() }, tone = DesktopPillTone.GHOST, enabled = !busy)
        DesktopPillButton(when {
            remote == null -> "刷新账号版本"
            confirming -> "确认采用"
            else -> "采用账号版本"
        }, {
            if (remote == null) refresh() else if (confirming) onAccept(remote) else confirming = true
        }, Modifier.testTag("session-sync-adopt"), if (confirming) DesktopPillTone.DANGER else DesktopPillTone.PRIMARY,
            enabled = !busy)
    }
}
