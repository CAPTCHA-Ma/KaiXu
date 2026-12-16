package com.kaixu.desktop.presentation.ui.workspaces

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.kaixu.desktop.presentation.components.DesktopPillButton
import com.kaixu.desktop.presentation.components.DesktopPillTone
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay

internal fun workspaceToday(): LocalDate = LocalDate.now(ZoneId.of("Asia/Shanghai"))

@Composable
internal fun SavedTaskLink(id: String, onOpen: (String) -> Unit, onDismiss: () -> Unit) {
    LaunchedEffect(id) {
        delay(8000)
        onDismiss()
    }
    DesktopPillButton("已创建 · 查看任务", { onOpen(id) },
        Modifier.testTag("workspace-saved-task"), tone = DesktopPillTone.SOFT)
}
