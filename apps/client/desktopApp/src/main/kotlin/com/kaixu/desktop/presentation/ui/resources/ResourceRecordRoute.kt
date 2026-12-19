package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.core.session.SpaceMode
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.desktop.app.LocalResourceDirectory
import com.kaixu.desktop.app.WorkspaceFiles
import com.kaixu.desktop.presentation.components.DesktopHairlineDivider
import com.kaixu.desktop.presentation.components.DesktopPanelSurface
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.components.desktopInteractive
import com.kaixu.desktop.presentation.theme.DesktopChromeColors
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceAlertBanner
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceBackPill
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceIconKind
import com.kaixu.desktop.presentation.ui.workspaces.WorkspacePorcelainCard
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceSlimLoadingBar
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceTintedIconBadge
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceVectorIcon
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceVerticalScrollbar
import com.kaixu.desktop.presentation.ui.workspaces.workspaceStaggeredEntrance
import com.kaixu.domain.model.resources.Resource
import com.kaixu.domain.model.resources.ResourceKind
import com.kaixu.domain.model.workspaces.Workspace
import com.kaixu.domain.model.workspaces.WorkspaceStatus
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MaxAttachmentBytes = 20L * 1024L * 1024L
private val ResourceZone = ZoneId.of("Asia/Shanghai")
private val VersionTimeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

internal data class ResourceAttachmentVersion(
    val versionNumber: Int,
    val fileName: String,
    val sizeBytes: Long,
    val uploadedAtMillis: Long,
    val bytes: ByteArray,
)

internal class ResourceAttachmentStore {
    private val versionsByResource = mutableStateMapOf<String, MutableList<ResourceAttachmentVersion>>()

    fun versions(resourceId: String): List<ResourceAttachmentVersion> =
        versionsByResource[resourceId]?.toList().orEmpty()

    fun uploadFile(resourceId: String, file: File): Result<ResourceAttachmentVersion> {
        if (!file.isFile || !file.canRead()) {
            return Result.failure(IllegalArgumentException("无法读取所选文件，当前有效版本未被替换。"))
        }
        val length = file.length()
        if (length > MaxAttachmentBytes) {
            return Result.failure(IllegalArgumentException("单个附件不能超过 20 MB，当前有效版本未被替换。"))
        }
        val data = runCatching { file.readBytes() }.getOrElse {
            return Result.failure(IllegalStateException("上传中断，当前有效版本未被替换，请重试。"))
        }
        val list = versionsByResource.getOrPut(resourceId) { mutableStateListOf() }
        val nextVer = (list.maxOfOrNull { it.versionNumber } ?: 0) + 1
        val entry = ResourceAttachmentVersion(
            versionNumber = nextVer,
            fileName = file.name,
            sizeBytes = data.size.toLong(),
            uploadedAtMillis = System.currentTimeMillis(),
            bytes = data,
        )
        list.add(0, entry)
        return Result.success(entry)
    }

    fun restoreAsLatest(resourceId: String, historical: ResourceAttachmentVersion): ResourceAttachmentVersion {
        val list = versionsByResource.getOrPut(resourceId) { mutableStateListOf() }
        val nextVer = (list.maxOfOrNull { it.versionNumber } ?: 0) + 1
        val restored = historical.copy(
            versionNumber = nextVer,
            uploadedAtMillis = System.currentTimeMillis(),
        )
        list.add(0, restored)
        return restored
    }

    companion object {
        private val stores = WeakHashMap<LocalDataSources, ResourceAttachmentStore>()

        @Synchronized
        fun forSources(sources: LocalDataSources): ResourceAttachmentStore =
            stores.getOrPut(sources) { ResourceAttachmentStore() }
    }
}

private data class ResourceDetailsState(
    val loading: Boolean = true,
    val resource: Resource? = null,
    val workspace: Workspace? = null,
    val error: String? = null,
)

