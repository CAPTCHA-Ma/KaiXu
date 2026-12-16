package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
import com.kaixu.desktop.presentation.ui.records.displayRange
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.workspaces.SyncState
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
        Text("本机修改已保留。联网后刷新账号版本，再核对这段安排。", fontSize = 13.sp, color = palette.muted)
    } else {
        val session = remote.session
        Column(Modifier.fillMaxWidth().background(palette.primarySoft, RoundedCornerShape(12.dp))
            .padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val state = when {
                remote.deleted -> "已删除"
                session.status == WorkSessionStatus.CANCELLED -> "已取消"
                session.status == WorkSessionStatus.COMPLETED -> "已完成"
                session.isLocked -> "已锁定"
                else -> "已安排"
            }
            Text("账号版本   ·   $state", color = palette.primary, fontSize = 12.sp)
            if (!remote.deleted) {
                Text(session.displayRange(), color = palette.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(session.note ?: "无备注", color = palette.muted, fontSize = 13.sp)
            }
        }
        if (!remote.deleted) {
            val differences = buildList {
                val shift = session.startsAt - local.startsAt
                if (shift != 0L) add((if (shift > 0) "推迟 " else "提前 ") +
                    RecordTimeFormatter.formatDurationMillis(kotlin.math.abs(shift)))
                if (session.endsAt - session.startsAt != local.endsAt - local.startsAt) add("时长有变化")
                if (session.status != local.status) add("状态不同")
                if (session.note != local.note) add("备注不同")
                if (session.isLocked != local.isLocked) add(if (session.isLocked) "已锁定" else "已解锁")
            }
            if (differences.isNotEmpty()) Text("相比本机，" + differences.joinToString("  ·  "),
                color = palette.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
        Text(when {
            !confirming -> "关闭后保留本机草稿，不会覆盖账号版本。"
            remote.deleted -> "确认后将移除本机时段及草稿，保留专注历史。"
            else -> "确认后将放弃本机修改，采用上方账号版本。"
        }, fontSize = 13.sp, lineHeight = 19.sp, color = if (confirming) palette.liveAccent else palette.muted)
        if (confirming && hasOpenFocus) Text("时段已结束、删除或脱链时，当前专注将中断。", color = palette.liveAccent, fontSize = 12.sp)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        DesktopPillButton(if (confirming) "返回" else "保留草稿",
            { if (confirming) confirming = false else onClose() }, enabled = !busy)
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
