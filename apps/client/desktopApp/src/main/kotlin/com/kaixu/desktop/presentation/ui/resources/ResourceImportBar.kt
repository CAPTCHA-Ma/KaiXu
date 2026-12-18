package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceIconKind
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceTintedIconBadge
import com.kaixu.desktop.presentation.ui.workspaces.WorkspaceVectorIcon
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.dnd.DnDConstants.ACTION_COPY
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.io.File

internal fun filesFrom(transfer: Transferable?): List<File> {
    val flavor = DataFlavor.javaFileListFlavor
    if (transfer == null || !transfer.isDataFlavorSupported(flavor)) return emptyList()
    return (transfer.getTransferData(flavor) as? List<*>)?.filterIsInstance<File>().orEmpty()
}

internal fun filesFromDrop(
    sourceActions: Int,
    acceptDrop: (Int) -> Unit,
    transfer: () -> Transferable,
): List<File> {
    if (sourceActions and ACTION_COPY == 0) return emptyList()
    acceptDrop(ACTION_COPY)
    return filesFrom(transfer())
}

private fun pickFiles(): List<File> {
    val dialog = FileDialog(Frame.getFrames().firstOrNull { it.isActive }, "选择资料文件", FileDialog.LOAD)
    return try {
        dialog.isMultipleMode = true
        dialog.isVisible = true
        dialog.files.toList()
    } finally {
        dialog.dispose()
    }
}

internal val LocalFilePicker = staticCompositionLocalOf<() -> List<File>> { ::pickFiles }
internal val LocalFileClipboard = staticCompositionLocalOf<() -> Transferable?> {
    { Toolkit.getDefaultToolkit().systemClipboard.getContents(null) }
}

@OptIn(ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun ResourceImportBar(
    enabled: Boolean,
    upload: Boolean = false,
    onImport: (List<File>) -> Unit,
) {
    val chooseFiles = LocalFilePicker.current
    val clipboard = LocalFileClipboard.current
    val palette = currentKaiXuPalette
    var dragging by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val accept by rememberUpdatedState(onImport)
    val active by rememberUpdatedState(enabled)

    fun receive(selecting: Boolean = false, read: () -> List<File>): Boolean {
        if (!active) return false
        error = null
        val files = try {
            read()
        } catch (_: Exception) {
            error = "无法读取文件，请重新选择。"
            return false
        }
        if (files.isEmpty()) {
            if (!selecting) error = "剪贴板中未找到文件。"
            return false
        }
        accept(files)
        return true
    }

    val target = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { dragging = active }
            override fun onExited(event: DragAndDropEvent) { dragging = false }
            override fun onEnded(event: DragAndDropEvent) { dragging = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                dragging = false
                val drop = event.nativeEvent as? DropTargetDropEvent ?: return false
                return receive { filesFromDrop(drop.sourceActions, drop::acceptDrop) { drop.transferable } }
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }

    DesktopSubSurface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("resource-drop-zone")
            .dragAndDropTarget(
                shouldStartDragAndDrop = {
                    val drag = it.nativeEvent as? DropTargetDragEvent
                    active && drag != null && drag.sourceActions and ACTION_COPY != 0 &&
                        drag.isDataFlavorSupported(DataFlavor.javaFileListFlavor)
                },
                target = target,
            )
            .onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown && it.isCtrlPressed && it.key == Key.V) {
                    receive { filesFrom(clipboard()) }
                    true
                } else false
            }
            .focusRequester(focus)
            .focusable(),
        backgroundColor = if (dragging) palette.primarySoft else DesktopSurfaceTokens.SubCardBg.copy(alpha = .8f),
        borderColor = if (dragging) palette.primary else DesktopSurfaceTokens.SubCardBorder,
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.widthIn(min = 180.dp).weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                WorkspaceTintedIconBadge(accent = palette.primary, size = 30.dp) {
                    WorkspaceVectorIcon(
                        kind = WorkspaceIconKind.PAPERCLIP,
                        color = palette.primary,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(1.5.dp)) {
                    Text(
                        text = if (dragging) "松开以导入文件" else "拖放文件至此",
                        color = palette.ink,
                        style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        text = if (upload) "单文件 ≤ 20 MiB · 支持 Ctrl+V" else "支持多选与 Ctrl+V",
                        color = palette.muted,
                        style = TextStyle(fontSize = 11.5.sp),
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DesktopPillButton(
                    text = "粘贴文件",
                    onClick = { receive { filesFrom(clipboard()) } },
                    modifier = Modifier.testTag("resource-paste"),
                    tone = DesktopPillTone.SECONDARY,
                    padding = PaddingValues(horizontal = 10.dp, vertical = 5.5.dp),
                    enabled = enabled,
                )
                DesktopPillButton(
                    text = if (upload) "上传文件" else "选择文件",
                    onClick = { receive(true, chooseFiles) },
                    modifier = Modifier.testTag("resource-browse"),
                    tone = DesktopPillTone.PRIMARY,
                    padding = PaddingValues(horizontal = 11.dp, vertical = 5.5.dp),
                    enabled = enabled,
                )
            }
            error?.let {
                Text(
                    text = it,
                    modifier = Modifier.fillMaxWidth(),
                    color = palette.liveAccent,
                    style = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                )
            }
        }
    }
}
