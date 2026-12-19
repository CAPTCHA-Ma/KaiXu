package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.*
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.sources.Note
import com.kaixu.desktop.sync.FileState
import com.kaixu.desktop.sync.SourceType
import com.kaixu.domain.model.workspaces.Workspace

internal data class FeedDraft(
    val title: String,
    val deadlineAt: Long?,
    val kind: FeedKind,
    val maySubmit: () -> Boolean,
)

@Composable
internal fun FeedReviewHint(workspace: Workspace, review: FeedDraft) {
    WorkspaceAlertBanner(
        "请复核将提交到「${workspace.name}」的内容。" +
            (if (workspace.visibility == "SHARED") "共享成员可能看到此记录。" else "") +
            "仅提交表单字段，不附带来源正文或附件。",
        isError = false,
    )
    if (review.kind == FeedKind.ASSIGNMENT || review.kind == FeedKind.QUIZ) {
        Note(review.deadlineAt?.let { "Canvas 截止时间  ${localMoment(it)}（上海时间）" }
            ?: "没有可核实的 Canvas 截止时间，请手动核对并填写。")
    }
}

@Composable
internal fun AttachmentReview(
    space: Workspace,
    source: FeedBinding,
    file: FeedAttachment,
    actions: FeedActions,
    close: () -> Unit,
    confirm: () -> Unit,
) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(14.dp)) {
        WorkspaceSectionHeader("存为工作区资料")
        Text(file.name, color = currentKaiXuPalette.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Note("${source.type.label} · ${source.name} · ${file.bytes?.let { "$it 字节" } ?: "大小未知"}")
        if (source.type == SourceType.WECHAT) {
            Note("请先将附件接收到本机。确认后需选择已接收的原文件，通过校验才会上传。")
        }
        WorkspaceAlertBanner(
            "确认后将上传此文件到「${space.name}」" +
                (if (space.visibility == "SHARED") "，共享成员可查看或下载" else "") +
                "。不会上传来源消息正文。", isError = false,
        )
        actions.error?.let { WorkspaceAlertBanner(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopPillButton("取消", close, Modifier.testTag("feed-upload-cancel"), enabled = !actions.busy)
            DesktopPillButton(if (actions.busy) "处理中…" else "确认上传", confirm, Modifier.testTag("feed-upload-confirm"),
                DesktopPillTone.PRIMARY, enabled = !actions.busy)
        }
    }
}

@Composable
internal fun FeedCard(
    entry: FeedEntry, binding: FeedBinding, canTask: Boolean, canEvent: Boolean, canUpload: Boolean,
    busy: Boolean, review: (Boolean, FeedAttachment?) -> Unit, mark: (FeedMark) -> Unit,
    download: (FeedAttachment) -> Unit,
) {
    val palette = currentKaiXuPalette
    val retired = binding.type.retired
    val tag = entry.id
    var expanded by remember(entry.version) { mutableStateOf(false) }
    var more by remember(entry.version) { mutableStateOf(false) }
    DesktopSubSurface(Modifier.fillMaxWidth().testTag("feed-entry-$tag"),
        backgroundColor = if (entry.unread) palette.primarySoft.copy(alpha = .24f) else DesktopSurfaceTokens.SubCardBg,
        borderColor = if (entry.unread) palette.primaryBorder.copy(alpha = .75f) else DesktopSurfaceTokens.SubCardBorder) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            if (entry.unread) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(palette.primary))
            }
            Column(Modifier.weight(1f).padding(16.dp, 14.dp), Arrangement.spacedBy(9.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                Text(listOfNotNull(binding.type.label, binding.name, entry.kind.label, entry.senderName).joinToString(" · "),
                    color = palette.primary,
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                if (entry.unread) Text("未读", color = palette.liveAccent, fontSize = 12.sp)
                if (entry.updated) Text("已更新", color = palette.primary, fontSize = 12.sp)
                entry.result?.let { Note(it) }
                Spacer(Modifier.weight(1f))
                Note(entry.at?.let(::localMoment) ?: "时间未知")
            }
            if (entry.title.isNotBlank()) Text(entry.title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.ink)
            val body = remember(entry.body, entry.title, entry.senderName) {
                val lines = entry.body.lineSequence().dropWhile { it.isBlank() }
                // Keep the full first line when the title is only a shortened summary.
                if (entry.senderName != null && lines.firstOrNull()?.trim() == entry.title)
                    lines.drop(1).joinToString("\n")
                else entry.body
            }
            if (body.isNotBlank() && body != entry.title) {
                SelectionContainer {
                    Text(body, fontSize = 14.sp, lineHeight = 22.sp, color = palette.ink,
                        maxLines = if (expanded) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!expanded) more = it.hasVisualOverflow })
                }
                if (more) DesktopPillButton(if (expanded) "收起" else "展开正文", { expanded = !expanded },
                    tone = DesktopPillTone.GHOST)
            }
            if (entry.kind in setOf(FeedKind.ASSIGNMENT, FeedKind.QUIZ)) {
                Note(entry.deadlineAt?.let { "截止  ${localMoment(it)}（上海时间）" } ?: "截止时间待核对")
            }
            entry.attachments.forEach { file ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(file.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = palette.ink)
                        Note(listOfNotNull(file.bytes?.let { "$it 字节" }, file.status).joinToString(" · ")
                            .ifBlank { if (file.available) "大小未知" else "文件不可用" })
                        file.download?.let { Note(it.label, it.failed) }
                    }
                    if (!retired) {
                        val received = binding.type == SourceType.WECHAT && file.status == FileState.VERIFIED.label
                        DesktopPillButton(if (received) "已接收" else "下载到本机", { download(file) },
                            Modifier.testTag("feed-download-$tag-${file.id}"),
                            tone = if (received) DesktopPillTone.GHOST else DesktopPillTone.SECONDARY,
                            enabled = !busy && file.available)
                        DesktopPillButton("存为工作区资料", { review(false, file) },
                            Modifier.testTag("feed-upload-$tag-${file.id}"), DesktopPillTone.SOFT,
                            enabled = !busy && file.available && canUpload)
                    }
                }
            }
            if (retired) Note("QQ 来源已下线，历史动态仅供查看。")
            else FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                DesktopPillButton("转为任务", { review(false, null) }, Modifier.testTag("feed-task-$tag"),
                    DesktopPillTone.SOFT, enabled = canTask && !busy)
                DesktopPillButton("转为固定事件", { review(true, null) }, Modifier.testTag("feed-event-$tag"),
                    enabled = canEvent && !busy)
                Spacer(Modifier.weight(1f))
                if (entry.unread) DesktopPillButton("标记已读", { mark(FeedMark.READ) },
                    Modifier.testTag("feed-read-$tag"), DesktopPillTone.GHOST, enabled = !busy)
                DesktopPillButton("忽略", { mark(FeedMark.IGNORE) },
                    Modifier.testTag("feed-ignore-$tag"), DesktopPillTone.GHOST, enabled = !busy)
            }
        }
        }
    }
}