/**
 * 桌面端工作区资料详情页：
 * 与事项详情及工作区详情同享分离式冷灰画布与原地直接编辑交互，零模态弹窗、零冗余说教文案。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResourceRecordRoute(
    id: String,
    sources: LocalDataSources,
    onBack: () -> Unit,
    onOpenWorkspace: ((String) -> Unit)? = null,
) {
    if (sources.context.mode != SpaceMode.LOCAL) {
        AccountResourceDetails(id, sources, onBack)
        return
    }
    val palette = currentKaiXuPalette
    var refresh by remember(id) { mutableIntStateOf(0) }
    var editing by remember(id) { mutableStateOf(false) }
    var openError by remember(id) { mutableStateOf<String?>(null) }
    var attachmentError by remember(id) { mutableStateOf<String?>(null) }
    var copiedFeedback by remember(id) { mutableStateOf(false) }
    var showHistory by remember(id) { mutableStateOf(false) }
    val attachments = remember(sources) { ResourceAttachmentStore.forSources(sources) }

    val state by produceState(ResourceDetailsState(), id, refresh) {
        value = value.copy(loading = true, error = null)
        try {
            val resource = sources.resources.findResourceById(id)
            val workspace = resource?.let { sources.workspaces.findWorkspaceById(it.workspaceId) }
            value = ResourceDetailsState(loading = false, resource = resource, workspace = workspace)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = ResourceDetailsState(loading = false, error = "读取资料详情失败，请重试。")
        }
    }

    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var deleting by remember(id, refresh, editing) { mutableStateOf(false) }
    val resource = state.resource
    val workspace = state.workspace
    val archived = workspace?.status == WorkspaceStatus.ARCHIVED
    val (accent, iconKind) = remember(resource, palette) {
        if (resource != null) resourceAccentAndIcon(resource, palette) else palette.primary to WorkspaceIconKind.DOC_TEXT
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DesktopChromeColors.Color0),
        verticalArrangement = Arrangement.spacedBy(DesktopSurfaceTokens.PanelGap),
    ) {
        // 顶部通栏概览板
        DesktopPanelSurface(
            modifier = Modifier
                .fillMaxWidth()
                .workspaceStaggeredEntrance(id, delayMillis = 0, slideDp = 5.dp),
            borderColor = if (editing) palette.primaryBorder else DesktopChromeColors.ContentBorder,
            fillMaxSize = false,
        ) {
            val gradient = Brush.verticalGradient(
                0f to accent.copy(alpha = if (editing) .06f else .04f),
                .6f to Color.Transparent,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind { drawRect(brush = gradient) }
                    .padding(horizontal = 24.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                WorkspaceSlimLoadingBar(visible = state.loading)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        WorkspaceBackPill(
                            label = "← 返回资料列表",
                            onClick = onBack,
                            modifier = Modifier.testTag("resource-back"),
                        )

                        if (editing) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(palette.primarySoft)
                                    .border(1.dp, palette.primaryBorder, RoundedCornerShape(999.dp))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(Modifier.size(5.5.dp).background(palette.primary, CircleShape))
                                Text(
                                    text = "编辑中",
                                    style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = palette.primary,
                                )
                            }
                        }

                        if (workspace != null) {
                            val wsInteraction = remember { MutableInteractionSource() }
                            val wsHovered by wsInteraction.collectIsHoveredAsState()
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (wsHovered && onOpenWorkspace != null) palette.primarySoft else DesktopSurfaceTokens.SubCardBg)
                                    .border(
                                        1.dp,
                                        if (wsHovered && onOpenWorkspace != null) palette.primaryBorder else DesktopSurfaceTokens.NeutralBorder,
                                        RoundedCornerShape(999.dp),
                                    )
                                    .then(
                                        if (onOpenWorkspace != null) {
                                            Modifier.desktopInteractive(wsInteraction, pressScale = .96f) {
                                                onOpenWorkspace(workspace.id)
                                            }
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Text(
                                    text = workspace.name + if (archived) " · 已归档" else "",
                                    style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (wsHovered && onOpenWorkspace != null) palette.primary else palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (onOpenWorkspace != null) {
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.ARROW_UP_RIGHT,
                                        color = if (wsHovered) palette.primary else palette.subtle,
                                        modifier = Modifier.size(11.dp),
                                    )
                                }
                            }
                        }

                        if (resource != null) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(accent.copy(alpha = .10f))
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                WorkspaceVectorIcon(
                                    kind = iconKind,
                                    color = accent,
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = resourceKindLabel(resource.kind),
                                    style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = accent,
                                )
                            }
                        }
                    }

                    if (!editing) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DesktopPillButton(
                                text = "刷新",
                                tone = DesktopPillTone.GHOST,
                                enabled = !state.loading,
                                padding = PaddingValues(horizontal = 11.dp, vertical = 6.dp),
                                onClick = { refresh++ },
                                leading = {
                                    WorkspaceVectorIcon(
                                        kind = WorkspaceIconKind.REFRESH,
                                        color = palette.muted,
                                        modifier = Modifier.size(12.5.dp),
                                    )
                                },
                            )
                            if (resource != null && workspace != null && !archived) {
                                DesktopPillButton(
                                    text = "删除",
                                    tone = DesktopPillTone.GHOST,
                                    enabled = !state.loading && !deleting,
                                    onClick = {
                                        deleting = true
                                        scope.launch { scroll.animateScrollTo(0) }
                                    },
                                    modifier = Modifier.testTag("resource-delete"),
                                )
                                DesktopPillButton(
                                    text = "编辑资料",
                                    tone = DesktopPillTone.SECONDARY,
                                    enabled = !state.loading && !deleting,
                                    onClick = { editing = true },
                                    modifier = Modifier.testTag("resource-edit"),
                                    leading = {
                                        WorkspaceVectorIcon(
                                            kind = WorkspaceIconKind.EDIT,
                                            color = palette.ink,
                                            modifier = Modifier.size(12.5.dp),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                if (resource != null && !editing) {
                    Text(
                        text = resource.name,
                        style = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.2).sp),
                        color = palette.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("resource-record-title"),
                    )
                    resource.description?.takeIf { it.isNotBlank() }?.let { desc ->
                        SelectionContainer {
                            Text(
                                text = desc,
                                style = TextStyle(fontSize = 13.sp, lineHeight = 20.sp),
                                color = palette.muted,
                            )
                        }
                    }
                }
            }
        }

        // 下方正文 / 原地编辑 / 附件主面板
        DesktopPanelSurface(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .workspaceStaggeredEntrance(id, delayMillis = 28, slideDp = 7.dp),
        ) {
            Box(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight()
                        .verticalScroll(scroll)
                        .padding(horizontal = 24.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    when {
                        state.error != null -> {
                            WorkspaceAlertBanner(
                                message = state.error.orEmpty(),
                                actionLabel = "重试资料详情",
                                onAction = { refresh++ },
                            )
                        }
                        !state.loading && (resource == null || workspace == null) -> {
                            Text(
                                text = "资料已不可用，请返回列表刷新。",
                                style = TextStyle(fontSize = 13.5.sp),
                                color = palette.muted,
                            )
                        }
                        resource != null && workspace != null -> {
                            ResourceDeletePanel(
                                visible = deleting && !archived,
                                resource = resource,
                                sources = sources,
                                onCancel = { deleting = false },
                                onDeleted = onBack,
                            )
                            AnimatedContent(
                                targetState = editing,
                                transitionSpec = { fadeIn(tween(150)).togetherWith(fadeOut(tween(110))) },
                                label = "resource-detail-edit-switch",
                            ) { isEditing ->
                                if (isEditing) {
                                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                                        ResourceInlineEditor(
                                            workspace = workspace,
                                            sources = sources,
                                            original = resource,
                                            framed = false,
                                            modifier = Modifier.widthIn(max = 720.dp),
                                            onCancel = { editing = false },
                                        ) {
                                            editing = false
                                            openError = null
                                            copiedFeedback = false
                                            refresh++
                                        }
                                    }
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                                        when (resource.kind) {
                                            ResourceKind.FILE -> {
                                                key(id, refresh) { FileResourceDetails(resource, sources) }
                                            }
                                            ResourceKind.LINK -> {
                                                val urlStr = resource.url.orEmpty()
                                                WorkspacePorcelainCard(
                                                    accent = palette.primary,
                                                    cornerRadius = 12.dp,
                                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                                                    modifier = Modifier.fillMaxWidth(),
                                                ) {
                                                    WorkspaceTintedIconBadge(accent = palette.primary, size = 32.dp, cornerRadius = 9.dp) {
                                                        WorkspaceVectorIcon(
                                                            kind = WorkspaceIconKind.LINK,
                                                            color = palette.primary,
                                                            modifier = Modifier.size(15.dp),
                                                        )
                                                    }
                                                    Box(Modifier.weight(1f)) {
                                                        SelectionContainer {
                                                            Text(
                                                                text = urlStr,
                                                                style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                                                                color = palette.ink,
                                                                modifier = Modifier.testTag("resource-record-url"),
                                                            )
                                                        }
                                                    }
                                                    DesktopPillButton(
                                                        text = if (copiedFeedback) "已复制" else "复制",
                                                        tone = DesktopPillTone.GHOST,
                                                        onClick = {
                                                            runCatching {
                                                                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(urlStr), null)
                                                                copiedFeedback = true
                                                            }
                                                        },
                                                    )
                                                    DesktopPillButton(
                                                        text = "在浏览器打开",
                                                        tone = DesktopPillTone.PRIMARY,
                                                        onClick = {
                                                            openError = try {
                                                                require(isDesktopResourceUrl(urlStr))
                                                                Desktop.getDesktop().browse(URI(urlStr))
                                                                null
                                                            } catch (_: Exception) {
                                                                "无法打开链接，请检查浏览器和链接地址。"
                                                            }
                                                        },
                                                    )
                                                }
                                                openError?.let { err ->
                                                    WorkspaceAlertBanner(message = err, isError = true)
                                                }
                                            }
                                            ResourceKind.TEXT -> {
                                                val bodyText = resource.textContent.orEmpty()
                                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.End,
                                                    ) {
                                                        DesktopPillButton(
                                                            text = if (copiedFeedback) "已复制正文" else "复制正文",
                                                            tone = DesktopPillTone.GHOST,
                                                            padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                            onClick = {
                                                                runCatching {
                                                                    Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(bodyText), null)
                                                                    copiedFeedback = true
                                                                }
                                                            },
                                                        )
                                                    }
                                                    DesktopSubSurface(Modifier.fillMaxWidth()) {
                                                        Box(Modifier.fillMaxWidth().padding(18.dp)) {
                                                            SelectionContainer {
                                                                Text(
                                                                    text = bodyText,
                                                                    style = TextStyle(fontSize = 13.5.sp, lineHeight = 23.sp),
                                                                    color = palette.ink,
                                                                    modifier = Modifier.testTag("resource-record-text"),
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        val versionList = attachments.versions(resource.id)
                                        if (resource.kind != ResourceKind.FILE && (versionList.isNotEmpty() || !archived)) {
                                            DesktopHairlineDivider()
                                            ResourceAttachmentSection(
                                                versions = versionList,
                                                archived = archived,
                                                errorMessage = attachmentError,
                                                showHistory = showHistory,
                                                onToggleHistory = { showHistory = !showHistory },
                                                onPickUpload = {
                                                    val picked = chooseLocalFile(save = false, title = "选择要上传的资料附件（≤ 20 MB）")
                                                    if (picked != null) {
                                                        attachments.uploadFile(resource.id, picked)
                                                            .onSuccess { attachmentError = null }
                                                            .onFailure { attachmentError = it.message ?: "上传失败，原有效版本已保留。" }
                                                    }
                                                },
                                                onDownloadVersion = { ver ->
                                                    val dest = chooseLocalFile(save = true, title = "保存附件 v${ver.versionNumber}", defaultName = ver.fileName)
                                                    if (dest != null) {
                                                        runCatching { dest.writeBytes(ver.bytes) }
                                                            .onFailure { attachmentError = "写入本地文件失败，请检查目标目录权限。" }
                                                    }
                                                },
                                                onRestoreVersion = { ver ->
                                                    attachments.restoreAsLatest(resource.id, ver)
                                                    attachmentError = null
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                WorkspaceVerticalScrollbar(scroll, Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

@Composable
private fun ResourceAttachmentSection(
    versions: List<ResourceAttachmentVersion>,
    archived: Boolean,
    errorMessage: String?,
    showHistory: Boolean,
    onToggleHistory: () -> Unit,
    onPickUpload: () -> Unit,
    onDownloadVersion: (ResourceAttachmentVersion) -> Unit,
    onRestoreVersion: (ResourceAttachmentVersion) -> Unit,
) {
    val palette = currentKaiXuPalette
    val current = versions.firstOrNull()
    val historical = if (versions.size > 1) versions.drop(1) else emptyList()

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                WorkspaceVectorIcon(
                    kind = WorkspaceIconKind.PAPERCLIP,
                    color = palette.muted,
                    modifier = Modifier.size(13.5.dp),
                )
                Text(
                    text = if (current == null) "附件" else "附件 · v${current.versionNumber}",
                    style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                    color = palette.ink,
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (historical.isNotEmpty()) {
                    DesktopPillButton(
                        text = if (showHistory) "收起历史 (${historical.size})" else "版本历史 (${historical.size})",
                        tone = DesktopPillTone.GHOST,
                        padding = PaddingValues(horizontal = 9.dp, vertical = 4.dp),
                        onClick = onToggleHistory,
                    )
                }
                if (!archived) {
                    DesktopPillButton(
                        text = if (current == null) "上传附件" else "上传新版本",
                        tone = DesktopPillTone.SOFT,
                        padding = PaddingValues(horizontal = 11.dp, vertical = 4.5.dp),
                        onClick = onPickUpload,
                    )
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            WorkspaceAlertBanner(message = errorMessage, isError = true)
        }

        if (current != null) {
            WorkspacePorcelainCard(
                accent = palette.primary,
                cornerRadius = 11.dp,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                    Text(
                        text = current.fileName,
                        style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "v${current.versionNumber} · ${formatFileSize(current.sizeBytes)} · ${formatVersionTime(current.uploadedAtMillis)}",
                        style = TextStyle(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                        color = palette.muted,
                    )
                }
                DesktopPillButton(
                    text = "下载",
                    tone = DesktopPillTone.SECONDARY,
                    padding = PaddingValues(horizontal = 11.dp, vertical = 4.5.dp),
                    onClick = { onDownloadVersion(current) },
                )
            }
        }

        AnimatedVisibility(
            visible = showHistory && historical.isNotEmpty(),
            enter = fadeIn(tween(140)) + expandVertically(tween(140)),
            exit = fadeOut(tween(110)) + shrinkVertically(tween(110)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                historical.forEach { ver ->
                    DesktopSubSurface(
                        modifier = Modifier.fillMaxWidth(),
                        backgroundColor = DesktopSurfaceTokens.SubCardBg.copy(alpha = .6f),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "v${ver.versionNumber} · ${ver.fileName}",
                                    style = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
                                    color = palette.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${formatFileSize(ver.sizeBytes)} · ${formatVersionTime(ver.uploadedAtMillis)}",
                                    style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum"),
                                    color = palette.subtle,
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (!archived) {
                                    DesktopPillButton(
                                        text = "恢复为新版",
                                        tone = DesktopPillTone.GHOST,
                                        padding = PaddingValues(horizontal = 9.dp, vertical = 3.5.dp),
                                        onClick = { onRestoreVersion(ver) },
                                    )
                                }
                                DesktopPillButton(
                                    text = "下载",
                                    tone = DesktopPillTone.GHOST,
                                    padding = PaddingValues(horizontal = 9.dp, vertical = 3.5.dp),
                                    onClick = { onDownloadVersion(ver) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun chooseLocalFile(save: Boolean, title: String, defaultName: String? = null): File? = runCatching {
    showFileDialog(save, title, defaultName)
}.getOrNull()

/** A null filename is user cancellation. Feed callers need to distinguish native dialog failures. */
internal fun showFileDialog(
    save: Boolean,
    title: String,
    defaultName: String?,
    initialDirectory: File? = null,
): File? {
    val active = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
    val owner = generateSequence(active) { it.owner }.filterIsInstance<Frame>().firstOrNull { it.isShowing }
        ?: Frame.getFrames().firstOrNull { it.isShowing }
    val dialog = FileDialog(owner, title, if (save) FileDialog.SAVE else FileDialog.LOAD)
    try {
        if (initialDirectory != null && initialDirectory.isDirectory) {
            dialog.directory = initialDirectory.absolutePath
        }
        if (defaultName != null) dialog.file = defaultName
        dialog.isVisible = true
        val name = dialog.file ?: return null
        return File(requireNotNull(dialog.directory), name)
    } finally {
        dialog.dispose()
    }
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatVersionTime(millis: Long): String =
    VersionTimeFmt.format(Instant.ofEpochMilli(millis).atZone(ResourceZone))

internal val documentExtensions = setOf(
    "pdf", "docx", "pptx", "xlsx", "odt", "ods", "odp", "txt", "md", "png", "jpg", "jpeg", "webp", "gif",
)

@Composable
private fun FileResourceDetails(resource: Resource, sources: LocalDataSources) {
    val file = requireNotNull(resource.file)
    val directory = LocalResourceDirectory.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var opening by remember { mutableStateOf(false) }

    fun open(folder: Boolean) {
        if (opening) return
        opening = true
        error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val path = WorkspaceFiles(sources, directory).location(resource)
                    if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) throw java.nio.file.NoSuchFileException(file.originalName)
                    val desktop = Desktop.getDesktop()
                    if (folder) {
                        desktop.open(path.parent.toFile())
                    } else {
                        require(path.toFile().extension.lowercase() in documentExtensions)
                        desktop.open(path.toFile())
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: java.nio.file.NoSuchFileException) {
                error = "本机副本已丢失，重新导入相同文件即可恢复。"
            } catch (_: Exception) {
                error = "无法打开，请检查文件权限和系统默认应用。"
            } finally {
                opening = false
            }
        }
    }

    val palette = currentKaiXuPalette
    val (accent, _) = remember(resource, palette) { resourceAccentAndIcon(resource, palette) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        WorkspacePorcelainCard(
            accent = accent,
            cornerRadius = 12.dp,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            WorkspaceTintedIconBadge(accent = accent, size = 34.dp, cornerRadius = 10.dp) {
                WorkspaceVectorIcon(
                    kind = WorkspaceIconKind.PAPERCLIP,
                    color = accent,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (resource.name != file.originalName) {
                    SelectionContainer {
                        Text(
                            text = file.originalName,
                            modifier = Modifier.testTag("resource-file-name"),
                            color = palette.ink,
                            style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
                        )
                    }
                } else {
                    Text(
                        text = "本机副本",
                        color = palette.ink,
                        style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
                    )
                }
                Text(
                    text = formattedSize(file.byteCount),
                    color = palette.muted,
                    style = TextStyle(fontSize = 12.sp, fontFeatureSettings = "tnum"),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (file.originalName.substringAfterLast('.', "").lowercase() in documentExtensions) {
                    DesktopPillButton(
                        text = "打开副本",
                        onClick = { open(false) },
                        modifier = Modifier.testTag("resource-file-open"),
                        tone = DesktopPillTone.PRIMARY,
                        enabled = !opening,
                    )
                }
                DesktopPillButton(
                    text = "打开所在文件夹",
                    onClick = { open(true) },
                    modifier = Modifier.testTag("resource-file-folder"),
                    tone = DesktopPillTone.SECONDARY,
                    enabled = !opening,
                )
            }
        }
        error?.let { WorkspaceAlertBanner(message = it, isError = true) }
    }
}
