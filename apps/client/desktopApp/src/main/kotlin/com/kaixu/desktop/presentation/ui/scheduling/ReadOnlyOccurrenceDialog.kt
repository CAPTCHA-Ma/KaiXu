package com.kaixu.desktop.presentation.ui.scheduling

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kaixu.desktop.presentation.ui.workspaces.localMoment
import com.kaixu.domain.model.scheduling.FixedEventDetail

@Composable
internal fun ReadOnlyOccurrenceDialog(detail: FixedEventDetail, onDismiss: () -> Unit) {
    val draft = detail.initialDraft
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(draft.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${localMoment(draft.startsAt)} — ${localMoment(draft.endsAt)}")
                draft.description?.takeIf { it.isNotBlank() }?.let { Text("说明：$it") }
                Text("所属工作区：${detail.workspace?.name ?: "独立事件"}")
                draft.repeatWeekdays?.let { days ->
                    Text("重复：" + days.sorted().joinToString("、") { "周" + "一二三四五六日"[it - 1] } +
                        (draft.repeatUntil?.let { "，至 $it" } ?: ""))
                }
                draft.reminderOffsetMinutes?.let { Text("站内提醒：提前 $it 分钟") }
                Text("该课次只读。", modifier = Modifier.testTag("overview-occurrence-read-only"))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}
