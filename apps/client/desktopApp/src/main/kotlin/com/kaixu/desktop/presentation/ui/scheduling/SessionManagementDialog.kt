package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.records.RecordModalShell
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.displayRange
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class SessionOperation(val title: String, val feedback: String = "") {
    MANAGE("管理工作时段"),
    EDIT("调整时间与备注", "已保存调整"),
    COMPLETE("完成这个时段？", "时段已完成，任务状态不变"),
    CANCEL("取消这个时段？", "已取消时段，日历时间已释放"),
    DELETE("删除这个时段？", "工作时段已删除"),
}

internal data class SessionRequest(
    val original: WorkSession,
    val operation: SessionOperation = SessionOperation.MANAGE,
)

private fun WorkSessionDetail.allows(operation: SessionOperation) = when (operation) {
    SessionOperation.MANAGE -> true
    SessionOperation.EDIT -> canEdit
    SessionOperation.COMPLETE -> canComplete
    SessionOperation.CANCEL -> canCancel
    SessionOperation.DELETE -> canDelete
}

/** 三个入口共用操作与确认。读到更新的记录时不替用户切换操作对象。 */
@Composable
internal fun SessionManagementDialog(
    request: SessionRequest,
    cases: WorkSessionUseCases,
    onDismiss: () -> Unit,
    fullScreen: Boolean = false,
    onApplied: (SessionOperation, WorkSession) -> Unit,
) {
    val palette = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    val original = request.original
    var operation by remember(request, cases) { mutableStateOf(request.operation) }
    var busy by remember(request, cases) { mutableStateOf(false) }
    var error by remember(request, cases) { mutableStateOf<String?>(null) }
    var retry by remember(request, cases) { mutableIntStateOf(0) }
    val lookup by produceState<Result<WorkSessionDetail?>?>(null, request, cases, retry) {
        value = null
        value = try {
            Result.success(cases.getDetail(original.id))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }
    val detail = lookup?.getOrNull()
    if (detail == null || detail.session != original || !detail.allows(operation)) {
        val message = when {
            lookup == null -> "正在读取时段…"
            lookup?.isFailure == true -> "读取失败，请重试。"
            else -> "时段或权限已变化，请返回重新打开。"
        }
        RecordModalShell("个人工作时段", message, onDismiss, fullScreen = fullScreen) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopPillButton("返回", onDismiss)
                if (lookup?.isFailure == true) DesktopPillButton("重试", { retry++ })
            }
        }
        return
    }
    fun back() {
        if (busy) return
        error = null
        if (operation == request.operation) onDismiss() else operation = request.operation
    }
    if (operation == SessionOperation.EDIT) {
        WorkSessionPlannerDialog(
            taskId = requireNotNull(original.taskId), useCases = cases, original = original,
            onDismiss = ::back, onSaved = { onApplied(SessionOperation.EDIT, it.single()) },
            fullScreen = fullScreen,
        )
        return
    }

    val openFocusIds = detail.focusSessions.openFocusIds()
    fun confirm() {
        if (busy) return
        val action = operation
        busy = true
        error = null
        scope.launch {
            try {
                val result = when (action) {
                    SessionOperation.COMPLETE -> cases.changeStatus(original.id, WorkSessionStatus.COMPLETED, original, openFocusIds)
                    SessionOperation.CANCEL -> cases.changeStatus(original.id, WorkSessionStatus.CANCELLED, original, openFocusIds)
                    SessionOperation.DELETE -> {
                        check(cases.delete(original.id, original, openFocusIds)) { "时段已移除，请返回刷新。" }
                        original
                    }
                    else -> return@launch
                }
                onApplied(action, result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = (failure as? IllegalArgumentException)?.message ?: "未能更新时段，请返回刷新后重试。"
            } finally {
                busy = false
            }
        }
    }

    RecordModalShell(operation.title, detail.task?.title ?: "已解除任务关联", ::back, dismissEnabled = !busy, fullScreen = fullScreen) {
        Column(Modifier.fillMaxWidth().testTag("session-action-card")
            .background(DesktopSurfaceTokens.SubCardBg, RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopRecordGlyph(DesktopRecordGlyphKind.SESSION_PILL, palette.sessionAccent, modifier = Modifier.size(15.dp))
                Text(original.displayRange(), Modifier.weight(1f), fontSize = 16.sp, color = palette.ink,
                    fontWeight = FontWeight.SemiBold)
                Text(RecordTimeFormatter.formatDurationMillis(original.plannedDurationMillis),
                    fontSize = 13.sp, color = palette.sessionAccent)
            }
            original.note?.let { Text(it, color = palette.muted, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            val status = when (original.status) {
                WorkSessionStatus.PLANNED -> "已安排"
                WorkSessionStatus.COMPLETED -> "已完成"
                WorkSessionStatus.CANCELLED -> "已取消"
            }
            Text(listOfNotNull(status, if (original.isLocked) "已锁定" else null,
                detail.focusDuration.totalMillis.takeIf { it > 0 }?.let { "已专注 " + RecordTimeFormatter.formatDurationMillis(it) },
                "仅自己可见").joinToString("   ·   "), color = palette.muted, fontSize = 12.sp)
        }
        if (operation == SessionOperation.MANAGE) {
            Column {
                if (detail.canEdit) SessionAction("调整时间与备注", "查看空档，重新安排这一段", "edit") {
                    operation = SessionOperation.EDIT
                }
                if (detail.canComplete) SessionAction("完成时段", "保留专注记录，任务状态不变", "complete") {
                    operation = SessionOperation.COMPLETE
                }
                if (detail.canCancel) SessionAction("取消时段", "释放日历时间，保留取消记录", "cancel") {
                    operation = SessionOperation.CANCEL
                }
                if (!detail.canEdit && !detail.canComplete && !detail.canCancel) {
                    Text("此时段为只读，时间和备注已保留。", fontSize = 13.sp, color = palette.muted)
                }
            }
            DesktopHairlineDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (detail.canDelete) DesktopPillButton("删除记录", { operation = SessionOperation.DELETE },
                    Modifier.testTag("session-manage-delete"), DesktopPillTone.GHOST, accentOverride = palette.liveAccent)
                Spacer(Modifier.weight(1f))
                DesktopPillButton("关闭", ::back, Modifier.testTag("session-manage-close"))
            }
        } else {
            val (message, label, tag) = when (operation) {
                SessionOperation.COMPLETE -> Triple("将保留这段安排和专注历史。关联任务和其他时段保持原状。",
                    "确认完成", "session-complete-confirm")
                SessionOperation.CANCEL -> Triple("从日历中释放这段时间，保留取消记录。若之后需要执行，可重新安排。",
                    "确认取消时段", "session-cancel-confirm")
                else -> Triple("这条记录将从列表和日历移除，无法在此恢复。任务、其他时段和已有专注历史会保留。",
                    "确认删除", "session-delete-confirm")
            }
            Text(message, color = palette.ink, fontSize = 13.sp, lineHeight = 20.sp)
            if (openFocusIds.isNotEmpty()) {
                Text("此操作会中断尚未结束的专注计时。", Modifier.testTag("session-focus-warning"),
                    color = palette.liveAccent, fontSize = 13.sp)
            }
            error?.let { Text(it, color = palette.liveAccent, fontSize = 13.sp) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                DesktopPillButton("返回", ::back, Modifier.testTag("session-action-back"), enabled = !busy)
                DesktopPillButton(if (busy) "处理中…" else label, ::confirm, Modifier.testTag(tag),
                    if (operation == SessionOperation.COMPLETE) DesktopPillTone.PRIMARY else DesktopPillTone.DANGER,
                    enabled = !busy)
            }
        }
    }
}

@Composable
private fun SessionAction(title: String, hint: String, tag: String, onClick: () -> Unit) {
    val palette = currentKaiXuPalette
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Row(Modifier.fillMaxWidth().testTag("session-manage-$tag")
        .desktopInteractive(interaction, pressScale = .99f, onClick = onClick)
        .background(if (hovered) palette.primarySoft else Color.Transparent, RoundedCornerShape(9.dp))
        .padding(horizontal = 12.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.width(115.dp), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            color = if (hovered) palette.primary else palette.ink)
        Text(hint, Modifier.weight(1f), color = palette.muted, fontSize = 12.sp)
        CalendarChevronGlyph(true, if (hovered) palette.primary else palette.subtle, Modifier.size(13.dp))
    }
}
