package com.kaixu.desktop.presentation.ui.scheduling

import com.kaixu.desktop.presentation.ui.records.SessionMilestones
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
import com.kaixu.desktop.presentation.ui.records.RecordMenuIconKind
import com.kaixu.desktop.presentation.ui.records.RecordVectorIcon
import com.kaixu.desktop.presentation.ui.records.RecordModalShell
import com.kaixu.desktop.presentation.ui.records.RecordTimeFormatter
import com.kaixu.desktop.presentation.ui.records.RecordZone
import com.kaixu.desktop.presentation.ui.records.displayRange
import com.kaixu.domain.model.scheduling.*
import com.kaixu.domain.usecase.scheduling.WorkSessionUseCases
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class SessionOperation(val title: String, val feedback: String = "") {
    MANAGE("管理工作时段", "已采用账号版本"),
    EDIT("调整时间与备注", "已保存调整"),
    COMPLETE("完成这个时段？", "时段已完成，任务状态不变"),
    CANCEL("取消这个时段？", "已取消时段，日历时间已释放"),
    DELETE("删除这个时段？", "工作时段已删除"),
}

internal data class SessionActionConfirmationCopy(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val confirmTag: String,
    val danger: Boolean,
)

internal fun SessionOperation.confirmationCopy(): SessionActionConfirmationCopy = when (this) {
    SessionOperation.COMPLETE -> SessionActionConfirmationCopy(
        title = title,
        message = "将保留这段安排和专注历史。关联任务和其他时段保持原状。",
        confirmLabel = "确认完成",
        confirmTag = "session-complete-confirm",
        danger = false,
    )
    SessionOperation.CANCEL -> SessionActionConfirmationCopy(
        title = title,
        message = "从日历中释放这段时间，保留取消记录。若之后需要执行，可重新安排。",
        confirmLabel = "确认取消时段",
        confirmTag = "session-cancel-confirm",
        danger = true,
    )
    else -> SessionActionConfirmationCopy(
        title = title,
        message = "这条记录将从列表和日历移除，无法在此恢复。任务、其他时段和已有专注历史会保留。",
        confirmLabel = "确认删除",
        confirmTag = "session-delete-confirm",
        danger = true,
    )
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
    embedInDrawer: Boolean = false,
    onPreviewChanged: ((List<CalendarPreviewSessionItem>, Set<String>) -> Unit)? = null,
    onApplied: (SessionOperation, WorkSession) -> Unit,
) {
    val palette = currentKaiXuPalette
    val scope = rememberCoroutineScope()
    var original by remember(request, cases) { mutableStateOf(request.original) }
    val sync = cases.sync
    val state = sessionSyncStatus(sync, original)
    val blocked = state?.blocked == true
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
    val inlineSurface = fullScreen || embedInDrawer
    val detail = lookup?.getOrNull()
    if (detail == null || detail.session != request.original || !detail.allows(operation)) {
        val message = when {
            lookup == null -> "正在读取时段…"
            lookup?.isFailure == true -> "读取失败，请重试。"
            else -> "时段或权限已变化，请返回重新打开。"
        }
        RecordModalShell("个人工作时段", message, onDismiss, fullScreen = inlineSurface) {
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
        if (blocked || operation == request.operation) onDismiss() else operation = request.operation
    }
    // 已经打开的编辑器保留输入。后台冲突只阻止写入，不替换正在编辑的表单。
    val editorOpened = remember(request, cases, operation) { operation == SessionOperation.EDIT && !blocked }
    if (editorOpened) {
        WorkSessionPlannerDialog(
            taskId = requireNotNull(original.taskId), useCases = cases, original = original,
            onDismiss = ::back, onSaved = { onApplied(SessionOperation.EDIT, it.single()) },
            fullScreen = inlineSurface, embedInDrawer = embedInDrawer, onPreviewChanged = onPreviewChanged,
        )
        return
    }

    if (!busy && (state?.removed == true || state?.stored?.let { it != original } == true)) {
        RecordModalShell("时段已更新", "这段安排已在其他位置更改，请返回查看最新内容。", onDismiss,
            fullScreen = inlineSurface) {
            DesktopPillButton("返回", onDismiss)
        }
        return
    }
    val openFocusIds = detail.focusSessions.openFocusIds()
    fun save(change: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                change()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = (failure as? IllegalArgumentException)?.message ?: "未能更新时段，请返回刷新后重试。"
            } finally {
                busy = false
            }
        }
    }

    fun confirm() = save {
        val action = operation
        val result = when (action) {
            SessionOperation.COMPLETE -> cases.changeStatus(original.id, WorkSessionStatus.COMPLETED, original, openFocusIds)
            SessionOperation.CANCEL -> cases.changeStatus(original.id, WorkSessionStatus.CANCELLED, original, openFocusIds)
            SessionOperation.DELETE -> {
                check(cases.delete(original.id, original, openFocusIds)) { "时段已移除，请返回刷新。" }
                original
            }
            else -> return@save
        }
        onApplied(action, result)
    }

    val peer = state?.remote
    if (blocked && sync != null && peer != null && detail.canEdit &&
        peer.canCombine(original) && peer.differences(original).isNotEmpty()) {
        SessionConflictDialog(
            local = original,
            peer = peer,
            task = detail.task?.title,
            busy = busy,
            error = error,
            fullScreen = inlineSurface,
            close = ::back,
            stages = detail.task?.stages.orEmpty(),
        ) { fields, confirmed, review ->
            save {
                if (fields.isEmpty()) {
                    sync.acceptServer(original, peer)
                    onApplied(SessionOperation.MANAGE, peer.session)
                } else {
                    when (val result = sync.resolve(original, peer, fields, confirmed, RecordZone)) {
                        is WorkSessionSaveResult.NeedsConfirmation -> review(result.confirmation)
                        is WorkSessionSaveResult.Saved -> onApplied(SessionOperation.EDIT, result.session)
                    }
                }
            }
        }
        return
    }

    if (sync != null && state?.blocked == true) {
        RecordModalShell(detail.task?.title ?: "已解除任务关联", onDismiss = ::back, dismissEnabled = !busy,
            modifier = Modifier.testTag("session-manager"), fullScreen = inlineSurface, headerAction = {
                Text("本机草稿", Modifier.padding(start = 10.dp), color = palette.muted, fontSize = 12.sp)
            }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(original.displayRange(), color = palette.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                original.note?.let { Text(it, color = palette.muted, fontSize = 14.sp, lineHeight = 21.sp) }
                val labels = listOfNotNull(
                    "已完成".takeIf { original.status == WorkSessionStatus.COMPLETED },
                    "已取消".takeIf { original.status == WorkSessionStatus.CANCELLED },
                    "已锁定".takeIf { original.isLocked },
                )
                if (labels.isNotEmpty()) Text(labels.joinToString(" · "), color = palette.muted, fontSize = 12.sp)
            }
            DesktopHairlineDivider()
            error?.let { Text(it, color = palette.liveAccent, fontSize = 13.sp) }
            SessionVersionReview(original, state, busy, openFocusIds.isNotEmpty(), sync::request, onDismiss) { remote ->
                save {
                    sync.acceptServer(original, remote)
                    onApplied(if (remote.deleted) SessionOperation.DELETE else SessionOperation.MANAGE, remote.session)
                }
            }
        }
        return
    }

    RecordModalShell(operation.title, detail.task?.title ?: "已解除任务关联",
        ::back, dismissEnabled = !busy, modifier = Modifier.testTag("session-manager"), fullScreen = inlineSurface) {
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
            val toggle = detail.canEdit && operation == SessionOperation.MANAGE
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(listOfNotNull(status, if (!toggle && original.isLocked) "已锁定" else null,
                    detail.focusDuration.totalMillis.takeIf { it > 0 }?.let { "已专注 " + RecordTimeFormatter.formatDurationMillis(it) },
                    if (sync == null) "仅存本机" else "仅自己可见").joinToString("   ·   "),
                    Modifier.weight(1f), color = palette.muted, fontSize = 12.sp)
                if (toggle) DesktopPillButton(if (original.isLocked) "已锁定" else "锁定时间",
                    { save { original = cases.setLocked(original, !original.isLocked) } },
                    Modifier.testTag("session-lock"), if (original.isLocked) DesktopPillTone.SOFT else DesktopPillTone.SECONDARY,
                    enabled = !busy, padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                    leading = {
                        RecordVectorIcon(if (original.isLocked) RecordMenuIconKind.LOCK else RecordMenuIconKind.UNLOCK,
                            if (original.isLocked) palette.primary else palette.muted, Modifier.size(14.dp))
                    })
            }
        }
        error?.let { Text(it, color = palette.liveAccent, fontSize = 13.sp) }
        if (operation == SessionOperation.MANAGE) {
            if (sync != null) SessionSyncLine(state, sync::request)
            Column {
                if (detail.canEdit) SessionAction("调整时间与备注", "查看空档，重新安排这一段", "edit") {
                    if (!busy) operation = SessionOperation.EDIT
                }
                if (detail.canComplete) SessionAction("完成时段", "保留专注记录，任务状态不变", "complete") {
                    if (!busy) operation = SessionOperation.COMPLETE
                }
                if (detail.canCancel) SessionAction("取消时段", "释放日历时间，保留取消记录", "cancel") {
                    if (!busy) operation = SessionOperation.CANCEL
                }
                if (!detail.canEdit && !detail.canComplete && !detail.canCancel) {
                    Text("此时段为只读，时间和备注已保留。", fontSize = 13.sp, color = palette.muted)
                }
            }
            DesktopHairlineDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (detail.canDelete) DesktopPillButton("删除记录", { operation = SessionOperation.DELETE },
                    Modifier.testTag("session-manage-delete"), DesktopPillTone.GHOST, accentOverride = palette.liveAccent, enabled = !busy)
                Spacer(Modifier.weight(1f))
                DesktopPillButton("关闭", ::back, Modifier.testTag("session-manage-close"))
            }
        } else {
            if (operation == SessionOperation.COMPLETE) {
                val live by remember(cases, original.id) { cases.getDetail.observe(original.id) }.collectAsState(detail)
                live?.takeIf { it.session == original }?.let { current ->
                    SessionMilestones(current, cases, busy) { next, draft ->
                        save {
                            cases.rollover(original, next, draft, openFocusIds)
                            onApplied(operation, requireNotNull(cases.findById(original.id)))
                        }
                    }
                }
            }
            val copy = operation.confirmationCopy()
            val hint = if (operation == SessionOperation.COMPLETE && detail.resolvedMilestones.isNotEmpty())
                "直接确认只结束本段。已勾选的步骤会保留，未完成的目标不会自动顺延。" else copy.message
            Text(hint, color = palette.ink, fontSize = 13.sp, lineHeight = 20.sp)
            if (openFocusIds.isNotEmpty()) {
                Text("此操作会中断尚未结束的专注计时。", Modifier.testTag("session-focus-warning"),
                    color = palette.liveAccent, fontSize = 13.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                DesktopPillButton("返回", ::back, Modifier.testTag("session-action-back"), enabled = !busy)
                DesktopPillButton(if (busy) "处理中…" else copy.confirmLabel, ::confirm, Modifier.testTag(copy.confirmTag),
                    if (copy.danger) DesktopPillTone.DANGER else DesktopPillTone.PRIMARY,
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
