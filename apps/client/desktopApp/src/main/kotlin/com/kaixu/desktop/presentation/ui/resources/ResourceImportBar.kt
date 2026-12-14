package com.kaixu.desktop.presentation.ui.resources

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.components.DesktopSubSurface
import com.kaixu.desktop.presentation.components.DesktopSurfaceTokens
import com.kaixu.desktop.presentation.theme.currentKaiXuPalette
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

/** Windows 同盘拖放可能默认请求移动。读取前明确协商复制，拒绝仅支持移动的来源。 */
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
    val dialog = FileDialog(Frame.getFrames().firstOrNull { it.isActive }, "添加到当前工作区", FileDialog.LOAD)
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
            if (!selecting) error = "请先在文件资源管理器中复制文件。"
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
        modifier = Modifier.fillMaxWidth().testTag("resource-drop-zone")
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
            .focusRequester(focus).focusable(),
        backgroundColor = if (dragging) palette.primarySoft else DesktopSurfaceTokens.SubCardBg,
        borderColor = if (dragging) palette.primary else DesktopSurfaceTokens.SubCardBorder,
    ) {
        FlowRow(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.widthIn(min = 220.dp).weight(1f), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Canvas(Modifier.size(40.dp)) {
                    val u = size.width / 40
                    val radius = CornerRadius(4 * u)
                    rotate(-12f) {
                        drawRoundRect(palette.primaryBorder, Offset(5*u, 4*u), Size(23*u, 29*u), radius)
                    }
                    drawRoundRect(palette.onPrimary, Offset(12*u, 6*u), Size(23*u, 30*u), radius)
                    drawRoundRect(palette.primary, Offset(12*u, 6*u), Size(23*u, 30*u), radius, Stroke(1.6f*u))
                    drawLine(palette.primary, Offset(18*u, 21*u), Offset(29*u, 21*u), 2*u, StrokeCap.Round)
                    drawLine(palette.primary, Offset(23.5f*u, 15.5f*u), Offset(23.5f*u, 26.5f*u), 2*u, StrokeCap.Round)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(if (dragging) "松开即可添加" else "拖放文件到这里",
                        color = palette.ink, style = MaterialTheme.typography.titleSmall)
                    Text("支持多选和 Ctrl+V · 复制到本机，保留原件",
                        color = palette.muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                DesktopPillButton("粘贴文件", { receive { filesFrom(clipboard()) } },
                    Modifier.testTag("resource-paste"), enabled = enabled)
                DesktopPillButton("选择文件", { receive(true, chooseFiles) },
                    Modifier.testTag("resource-browse"), tone = DesktopPillTone.PRIMARY, enabled = enabled)
            }
            error?.let { Text(it, Modifier.fillMaxWidth(), color = palette.liveAccent) }
        }
    }
}
