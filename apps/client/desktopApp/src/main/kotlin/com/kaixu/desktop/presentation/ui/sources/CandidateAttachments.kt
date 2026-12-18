package com.kaixu.desktop.presentation.ui.sources

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import com.kaixu.desktop.presentation.ui.resources.chooseLocalFile
import com.kaixu.desktop.presentation.viewmodel.sources.CandidateFileModel
import com.kaixu.desktop.presentation.viewmodel.sources.SourceState
import com.kaixu.desktop.sync.Candidate
import com.kaixu.desktop.sync.safeFileName
import java.io.File

internal val LocalCandidateSaveAs = staticCompositionLocalOf<(String) -> File?> {
    { name -> chooseLocalFile(true, "保存 Canvas 附件", name) }
}

@Composable
internal fun CandidateAttachments(detail: Candidate, model: CandidateFileModel, ui: SourceState) {
    val state by model.state.collectAsState()
    val saveAs = LocalCandidateSaveAs.current
    val canvas = detail.sourceType == "CANVAS"
    for (file in detail.attachments) {
        val blocked = model.restriction(detail, file)
        val active = state.active == file
        val feedback = state.feedback[file]
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                val name = file.name.takeIf(::safeFileName) ?: "文件名无效"
                Note(listOfNotNull("附件  $name", file.type, file.bytes?.let { "$it 字节" }).joinToString("  ·  "))
                when {
                    active -> Note(if (canvas) "正在下载…" else "正在接收并校验…")
                    blocked != null -> Note(blocked.label)
                    feedback != null -> Note(feedback.text, warning = !feedback.success)
                }
            }
            if (detail.retired) return@Row
            if (active) {
                DesktopPillButton("取消", model::cancel, tone = DesktopPillTone.GHOST)
            } else {
                DesktopPillButton(if (canvas) "下载附件" else "接收文件",
                    { model.start(detail, file, saveAs) }, tone = DesktopPillTone.SOFT,
                    enabled = !ui.busy && !ui.previewLoading && blocked == null && state.active == null)
            }
        }
    }
}
