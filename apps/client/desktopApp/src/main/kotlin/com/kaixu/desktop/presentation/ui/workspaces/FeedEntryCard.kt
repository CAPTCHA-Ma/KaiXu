package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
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
    val palette = currentKaiXuPalette
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WorkspaceBackPill("← 返回来源动态", close, enabled = !actions.busy)
            WorkspaceSectionHeader("存为工作区资料", modifier = Modifier.weight(1f))
        }
        DesktopHairlineDivider()
        DesktopSubSurface(Modifier.fillMaxWidth(), backgroundColor = DesktopSurfaceTokens.SubCardBg) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                WorkspaceTintedIconBadge(accent = palette.primary, size = 36.dp, cornerRadius = 10.dp) {
                    WorkspaceVectorIcon(
                        kind = WorkspaceIconKind.PAPERCLIP,
                        color = palette.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(file.name, color = palette.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Note("${source.type.label} · ${source.name} · ${file.bytes?.let { "$it 字节" } ?: "大小未知"}")
                }
            }
        }
        if (source.type == SourceType.WECHAT) {
            Note("请先将附件接收到本机。确认后需选择已接收的原文件，通过校验才会上传。")
        }
        WorkspaceAlertBanner(
            "确认后将上传此文件到「${space.name}」" +
                (if (space.visibility == "SHARED") "，共享成员可查看或下载" else "") +
                "。不会上传来源消息正文。",
            isError = false,
        )
        actions.error?.let { WorkspaceAlertBanner(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DesktopPillButton(
                text = "取消",
                onClick = close,
                modifier = Modifier.testTag("feed-upload-cancel"),
                tone = DesktopPillTone.SECONDARY,
                enabled = !actions.busy,
            )
            DesktopPillButton(
                text = if (actions.busy) "处理中…" else "确认上传",
                onClick = confirm,
                modifier = Modifier.testTag("feed-upload-confirm"),
                tone = DesktopPillTone.PRIMARY,
                enabled = !actions.busy,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FeedCard(
    entry: FeedEntry,
    binding: FeedBinding,
    canTask: Boolean,
    canEvent: Boolean,
    canUpload: Boolean,
    busy: Boolean,
    review: (Boolean, FeedAttachment?) -> Unit,
    mark: (FeedMark) -> Unit,
    download: (FeedAttachment) -> Unit,
) {
    val palette = currentKaiXuPalette
    val retired = binding.type.retired
    val tag = entry.id
    var expanded by remember(entry.version) { mutableStateOf(false) }
    var more by remember(entry.version) { mutableStateOf(false) }

    val sourceAccent = when {
        retired -> palette.muted
        binding.type == SourceType.WECHAT -> palette.sessionAccent
        else -> palette.primary
    }
    val sourceTint = when {
        retired -> DesktopSurfaceTokens.PillTrackBg
        binding.type == SourceType.WECHAT -> palette.sessionTint
        else -> palette.primarySoft
    }

    DesktopSubSurface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(spring(dampingRatio = .86f, stiffness = 420f))
            .testTag("feed-entry-$tag"),
        backgroundColor = if (entry.unread) Color.White else DesktopSurfaceTokens.SubCardBg,
        borderColor = if (entry.unread) palette.primaryBorder.copy(alpha = .85f) else DesktopSurfaceTokens.SubCardBorder,
        cornerRadius = 12.dp,
    ) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            if (entry.unread) {
                Box(Modifier.width(3.dp).fillMaxHeight().background(sourceAccent))
            }
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                // 顶部元信息行：来源胶囊 + 类型/发送者 + 未读/已更新徽标 + 时间
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(sourceTint)
                                .padding(horizontal = 8.dp, vertical = 2.5.dp),
                        ) {
                            Text(
                                text = listOfNotNull(binding.type.label, binding.name, entry.kind.label, entry.senderName)
                                    .joinToString(" · "),
                                color = sourceAccent,
                                style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (entry.unread) {
                            DesktopStatusBadge(
                                text = "未读",
                                backgroundColor = palette.liveTint,
                                contentColor = palette.liveAccent,
                            )
                        }
                        if (entry.updated) {
                            DesktopStatusBadge(
                                text = "已更新",
                                backgroundColor = palette.primarySoft,
                                contentColor = palette.primary,
                            )
                        }
                        entry.result?.let { resultLabel ->
                            DesktopStatusBadge(
                                text = resultLabel,
                                backgroundColor = DesktopSurfaceTokens.PillTrackBg,
                                contentColor = palette.muted,
                            )
                        }
                    }
                    Text(
                        text = entry.at?.let(::localMoment) ?: "时间未知",
                        style = TextStyle(
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                        color = palette.subtle,
                        maxLines = 1,
                    )
                }

                // 标题
                if (entry.title.isNotBlank()) {
                    Text(
                        text = entry.title,
                        style = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, lineHeight = 21.sp),
                        color = palette.ink,
                    )
                }

                // 正文
                val body = remember(entry.body, entry.title, entry.senderName) {
                    val lines = entry.body.lineSequence().dropWhile { it.isBlank() }
                    // Keep the full first line when the title is only a shortened summary.
                    if (entry.senderName != null && lines.firstOrNull()?.trim() == entry.title)
                        lines.drop(1).joinToString("\n")
                    else entry.body
                }
                if (body.isNotBlank() && body != entry.title) {
                    SelectionContainer {
                        Text(
                            text = body,
                            fontSize = 13.5.sp,
                            lineHeight = 21.sp,
                            color = palette.ink.copy(alpha = .88f),
                            maxLines = if (expanded) Int.MAX_VALUE else 5,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { if (!expanded) more = it.hasVisualOverflow },
                        )
                    }
                    if (more) {
                        DesktopPillButton(
                            text = if (expanded) "收起" else "展开正文",
                            onClick = { expanded = !expanded },
                            tone = DesktopPillTone.GHOST,
                            padding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }

                // 作业/测验截止时间高亮条
                if (entry.kind in setOf(FeedKind.ASSIGNMENT, FeedKind.QUIZ)) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.sharedTint)
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        WorkspaceVectorIcon(
                            kind = WorkspaceIconKind.CLOCK,
                            color = palette.sharedAccent,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = entry.deadlineAt?.let { "截止  ${localMoment(it)}（上海时间）" } ?: "截止时间待核对",
                            style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                            color = palette.sharedAccent,
                        )
                    }
                }

                // 附件列表
                if (entry.attachments.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        entry.attachments.forEach { file ->
                            val attShape = RoundedCornerShape(9.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(attShape)
                                    .background(if (entry.unread) DesktopSurfaceTokens.SubCardBg else Color.White)
                                    .border(1.dp, DesktopSurfaceTokens.HairlineDivider, attShape)
                                    .padding(horizontal = 11.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                WorkspaceTintedIconBadge(accent = palette.primary, size = 26.dp, cornerRadius = 7.dp) {
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.PAPERCLIP,
                                        color = palette.primary,
                                        modifier = Modifier.size(12.5.dp),
                                    )
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = file.name,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = listOfNotNull(file.bytes?.let { "$it 字节" }, file.status).joinToString(" · ")
                                            .ifBlank { if (file.available) "大小未知" else "文件不可用" },
                                        fontSize = 11.5.sp,
                                        color = palette.muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    file.download?.let { feedback ->
                                        Text(
                                            text = feedback.label,
                                            fontSize = 11.5.sp,
                                            color = if (feedback.failed) palette.liveAccent else palette.sessionAccent,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                                if (!retired) {
                                    val received = binding.type == SourceType.WECHAT && file.status == FileState.VERIFIED.label
                                    DesktopPillButton(
                                        text = if (received) "已接收" else "下载到本机",
                                        onClick = { download(file) },
                                        modifier = Modifier.testTag("feed-download-$tag-${file.id}"),
                                        tone = if (received) DesktopPillTone.GHOST else DesktopPillTone.SECONDARY,
                                        enabled = !busy && file.available,
                                        padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                    DesktopPillButton(
                                        text = "存为工作区资料",
                                        onClick = { review(false, file) },
                                        modifier = Modifier.testTag("feed-upload-$tag-${file.id}"),
                                        tone = DesktopPillTone.SOFT,
                                        enabled = !busy && file.available && canUpload,
                                        padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // 底部操作栏
                if (retired) {
                    Text("QQ 来源已下线，历史动态仅供查看。", color = palette.muted, fontSize = 12.sp)
                } else {
                    DesktopHairlineDivider()
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        DesktopPillButton(
                            text = "转为任务",
                            onClick = { review(false, null) },
                            modifier = Modifier.testTag("feed-task-$tag"),
                            tone = DesktopPillTone.SOFT,
                            enabled = canTask && !busy,
                            padding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
                        )
                        DesktopPillButton(
                            text = "转为固定事件",
                            onClick = { review(true, null) },
                            modifier = Modifier.testTag("feed-event-$tag"),
                            tone = DesktopPillTone.SECONDARY,
                            enabled = canEvent && !busy,
                            padding = PaddingValues(horizontal = 11.dp, vertical = 5.dp),
                        )
                        Spacer(Modifier.weight(1f))
                        if (entry.unread) {
                            DesktopPillButton(
                                text = "标记已读",
                                onClick = { mark(FeedMark.READ) },
                                modifier = Modifier.testTag("feed-read-$tag"),
                                tone = DesktopPillTone.GHOST,
                                enabled = !busy,
                                padding = PaddingValues(horizontal = 9.dp, vertical = 5.dp),
                            )
                        }
                        DesktopPillButton(
                            text = "忽略",
                            onClick = { mark(FeedMark.IGNORE) },
                            modifier = Modifier.testTag("feed-ignore-$tag"),
                            tone = DesktopPillTone.GHOST,
                            enabled = !busy,
                            padding = PaddingValues(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
    }
}
